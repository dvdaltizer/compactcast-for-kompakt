package app.clearcast.android.feeds

import app.clearcast.android.model.asTime
import android.util.Xml
import app.clearcast.android.R
import app.clearcast.android.Words
import org.xmlpull.v1.XmlPullParser
import java.io.IOException
import java.io.StringReader
import java.text.SimpleDateFormat
import java.util.Locale

data class ParsedItem(
    var guid: String = "",
    var title: String = "",
    var pubDate: Long? = null,
    var audioUrl: String? = null,
    var duration: Double? = null,
    var summary: String = "",
    var artworkUrl: String? = null,
    var chaptersUrl: String? = null,
    val transcripts: MutableList<app.clearcast.android.model.TranscriptLink> = mutableListOf(),
    /** The item's own itunes:explicit, or null when it doesn't say (then the show's counts). */
    var explicit: Boolean? = null,
)

data class ParsedFeed(
    var title: String = "",
    var author: String = "",
    var summary: String = "",
    var artworkUrl: String? = null,
    var language: String? = null,
    /** The show's itunes:explicit, or null when it doesn't say. */
    var explicit: Boolean? = null,
    val items: MutableList<ParsedItem> = mutableListOf(),
) {
    /** Whether an item is explicit: its own mark, else the show's (as Apple Podcasts reads it). */
    fun explicitOf(item: ParsedItem) = item.explicit ?: (explicit == true)

    /** The latest [n] episodes, whatever order the feed lists them in. */
    fun newest(n: Int): List<ParsedItem> = items.sortedByDescending { it.pubDate ?: 0L }.take(n)
}

/** RSS 2.0 + iTunes + Podcasting 2.0 (podcast:chapters, podcast:transcript). */
object FeedParser {
    fun fetch(url: String): ParsedFeed = parse(Net.getText(url))

    fun parse(xml: String): ParsedFeed {
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        p.setInput(StringReader(xml.trimStart('\uFEFF', ' ', '\t', '\r', '\n'))) // a byte-order mark failed the parse (review 6.5)
        val feed = ParsedFeed()
        var item: ParsedItem? = null
        val stack = ArrayDeque<String>()
        var sawRss = false
        var text = StringBuilder()
        var event = p.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val name = p.name
                    stack.addLast(name)
                    text = StringBuilder()
                    when (name) {
                        "rss", "channel" -> sawRss = true
                        "item" -> item = ParsedItem()
                        "enclosure" -> {
                            val u = p.getAttributeValue(null, "url")
                            val type = p.getAttributeValue(null, "type") ?: ""
                            if (item != null && item.audioUrl == null && u != null &&
                                (type.isEmpty() || type.startsWith("audio") || type.startsWith("video") || u.contains(".mp3"))) item.audioUrl = u
                        }
                        "itunes:image" -> {
                            val href = p.getAttributeValue(null, "href")
                            if (item != null) item.artworkUrl = href else if (href != null) feed.artworkUrl = href
                        }
                        "podcast:chapters" -> item?.chaptersUrl = p.getAttributeValue(null, "url")
                        "podcast:transcript" -> p.getAttributeValue(null, "url")?.let { u ->
                            item?.transcripts?.add(app.clearcast.android.model.TranscriptLink(u, p.getAttributeValue(null, "type") ?: ""))
                        }
                    }
                }
                XmlPullParser.TEXT, XmlPullParser.CDSECT -> text.append(p.text)
                XmlPullParser.END_TAG -> {
                    val name = p.name
                    val value = text.toString().trim()
                    stack.removeLastOrNull()
                    val parent = stack.lastOrNull() ?: ""
                    val it = item
                    if (name == "item" && it != null) {
                        if (it.audioUrl != null) feed.items += it
                        item = null
                    } else if (it != null) {
                        when (name) {
                            "title" -> if (it.title.isEmpty()) it.title = value
                            "guid" -> it.guid = value
                            "pubDate" -> it.pubDate = parseDate(value)
                            "itunes:duration" -> it.duration = parseDuration(value)
                            "description", "itunes:summary", "content:encoded" -> if (value.length > it.summary.length) it.summary = value
                            "itunes:explicit" -> it.explicit = explicitFlag(value)
                        }
                    } else {
                        when {
                            name == "title" && parent == "channel" -> feed.title = value
                            name == "itunes:author" && parent == "channel" -> feed.author = value
                            (name == "description" || name == "itunes:summary") && parent == "channel" ->
                                if (value.length > feed.summary.length) feed.summary = value
                            name == "language" && parent == "channel" -> feed.language = value
                            name == "itunes:explicit" && parent == "channel" -> feed.explicit = explicitFlag(value)
                            name == "url" && parent == "image" -> if (feed.artworkUrl == null) feed.artworkUrl = value
                        }
                    }
                    text = StringBuilder()
                }
            }
            event = p.next()
        }
        if (!sawRss) throw IOException(Words.of(R.string.work_not_a_feed))
        return feed
    }

    /**
     * itunes:explicit's value: "true" or "false" today, "yes", "explicit", "no" and "clean" in older feeds. Anything else
     * says nothing.
     */
    fun explicitFlag(value: String): Boolean? = when (value.trim().lowercase()) {
        "true", "yes", "explicit" -> true
        "false", "no", "clean" -> false
        else -> null
    }

    private val dateFormats = listOf(
        "EEE, dd MMM yyyy HH:mm:ss Z", "EEE, dd MMM yyyy HH:mm:ss zzz", "EEE, d MMM yyyy HH:mm:ss Z",
        "EEE, d MMM yyyy HH:mm:ss zzz", "dd MMM yyyy HH:mm:ss Z", "EEE, dd MMM yyyy HH:mm Z", "yyyy-MM-dd'T'HH:mm:ssXXX",
        // With fractions of a second (review 8.15).
        "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
    )

    fun parseDate(s: String): Long? {
        for (f in dateFormats) {
            runCatching { return SimpleDateFormat(f, Locale.US).parse(s)?.time }
        }
        return null
    }

    fun parseDuration(s: String): Double? {
        val parts = s.trim().split(":").map { it.toDoubleOrNull().asTime() ?: return null }
        return parts.fold(0.0) { acc, v -> acc * 60 + v }.asTime()
    }
}

object Html {
    /**
     * Show notes as plain text. Tags become line breaks or go, and symbols written
     * as `&name;` or `&#number;` become their characters (as on the iPhone and Mac).
     */
    fun plain(html: String): String {
        // Marked-up notes lay themselves out with tags, so the page's own line breaks and
        // indentation mean nothing. Notes written as plain text keep theirs.
        val markedUp = markup.containsMatchIn(html)
        var s = if (markedUp) html.replace(spaces, " ") else html
        for ((tag, text) in breaks) s = s.replace(tag, text)
        s = s.replace(anyTag, "")
        s = decoded(s)
        if (markedUp) s = s.replace(runOfSpaces, " ")
        // A blank line that holds spaces is still a blank line: without this, they pile up into long gaps.
        s = s.replace(spacedBreak, "\n")
        return s.replace(Regex("\n{3,}"), "\n\n").trim()
    }

    private val markup = Regex("(?i)<(p|br|div|li|ul|ol|h[1-6])\\b")
    private val spaces = Regex("\\s+")
    private val runOfSpaces = Regex("[ \\t]{2,}")
    private val spacedBreak = Regex("[ \\t]*\n[ \\t]*")
    private val anyTag = Regex("<[^>]+>")

    /** What the tags that start or end a line turn into. Every other tag is dropped. */
    private val breaks = listOf(
        Regex("(?i)<br\\b[^>]*>") to "\n",
        Regex("(?i)</?(p|h[1-6]|blockquote)\\b[^>]*>") to "\n\n",
        Regex("(?i)</?div\\b[^>]*>|</(ul|ol|tr)\\b[^>]*>|<hr\\b[^>]*>") to "\n",
        Regex("(?i)<li\\b[^>]*>") to "\n• ",
    )

    private val entity = Regex("&(#[0-9]{1,8}|#[xX][0-9a-fA-F]{1,6}|[A-Za-z][A-Za-z0-9]{1,11});")

    /**
     * `&amp;`, `&#8217;`, `&#x2019;` and the like as their characters. Each is read once,
     * so `&amp;lt;` is the text "&lt;". A name that isn't known stays as written.
     * One pass with one matcher: [Regex.replace] with a function, not a search per symbol.
     */
    fun decoded(text: String): String =
        if ('&' !in text) text else entity.replace(text) { m -> symbol(m.groupValues[1]) ?: m.value }

    /** The character for what's between `&` and `;`, or null to leave it as written. */
    private fun symbol(name: String): String? {
        if (!name.startsWith("#")) return named[name]
        val hex = name.length > 1 && (name[1] == 'x' || name[1] == 'X')
        val n = (if (hex) name.substring(2).toLongOrNull(16) else name.substring(1).toLongOrNull()) ?: return null
        return when {
            n == 10L -> "\n"
            n == 9L || n == 160L -> " "
            n < 32 || n == 127L -> ""
            // Browsers read 128 to 159 as Windows-1252, and feeds count on it: "&#149;" is a bullet.
            n in 128..159 -> String(byteArrayOf(n.toByte()), charset("windows-1252")).takeIf { s -> s.all { it.code > 159 } } ?: ""
            n > 0x10FFFF || n in 0xD800..0xDFFF -> null
            else -> String(Character.toChars(n.toInt()))
        }
    }

    private val named = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ", "ensp" to " ", "emsp" to " ", "thinsp" to " ",
        "shy" to "", "zwj" to "", "zwnj" to "", "lrm" to "", "rlm" to "",
        "rsquo" to "’", "lsquo" to "‘", "ldquo" to "“", "rdquo" to "”", "sbquo" to "‚", "bdquo" to "„", "laquo" to "«", "raquo" to "»",
        "lsaquo" to "‹", "rsaquo" to "›", "ndash" to "–", "mdash" to "—", "hellip" to "…", "bull" to "•", "middot" to "·",
        "prime" to "′", "Prime" to "″", "copy" to "©", "reg" to "®", "trade" to "™", "deg" to "°", "plusmn" to "±", "times" to "×",
        "divide" to "÷", "frac12" to "½", "frac14" to "¼", "frac34" to "¾", "sect" to "§", "para" to "¶", "dagger" to "†",
        "euro" to "€", "pound" to "£", "cent" to "¢", "yen" to "¥", "larr" to "←", "rarr" to "→", "uarr" to "↑", "darr" to "↓",
        "iexcl" to "¡", "iquest" to "¿", "szlig" to "ß", "ntilde" to "ñ", "Ntilde" to "Ñ", "ccedil" to "ç", "Ccedil" to "Ç",
        "aacute" to "á", "agrave" to "à", "acirc" to "â", "auml" to "ä", "aring" to "å", "atilde" to "ã", "aelig" to "æ",
        "eacute" to "é", "egrave" to "è", "ecirc" to "ê", "euml" to "ë", "iacute" to "í", "igrave" to "ì", "icirc" to "î", "iuml" to "ï",
        "oacute" to "ó", "ograve" to "ò", "ocirc" to "ô", "ouml" to "ö", "otilde" to "õ", "oslash" to "ø", "oelig" to "œ",
        "uacute" to "ú", "ugrave" to "ù", "ucirc" to "û", "uuml" to "ü", "Aacute" to "Á", "Eacute" to "É", "Oacute" to "Ó",
        "Uacute" to "Ú", "Auml" to "Ä", "Ouml" to "Ö", "Uuml" to "Ü", "Aring" to "Å", "Oslash" to "Ø",
    )

    /** A piece of show notes: plain text, or a link's text and where it goes. */
    data class Piece(val text: String, val url: String? = null)

    private val anchor = Regex("""(?is)<a\s[^>]*?href\s*=\s*["']([^"']+)["'][^>]*>(.*?)</a>""")
    private val bareUrl = Regex("""https?://[^\s<>"]+[^\s<>".,;:!?)\]']""")

    private val wwwAddress = Regex("""(?i)\bwww\.[^\s<>"]+[^\s<>".,;:!?)\]']""")
    private val domainOnly = Regex("""(?i)^[a-z0-9][a-z0-9.-]*\.[a-z]{2,}(/\S*)?$""")

    /**
     * Show notes with no links (Settings › Display › Links in show notes, off; a listener on Mudita's forum, 1.0.58): a
     * link's own words stay as plain text, a bare web address (or a link whose words are only its address) goes, and a
     * paragraph left with nothing to read goes with it.
     */
    fun withoutLinks(paragraphs: List<List<Piece>>): List<List<Piece>> = paragraphs.mapNotNull { para ->
        val text = buildString {
            for (p in para) {
                val words = p.text.trim()
                val address = p.url != null && (words == p.url || bareUrl.matches(words) || wwwAddress.matches(words) || domainOnly.matches(words))
                if (!address) append(p.text.replace(bareUrl, "").replace(wwwAddress, ""))
            }
        }.replace(Regex("[ \t]{2,}"), " ").replace(Regex(" *\n *"), "\n").replace(Regex("\n{3,}"), "\n\n").trim()
        text.takeIf { t -> t.any { it.isLetterOrDigit() } }?.let { listOf(Piece(it)) }
    }

    /** [plain], paragraph by paragraph, keeping the links (anchors and bare addresses). */
    fun paragraphs(html: String): List<List<Piece>> {
        val links = mutableListOf<Pair<String, String>>()
        // Each anchor becomes a marker [plain] leaves alone, then is put back as a link.
        val marked = anchor.replace(html) { m ->
            links += plain(m.groupValues[1]) to plain(m.groupValues[2]).ifBlank { plain(m.groupValues[1]) }
            "\u0001${links.size - 1}\u0002"
        }
        return plain(marked).split(Regex("\n\\s*\n")).map { it.trim() }.filter { it.isNotEmpty() }.map { para ->
            val out = mutableListOf<Piece>()
            for ((i, part) in para.split('\u0001').withIndex()) {
                val rest = if (i == 0) part else {
                    val end = part.indexOf('\u0002')
                    links.getOrNull(part.substring(0, maxOf(end, 0)).toIntOrNull() ?: -1)?.let { (url, text) -> out += Piece(text, url) }
                    if (end < 0) "" else part.substring(end + 1)
                }
                var at = 0
                for (m in bareUrl.findAll(rest)) {
                    if (m.range.first > at) out += Piece(rest.substring(at, m.range.first))
                    out += Piece(m.value, m.value)
                    at = m.range.last + 1
                }
                if (at < rest.length) out += Piece(rest.substring(at))
            }
            out
        }
    }
}
