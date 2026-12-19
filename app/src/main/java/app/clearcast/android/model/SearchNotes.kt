package app.clearcast.android.model

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.lang.ref.SoftReference
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap

/**
 * Text as searchable words: " word word word", small letters, no accents, each word with a space before it, so looking
 * for " wor" finds a word that begins so. One pass over the text with no pattern matching: Search your shows reads every
 * episode's show notes this way (22 MB on the author's phone), and the first version, which split each text with regular
 * expressions made afresh every time, took many seconds on the Kompakt every time search opened.
 *
 * The same words as [app.clearcast.android.ui.SettingsIndex.words] gives: hyphens and apostrophes join ("Wi-Fi" is
 * "wifi", "God's" is "gods"), a dot stays inside a word ("example.com", "u.s"), and "ł" is "l", "ß" is "ss".
 */
object SearchFold {
    private fun plain(lower: Char): String = when (lower) {
        'ł' -> "l"
        'ß' -> "ss"
        else -> Normalizer.normalize(lower.toString(), Normalizer.Form.NFD).filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
    }

    /** Latin letters with marks as their plain letters ("é" is "e"), worked out once. */
    private val latin: Array<String?> = arrayOfNulls<String>(0x250).also { t ->
        for (c in 0xC0 until 0x250) { val ch = c.toChar(); if (ch.isLetter()) t[c] = plain(ch.lowercaseChar()) }
    }
    /** The same for letters of other alphabets, each worked out the first time it's met. */
    private val others = ConcurrentHashMap<Char, String>()

    private val apostrophes = setOf("rsquo", "lsquo", "apos", "#39", "#8217", "#8216", "#x27", "#x2019", "#x2018")

    /**
     * [text] as searchable words. With [html], tags are passed over and "&amp;"-style marks count as spaces. At most
     * about [cap] characters come back (a few episodes' notes run to tens of thousands).
     */
    fun fold(text: String, html: Boolean = false, cap: Int = Int.MAX_VALUE): String {
        val n = text.length
        val out = StringBuilder(minOf(n, cap) + 16)
        var gap = true // a space is owed before the next letter
        var i = 0
        fun put(s: String) { if (gap) { out.append(' '); gap = false }; out.append(s) }
        fun put(c: Char) { if (gap) { out.append(' '); gap = false }; out.append(c) }
        while (i < n && out.length < cap) {
            val c = text[i]
            when {
                c in 'a'..'z' || c in '0'..'9' -> put(c)
                c in 'A'..'Z' -> put(c + 32)
                c == '-' || c == '\'' || c == '’' -> {} // joins: "wi-fi" is "wifi"
                c == '.' -> if (!gap && i + 1 < n && text[i + 1].isLetterOrDigit()) out.append('.') else gap = true
                html && c == '<' && i + 1 < n && (text[i + 1].isLetter() || text[i + 1] == '/' || text[i + 1] == '!') -> {
                    val close = text.indexOf('>', i + 1)
                    gap = true
                    if (close >= 0) i = close
                }
                html && c == '&' -> {
                    val end = text.indexOf(';', i + 1)
                    if (end in (i + 2)..(i + 9) && (i + 1 until end).all { text[it].isLetterOrDigit() || text[it] == '#' }) {
                        // A curly apostrophe written as a mark joins like one; any other mark is a space.
                        if (text.substring(i + 1, end).lowercase() !in apostrophes) gap = true
                        i = end
                    } else gap = true
                }
                c.code < 0x80 -> gap = true
                c.code < 0x250 -> latin[c.code]?.let { put(it) } ?: run { gap = true }
                Character.getType(c) == Character.NON_SPACING_MARK.toInt() -> {} // an accent written apart from its letter
                c.isLetterOrDigit() -> put(others.getOrPut(c) { plain(c.lowercaseChar()) })
                else -> gap = true
            }
            i++
        }
        return out.toString()
    }

    /** What was typed, as the words to look for: each with its space in front. */
    fun typed(query: String): List<String> = fold(query).split(' ').filter { it.isNotEmpty() }.map { " $it" }
}

/**
 * Every episode's show notes as searchable words ([SearchFold]), in a file of their own beside the library, for Search
 * your shows (the author, Nov 30: "is there no way to do some of this indexing once the show first downloads?"). An episode's
 * notes are added the moment they arrive, when a show is followed or checked ([add], from the library), so opening
 * search has nothing to prepare: it reads this file, a fraction of a second, and never the notes themselves. A library
 * from before search existed is read through once, in the background ([build]).
 *
 * The file is a header, then one record after another (an id and its words); a later record for an id replaces an
 * earlier one, so adding is only ever writing at the end. It's written afresh when it has grown well past what it holds.
 */
class SearchNotes(dir: File) {
    private val file = File(dir, "search-notes.bin")
    private val lock = Any()
    /** The file's contents while something has them in hand; the phone may let them go between searches. */
    @Volatile private var loaded: SoftReference<ConcurrentHashMap<String, String>>? = null

    /** Whether the notes there were before search existed have been read through. */
    val built: Boolean get() = file.exists()

    /** Notes that just arrived or changed. Nothing is kept until [build] has run: it takes everything there is then. */
    fun add(changed: Map<String, String>) {
        if (changed.isEmpty() || !built) return
        synchronized(lock) {
            // A feed that words its notes anew at every check would grow the file without end: start over instead.
            if (file.length() > MAX_FILE) { file.delete(); loaded = null; return }
            val words = changed.mapValues { SearchFold.fold(it.value, html = true, cap = CAP) }
            loaded?.get()?.putAll(words)
            runCatching { DataOutputStream(BufferedOutputStream(FileOutputStream(file, true))).use { out -> for ((id, w) in words) record(out, id, w) } }
                .onFailure { android.util.Log.w("Clearcast", "Search notes: couldn't add ${words.size}", it) }
        }
    }

    /** Everything in the file, by episode id; null when it hasn't been built (or can't be read). */
    fun load(): Map<String, String>? = synchronized(lock) {
        loaded?.get()?.let { return it }
        if (!built) return null
        val t0 = System.nanoTime()
        val map = ConcurrentHashMap<String, String>()
        var records = 0
        val ok = runCatching {
            DataInputStream(BufferedInputStream(FileInputStream(file), 1 shl 16)).use { input ->
                if (input.readInt() != MAGIC) return@runCatching false
                try {
                    while (true) {
                        val id = input.readUTF()
                        val bytes = ByteArray(input.readInt().also { require(it in 0..(CAP * 4)) })
                        input.readFully(bytes)
                        map[id] = String(bytes, Charsets.UTF_8)
                        records++
                    }
                } catch (_: EOFException) {} // the end, or a last record cut short by the app closing: what came before stands
                true
            }
        }.getOrDefault(false)
        if (!ok) { file.delete(); return null }
        // Grown well past what it holds (notes replaced many times over): written afresh, once.
        if (records > map.size + map.size / 2 + 2000) write(map)
        log("read ${map.size} episodes in ${(System.nanoTime() - t0) / 1_000_000} ms")
        loaded = SoftReference(map)
        map
    }

    /** Reads through every episode's notes, once: [notes] are the library's, as the feeds gave them. */
    fun build(notes: Map<String, String>): Map<String, String> = synchronized(lock) {
        val t0 = System.nanoTime()
        val map = ConcurrentHashMap<String, String>(notes.size * 2)
        for ((id, text) in notes) map[id] = SearchFold.fold(text, html = true, cap = CAP)
        write(map)
        log("built for ${map.size} episodes in ${(System.nanoTime() - t0) / 1_000_000} ms")
        loaded = SoftReference(map)
        map
    }

    /** The whole file, written beside it first and swapped in, so a cut-off write leaves the old one. */
    private fun write(map: Map<String, String>) {
        val tmp = File(file.path + ".tmp")
        runCatching {
            DataOutputStream(BufferedOutputStream(FileOutputStream(tmp), 1 shl 16)).use { out ->
                out.writeInt(MAGIC)
                for ((id, w) in map) record(out, id, w)
            }
            if (!tmp.renameTo(file)) tmp.delete()
        }.onFailure { tmp.delete(); android.util.Log.w("Clearcast", "Search notes: couldn't write", it) }
    }

    private fun record(out: DataOutputStream, id: String, words: String) {
        val bytes = words.toByteArray(Charsets.UTF_8)
        out.writeUTF(id)
        out.writeInt(bytes.size)
        out.write(bytes)
    }

    private fun log(what: String) { runCatching { android.util.Log.i("Clearcast", "Search notes: $what") } }

    private companion object {
        /** "CNS1": CompactCast notes for search, the first layout. Another number, and the file is built again. */
        const val MAGIC = 0x434E5331
        /** As much of one episode's notes as is kept: the long ones are mostly lists of links and credits by then. */
        const val CAP = 3000
        const val MAX_FILE = 96L * 1024 * 1024
    }
}
