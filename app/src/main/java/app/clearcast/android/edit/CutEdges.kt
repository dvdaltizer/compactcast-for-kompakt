package app.clearcast.android.edit

import app.clearcast.android.model.Line
import app.clearcast.android.model.Segment
import app.clearcast.android.model.TimedWord
import kotlin.math.abs

/**
 * Where cuts begin and end. The AI copies the time of a transcript line, rounded down to the second, and Groq's
 * lines often start mid-sentence, so ads were cut up to a second early (the last words before them went too) or
 * late (their tail was heard), and an ad that began mid-line took the words before it along. So the AI reads the
 * transcript split at sentence ends, timed by its words, and each cut goes in the pause between two sentences.
 * The transcript on screen keeps Groq's lines.
 */
object CutEdges {
    private val sentenceEnd = Regex("[.?!][\"'”’)\\]]*$")
    private val space = Regex("\\s+")
    /** The most of a pause a cut leaves either side, so speech before and after it sounds natural. */
    private const val KEEP_PAUSE = 0.25
    private const val LONG_PAUSE = 3.0

    /** Each line split at its sentence ends, when its words match its text one for one; otherwise as it is. */
    fun sentences(lines: List<Line>, words: List<TimedWord>?): List<Line> {
        if (words.isNullOrEmpty()) return lines
        val ws = words.sortedBy { it.start }
        val sorted = lines.sortedBy { it.start }
        val out = mutableListOf<Line>()
        var w = 0
        for ((n, line) in sorted.withIndex()) {
            // This line's words: from its start (a little early) until the next line begins.
            val limit = minOf(line.end + 0.25, sorted.getOrNull(n + 1)?.start ?: Double.MAX_VALUE)
            while (w < ws.size && ws[w].start < line.start - 0.25) w++
            val first = w
            while (w < ws.size && ws[w].start < limit) w++
            val own = ws.subList(first, w)
            val tokens = line.text.trim().split(space)
            if (tokens.size < 2 || own.size != tokens.size) { out += line; continue }
            var from = 0
            for (k in tokens.indices) {
                if (k != tokens.lastIndex && !sentenceEnd.containsMatchIn(tokens[k])) continue
                out += Line(own[from].start, maxOf(own[k].end, own[from].start + 0.01), tokens.subList(from, k + 1).joinToString(" "))
                from = k + 1
            }
        }
        return out
    }

    /** Each cut's edges moved into the pauses at its sentences ([lines] as the AI read them). */
    fun align(segments: List<Segment>, lines: List<Line>): List<Segment> = segments.map { s ->
        val start = edge(s.start, lines, starting = true)
        s.copy(start = start, end = maxOf(start + 1, edge(s.end, lines, starting = false)))
    }

    /**
     * A cut's edge from the AI's time for it, the rounded-down time of a line: the first line starting in that second
     * (or the nearest). A cut starts just after the speech before that line ends, and resumes just before the line,
     * keeping up to [KEEP_PAUSE] of the pause; with no pause, right at the line. A pause of more than [LONG_PAUSE]
     * before a cut is music the AI saw and left out of it (a theme between a cold open and a plug), so the cut
     * starts just before the line instead.
     */
    fun edge(t: Double, lines: List<Line>, starting: Boolean): Double {
        val i = lines.indexOfFirst { it.start >= t - 0.05 && it.start < t + 1 }.takeIf { it >= 0 }
            ?: lines.indices.minByOrNull { abs(lines[it].start - t) }?.takeIf { abs(lines[it].start - t) <= 1.5 }
            ?: return t
        val at = lines[i].start
        if (i == 0) return if (starting && at < 2) 0.0 else maxOf(0.0, at - KEEP_PAUSE)
        val before = lines[i - 1].end
        val gap = at - before
        return when {
            gap <= 0.02 -> at
            starting && gap > LONG_PAUSE -> at - KEEP_PAUSE
            starting -> before + minOf(gap / 2, KEEP_PAUSE)
            else -> at - minOf(gap / 2, KEEP_PAUSE)
        }
    }
}
