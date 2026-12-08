package com.dalethomas.mytvshows

import com.dalethomas.mytvshows.domain.Pick
import com.dalethomas.mytvshows.domain.PickType
import com.dalethomas.mytvshows.domain.PickType.MOVIE
import com.dalethomas.mytvshows.domain.PickType.SHOW
import com.dalethomas.mytvshows.domain.Taste
import com.dalethomas.mytvshows.domain.TasteSignal
import com.dalethomas.mytvshows.domain.ageAllowed
import com.dalethomas.mytvshows.domain.eligible
import com.dalethomas.mytvshows.domain.fillBatch
import com.dalethomas.mytvshows.domain.normalizeGenres
import com.dalethomas.mytvshows.domain.rank
import com.dalethomas.mytvshows.domain.rulesReason
import com.dalethomas.mytvshows.domain.weightFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TasteTest {
    private fun signal(type: PickType, status: String, vararg genres: String, title: String = "T") =
        TasteSignal(type, title, weightFor(status), genres.toList(), emptyList(), "liked")
    private fun pick(type: PickType, vararg genres: String) =
        Pick(1, type, "P", rating = "PG", genres = genres.toList(), providers = listOf("Netflix"))

    @Test fun weights() {
        assertEquals(3, weightFor("loved")); assertEquals(2, weightFor("liked")); assertEquals(1, weightFor("watching"))
        assertEquals(1, weightFor("returning")); assertEquals(1, weightFor("to_watch")); assertEquals(1, weightFor("want"))
        assertEquals(-1, weightFor("meh")); assertEquals(-2, weightFor("not_for_us")); assertEquals(0, weightFor("removed"))
    }

    @Test fun lovedOutweighsLiked() {
        val taste = Taste(listOf(signal(SHOW, "loved", "Mystery"), signal(SHOW, "liked", "Comedy")))
        assertTrue(taste.score(pick(SHOW, "Mystery")) > taste.score(pick(SHOW, "Comedy")))
    }

    @Test fun mehLowersGenre() {
        val taste = Taste(listOf(signal(SHOW, "meh", "Reality")))
        assertTrue(taste.score(pick(SHOW, "Reality")) < 0)
    }

    @Test fun otherTypeBorrowsHalf() {
        val fromShow = Taste(listOf(signal(SHOW, "loved", "Mystery"))).score(pick(MOVIE, "Mystery"))
        val fromMovie = Taste(listOf(signal(MOVIE, "loved", "Mystery"))).score(pick(MOVIE, "Mystery"))
        assertEquals(fromMovie / 2, fromShow, 0.0001)
    }

    @Test fun genresNormalized() {
        assertEquals(listOf("Action", "Adventure", "Science Fiction", "Fantasy", "Comedy"),
            normalizeGenres(listOf("Action & Adventure", "Sci-Fi & Fantasy", "Comedy")))
    }
}

class PickRulesTest {
    private fun pick(id: Long, type: PickType = MOVIE, rating: String? = "PG", providers: List<String> = listOf("Netflix"), vararg genres: String) =
        Pick(id, type, "Title $id", rating = rating, genres = genres.toList(), providers = providers)
    private val counts: (String) -> Boolean = { it == "Netflix" }

    @Test fun pg13OnlyViaClaude() {
        assertTrue(ageAllowed(MOVIE, "PG-13", viaClaude = true))
        assertFalse(ageAllowed(MOVIE, "PG-13", viaClaude = false))
        assertTrue(ageAllowed(SHOW, "TV-14", viaClaude = true))
        assertFalse(ageAllowed(SHOW, "TV-14", viaClaude = false))
        assertTrue(ageAllowed(MOVIE, "PG", viaClaude = false))
        assertTrue(ageAllowed(SHOW, "TV-Y7", viaClaude = false))
    }

    @Test fun rAndTvMaNever() {
        for (r in listOf("R", "NC-17", "NR", "")) assertFalse(r, ageAllowed(MOVIE, r, viaClaude = true))
        assertFalse(ageAllowed(SHOW, "TV-MA", viaClaude = true))
    }

    @Test fun unratedAndUnavailableAreDropped() {
        assertFalse(eligible(pick(1, rating = null), emptySet(), emptySet(), counts))
        assertFalse(eligible(pick(2, providers = emptyList()), emptySet(), emptySet(), counts))
        assertFalse(eligible(pick(3, providers = listOf("Hoopla")), emptySet(), emptySet(), counts))
        assertTrue(eligible(pick(4), emptySet(), emptySet(), counts))
    }

    @Test fun ratedAndRecentlyShownExcluded() {
        assertFalse(eligible(pick(5), emptySet(), setOf("movie:5"), counts))
        assertTrue(eligible(pick(5, type = SHOW, rating = "TV-PG"), emptySet(), setOf("movie:5"), counts))
    }

    @Test fun onListShowsExcluded() {
        assertFalse(eligible(pick(7, type = SHOW, rating = "TV-PG"), setOf(7L), emptySet(), counts))
    }

    @Test fun rankUsesTasteThenRecommendations() {
        val taste = Taste(listOf(TasteSignal(MOVIE, "Loved one", 3, listOf("Mystery"), emptyList(), "loved")))
        val a = pick(1, MOVIE, "PG", listOf("Netflix"), "Comedy")
        val b = pick(2, MOVIE, "PG", listOf("Netflix"), "Mystery")
        val c = pick(3, MOVIE, "PG", listOf("Netflix"), "Comedy")
        assertEquals(listOf(2L, 3L, 1L), rank(listOf(a, b, c), taste, mapOf("movie:3" to 2)).map { it.tmdbId })
    }

    @Test fun fillBatchCapsAtEightAndSkipsPg13() {
        val chosen = listOf(pick(100).copy(reason = "R"))
        val ranked = (1L..12L).map { pick(it, rating = if (it == 2L) "PG-13" else "PG") } + pick(100)
        val batch = fillBatch(chosen, ranked, emptyList())
        assertEquals(8, batch.size)
        assertEquals(100L, batch.first().tmdbId)
        assertEquals("R", batch.first().reason)
        assertFalse(batch.any { it.rating == "PG-13" })
        assertEquals(1, batch.count { it.tmdbId == 100L })
        assertEquals("Rated PG", batch[1].ageNote)
    }

    @Test fun rulesReasonNamesBestMatch() {
        val signals = listOf(
            TasteSignal(SHOW, "Elsbeth", 2, listOf("Mystery"), emptyList(), "liked"),
            TasteSignal(SHOW, "Abbott Elementary", 3, listOf("Comedy"), emptyList(), "loved"),
            TasteSignal(SHOW, "Bad Show", -1, listOf("Mystery"), emptyList(), "meh"),
        )
        assertEquals("Because you liked Elsbeth", rulesReason(pick(1, MOVIE, "PG", listOf("Netflix"), "Mystery"), signals))
        assertEquals("Popular right now", rulesReason(pick(2, MOVIE, "PG", listOf("Netflix"), "Western"), signals))
    }
}
