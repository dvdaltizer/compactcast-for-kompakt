package app.clearcast.android.ui

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.Role
import app.clearcast.android.R
import app.clearcast.android.Words
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.foundation.lazy.LazyItemScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/*
 * Lists that move a whole screen at a time, as E Ink wants: a swipe (or the
 * ▲ ▼ arrows) turns one page, with no smooth scrolling in between. Pages are
 * measured in pixels, not rows: the row cut off at the bottom is not drawn (nor
 * can it be touched), and it becomes the top of the next page, so a page never
 * ends mid-row or mid-line and nothing is skipped, however tall the rows are.
 * Whole rows only (the author, Nov 24): a sliver of a row at the top or bottom made
 * him "second guess ... whether i already saw that item, or i skipped something".
 * Until then a 24 dp sliver of the row before stayed at the top and the next row
 * peeked in at the bottom, as in Mudita's Phone app. A heading ([PageHeading])
 * never ends a page: it goes to the next one with the row under it.
 * Even the last page starts on a whole row: just enough blank space is added
 * after the final row for that. The scroll bar's thumb is the screen's share of the whole list, so it keeps
 * one size as you go.
 * A tap on the bar's track goes straight to the page there, one redraw like any page turn ([pageAt]; asked for in
 * an InkApps review, Dec 4: "instead of having to click the arrow repeatedly"). The thumb isn't dragged: that would
 * redraw the panel all the way.
 *
 * Every page but the last fills the screen evenly, top to bottom (the author, Dec 10: "make sure everything fits top to
 * bottom of the pages evenly. if that means one last page with not much on it that's fine"): the white space that
 * would pool under a page's last whole row is shared out between its rows ([pageGap]), each one sitting as if it were
 * a few pixels taller, with its line at its foot ([rowFoot]). And text a page long or not ([PagedText]) goes on over
 * the page's end at a whole line, so a paragraph that doesn't fit doesn't leave the bottom of the page blank.
 *
 * A list draws once when it opens. E Ink shows every extra draw, and a second one sent while the panel is still
 * changing waits in line behind it. So the bar's room is decided before the first layout ([barSeen]), and the bar
 * itself is drawn from the list's state in the draw that follows the layout, never through composition.
 */

/**
 * Whether each list (by its place on screen) had a scroll bar when last seen. A list only knows if it overflows once
 * it's laid out, and adding the bar then narrowed every row: a second layout, and text rewrapping on screen. Going by
 * last time gets it right; the first time a list is seen, its row count is the guess, and it's put right if wrong.
 */
private val barSeen = HashMap<Int, Boolean>()

/**
 * Lets a row inside a [PagedColumn] add page breaks of its own: each line of
 * a long text box, so a page never starts on half a line.
 */
class PageBreaks {
    internal var column: androidx.compose.ui.layout.LayoutCoordinates? = null
    internal val extra = androidx.compose.runtime.mutableStateMapOf<Any, List<Pair<Int, Int>>>()

    fun forget(key: Any) { extra.remove(key) }

    /** [lines] are each line's top and height in [coords]. */
    fun report(key: Any, coords: androidx.compose.ui.layout.LayoutCoordinates, lines: List<Pair<Float, Float>>) {
        val c = column ?: return
        if (!c.isAttached || !coords.isAttached) return
        extra[key] = lines.map { (t, h) -> c.localPositionOf(coords, Offset(0f, t)).y.toInt() to h.toInt() }
    }
}

val LocalPageBreaks = androidx.compose.runtime.staticCompositionLocalOf<PageBreaks?> { null }

/**
 * Top of the row or line that crosses the bottom of the page, or null when
 * every unit on the page fits. A unit taller than the page (it starts at the
 * scroll position) is left to the 90% step in [PagedColumn]; it is not a cut.
 */
internal fun pageCutTop(scroll: Int, view: Int, units: Iterable<Pair<Int, Int>>): Int? {
    if (view <= 0) return null
    val bottom = scroll + view
    return units
        .filter { (t, h) -> h > 0 && t > scroll + 1 && t < bottom && t + h > bottom + 1 }
        .minOfOrNull { it.first }
}

/** Rows for a [PagedColumn], written like a lazy list's (item { } and items(list) { }). */
class PagedScope {
    internal data class Row(val key: Any, val heading: Boolean, val content: @Composable () -> Unit)
    internal val rows = mutableListOf<Row>()
    /** [heading]: a title for the rows under it, which never ends a page by itself. */
    fun item(key: Any? = null, heading: Boolean = false, content: @Composable () -> Unit) { rows += Row(key ?: "position:${rows.size}", heading, content) }
    fun <T> items(list: List<T>, key: ((T) -> Any)? = null, content: @Composable (T) -> Unit) {
        for (x in list) item(key?.invoke(x)) { content(x) }
    }
}

/** Pixels of room over what a last page needs: converted to dp and back it can come out one short, and the row before would show by a pixel. */
private const val ROOM_SLACK = 2

/** A lazy list's item with this contentType is a heading: it never ends a page by itself. */
const val PageHeading = "heading"

/** The item, moved down by its share of the page's white space ([pageGap]), and not there at all past the page's end. */
@Composable
private fun Spaced(at: (() -> LazySpread)?, index: Int, content: @Composable () -> Unit) {
    if (at == null) { content(); return }
    val half = remember(at) { { at().gap / 2 } }
    androidx.compose.foundation.layout.Column(Modifier.layout { measurable, constraints ->
        val row = measurable.measure(constraints)
        layout(row.width, row.height) { at().let { if (index < it.hidden) row.place(0, it.shift(index)) } }
    }) { androidx.compose.runtime.CompositionLocalProvider(LocalRowGap provides half) { content() } }
}

/** Capture identities before layout so reordering invalidates page history even at the same count. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private class PageItems(private val spread: (() -> LazySpread)?) : LazyListScope {
    val keys = mutableListOf<Any>()
    val emit = mutableListOf<LazyListScope.() -> Unit>()
    override fun item(key: Any?, contentType: Any?, content: @Composable LazyItemScope.() -> Unit) {
        val identity = key ?: "position:${keys.size}"
        val index = keys.size
        val at = spread
        keys += identity
        emit += { item(identity, contentType) { Spaced(at, index) { content() } } }
    }
    override fun items(count: Int, key: ((Int) -> Any)?, contentType: (Int) -> Any?, itemContent: @Composable LazyItemScope.(Int) -> Unit) {
        val base = keys.size
        val at = spread
        val identities = List(count) { key?.invoke(it) ?: "position:${base + it}" }
        keys.addAll(identities)
        emit += { items(count, { identities[it] }, contentType) { i -> Spaced(at, base + i) { itemContent(i) } } }
    }
    override fun stickyHeader(key: Any?, contentType: Any?, content: @Composable LazyItemScope.() -> Unit) {
        val identity = key ?: "position:${keys.size}"
        keys += identity
        emit += { stickyHeader(identity, contentType, content) }
    }
}

/** Half the white space each row of this page has been given ([pageGap]), for what sits at a row's foot. */
internal val LocalRowGap = androidx.compose.runtime.staticCompositionLocalOf<(() -> Int)?> { null }

/** For a row's dividing line: at the row's foot with the page's share of white space counted in, as if the row were that tall. */
@Composable
internal fun Modifier.rowFoot(): Modifier {
    val half = LocalRowGap.current ?: return this
    return layout { measurable, constraints ->
        val line = measurable.measure(constraints)
        layout(line.width, line.height) { line.place(0, half()) }
    }
}

/** The most white space one row is given: more, and a page of two tall rows would fall apart. */
internal val PageGapMost = 24.dp

/**
 * How much taller each of a page's rows is made to look, so they fill the page evenly: the white space left under them
 * ([view] less [used]), shared between them. [rows] counts a heading and the row under it as one, so they stay together.
 */
internal fun pageGap(view: Int, used: Int, rows: Int, most: Int): Int = if (rows <= 0) 0 else ((view - used) / rows).coerceIn(0, most)

/** Where a row's lines of text end, down from the row's top, for a page to turn between them. Set as it's measured. */
class RowLines { internal var ends: IntArray = IntArray(0) }

internal val LocalRowLines = androidx.compose.runtime.staticCompositionLocalOf<RowLines?> { null }

/**
 * Running text in a [PagedColumn] (show notes, what an episode's about): a page that can't hold all of it shows the
 * whole lines that fit and the next page goes on from there. One to a row of the list.
 */
@Composable
fun PagedText(text: androidx.compose.ui.text.AnnotatedString, style: androidx.compose.ui.text.TextStyle, top: androidx.compose.ui.unit.Dp, bottom: androidx.compose.ui.unit.Dp,
              side: Modifier = Modifier.padding(horizontal = Space.Margin)) {
    val lines = LocalRowLines.current
    val pad = with(LocalDensity.current) { top.roundToPx() }
    com.mudita.mmd.components.text.TextMMD(text, style = style, modifier = side.padding(top = top, bottom = bottom),
        onTextLayout = { l -> lines?.ends = IntArray(l.lineCount) { pad + kotlin.math.ceil(l.getLineBottom(it)).toInt() } })
}

/**
 * A row of text in the pieces a page may turn between, as (top, height): its lines, but never one line left alone at
 * the foot or the top of a page. [ends] are where its lines end, down from its [top]. A piece a page can end on needs
 * [foot] more under it, so its last line doesn't sit on the edge.
 */
internal fun textPieces(top: Int, height: Int, ends: IntArray, foot: Int = 0): List<Pair<Int, Int>> {
    val out = ArrayList<Pair<Int, Int>>()
    var from = 0
    for (i in 1..ends.size - 3) {
        val to = ends[i]
        if (to <= from || to >= height) continue
        out += top + from to to - from + foot
        from = to
    }
    out += top + from to height - from
    return out
}

/** White space under the last line of a page that ends part way through some text, and over the first line of the next. */
private val TextFoot = 12.dp
private val TextLead = 10.dp

/** A row of a [PagedColumn] as laid out. */
internal data class PageRow(val top: Int, val height: Int, val heading: Boolean) { val bottom get() = top + height }

/**
 * A page of a [PagedColumn]: how far down each of its rows moves ([shifts], in the rows' order), the top of the first
 * row it doesn't show ([hidden], or past everything), where a row cut short by the page's end stops ([clip], down the
 * screen, or -1), where its last whole row ends ([foot]) and each row's share of white space ([gap]). [lead]: the page
 * goes on with some text, whose first line here is that far from the top, with nothing over it.
 */
internal data class PageFit(val shifts: List<Int>, val hidden: Int, val clip: Int, val foot: Int, val gap: Int, val lead: Int = 0)

/**
 * The page from [start] to [next] (the row or line the next page starts with; null on the last page), [view] tall, with
 * each of its rows [gap] taller to the eye.
 */
internal fun pageFit(rows: List<PageRow>, start: Int, next: Int?, view: Int, gap: Int, lead: Int = 0): PageFit {
    val end = next ?: Int.MAX_VALUE
    val shifts = IntArray(rows.size)
    var clip = -1
    var foot = -1
    var count = -1
    var afterHeading = false
    var first = 0
    for ((i, r) in rows.withIndex()) {
        // A row above the page is kept clear of it, with the line at its foot ([rowFoot]).
        if (r.bottom <= start) shifts[i] = -gap
        if (r.bottom <= start || r.top >= end || r.height <= 0) continue
        if (count < 0) { count = 0; first = if (r.top < start) lead else gap / 2 } else if (!afterHeading) count++
        shifts[i] = first + count * gap
        afterHeading = r.heading
        if (next != null && r.bottom > next) clip = next - start + shifts[i]
        else if (r.bottom - start <= view + 1) foot = r.bottom - start + shifts[i]
    }
    return PageFit(shifts.asList(), end, clip, foot, gap, lead)
}

/** How many rows (a heading counted with the row under it) share the page from [start] to [end]. */
internal fun pageRows(rows: List<PageRow>, start: Int, end: Int): Int {
    var n = 0
    var afterHeading = false
    for (r in rows) {
        if (r.bottom <= start || r.top >= end || r.height <= 0) continue
        if (!afterHeading) n++
        afterHeading = r.heading
    }
    return n
}

/** A lazy list's page: its rows from [first] move down by a share of its white space; [hidden] and after aren't shown. */
internal data class LazySpread(val first: Int, val hidden: Int, val gap: Int, val headings: List<Int>) {
    fun shift(index: Int): Int {
        if (gap == 0 || index < first) return 0
        // A heading and the row under it move together.
        return gap / 2 + gap * (index - first - headings.count { it in first until index })
    }
    companion object { val None = LazySpread(0, Int.MAX_VALUE, 0, emptyList()) }
}

/**
 * A list for screens of a known length (Settings, show and episode pages): all
 * rows are laid out, so the scroll bar is exact.
 * [scrollBar] false leaves the bar off for running text read or written as one piece (the instructions box): it
 * gets the full width, and swipes and a screen reader still turn its pages.
 * [expectBar] leaves room for the bar on the first draw of a page that's nearly always long, and [settled] false says
 * rows are still to come, so the page isn't judged too short for a bar yet.
 * [spread] shares a page's white space out between its rows; running text read as one piece keeps its own spacing.
 */
@Composable
fun PagedColumn(modifier: Modifier = Modifier, scrollBar: Boolean = true, expectBar: Boolean = false, settled: Boolean = true, spread: Boolean = scrollBar, content: PagedScope.() -> Unit) {
    val breaks = remember { PageBreaks() }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val pageJob = remember { arrayOfNulls<Job>(1) }
    fun turn(block: suspend () -> Unit) {
        if (pageJob[0]?.isActive == true) return
        pageJob[0] = scope.launch { withTimeoutOrNull(1_500) { block() } }
    }
    val rows = PagedScope().apply(content).rows
    val layoutKey = Triple(rows.map { it.key }, LocalConfiguration.current.screenWidthDp, LocalDensity.current.fontScale)
    // Each row's top and height, to page by, and the pieces a page may turn between (a row of text has several). Plain,
    // not state: filling them in mustn't compose the page again, and [placed] tells what's placed and drawn from them.
    val tops = remember { LinkedHashMap<Any, Pair<Int, Int>>() }
    val pageRows = remember { ArrayList<PageRow>() }
    val pieces = remember { ArrayList<Pair<Int, Int>>() }
    /** The pieces that go on with a row's text: a page that starts with one has white space over it ([TextLead]). */
    val inner = remember { HashSet<Int>() }
    val lineRows = remember { HashMap<Any, RowLines>() }
    val lead = with(LocalDensity.current) { TextLead.roundToPx() }
    val footRoom = with(LocalDensity.current) { TextFoot.roundToPx() }
    fun leadAt(start: Int) = if (start in inner) lead else 0
    var placed by remember { mutableIntStateOf(0) }
    val placings = remember { intArrayOf(0) }
    /** Rows, the lines of the text in them, and those of any long text box. */
    fun units(): List<Pair<Int, Int>> = if (breaks.extra.isEmpty()) pieces else pieces + breaks.extra.values.flatten()
    DisposableEffect(layoutKey) { onDispose { pageJob[0]?.cancel() } }
    // Blank space after the last row, so the last page can start on a whole row too.
    var extra by remember(layoutKey) { mutableIntStateOf(0) }
    // Where each page turn started, so going back lands exactly on the page you came from.
    val history = remember(layoutKey) { ArrayDeque<Int>() }
    var landed by remember(layoutKey) { mutableIntStateOf(-1) }
    val headings = rows.filter { it.heading }.mapTo(HashSet()) { it.key }
    /** Where the next page starts (top and height; height 0 for a step down a row taller than the screen), or null on the last page. */
    fun nextStart(): Pair<Int, Int>? {
        val view = scroll.viewportSize
        val bottom = scroll.value + view - leadAt(scroll.value)
        val all = units()
        // The row (or line) cut off at the bottom, nearest the top of the screen... or none: the last page.
        var next = all.filter { (t, h) -> t + h > bottom + 1 && t > scroll.value }.minByOrNull { it.first }
            ?: return if (all.any { (t, h) -> t + h > bottom + 1 }) (minOf(scroll.maxValue, scroll.value + view * 9 / 10) to 0) else null // taller than the screen
        // A heading goes with the row under it.
        while (true) {
            next = tops.entries.firstOrNull { (k, at) -> k in headings && at.first > scroll.value && at.first < next.first && kotlin.math.abs(at.first + at.second - next.first) <= 1 }?.value ?: break
        }
        return next
    }
    /** The pages as a page turn finds them, from the top: where each one starts. */
    fun starts() = pageStarts(units(), scroll.viewportSize,
        headings = tops.filterKeys { it in headings }.values.mapTo(HashSet()) { it.first }, inner = inner, lead = lead)
    fun forward() = turn {
        if (scroll.value != landed) history.clear()
        val from = scroll.value
        val to = (nextStart() ?: return@turn).first
        if (to > scroll.maxValue) {
            extra += to - scroll.maxValue + ROOM_SLACK
            withTimeoutOrNull(1_000) { snapshotFlow { scroll.maxValue }.first { it >= to - 2 } }
        }
        scroll.scrollTo(to)
        // Only a page turn that moved goes in the history (else the next swipe back would do nothing).
        if (scroll.value != from) history.addLast(from)
        landed = scroll.value
    }
    fun back() = turn {
        if (scroll.value == landed && history.isNotEmpty()) {
            scroll.scrollTo(history.removeLast())
            landed = scroll.value
            return@turn
        }
        history.clear()
        // No turns to retrace (the page was come back to): the page before this one, as turning from the top finds it.
        scroll.scrollTo(starts().lastOrNull { it < scroll.value } ?: 0)
        landed = scroll.value
    }
    /** Straight to a page, from a tap on the bar's track. */
    fun jump(page: Int) = turn {
        if (scroll.viewportSize <= 0 || tops.isEmpty()) return@turn
        val starts = starts()
        val i = page.coerceIn(0, starts.lastIndex)
        val to = starts[i]
        if (to == scroll.value) return@turn
        if (to > scroll.maxValue) {
            extra += to - scroll.maxValue + ROOM_SLACK
            withTimeoutOrNull(1_000) { snapshotFlow { scroll.maxValue }.first { it >= to - 2 } }
        }
        scroll.scrollTo(to)
        // Back from here turns through the pages before it, as if each had been turned to.
        history.clear()
        for (j in 0 until i) history.addLast(starts[j])
        landed = scroll.value
    }
    // The page on screen: what it shows, and how its rows fill it.
    val most = with(LocalDensity.current) { PageGapMost.roundToPx() }
    val fit = remember(layoutKey, spread) { derivedStateOf {
        placed
        val view = scroll.viewportSize
        val start = scroll.value
        val next = nextStart()
        // Part way down a row taller than the screen: as it is.
        if (view <= 0 || next?.second == 0) return@derivedStateOf pageFit(pageRows, start, null, view, 0)
        fun gapOf(from: Int, to: Int) = pageGap(view - leadAt(from), to - from, pageRows(pageRows, from, to), most)
        val gap = when {
            !spread -> 0
            next != null -> gapOf(start, next.first)
            // The last page: as far apart as the page before it, so a list keeps one rhythm, if there's room.
            start > 0 -> {
                val before = starts().lastOrNull { it < start }
                val foot = pageRows.lastOrNull()?.bottom ?: 0
                if (before == null) 0 else minOf(gapOf(before, start), gapOf(start, foot))
            }
            else -> 0
        }
        pageFit(pageRows, start, next?.first, view, gap, leadAt(start))
    } }
    val barKey = androidx.compose.runtime.currentCompositeKeyHash
    var hasBar by remember { mutableStateOf(barSeen[barKey] ?: (expectBar || rows.size >= 8)) }
    // Read only through derivedStateOf, in the bar's drawing: nothing here composes the page again.
    val place = remember(layoutKey, settled) { derivedStateOf {
        placed
        val view = scroll.viewportSize
        if (!settled) return@derivedStateOf null
        val units = units()
        if (view <= 0 || scroll.maxValue <= 0 || tops.isEmpty()) return@derivedStateOf null
        val starts = starts()
        if (starts.size <= 1) return@derivedStateOf null
        val (start, span) = pagePlace(starts, scroll.value)
        val more = units.any { (t, h) -> t + h > scroll.value + view + 1 }
        BarPlace(start, span, scroll.value > 0, more || (extra == 0 && scroll.value < scroll.maxValue), starts.size)
    } }
    if (scrollBar) androidx.compose.runtime.LaunchedEffect(barKey, place) {
        if (!settled) return@LaunchedEffect
        snapshotFlow { if (scroll.viewportSize <= 0) null else place.value != null }.filterNotNull()
            .collect { barSeen[barKey] = it; hasBar = it }
    }
    Row(modifier) {
        Box(Modifier.weight(1f).fillMaxHeight().pageSwipes({ forward() }, { back() })) {
            // The row cut off at the bottom isn't shown: the next page starts with it whole. The rest share out the room
            // it leaves. Read as they're placed and drawn, so nothing here composes the page again.
            val half = remember(fit) { { fit.value.gap / 2 } }
            androidx.compose.ui.layout.Layout(content = {
                androidx.compose.runtime.CompositionLocalProvider(LocalPageBreaks provides breaks, LocalRowGap provides half) {
                    rows.forEach { row -> key(row.key) {
                        val lines = remember { RowLines() }
                        lineRows[row.key] = lines
                        // A column, as a lazy list's item is: a row may hold a title, a note and a button, stacked.
                        androidx.compose.runtime.CompositionLocalProvider(LocalRowLines provides lines) { Column(Modifier.fillMaxWidth()) { row.content() } }
                    } }
                }
            }, modifier = Modifier.fillMaxSize()
                .then(if (scrollBar) Modifier else Modifier.pageActions({ back() }, { forward() }))
                .drawWithContent {
                    val f = fit.value
                    if (f.clip < 0 && f.lead == 0) drawContent()
                    else { val canvas = this; clipRect(top = f.lead.toFloat(), bottom = if (f.clip < 0) size.height else f.clip.toFloat()) { canvas.drawContent() } }
                    // No line under the page's last row ([lastRowLine]).
                    if (f.clip < 0 && f.foot > 0) { lastRowLine(f.foot); if (f.gap > 1) lastRowLine(f.foot + f.gap / 2) }
                }
                .verticalScroll(scroll, enabled = false)
                .onPlaced { breaks.column = it }) { measurables, constraints ->
                val placeables = measurables.map { it.measure(androidx.compose.ui.unit.Constraints(maxWidth = constraints.maxWidth)) }
                var y = 0
                val laid = placeables.mapIndexed { i, p -> PageRow(y, p.height, rows.getOrNull(i)?.heading == true).also { y += p.height } }
                val broken = laid.flatMapIndexed { i, r -> textPieces(r.top, r.height, rows.getOrNull(i)?.let { lineRows[it.key]?.ends } ?: IntArray(0), footRoom) }
                if (laid != pageRows || broken != pieces || tops.size != rows.size) {
                    pageRows.clear(); pageRows += laid
                    pieces.clear(); pieces += broken
                    inner.clear(); inner += broken.map { it.first } - laid.mapTo(HashSet()) { it.top }
                    placed = ++placings[0]
                }
                // Rows that went away (a section hidden) don't count any more.
                tops.clear()
                lineRows.keys.retainAll(rows.mapTo(HashSet()) { it.key })
                rows.forEachIndexed { i, row -> laid.getOrNull(i)?.let { tops[row.key] = it.top to it.height } }
                layout(constraints.maxWidth, maxOf(y + extra, constraints.minHeight)) {
                    val f = fit.value
                    placeables.forEachIndexed { i, p -> if (laid[i].top < f.hidden) p.place(0, laid[i].top + (f.shifts.getOrNull(i) ?: 0)) }
                }
            }
            HiddenRowGuard { fit.value.clip.takeIf { it >= 0 } }
        }
        if (scrollBar && hasBar) Bar({ place.value }, { back() }, { forward() }, { jump(it) })
    }
}

/**
 * A lazy list (feeds, a show's episodes, transcripts) paged the same way. [scrollBar] false leaves the bar off
 * for running text (the transcript), as [PagedColumn]'s does.
 * Rows not seen yet are taken to be the average height of those seen, so the
 * thumb settles after the first page and stays put.
 */
@Composable
fun PagedLazyColumn(modifier: Modifier = Modifier, state: LazyListState = rememberLazyListState(), onUserPage: () -> Unit = {}, edgePadding: androidx.compose.ui.unit.Dp = 0.dp,
                    home: Int? = null, hideCutRow: Boolean = true, lineBottoms: Map<Int, IntArray>? = null, scrollBar: Boolean = true,
                    spread: Boolean = scrollBar && hideCutRow && lineBottoms == null, content: LazyListScope.() -> Unit) {
    val spreadNow = remember { arrayOfNulls<androidx.compose.runtime.State<LazySpread>>(1) }
    val spreadAt = remember { { spreadNow[0]?.value ?: LazySpread.None } }
    val pageItems = PageItems(if (spread) spreadAt else null).apply(content)
    val layoutKey = Triple(pageItems.keys.toList(), LocalConfiguration.current.screenWidthDp, LocalDensity.current.fontScale)
    val scope = rememberCoroutineScope()
    val pageJob = remember { arrayOfNulls<Job>(1) }
    fun turn(block: suspend () -> Unit) {
        if (pageJob[0]?.isActive == true) return
        pageJob[0] = scope.launch { withTimeoutOrNull(1_500) { block() } }
    }
    val sizes = remember(layoutKey) { mutableMapOf<Int, Int>() }
    DisposableEffect(layoutKey) { onDispose { pageJob[0]?.cancel() } }
    // Blank space after the last row, so the last page can start on a whole row too. It outlives a change to the rows:
    // without it, an episode deleted or finishing its edit on a late page pulled the whole list back.
    var extra by remember { mutableIntStateOf(0) }
    suspend fun room(px: Int) {
        if (px <= extra) return
        extra = px
        // px → dp → px can come back a pixel short; allow for it so this never waits forever.
        withTimeoutOrNull(1_000) { snapshotFlow { state.layoutInfo.afterContentPadding }.first { it >= px - 2 } }
    }
    /**
     * Puts row [target] at the top of the page ([within] pixels into it, for a row taller than the screen), with room
     * after the last row if it's near the end. A page turn and a tap on the bar's track both land this way.
     */
    suspend fun landOn(target: Int, within: Int = 0) {
        val info = state.layoutInfo
        val view = info.viewportEndOffset - info.viewportStartOffset
        val total = info.totalItemsCount
        val avg = sizes.values.average().toFloat().takeIf { !it.isNaN() } ?: (info.visibleItemsInfo.lastOrNull()?.size?.toFloat() ?: 1f)
        val rest = (target until total).sumOf { (sizes[it]?.toFloat() ?: avg).toDouble() }.toInt() - within
        // Near the end, a whole page of room first, whatever the rows still to be measured come to: the row then lands
        // at the top in one go. Room worked out from a guess at their heights came up short when they were shorter
        // than the rows seen so far, and the list stopped with the end of the row before showing at the top (its
        // dotted line), for one draw, before landing again (the author saw it on My Feed's last page, 1.0.40).
        if (rest < view * 2) room(view)
        val offset = info.beforeContentPadding + within
        state.scrollToItem(target, offset)
        if (state.firstVisibleItemIndex != target || state.firstVisibleItemScrollOffset != offset) {
            room(extra + view)
            state.scrollToItem(target, offset)
        }
        // Then only the room this page needs, which changes nothing on screen: what's left under the last row, and a
        // couple of pixels over (px → dp → px can come back one short, which would let the row before show by a pixel).
        val l = state.layoutInfo
        val lastRow = l.visibleItemsInfo.lastOrNull()
        extra = if (lastRow != null && lastRow.index == total - 1) maxOf(0, l.viewportEndOffset - (lastRow.offset + lastRow.size)) + ROOM_SLACK else 0
    }
    suspend fun forwardPage() {
        val info = state.layoutInfo
        for (row in info.visibleItemsInfo) sizes[row.index] = row.size
        val view = info.viewportEndOffset - info.viewportStartOffset
        // The page ends where you can see it end: a row behind the feedback bar hasn't been seen yet.
        val end = info.viewportEndOffset - Feedback.covering
        val total = info.totalItemsCount
        val last = info.visibleItemsInfo.lastOrNull() ?: return
        val tall = info.visibleItemsInfo.firstOrNull { it.offset + it.size > end + 1 }
        if (tall != null && tall.index == state.firstVisibleItemIndex) return state.scrollBy(view * 0.9f).let {} // taller than the screen
        // The row cut off at the bottom (or the heading over it), or else the first one below the screen.
        val target = cutRow(info, end)?.index ?: (last.index + 1)
        if (target >= total) return // the last page
        landOn(target)
    }
    suspend fun backPage() {
        val info = state.layoutInfo
        val view = info.viewportEndOffset - info.viewportStartOffset
        val was = state.firstVisibleItemIndex
        state.scrollBy(-view.toFloat())
        // The page that ends just above the one you were on, so nothing between them is passed: with a row cut off at
        // the top there, the page starts on the row under it, and the cut row ends the page before. It used to line up
        // on the cut row's own top, which slid the page's foot up past a row that was then never shown (seen going back
        // after a tap on the bar's track, Dec 4; before that, after coming back to a list, which forgets its turns).
        // A heading cut there goes on to the page before, with its row. Not for a row taller than half the screen.
        val top = state.layoutInfo.visibleItemsInfo.firstOrNull()
        if (state.firstVisibleItemScrollOffset > 0 && state.canScrollBackward && top != null && top.size <= view / 2) {
            val under = if (top.contentType == PageHeading && top.index + 2 < was) top.index + 2 else top.index + 1
            state.scrollToItem(minOf(under, was), info.beforeContentPadding)
        }
    }
    // Where each page turn started, so going back lands exactly on the page you came from.
    val history = remember(layoutKey) { ArrayDeque<Pair<Int, Int>>() }
    var landed by remember(layoutKey) { androidx.compose.runtime.mutableStateOf(-1 to -1) }
    fun here() = state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset
    fun forward() = turn {
        onUserPage()
        if (here() != landed) history.clear()
        val from = here()
        forwardPage()
        if (here() != from) { history.addLast(from); landed = here() }
    }
    fun back() = turn {
        onUserPage()
        if (here() == landed && history.isNotEmpty()) {
            val (i, off) = history.removeLast()
            state.scrollToItem(i, off)
            landed = here()
            return@turn
        }
        history.clear()
        backPage()
        landed = here()
    }
    // Opened near the end (a chapter list showing a late chapter), the list stops at its bottom edge and slices
    // the top row: add the end room then too, so the first page starts on a whole row.
    suspend fun wholeTopRow() {
        val first = state.layoutInfo.visibleItemsInfo.firstOrNull() ?: return
        val hidden = state.firstVisibleItemScrollOffset
        if (edgePadding == 0.dp && hidden > 0 && !state.canScrollForward && first.index + 1 < state.layoutInfo.totalItemsCount) {
            room(extra + first.size - hidden + ROOM_SLACK)
            state.scrollToItem(first.index + 1)
        }
    }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        snapshotFlow { state.layoutInfo.visibleItemsInfo.size }.first { it > 0 }
        wholeTopRow()
    }
    // Left untouched for 5 s away from [home] (the chapter you're on), the list comes back to it in one jump,
    // with it second from the top as when the list opens. Any touch on the list starts the wait again. Touches are
    // counted in a flow, not in state: a swipe is a stream of them, and each one recomposed the whole list.
    val touches = remember { MutableStateFlow(0) }
    androidx.compose.runtime.LaunchedEffect(home, layoutKey) {
        val h = home ?: return@LaunchedEffect
        touches.collectLatest {
            kotlinx.coroutines.delay(5_000)
            val info = state.layoutInfo
            val row = info.visibleItemsInfo.firstOrNull { it.index == h }
            if (row != null && row.offset >= info.viewportStartOffset - 1 && row.offset + row.size <= info.viewportEndOffset + 1) return@collectLatest
            pageJob[0]?.cancel()
            turn {
                state.scrollToItem(maxOf(0, h - 1))
                wholeTopRow()
                history.clear()
                landed = here()
            }
        }
    }
    val barKey = androidx.compose.runtime.currentCompositeKeyHash
    var hasBar by remember { mutableStateOf(barSeen[barKey] ?: (pageItems.keys.size >= 6)) }
    // Which rows are headings, noted as they're seen (the bar counts pages over rows it hasn't seen yet).
    val headingRows = remember(layoutKey) { HashSet<Int>() }
    /**
     * Straight to a page, from a tap on the bar's track. The pages are the bar's own (rows not seen yet counted as the
     * average row), and the page lands on the row that starts it, whole at the top. Back from there goes back a page
     * at a time as usual: a page counted from guessed heights could otherwise end short of this one and skip rows.
     */
    fun jump(page: Int) = turn {
        onUserPage()
        val info = state.layoutInfo
        for (row in info.visibleItemsInfo) sizes[row.index] = row.size
        val view = info.viewportEndOffset - info.viewportStartOffset
        val units = estimatedRows(sizes, info.totalItemsCount)
        if (view <= 0 || units.isEmpty()) return@turn
        val starts = pageStarts(units, view, headings = headingRows.mapNotNullTo(HashSet()) { units.getOrNull(it)?.first })
        val at = starts[page.coerceIn(0, starts.lastIndex)]
        val row = units.indexOfLast { it.first <= at }.coerceAtLeast(0)
        // Part way into a row only for a row taller than the screen, and only one whose height is known.
        val within = if (sizes.containsKey(row)) at - units[row].first else 0
        history.clear()
        if (row == 0 && within == 0) state.scrollToItem(0) else landOn(row, within)
        landed = here()
    }
    // Keyed like [sizes], so it always fills in the map the page turns read. layoutInfo is new after every layout, so
    // it's read through derivedStateOf, and only in the bar's drawing: read in composition, every layout recomposed
    // the list, which handed LazyColumn its rows anew and laid it out again: a frame every vsync, with nothing on
    // screen changing (about 45 a second on the Kompakt, idle on Home).
    val place = remember(state, layoutKey) { derivedStateOf { barPlace(state, sizes, headingRows) } }
    // How this page's rows fill it, worked out as they're placed (the list's layout is known by then, so it's all one draw).
    val most = with(LocalDensity.current) { PageGapMost.roundToPx() }
    val held = remember { HeldGap() }
    if (spread) spreadNow[0] = remember(state, layoutKey, most) { derivedStateOf { lazySpread(state.layoutInfo, sizes, headingRows, most, held) } }
    if (scrollBar) androidx.compose.runtime.LaunchedEffect(barKey) {
        snapshotFlow { if (state.layoutInfo.totalItemsCount == 0) null else state.canScrollForward || state.canScrollBackward }.filterNotNull()
            .collect { barSeen[barKey] = it; hasBar = it }
    }
    // A row gone from a list with a bar: blank room takes up the slack at the end, here rather than in an effect, so it's
    // there for this layout. Nothing above the row moves, and the bar stays so the rows keep their width.
    val total = pageItems.keys.size
    val lastTotal = remember { intArrayOf(0) }
    val pageHeight = with(LocalDensity.current) { LocalConfiguration.current.screenHeightDp.dp.roundToPx() }
    if (total < lastTotal[0] && hasBar) extra = maxOf(extra, pageHeight)
    lastTotal[0] = total
    // The page's last row gone, leaving nothing on it: back a page, rather than a blank one.
    androidx.compose.runtime.LaunchedEffect(total) {
        androidx.compose.runtime.withFrameNanos { }
        val info = state.layoutInfo
        val last = info.visibleItemsInfo.lastOrNull() ?: return@LaunchedEffect
        if (state.canScrollBackward && last.offset + last.size <= info.viewportStartOffset + 1) back()
    }
    Row(modifier.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) { awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial); touches.value++ }
        }
    }) {
        // The swipes are on the box, so one that starts over a hidden row's place still turns the page.
        Box(Modifier.weight(1f).fillMaxHeight().pageSwipes({ forward() }, { back() })) {
            val listMod = Modifier.fillMaxSize()
                .then(if (scrollBar) Modifier else Modifier.pageActions({ back() }, { forward() }))
                .then(if (hideCutRow) Modifier.clipCutRow(state, lineBottoms, if (spread) spreadAt else null) else Modifier)
            LazyColumn(listMod, state = state, userScrollEnabled = false,
                contentPadding = PaddingValues(top = edgePadding, bottom = edgePadding + with(LocalDensity.current) { extra.toDp() }), content = { pageItems.emit.forEach { it() } })
            if (hideCutRow && !spread) HiddenRowGuard { hiddenFrom(state.layoutInfo, lineBottoms) }
        }
        if (scrollBar && hasBar) Bar({ place.value }, { back() }, { forward() }, { jump(it) })
    }
}

/** Where a list's thumb starts and its span, whether there's a page back or more ahead, and how many pages there are. */
private data class BarPlace(val start: Float, val span: Float, val canBack: Boolean, val more: Boolean, val pages: Int)

/**
 * A lazy list's rows as (top, height), each row as tall as it was last seen and rows not seen yet as the average row,
 * so the pages (and the thumb) settle after the first page.
 */
private fun estimatedRows(sizes: MutableMap<Int, Int>, total: Int): List<Pair<Int, Int>> {
    if (total <= 0) return emptyList()
    sizes.keys.retainAll { it < total }
    // No rows measured: a row of 1 (average() of nothing is NaN, which coerceAtLeast lets through; review 8.13).
    val avg = sizes.values.average().toFloat().takeIf { !it.isNaN() }?.coerceAtLeast(1f) ?: 1f
    var top = 0
    return List(total) { i -> val h = (sizes[i]?.toFloat() ?: avg).toInt(); (top to h).also { top += h } }
}

/**
 * The scroll bar of a lazy list, or null when it fits on one page. Notes the height of each row on screen in
 * [sizes] on the way.
 */
private fun barPlace(state: LazyListState, sizes: MutableMap<Int, Int>, headingRows: MutableSet<Int>): BarPlace? {
    val info = state.layoutInfo
    for (it in info.visibleItemsInfo) { sizes[it.index] = it.size; if (it.contentType == PageHeading) headingRows += it.index }
    val total = info.totalItemsCount
    if (total <= 0 || !(state.canScrollForward || state.canScrollBackward)) return null
    val units = estimatedRows(sizes, total)
    val above = (units.getOrNull(state.firstVisibleItemIndex)?.let { it.first } ?: units.last().let { it.first + it.second }) + state.firstVisibleItemScrollOffset
    // More to come only while a row is cut off at the bottom or below it (not just blank room).
    val more = info.visibleItemsInfo.any { it.offset + it.size > info.viewportEndOffset + 1 } || (info.visibleItemsInfo.lastOrNull()?.index ?: 0) < total - 1
    val headings = headingRows.mapNotNullTo(HashSet()) { units.getOrNull(it)?.first }
    val starts = pageStarts(units, info.viewportEndOffset - info.viewportStartOffset, headings = headings)
    val (start, span) = pagePlace(starts, above)
    return BarPlace(start, span, state.canScrollBackward, more, starts.size)
}

/** The white space each row of a lazy list's page had ([lazySpread]), kept while the list stays on that page. */
private class HeldGap { var key: Any? = null; var offset = 0; var view = 0; var gap = 0 }

/**
 * How a lazy list's page fills the screen. A list changing under you (an episode deleted, another row wrapping) keeps
 * the spacing the page had while it still fits, so the rows above the change hold still.
 */
private fun lazySpread(info: androidx.compose.foundation.lazy.LazyListLayoutInfo, sizes: Map<Int, Int>, headings: Set<Int>, most: Int, held: HeldGap): LazySpread {
    val rows = info.visibleItemsInfo
    val first = rows.firstOrNull() ?: return LazySpread.None
    val start = info.viewportStartOffset
    val view = info.viewportEndOffset - start
    val hidden = cutRow(info)?.index ?: Int.MAX_VALUE
    // Part way down a row taller than the screen: as it is.
    if (first.offset < start - 1) return LazySpread(first.index, hidden, 0, emptyList())
    val shown = rows.filter { it.index < hidden }
    val heads = shown.filter { it.contentType == PageHeading }.map { it.index }
    val count = shown.size - heads.size
    val used = (shown.lastOrNull() ?: return LazySpread(first.index, hidden, 0, heads)).let { it.offset + it.size - start }
    val last = hidden == Int.MAX_VALUE && rows.last().index >= info.totalItemsCount - 1
    val gap = when {
        !last -> {
            val same = held.key == first.key && held.offset == first.offset && held.view == view
            if (!same || used + held.gap * count > view) { held.key = first.key; held.offset = first.offset; held.view = view; held.gap = pageGap(view, used, count, most) }
            held.gap
        }
        first.index == 0 -> 0
        // The last page: as far apart as the page before it, so a list keeps one rhythm, if there's room.
        else -> {
            val average = sizes.values.average().takeIf { !it.isNaN() }?.toInt() ?: return LazySpread(first.index, hidden, 0, heads)
            var sum = 0
            var n = 0
            var i = first.index - 1
            while (i >= 0 && sum + (sizes[i] ?: average) <= view) { sum += sizes[i] ?: average; if (i !in headings) n++; i-- }
            minOf(pageGap(view, sum, n, most), pageGap(view, used, count, most))
        }
    }
    return LazySpread(first.index, hidden, gap, heads)
}

/**
 * Where each page starts when you swipe down from the top: at the row (or line) the page before cuts off,
 * or 9/10 of a page on past a row taller than the screen, as a page turn does. [units] are (top, height).
 */
internal fun pageStarts(units: List<Pair<Int, Int>>, view: Int, headings: Set<Int> = emptySet(), inner: Set<Int> = emptySet(), lead: Int = 0): IntArray {
    if (view <= 0 || units.isEmpty()) return intArrayOf(0)
    val sorted = units.sortedBy { it.first }
    val end = sorted.maxOf { it.first + it.second }
    val starts = ArrayList<Int>().apply { add(0) }
    var at = 0
    var i = 0
    while (starts.size < 5_000) {
        // A page that goes on with some text ([inner]) has [lead] over it.
        val bottom = at + view - if (at in inner) lead else 0
        while (i < sorted.size && sorted[i].first <= at) i++
        var j = i
        while (j < sorted.size && sorted[j].first + sorted[j].second <= bottom + 1) j++
        val next = when {
            j < sorted.size -> {
                // A heading (by its top) goes to the next page with the row under it.
                var k = j
                while (k > 0 && sorted[k - 1].first in headings && sorted[k - 1].first > at &&
                    kotlin.math.abs(sorted[k - 1].first + sorted[k - 1].second - sorted[k].first) <= 1) k--
                sorted[k].first
            }
            sorted.any { (t, h) -> t <= at && t + h > bottom + 1 } -> minOf(at + view * 9 / 10, end - view)
            else -> break
        }
        if (next <= at) break
        starts += next
        at = next
    }
    return starts.toIntArray()
}

/**
 * The thumb as Mudita draws it: one page's share of the bar (two pages, half; ten pages, a tenth), the same
 * size the whole way down, moving one thumb-length per page and touching the bottom on the last page.
 * Returns where it starts (0 to 1 − span) and its span.
 */
internal fun pagePlace(starts: IntArray, at: Int): Pair<Float, Float> {
    val n = starts.size
    if (n <= 1) return 0f to 1f
    val i = starts.indexOfLast { it <= at + 1 }.coerceAtLeast(0)
    // Between two page starts (going back lines up on a row, not always a page start): part of the way.
    val part = if (i < n - 1) ((at - starts[i]).toFloat() / (starts[i + 1] - starts[i])).coerceIn(0f, 1f) else 0f
    val span = 1f / n
    return ((i + part) * span).coerceIn(0f, 1f - span) to span
}

/** The thumb's drawn height on a [track] that tall: its share ([span]), but never shorter than [least]. */
internal fun thumbHeight(track: Float, span: Float, least: Float): Float = maxOf(track * span.coerceIn(0f, 1f), minOf(track, least))

/**
 * The page a tap on the scroll bar's track goes to: the one whose thumb would sit nearest the finger. [y] is down from
 * the track's top, [track] its height, [thumb] the thumb's drawn height ([thumbHeight]). The top of the track is the
 * first page, the bottom the last; a tap on the thumb is the page it's on.
 */
internal fun pageAt(y: Float, track: Float, thumb: Float, pages: Int): Int {
    if (pages <= 1 || track <= thumb) return 0
    // Page i's thumb is centred i / (pages − 1) of the way along what the thumb travels, as [Bar] draws it.
    val along = ((y - thumb / 2) / (track - thumb)).coerceIn(0f, 1f)
    return kotlin.math.round(along * (pages - 1)).toInt().coerceIn(0, pages - 1)
}

/**
 * The row that crosses the bottom of the page is not drawn, so a list never ends mid-line. A row that reports
 * its lines ([lineBottoms]: how far each line's bottom is above the row's bottom) keeps the lines that fit, so a long passage
 * fills the page to its last whole line instead of leaving a gap.
 * [LazyListItemInfo.offset] is in the same coordinates as [LazyListLayoutInfo.viewportStartOffset].
 */
/**
 * The first row a page doesn't show: the one cut off at the bottom ([end]), or the heading over it, which goes to the
 * next page with it. A heading that just fits at the bottom, its rows still to come, counts too. Null when every row
 * on screen is whole.
 */
private fun cutRow(info: androidx.compose.foundation.lazy.LazyListLayoutInfo, end: Int = info.viewportEndOffset): androidx.compose.foundation.lazy.LazyListItemInfo? {
    val start = info.viewportStartOffset
    val rows = info.visibleItemsInfo
    var i = rows.indexOfFirst { it.offset > start + 1 && it.offset + it.size > end + 1 }
    if (i < 0) {
        val last = rows.lastOrNull() ?: return null
        if (last.contentType != PageHeading || last.index >= info.totalItemsCount - 1 || last.offset <= start + 1) return null
        i = rows.lastIndex
    }
    while (i > 0 && rows[i - 1].contentType == PageHeading && rows[i - 1].offset > start + 1) i--
    return rows[i]
}

/** Where a lazy list stops showing its rows, down from its top, or null when every row on screen is whole. */
private fun hiddenFrom(info: androidx.compose.foundation.lazy.LazyListLayoutInfo, lineBottoms: Map<Int, IntArray>?): Int? {
    val cut = cutRow(info) ?: return null
    // A row that reports its lines (a transcript passage) shows the whole lines that fit.
    val fits = lineBottoms?.get(cut.index)?.map { cut.size - it }?.lastOrNull { cut.offset + it <= info.viewportEndOffset } ?: 0
    return (cut.offset + fits - info.viewportStartOffset).coerceAtLeast(0)
}

/**
 * Stops touches reaching rows a page doesn't draw: without it a tap on the white space under the last whole row would
 * open, switch or delete a row nobody can see. It lies over the list from [from] down; swipes there still reach the
 * list's own box, behind it, and turn the page. [from] is read as it's laid out, so it composes nothing.
 */
@Composable
private fun HiddenRowGuard(from: () -> Int?) {
    Box(Modifier.fillMaxSize().layout { measurable, constraints ->
        val top = (from() ?: constraints.maxHeight).coerceIn(0, constraints.maxHeight)
        val guard = measurable.measure(androidx.compose.ui.unit.Constraints.fixed(constraints.maxWidth, constraints.maxHeight - top))
        layout(constraints.maxWidth, constraints.maxHeight) { guard.place(0, top) }
    }.pointerInput(Unit) { })
}

private fun Modifier.clipCutRow(state: LazyListState, lineBottoms: Map<Int, IntArray>? = null, spread: (() -> LazySpread)? = null): Modifier = drawWithContent {
    // Rows past the page's end aren't placed at all ([LazySpread]): only the last one's line is left to take off.
    if (spread != null) {
        drawContent()
        val s = spread()
        state.layoutInfo.visibleItemsInfo.lastOrNull { it.index < s.hidden && it.offset + it.size <= state.layoutInfo.viewportEndOffset + 1 }?.let {
            val foot = it.offset + it.size - state.layoutInfo.viewportStartOffset + s.shift(it.index)
            lastRowLine(foot)
            if (s.gap > 1) lastRowLine(foot + s.gap / 2)
        }
        return@drawWithContent
    }
    val info = state.layoutInfo
    val start = info.viewportStartOffset
    val cut = hiddenFrom(info, lineBottoms)
    val bottom = if (cut == null) size.height else cut.toFloat().coerceIn(0f, size.height)
    // A row that reports its lines and starts above the page (the transcript, centred on the line being read)
    // shows from its first whole line, so the top doesn't begin on half a line either.
    val over = info.visibleItemsInfo.firstOrNull { it.offset < start - 1 && it.offset + it.size > start }
    val firstWhole = over?.let { o -> lineBottoms?.get(o.index)?.map { o.offset + o.size - it }?.firstOrNull { it >= start } }
    val top = firstWhole?.let { (it - start).toFloat().coerceIn(0f, bottom) } ?: 0f
    if (cut == null && top == 0f) drawContent()
    else {
        val canvas = this
        clipRect(top = top, bottom = bottom) { canvas.drawContent() }
        if (top > 0f) drawRect(Color.White, size = Size(size.width, top))
        if (bottom < size.height) drawRect(Color.White, topLeft = Offset(0f, bottom), size = Size(size.width, size.height - bottom))
    }
    // No line under the page's last row ([lastRowLine]); running text (the transcript) has no lines to drop.
    if (lineBottoms == null) info.visibleItemsInfo.lastOrNull { it.offset + it.size - start <= bottom + 1 }
        ?.let { lastRowLine(it.offset + it.size - start) }
}

/**
 * Paints out the dotted line under a page's last whole row, whose foot is [bottom] (the author, Nov 24: "matching how you
 * dont have a dot dot dot line on top of a list"): a page then has lines only between its rows, and ends as it starts.
 * A row's line is its last 1 dp, so that much is painted white as the list draws; nothing is composed or laid out for it.
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.lastRowLine(bottom: Int) {
    val line = kotlin.math.ceil(1.dp.toPx())
    drawRect(Color.White, topLeft = Offset(0f, bottom - line), size = Size(size.width, line))
}

/**
 * Mudita's scroll bar: ▲, an outlined track with a black thumb, ▼. An arrow is solid while there's a page that
 * way and faint, finely hatched, at the end, as in the Phone and Contacts apps; each one turns a page. A tap on the
 * track, anywhere the full width of the bar between the arrows, goes to the page there ([onJump], [pageAt]).
 * [place] is read as it draws, after the list's layout: the bar is right in the list's first draw, and a page turn
 * redraws it without composing anything. Null while the list is still finding out: the bar keeps its room, undrawn.
 */
/** The room the scroll bar takes at the right of a list, for rows whose height mustn't depend on whether it's there. */
internal val ScrollBarRoom get() = 48.dp + Space.GutterEnd

@Composable
private fun Bar(place: () -> BarPlace?, onBack: () -> Unit, onForward: () -> Unit, onJump: (Int) -> Unit) {
    val jump by rememberUpdatedState(onJump)
    Column(Modifier.padding(end = Space.GutterEnd).width(48.dp).fillMaxHeight().padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Arrow(up = true, enabled = { place()?.canBack }, onClick = onBack)
        // The track is 9 dp wide, but a tap anywhere across the bar counts. On release, like every tap here, and with
        // nothing shown while the finger is down. No semantics: a screen reader turns pages with the arrows.
        Box(Modifier.weight(1f).fillMaxWidth().pointerInput(Unit) {
            detectTapGestures { tap ->
                val p = place() ?: return@detectTapGestures
                val pad = TrackEnds.toPx()
                val track = size.height - 2 * pad
                jump(pageAt(tap.y - pad, track, thumbHeight(track, p.span, ThumbLeast.toPx()), p.pages))
            }
        }, contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxHeight().padding(vertical = TrackEnds).width(9.dp)) {
                val p = place() ?: return@Canvas
                val w = size.width
                val r = CornerRadius(w / 2)
                drawRoundRect(Color.Black, cornerRadius = r, style = Stroke(1.5.dp.toPx()))
                val thumb = p.span.coerceIn(0f, 1f)
                // Never shorter than a fingertip's glance, and placed so the last page always touches the bottom.
                val h = thumbHeight(size.height, thumb, ThumbLeast.toPx())
                val top = if (thumb >= 1f) 0f else (p.start / (1f - thumb)).coerceIn(0f, 1f) * (size.height - h)
                drawRoundRect(Color.Black, topLeft = Offset(0f, top), size = Size(w, h), cornerRadius = r)
            }
        }
        Arrow(up = false, enabled = { place()?.more }, onClick = onForward)
    }
}

/** The space between each arrow and the end of the track. */
private val TrackEnds = 8.dp

/** The shortest the thumb is drawn. */
private val ThumbLeast = 20.dp

/** [enabled] is null while the list is still finding out: nothing is drawn yet. At the end, a tap does nothing. */
@Composable
private fun Arrow(up: Boolean, enabled: () -> Boolean?, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).semantics {
        contentDescription = if (up) Words.of(R.string.common_previous_page) else Words.of(R.string.common_next_page)
        if (enabled() != true) disabled()
    }.clickable(role = Role.Button) { if (enabled() == true) onClick() }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(width = 18.dp, height = 11.dp)) {
            val on = enabled() ?: return@Canvas
            val p = Path().apply {
                if (up) { moveTo(size.width / 2, 0f); lineTo(size.width, size.height); lineTo(0f, size.height) }
                else { moveTo(0f, 0f); lineTo(size.width, 0f); lineTo(size.width / 2, size.height) }
                close()
            }
            if (on) drawPath(p, Color.Black)
            else clipPath(p) {
                // Nowhere to go: fine vertical hatching, light, like Mudita's.
                var x = 0f
                while (x < size.width) { drawLine(Color.Black.copy(alpha = 0.45f), Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f); x += 2.5f }
            }
        }
    }
}

/** One page per swipe: up for the next, down for the one before. Nothing moves while the finger does. */
@Composable
private fun Modifier.pageSwipes(forward: () -> Unit, back: () -> Unit): Modifier {
    val ahead by rememberUpdatedState(forward)
    val previous by rememberUpdatedState(back)
    return pointerInput(Unit) {
    var total = 0f
    // Counted from where the finger passes the touch slop, so with it about 32 dp of travel turns a page.
    val min = 19.dp.toPx()
    detectVerticalDragGestures(
        onDragStart = { total = 0f },
        onDragEnd = { if (total < -min) ahead() else if (total > min) previous() },
        onDragCancel = { total = 0f },
    ) { change, dy -> change.consume(); total += dy }
}

}

/**
 * Without the scroll bar there are no ▲ ▼ keys, so the list itself offers the page turns to a screen reader.
 */
private fun Modifier.pageActions(back: () -> Unit, forward: () -> Unit): Modifier = semantics {
    customActions = listOf(
        CustomAccessibilityAction(Words.of(R.string.common_previous_page)) { back(); true },
        CustomAccessibilityAction(Words.of(R.string.common_next_page)) { forward(); true },
    )
}
