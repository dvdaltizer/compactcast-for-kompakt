package app.clearcast.android.model

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.util.UUID

/**
 * A moment saved while listening: the last stretch of an episode with its
 * words from the transcript, and a short title and summary the AI writes.
 */
@Serializable
data class Snip(
    val id: String = UUID.randomUUID().toString(),
    val episodeId: String,
    val showTitle: String,
    val episodeTitle: String,
    /** Seconds into this phone's file. */
    val start: Double,
    val end: Double,
    val quote: String,
    val title: String,
    val summary: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    /** Tools it's been sent to ("notion", "readwise", "obsidian"). */
    val sent: List<String> = emptyList(),
) {
    /** The snip as text to share: title, quote, and where it's from. */
    val shareText: String get() = buildString {
        if (title.isNotBlank()) append(title).append("\n\n")
        if (quote.isNotBlank()) append("“").append(quote).append("”\n\n")
        append("— ").append(showTitle).append(", “").append(episodeTitle).append("” (").append(Clock.format(start)).append(")")
    }
}

/** Your snips, newest first, saved beside the library. */
class SnipStore(dir: File) {
    private val file = File(dir, "snips.json")
    /** snips.json couldn't be read and couldn't be moved aside: it isn't written over this run. */
    private var keepFile = false
    val all = MutableStateFlow(load())

    /**
     * Snips are the listener's own work: one that can't be read is moved aside (snips-unreadable-….json) before
     * anything new is saved, as the library does, rather than written over (review 1.8).
     */
    private fun load(): List<Snip> {
        if (!file.exists()) return emptyList()
        return runCatching { Library.json.decodeFromString(ListSerializer(Snip.serializer()), file.readText()) }.getOrElse {
            Problems.note("Reading snips", it)
            val aside = File(file.parentFile, "snips-unreadable-${System.currentTimeMillis()}.json")
            if (!file.renameTo(aside) && runCatching { file.copyTo(aside) }.isFailure) keepFile = true
            emptyList()
        }
    }

    fun add(s: Snip) { all.value = listOf(s) + all.value; save() }

    fun update(id: String, change: (Snip) -> Snip) { all.value = all.value.map { if (it.id == id) change(it) else it }; save() }

    fun remove(id: String) { all.value = all.value.filter { it.id != id }; save() }

    fun restore(s: Snip, at: Int) { all.value = all.value.toMutableList().apply { add(at.coerceIn(0, size), s) }; save() }

    private fun save() {
        if (keepFile) return
        runCatching { Library.json.encodeToString(ListSerializer(Snip.serializer()), all.value) }.getOrNull()?.let { writeWhole(file, it) }
    }
}
