package app.clearcast.android.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalOverscrollConfiguration
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.floor

/*
 * Search results follow the finger (1.0.67); every other list turns whole pages (Paging.kt).
 *
 * MuditaOS K 2.0's own apps still turn pages, and Mudita's Product Owner said on its forum (Dec 7, 2026) that its
 * Mindful Design guidelines mean pages, with scrolling kept only for long lists that keep changing and are searched, as
 * InkApps' are. So the lists here that change with every search scroll: Add a podcast's shows, Search your shows'
 * episodes and Settings' search. CompactBible 1.1.12 did the same, and this is its ui/Lists.kt.
 *
 * The only scroll bar is 2.0 Settings' thin line: 5 px on the list's right edge, as long as the share of the list that
 * shows, there only while the list moves and gone in one redraw half a second after it stops (2.0 fades it in two
 * steps; on E Ink one redraw is calmer). Solid black: CompactBible's 1.1.9 drew Settings' own grey and it came out much
 * lighter than Settings' on the panel, where MuditaOS turns grey into scattered dots, and 1.1.10's fixed dots were
 * "still not dark enough". Every position is read while drawing, never while composing, so a still list draws nothing.
 */

/** Solid black (CompactBible 1.1.11). Grey, then dots every other pixel, both came out lighter than 2.0 Settings' bar. */
private val BarInk = Color.Black
private const val BAR_PX = 5f
private const val HIDE_AFTER_MS = 500L

@Composable
private fun barShown(moving: () -> Boolean): () -> Boolean {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        snapshotFlow { moving() }.collectLatest { now ->
            if (now) shown = true else { delay(HIDE_AFTER_MS); shown = false }
        }
    }
    return { shown }
}

private fun DrawScope.bar(scrolled: Float, total: Float, view: Float) {
    if (total <= view + 1f || view <= 0f) return
    val length = floor(maxOf(view * view / total, 48f))
    // Whole pixels, so no edge is blended into a grey the panel would dither.
    val top = floor((scrolled / (total - view)).coerceIn(0f, 1f) * (size.height - length))
    drawRect(BarInk, Offset(floor(size.width) - BAR_PX, top), Size(BAR_PX, length))
}

/** 2.0 Settings' thin bar for a LazyColumn. Row heights are estimated from the rows on screen. */
@Composable
fun Modifier.thinScrollBar(state: LazyListState): Modifier {
    val shown = barShown { state.isScrollInProgress }
    return drawWithContent {
        drawContent()
        if (!shown()) return@drawWithContent
        val info = state.layoutInfo
        val rows = info.visibleItemsInfo
        if (rows.isEmpty()) return@drawWithContent
        val each = rows.sumOf { it.size }.toFloat() / rows.size
        val view = (info.viewportEndOffset - info.viewportStartOffset).toFloat()
        bar(state.firstVisibleItemIndex * each + state.firstVisibleItemScrollOffset, each * info.totalItemsCount, view)
    }
}

/**
 * Search results: a list that follows the finger, with the thin bar. [onDrag] runs when a finger starts moving it (to
 * put the keyboard away), and only then: the list settling as the keyboard comes up isn't a drag, so it can't take the
 * search box's focus after the first letter typed. No stretch at the ends: on E Ink it would only redraw the panel.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ScrollLazyColumn(modifier: Modifier = Modifier, state: LazyListState = rememberLazyListState(), onDrag: () -> Unit = {},
                     content: LazyListScope.() -> Unit) {
    val dragged by rememberUpdatedState(onDrag)
    LaunchedEffect(state) {
        state.interactionSource.interactions.collect { if (it is DragInteraction.Start) dragged() }
    }
    CompositionLocalProvider(LocalOverscrollConfiguration provides null) {
        LazyColumn(modifier.thinScrollBar(state), state = state, content = content)
    }
}
