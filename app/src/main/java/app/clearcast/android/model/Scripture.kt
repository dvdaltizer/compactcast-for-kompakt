package app.clearcast.android.model

/** Bible readings for shows marked Christian in their settings. */
object Scripture {
    /** 3: each verse word for word from the translation being read. Christian shows' older edits are redone. */
    const val VERSION = 3

    /** Verses read one after another (less than 15 seconds apart), as one passage: "Acts 28:1–6". */
    data class Passage(val start: Double, val end: Double, val reference: String, val translation: String, val first: Int, val count: Int)

    fun passages(refs: List<ScriptureRef>): List<Passage> {
        val out = mutableListOf<Passage>()
        var i = 0
        while (i < refs.size) {
            var j = i
            while (j + 1 < refs.size && refs[j + 1].start - refs[j].end < 15) j++
            out += Passage(refs[i].start, refs[j].end, range(refs[i].reference, refs[j].reference),
                refs.subList(i, j + 1).firstOrNull { it.translation.isNotBlank() }?.translation ?: "", i, j - i + 1)
            i = j + 1
        }
        return out
    }

    /** "Acts 28:1" to "Acts 28:6" → "Acts 28:1–6"; across chapters, "Acts 27:44–28:2"; otherwise both in full. */
    fun range(a: String, b: String): String {
        if (a == b) return a
        val re = Regex("^(.+?) (\\d+):(\\d+)(?:[–-](\\d+))?$")
        val x = re.find(a.trim()) ?: return "$a – $b"
        val y = re.find(b.trim()) ?: return "$a – $b"
        val (book, ch) = x.groupValues[1] to x.groupValues[2]
        if (book != y.groupValues[1]) return "$a – $b"
        val lastVerse = y.groupValues[4].ifEmpty { y.groupValues[3] }
        return if (ch == y.groupValues[2]) "$book $ch:${x.groupValues[3]}–$lastVerse"
               else "$book $ch:${x.groupValues[3]}–${y.groupValues[2]}:$lastVerse"
    }

    /** The reading playing at [t], if any. */
    fun at(refs: List<ScriptureRef>, t: Double): ScriptureRef? = refs.lastOrNull { it.start <= t + 0.5 && t < it.end }

    /** The same reading with the words heard, from the transcript. */
    fun withText(r: ScriptureRef, lines: List<Line>): ScriptureRef =
        r.copy(text = lines.filter { it.end > r.start && it.start < r.end }.joinToString(" ") { it.text }.take(600))

    /**
     * The AI sometimes skips a verse in a passage read straight through. A
     * skipped verse with a pause before the next one gets that pause (its
     * reference alone: the words heard aren't the printed text); with no
     * pause, the next entry covers both ("Acts 27:5–6").
     */
    fun fillSkippedVerses(refs: List<ScriptureRef>, transcript: List<Line>): List<ScriptureRef> {
        data class Parts(val book: String, val chapter: Int, val verse: Int)
        fun parts(r: String): Parts? {
            val m = Regex("^(.+) (\\d+):(\\d+)$").find(r.trim()) ?: return null
            // An AI's huge number is no verse, not a failed edit (review 8.9).
            return Parts(m.groupValues[1], m.groupValues[2].toIntOrNull() ?: return null, m.groupValues[3].toIntOrNull() ?: return null)
        }
        val out = mutableListOf<ScriptureRef>()
        for (r in refs) {
            val prev = out.lastOrNull()
            val p = prev?.let { parts(it.reference) }
            val n = parts(r.reference)
            if (prev != null && p != null && n != null && p.book == n.book && p.chapter == n.chapter &&
                n.verse > p.verse + 1 && n.verse - p.verse <= 4 && r.start - prev.end < 90) {
                if (r.start - prev.end > 3) {
                    val missing = if (p.verse + 1 == n.verse - 1) "${p.verse + 1}" else "${p.verse + 1}–${n.verse - 1}"
                    out += ScriptureRef(prev.end, r.start, "${p.book} ${p.chapter}:$missing", "", r.translation)
                    out += r
                } else {
                    out += r.copy(reference = "${n.book} ${n.chapter}:${p.verse + 1}–${n.verse}")
                }
                continue
            }
            out += r
        }
        return out
    }
}
