package app.clearcast.android.model

import java.io.File

/**
 * Writes [text] to [f] whole or not at all: into a ".tmp" beside it, then renamed over it, so a crash or a full phone
 * mid-write never leaves half a file (or an empty one) where the old one was. A failed write leaves no ".tmp" behind
 * to eat the last free space. True when [f] now holds [text].
 */
fun writeWhole(f: File, text: String): Boolean {
    val tmp = File(f.path + ".tmp")
    return try {
        tmp.writeText(text)
        tmp.renameTo(f).also { if (!it) tmp.delete() }
    } catch (e: Exception) {
        tmp.delete()
        false
    }
}
