package com.dalethomas.mytvshows

import com.dalethomas.mytvshows.domain.ClaudeAnswer
import com.dalethomas.mytvshows.domain.ClaudeChoice
import com.dalethomas.mytvshows.domain.Pick
import com.dalethomas.mytvshows.domain.PickType
import com.dalethomas.mytvshows.domain.applyAnswer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ClaudeAnswerTest {
    private val shows = (1L..3L).map { Pick(it, PickType.SHOW, "Show $it", rating = "TV-PG") }
    private val movies = (11L..22L).map { Pick(it, PickType.MOVIE, "Movie $it", rating = "PG") }

    @Test fun unknownIdsDropped() {
        val (s, m) = applyAnswer(ClaudeAnswer(listOf(ClaudeChoice(2, "r", "a"), ClaudeChoice(99, "r", "a"), ClaudeChoice(11, "r", "a")), emptyList()), shows, movies)
        assertEquals(listOf(2L), s.map { it.tmdbId })
        assertEquals(emptyList<Long>(), m.map { it.tmdbId })
    }

    @Test fun duplicatesAndOverEightDropped() {
        val choices = listOf(ClaudeChoice(11, "first", "a")) + (11L..22L).map { ClaudeChoice(it, "r", "a") }
        val (_, m) = applyAnswer(ClaudeAnswer(emptyList(), choices), shows, movies)
        assertEquals((11L..18L).toList(), m.map { it.tmdbId })
        assertEquals("first", m.first().reason)
    }

    @Test fun dashesReplaced() {
        val (s, _) = applyAnswer(ClaudeAnswer(listOf(ClaudeChoice(1, "Funny — and warm", "PG–ish")), emptyList()), shows, movies)
        assertFalse(s.first().reason.contains("—"))
        assertFalse(s.first().ageNote.contains("–"))
        assertEquals("Funny, and warm", s.first().reason)
    }

    @Test fun reasonCopiedIn() {
        val (s, _) = applyAnswer(ClaudeAnswer(listOf(ClaudeChoice(3, "Because you loved X", "Fine for her.")), emptyList()), shows, movies)
        assertEquals("Because you loved X", s.first().reason)
        assertEquals("Fine for her.", s.first().ageNote)
        assertEquals("Show 3", s.first().title)
    }

    @Test fun longTextTrimmed() {
        val (s, _) = applyAnswer(ClaudeAnswer(listOf(ClaudeChoice(1, "x".repeat(300), "y")), emptyList()), shows, movies)
        assertEquals(140, s.first().reason.length)
    }
}
