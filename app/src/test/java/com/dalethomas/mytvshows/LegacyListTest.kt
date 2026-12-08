package com.dalethomas.mytvshows

import com.dalethomas.mytvshows.data.Feed
import com.dalethomas.mytvshows.data.FeedParser
import com.dalethomas.mytvshows.data.LegacyList
import com.dalethomas.mytvshows.data.Show
import com.dalethomas.mytvshows.data.TvMaze
import com.dalethomas.mytvshows.data.WatchMark
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LegacyListTest {
    private fun show(slug: String, id: Long?, status: String, group: String, kind: String = "tracked", platform: String = "Netflix") =
        Show(id = slug, title = slug, kind = kind, platform = platform, status = status, statusGroup = group, tvmaze = id?.let { TvMaze(id = it) })

    private val feed = Feed(shows = listOf(
        show("elsbeth", 66869, "Returning", "returning", platform = "CBS (next-day Hulu/Paramount+)"),
        show("hacks", 54914, "Loved", "watched", platform = "HBO Max"),
        show("poker-face", 54128, "Ended-Cancelled", "ended"),
        show("a-man", 74443, "Ending", "ended"),
        show("derry-girls", 33320, "Recommended", "recommended", kind = "recommended"),
        show("newlyweds", 91789, "To watch", "to_watch"),
        show("no-maze", null, "Watching", "watching"),
        show("brooklyn", 49, "Meh (3/5)", "watched"),
    ))

    private val statuses = LegacyList.oldStatuses(FeedParser.json.parseToJsonElement(
        """{"watched":{},"statuses":{"newlyweds":{"status":"not_for_us","title":"Newlyweds"},"derry-girls":{"status":"loved","title":"Derry Girls"}}}""",
    ).jsonObject)

    private val result = LegacyList.migrate(
        feed, statuses,
        mapOf("elsbeth" to WatchMark(4, 7), "newlyweds" to WatchMark(1, 1), "unknown" to WatchMark(1, 2)),
        nowMs = 1_000_000,
    )
    private fun statusOf(id: Long) = result.added.firstOrNull { it.tvmazeId == id }?.status

    @Test fun statusesMapped() {
        assertEquals("returning", statusOf(66869))
        assertEquals("loved", statusOf(54914))
        assertEquals("liked", statusOf(54128))
        assertEquals("watching", statusOf(74443))
        assertEquals("meh", statusOf(49))
    }

    @Test fun tvChangesWinOverFeed() = assertEquals("loved", statusOf(33320))

    @Test fun notForUsAndUnmatchedLeftOut() {
        assertNull(statusOf(91789))
        assertEquals(6, result.added.size)
    }

    @Test fun watchedMarkersMoveToNewIds() =
        assertEquals(mapOf("added-66869" to WatchMark(4, 7)), result.watched)

    @Test fun appPickedOnlyWhenPlatformIsOneService() {
        assertEquals("com.wbd.stream", result.added.first { it.tvmazeId == 54914L }.appPackage)
        assertEquals("HBO Max", result.added.first { it.tvmazeId == 54914L }.platform)
        assertNull(result.added.first { it.tvmazeId == 66869L }.appPackage)
        assertEquals("CBS (next-day Hulu/Paramount+)", result.added.first { it.tvmazeId == 66869L }.platform)
    }
}
