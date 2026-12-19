package app.clearcast.android.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.clearcast.android.ClearcastApp
import app.clearcast.android.R
import app.clearcast.android.Words
import app.clearcast.android.model.Scripture
import app.clearcast.android.model.ScriptureRef
import app.clearcast.android.play.PlayerHub
import com.mudita.mmd.components.text.TextMMD

/**
 * Scripture mode: the whole player as a Bible page, like YouVersion. The
 * passage being read, word for word in the translation read, with the book
 * and chapter as a heading and small verse numbers; the verse being read is
 * shaded (shading, not bold, so the lines never re-wrap and the page never
 * shifts). Pages turn as the reading goes, one redraw each.
 *
 * The same controls as the card ([ScriptureCard]): ˅ makes this show's
 * readings a card again, × closes scripture until the next passage, the sides
 * turn pages (on into the episode's other passages), the pill holds the page
 * or follows the reading again, and the reference lists every passage. −15 and
 * play or pause (the audio) stay at the bottom.
 */
@Composable
fun ScriptureReader(refs: List<ScriptureRef>, passages: List<Scripture.Passage>, lines: List<app.clearcast.android.model.Line>,
                    index: Int, ui: PlayerHub.Ui, heldPage: Int?,
                    canFollow: Boolean, onHold: (Int, Int) -> Unit, onFollow: () -> Unit, onCollapse: () -> Unit, onClose: () -> Unit,
                    onList: () -> Unit, modifier: Modifier) {
    val hub = ClearcastApp.player
    val settings by ClearcastApp.settings.values.collectAsState()
    val ps = passages[index]
    val verses = refs.subList(ps.first, ps.first + ps.count)
    Column(modifier) {
        // Back to the card, what's being read (tap for every passage), and close.
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clickable(onClick = onCollapse), contentAlignment = Alignment.Center) { ChevronDownIcon() }
            TextMMD((ps.reference + if (ps.translation.isNotBlank()) " · ${ps.translation}" else ""),
                style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, maxLines = 1,
                modifier = Modifier.weight(1f).clickable(onClick = onList).padding(vertical = 14.dp))
            Box(Modifier.size(48.dp).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Close, contentDescription = Words.of(R.string.player_close_scripture), tint = Color.Black, modifier = Modifier.size(24.dp))
            }
        }
        Hairline()
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val density = LocalDensity.current
            val side = with(density) { 36.dp.roundToPx() }
            val width = constraints.maxWidth - 2 * side
            // Less the page count and the controls row under the words.
            val height = constraints.maxHeight - with(density) { (24 + 57).dp.roundToPx() }
            val style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 1.5.em)
            val measurer = rememberTextMeasurer()
            fun layoutOf(k: Int): Page.Book {
                val p = passages[k]
                return Page.book(refs.subList(p.first, p.first + p.count), lines, measurer, style, width, height)
            }
            val book = remember(ps, width, height, style) { layoutOf(index) }
            // When the reading reaches each verse (the shading moves) and each page's first word (the page turns).
            val marks = remember(book) { (verses.map { it.start } + book.turns).distinct().sorted() }
            val at = followPosition(ui, marks)
            val current = verses.indexOfLast { it.start <= at }
            val page = (heldPage ?: book.pageAt(at)).coerceIn(0, book.pages.lastIndex)
            val canBack = page > 0 || index > 0
            val canAhead = page < book.pages.lastIndex || index < passages.lastIndex
            fun back() {
                if (page > 0) onHold(index, page - 1) else if (index > 0) onHold(index - 1, layoutOf(index - 1).pages.lastIndex)
            }
            fun ahead() {
                if (page < book.pages.lastIndex) onHold(index, page + 1) else if (index < passages.lastIndex) onHold(index + 1, 0)
            }
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    SideSpot(canBack, ::back) { Icons.AutoMirrored.Filled.KeyboardArrowLeft }
                    Box(Modifier.weight(1f).fillMaxHeight().padding(top = 12.dp)) {
                        val (a, b) = book.pages[page]
                        // Shaded only while this passage is being read (not when you've turned to another one).
                        val reading = ClearcastApp.player.player.currentPosition / 1000.0 in (ps.start - 1)..(ps.end + 1)
                        TextMMD(book.shaded(if (heldPage == null || reading) current else -1).subSequence(a, b), style = style,
                            modifier = Modifier.fillMaxWidth())
                    }
                    SideSpot(canAhead, ::ahead) { Icons.AutoMirrored.Filled.KeyboardArrowRight }
                }
                TextMMD(if (book.pages.size > 1) Words.of(R.string.player_page_of, Words.number(page + 1), Words.number(book.pages.size)) else "", style = MaterialTheme.typography.labelSmall,
                    textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().height(24.dp))
                Hairline()
                // Hold page / Follow / Done (the page), then −15 and play or pause (the audio).
                Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    ScripturePill(heldPage != null, canFollow, onHold = { onHold(index, currentPage(book, verses, ui)) }, onFollow = onFollow)
                    Box(Modifier.weight(1f))
                    Box(Modifier.clickable { hub.skipBy(-settings.skipBack) }.padding(8.dp)) { SkipIcon(settings.skipBack, forward = false, size = 32.dp) }
                    Box(Modifier.clickable { hub.toggle() }.padding(8.dp)) { PlayPauseIcon(ui.playing, 36.dp) }
                }
            }
        }
    }
}

/**
 * The one control for following: "Hold page" keeps what's on screen; once
 * held (or a page turned), "Follow" goes back to the reading, or "Done" when
 * nothing is being read any more (back to the player).
 */
@Composable
fun ScripturePill(held: Boolean, canFollow: Boolean, onHold: () -> Unit, onFollow: () -> Unit, modifier: Modifier = Modifier) {
    TextMMD(Words.of(if (!held) R.string.player_hold_page else if (canFollow) R.string.player_follow else R.string.common_done), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
        modifier = modifier.border(1.5.dp, Color.Black, CircleShape).clickable { if (held) onFollow() else onHold() }
            .padding(horizontal = 16.dp, vertical = 6.dp))
}

/** The page being read right now, for Hold (exact, not the last few-second update). */
private fun currentPage(book: Page.Book, verses: List<ScriptureRef>, ui: PlayerHub.Ui): Int =
    book.pageAt(ClearcastApp.player.player.currentPosition / 1000.0)

private object Page {
    /**
     * A passage laid out as Bible text, split into pages that fit: each page's
     * character range, and where each verse's words sit, for timing. A page
     * turns when he starts its first word, found in the transcript.
     */
    class Book(val text: AnnotatedString, val words: List<IntRange>, val pages: List<Pair<Int, Int>>, private val verses: List<ScriptureRef>,
               private val lines: List<app.clearcast.android.model.Line>) {
        /** When each page turns: when the reading reaches its first word. */
        val turns: List<Double> = pages.map { timeAt(it.first) }

        /** The page for the reading at [t] (by time, so a turn is never missed by a rounding slip). */
        fun pageAt(t: Double): Int = turns.indexOfLast { it <= t + 0.001 }.coerceAtLeast(0)

        /** The text with verse [k] shaded (none for -1). */
        fun shaded(k: Int): AnnotatedString {
            val r = words.getOrNull(k) ?: return text
            if (r.isEmpty()) return text
            return buildAnnotatedString {
                append(text)
                addStyle(SpanStyle(background = Color(0xFFD6D6D6)), r.first, r.last + 1)
            }
        }

        /**
         * When the reading reaches character [c]. A guess first, from how far
         * through the verse's words it is; then the next few words from [c] are
         * looked for in what he said around then, and their place in the
         * transcript gives the time (the printed words and the spoken ones
         * mostly match; when they don't, the guess stands).
         */
        private fun timeAt(c: Int): Double {
            val k = words.indexOfFirst { c <= it.last }.let { if (it < 0) words.lastIndex else it }
            val v = verses[k]
            val r = words[k]
            if (r.isEmpty() || c <= r.first) return v.start
            val guess = v.start + (v.end - v.start) * (c - r.first) / maxOf(1, r.last - r.first)
            val printed = tokens(text.text.substring(c, minOf(text.length, r.last + 1))).map { it.first }
            if (printed.isEmpty()) return guess
            // Every word said during the verse, timed by where it falls in its transcript line.
            val said = lines.filter { it.end > v.start - 1 && it.start < v.end + 1 }.flatMap { l ->
                val n = maxOf(1, l.text.length)
                tokens(l.text).map { (w, at) -> w to l.start + (l.end - l.start) * at / n }
            }.filter { it.second >= v.start - 1 && it.second <= v.end + 1 }
            for (len in minOf(3, printed.size) downTo 1) {
                val want = printed.take(len)
                val found = (0..said.size - len).filter { i -> (0 until len).all { said[i + it].first == want[it] } }
                    .map { said[it].second }
                    // One word alone ("and") is only trusted near the guess.
                    .filter { len > 1 || kotlin.math.abs(it - guess) < 4 }
                val best = found.minByOrNull { kotlin.math.abs(it - guess) } ?: continue
                return best.coerceIn(v.start, v.end)
            }
            return guess
        }

        /** Lowercased words without punctuation, each with where it starts in [s]. */
        private fun tokens(s: String): List<Pair<String, Int>> =
            Regex("[\\p{L}\\p{N}'’]+").findAll(s).map { it.value.lowercase().replace('’', '\'') to it.range.first }.toList()
    }

    private val refPattern = Regex("^(.+?) (\\d+):(\\S+)$")

    fun book(verses: List<ScriptureRef>, lines: List<app.clearcast.android.model.Line>, measurer: TextMeasurer, style: TextStyle,
             width: Int, height: Int): Book {
        val words = mutableListOf<IntRange>()
        var chapter: String? = null
        val text = buildAnnotatedString {
            var open = false
            for (v in verses) {
                val m = refPattern.find(v.reference.trim())
                val heading = m?.let { "${it.groupValues[1]} ${it.groupValues[2]}" } ?: v.reference
                val number = m?.groupValues?.get(3) ?: ""
                // A new chapter: its heading, then the verses run on as one paragraph, as in a printed Bible.
                if (heading != chapter) {
                    if (open) { pop(); open = false }
                    withStyle(ParagraphStyle(textAlign = TextAlign.Center)) {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 22.sp)) { append(heading) }
                    }
                    chapter = heading
                }
                if (!open) { pushStyle(ParagraphStyle(textAlign = TextAlign.Start)); open = true }
                if (number.isNotEmpty()) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 11.sp, baselineShift = BaselineShift.Superscript)) { append(number) }
                    append(" ")
                }
                val a = length
                append(v.text.trim())
                words += a until length
                append(" ")
            }
            if (open) pop()
        }
        val layout = measurer.measure(text, style, constraints = Constraints(maxWidth = maxOf(1, width)))
        val pages = mutableListOf<Pair<Int, Int>>()
        var first = 0
        while (first < layout.lineCount) {
            var last = first
            while (last + 1 < layout.lineCount && layout.getLineBottom(last + 1) - layout.getLineTop(first) <= height) last++
            pages += layout.getLineStart(first) to layout.getLineEnd(last)
            first = last + 1
        }
        return Book(text, words, pages.ifEmpty { listOf(0 to text.length) }, verses, lines)
    }
}
