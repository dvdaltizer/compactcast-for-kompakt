package app.clearcast.android

import app.clearcast.android.model.asTime
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import app.clearcast.android.model.Episode
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException

/**
 * The Kompakt Mac link (docs/kompakt-mac-link.md): Slow Pixels on the Mac reads what's on the phone over the USB
 * cable, plays it with the phone's edit, and hands back where you got to. The phone stays the source of truth.
 *
 * Only the cable gets in: `adb shell` runs as the shell user, and adb only works once the listener has allowed
 * USB debugging from that Mac. Every other caller is refused. Nothing here shows anything or starts playback.
 */
class MacLink : ContentProvider() {

    override fun onCreate() = true

    private fun checkCaller() {
        val uid = Binder.getCallingUid()
        if (uid != SHELL_UID && uid != ROOT_UID) throw SecurityException("CompactCast's Mac link only answers the USB cable")
        if (Move.state != Move.State.NONE) throw IllegalStateException("CompactCast is moving to its new package name")
    }

    override fun getType(uri: Uri): String? {
        checkCaller()
        val parts = uri.pathSegments
        return when (parts.firstOrNull()) {
            "audio" -> episode(parts.getOrNull(1))?.let { ClearcastApp.lib.localFile(it) }?.let { mimeOf(it) }
            null -> null
            else -> "application/json"
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        checkCaller()
        if (mode != "r") throw SecurityException("Read only")
        val parts = uri.pathSegments
        val id = parts.getOrNull(1)
        return when (parts.firstOrNull()) {
            "info" -> json(info())
            "library" -> json(library())
            "item" -> json(item(episode(id) ?: throw FileNotFoundException("No episode $id")))
            "transcript" -> json(transcript(episode(id) ?: throw FileNotFoundException("No episode $id")))
            "audio" -> {
                val e = episode(id) ?: throw FileNotFoundException("No episode $id")
                if (parts.getOrNull(2) != "0") throw FileNotFoundException("An episode has one track")
                val f = ClearcastApp.lib.localFile(e)?.takeIf { it.exists() } ?: throw FileNotFoundException("Not downloaded")
                ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            else -> throw FileNotFoundException("Unknown: ${uri.path}")
        }
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        checkCaller()
        val answer = runCatching {
            when (method) {
                "progress" -> progress(JSONObject(arg ?: "{}"))
                else -> JSONObject().put("ok", false).put("error", "unknown method")
            }
        }.getOrElse { JSONObject().put("ok", false).put("error", it.message ?: "failed") }
        return Bundle().apply { putString("json", answer.toString()) }
    }

    // region Answers

    private fun info() = JSONObject()
        .put("protocol", PROTOCOL).put("app", "CompactCast").put("package", BuildConfig.APPLICATION_ID)
        .put("version", BuildConfig.VERSION_NAME).put("kind", "podcast")

    private fun library(): JSONObject {
        val lib = ClearcastApp.lib
        lib.state.value // touch: the library is in memory once the app has started
        val settings = ClearcastApp.settings.v
        val inProgress = lib.inProgress()
        val shown = inProgress.mapTo(HashSet()) { it.id }
        val feed = lib.sortFeed(lib.myFeed(), settings.feedSort).filter { it.id !in shown }
        shown += feed.map { it.id }
        val downloads = lib.downloads().filter { it.id !in shown && !it.played }
        val groups = JSONArray()
        val items = JSONObject()
        for ((title, eps) in listOf("In progress" to inProgress, "My Feed" to feed, "Downloads" to downloads)) {
            if (eps.isEmpty()) continue
            groups.put(JSONObject().put("title", title).put("items", JSONArray(eps.map { it.id })))
            for (e in eps) items.put(e.id, summary(e))
        }
        return JSONObject().put("updatedAt", System.currentTimeMillis()).put("groups", groups).put("items", items)
    }

    private fun summary(e: Episode) = JSONObject().apply {
        put("title", e.title)
        put("subtitle", ClearcastApp.lib.podcast(e.podcastId)?.title ?: "")
        e.duration?.let { put("duration", it) }
        put("position", e.position)
        put("played", e.played)
        e.lastPlayedAt?.let { put("lastPlayedAt", it) }
        put("playable", ClearcastApp.lib.localFile(e)?.exists() == true)
        artUrl(e)?.let { put("artUrl", it) }
    }

    private fun item(e: Episode): JSONObject {
        val lib = ClearcastApp.lib
        val hub = ClearcastApp.player
        val settings = ClearcastApp.settings.v
        val f = lib.localFile(e)?.takeIf { it.exists() }
        val duration = lib.analysis(e.id)?.duration?.takeIf { it > 0 } ?: e.duration
        val tracks = JSONArray()
        if (f != null) tracks.put(JSONObject().put("path", "audio/${e.id}/0").put("type", mimeOf(f)).apply { duration?.let { put("duration", it) } })
        return summary(e).apply {
            put("id", e.id)
            put("tracks", tracks)
            put("speed", (lib.podcast(e.podcastId)?.rules?.speed ?: settings.speed).toDouble())
            put("skipBack", settings.skipBack)
            put("skipAhead", settings.skipForward)
            put("chapters", JSONArray(hub.chaptersFor(e).map { JSONObject().put("title", it.title).put("start", it.start) }))
            put("skips", JSONArray(hub.skipsFor(e).map { s ->
                JSONObject().put("start", s.start).put("end", s.end).apply { s.kind?.let { put("kind", it) } }
            }))
            put("mutes", JSONArray(hub.mutesFor(e).map { JSONObject().put("start", it.start).put("end", it.end) }))
        }
    }

    /**
     * Where the Mac got to. The phone takes it only if it's newer than its own listening, never unmarks played,
     * and doesn't move an episode that's playing on the phone right now.
     */
    private fun progress(o: JSONObject): JSONObject {
        val lib = ClearcastApp.lib
        val id = o.optString("id")
        val e = episode(id) ?: return JSONObject().put("ok", false).put("error", "unknown id")
        val hub = ClearcastApp.player
        val now = hub.ui.value
        fun state(ok: Boolean, x: Episode = episode(id) ?: e, error: String? = null) = JSONObject().put("ok", ok)
            .put("position", x.position).put("played", x.played).apply {
                x.lastPlayedAt?.let { put("lastPlayedAt", it) }
                error?.let { put("error", it) }
            }
        if (now.episodeId == id && now.playing) return state(false, error = "playing")
        val at = o.optLong("at", 0L)
        if (at <= (e.lastPlayedAt ?: 0L)) return state(false, error = "older")
        val played = o.optBoolean("played", false)
        val position = o.optDouble("position", e.position).asTime() ?: e.position
        if (played) {
            lib.markPlayed(id, true)
            lib.updateEpisode(id) { it.copy(lastPlayedAt = at) }
        } else if (e.played) {
            // Played on the phone: the Mac's place in it changes nothing here (review 8.5).
            lib.updateEpisode(id) { it.copy(lastPlayedAt = at) }
        } else {
            lib.updateEpisode(id) { it.copy(position = position, lastPlayedAt = at) }
            // Loaded in the phone's player but paused: it carries on from the Mac's place when Play is pressed.
            if (now.episodeId == id) Handler(Looper.getMainLooper()).post { if (!hub.ui.value.playing) hub.seek(position) }
        }
        return state(true)
    }

    // endregion

    private fun episode(id: String?): Episode? = id?.let { ClearcastApp.lib.episode(it) }

    /**
     * transcript/<id>: the lines the transcript shows (start, end, text) and, for an edit, Groq's word timings (start,
     * end, word). For the Mac, and for checking a transcript's timing over USB (Nov 27: it read a line or two behind).
     */
    private fun transcript(e: Episode): JSONObject {
        val lib = ClearcastApp.lib
        val edit = lib.analysis(e.id)
        val shown = lib.shown(e.id)
        return JSONObject().put("id", e.id)
            .put("source", if (edit?.transcript?.isNotEmpty() == true) "edit" else if (shown?.transcript?.isNotEmpty() == true) "show" else "none")
            .put("lines", JSONArray(shown?.transcript.orEmpty().map { JSONArray().put(it.start).put(it.end).put(it.text) }))
            .put("words", JSONArray(edit?.wordTimings.orEmpty().map { JSONArray().put(it.start).put(it.end).put(it.text) }))
    }

    private fun artUrl(e: Episode) = e.artworkUrl ?: ClearcastApp.lib.podcast(e.podcastId)?.artworkUrl

    private fun mimeOf(f: File) = when (f.extension.lowercase()) {
        "m4a", "mp4", "aac" -> "audio/mp4"
        "ogg", "oga" -> "audio/ogg"
        "opus" -> "audio/opus"
        else -> "audio/mpeg"
    }

    /** A JSON answer as a file to read: written to the cache, opened, and removed (the open file stays readable). */
    private fun json(o: JSONObject): ParcelFileDescriptor {
        val dir = File(context!!.cacheDir, "maclink").apply { mkdirs() }
        val f = File.createTempFile("answer", ".json", dir)
        // Removed whatever happens (a failed write left it in the cache, review 8.5); the open file stays readable.
        try {
            f.writeText(o.toString())
            return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
        } finally {
            f.delete()
        }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        checkCaller(); return null
    }
    override fun insert(uri: Uri, values: ContentValues?): Uri? { checkCaller(); return null }
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int { checkCaller(); return 0 }
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int { checkCaller(); return 0 }

    companion object {
        const val PROTOCOL = 1
        private const val SHELL_UID = 2000
        private const val ROOT_UID = 0
    }
}
