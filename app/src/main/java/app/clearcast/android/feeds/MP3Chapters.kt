package app.clearcast.android.feeds

import app.clearcast.android.R
import app.clearcast.android.Words
import app.clearcast.android.model.Chapter
import java.io.File
import java.io.InputStream

/**
 * Chapters embedded in an MP3's ID3 tag (CHAP frames). Accidental Tech
 * Podcast and many others publish their chapters this way, often including
 * "Sponsor: …" chapters.
 */
object MP3Chapters {
    fun read(file: File): List<Chapter> = runCatching {
        file.inputStream().buffered().use { tag(it, 64 * 1024 * 1024) }
    }.getOrDefault(emptyList())

    /**
     * The same, straight from the web before any download: only the tag at the start of the file is
     * read, then the connection is dropped. Tags with big embedded images over [limit] are skipped.
     */
    fun readRemote(url: String, limit: Int = 8 * 1024 * 1024): List<Chapter> = runCatching {
        val c = Net.open(url, 15_000)
        try { c.inputStream.buffered().use { tag(it, limit) } } finally { c.disconnect() }
    }.getOrDefault(emptyList())

    private fun tag(input: InputStream, limit: Int): List<Chapter> {
        val head = ByteArray(10)
        if (!fill(input, head) || head[0] != 'I'.code.toByte() || head[1] != 'D'.code.toByte() || head[2] != '3'.code.toByte()) return emptyList()
        val version = head[3].toInt()
        val size = syncsafe(head, 6)
        if ((version != 3 && version != 4) || size <= 0 || size > limit) return emptyList()
        val d = ByteArray(size)
        if (!fill(input, d)) return emptyList()
        val out = mutableListOf<Chapter>()
        // Skip an extended header.
        // In ID3v2.4 the extended header's size counts its own 4 bytes; in v2.3 it doesn't (it skipped 4 too far and lost
        // every chapter, review 8.15).
        var i = if ((head[5].toInt() and 0x40) != 0) (if (version == 4) syncsafe(d, 0) else 4 + be32(d, 0)) else 0
        while (i + 10 <= d.size && d[i] != 0.toByte()) {
            val id = String(d, i, 4, Charsets.ISO_8859_1)
            val fs = if (version == 4) syncsafe(d, i + 4) else be32(d, i + 4)
            val body = i + 10
            if (fs <= 0 || body + fs > d.size) break
            if (id == "CHAP") chapter(d.copyOfRange(body, body + fs), version, out.size)?.let { out += it }
            i = body + fs
        }
        return out.sortedBy { it.start }
    }

    private fun fill(input: InputStream, b: ByteArray): Boolean {
        var n = 0
        while (n < b.size) {
            val r = input.read(b, n, b.size - n)
            if (r < 0) return false
            n += r
        }
        return true
    }

    private fun chapter(b: ByteArray, version: Int, index: Int): Chapter? {
        val z = b.indexOf(0.toByte())
        if (z < 0 || z + 17 > b.size) return null
        val start = be32(b, z + 1) / 1000.0
        var title = Words.of(R.string.work_chapter_numbered, Words.number(index + 1))
        var j = z + 17
        while (j + 10 <= b.size) {
            val sid = String(b, j, 4, Charsets.ISO_8859_1)
            val ss = if (version == 4) syncsafe(b, j + 4) else be32(b, j + 4)
            val s = j + 10
            if (ss <= 0 || s + ss > b.size) break
            if (sid == "TIT2") text(b.copyOfRange(s, s + ss)).trim().takeIf { it.isNotEmpty() }?.let { title = it }
            j = s + ss
        }
        return Chapter(start, title, "embedded")
    }

    /** A text frame: an encoding byte, then the text. */
    private fun text(b: ByteArray): String {
        if (b.isEmpty()) return ""
        val rest = b.copyOfRange(1, b.size)
        val cs = when (b[0].toInt()) { 1 -> Charsets.UTF_16; 2 -> Charsets.UTF_16BE; 3 -> Charsets.UTF_8; else -> Charsets.ISO_8859_1 }
        return String(rest, cs).replace("\u0000", "")
    }

    private fun be32(b: ByteArray, i: Int): Int {
        if (i + 4 > b.size) return 0
        return (b[i].toInt() and 0xFF shl 24) or (b[i + 1].toInt() and 0xFF shl 16) or (b[i + 2].toInt() and 0xFF shl 8) or (b[i + 3].toInt() and 0xFF)
    }

    private fun syncsafe(b: ByteArray, i: Int): Int {
        if (i + 4 > b.size) return 0
        return (b[i].toInt() and 0x7F shl 21) or (b[i + 1].toInt() and 0x7F shl 14) or (b[i + 2].toInt() and 0x7F shl 7) or (b[i + 3].toInt() and 0x7F)
    }

    /** "Sponsor: …", "Ad: …", "Advertisement", "Ad break". */
    fun isSponsor(title: String): Boolean {
        val t = title.lowercase().trim()
        return t.startsWith("sponsor") || t.startsWith("ad:") || t.startsWith("ad break") || t.startsWith("advertisement") || t == "ad" || t == "ads"
    }
}
