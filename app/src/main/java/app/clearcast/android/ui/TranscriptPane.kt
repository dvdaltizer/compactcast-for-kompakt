package app.clearcast.android.ui

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.BoxWithConstraints
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.clearcast.android.Actions
import app.clearcast.android.ClearcastApp
import app.clearcast.android.R
import app.clearcast.android.Words
import app.clearcast.android.model.Analysis
import app.clearcast.android.model.Clock
import app.clearcast.android.model.Episode
import app.clearcast.android.model.Kinds
import app.clearcast.android.model.Profanity
import app.clearcast.android.model.ScriptureRef
import app.clearcast.android.play.PlayerHub
import app.clearcast.android.play.Skip
import com.mudita.mmd.components.text.TextMMD
import kotlinx.coroutines.flow.filter

private val Past = Color.Black

/** How far above the middle of the list a passage's top sits when the transcript opens: half a typical passage. */
private val OPENS_ABOVE_MIDDLE = 36.dp

/** One row of the transcript: a line, a stretch of music, or a cut. */
internal sealed class Block(val start: Double) {
    /** [name]: who starts speaking here (shown only where the speaker changes); [who]: who's speaking, for renaming. */
    class Said(start: Double, val end: Double, val text: String, val stamp: Boolean, val music: Boolean, val name: String? = null, val who: Int? = null) : Block(start)
    class Music(start: Double) : Block(start)
    class Cut(val skip: Skip, val text: String) : Block(skip.start)
}

/**
 * The transcript, in place of the artwork: plain paragraphs, the line being
 * spoken in bold; all text stays black for E Ink, a small timecode about once a
 * minute, and ♪ where there's music. Tap a line to play from there. Cuts are
 * a patterned block with separate Play anyway and Keep this section buttons (with Undo). Follows along by jumping a page at a time, never scrolling
 * smoothly, which suits E Ink. The open book at the top right gives the words the whole screen ([TranscriptReader]):
 * [onRead] is told the passage to open at, or null to follow the audio, and [startAt] says the same on coming back.
 */
@Composable
fun TranscriptPane(ui: PlayerHub.Ui, e: Episode, analysis: Analysis?, startAt: Double?, modifier: Modifier, onClose: () -> Unit,
                   onRead: (Double?) -> Unit, onRename: (Int) -> Unit) {
    // Chapters is one tap away from the chapter bar's list button, the same place as on every player screen.
    val hub = ClearcastApp.player
    val (clean, godsName) = censoring(e)
    val blocks = remember(analysis, ui.skips) { analysis?.let { transcriptBlocks(it, ui.skips) } ?: emptyList() }
    val marks = remember(blocks) { blocks.map { it.start }.sorted() }
    // Made once: the list asks for every row's key each time the passage being read changes.
    val keys = remember(blocks) { blocks.mapIndexed { i, b -> "${b.javaClass.simpleName}:${b.start}:$i" } }
    // The line in bold changes right as it's spoken (the player's own position only updates every few seconds).
    val pos = followPosition(ui, marks)
    // Who's speaking, asked of the AI once, the first time an episode's transcript is opened.
    LaunchedEffect(e.id, analysis?.transcript?.size) { if (analysis?.speakersChecked == false) app.clearcast.android.edit.Speakers.findLater(e.id) }
    if (blocks.isEmpty()) {
        Column(modifier) {
            PaneHeader(Words.of(R.string.player_transcript), onClose)
            ProcessingNote(e, chapters = false, Modifier.weight(1f).fillMaxWidth())
        }
        return
    }
    val current = blocks.indexOfLast { it.start <= pos + 0.01 }.coerceAtLeast(0)
    // Opens about where following would put the passage, in one draw (the list's edge padding is half its height, so
    // a passage's top starts at the middle): moving it after the first draw would show on E Ink as a second jump.
    // Back from a page turned to by hand in reading mode, it opens at that page's first passage instead, and stays there.
    val opens = remember { startAt?.let { t -> blocks.indexOfLast { it.start <= t + 0.01 }.coerceAtLeast(0) } ?: current }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = opens, initialFirstVisibleItemScrollOffset = with(androidx.compose.ui.platform.LocalDensity.current) { OPENS_ABOVE_MIDDLE.roundToPx() })
    var opened by remember { mutableStateOf(false) }
    var following by rememberSaveable(e.id) { mutableStateOf(startAt == null) }
    // Until it's moved, reading mode goes back to the very page it came from.
    var cameFrom by remember { mutableStateOf(startAt) }
    // The list's height, through derivedStateOf and only here: layoutInfo is new after every layout, and reading it in
    // composition recomposed the pane each time.
    val listHeight = remember(list) { derivedStateOf { list.layoutInfo.viewportEndOffset - list.layoutInfo.viewportStartOffset } }
    LaunchedEffect(current, following, blocks, androidx.compose.ui.platform.LocalDensity.current.fontScale) {
        if (!following) return@LaunchedEffect
        snapshotFlow { listHeight.value }.filter { it > 0 }.collect {
            // One discrete move per new passage, so E Ink redraws once: the passage centered (long ones at their top)
            // using its measured height when it's on screen, else the height of the passage before it.
            val info = list.layoutInfo
            val view = info.viewportEndOffset - info.viewportStartOffset
            val shown = info.visibleItemsInfo.firstOrNull { it.index == current }
            val size = shown?.size ?: info.visibleItemsInfo.firstOrNull { it.index == current - 1 }?.size ?: 0
            val target = maxOf(0, (view - size) / 2)
            if (shown != null) {
                val move = shown.offset - (info.viewportStartOffset + target)
                // Just opened and near enough to the middle: it stays, rather than draw again for the sake of a few pixels.
                val nearEnough = !opened && kotlin.math.abs(move) < view / 8
                opened = true
                if (move != 0 && !nearEnough) list.scrollBy(move.toFloat())
            } else {
                // An item scrolled to offset k sits at layout offset -k (the same frame as viewportStartOffset).
                list.scrollToItem(current, -(info.viewportStartOffset + target))
            }
        }
    }
    Column(modifier) {
        PaneHeader(Words.of(R.string.player_transcript), onClose) {
            // A page turned by hand stops following; this goes back to it. ("Read freely" was here too until 1.0.68: a swipe
            // does that, and it read like the reading mode beside it.)
            if (!following) TextMMD(Words.of(R.string.player_follow), style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold, modifier = Modifier.heightIn(min = 48.dp)
                    .clickable(role = Role.Button) { following = true; cameFrom = null }.padding(horizontal = 8.dp, vertical = 14.dp))
            PressIcon(Words.of(R.string.player_reading_mode), {
                // Reading freely: from the first passage that starts on this page.
                val info = list.layoutInfo
                val top = info.visibleItemsInfo.firstOrNull { it.offset >= info.viewportStartOffset } ?: info.visibleItemsInfo.firstOrNull()
                onRead(if (following) null else cameFrom ?: top?.let { blocks.getOrNull(it.index)?.start })
            }) { BookIcon(26.dp) }
        }
        // Each passage's lines (how far each ends above the passage's bottom), so the page fills to the last whole line.
        val lines = remember(blocks) { HashMap<Int, IntArray>() }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            // Running text, as a conversation in SMS: no scroll bar. The minute stamps and the bold passage say where you are.
            PagedLazyColumn(Modifier.fillMaxSize(), state = list, onUserPage = { following = false; cameFrom = null }, edgePadding = maxHeight / 2, hideCutRow = true, lineBottoms = lines,
                scrollBar = false) {
                itemsIndexed(blocks, key = { i, _ -> keys[i] }) { i, b -> BlockRow(b, i, current, e, clean, godsName, { lines[i] = it }, onRename) { following = true } }
            }
        }
    }
}

/** Whether [e]'s words are censored on the page, as they're muted in the audio, and God's name in vain with them. */
@Composable
internal fun censoring(e: Episode): Pair<Boolean, Boolean> {
    val settings by ClearcastApp.settings.values.collectAsState()
    val clean = e.cleanListening ?: ClearcastApp.lib.podcast(e.podcastId)?.rules?.cleanListening ?: settings.cleanListening
    return clean to (clean && settings.muteGodsName)
}

/** A cut's name and how long it is: "Sponsor · 1:20". */
internal fun cutLabel(s: Skip) = "${s.shownLabel.replaceFirstChar { it.uppercase() }} · ${Clock.format(s.end - s.start)}"

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BlockRow(b: Block, i: Int, current: Int, e: Episode, clean: Boolean, godsName: Boolean, onLines: (IntArray) -> Unit, onRename: (Int) -> Unit, onSeek: () -> Unit) {
    val hub = ClearcastApp.player
    val ink = if (i < current) Past else Color.Black
    // Censored as each row is drawn: a whole transcript at once held up opening it.
    val said = when (b) { is Block.Said -> b.text; is Block.Cut -> b.text; else -> "" }
    val text = remember(said, clean, godsName) { if (clean) Profanity.censor(said, godsName) else said }
    when (b) {
        is Block.Said -> Column(
            Modifier.fillMaxWidth().semantics { stateDescription = Words.of(if (i == current) R.string.player_passage_current else if (i < current) R.string.player_already_heard else R.string.player_passage_upcoming) }.combinedClickable(role = Role.Button, onClickLabel = Words.of(R.string.player_play_from, Clock.format(b.start)), onClick = { onSeek(); hub.seek(b.start); if (!hub.player.isPlaying) hub.toggle() },
                    // Hold a passage to name whoever's speaking in it.
                    onLongClickLabel = if (b.who != null) Words.of(R.string.player_rename_speaker) else null, onLongClick = b.who?.let { w -> { onRename(w) } })
                .padding(start = Space.Margin, end = Space.Margin, top = if (b.stamp) 10.dp else 5.dp, bottom = 5.dp),
        ) {
            // Who starts speaking here, in small bold, like a script; the minute mark beside it. A tap on it is a tap on
            // the passage (fingers move around the transcript); renaming is a deliberate hold on the passage.
            if (b.name != null || b.stamp) Row(Modifier.padding(bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                if (b.name != null) TextMMD(b.name, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = Color.Black,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (b.stamp) TextMMD(if (b.name != null) "  ·  ${Clock.format(b.start)}" else Clock.format(b.start),
                    style = MaterialTheme.typography.labelSmall, color = Past)
            }
            // How far each line ends above the passage's bottom (the text is last, over 5 dp of padding).
            val pad = with(androidx.compose.ui.platform.LocalDensity.current) { 5.dp.roundToPx() }
            TextMMD(text + if (b.music) "  ♪" else "", style = MaterialTheme.typography.bodyMedium, color = ink,
                fontWeight = if (i == current) FontWeight.Bold else FontWeight.Normal,
                onTextLayout = { l -> onLines(IntArray(l.lineCount) { n -> pad + l.size.height - kotlin.math.ceil(l.getLineBottom(n)).toInt() }) })
        }
        is Block.Music -> TextMMD("♪", style = MaterialTheme.typography.bodyMedium, color = ink,
            fontWeight = if (i == current) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.padding(start = Space.Margin, top = 5.dp, bottom = 5.dp))
        is Block.Cut -> {
            val label = b.skip.shownLabel.replaceFirstChar { it.uppercase() }
            Row(Modifier.fillMaxWidth().padding(start = Space.Margin, end = Space.Margin, top = 6.dp, bottom = 6.dp)) {
                androidx.compose.foundation.Canvas(Modifier.width(7.dp).height(44.dp)) {
                    drawCut(cutPattern(b.skip.kind), androidx.compose.ui.geometry.Offset.Zero, size)
                    drawRect(Color.Black, style = androidx.compose.ui.graphics.drawscope.Stroke(0.8.dp.toPx()))
                }
                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                    TextMMD(cutLabel(b.skip), style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold)
                    if (text.isNotBlank()) TextMMD(text, style = MaterialTheme.typography.labelMedium, color = Color.Black,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                    TextMMD(Words.of(R.string.player_play_anyway), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                        modifier = Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { onSeek(); hub.playCut(b.skip.id) }
                            .padding(vertical = 14.dp))
                    TextMMD(Words.of(R.string.player_keep_section), style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { Actions.removeCut(e.id, b.skip.id, label) }
                            .padding(vertical = 14.dp))
                }
            }
        }
    }
}

/** Lines in order, with music gaps marked, cuts gathered into blocks, and a timecode about once a minute. */
internal fun transcriptBlocks(a: Analysis, skips: List<Skip>): List<Block> {
    val transcript = a.transcript
    if (transcript.isEmpty()) return emptyList()
    val music = a.segments.filter { it.kind == "themeSong" }
    val cuts = skips.sortedBy { it.start }
    val turns = a.turns.sortedBy { it.start }
    var turn = -1
    val out = mutableListOf<Block>()
    var k = 0
    var lastStamp = Double.NEGATIVE_INFINITY
    var lastEnd = 0.0
    var lastSpeaker: Int? = null
    // Each speaker's name looked up once, not at every change of speaker.
    val labels = HashMap<Int, String>()
    while (k < transcript.size) {
        val line = transcript[k]
        // A long silence in the transcript is almost always music.
        if (line.start - lastEnd >= 8) out += Block.Music(lastEnd + 0.5)
        val mid = (line.start + line.end) / 2
        val c = cuts.firstOrNull { it.start <= mid && mid < it.end }
        if (c != null) {
            val said = StringBuilder()
            while (k < transcript.size && (transcript[k].start + transcript[k].end) / 2 < c.end) {
                if (said.isNotEmpty()) said.append(' ')
                said.append(transcript[k].text)
                lastEnd = transcript[k].end
                k++
            }
            out += Block.Cut(c, said.toString())
        } else {
            val stamp = line.start - lastStamp >= 60
            if (stamp) lastStamp = line.start
            // Who's speaking: the turns are walked along with the lines, not searched for each line.
            while (turn + 1 < turns.size && turns[turn + 1].start <= line.start + 0.01) turn++
            val speaker = turns.getOrNull(turn)?.let { t -> a.speakers.firstOrNull { it.id == t.speaker } }
            val name = speaker?.takeIf { it.id != lastSpeaker }?.let { s -> labels.getOrPut(s.id) { speakerLabel(s) } }
            if (speaker != null) lastSpeaker = speaker.id
            out += Block.Said(line.start, line.end, line.text, stamp, music.any { it.start <= mid && mid < it.end }, name, speaker?.id)
            lastEnd = line.end
            k++
        }
    }
    return out
}

/**
 * A Bible reading in place of the artwork: the reference and translation,
 * then the verse at a steady, readable size. A verse too long for the square
 * goes on to a second square (and a third…) instead of being cut off; each
 * square shows while its part is being read, timed by where its words fall in
 * the verse. Text only, no scrolling (it smears on E Ink).
 *
 * The same controls as the full page ([ScriptureReader]): ˄ makes this show's
 * readings full page, × closes it, the sides turn squares, the pill holds the
 * page or follows the reading again, and the reference lists every passage.
 */
@Composable
fun ScriptureCard(refs: List<ScriptureRef>, index: Int, ui: PlayerHub.Ui, heldPage: Int?, canFollow: Boolean,
                  onHold: (Int, Int) -> Unit, onFollow: () -> Unit, onClose: () -> Unit, onExpand: () -> Unit, onList: () -> Unit,
                  modifier: Modifier) {
    val r = refs[index]
    val shape = RoundedCornerShape(8.dp)
    Column(modifier.border(1.dp, Color.Black, shape).padding(bottom = 6.dp)) {
        Box(Modifier.fillMaxWidth().padding(top = 12.dp)) {
            // The reference: tap for every passage in the episode.
            Column(Modifier.fillMaxWidth().padding(horizontal = 44.dp).clickable(onClick = onList)) {
                TextMMD(r.reference, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                // Which Bible it's read from ("ESV"), under the reference.
                if (r.translation.isNotBlank()) TextMMD(r.translation, style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 2.dp))
            }
            // Full page for this show's readings (Scripture mode), opposite the ×.
            Box(Modifier.align(Alignment.TopStart).size(44.dp).clickable(onClick = onExpand), contentAlignment = Alignment.Center) {
                androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Default.KeyboardArrowUp, contentDescription = Words.of(R.string.player_scripture_mode),
                    tint = Color.Black, modifier = Modifier.size(26.dp))
            }
            Box(Modifier.align(Alignment.TopEnd).size(44.dp).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Default.Close, contentDescription = Words.of(R.string.player_close_scripture),
                    tint = Color.Black, modifier = Modifier.size(22.dp))
            }
        }
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp)) {
            val style = MaterialTheme.typography.bodyLarge.copy(textAlign = TextAlign.Center)
            val measurer = androidx.compose.ui.text.rememberTextMeasurer()
            // The words sit between the side buttons, above the pill.
            val density = androidx.compose.ui.platform.LocalDensity.current
            val side = with(density) { 36.dp.roundToPx() }
            val width = constraints.maxWidth - 2 * side
            val height = constraints.maxHeight - with(density) { 44.dp.roundToPx() }
            fun pagesOf(ref: ScriptureRef) = scripturePages(ref.text.ifBlank { " " }, measurer, style, width, height)
            val pages = remember(r, width, height) { pagesOf(r) }
            // Each square from where its first word falls in the verse's reading time.
            val total = r.text.length.coerceAtLeast(1)
            val marks = remember(pages, r.start, r.end) { pages.map { r.start + (r.end - r.start) * it.first / total } }
            val at = followPosition(ui, marks)
            val page = (heldPage ?: marks.indexOfLast { it <= at }.coerceAtLeast(0)).coerceIn(0, pages.lastIndex)
            val canBack = page > 0 || index > 0
            val canAhead = page < pages.lastIndex || index < refs.lastIndex
            fun back() {
                if (page > 0) onHold(index, page - 1)
                else if (index > 0) onHold(index - 1, pagesOf(refs[index - 1]).lastIndex)
            }
            fun ahead() {
                if (page < pages.lastIndex) onHold(index, page + 1) else if (index < refs.lastIndex) onHold(index + 1, 0)
            }
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    // The sides of the card are the back and ahead buttons, the full height of the words.
                    SideSpot(canBack, ::back) { androidx.compose.material.icons.Icons.AutoMirrored.Filled.KeyboardArrowLeft }
                    Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                        TextMMD(pages[page].second, style = style, modifier = Modifier.fillMaxWidth())
                    }
                    SideSpot(canAhead, ::ahead) { androidx.compose.material.icons.Icons.AutoMirrored.Filled.KeyboardArrowRight }
                }
                // Hold page / Follow / Done in the middle; where you are in a verse that runs over squares beside it.
                Box(Modifier.fillMaxWidth().height(44.dp)) {
                    ScripturePill(heldPage != null, canFollow, onHold = { onHold(index, page) }, onFollow = onFollow,
                        modifier = Modifier.align(Alignment.Center))
                    if (pages.size > 1) TextMMD(Words.of(R.string.player_page_of, Words.number(page + 1), Words.number(pages.size)), style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.align(Alignment.CenterEnd).padding(end = 14.dp))
                }
            }
        }
    }
}

@Composable
fun SideSpot(enabled: Boolean, onClick: () -> Unit, icon: () -> androidx.compose.ui.graphics.vector.ImageVector) {
    Box(Modifier.width(36.dp).fillMaxHeight().then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center) {
        if (enabled) androidx.compose.material3.Icon(icon(), contentDescription = null, tint = Color.Black, modifier = Modifier.size(26.dp))
    }
}

/** A verse split into squares that each fit [width] × [height], at line breaks: each part's start in the text, and its words. */
private fun scripturePages(text: String, measurer: androidx.compose.ui.text.TextMeasurer, style: androidx.compose.ui.text.TextStyle,
                           width: Int, height: Int): List<Pair<Int, String>> {
    val layout = measurer.measure(text, style, constraints = androidx.compose.ui.unit.Constraints(maxWidth = maxOf(1, width)))
    if (layout.size.height <= height) return listOf(0 to text)
    val room = maxOf(1, height)
    val out = mutableListOf<Pair<Int, String>>()
    var first = 0
    while (first < layout.lineCount) {
        var last = first
        while (last + 1 < layout.lineCount && layout.getLineBottom(last + 1) - layout.getLineTop(first) <= room) last++
        val a = layout.getLineStart(first)
        val b = layout.getLineEnd(last)
        out += a to text.substring(a, b).trim()
        first = last + 1
    }
    return out
}
