package app.clearcast.android

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import app.clearcast.android.model.Sealed
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * CompactCast's move to a new package name (Nov 27, 2026). InkApps refuses "android" as any part of a package name, so
 * the app became app.kompakt.podcasts; Android treats that as a different app, with its own empty storage.
 *
 * The old package's last update (the "clearcast" build) answers [MoveOut], which only apps signed with CompactCast's own
 * key can reach. The first time the new app opens with no library of its own and the old one installed, it:
 * 1. asks the old app to stop for good ("retire": it stops playing, saves, ends its background work and marks itself
 *    moved; it quits once the new app says "done", since Android closes an app whose open file's provider dies),
 * 2. copies every file the old app keeps (library, archive, notes, edits, downloads, snips), the library itself last,
 *    so a move that's cut off picks up where it stopped next time,
 * 3. copies its settings, with the keys and the ChatGPT sign-in opened, to be sealed again with the new app's own key.
 *
 * Until the move is done, or once an app has moved out, nothing else starts: no library, player or background work.
 */
object Move {
    const val OLD = "app.clearcast.android"
    const val NEW = "app.kompakt.podcasts"
    const val PERMISSION = "app.clearcast.permission.MOVE"

    enum class State { NONE, MOVING_IN, MOVED_OUT }

    /** Decided once, as the app starts. */
    @Volatile var state = State.NONE

    /** Settings files the app keeps (WorkManager's and the WebView's stay behind). */
    val PREFS = listOf("settings", "ready", "playlistRouting", "headphones")
    internal const val CHATGPT = "chatgpt-auth.json"
    internal const val MOVED_OUT_MARK = "moved-out"
    private const val SKIPPED_MARK = "move-skipped"

    fun check(ctx: Context): State {
        val files = ctx.filesDir
        if (File(files, MOVED_OUT_MARK).exists()) return State.MOVED_OUT
        if (ctx.packageName == OLD) return State.NONE
        if (File(files, "library.json").exists() || File(files, SKIPPED_MARK).exists()) return State.NONE
        if (ctx.checkSelfPermission(PERMISSION) != PackageManager.PERMISSION_GRANTED) return State.NONE
        val door = runCatching { ctx.packageManager.resolveContentProvider("$OLD.move", 0) }.getOrNull()
        return if (door != null) State.MOVING_IN else State.NONE
    }

    /** "Start without it": the new app starts empty, and never asks again. */
    fun skip(ctx: Context) { runCatching { File(ctx.filesDir, SKIPPED_MARK).writeText("${System.currentTimeMillis()}") } }

    private fun uri(path: String = "") = Uri.parse("content://$OLD.move/$path")

    /** Bytes moved so far and in all, for the screen (read every few seconds, never on each write). */
    class Progress { @Volatile var done = 0L; @Volatile var total = 0L }

    /**
     * Moves the old app's library in, on a background thread. Throws with a plain reason if it can't. False when the old
     * app had nothing to move (the new one then starts empty).
     */
    fun moveIn(ctx: Context, progress: Progress): Boolean {
        val res = ctx.contentResolver
        val retired = res.call(uri(), "retire", null, null) ?: throw IOException(Words.of(R.string.home_move_err_no_answer))
        if (!retired.getBoolean("ok")) throw IOException(Words.of(R.string.home_move_err_couldnt_stop))
        val list = callRetrying(res, "files")
        val paths = list.getStringArrayList("paths") ?: arrayListOf()
        val sizes = list.getLongArray("sizes") ?: LongArray(0)
        if ("library.json" !in paths) { skip(ctx); return false }
        val files = paths.zip(sizes.toList())
        val dir = ctx.filesDir
        // Downloads after the small files, and the library after everything, settings included: until it's in, the move
        // isn't done, and the next start carries on from what's already here.
        val order = files.filter { it.first != "library.json" }.sortedBy { (p, _) -> if (p.startsWith("episodes/")) 1 else 0 }
        progress.total = files.sumOf { it.second }
        // Not room for two copies of the downloads: each is deleted from the old app once it's safely here.
        val already = files.sumOf { (p, size) -> File(dir, p).let { if (it.exists() && it.length() == size) size else 0L } }
        val tight = dir.usableSpace - 300L * 1024 * 1024 < progress.total - already
        for ((path, size) in order) {
            val dest = File(dir, path)
            if (!(dest.exists() && dest.length() == size)) copy(ctx, path, size, dest)
            if (tight && path.startsWith("episodes/")) runCatching { res.call(uri(), "delete", path, null) }
            progress.done += size
        }
        // Settings, with the sealed ones opened over there; the new app seals them again with its own key as it starts.
        val prefs = callRetrying(res, "prefs")
        for (name in PREFS) {
            val b = prefs.getBundle(name) ?: continue
            val e = ctx.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear()
            for (k in b.keySet()) {
                @Suppress("DEPRECATION")
                when (val v = b.get(k)) {
                    is String -> e.putString(k, v)
                    is Boolean -> e.putBoolean(k, v)
                    is Int -> e.putInt(k, v)
                    is Long -> e.putLong(k, v)
                    is Float -> e.putFloat(k, v)
                    is ArrayList<*> -> e.putStringSet(k, v.filterIsInstance<String>().toSet())
                }
            }
            if (!e.commit()) throw IOException(Words.of(R.string.home_move_err_settings))
        }
        prefs.getString("chatgpt")?.let { File(dir, CHATGPT).writeText(it) }
        files.first { it.first == "library.json" }.let { (path, size) -> copy(ctx, path, size, File(dir, path)); progress.done += size }
        // Every file's closed now, so the old app can quit without taking this one with it.
        runCatching { res.call(uri(), "done", null, null) }
        return true
    }

    /** The old app's process may still be quitting from "retire": a moment later it answers from a fresh start. */
    private fun callRetrying(res: android.content.ContentResolver, method: String): Bundle {
        var last: Exception? = null
        repeat(10) {
            try { res.call(uri(), method, null, null)?.let { return it } } catch (e: Exception) { last = e }
            Thread.sleep(500)
        }
        throw IOException(Words.of(R.string.home_move_err_stopped), last)
    }

    private fun copy(ctx: Context, path: String, size: Long, dest: File) {
        dest.parentFile?.mkdirs()
        val tmp = File(dest.path + ".moving")
        try {
            val input = ctx.contentResolver.openInputStream(uri("file/" + Uri.encode(path, "/"))) ?: throw IOException("no stream")
            input.use { i -> FileOutputStream(tmp).use { o -> i.copyTo(o, 256 * 1024); o.fd.sync() } }
            if (tmp.length() != size) throw IOException("short: ${tmp.length()} of $size")
            if (!tmp.renameTo(dest)) throw IOException("rename")
        } catch (e: Exception) {
            tmp.delete()
            android.util.Log.w("Clearcast", "Move: $path", e)
            // Plain words on the screen; the details are in the log above.
            throw IOException(if ("ENOSPC" in (e.message ?: "") || dest.parentFile?.usableSpace == 0L) Words.of(R.string.home_move_err_no_room)
                else Words.of(R.string.home_move_err_copy, File(path).name), e)
        }
    }
}

/**
 * The old app's side of the move: what it keeps, read only, to apps signed with CompactCast's own key ([Move.PERMISSION],
 * checked here too, since a provider's permission doesn't cover call()).
 */
class MoveOut : ContentProvider() {
    override fun onCreate() = true

    private fun ctx(): Context {
        val c = context ?: throw IllegalStateException()
        if (c.checkCallingPermission(Move.PERMISSION) != PackageManager.PERMISSION_GRANTED) throw SecurityException("Only CompactCast can move CompactCast's library")
        return c
    }

    /** A path inside the app's files, or null for anything outside them. */
    private fun inside(c: Context, path: String): File? {
        val root = c.filesDir.canonicalFile
        val f = File(root, path).canonicalFile
        return f.takeIf { it.path.startsWith(root.path + File.separator) && it.isFile }
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val c = ctx()
        val out = Bundle()
        when (method) {
            "retire" -> { retire(c); out.putBoolean("ok", true) }
            // The new app has everything and holds none of the files open: quit, so nothing of the old app runs on.
            "done" -> { Handler(Looper.getMainLooper()).postDelayed({ Process.killProcess(Process.myPid()) }, 500); out.putBoolean("ok", true) }
            "files" -> {
                val root = c.filesDir
                val all = root.walkTopDown().filter { it.isFile }.map { it.relativeTo(root).path }
                    // Not the profile installer's notes: copied, they'd tell the new app its code was already
                    // compiled, and a store install would stay slow.
                    .filter { p -> p != Move.CHATGPT && p != Move.MOVED_OUT_MARK && !p.startsWith("profileInstalled") && !p.startsWith("profileinstaller")
                        && !p.endsWith(".tmp") && !p.endsWith(".part") && !p.endsWith(".moving") }
                    .toList()
                out.putStringArrayList("paths", ArrayList(all))
                out.putLongArray("sizes", all.map { File(root, it).length() }.toLongArray())
            }
            "prefs" -> {
                for (name in Move.PREFS) {
                    val b = Bundle()
                    for ((k, v) in c.getSharedPreferences(name, Context.MODE_PRIVATE).all) when (v) {
                        is String -> b.putString(k, if (name == "settings" && k in app.clearcast.android.model.Settings.SECRET_KEYS) Sealed.open(v) else v)
                        is Boolean -> b.putBoolean(k, v)
                        is Int -> b.putInt(k, v)
                        is Long -> b.putLong(k, v)
                        is Float -> b.putFloat(k, v)
                        is Set<*> -> b.putStringArrayList(k, ArrayList(v.filterIsInstance<String>()))
                    }
                    out.putBundle(name, b)
                }
                File(c.filesDir, Move.CHATGPT).takeIf { it.exists() }?.let { f ->
                    Sealed.open(f.readText()).takeIf { it.isNotEmpty() }?.let { out.putString("chatgpt", it) }
                }
            }
            // Only downloads, once they're safely in the new app, and only when the phone hasn't room for both.
            "delete" -> {
                val f = arg?.takeIf { it.startsWith("episodes/") }?.let { inside(c, it) }
                out.putBoolean("ok", f?.delete() == true)
            }
            else -> throw IllegalArgumentException(method)
        }
        return out
    }

    /**
     * Stops this app for good, so nothing changes its files while they're copied: stop playing, save the library, end
     * the background work and mark it moved, after which the library saves nothing ([Library.saveNow]). It doesn't quit
     * here: Android would close the new app too while it reads a file from this one. Started again, it only says where
     * it went ([Move.State.MOVED_OUT]).
     */
    private fun retire(c: Context) {
        if (Move.state == Move.State.NONE) {
            val done = java.util.concurrent.CountDownLatch(1)
            Handler(Looper.getMainLooper()).post {
                runCatching { ClearcastApp.player.stop() }
                runCatching { ClearcastApp.lib.saveNow() }
                done.countDown()
            }
            done.await(10, java.util.concurrent.TimeUnit.SECONDS)
        }
        runCatching { androidx.work.WorkManager.getInstance(c).cancelAllWork() }
        File(c.filesDir, Move.MOVED_OUT_MARK).writeText("${System.currentTimeMillis()}")
        Move.state = Move.State.MOVED_OUT
        runCatching { c.stopService(android.content.Intent(c, app.clearcast.android.edit.WorkService::class.java)) }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val c = ctx()
        if (mode != "r") throw SecurityException("Read only")
        val path = uri.pathSegments.drop(1).joinToString("/")
        if (uri.pathSegments.firstOrNull() != "file" || path == Move.CHATGPT) throw IllegalArgumentException(path)
        val f = inside(c, path) ?: throw java.io.FileNotFoundException(path)
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}
