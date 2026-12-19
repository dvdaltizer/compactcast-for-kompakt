package app.clearcast.android.feeds

import app.clearcast.android.R
import app.clearcast.android.Words
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

object Net {
    const val USER_AGENT = "CompactCast/0.1 (Android; podcast player)"

    /** Opens a GET, following redirects across http and https (podcast
     *  trackers chain several). */
    fun open(url: String, timeoutMs: Int = 30_000): HttpURLConnection {
        var current = url
        repeat(10) {
            // Web addresses only, here and after each redirect: anything else (file:, ftp:) failed oddly (review 2.5).
            if (!current.startsWith("http://", true) && !current.startsWith("https://", true)) throw IOException(Words.of(R.string.work_net_not_web_address))
            val c = URL(current).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            c.setRequestProperty("User-Agent", USER_AGENT)
            val code = c.responseCode
            if (code in 300..399) {
                val loc = c.getHeaderField("Location") ?: throw IOException(Words.of(R.string.work_net_redirect_no_location))
                current = URL(URL(current), loc).toString()
                c.disconnect()
            } else {
                if (code !in 200..299) {
                    c.disconnect()
                    throw IOException(Words.of(R.string.work_net_http, code))
                }
                return c
            }
        }
        throw IOException(Words.of(R.string.work_net_too_many_redirects))
    }

    fun getText(url: String): String = getBytes(url).toString(Charsets.UTF_8)

    /**
     * The whole answer, up to [MAX_BYTES]: an endless or huge one ran the phone out of memory (review 4.4). Generous,
     * since a feed with thousands of episodes is many megabytes.
     */
    fun getBytes(url: String): ByteArray = open(url).let { c ->
        try {
            c.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > MAX_BYTES) throw IOException(Words.of(R.string.work_net_too_big))
                }
                out.toByteArray()
            }
        } finally {
            c.disconnect()
        }
    }

    const val MAX_BYTES = 64 * 1024 * 1024

    /**
     * Downloads to [dest], reporting progress 0–1. Checks [isStopped] between chunks, and [offWifi]: with Download on
     * Wi-Fi only on, a download that began on Wi-Fi mustn't carry on over mobile data when Wi-Fi goes (from the Light
     * Phone version's review, Dec 8). Then it ends with [WaitForWifi], and like any stopped download leaves nothing
     * behind: a server can't be asked for the rest here, so it starts over when Wi-Fi is back.
     */
    fun download(url: String, dest: File, isStopped: () -> Boolean, offWifi: () -> Boolean = { false }, progress: (Double) -> Unit) {
        if (offWifi()) throw WaitForWifi()
        val c = open(url, 60_000)
        val total = c.contentLengthLong
        val tmp = File(dest.path + ".part")
        try {
            c.inputStream.use { input: InputStream ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var read = 0L
                    var lastReport = 0L
                    while (true) {
                        if (isStopped()) throw StoppedException()
                        if (offWifi()) throw WaitForWifi()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        read += n
                        if (total > 0 && read - lastReport > 512 * 1024) {
                            lastReport = read
                            progress(read.toDouble() / total)
                        }
                    }
                    // An empty answer, or one shorter than the server said, isn't an episode (review 1.5).
                    if (read == 0L || (total > 0 && read < total)) throw IOException(Words.of(R.string.work_net_cut_short))
                }
            }
        } catch (e: Exception) {
            tmp.delete() // a stopped or failed download leaves nothing behind
            throw e
        } finally {
            c.disconnect()
        }
        if (!tmp.renameTo(dest)) { tmp.delete(); throw IOException(Words.of(R.string.work_net_couldnt_save)) }
    }
}

class StoppedException : Exception("Stopped")

/**
 * A download, or an upload to Groq, given up part-way because Download on Wi-Fi only is on and Wi-Fi went. Nothing has
 * failed: the episode goes back to waiting, and starts by itself when Wi-Fi returns. Never shown: the row says so itself.
 */
class WaitForWifi : Exception("Off Wi-Fi")
