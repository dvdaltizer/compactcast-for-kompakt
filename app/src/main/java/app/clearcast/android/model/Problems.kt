package app.clearcast.android.model

import android.content.Context
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * What went wrong lately, kept on the phone for Settings › About › Report a problem: crashes, failed edits,
 * playback errors and setup that didn't take. Nothing leaves the phone unless the listener sends a report.
 * Keys, tokens, email addresses and web addresses are scrubbed on the way in, so a report never carries a key
 * or the shows someone listens to.
 */
object Problems {
    private const val KEEP = 80
    private var file: File? = null
    private val lines = ArrayDeque<String>()
    /** The listener's own keys, hidden word for word on top of the patterns in [scrub]. */
    @Volatile var secrets: () -> List<String> = { emptyList() }

    /** Loads the saved problems and records any crash from now on (then lets Android close the app as usual). */
    fun install(ctx: Context) {
        val f = File(ctx.filesDir, "problems.log")
        file = f
        synchronized(lines) { runCatching { f.readLines() }.getOrNull()?.takeLast(KEEP)?.let { lines.addAll(it) } }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { note("Crash", e, frames = 10) }
            previous?.uncaughtException(t, e)
        }
    }

    /** Adds one problem: [what] happened, with [e]'s type and message and where in Clearcast's own code. */
    fun note(what: String, e: Throwable? = null, frames: Int = 3) {
        val f = file ?: return
        val keys = runCatching { secrets() }.getOrDefault(emptyList())
        val entry = buildList {
            add(STAMP.get()!!.format(Date()) + " " + what + (e?.let { ": " + describe(it) } ?: ""))
            if (e != null) {
                addAll(trace(e, frames))
                var cause = e.cause
                var depth = 0
                while (cause != null && cause !== e && depth++ < 2) {
                    add("  caused by " + describe(cause))
                    cause = cause.cause
                }
            }
        }.map { scrub(it, keys) }
        // Also in the system log, for a phone on a USB cable (already scrubbed).
        runCatching { android.util.Log.w("Clearcast", entry.joinToString("\n")) }
        synchronized(lines) {
            lines.addAll(entry)
            while (lines.size > KEEP) lines.removeFirst()
            // A trimmed trace shouldn't start the list.
            while (lines.firstOrNull()?.startsWith("  ") == true) lines.removeFirst()
            runCatching { f.writeText(lines.joinToString("\n")) }
        }
    }

    /** How many problems are waiting to be reported. */
    fun count(): Int = synchronized(lines) { lines.count { !it.startsWith("  ") } }

    fun lines(): List<String> = synchronized(lines) { lines.toList() }

    /** After a report is sent: it's been told, so it isn't sent again. */
    fun clear() = synchronized(lines) {
        lines.clear()
        runCatching { file?.delete() }
        Unit
    }

    /** Posts [report] as one form field. Throws when the form can't be reached or refuses it. */
    fun send(url: String, field: String, report: String) {
        val body = URLEncoder.encode(field, "UTF-8") + "=" + URLEncoder.encode(report, "UTF-8")
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.connectTimeout = 20_000
            c.readTimeout = 20_000
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            c.setRequestProperty("Accept", "application/json")
            c.outputStream.use { it.write(body.toByteArray()) }
            if (c.responseCode !in 200..399) throw IOException("The report wasn't accepted (HTTP ${c.responseCode}).")
        } finally {
            c.disconnect()
        }
    }

    private fun describe(e: Throwable): String {
        val name = e.javaClass.simpleName.ifBlank { e.javaClass.name }
        val code = (e as? androidx.media3.common.PlaybackException)?.errorCodeName
        // A JSON error quotes the text it choked on, which can hold show or episode names: never sent (review 4.3).
        val message = e.message?.substringBefore("\nJSON input:")?.substringBefore("JSON input:")?.take(300)
        return listOfNotNull(name, code, message).joinToString(" · ")
    }

    /**
     * Where it happened: for a crash, the first lines of the trace and the first in Clearcast's own code;
     * otherwise just Clearcast's own lines, if any.
     */
    private fun trace(e: Throwable, n: Int): List<String> {
        val all = e.stackTrace
        val ours = all.filter { it.className.startsWith("app.clearcast") }
        val pick = if (n <= 3 && ours.isNotEmpty()) ours.take(n) else (all.take(n) + ours.take(n)).distinct()
        return pick
            .map { "  at " + it.className.removePrefix("app.clearcast.android.") + "." + it.methodName + "(" + it.fileName + ":" + it.lineNumber + ")" }
    }

    /**
     * Hides anything private: the listener's keys word for word, anything shaped like a key or token, email
     * addresses, and web addresses (apart from the AI services' own, which say which service failed).
     */
    fun scrub(text: String, secrets: List<String> = emptyList()): String {
        var t = text
        for (s in secrets) if (s.length >= 8) t = t.replace(s, "[key]")
        t = WEB.replace(t) { m -> if (SERVICES.any { m.groupValues[1].endsWith(it) }) "https://" + m.groupValues[1] + "/…" else "[web address]" }
        t = EMAIL.replace(t, "[email]")
        t = BEARER.replace(t, "Bearer [hidden]")
        // Keys and tokens are long runs of letters and digits; long all-capital names (error codes) are kept.
        t = TOKEN.replace(t) { m -> if (m.value.any(Char::isDigit) && m.value.any(Char::isLetter)) "[hidden]" else m.value }
        return t
    }

    private val SERVICES = listOf("groq.com", "googleapis.com", "openai.com", "chatgpt.com", "notion.com", "readwise.io")
    private val WEB = Regex("""(?i)\b(?:https?|wss?)://([^/\s?#"'<>)]+)[^\s"'<>)]*""")
    private val EMAIL = Regex("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}""")
    private val BEARER = Regex("""(?i)\bbearer\s+\S+""")
    private val TOKEN = Regex("""[A-Za-z0-9_\-]{24,}""")
    private val STAMP = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
    }
}
