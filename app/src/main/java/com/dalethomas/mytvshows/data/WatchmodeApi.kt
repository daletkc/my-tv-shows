package com.dalethomas.mytvshows.data

import com.dalethomas.mytvshows.domain.WatchSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Watchmode (free plan: 2,500 lookups a month, non-commercial, with attribution). Used only for
 * where a title streams and the web address of its page on each service. Each call here costs
 * 2 lookups, so callers cache the result.
 */
object WatchmodeApi {
    private const val BASE = "https://api.watchmode.com/v1"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    @Serializable
    private data class Search(@SerialName("title_results") val titleResults: List<Hit> = emptyList())

    @Serializable
    private data class Hit(val id: Long)

    @Serializable
    private data class Source(
        val name: String = "",
        val type: String = "",
        @SerialName("web_url") val webUrl: String? = null,
    )

    val enabled: Boolean get() = ApiKeys.watchmode.isNotBlank()

    /** US sources for a title by IMDb id (empty when Watchmode doesn't know it). */
    suspend fun sourcesForImdb(imdbId: String): List<WatchSource> {
        val search = get(
            "$BASE/search/".toHttpUrl().newBuilder()
                .addQueryParameter("search_field", "imdb_id")
                .addQueryParameter("search_value", imdbId)
                .build().toString(),
        ) { FeedParser.json.decodeFromString(Search.serializer(), it) }
        val id = search.titleResults.firstOrNull()?.id ?: return emptyList()
        return get("$BASE/title/$id/sources/?regions=US") {
            FeedParser.json.decodeFromString(ListSerializer(Source.serializer()), it)
        }.map { WatchSource(it.name, it.type, it.webUrl) }
    }

    private suspend fun <T> get(url: String, parse: (String) -> T): T = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url)
            .header("User-Agent", "MyTvShows-AndroidTV")
            .header("X-API-Key", ApiKeys.watchmode)
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Watchmode HTTP ${response.code}")
            parse(response.body?.string().orEmpty())
        }
    }
}
