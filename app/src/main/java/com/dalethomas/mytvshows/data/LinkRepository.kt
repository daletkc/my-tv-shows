package com.dalethomas.mytvshows.data

import android.content.Context
import android.util.Log
import com.dalethomas.mytvshows.domain.WatchSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File

@Serializable
private data class SourcesEntry(val fetchedAtMs: Long, val sources: List<WatchSource>)

/**
 * Where each title streams (Watchmode), kept in `files/links.json` for 30 days so the free
 * plan's monthly lookups last. Keys are "tvmaze:<id>" for shows on the list and
 * "tmdb:<type>:<id>" for picks. Failures are not saved, so they are retried next time.
 */
class LinkRepository private constructor(context: Context) {

    companion object {
        private const val TAG = "LinkRepository"
        private const val MAX_AGE_MS = 30L * 24 * 60 * 60 * 1000

        @Volatile private var instance: LinkRepository? = null
        fun get(context: Context): LinkRepository =
            instance ?: synchronized(this) {
                instance ?: LinkRepository(context.applicationContext).also { instance = it }
            }
    }

    private val file = File(context.filesDir, "links.json")
    private val serializer = MapSerializer(String.serializer(), SourcesEntry.serializer())
    private val mutex = Mutex()
    private var cache: Map<String, SourcesEntry>? = null

    private suspend fun loaded(): Map<String, SourcesEntry> = cache ?: withContext(Dispatchers.IO) {
        runCatching { if (file.exists()) FeedParser.json.decodeFromString(serializer, file.readText()) else emptyMap() }
            .onFailure { Log.w(TAG, "links.json unreadable", it) }
            .getOrDefault(emptyMap())
    }.also { cache = it }

    /** Cached sources for this key, without looking anything up. */
    suspend fun cached(key: String): List<WatchSource>? = mutex.withLock {
        loaded()[key]?.takeIf { System.currentTimeMillis() - it.fetchedAtMs < MAX_AGE_MS }?.sources
    }

    /**
     * Where the title streams: from the cache, else looked up on Watchmode by IMDb id
     * (`imdbId` is only called when a lookup is needed). Null when there is no key, no IMDb id,
     * or the lookup failed.
     */
    suspend fun sources(key: String, imdbId: suspend () -> String?): List<WatchSource>? {
        cached(key)?.let { return it }
        if (!WatchmodeApi.enabled) return null
        val imdb = runCatching { imdbId() }.getOrNull() ?: return null
        val fetched = runCatching { WatchmodeApi.sourcesForImdb(imdb) }
            .onFailure { Log.w(TAG, "Watchmode lookup for $key failed", it) }
            .getOrNull() ?: return null
        mutex.withLock {
            val next = loaded() + (key to SourcesEntry(System.currentTimeMillis(), fetched))
            cache = next
            withContext(Dispatchers.IO) {
                val tmp = File(file.parentFile, file.name + ".tmp")
                tmp.writeText(FeedParser.json.encodeToString(serializer, next))
                if (!tmp.renameTo(file)) file.writeText(tmp.readText())
            }
        }
        return fetched
    }
}
