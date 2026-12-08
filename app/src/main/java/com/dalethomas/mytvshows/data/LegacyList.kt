package com.dalethomas.mytvshows.data

import com.dalethomas.mytvshows.domain.Services
import com.dalethomas.mytvshows.domain.TrackerStatus
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Versions before 1.1 showed a list synced from a feed (`files/shows.json`) and saved only
 * watched markers and status changes, keyed by the feed's show id ("elsbeth"). This turns
 * that into the list saved on the TV, once, so updating keeps every show.
 */
object LegacyList {
    /** The old app's saved status changes: feed show id -> status id ("loved", "not_for_us"...). */
    fun oldStatuses(userJson: JsonObject): Map<String, String> =
        (userJson["statuses"] as? JsonObject).orEmpty().mapNotNull { (slug, v) ->
            (v as? JsonObject)?.get("status")?.jsonPrimitive?.contentOrNull?.let { slug to it }
        }.toMap()

    /** The list's status for a feed show: the TV's own change first, then the feed's status text. */
    fun statusFor(show: Show, override: String?): TrackerStatus? {
        if (override != null) return if (override == TrackerStatus.NOT_FOR_US.id) null else TrackerStatus.of(override)
        TrackerStatus.fromTracker(show.status)?.let { return if (it == TrackerStatus.NOT_FOR_US) null else it }
        return when (show.statusGroup) {
            "returning", "between_seasons" -> TrackerStatus.WAITING
            "recommended", "to_watch" -> TrackerStatus.TO_WATCH
            "watched" -> TrackerStatus.LIKED
            // Cancelled or finished: it was watched to the end.
            "ended" -> if (show.status.equals("Ending", ignoreCase = true)) TrackerStatus.WATCHING else TrackerStatus.LIKED
            else -> if (show.kind == "recommended") TrackerStatus.TO_WATCH else TrackerStatus.WATCHING
        }
    }

    /**
     * The new list from the old feed, statuses and watched markers. Shows without a TVMaze id
     * and shows marked Not for us are left out; markers move to the new show ids.
     */
    fun migrate(feed: Feed, statuses: Map<String, String>, watched: Map<String, WatchMark>, nowMs: Long): UserData {
        val added = feed.shows.mapNotNull { s ->
            val id = s.tvmaze?.id ?: return@mapNotNull null
            val status = statusFor(s, statuses[s.id]) ?: return@mapNotNull null
            // One clear app: save its name ("Netflix", not "S1-3 complete on Netflix (ended 2022)").
            val app = Services.forPlatform(s.platform).singleOrNull()
            AddedShow(
                tvmazeId = id,
                title = s.title,
                platform = app?.name ?: s.platform,
                posterUrl = s.posterUrl,
                // Keeps the feed's order when sorted by date added.
                addedAtMs = nowMs - s.noteOrder,
                status = status.id,
                appPackage = app?.packageName,
            )
        }.distinctBy { it.tvmazeId }
        val idBySlug = feed.shows.mapNotNull { s -> s.tvmaze?.id?.let { s.id to it } }.toMap()
        val keptIds = added.map { it.tvmazeId }.toSet()
        val marks = watched.mapNotNull { (slug, mark) ->
            when {
                slug.startsWith("added-") -> slug to mark
                else -> idBySlug[slug]?.takeIf { it in keptIds }?.let { "added-$it" to mark }
            }
        }.toMap()
        return UserData(watched = marks, added = added)
    }
}
