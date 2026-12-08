package com.dalethomas.mytvshows.data

import android.util.Log
import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.models.messages.JsonOutputFormat
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.OutputConfig
import com.anthropic.models.messages.StopReason
import com.dalethomas.mytvshows.domain.ClaudeAnswer
import com.dalethomas.mytvshows.domain.Pick
import com.dalethomas.mytvshows.domain.TasteSignal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Claude (Haiku) chooses the picks from the rules' shortlists and writes the reason line and
 * age note. Returns null (the rules then pick alone) with no key, on any error, or on a refusal.
 */
object ClaudePicker {
    private const val TAG = "ClaudePicker"
    private const val MODEL = "claude-haiku-5-5"

    val enabled: Boolean get() = ApiKeys.anthropic.isNotBlank()

    private val client: AnthropicClient by lazy { AnthropicOkHttpClient.builder().apiKey(ApiKeys.anthropic).build() }

    private val SYSTEM = """
        You choose movies and TV shows for one family to watch together on their TV. The family includes a mature 11-year-old girl, and everything you choose must be right for her to watch.

        You get the family's ratings (what they loved, liked, found meh, or said was not for them, and what they watch or want to watch) and two shortlists, one of shows and one of movies. Choose up to 8 shows and up to 8 movies, only from those shortlists, by tmdb_id. Choose what this family is most likely to enjoy, and give a mix rather than eight of the same kind.

        PG and TV-PG and below are fine by rating. A PG-13 movie or TV-14 show is fine only if its content suits a mature 11-year-old (some action, peril, mild language or teen themes are fine; sexual content, strong language, graphic violence, drug use or very dark themes are not). Leave out anything you are unsure about.

        Both lines you write appear on the TV under the title, on one line each, so the family can see at a glance why it was picked and whether it suits her. Keep each under 90 characters.
        - reason: start with "Because you loved", "Because you liked" or "Because you watch", then a title the family rated well (exactly as it appears in their ratings), a colon, and what the two have in common. Examples:
          "Because you loved Wednesday: another clever girl solving mysteries at a strange school"
          "Because you watch The Great British Baking Show: gentle, funny and full of good bakes"
        - age_note: the rating and what drives it, then whether it suits her. Examples:
          "PG-13 for some fighting and scary moments. Fine for a mature 11-year-old."
          "Rated PG. Fine for the whole family."
        Use plain words. Do not use em dashes.
    """.trimIndent()

    private fun schema(): JsonOutputFormat.Schema {
        val choice = mapOf(
            "type" to "object",
            "properties" to mapOf(
                "tmdb_id" to mapOf("type" to "integer"),
                "reason" to mapOf("type" to "string"),
                "age_note" to mapOf("type" to "string"),
            ),
            "required" to listOf("tmdb_id", "reason", "age_note"),
            "additionalProperties" to false,
        )
        return JsonOutputFormat.Schema.builder()
            .putAdditionalProperty("type", JsonValue.from("object"))
            .putAdditionalProperty(
                "properties",
                JsonValue.from(mapOf("shows" to mapOf("type" to "array", "items" to choice), "movies" to mapOf("type" to "array", "items" to choice))),
            )
            .putAdditionalProperty("required", JsonValue.from(listOf("shows", "movies")))
            .putAdditionalProperty("additionalProperties", JsonValue.from(false))
            .build()
    }

    private fun userMessage(signals: List<TasteSignal>, shows: List<Pick>, movies: List<Pick>): String {
        fun list(picks: List<Pick>) = buildJsonArray {
            for (p in picks) add(buildJsonObject {
                put("tmdb_id", p.tmdbId)
                put("title", p.title)
                p.year?.let { put("year", it) }
                put("rating", p.rating.orEmpty())
                put("genres", p.genres.joinToString(", "))
                put("overview", p.overview.take(300))
            })
        }
        val ratings = buildJsonArray {
            for (s in signals) add(buildJsonObject {
                put("title", s.title)
                put("type", s.type.name.lowercase())
                put("they", s.verb)
            })
        }
        return "Family ratings:\n$ratings\n\nShows shortlist:\n${list(shows)}\n\nMovies shortlist:\n${list(movies)}"
    }

    suspend fun pick(signals: List<TasteSignal>, shows: List<Pick>, movies: List<Pick>): ClaudeAnswer? = withContext(Dispatchers.IO) {
        if (!enabled || (shows.isEmpty() && movies.isEmpty())) return@withContext null
        runCatching {
            val params = MessageCreateParams.builder()
                .model(MODEL)
                .maxTokens(16000L) // thinking counts toward this; 4000 cut answers off
                .system(SYSTEM)
                .outputConfig(
                    OutputConfig.builder()
                        .effort(OutputConfig.Effort.MEDIUM)
                        .format(JsonOutputFormat.builder().schema(schema()).build())
                        .build(),
                )
                .addUserMessage(userMessage(signals, shows, movies))
                .build()
            val message = client.messages().create(params)
            if (message.stopReason().orElse(null) == StopReason.MAX_TOKENS) {
                Log.w(TAG, "Claude's answer was cut off (token limit); using the rules' picks")
                return@withContext null
            }
            if (message.stopReason().orElse(null) == StopReason.REFUSAL) {
                Log.w(TAG, "Claude declined; using the rules' picks")
                return@withContext null
            }
            val text = message.content().mapNotNull { it.text().orElse(null)?.text() }.joinToString("")
            FeedParser.json.decodeFromString(ClaudeAnswer.serializer(), text).also {
                Log.i(TAG, "Claude chose ${it.shows.size} shows and ${it.movies.size} movies")
            }
        }.onFailure { Log.w(TAG, "Claude picks failed; using the rules' picks", it) }.getOrNull()
    }
}
