package com.dalethomas.mytvshows.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dalethomas.mytvshows.data.AddedShow
import com.dalethomas.mytvshows.data.BackdropRepository
import com.dalethomas.mytvshows.data.Episode
import com.dalethomas.mytvshows.data.LinkRepository
import com.dalethomas.mytvshows.data.PicksData
import com.dalethomas.mytvshows.data.PicksRepository
import com.dalethomas.mytvshows.domain.Pick
import com.dalethomas.mytvshows.domain.PickRatings
import com.dalethomas.mytvshows.domain.appForProvider
import com.dalethomas.mytvshows.domain.WatchSource
import com.dalethomas.mytvshows.domain.linkForApp
import com.dalethomas.mytvshows.data.Show
import com.dalethomas.mytvshows.domain.TrackerStatus
import com.dalethomas.mytvshows.data.TvMazeApi
import com.dalethomas.mytvshows.data.UserData
import com.dalethomas.mytvshows.data.UserRepository
import com.dalethomas.mytvshows.data.WatchMark
import com.dalethomas.mytvshows.domain.Service
import com.dalethomas.mytvshows.domain.autoPickApp
import com.dalethomas.mytvshows.domain.toShows
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val user = UserRepository.get(app)
    private val art = BackdropRepository.get(app)
    private val links = LinkRepository.get(app)
    private val picks = PicksRepository.get(app)

    /** "Shows Picked for You" and "Movies Picked for You", with the household's ratings. */
    val picksData: StateFlow<PicksData> = picks.data
    val picksRefreshing: StateFlow<Boolean> = picks.refreshing
    val picksEnabled: Boolean get() = picks.enabled

    /** The apps on the TV; MainScreen scans them and passes them in. */
    private var installed: List<Service> = emptyList()

    val userData: StateFlow<UserData> = user.data
    val episodes: StateFlow<Map<Long, List<Episode>>> = user.episodes
    /** TVMaze id -> backdrop image URL ("" = none). */
    val backdrops: StateFlow<Map<Long, String>> = art.urls

    /** The shows on this TV's list. */
    val shows: StateFlow<List<Show>> = combine(user.data, user.episodes) { data, eps ->
        toShows(data.added, eps, Instant.now())
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _loaded = MutableStateFlow(false)
    /** False until the saved list has been read from storage. */
    val loaded: StateFlow<Boolean> = _loaded

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing

    /** Debug demo mode: show every service tile even if not installed. */
    val showAllApps = MutableStateFlow(false)

    private var lastRefreshMs = 0L

    init {
        viewModelScope.launch {
            user.load()
            art.load()
            picks.load()
            _loaded.value = true
            refresh(force = false)
        }
    }

    /** Re-fetches episode lists from TVMaze. The Refresh button forces it; otherwise only stale lists update. */
    fun refresh(force: Boolean = true) {
        if (_refreshing.value) return
        viewModelScope.launch {
            _refreshing.value = true
            user.refreshEpisodes(user.data.value.added.map { it.tvmazeId }, force)
            lastRefreshMs = System.currentTimeMillis()
            _refreshing.value = false
        }
        refreshPicks(force)
    }

    /** New picks when forced (Refresh) or when the current batch is over 12 hours old. Runs on its own; can take a while. */
    private fun refreshPicks(force: Boolean) {
        if (!_loaded.value) return
        viewModelScope.launch { picks.refresh(user.data.value.added, installed, force) }
    }

    /** MainScreen hands over the apps it found; the first time, this also starts the picks if they're stale. */
    fun setInstalled(apps: List<Service>) {
        installed = apps
        refreshPicks(force = false)
    }

    /** Called when the app returns to the foreground: refresh if the last check is over an hour old. */
    fun refreshIfStale() {
        if (_loaded.value && System.currentTimeMillis() - lastRefreshMs > 60 * 60 * 1000L) refresh(force = false)
        else refreshPicks(force = false)
    }

    /** Loads the episode list for one show (detail screen). */
    fun loadEpisodes(show: Show) {
        val id = show.tvmaze?.id ?: return
        viewModelScope.launch { user.refreshEpisodes(listOf(id)) }
    }

    /** Looks up backdrop art for these shows (once each; cached on the TV). */
    fun loadBackdrops(shows: List<Show>) {
        val ids = shows.mapNotNull { it.tvmaze?.id }
        viewModelScope.launch { ids.forEach { art.ensure(it) } }
    }

    /** Where a show on the list streams (Watchmode, cached for 30 days). */
    private suspend fun listShowSources(tvmazeId: Long, knownImdb: String? = null): List<WatchSource>? =
        links.sources("tvmaze:$tvmazeId") { knownImdb ?: TvMazeApi.show(tvmazeId).externals?.imdb }

    /** The web address of the show's page on this app, or null to open the app's home screen. */
    suspend fun showLink(show: Show, packageName: String): String? {
        val id = show.tvmaze?.id ?: return null
        return listShowSources(id)?.let { linkForApp(it, packageName) }
    }

    /** Looks up where the show streams ahead of time, so Watch opens its page without waiting. */
    fun prefetchLink(show: Show) {
        val id = show.tvmaze?.id ?: return
        viewModelScope.launch { listShowSources(id) }
    }

    /** Where a search result streams, for picking its app when it's added. Empty when unknown. */
    suspend fun whereToWatch(result: TvMazeApi.MazeShow): List<WatchSource> =
        listShowSources(result.id, result.externals?.imdb).orEmpty()

    fun setWatched(show: Show, mark: WatchMark?) {
        viewModelScope.launch {
            user.setWatched(show.id, mark)
            // Watching an episode of a "To watch" show means we started it.
            val entry = user.data.value.added.firstOrNull { it.showId == show.id }
            if (mark != null && entry != null && entry.status == TrackerStatus.TO_WATCH.id) user.setStatus(entry.tvmazeId, TrackerStatus.WATCHING)
        }
    }

    fun addShow(result: TvMazeApi.MazeShow, app: Service, status: TrackerStatus = TrackerStatus.WATCHING) {
        viewModelScope.launch {
            user.addShow(AddedShow(result.id, result.name, app.name, result.posterUrl, System.currentTimeMillis(), status = status.id, appPackage = app.packageName))
            user.refreshEpisodes(listOf(result.id))
        }
    }

    fun setApp(tvmazeId: Long, app: Service) {
        viewModelScope.launch { user.setApp(tvmazeId, app.name, app.packageName) }
    }

    fun setStatus(tvmazeId: Long, status: TrackerStatus) {
        viewModelScope.launch { user.setStatus(tvmazeId, status) }
    }

    fun removeShow(tvmazeId: Long) {
        viewModelScope.launch {
            val title = user.data.value.added.firstOrNull { it.tvmazeId == tvmazeId }?.title.orEmpty()
            user.removeAdded(tvmazeId)
            // A show taken off the list is never picked again.
            picks.recordRemoved(tvmazeId, title)
        }
    }

    /** Not for us, Loved, Liked or Meh: the pick leaves its row and shapes the next batch. */
    fun ratePick(p: Pick, rating: String) {
        viewModelScope.launch { picks.rate(p, rating) }
    }

    /** Installed apps that carry this pick, best first. */
    fun appsForPick(p: Pick): List<Service> = p.providers.mapNotNull { appForProvider(it, installed) }.distinct()

    /** The web address of the pick's page in this app (Watchmode, looked up on press and cached). */
    suspend fun pickLink(p: Pick, packageName: String): String? =
        links.sources("tmdb:${p.type.name.lowercase()}:${p.tmdbId}") { p.imdbId }?.let { linkForApp(it, packageName) }

    sealed interface WantResult {
        /** Added to the list as To watch, on this app. */
        data class Added(val app: Service) : WantResult
        /** Found, but the app has to ask which app it's watched on. */
        data class AskApp(val show: TvMazeApi.MazeShow, val apps: List<Service>) : WantResult
        /** TVMaze doesn't have it, so it can't go on the list. */
        data object NotFound : WantResult
    }

    /**
     * "Want to watch" on a show pick: finds it on TVMaze and adds it to the list as To watch.
     * The app is picked automatically when exactly one installed app carries it.
     */
    suspend fun wantShow(p: Pick): WantResult {
        val maze = p.imdbId?.let { TvMazeApi.lookupByImdb(it) }
            ?: runCatching { TvMazeApi.search(p.title) }.getOrDefault(emptyList()).firstOrNull {
                it.name.equals(p.title, ignoreCase = true) && (p.year == null || it.year == null || it.year == p.year)
            }
            ?: return WantResult.NotFound
        val carriers = appsForPick(p)
        val app = carriers.singleOrNull() ?: autoPickApp(maze.channel, installed).takeIf { carriers.isEmpty() }
        return if (app != null) {
            addWantedShow(p, maze, app)
            WantResult.Added(app)
        } else {
            WantResult.AskApp(maze, carriers + (installed - carriers.toSet()))
        }
    }

    /** Puts a show pick on the list as To watch and marks the pick "On your list". */
    fun addWantedShow(p: Pick, maze: TvMazeApi.MazeShow, app: Service) {
        addShow(maze, app, TrackerStatus.TO_WATCH)
        viewModelScope.launch { picks.rate(p, PickRatings.WANT) }
    }
}
