package com.dalethomas.mytvshows.data

import android.content.Context
import android.util.Log
import com.dalethomas.mytvshows.domain.Pick
import com.dalethomas.mytvshows.domain.PickRating
import com.dalethomas.mytvshows.domain.PickRatings
import com.dalethomas.mytvshows.domain.PickType
import com.dalethomas.mytvshows.domain.Service
import com.dalethomas.mytvshows.domain.Taste
import com.dalethomas.mytvshows.domain.TasteSignal
import com.dalethomas.mytvshows.domain.TrackerStatus
import com.dalethomas.mytvshows.domain.applyAnswer
import com.dalethomas.mytvshows.domain.eligible
import com.dalethomas.mytvshows.domain.fillBatch
import com.dalethomas.mytvshows.domain.keyOf
import com.dalethomas.mytvshows.domain.normalizeGenres
import com.dalethomas.mytvshows.domain.rank
import com.dalethomas.mytvshows.domain.serviceForProvider
import com.dalethomas.mytvshows.domain.verbFor
import com.dalethomas.mytvshows.domain.weightFor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** Everything about the picks, saved in `files/picks.json`. */
@Serializable
data class PicksData(
    val ratings: List<PickRating> = emptyList(),
    val shows: List<Pick> = emptyList(),
    val movies: List<Pick> = emptyList(),
    val generatedAtMs: Long = 0,
    /** Pick key -> when it was last in a batch; titles shown in the last 3 days sit out. */
    val shownAtMs: Map<String, Long> = emptyMap(),
    /** TVMaze id of a list show -> its TMDB id (0 = TMDB doesn't have it). */
    val tmdbForTvmaze: Map<Long, Long> = emptyMap(),
    /** TVMaze id of a list show -> its TMDB genres and keywords, for taste. */
    val listInfo: Map<Long, Pick> = emptyMap(),
) {
    fun ratingOf(p: Pick): String? = ratings.lastOrNull { it.key == p.key }?.rating
}

/**
 * Makes "Shows Picked for You" and "Movies Picked for You": TMDB finds and filters candidates,
 * the rules rank them, Claude chooses from the top 50 of each type (the rules fill in when it
 * can't). A new batch is made on Refresh, or when the current one is over 12 hours old.
 */
class PicksRepository private constructor(context: Context) {

    companion object {
        private const val TAG = "PicksRepository"
        private const val BATCH_MAX_AGE_MS = 12L * 60 * 60 * 1000
        private const val SIT_OUT_MS = 3L * 24 * 60 * 60 * 1000
        private const val FORGET_SHOWN_MS = 30L * 24 * 60 * 60 * 1000
        private const val SHORTLIST = 50
        private const val DETAILS_PER_TYPE = 80

        @Volatile private var instance: PicksRepository? = null
        fun get(context: Context): PicksRepository =
            instance ?: synchronized(this) {
                instance ?: PicksRepository(context.applicationContext).also { instance = it }
            }
    }

    private val file = File(context.filesDir, "picks.json")
    private val mutex = Mutex()
    private val running = AtomicBoolean(false)

    private val _data = MutableStateFlow(PicksData())
    val data: StateFlow<PicksData> = _data

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing

    val enabled: Boolean get() = TmdbApi.enabled

    suspend fun load() = withContext(Dispatchers.IO) {
        runCatching { if (file.exists()) _data.value = FeedParser.json.decodeFromString(PicksData.serializer(), file.readText()) }
            .onFailure { Log.w(TAG, "picks.json unreadable", it) }
    }

    private suspend fun edit(transform: (PicksData) -> PicksData) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val next = transform(_data.value)
            _data.value = next
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(FeedParser.json.encodeToString(PicksData.serializer(), next))
            if (!tmp.renameTo(file)) file.writeText(tmp.readText())
        }
    }

    /** Saves a rating. The pick leaves its row, except "Want to watch", which stays marked. */
    suspend fun rate(p: Pick, rating: String) = edit { d ->
        val entry = PickRating(p.tmdbId, p.type, p.title, rating, System.currentTimeMillis(), p.genres, p.keywordIds)
        val keep: (Pick) -> Boolean = { it.key != p.key || rating == PickRatings.WANT }
        d.copy(ratings = d.ratings.filterNot { it.key == p.key } + entry, shows = d.shows.filter(keep), movies = d.movies.filter(keep))
    }

    /** A show taken off the list is never picked again (no effect on taste). */
    suspend fun recordRemoved(tvmazeId: Long, title: String) {
        val tmdb = _data.value.tmdbForTvmaze[tvmazeId]?.takeIf { it > 0 } ?: return
        val info = _data.value.listInfo[tvmazeId]
        edit { d ->
            d.copy(ratings = d.ratings.filterNot { it.key == keyOf(PickType.SHOW, tmdb) } +
                PickRating(tmdb, PickType.SHOW, title, PickRatings.REMOVED, System.currentTimeMillis(), info?.genres.orEmpty(), info?.keywordIds.orEmpty()))
        }
    }

    /**
     * Makes a new batch when forced or when the current one is over 12 hours old. Never throws:
     * on any failure the current batch stays.
     */
    suspend fun refresh(added: List<AddedShow>, installed: List<Service>, force: Boolean) {
        if (!enabled) return
        if (!force && System.currentTimeMillis() - _data.value.generatedAtMs < BATCH_MAX_AGE_MS) return
        if (!running.compareAndSet(false, true)) return
        _refreshing.value = true
        try {
            makeBatch(added, installed)
        } catch (e: Exception) {
            Log.w(TAG, "New picks failed; keeping the current ones", e)
        } finally {
            _refreshing.value = false
            running.set(false)
        }
    }

    private suspend fun makeBatch(added: List<AddedShow>, installed: List<Service>) = coroutineScope {
        val now = System.currentTimeMillis()
        val d0 = _data.value

        // 1. List shows on TMDB (looked up once each).
        val tmdbFor = d0.tmdbForTvmaze.toMutableMap()
        val listInfo = d0.listInfo.toMutableMap()
        for (a in added.filter { it.tvmazeId !in tmdbFor }) {
            runCatching {
                val imdb = TvMazeApi.show(a.tvmazeId).externals?.imdb
                val found = imdb?.let { TmdbApi.findByImdb(it) }?.takeIf { it.first == PickType.SHOW }?.second
                tmdbFor[a.tvmazeId] = found ?: 0L
                found?.let { TmdbApi.details(PickType.SHOW, it) }?.let { listInfo[a.tvmazeId] = it }
            }.onFailure { Log.w(TAG, "TMDB match for ${a.title} failed", it) }
        }
        val onList = added.mapNotNull { tmdbFor[it.tvmazeId]?.takeIf { id -> id > 0 } }.toSet()

        // 2. Taste: list shows by status, plus rated picks (shows now on the list count once, by status).
        val listSignals = added.mapNotNull { a ->
            val info = listInfo[a.tvmazeId] ?: return@mapNotNull null
            val status = TrackerStatus.of(a.status).id
            TasteSignal(PickType.SHOW, a.title, weightFor(status), info.genres, info.keywordIds, verbFor(status))
        }
        val ratingSignals = d0.ratings
            .filter { it.rating != PickRatings.REMOVED && !(it.type == PickType.SHOW && it.tmdbId in onList) }
            .map { TasteSignal(it.type, it.title, weightFor(it.rating), it.genres, it.keywordIds, verbFor(it.rating)) }
        val signals = listSignals + ratingSignals
        val taste = Taste(signals)

        // Seeds for "if you liked this": positively rated titles with a TMDB id, best first.
        val seeds: List<Pair<PickType, Long>> = (
            added.mapNotNull { a ->
                val id = tmdbFor[a.tvmazeId]?.takeIf { it > 0 } ?: return@mapNotNull null
                Triple(PickType.SHOW, id, weightFor(TrackerStatus.of(a.status).id))
            } + d0.ratings.map { Triple(it.type, it.tmdbId, weightFor(it.rating)) }
            ).filter { it.third > 0 }.sortedByDescending { it.third }.map { it.first to it.second }

        val countsProvider: (String) -> Boolean = { name ->
            serviceForProvider(name) != null || installed.any { it.name.equals(name.trim(), ignoreCase = true) }
        }
        val excluded = d0.ratings.map { it.key }.toSet() + d0.shownAtMs.filter { now - it.value < SIT_OUT_MS }.keys

        // 3. Candidates per type: recommendations of the seeds, then popular titles in the best genres.
        suspend fun candidates(type: PickType): Pair<List<Pick>, Map<String, Int>> {
            val recCount = HashMap<String, Int>()
            val ids = LinkedHashSet<Long>()
            for ((_, id) in seeds.filter { it.first == type }.take(10)) {
                runCatching { TmdbApi.recommendations(type, id) }.getOrDefault(emptyList()).forEach {
                    recCount.merge(keyOf(type, it), 1, Int::plus); ids += it
                }
            }
            val genreIds = TmdbApi.genreIds(type)
            val genreScore = genreIds.keys.associateWith { name ->
                normalizeGenres(listOf(name)).sumOf { g -> taste.score(Pick(0, type, "", genres = listOf(g))) }
            }
            val topGenres = genreScore.entries.filter { it.value > 0 }.sortedByDescending { it.value }.take(3).mapNotNull { genreIds[it.key] }
            val providers = TmdbApi.providerIds(type).filterKeys(countsProvider).values.toList()
            for (page in 1..2) ids += runCatching { TmdbApi.discover(type, topGenres, providers, page) }.getOrDefault(emptyList())
            val wanted = ids.filter { id -> keyOf(type, id) !in excluded && !(type == PickType.SHOW && id in onList) }
                .sortedByDescending { recCount[keyOf(type, it)] ?: 0 }
                .take(DETAILS_PER_TYPE)
            val gate = Semaphore(6)
            val details = wanted.map { id ->
                async { gate.withPermit { runCatching { TmdbApi.details(type, id) }.getOrNull() } }
            }.awaitAll().filterNotNull()
            return details to recCount
        }

        val (showCands, showRecs) = candidates(PickType.SHOW)
        val (movieCands, movieRecs) = candidates(PickType.MOVIE)

        // 4. Filter and rank.
        val rankedShows = rank(showCands.filter { eligible(it, onList, excluded, countsProvider) }, taste, showRecs)
        val rankedMovies = rank(movieCands.filter { eligible(it, onList, excluded, countsProvider) }, taste, movieRecs)

        // 5. Claude chooses from the shortlists; the rules fill in.
        val shortShows = rankedShows.take(SHORTLIST)
        val shortMovies = rankedMovies.take(SHORTLIST)
        val answer = ClaudePicker.pick(signals, shortShows, shortMovies)
        val (claudeShows, claudeMovies) = answer?.let { applyAnswer(it, shortShows, shortMovies) } ?: (emptyList<Pick>() to emptyList())

        val shows = fillBatch(claudeShows, rankedShows, signals)
        val movies = fillBatch(claudeMovies, rankedMovies, signals)
        if (shows.isEmpty() && movies.isEmpty() && (d0.shows.isNotEmpty() || d0.movies.isNotEmpty())) {
            Log.w(TAG, "No new picks found; keeping the current ones")
            return@coroutineScope
        }

        edit { d ->
            // Movies marked "Want to watch" stay at the front until rated Seen it or Not for us.
            val wantKeys = d.ratings.filter { it.rating == PickRatings.WANT }.map { it.key }.toSet()
            val keptMovies = d.movies.filter { it.key in wantKeys }
            // Anything rated while this batch was being made stays out.
            val rated = d.ratings.map { it.key }.toSet()
            val shown = (d.shownAtMs.filter { now - it.value < FORGET_SHOWN_MS } + (shows + movies).associate { it.key to now })
            d.copy(
                shows = shows.filterNot { it.key in rated },
                movies = keptMovies + movies.filterNot { m -> m.key in rated },
                generatedAtMs = now,
                shownAtMs = shown,
                tmdbForTvmaze = tmdbFor,
                listInfo = listInfo,
            )
        }
        Log.i(TAG, "New picks: ${shows.size} shows, ${movies.size} movies (Claude: ${answer != null})")
    }
}
