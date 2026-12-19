package app.clearcast.android.ui

import android.app.Activity
import android.view.Window
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.clearcast.android.Actions
import app.clearcast.android.ClearcastApp
import app.clearcast.android.R
import app.clearcast.android.Words
import app.clearcast.android.model.Analysis
import app.clearcast.android.model.Clock
import app.clearcast.android.model.Episode
import app.clearcast.android.model.Profanity
import app.clearcast.android.model.Snip
import app.clearcast.android.play.PlayerHub
import com.mudita.mmd.components.text.TextMMD
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** A page with the whole screen, the status bar's strip too. */
object FullPage {
    var on by mutableStateOf(false)
        private set

    fun enter(window: Window) {
        if (on) return
        WindowCompat.getInsetsController(window, window.decorView).run {
            // Pulled down from the top, the bar lies over the page for a moment and goes, rather than push the page down.
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.statusBars())
        }
        on = true
    }

    fun leave(window: Window) {
        if (!on) return
        WindowCompat.getInsetsController(window, window.decorView).run {
            show(WindowInsetsCompat.Type.statusBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
        }
        on = false
    }
}

/** The side keys turn a reading page while nothing plays (MainActivity hands them here); they're the volume otherwise. */
object PageTurns {
    var handler: ((forward: Boolean) -> Unit)? = null
}

/** The transcript laid out last, so going back to it is instant. */
private object LastBook {
    var key: List<Any?>? = null
    var of: Analysis? = null
    var book: ReadingBook? = null
}

// A printed page's margins, wider than a list's.
private val MARGIN = 24.dp
private val TOP = 20.dp
private val FOOT = 40.dp

/**
 * Reading mode: the transcript with the whole screen, as the Bible reads along (the author, Dec 15). Pages of running text
 * that turn one at a time as the audio gets to each page's first word, with a bar in the margin beside the sentence being
 * said (a bar, not bold, so no line ever moves). A swipe or, while paused, a side key turns a page by hand; it then
 * stays, until Follow or the audio gets to it. A small play or pause is in the corner; a tap on the page goes back to
 * the transcript and the rest of its controls. Holding a sentence chooses it, as a verse in the Bible, and taps add more:
 * Highlight keeps them as a snip, whose words stay highlighted here, Copy puts them on the clipboard, and Play goes there.
 *
 * [startAt] is where to open (null: where the audio is), and [onClose] is told the same. The screen stays awake while it
 * reads along, since nobody touches it then.
 */
@Composable
fun TranscriptReader(ui: PlayerHub.Ui, e: Episode, analysis: Analysis?, startAt: Double?, onClose: (Double?) -> Unit) {
    val window = (LocalContext.current as Activity).window
    val density = LocalDensity.current
    val (clean, godsName) = censoring(e)
    val measurer = rememberTextMeasurer(cacheSize = 0) // no cache, so it can measure off the main thread
    val body = MaterialTheme.typography.bodyLarge.copy(color = Color.Black, lineHeight = 1.5.em)
    val heading = MaterialTheme.typography.titleLarge.copy(color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 23.sp, lineHeight = 1.25.em)
    val small = MaterialTheme.typography.labelMedium.copy(color = Color.Black, fontWeight = FontWeight.Bold)
    var book by remember(e.id) { mutableStateOf<ReadingBook?>(null) }
    /** The page turned to by hand; null while the page follows the audio. */
    var held by remember(e.id) { mutableStateOf<Int?>(null) }

    LaunchedEffect(e.id, analysis, ui.skips, ui.chapters, clean, godsName) {
        // Nothing to read (the next episode began, with no transcript yet): back to the pane, which says so.
        if (analysis == null || analysis.transcript.isEmpty()) { delay(1500); FullPage.leave(window); onClose(null); return@LaunchedEffect }
        val screen = window.decorView
        while (screen.height == 0) withFrameNanos {}
        val below = ViewCompat.getRootWindowInsets(screen)?.getInsets(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
        val look = with(density) {
            ReadingLook(body, heading, small, screen.width - 2 * MARGIN.roundToPx(), screen.height - below - (TOP + FOOT).toPx(), 16.dp.toPx(), 20.dp.toPx(), 2.dp.toPx(), 30.dp.toPx())
        }
        val key = listOf(e.id, ui.skips, ui.chapters, clean, godsName, look, density.density, density.fontScale)
        val made = if (LastBook.key == key && LastBook.of === analysis) LastBook.book else withContext(Dispatchers.Default) {
            ReadingBook.make(paragraphs(transcriptBlocks(analysis, ui.skips), ui.chapters, { if (clean) Profanity.censor(it, godsName) else it }, ::cutLabel), measurer, look)
        }.also { LastBook.key = key; LastBook.of = analysis; LastBook.book = it }
        if (made == null) { onClose(null); return@LaunchedEffect }
        // Laid out again (a transcript still being made, a cut kept): a page turned to by hand stays at its words.
        val old = book
        held = if (old == null) startAt?.let { made.pageAt(it) } else held?.let { made.pageAt(old.turns[it]) }
        book = made
        if (!ClearcastApp.settings.readingHint) { ClearcastApp.settings.readingHint = true; Feedback.show(Words.of(R.string.player_reading_mode_hint), 6) }
        FullPage.enter(window)
    }
    DisposableEffect(window) { onDispose { FullPage.leave(window) } }

    // Until the pages are ready the transcript stays up, so the screen changes once.
    val b = book ?: return
    /** Sentences held or tapped to keep or copy, by their place in the book; the page waits while there are any. */
    var chosen by remember(b) { mutableStateOf(emptySet<Int>()) }
    var followAfter by remember(b) { mutableStateOf(false) }
    // A highlight is a snip: every snip of this episode shows on its words, however it was made.
    val snips by ClearcastApp.snips.all.collectAsState()
    val lit = remember(b, snips, e.id) {
        snips.filter { it.episodeId == e.id }.associateWith { s -> b.places.indices.filter { i -> b.places[i].said.let { (it.start + it.end) / 2 in s.start..s.end } }.toSet() }
    }
    val at = followPosition(ui, b.marks)
    val heard = b.pageAt(at)
    val page = (held ?: heard).coerceIn(0, b.count - 1)
    val following = held == null || held == heard
    LaunchedEffect(following, chosen.isEmpty()) { if (following && chosen.isEmpty()) held = null }
    val shown by rememberUpdatedState(page)
    val follows by rememberUpdatedState(following)

    fun close() { FullPage.leave(window); onClose(if (follows) null else b.turns[shown]) }
    fun turn(forward: Boolean): Boolean {
        val to = shown + if (forward) 1 else -1
        chosen = emptySet()
        if (to !in 0 until b.count) return false
        held = to
        return true
    }
    /** Chooses [now], or puts the choosing away when it's empty and goes on following if it was. */
    fun choose(now: Set<Int>) {
        if (chosen.isEmpty() && now.isNotEmpty()) {
            followAfter = follows; held = shown
            // A message still up (the hint, an Undo) would cover the buttons.
            Feedback.finishActions()
        }
        chosen = now
        if (now.isEmpty() && followAfter) held = null
    }
    BackHandler { if (chosen.isNotEmpty()) choose(emptySet()) else close() }
    DisposableEffect(b) {
        PageTurns.handler = { turn(it) }
        onDispose { PageTurns.handler = null }
    }
    // The window's own flag: a view's keepScreenOn set while the screen went off and on was never let go again.
    DisposableEffect(window, ui.playing && following) {
        if (ui.playing && following) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    val pieces = remember(b, page) { b.pieces(page) }
    val drawn by rememberUpdatedState(pieces)
    val kept by rememberUpdatedState(lit)
    val context = LocalContext.current
    val place = b.placeAt(at)
    val swipe = with(density) { 60.dp.toPx() }
    val edge = with(density) { 36.dp.toPx() }
    Box(Modifier.fillMaxSize().background(Color.White)) {
        Box(Modifier.fillMaxSize()
            .semantics {
                text = AnnotatedString(b.textOf(page))
                stateDescription = Words.of(R.string.player_page_of, Words.number(page + 1), Words.number(b.count))
                onClick(Words.of(R.string.player_leave_reading_mode)) { close(); true }
                customActions = listOf(CustomAccessibilityAction(Words.of(R.string.common_next_page)) { turn(true) },
                    CustomAccessibilityAction(Words.of(R.string.common_previous_page)) { turn(false) })
            }
            .pointerInput(b) {
                fun sentence(at: Offset) = b.sentenceAt(drawn, at.x - MARGIN.toPx(), at.y - TOP.toPx())
                awaitEachGesture {
                    val down = awaitFirstDown()
                    var total = Offset.Zero
                    var lifted = false
                    suspend fun AwaitPointerEventScope.follow(untilMoved: Boolean) {
                        while (true) {
                            val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: run { lifted = true; return }
                            total += c.positionChange()
                            if (!c.pressed) { lifted = true; return }
                            if (untilMoved && total.getDistance() > viewConfiguration.touchSlop) return
                        }
                    }
                    val holds = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { follow(true); false } ?: true
                    if (holds) {
                        // Held, as a verse in the Bible: the sentence is chosen. One that's highlighted is chosen whole.
                        sentence(down.position)?.let { i -> choose(chosen + (kept.values.firstOrNull { i in it } ?: setOf(i))) }
                        if (!lifted) follow(false)
                        return@awaitEachGesture
                    }
                    if (!lifted) follow(false)
                    // Pulling the status bar down from the top edge isn't turning back.
                    if (down.position.y < edge && total.y > abs(total.x)) return@awaitEachGesture
                    // Left or up for the next page, right or down for the one before, as in the Bible.
                    val along = if (abs(total.x) > abs(total.y)) total.x else total.y
                    if (abs(along) > swipe) turn(along < 0)
                    else if (total.getDistance() > viewConfiguration.touchSlop) return@awaitEachGesture
                    // While choosing, a tap adds a sentence or takes it away.
                    else if (chosen.isNotEmpty()) sentence(down.position)?.let { i -> choose(if (i in chosen) chosen - i else chosen + i) }
                    else close()
                }
            }) {
            Canvas(Modifier.fillMaxSize()) {
                val margin = MARGIN.toPx()
                val top = TOP.toPx()
                val em = body.fontSize.toPx()
                for (p in pieces) {
                    // A highlighter's stroke under the words that are kept.
                    for (run in b.runs(lit.values.flatten().toSet())) for (l in p.linesOf(b, run))
                        drawRoundRect(Color(0xFFDEDEDE), Offset(margin + l.left - 2.dp.toPx(), top + p.y - p.top + l.baseline - em * 0.92f),
                            Size(l.right - l.left + 4.dp.toPx(), em * 1.22f), CornerRadius(2.dp.toPx()))
                    p.name?.let { drawText(it, topLeft = Offset(margin, top + p.nameY)) }
                    clipRect(0f, top + p.y - 1f, size.width, top + p.y + p.bottom - p.top + 1f) { drawText(p.layout, topLeft = Offset(margin, top + p.y - p.top)) }
                    // What's chosen, underlined in dots.
                    for (run in b.runs(chosen)) for (l in p.linesOf(b, run)) (top + p.y - p.top + l.baseline + 3.dp.toPx()).let { y ->
                        drawLine(Color.Black, Offset(margin + l.left, y), Offset(margin + l.right, y), 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())))
                    }
                    // A cut's pattern beside its name, as in the transcript and on the chapter bar.
                    b.paras[p.para].cut?.let { cut ->
                        val box = Size(7.dp.toPx(), p.bottom - p.top)
                        val corner = Offset(margin / 2 - box.width / 2, top + p.y)
                        drawCut(cutPattern(cut.kind), corner, box)
                        drawRect(Color.Black, corner, box, style = Stroke(0.8.dp.toPx()))
                    }
                    // The sentence being said: a bar in the margin beside its lines on this page.
                    if (place != null && place.para == p.para) {
                        val first = maxOf(p.first, p.layout.getLineForOffset(place.said.from))
                        val last = minOf(p.last, p.layout.getLineForOffset(maxOf(place.said.from, place.said.to - 1)))
                        if (first <= last) drawLine(Color.Black, Offset(margin / 2, top + p.y + p.layout.getLineTop(first) - p.top + 4.dp.toPx()),
                            Offset(margin / 2, top + p.y + p.layout.getLineBottom(last) - p.top - 4.dp.toPx()), 3.dp.toPx(), StrokeCap.Round)
                    }
                }
            }
        }
        Box(Modifier.align(Alignment.BottomCenter).height(FOOT), contentAlignment = Alignment.Center) {
            TextMMD(Words.of(R.string.player_page_of, Words.number(page + 1), Words.number(b.count)), style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
        // Play or pause without leaving the page (the author, Dec 15): small, in the corner, in line with the page's number.
        Box(Modifier.align(Alignment.BottomStart).size(width = 64.dp, height = 48.dp)
            .semantics { contentDescription = Words.of(if (ui.playing) R.string.common_pause else R.string.common_play) }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Button) { ClearcastApp.player.toggle() }
            .padding(start = MARGIN), contentAlignment = Alignment.BottomStart) {
            Box(Modifier.height(FOOT), contentAlignment = Alignment.Center) { PlayPauseIcon(ui.playing, 22.dp) }
        }
        // A page turned by hand: back to what's being said.
        if (!following) Box(Modifier.align(Alignment.BottomEnd).heightIn(min = 48.dp).clickable(role = Role.Button) { held = null }
            .padding(end = Space.Margin, start = Space.Margin, bottom = 5.dp), contentAlignment = Alignment.BottomCenter) {
            TextMMD(Words.of(R.string.player_follow), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, maxLines = 1,
                modifier = Modifier.border(1.5.dp, Color.Black, CircleShape).padding(horizontal = 14.dp, vertical = 4.dp))
        }
        if (chosen.isNotEmpty()) ChoiceBar(Modifier.align(Alignment.BottomCenter), highlighted = chosen.all { i -> lit.values.any { i in it } },
            onHighlight = {
                val over = lit.filterValues { c -> c.any { it in chosen } }.keys
                if (chosen.all { i -> lit.values.any { i in it } }) over.forEach { Actions.deleteSnip(it) }
                // Each run of sentences is a snip; one that takes in a snip already there changes it.
                else for (run in b.runs(chosen)) Actions.saveSnip(e.id, b.places[run.first].said.start, b.places[run.last].said.end, b.words(run),
                    over.firstOrNull { s -> lit[s].orEmpty().any { it in run } }?.id)
                choose(emptySet())
            },
            onCopy = {
                val runs = b.runs(chosen)
                val words = Snip(episodeId = e.id, showTitle = ClearcastApp.lib.podcast(e.podcastId)?.title.orEmpty(), episodeTitle = e.title,
                    start = b.places[runs.first().first].said.start, end = b.places[runs.last().last].said.end, quote = runs.joinToString(" … ") { b.words(it) }, title = "").shareText
                context.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText(Words.of(R.string.snips_clip_label), words))
                Feedback.show(Words.of(R.string.snips_copied))
                choose(emptySet())
            },
            playLabel = Words.of(R.string.player_play_from, Clock.format(b.places[chosen.min()].said.start)),
            onPlay = {
                val from = b.places[chosen.min()].said.start
                followAfter = true
                choose(emptySet())
                ClearcastApp.player.seek(from)
                if (!ClearcastApp.player.player.isPlaying) ClearcastApp.player.toggle()
            })
    }
}

/** A line of a sentence on the page, within its paragraph's layout. */
private class Stretch(val left: Float, val right: Float, val baseline: Float)

/** Where sentences [run] are on this piece of the page. */
private fun ReadingBook.Piece.linesOf(b: ReadingBook, run: IntRange): List<Stretch> {
    val here = run.filter { b.places[it].para == para }
    if (here.isEmpty()) return emptyList()
    val from = b.places[here.first()].said.from
    val to = b.places[here.last()].said.to
    return (maxOf(first, layout.getLineForOffset(from))..minOf(last, layout.getLineForOffset(maxOf(from, to - 1)))).map { l ->
        val a = if (from > layout.getLineStart(l)) layout.getHorizontalPosition(from, true) else layout.getLineLeft(l)
        val z = if (to < layout.getLineEnd(l, visibleEnd = true)) layout.getHorizontalPosition(to, true) else layout.getLineRight(l)
        Stretch(minOf(a, z), maxOf(a, z), layout.getLineBaseline(l))
    }
}

/**
 * What to do with the chosen sentences, over the foot of the page: Highlight (a snip; Remove for one already there), Copy,
 * and Play from the first of them.
 */
@Composable
private fun ChoiceBar(modifier: Modifier, highlighted: Boolean, onHighlight: () -> Unit, onCopy: () -> Unit, playLabel: String, onPlay: () -> Unit) {
    Column(modifier.fillMaxWidth().background(Color.White).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}) {
        Box(Modifier.fillMaxWidth().height(2.25.dp).background(Color.Black))
        Row(Modifier.fillMaxWidth().height(48.dp)) {
            Choice(Words.of(if (highlighted) R.string.common_remove else R.string.player_highlight), onHighlight) { HighlightGlyph(struck = highlighted) }
            Choice(Words.of(R.string.snips_copy), onCopy) { CopyGlyph() }
            Choice(Words.of(R.string.common_play), onPlay, Modifier.semantics { contentDescription = playLabel }) { PlayPauseIcon(false, 20.dp) }
        }
    }
}

@Composable
private fun RowScope.Choice(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: @Composable () -> Unit) {
    Row(modifier.weight(1f).fillMaxHeight().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = onClick),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        icon()
        TextMMD(label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp))
    }
}
