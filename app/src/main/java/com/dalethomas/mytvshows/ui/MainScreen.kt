package com.dalethomas.mytvshows.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import com.dalethomas.mytvshows.domain.Service
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ProvideTextStyle
import androidx.tv.material3.Text
import com.dalethomas.mytvshows.data.InstalledApps
import com.dalethomas.mytvshows.data.Poster
import com.dalethomas.mytvshows.data.Show
import com.dalethomas.mytvshows.data.TvMaze
import com.dalethomas.mytvshows.domain.Pick
import com.dalethomas.mytvshows.domain.PickRatings
import com.dalethomas.mytvshows.domain.PickType
import com.dalethomas.mytvshows.domain.TrackerStatus
import com.dalethomas.mytvshows.domain.Services
import com.dalethomas.mytvshows.domain.groupByDay
import com.dalethomas.mytvshows.domain.groupByService
import com.dalethomas.mytvshows.domain.groupRows
import com.dalethomas.mytvshows.domain.unwatchedCounts
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class Tab(val label: String) { HOME("Home"), SERVICES("By service"), UPCOMING("Coming up") }

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun MainScreen(vm: MainViewModel) {
    val context = LocalContext.current
    val loaded by vm.loaded.collectAsState()
    val refreshing by vm.refreshing.collectAsState()
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var heroId by rememberSaveable { mutableStateOf<String?>(null) }
    // Key of the focused pick; while set, the hero shows the pick instead of a show.
    var heroPickKey by remember { mutableStateOf<String?>(null) }
    // The pick whose own page is open (OK on its poster), over Home.
    var openPickKey by remember { mutableStateOf<String?>(null) }
    // Back from a pick's page: focus goes to this poster each time the signal goes up.
    var pickFocusKey by remember { mutableStateOf<String?>(null) }
    var pickFocusSignal by remember { mutableStateOf(0) }
    // Puts focus back on the open pick's page (after "Which app?" closes).
    var pickPageFocus by remember { mutableStateOf(0) }
    // A show pick whose app has to be asked for ("Want to watch").
    var wanting by remember { mutableStateOf<Pair<Pick, MainViewModel.WantResult.AskApp>?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var refocusHero by remember { mutableStateOf(0) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var changingAppFor by rememberSaveable { mutableStateOf<Long?>(null) }
    val zone = remember { ZoneId.systemDefault() }
    val firstFocus = remember { FocusRequester() }

    // Labels like "Today" are relative, so re-render every minute.
    val now by produceState(Instant.now()) {
        while (true) { delay(60_000); value = Instant.now() }
    }
    val showAllApps by vm.showAllApps.collectAsState()
    // Every app on the TV (debug demo mode pretends all recognized services are installed).
    val installed = remember(showAllApps) { if (showAllApps) Services.all else InstalledApps.scan(context) }
    val shows by vm.shows.collectAsState()
    val userData by vm.userData.collectAsState()
    val episodes by vm.episodes.collectAsState()
    val backdrops by vm.backdrops.collectAsState()
    val unwatched = remember(shows, userData, episodes, now) { unwatchedCounts(shows, userData.watched, episodes, now) }
    val rows = remember(shows, now, unwatched) { groupRows(shows, now, unwatched) }
    // Apps stay hidden until a show on the list is watched there.
    val usedApps = remember(installed, shows) { installed.filter { app -> shows.any { app in Services.forShow(it, listOf(app)) } } }
    val selected: Show? = shows.firstOrNull { it.id == selectedId }
    val picksData by vm.picksData.collectAsState()
    val picksRefreshing by vm.picksRefreshing.collectAsState()
    val heroPick = heroPickKey?.let { k -> (picksData.shows + picksData.movies).firstOrNull { it.key == k } }
    val openPick = openPickKey?.let { k -> (picksData.shows + picksData.movies).firstOrNull { it.key == k } }
    val hero: Show? = rows.flatMap { it.shows }.let { all -> all.firstOrNull { it.id == heroId } ?: all.firstOrNull() }

    LaunchedEffect(installed) { vm.setInstalled(installed) }
    LaunchedEffect(note) { if (note != null) { delay(4_000); note = null } }
    // A rated pick leaves its row; put focus back on the hero's main button.
    LaunchedEffect(refocusHero) { if (refocusHero > 0) { delay(50); runCatching { firstFocus.requestFocus() } } }

    // Leaving a pick's page: back to its poster, or (when it left the row) the poster next to it.
    fun closePickPage(focusKey: String?) {
        openPickKey = null
        if (focusKey != null) { heroPickKey = focusKey; pickFocusKey = focusKey; pickFocusSignal++ }
        else { heroPickKey = null; refocusHero++ }
    }
    // A new batch can replace the open pick; go back to Home then.
    LaunchedEffect(openPickKey != null && openPick == null) { if (openPickKey != null && openPick == null) closePickPage(null) }

    BackHandler(enabled = selected != null || adding || wanting != null || openPickKey != null) {
        when {
            wanting != null -> { wanting = null; if (openPickKey != null) pickPageFocus++ else refocusHero++ }
            openPickKey != null -> closePickPage(openPickKey)
            changingAppFor != null -> changingAppFor = null
            selected != null -> selectedId = null
            else -> adding = false
        }
    }

    LaunchedEffect(selected?.id) { selected?.let { vm.loadEpisodes(it); vm.loadBackdrops(listOf(it)); vm.prefetchLink(it) } }
    // Focus moves quickly along a row; only fetch art and episodes once it settles on a show.
    LaunchedEffect(hero?.id) { hero?.let { delay(300); vm.loadBackdrops(listOf(it)); vm.loadEpisodes(it); vm.prefetchLink(it) } }
    LaunchedEffect(loaded, tab, selected == null, adding, hero == null) {
        if (loaded && selected == null && !adding && tab == Tab.HOME) runCatching { firstFocus.requestFocus() }
    }

    val clock = DateTimeFormatter.ofPattern("EEE h:mm a", Locale.US)
    val footer = "Your list is saved on this TV · Data from TVMaze (CC BY-SA)" + if (vm.picksEnabled)
        "\nMovie and show info from TMDB. Streaming availability from JustWatch via TMDB. Links from Watchmode. " +
            "This product uses the TMDB API but is not endorsed or certified by TMDB." else ""

    val scope = rememberCoroutineScope()
    val openShowAction: (Show, Service?) -> Unit = { show, app ->
        scope.launch {
            val url = app?.let { vm.showLink(show, it.packageName) }
            openShow(context, url, app?.packageName, show.title)
        }
    }

    val pickRows = PickRows(
        shows = picksData.shows,
        movies = picksData.movies,
        refreshing = picksRefreshing,
        ratingOf = { picksData.ratingOf(it) },
        appFor = { vm.appsForPick(it).firstOrNull() },
        onFocus = { heroPickKey = it.key },
        onOpen = { heroPickKey = it.key; openPickKey = it.key },
        focusKey = pickFocusKey,
        focusSignal = pickFocusSignal,
        onFocusMissed = { heroPickKey = null; refocusHero++ },
    )
    val watchPick: (Pick) -> Unit = { p ->
        val app = vm.appsForPick(p).firstOrNull()
        scope.launch {
            val url = app?.let { vm.pickLink(p, it.packageName) }
            openShow(context, url, app?.packageName, p.title)
        }
    }
    val wantPick: (Pick) -> Unit = { p ->
        if (p.type == PickType.MOVIE) {
            vm.ratePick(p, PickRatings.WANT)
            note = "Saved. It stays at the front of Movies Picked for You."
        } else scope.launch {
            when (val r = vm.wantShow(p)) {
                is MainViewModel.WantResult.Added -> note = "Added to Start something new"
                is MainViewModel.WantResult.AskApp -> wanting = p to r
                MainViewModel.WantResult.NotFound -> note = "Couldn't find this show's episode list, so it can't go on your list."
            }
        }
    }
    // Not for us / Seen it: the pick leaves its row, so close its page and focus the poster beside it.
    val ratePick: (Pick, String) -> Unit = { p, rating ->
        val row = if (p.type == PickType.SHOW) picksData.shows else picksData.movies
        val i = row.indexOfFirst { it.key == p.key }
        val beside = (row.getOrNull(i + 1) ?: row.getOrNull(i - 1))?.key
        vm.ratePick(p, rating)
        note = if (rating == PickRatings.NOT_FOR_US) "Got it. It won't be picked again." else "Thanks. That helps the next picks."
        closePickPage(beside)
    }

    CompositionLocalProvider(LocalOpenShow provides openShowAction) {
    ProvideTextStyle(TextStyle(fontFamily = Manrope)) {
        Box(Modifier.fillMaxSize()) {
            val changing = changingAppFor?.let { id -> userData.added.firstOrNull { it.tvmazeId == id } }
            if (selected != null && changing != null) {
                val current = installed.filter { it.packageName == changing.appPackage }
                Box(Modifier.fillMaxSize().background(Palette.Ground).padding(horizontal = 48.dp, vertical = 40.dp)) {
                    val pickFocus = remember { FocusRequester() }
                    LaunchedEffect(Unit) { runCatching { pickFocus.requestFocus() } }
                    AppPicker(
                        show = selected,
                        meta = "Now: ${changing.platform}",
                        question = "Which app do you watch it on?",
                        apps = current + (installed - current.toSet()),
                        firstFocus = pickFocus,
                        onPick = { vm.setApp(changing.tvmazeId, it); changingAppFor = null },
                        onCancel = { changingAppFor = null },
                    )
                }
            } else if (selected != null) {
                val entry = userData.added.firstOrNull { it.showId == selected.id }
                DetailScreen(
                    show = selected,
                    installed = installed,
                    episodes = selected.tvmaze?.id?.let { episodes[it] },
                    mark = userData.watched[selected.id],
                    backdrop = selected.tvmaze?.id?.let { backdrops[it] },
                    now = now,
                    zone = zone,
                    onSetWatched = { vm.setWatched(selected, it) },
                    onRemove = entry?.let { e -> { vm.removeShow(e.tvmazeId); selectedId = null } },
                    onBack = { selectedId = null },
                    extra = {
                        if (entry != null) {
                            WatchOn(entry.platform) { changingAppFor = entry.tvmazeId }
                            // "Not for us" is "Remove from my list" here.
                            StatusPicker(TrackerStatus.of(entry.status), TrackerStatus.entries - TrackerStatus.NOT_FOR_US) { vm.setStatus(entry.tvmazeId, it) }
                        }
                    },
                )
            } else if (adding) {
                AddShowScreen(
                    trackedMazeIds = shows.mapNotNull { it.tvmaze?.id }.toSet(),
                    installed = installed,
                    onAdd = { show, app -> vm.addShow(show, app); adding = false; tab = Tab.HOME },
                    onBack = { adding = false },
                    whereToWatch = vm::whereToWatch,
                )
            } else {
                CinematicBackdrop(if (tab == Tab.HOME) (if (heroPick != null) heroPick.backdropUrl else hero?.tvmaze?.id?.let { backdrops[it] }) else null)
                Column(Modifier.fillMaxSize()) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 48.dp, end = 48.dp, top = 18.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("My TV Shows", color = Palette.Text, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(end = 18.dp))
                        Tab.entries.forEach { t -> TopTab(t.label, selected = tab == t, onClick = { tab = t }) }
                        Box(Modifier.weight(1f))
                        Pill("+ Add", onClick = { adding = true })
                        Pill(if (refreshing) "Refreshing..." else "Refresh", onClick = { vm.refresh() })
                        Text(now.atZone(zone).format(clock), color = Palette.Muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(start = 8.dp))
                    }

                    when {
                        !loaded -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("Loading your shows...", color = Palette.Muted, fontSize = 16.sp)
                        }
                        tab == Tab.HOME -> HomeScreen(
                            rows = rows,
                            hero = hero,
                            installed = usedApps,
                            now = now,
                            zone = zone,
                            unwatched = unwatched,
                            episodes = episodes,
                            watched = userData.watched,
                            footer = footer,
                            firstFocus = firstFocus,
                            picks = pickRows,
                            heroPick = heroPick,
                            onHero = { heroId = it.id; heroPickKey = null },
                            onSetWatched = { show, mark -> vm.setWatched(show, mark) },
                            onAdd = { adding = true },
                            onShow = { selectedId = it.id },
                        )
                        tab == Tab.SERVICES -> ServicesScreen(groupByService(shows, now, unwatched, others = usedApps), now, zone, unwatched, footer) { selectedId = it.id }
                        else -> ComingUpScreen(
                            days = groupByDay(shows, episodes, now, zone),
                            backdrops = backdrops,
                            now = now,
                            zone = zone,
                            footer = footer,
                            onVisible = { vm.loadBackdrops(it) },
                            onShow = { selectedId = it.id },
                        )
                    }
                }
            }
            if (openPick != null && selected == null && !adding) {
                PickPage(
                    pick = openPick,
                    rating = picksData.ratingOf(openPick),
                    app = vm.appsForPick(openPick).firstOrNull(),
                    onWatch = { watchPick(openPick) },
                    onWant = { wantPick(openPick) },
                    onRate = { ratePick(openPick, it) },
                    refocus = pickPageFocus,
                )
            }
            // "Which app?" for a show pick, over its page, so Home keeps its place underneath.
            val asking = wanting
            if (asking != null && selected == null && !adding) {
                val (p, ask) = asking
                Box(Modifier.fillMaxSize().focusProperties { exit = { FocusRequester.Cancel } }.focusGroup().background(Palette.Ground).padding(horizontal = 48.dp, vertical = 40.dp)) {
                    val pickFocus = remember { FocusRequester() }
                    LaunchedEffect(Unit) { runCatching { pickFocus.requestFocus() } }
                    AppPicker(
                        show = Show(id = p.key, title = p.title, tvmaze = TvMaze(name = p.title, poster = p.posterUrl?.let { Poster(medium = it) })),
                        meta = listOfNotNull(p.year, p.rating, p.providers.firstOrNull()).joinToString(" · "),
                        question = if (ask.apps.isNotEmpty() && vm.appsForPick(p).size > 1) "It's on more than one of your apps. Which one do you use?"
                            else "Which app do you watch it on?",
                        apps = ask.apps,
                        firstFocus = pickFocus,
                        onPick = { app ->
                            vm.addWantedShow(p, ask.show, app)
                            wanting = null
                            note = "Added to Start something new"
                            if (openPickKey != null) pickPageFocus++ else refocusHero++
                        },
                        onCancel = { wanting = null; if (openPickKey != null) pickPageFocus++ else refocusHero++ },
                    )
                }
            }
            // Short confirmations ("Added to Start something new"), over whatever screen is showing.
            note?.let { n ->
                Text(n, color = Palette.Ground, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp)
                        .background(Palette.Accent, androidx.compose.foundation.shape.RoundedCornerShape(50))
                        .padding(horizontal = 18.dp, vertical = 9.dp))
            }
        }
    }
    }
}

/** The app this show opens in, with a way to change it. */
@Composable
private fun WatchOn(appName: String, onChange: () -> Unit) {
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        SectionTitle("WATCH ON")
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(appName, color = Palette.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Pill("Change app", onClick = onChange)
        }
    }
}

