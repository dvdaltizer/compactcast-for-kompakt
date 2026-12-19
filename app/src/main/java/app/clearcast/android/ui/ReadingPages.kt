package app.clearcast.android.ui

import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import app.clearcast.android.model.Chapter
import app.clearcast.android.play.Skip

/** Once a paragraph is this long, it ends with the sentence being said: about a third of the Kompakt's page. */
private const val PARAGRAPH = 280

/** A transcript with no full stops is broken here whatever the words are. */
private const val LONGEST = 700

/** The longest stretch the mark in the margin covers, in seconds, when a sentence never seems to end. */
private const val LONGEST_SENTENCE = 20.0

/** Words of a paragraph ([from] until [to]) and when they're said. */
internal class Said(val from: Int, val to: Int, val start: Double, val end: Double)

/**
 * A paragraph of the transcript as a book has it: the passages run on until someone else speaks or enough has been said.
 * Or, on a line of its own, a chapter's title ([heading]), ♪ where there's music, and a cut's name where one was made ([cut]).
 */
internal class Para(val text: String, val said: List<Said>, val start: Double, val name: String? = null, val cut: Skip? = null,
                    val heading: Boolean = false) {
    /** When the word at [c] is said: by how far through its passage it is. */
    fun timeAt(c: Int): Double {
        val s = said.lastOrNull { it.from <= c } ?: return start
        return s.start + (s.end - s.start) * ((c - s.from).toDouble() / maxOf(1, s.to - s.from)).coerceIn(0.0, 1.0)
    }

    /** When the words before [c] have been said. */
    private fun timeBefore(c: Int): Double {
        val s = said.lastOrNull { it.from < c } ?: return start
        return s.start + (s.end - s.start) * ((c - s.from).toDouble() / maxOf(1, s.to - s.from)).coerceIn(0.0, 1.0)
    }

    /**
     * Its sentences, for the mark in the margin and for choosing one to keep: a passage often stops in the middle of one,
     * or holds the end of one and the start of the next. Words with no full stops are split where a passage ends.
     */
    val sentences: List<Said> by lazy {
        if (said.isEmpty()) return@lazy emptyList()
        val out = mutableListOf<Said>()
        var from = 0
        fun close(to: Int) { if (to > from) { out += Said(from, to, timeAt(from), timeBefore(to)); from = minOf(text.length, to + 1) } }
        for (c in text.indices) if (text[c] == ' ') {
            if (endsSentence(text, c) && !shortened(text, c)) close(c)
            else if (said.any { it.to == c } && timeBefore(c) - timeAt(from) >= LONGEST_SENTENCE) close(c)
        }
        close(text.length)
        out
    }
}

/** Whether the full stop before [end] only shortens a word ("Dr.", "J."), so the sentence goes on. */
private fun shortened(s: CharSequence, end: Int): Boolean {
    if (s[end - 1] != '.') return false
    val word = s.subSequence(0, end - 1).takeLastWhile { it.isLetter() || it == '.' }.toString().lowercase()
    return word.length == 1 && word != "i" || word in SHORTENED
}

private val SHORTENED = setOf("mr", "mrs", "ms", "dr", "st", "jr", "sr", "vs", "prof", "rev", "gen", "e.g", "i.e", "u.s", "a.m", "p.m", "sra", "dra", "hr", "fr", "bzw", "z.b", "np")

private fun endsSentence(s: CharSequence, end: Int): Boolean {
    var i = end - 1
    while (i >= 0 && s[i] in "\"'”’»)]") i--
    return i >= 0 && s[i] in ".?!…。？！"
}

/**
 * The transcript's rows ([transcriptBlocks]) as paragraphs, each chapter's title over its first words, since the whole
 * screen has no chapter bar. [clean] censors a passage; [label] names a cut.
 */
internal fun paragraphs(blocks: List<Block>, chapters: List<Chapter>, clean: (String) -> String, label: (Skip) -> String): List<Para> {
    val out = mutableListOf<Para>()
    val titles = chapters.filter { it.title.isNotBlank() }.sortedBy { it.start }
    var chapter = 0
    val text = StringBuilder()
    var said = mutableListOf<Said>()
    var name: String? = null
    fun close() {
        if (said.isNotEmpty()) { out += Para(text.toString(), said, said.first().start, name); name = null }
        text.clear(); said = mutableListOf()
    }
    for (b in blocks) {
        // A chapter with no words of its own (all of it cut) gives way to the next one. A passage often starts a little
        // before the chapter's time, and the time may fall within a sentence, which then ends first.
        val at = if (b is Block.Said) (b.start + b.end) / 2 else b.start
        val reached = titles.indexOfLast { it.start <= at } + 1
        if (b is Block.Said && reached > chapter &&
            (text.isEmpty() || b.name != null || endsSentence(text, text.length) || b.start - titles[reached - 1].start >= LONGEST_SENTENCE)) {
            close()
            out += Para(titles[reached - 1].title.trim(), emptyList(), b.start, heading = true)
            chapter = reached
        }
        when (b) {
        is Block.Said -> {
            if (b.name != null) { close(); name = b.name }
            else if (text.length >= LONGEST || text.length >= PARAGRAPH && endsSentence(text, text.length)) close()
            val words = clean(b.text).trim()
            if (words.isNotEmpty()) {
                if (text.isNotEmpty()) text.append(' ')
                val from = text.length
                text.append(words)
                said += Said(from, text.length, b.start, maxOf(b.start, b.end))
            }
        }
        is Block.Music -> { close(); out += Para("♪", emptyList(), b.start) }
        // A cut is jumped over, so the page turns to what comes after it.
        is Block.Cut -> { close(); out += Para(label(b.skip), emptyList(), b.skip.end, cut = b.skip) }
        }
    }
    close()
    return out
}

/**
 * Where each page starts, among lines [heights] tall with [gaps] over them (none over a page's first). A line marked
 * [keep] stays with the one after it, so a page never ends on a speaker's name or with one line of a paragraph.
 */
internal fun cutPages(heights: FloatArray, gaps: FloatArray, keep: BooleanArray, room: Float): IntArray {
    val starts = mutableListOf<Int>()
    var first = 0
    while (first < heights.size) {
        starts += first
        var used = heights[first]
        var next = first + 1
        while (next < heights.size && used + gaps[next] + heights[next] <= room) { used += gaps[next] + heights[next]; next++ }
        if (next < heights.size) {
            var k = next
            while (k > first && keep[k - 1]) k--
            if (k > first) next = k
        }
        first = next
    }
    return starts.toIntArray()
}

internal fun runsOf(chosen: Collection<Int>): List<IntRange> {
    val out = mutableListOf<IntRange>()
    for (i in chosen.sorted()) if (out.isNotEmpty() && i == out.last().last + 1) out[out.lastIndex] = out.last().first..i else out += i..i
    return out
}

/** How a reading page is set: its words, chapter titles, small lines (a name, a cut), and the room it has, in pixels. */
internal data class ReadingLook(val body: TextStyle, val heading: TextStyle, val small: TextStyle, val width: Int, val height: Float,
                                val gap: Float, val nameGap: Float, val underName: Float, val headingGap: Float)

/**
 * A whole transcript cut into pages. Only where the lines fall is kept, so a long episode's pages stay small; the page
 * shown is measured again as it's drawn.
 */
internal class ReadingBook private constructor(val paras: List<Para>, private val measurer: TextMeasurer, private val look: ReadingLook,
                                               private val lines: List<Line>, private val starts: IntArray) {
    /** One line: of paragraph [para], its [line] (−1 for the name over it), starting at character [from]. */
    private class Line(val para: Int, val line: Int, val from: Int, val height: Float, val gap: Float)

    val count get() = starts.size

    /** When each page turns: as its first word is said. */
    val turns: DoubleArray = DoubleArray(starts.size).also { t ->
        for (i in starts.indices) t[i] = maxOf(lines[starts[i]].let { paras[it.para].timeAt(it.from) }, if (i > 0) t[i - 1] else 0.0)
    }

    private val turnList = turns.asList()

    /** A sentence, and the paragraph it's in. */
    class Place(val para: Int, val said: Said)
    val places: List<Place> = paras.flatMapIndexed { i, p -> p.sentences.map { Place(i, it) } }.sortedBy { it.said.start }
    private val placeStarts = places.map { it.said.start }

    /** Everything that changes the screen: a sentence starting, a page turning. */
    val marks: List<Double> = (turnList + placeStarts).distinct().sorted()

    fun pageAt(t: Double): Int = turnList.binarySearch(t + 0.001).let { if (it >= 0) it else -it - 2 }.coerceIn(0, count - 1)
    fun placeAt(t: Double): Place? = places.getOrNull(placeStarts.binarySearch(t + 0.001).let { if (it >= 0) it else -it - 2 })

    /** Part of a paragraph on a page: its lines from [top] to [bottom] of [layout], drawn [y] down the page. */
    class Piece(val para: Int, val name: TextLayoutResult?, val nameY: Float, val layout: TextLayoutResult, val first: Int, val last: Int, val y: Float) {
        val top get() = layout.getLineTop(first)
        val bottom get() = layout.getLineBottom(last)
    }

    /** The sentence at [x], [y] of a page drawn as [pieces] (0, 0 is where its text starts), by its place in [places]. */
    fun sentenceAt(pieces: List<Piece>, x: Float, y: Float): Int? {
        val p = pieces.firstOrNull { y >= it.y && y < it.y + it.bottom - it.top } ?: return null
        val c = p.layout.getOffsetForPosition(androidx.compose.ui.geometry.Offset(x, y - p.y + p.top))
        return places.indexOfFirst { it.para == p.para && c >= it.said.from && c <= it.said.to }.takeIf { it >= 0 }
    }

    /** The sentences of [chosen], gathered into runs that follow one another. */
    fun runs(chosen: Collection<Int>): List<IntRange> = runsOf(chosen)

    /** The words of sentences [run], as they're kept in a snip. */
    fun words(run: IntRange): String = run.joinToString(" ") { places[it].let { p -> paras[p.para].text.substring(p.said.from, p.said.to) } }

    private fun linesOf(page: Int) = starts[page] until (starts.getOrNull(page + 1) ?: lines.size)

    fun pieces(page: Int): List<Piece> {
        val out = mutableListOf<Piece>()
        var y = 0f
        var k = linesOf(page).first
        val end = linesOf(page).last
        while (k <= end) {
            val para = lines[k].para
            val p = paras[para]
            if (k > linesOf(page).first) y += lines[k].gap
            var name: TextLayoutResult? = null
            val nameY = y
            if (lines[k].line < 0) {
                name = small(measurer, look, p.name.orEmpty())
                y += lines[k].height
                k++
                if (k > end || lines[k].para != para) continue
                y += lines[k].gap
            }
            val first = k
            while (k < end && lines[k + 1].para == para) k++
            val piece = Piece(para, name, nameY, words(measurer, look, p), lines[first].line, lines[k].line, y)
            out += piece
            y += piece.bottom - piece.top
            k++
        }
        return out
    }

    /** The page's words, for a screen reader. */
    fun textOf(page: Int): String {
        val r = linesOf(page)
        return r.filter { it == r.first || lines[it].para != lines[it - 1].para }.joinToString("\n") { i ->
            val p = paras[lines[i].para]
            val next = lines.getOrNull(r.last + 1)
            val to = if (next != null && next.para == lines[i].para && next.line >= 0) next.from else p.text.length
            (if (lines[i].line < 0) p.name + ": " else "") + p.text.substring(lines[i].from, maxOf(lines[i].from, to)).trim()
        }
    }

    companion object {
        private fun wide(look: ReadingLook) = Constraints.fixedWidth(maxOf(1, look.width))
        private fun small(m: TextMeasurer, look: ReadingLook, s: String) = m.measure(s, look.small, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, constraints = wide(look))
        private fun words(m: TextMeasurer, look: ReadingLook, p: Para) =
            if (p.cut != null) small(m, look, p.text) else m.measure(p.text, if (p.heading) look.heading else look.body, constraints = wide(look))

        /** Lays a whole transcript out: a long one takes a moment, so not on the main thread. Null when there's nothing to read. */
        fun make(paras: List<Para>, measurer: TextMeasurer, look: ReadingLook): ReadingBook? {
            if (paras.isEmpty()) return null
            val lines = mutableListOf<Line>()
            val keep = mutableListOf<Boolean>()
            val nameHeight = small(measurer, look, "X").size.height.toFloat()
            paras.forEachIndexed { i, p ->
                val gap = if (p.heading) look.headingGap else look.gap
                if (p.name != null) { lines += Line(i, -1, 0, nameHeight, if (i > 0 && paras[i - 1].heading) look.gap else look.nameGap); keep += true }
                val l = words(measurer, look, p)
                for (n in 0 until l.lineCount) {
                    lines += Line(i, n, l.getLineStart(n), l.getLineBottom(n) - l.getLineTop(n), if (n > 0) 0f else if (p.name != null) look.underName else gap)
                    // Never one line of a paragraph alone, at a page's foot or its top, nor a chapter's title without its words.
                    keep += p.heading || l.lineCount > 1 && (n == 0 || n == l.lineCount - 2)
                }
            }
            val starts = cutPages(FloatArray(lines.size) { lines[it].height }, FloatArray(lines.size) { lines[it].gap }, keep.toBooleanArray(), look.height)
            return ReadingBook(paras, measurer, look, lines, starts)
        }
    }
}
