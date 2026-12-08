package com.dalethomas.mytvshows.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import androidx.tv.material3.Text
import com.dalethomas.mytvshows.data.Poster
import com.dalethomas.mytvshows.data.Show
import com.dalethomas.mytvshows.data.TvMaze
import com.dalethomas.mytvshows.domain.Pick
import com.dalethomas.mytvshows.domain.PickRatings
import com.dalethomas.mytvshows.domain.PickType
import com.dalethomas.mytvshows.domain.Service

/** What the household has said about a pick that is still showing (only "Want to watch" keeps one in its row). */
fun Pick.isWanted(rating: String?) = rating == PickRatings.WANT

/** Poster caption: "PG · Netflix", or "Want to watch" / "On your list" once marked. */
fun pickCaption(p: Pick, rating: String?, app: Service?): String = when {
    p.isWanted(rating) && p.type == PickType.SHOW -> "On your list"
    p.isWanted(rating) -> "Want to watch"
    else -> listOfNotNull(p.rating, app?.name ?: p.providers.firstOrNull()).joinToString(" · ")
}

/** A minimal Show so picks can reuse the poster components. */
private fun Pick.asPreviewShow() = Show(
    id = key,
    title = title,
    tvmaze = TvMaze(name = title, poster = posterUrl?.let { Poster(medium = it) }),
)

/** Poster in "Shows / Movies Picked for You". Focus puts the pick in the hero. */
@Composable
fun PickPoster(
    pick: Pick,
    caption: String,
    highlighted: Boolean,
    modifier: Modifier = Modifier,
    onFocus: () -> Unit,
    onClick: () -> Unit,
) {
    PosterTile(
        show = pick.asPreviewShow(),
        caption = caption,
        captionHighlighted = highlighted,
        badge = 0,
        modifier = modifier,
        onFocus = onFocus,
        onClick = onClick,
    )
}

/**
 * A pick's title, why it was picked and the age note. On Home ([firstFocus] null) it is a
 * preview of the focused poster; on the pick's own page ([expanded]) it adds Watch / Want to
 * watch / Not for us / Seen it. Seen it swaps the buttons for Loved / Liked / Meh / Back.
 */
@Composable
fun PickHero(
    pick: Pick,
    rating: String?,
    app: Service?,
    firstFocus: FocusRequester? = null,
    expanded: Boolean = false,
    onWatch: () -> Unit = {},
    onWant: () -> Unit = {},
    onRate: (String) -> Unit = {},
) {
    var seenIt by remember(pick.key) { mutableStateOf(false) }
    // Back from the Seen it panel puts focus on the main button again.
    var backFromSeenIt by remember(pick.key) { mutableStateOf(false) }
    LaunchedEffect(seenIt, backFromSeenIt) { if (!seenIt && backFromSeenIt) runCatching { firstFocus?.requestFocus() } }
    val wanted = pick.isWanted(rating)
    val eyebrow = "PICKED FOR YOU · " + if (pick.type == PickType.MOVIE) "MOVIE" else "SHOW"

    Column(Modifier.width(if (expanded) 620.dp else 500.dp), verticalArrangement = Arrangement.spacedBy(if (expanded) 10.dp else 7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Box(Modifier.size(5.dp).background(Palette.Accent, RoundedCornerShape(50)))
            Text(eyebrow, color = Palette.Accent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.3.sp, maxLines = 1)
        }
        Text(
            pick.title,
            color = Palette.Text,
            fontSize = when { pick.title.length <= 12 -> 44.sp; pick.title.length <= 20 -> 36.sp; else -> 28.sp },
            lineHeight = when { pick.title.length <= 12 -> 44.sp; pick.title.length <= 20 -> 36.sp; else -> 30.sp },
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-1).sp,
            maxLines = if (pick.title.length <= 20) 1 else 2,
            overflow = TextOverflow.Ellipsis,
        )
        val details = listOfNotNull(pick.year, pick.rating, pick.length, app?.name ?: pick.providers.firstOrNull())
        if (details.isNotEmpty()) {
            Text(details.joinToString("  ·  "), color = Color(0xFFD8D4CB), fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }

        if (seenIt) {
            SeenItPanel(
                onRate = { seenIt = false; onRate(it) },
                onBack = { seenIt = false; backFromSeenIt = true },
            )
            return@Column
        }

        if (pick.reason.isNotBlank()) {
            Text(pick.reason, color = Palette.Text, fontSize = if (expanded) 14.sp else 12.sp, fontWeight = FontWeight.SemiBold,
                maxLines = if (expanded) 2 else 1, overflow = TextOverflow.Ellipsis)
        }
        if (expanded) {
            if (pick.ageNote.isNotBlank()) {
                Text(pick.ageNote, color = Palette.Accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (pick.overview.isNotBlank()) {
                Text(pick.overview, color = Palette.Muted, fontSize = 12.sp, lineHeight = 17.sp, maxLines = 5, overflow = TextOverflow.Ellipsis)
            }
        } else {
            val note = listOf(pick.ageNote, pick.overview).filter { it.isNotBlank() }.joinToString("  ")
            if (note.isNotBlank()) {
                Text(note, color = Palette.Muted, fontSize = 10.sp, lineHeight = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }

        if (firstFocus == null) {
            Text("Press OK to watch it, save it or rate it", color = Palette.Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 6.dp))
            return@Column
        }

        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Pill(
                if (app != null) "Watch on ${app.name}" else "Find on Google TV",
                selected = true, large = true, modifier = Modifier.focusRequester(firstFocus), onClick = onWatch,
            )
            val wantLabel = when {
                wanted && pick.type == PickType.SHOW -> "On your list"
                wanted -> "Saved for later"
                else -> "Want to watch"
            }
            Pill(wantLabel, large = true, onClick = { if (!wanted) onWant() })
            Pill("Not for us", large = true, onClick = { onRate(PickRatings.NOT_FOR_US) })
            Pill("Seen it", large = true, onClick = { seenIt = true })
        }
    }
}

/** "You've seen it. How was it?" Loved / Liked / Meh, or Back to the pick. */
@Composable
private fun SeenItPanel(onRate: (String) -> Unit, onBack: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("You've seen it. How was it?", color = Palette.Text, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold)
        Text("It won't be picked again. Your answer shapes the next batch of picks.", color = Palette.Muted, fontSize = 10.sp)
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Pill("Loved", large = true, modifier = Modifier.focusRequester(focus), onClick = { onRate(PickRatings.LOVED) })
            Pill("Liked", large = true, onClick = { onRate(PickRatings.LIKED) })
            Pill("Meh", large = true, onClick = { onRate(PickRatings.MEH) })
            Pill("Back", large = true, onClick = onBack)
        }
    }
}

/** Everything Home needs for the two pick rows and the pick preview. */
class PickRows(
    val shows: List<Pick>,
    val movies: List<Pick>,
    val refreshing: Boolean,
    val ratingOf: (Pick) -> String?,
    val appFor: (Pick) -> Service?,
    val onFocus: (Pick) -> Unit,
    /** OK on a poster: opens the pick's own page. */
    val onOpen: (Pick) -> Unit,
    /** Home puts focus on this pick's poster each time [focusSignal] goes up (back from its page). */
    val focusKey: String? = null,
    val focusSignal: Int = 0,
    /** That poster couldn't take focus (scrolled away or gone). */
    val onFocusMissed: () -> Unit = {},
) {
    companion object {
        val None = PickRows(emptyList(), emptyList(), false, { null }, { null }, {}, {})
    }
}

/**
 * A pick's own page, over Home: the full reason, age note and summary, with the buttons.
 * Focus stays on this page until Back.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun PickPage(
    pick: Pick,
    rating: String?,
    app: Service?,
    onWatch: () -> Unit,
    onWant: () -> Unit,
    onRate: (String) -> Unit,
    /** Goes up when something that covered this page closes; focus comes back to it. */
    refocus: Int = 0,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(pick.key, refocus) { if (refocus > 0) delay(50); runCatching { focus.requestFocus() } }
    Box(Modifier.fillMaxSize().focusProperties { exit = { FocusRequester.Cancel } }.focusGroup()) {
        CinematicBackdrop(pick.backdropUrl)
        Column(Modifier.align(Alignment.CenterStart).padding(start = 48.dp, end = 48.dp)) {
            PickHero(pick, rating, app, firstFocus = focus, expanded = true, onWatch = onWatch, onWant = onWant, onRate = onRate)
        }
        Text("Back returns to the picks", color = Palette.Muted, fontSize = 10.sp,
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 48.dp, bottom = 28.dp))
    }
}
