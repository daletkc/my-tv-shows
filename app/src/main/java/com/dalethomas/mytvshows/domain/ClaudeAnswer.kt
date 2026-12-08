package com.dalethomas.mytvshows.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** One title Claude chose, by TMDB id, with the reason line and the age note it wrote. */
@Serializable
data class ClaudeChoice(
    @SerialName("tmdb_id") val tmdbId: Long,
    val reason: String,
    @SerialName("age_note") val ageNote: String,
)

@Serializable
data class ClaudeAnswer(val shows: List<ClaudeChoice> = emptyList(), val movies: List<ClaudeChoice> = emptyList())

private const val MAX_TEXT = 140

/** UI text has no em or en dashes; Claude is asked not to use them, this makes sure. */
private fun clean(text: String): String =
    text.replace(" — ", ", ").replace(" – ", ", ").replace("—", ", ").replace("–", "-").trim().take(MAX_TEXT)

/**
 * Claude's choices as picks: only titles from the shortlists it was given (each once, at most
 * `max` per type), with its reason and age note copied in. Everything else about a pick comes
 * from TMDB, never from Claude.
 */
fun applyAnswer(answer: ClaudeAnswer, showShortlist: List<Pick>, movieShortlist: List<Pick>, max: Int = 8): Pair<List<Pick>, List<Pick>> {
    fun pick(choices: List<ClaudeChoice>, shortlist: List<Pick>): List<Pick> {
        val byId = shortlist.associateBy { it.tmdbId }
        return choices.distinctBy { it.tmdbId }
            .mapNotNull { c -> byId[c.tmdbId]?.copy(reason = clean(c.reason), ageNote = clean(c.ageNote)) }
            .take(max)
    }
    return pick(answer.shows, showShortlist) to pick(answer.movies, movieShortlist)
}
