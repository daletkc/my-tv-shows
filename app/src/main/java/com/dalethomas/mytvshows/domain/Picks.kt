package com.dalethomas.mytvshows.domain

import kotlinx.serialization.Serializable

@Serializable
enum class PickType { SHOW, MOVIE }

/** A movie or show suggested in "Movies / Shows Picked for You" (TMDB data, US availability). */
@Serializable
data class Pick(
    val tmdbId: Long,
    val type: PickType,
    val title: String,
    val year: String? = null,
    /** US rating: G, PG, PG-13, TV-PG, TV-14... */
    val rating: String? = null,
    /** "2h 3m" or "3 seasons". */
    val length: String? = null,
    val posterUrl: String? = null,
    val backdropUrl: String? = null,
    val overview: String = "",
    val genres: List<String> = emptyList(),
    val keywordIds: List<Int> = emptyList(),
    /** US providers that include it with a subscription, free, or free with ads. */
    val providers: List<String> = emptyList(),
    val imdbId: String? = null,
    val reason: String = "",
    val ageNote: String = "",
) {
    val key: String get() = keyOf(type, tmdbId)
}

fun keyOf(type: PickType, tmdbId: Long) = "${type.name.lowercase()}:$tmdbId"

/** What the household said about a pick (or about a show removed from the list). */
@Serializable
data class PickRating(
    val tmdbId: Long,
    val type: PickType,
    val title: String,
    /** One of [PickRatings]. */
    val rating: String,
    val atMs: Long,
    val genres: List<String> = emptyList(),
    val keywordIds: List<Int> = emptyList(),
) {
    val key: String get() = keyOf(type, tmdbId)
}

object PickRatings {
    const val WANT = "want"
    const val NOT_FOR_US = "not_for_us"
    const val LOVED = "loved"
    const val LIKED = "liked"
    const val MEH = "meh"
    /** A show taken off the list: never picked again, no effect on taste. */
    const val REMOVED = "removed"
}

/** One thing the household rated, as taste input. `verb` finishes "Because you ___ <title>". */
data class TasteSignal(
    val type: PickType,
    val title: String,
    val weight: Int,
    val genres: List<String>,
    val keywordIds: List<Int>,
    val verb: String,
)

/** Weight of a list status id (TrackerStatus.id) or a pick rating. */
fun weightFor(statusOrRating: String): Int = when (statusOrRating) {
    "loved" -> 3
    "liked" -> 2
    "watching", "returning", "to_watch", PickRatings.WANT -> 1
    "meh" -> -1
    "not_for_us" -> -2
    else -> 0
}

/** Words for the reason line: "Because you loved X", "Because you watch X"... */
fun verbFor(statusOrRating: String): String = when (statusOrRating) {
    "loved" -> "loved"
    "liked" -> "liked"
    "watching", "returning" -> "watch"
    "to_watch", PickRatings.WANT -> "want to watch"
    "meh" -> "found meh"
    "not_for_us" -> "said not for us to"
    else -> "rated"
}

/** TMDB's TV genres join two names ("Action & Adventure"); split them so they line up with movie genres. */
fun normalizeGenres(tmdbNames: List<String>): List<String> = tmdbNames.flatMap { name ->
    when (name) {
        "Sci-Fi & Fantasy" -> listOf("Science Fiction", "Fantasy")
        else -> name.split(" & ").map { it.trim() }
    }
}.distinct()

/**
 * The household's taste from rated titles: a score per genre and per TMDB keyword, kept apart
 * for shows and movies. A title scores mainly from its own type, plus half from the other.
 */
class Taste(signals: List<TasteSignal>) {
    private val genre = HashMap<Pair<PickType, String>, Double>()
    private val keyword = HashMap<Pair<PickType, Int>, Double>()

    init {
        for (s in signals) {
            for (g in s.genres) genre.merge(s.type to g, s.weight.toDouble(), Double::plus)
            for (k in s.keywordIds) keyword.merge(s.type to k, s.weight.toDouble(), Double::plus)
        }
    }

    private fun typeScore(p: Pick, t: PickType) =
        p.genres.sumOf { genre[t to it] ?: 0.0 } + KEYWORD_WEIGHT * p.keywordIds.sumOf { keyword[t to it] ?: 0.0 }

    fun score(p: Pick): Double {
        val other = if (p.type == PickType.SHOW) PickType.MOVIE else PickType.SHOW
        return typeScore(p, p.type) + BORROW * typeScore(p, other)
    }

    companion object {
        const val BORROW = 0.5
        const val KEYWORD_WEIGHT = 0.5
    }
}

private val MOVIE_ALWAYS = setOf("G", "PG")
private val TV_ALWAYS = setOf("TV-Y", "TV-Y7", "TV-Y7-FV", "TV-G", "TV-PG")

/**
 * Fine for a mature 11-year-old by rating alone. PG-13 and TV-14 only when Claude judged the
 * title (`viaClaude`); R, NC-17, TV-MA, NR and unrated never.
 */
fun ageAllowed(type: PickType, rating: String?, viaClaude: Boolean): Boolean {
    val r = rating?.trim().orEmpty()
    return when (type) {
        PickType.MOVIE -> r in MOVIE_ALWAYS || (viaClaude && r == "PG-13")
        PickType.SHOW -> r in TV_ALWAYS || (viaClaude && r == "TV-14")
    }
}

/**
 * Can be picked at all: rated and allowed (with Claude's judgment), on a service that counts,
 * not already rated or shown recently (`excludedKeys`), and for shows not on the list.
 */
fun eligible(p: Pick, onListShowTmdbIds: Set<Long>, excludedKeys: Set<String>, countsProvider: (String) -> Boolean): Boolean =
    !p.rating.isNullOrBlank() &&
        ageAllowed(p.type, p.rating, viaClaude = true) &&
        p.providers.any(countsProvider) &&
        p.key !in excludedKeys &&
        !(p.type == PickType.SHOW && p.tmdbId in onListShowTmdbIds)

/** Best first: taste score plus half a point per rated title that recommended it; ties keep TMDB's order. */
fun rank(cands: List<Pick>, taste: Taste, recommendedBy: Map<String, Int>): List<Pick> =
    cands.sortedByDescending { taste.score(it) + 0.5 * (recommendedBy[it.key] ?: 0) }

/** The reason line when Claude didn't write one. */
fun rulesReason(p: Pick, signals: List<TasteSignal>): String {
    val best = signals.filter { s -> s.weight > 0 && s.genres.any { it in p.genres } }
        .maxWithOrNull(compareBy<TasteSignal> { it.weight }.thenBy { if (it.type == p.type) 1 else 0 })
    return if (best != null) "Because you ${best.verb} ${best.title}" else "Popular right now"
}

/**
 * Up to `max` picks: Claude's choices first, then the best-ranked titles that are fine by rating
 * alone (G/PG, TV-PG and below), with a rules reason.
 */
fun fillBatch(chosen: List<Pick>, ranked: List<Pick>, signals: List<TasteSignal>, max: Int = 8): List<Pick> {
    val first = chosen.distinctBy { it.key }.take(max)
    val taken = first.map { it.key }.toMutableSet()
    val rest = ranked.asSequence()
        .filter { ageAllowed(it.type, it.rating, viaClaude = false) && taken.add(it.key) }
        .map { it.copy(reason = rulesReason(it, signals), ageNote = "Rated ${it.rating}") }
        .take(max - first.size)
        .toList()
    return first + rest
}
