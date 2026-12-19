package app.clearcast.android.model

/**
 * Clean listening: finds swearing so the player can mute it and transcripts
 * can show it censored ("f***"). Whole words only, so "assess" or "Dickens"
 * are left alone; "hell" isn't on the list (it's everyday speech on
 * Christian shows). Words the transcriber already starred out ("s***",
 * "f***ing") count too: Whisper often writes swearing that way.
 *
 * God's name in vain ("oh my God", "for Christ's sake") is its own list, so it
 * can be switched separately. Only exclamations count: prayer and teaching
 * ("my God is faithful", "Jesus Christ is Lord") never match.
 *
 * The Kompakt's other languages (Polish, German, French, Spanish, Italian, Portuguese, Dutch, Czech) have their own
 * words in the same lists, for shows in those languages, which Groq transcribes in their own language. They're
 * always on, whatever the show's language, so each is a word that's swearing wherever it's heard: words that are
 * also everyday words in one of the nine languages are left out ("con" is "with" in Spanish and Italian, "porra"
 * a Spanish betting pool, "puto" a Portuguese kid, "hostia" the communion host, "kanker" the Dutch for cancer,
 * "troia" Italian for Troy). Not checked by native speakers.
 */
object Profanity {
    private val words = listOf(
        "god[\\s-]*dam[mn]\\w*(?:\\s+it)?",
        "f+u+c+k\\w*", "motherf\\w*", "\\w*fucker\\w*",
        "\\w*shit\\w*", "sh\\*t\\w*",
        "bitch\\w*", "bastard\\w*",
        "asshole\\w*", "ass", "asses", "dumbass\\w*", "jackass\\w*", "smartass\\w*",
        "dick", "dicks", "dickhead\\w*",
        "piss", "pissed", "pissing",
        "cunt\\w*", "twat\\w*", "cocksucker\\w*", "wanker\\w*",
        "damn\\w*", "dammit",
        "whore\\w*", "slut\\w*",
        "douche\\w*", "prick", "pricks", "cock", "cocks", "tits", "titties", "pussy", "pussies",
        "bollocks", "arsehole\\w*", "wank\\w*",
        "nigg\\w*", "fag", "fags", "faggot\\w*", "retard", "retards", "retarded", "spic", "spics", "kike\\w*",
    )
    private const val L = "\\p{L}*" // the rest of a word, in any alphabet (\\w is ASCII only off the phone)
    /** The other languages' swearing, a whole word each (letters before or after would make it another word). */
    private val otherWords = listOf(
        // Polish
        "\\p{L}{0,4}kurw$L", "chuj$L", "\\p{L}{0,4}pierdol$L", "\\p{L}{0,4}pierdal$L", "\\p{L}{0,4}jeb$L", "pizd$L",
        "kutas$L", "dupa", "dupy", "dupie", "dupę", "dupą", "dupek", "dupku",
        // Czech
        "\\p{L}{0,4}kurv$L", "píč$L", "kokot$L", "čurák$L", "zmrd$L", "hovn$L", "sračk$L", "(?:za|po|u|vy|o|na)sran$L", "prdel$L",
        // German
        "schei(?:ß|ss)$L", "beschiss$L", "fick", "ficken", "fickt", "fickte", "gefickt", "verfickt$L", "ficker", "arschloch$L",
        "arsch", "wichser$L", "fotze$L", "hurensohn$L", "hure", "huren", "schlampe$L", "verdammt$L", "gott\\s*verdammt$L", "kacke", "pisse",
        // French
        "merd$L", "putain$L", "pute", "putes", "salope$L", "salaud$L", "connard$L", "connasse$L", "conne", "connes", "encul$L",
        "nique", "niquer", "niqué", "couille$L", "couillon$L", "chier", "chiant", "chiante", "chiants", "chiantes",
        // Spanish
        "mierd$L", "joder", "jodid$L", "jódete", "jodete", "coño", "puta", "putas", "putada$L", "cabrón", "cabrona$L",
        "cabrones", "gilipolla$L", "polla", "pollas", "pendej$L", "ching(?:a|ar|ado|ada|ados|adas|ue|uen|ando)", "carajo",
        "culo", "cagar", "cagada$L", "cago", "cagando", "maricón", "maricones",
        // Italian
        "\\p{L}{0,4}cazz$L", "stronz$L", "vaffanculo", "fanculo", "puttan$L", "minchi$L", "coglion$L",
        "porco\\s+dio", "dio\\s+cane", "dio\\s+porco", "porca\\s+madonna",
        // Portuguese
        "caralh$L", "foda", "fodas", "foder", "fodid$L", "fodase", "fodam", "fode", "cabrão", "cabrões", "buceta$L", "piroca$L", "cona", "conas",
        // Dutch
        "kut", "kutje", "kutten", "kutwijf$L", "klote", "klootzak$L", "godverdomme", "godver", "verdomme", "lul", "kak",
        "hoer", "hoeren", "hoerenzoon$L",
    )
    private val swearing = Regex("\\b(" + words.joinToString("|") + ")\\b|(?<!\\p{L})(" + otherWords.joinToString("|") +
        ")(?!\\p{L})|\\b[a-z]+\\*+[a-z*]*", RegexOption.IGNORE_CASE)

    private val vainPhrases = listOf(
        "oh,?\\s+my\\s+(?:god|lord)", "oh,?\\s+god", "good\\s+(?:god|lord)", "omg",
        "for\\s+(?:god|christ)['’]?s\\s+sake", "for\\s+the\\s+love\\s+of\\s+god", "swear\\s+to\\s+god",
        "jesus\\s+h\\.?\\s+christ", "christ\\s+almighty",
        // Polish
        "o\\s+(?:mój\\s+)?boże", "mój\\s+boże", "o\\s+jezu", "jezus\\s+maria", "jezu\\s+chryste", "matko\\s+boska", "rany\\s+boskie",
        // Czech
        "(?:můj|ach|ó|o)\\s+bože", "proboha", "ježíš(?:i)?\\s*marj[aá]", "ježiš\\s*marja", "kristepane", "pane\\s*bože",
        // German
        "oh\\s+(?:mein\\s+)?gott", "mein\\s+gott", "(?:ach|oh)\\s+du\\s+lieber\\s+gott", "gott\\s+im\\s+himmel",
        "um\\s+gottes\\s+willen", "herrgott(?:\\s+nochmal)?", "jesus\\s+maria",
        // French
        "mon\\s+dieu", "oh\\s+(?:mon\\s+)?dieu", "bon\\s+dieu", "nom\\s+de\\s+dieu", "pour\\s+l['’]amour\\s+de\\s+dieu", "doux\\s+jésus", "jésus\\s+marie",
        // Spanish
        "dios\\s+mío", "(?:ay|oh)\\s+dios", "por\\s+dios", "madre\\s+de\\s+dios", "por\\s+el\\s+amor\\s+de\\s+dios", "virgen\\s+santa", "santo\\s+dios",
        // Italian
        "dio\\s+mio", "mio\\s+dio", "oh\\s+dio", "oddio", "per\\s+(?:l['’])?amor(?:e)?\\s+di\\s+dio", "madonna\\s+santa", "gesù\\s+maria",
        // Portuguese
        "meu\\s+deus", "(?:ai|ó|oh)\\s+deus", "pelo\\s+amor\\s+de\\s+deus", "por\\s+deus", "nossa\\s+senhora",
        // Dutch
        "o\\s+(?:mijn\\s+)?god", "mijn\\s+god", "god\\s+allemachtig", "in\\s+godsnaam", "jezus\\s+mina",
    )
    private val vain = Regex("(?<!\\p{L})(" + vainPhrases.joinToString("|") + ")(?!\\p{L})", RegexOption.IGNORE_CASE)
    /** The holy name inside a phrase, the only word censored on screen ("oh my g**"). */
    private val holy = Regex("(?<!\\p{L})(god|lord|christ|jesus|bóg|boże|boga|jezu|jezus|chryste|boska|boskie|bože|boha|proboha|" +
        "ježíš|ježíši|ježiš|kriste|kristepane|gott|gottes|herrgott|dieu|jésus|dios|virgen|dio|oddio|madonna|gesù|deus|senhora|" +
        "godsnaam)(?!\\p{L})", RegexOption.IGNORE_CASE)

    private fun mask(w: String) = w.take(1) + "*".repeat(maxOf(3, w.length - 1))

    /** The text with each swear word as its first letter and asterisks (and God's name in vain too, when [godsName]). */
    fun censor(text: String, godsName: Boolean = false): String {
        // Word by word, so "God damn it" reads "G** d*** it", not one long run of asterisks.
        var out = swearing.replace(text) { m -> m.value.split(Regex("(?<=\\s|-)|(?=\\s|-)")).joinToString("") { w ->
            if (w.isBlank() || w == "-" || w.equals("it", true)) w else mask(w) } }
        if (godsName) out = vain.replace(out) { m -> holy.replace(m.value) { mask(it.value) } }
        return out
    }

    /** A word as the transcriber timed it; a hyphenated one ("mother-f…") counts if any part is swearing. */
    fun isProfane(word: String): Boolean = swearing.containsMatchIn(word.trim())

    data class MuteWindow(val start: Double, val end: Double, val fadeStart: Double, val fadeEnd: Double) {
        fun gain(t: Double): Float = when {
            t < fadeStart || t >= fadeEnd -> 1f
            t < start -> ((start - t) / (start - fadeStart)).toFloat().coerceIn(0f, 1f)
            t < end -> 0f
            else -> ((t - end) / (fadeEnd - end)).toFloat().coerceIn(0f, 1f)
        }
        /** Media-time message points, so playback rate changes preserve the boundary positions. */
        fun edges(): List<Double> = (0..4).map { fadeStart + (start - fadeStart) * it / 4 } +
            (0..4).map { end + (fadeEnd - end) * it / 4 }
    }

    /**
     * The usable word timings, in order. A bad timestamp drops that word only (zero-length and blank words are
     * common from Whisper), and a word overlapping the previous one starts where it ends: one glitch must not
     * cost the whole episode its word timing. Null only when nothing usable is left.
     */
    fun sanitizedWords(input: List<TimedWord>): List<TimedWord>? {
        val valid = input.filter { it.start.isFinite() && it.end.isFinite() && it.start >= 0 && it.text.isNotBlank() }
            .sortedBy { it.start }
        val out = mutableListOf<TimedWord>()
        for (w in valid) {
            val start = maxOf(w.start, out.lastOrNull()?.end ?: 0.0)
            // A zero-length word keeps a sliver, so it can still be matched and padded.
            out += w.copy(start = start, end = maxOf(w.end, start + 0.01))
        }
        return out.ifEmpty { null }
    }

    /**
     * Padding around a timed swear word. Whisper's word timings are often a little early or late, and a clipped edge
     * of the word is still heard, so the mute starts a little early, ends a little late and lasts at least 0.35 s
     * ("shit" was once missed); but never past the middle of the word before or after, which half a second of
     * padding used to take too (the author: "it cuts too many words").
     */
    private const val PAD_BEFORE = 0.12
    private const val PAD_AFTER = 0.15
    private const val MIN_MUTE = 0.35
    private const val FADE = 0.02
    fun wordWindows(input: List<TimedWord>, vainOnly: Boolean = false): List<MuteWindow> =
        sanitizedWords(input)?.let { windowsOf(it, vainOnly) } ?: emptyList()

    /** [wordWindows] for words already sanitized (in order, none overlapping). */
    private fun windowsOf(words: List<TimedWord>, vainOnly: Boolean): List<MuteWindow> {
        // The words as one text, and which word each character belongs to (a space goes with the word before it).
        val texts = words.map { it.text.trim() }
        val at = IntArray(texts.sumOf { it.length } + maxOf(0, texts.size - 1))
        val text = StringBuilder(at.size)
        for ((i, t) in texts.withIndex()) {
            if (text.isNotEmpty()) { at[text.length] = i - 1; text.append(' ') }
            for (k in t.indices) at[text.length + k] = i
            text.append(t)
        }
        val selected = BooleanArray(words.size)
        // One matcher for the whole text: Regex.findAll starts a new one at every match, and on Android each new one copies it.
        val m = (if (vainOnly) vain else swearing).toPattern().matcher(text)
        while (m.find()) {
            val indices = (m.start() until m.end()).map { at[it] }.distinct()
            for (i in indices) {
                val t = texts[i]
                // "oh my God" mutes God; "God damn it" mutes God/damn, never the whole phrase or sentence.
                if (if (vainOnly) holy.containsMatchIn(t) || t.equals("omg", true)
                    else isProfane(t) || (indices.size > 1 && holy.containsMatchIn(t))) selected[i] = true
            }
        }
        // A neighbouring word that's part of the swearing ("God damn") doesn't hold the mute back.
        fun mid(i: Int) = words.getOrNull(i)?.takeIf { !selected[i] }?.let { (it.start + it.end) / 2 }
        return words.indices.filter { selected[it] }.map { i -> padded(words[i].start, words[i].end, mid(i - 1), mid(i + 1)) }
    }

    /**
     * The lines no timed word falls in. Lines and words are both in time order, so one pass over each finds them:
     * checking every word against every line took seconds on the Kompakt, and a tap on Play froze the app
     * until Android closed it (0.3.37).
     */
    fun untimedLines(lines: List<Line>, words: List<TimedWord>): List<Line> {
        val out = mutableListOf<Line>()
        var w = 0
        for (l in lines.sortedBy { it.start }) {
            while (w < words.size && words[w].end <= l.start) w++
            if (w >= words.size || words[w].start >= l.end) out += l
        }
        return out
    }

    /**
     * A timed word's mute: padded, at least [MIN_MUTE] long, with a short fade either side, and kept between the
     * middles of the words either side ([after], [before]) so they're still heard; the swear word itself always goes.
     */
    private fun padded(a: Double, b: Double, after: Double? = null, before: Double? = null): MuteWindow {
        var start = maxOf(0.0, a - PAD_BEFORE)
        var end = b + PAD_AFTER
        val short = MIN_MUTE - (end - start)
        if (short > 0) { start = maxOf(0.0, start - short / 2); end += short / 2 }
        if (after != null) start = minOf(a, maxOf(start, after))
        if (before != null) end = maxOf(b, minOf(end, before))
        return MuteWindow(start, end, maxOf(0.0, start - FADE), end + FADE)
    }

    fun times(words: List<Triple<String, Double, Double>>, vainOnly: Boolean = false): List<Span> =
        wordWindows(words.map { TimedWord(it.first, it.second, it.third) }, vainOnly).map { Span(it.start, it.end) }

    fun windows(analysis: Analysis, godsName: Boolean): List<MuteWindow> {
        val words = analysis.wordTimings?.let(::sanitizedWords)
        if (analysis.profanityTimingVersion >= 2 && words != null) {
            val timed = windowsOf(words, false) + if (godsName) windowsOf(words, true) else emptyList()
            // The transcript's own text as a backup, from where the swearing sits in its line, but only for a line
            // with no word timing at all: a guess within a ten-second line muted the wrong words.
            val untimed = untimedLines(analysis.transcript, words)
            val estimated = estimatedTimes(untimed, swearing) + if (godsName) estimatedTimes(untimed, vain) else emptyList()
            return timed + estimated.filter { e -> timed.none { it.end > e.start && it.start < e.end } }
                .map { MuteWindow(it.start, it.end, maxOf(0.0, it.start - FADE), it.end + FADE) }
        }
        // Old padded spans cannot safely be reverse-engineered. Keep their protection and label them approximate.
        return mutes(analysis.explicitTimes, analysis.transcript, godsName, analysis.vainTimes)
            .map { MuteWindow(it.start, it.end, maxOf(0.0, it.start - 0.005), it.end + 0.005) }
    }

    /**
     * What to mute: the word-timed places, plus an estimate for any swearing in the transcript that none of them
     * covers (a word the timings missed, or an episode edited before the word list grew). With [godsName], God's
     * name in vain too.
     */
    fun mutes(explicit: List<Span>?, lines: List<Line>, godsName: Boolean = false, vainExplicit: List<Span>? = null): List<Span> {
        fun merge(known: List<Span>?, estimated: List<Span>) =
            if (known == null) estimated else known + estimated.filter { e -> known.none { it.end > e.start && it.start < e.end } }
        val out = merge(explicit, estimatedTimes(lines, swearing))
        return if (godsName) out + merge(vainExplicit, estimatedTimes(lines, vain)) else out
    }

    /** Where swearing is in a transcript timed only by line: estimated from where each word sits, with a wider margin. */
    fun estimatedTimes(lines: List<Line>): List<Span> = estimatedTimes(lines, swearing)

    private fun estimatedTimes(lines: List<Line>, pattern: Regex): List<Span> = lines.flatMap { line ->
        val n = maxOf(1, line.text.length).toDouble()
        val span = maxOf(0.1, line.end - line.start)
        pattern.findAll(line.text).map { m ->
            val a = line.start + span * m.range.first / n
            val b = line.start + span * (m.range.last + 1) / n
            Span(maxOf(0.0, a - 0.3), b + 0.3)
        }.toList()
    }

    /** What an episode holds, for the notice before it plays: each word (censored) and how often, most first. */
    class Tally(val swearing: List<Pair<String, Int>>, val godsName: Int) {
        val swearCount get() = swearing.sumOf { it.second }
    }

    /** [tally], kept for the last few transcripts: an episode's page and its first Play both want it, while a finger waits. */
    fun tallyOf(lines: List<Line>): Tally {
        synchronized(tallies) { tallies.firstOrNull { it.first === lines }?.let { return it.second } }
        val t = tally(lines)
        synchronized(tallies) { tallies.addLast(lines to t); if (tallies.size > 6) tallies.removeFirst() }
        return t
    }
    private val tallies = ArrayDeque<Pair<List<Line>, Tally>>()

    /** Whether [tallyOf] would answer at once. */
    fun tallyKnown(lines: List<Line>) = synchronized(tallies) { tallies.any { it.first === lines } }

    fun tally(lines: List<Line>): Tally {
        val counts = mutableMapOf<String, Int>()
        var vainCount = 0
        for (l in lines) {
            for (m in swearing.findAll(l.text)) {
                val w = m.value.lowercase().replace(Regex("\\s+it$"), "")
                val key = censor(root(w))
                counts[key] = (counts[key] ?: 0) + 1
            }
            vainCount += vain.findAll(l.text).count()
        }
        return Tally(counts.entries.sortedByDescending { it.value }.map { it.key to it.value }, vainCount)
    }

    /** "fucking" and "fucked" count as one word, as do "shitty" and "bullshit". */
    private fun root(w: String): String = when {
        w.contains("fuck") || w.startsWith("f*") -> "fuck"
        w.contains("shit") || w.startsWith("sh*") || w.startsWith("s*") -> "shit"
        w.startsWith("god") -> "goddamn"
        w.startsWith("damn") || w == "dammit" -> "damn"
        w.startsWith("bitch") -> "bitch"
        w.startsWith("ass") || w.endsWith("ass") -> "ass"
        w.contains("kurw") -> "kurwa"
        w.contains("kurv") -> "kurva"
        w.contains("pierdol") || w.contains("pierdal") -> "pierdolić"
        w.contains("cazz") -> "cazzo"
        w.startsWith("schei") -> "scheiße"
        w.startsWith("merd") || w.startsWith("mierd") -> w.take(5)
        else -> w.replace(Regex("(ing|ed|er|s)$"), "").ifBlank { w }
    }
}
