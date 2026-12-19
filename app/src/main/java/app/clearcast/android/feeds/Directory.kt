package app.clearcast.android.feeds

import app.clearcast.android.model.asTime
import android.util.Xml
import app.clearcast.android.R
import app.clearcast.android.Words
import app.clearcast.android.model.Chapter
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.booleanOrNull
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.net.URLEncoder

/** [explicit]: Apple's directory marks the show explicit. For podcasts that's "trackExplicitness" ("collectionExplicitness" says "notExplicit" even for explicit shows). */
data class SearchResult(val title: String, val author: String, val feedUrl: String, val artworkUrl: String? = null, val explicit: Boolean = false)

/** Podcast search through Apple's public iTunes Search API (no key). */
object Directory {
    /**
     * Searches Apple's directory for the listener's own country ([country]), so shows from where they live come first
     * and shows Apple doesn't offer there drop out: "historia" finds Polish history shows in Poland, Spanish ones in the
     * US. Apple answers a country it has no store for with an error, and then it's asked again without one (its US store).
     */
    fun search(term: String): List<SearchResult> {
        val q = URLEncoder.encode(term, "UTF-8")
        val all = "https://itunes.apple.com/search?media=podcast&entity=podcast&limit=30&term=$q"
        val here = country()
        val body = if (here == null) Net.getText(all) else runCatching { Net.getText("$all&country=$here") }.getOrElse { Net.getText(all) }
        val results = Json.parseToJsonElement(body).jsonObject["results"]?.jsonArray ?: return emptyList()
        return results.mapNotNull { r ->
            val o = r.jsonObject
            val feed = o["feedUrl"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            SearchResult(o["collectionName"]?.jsonPrimitive?.contentOrNull ?: Words.of(R.string.work_untitled), o["artistName"]?.jsonPrimitive?.contentOrNull ?: "", feed,
                o["artworkUrl600"]?.jsonPrimitive?.contentOrNull, explicit = listOf("trackExplicitness", "collectionExplicitness").any { o[it]?.jsonPrimitive?.contentOrNull == "explicit" })
        }.distinctBy { it.feedUrl } // Apple sometimes lists the same feed twice
    }

    /**
     * Where the listener is, as two small letters ("pl"): the SIM's country, else the mobile network's, else the region
     * the phone is set to (Polish in Poland is "pl-PL"). Null when none is known. Nothing here needs a permission.
     */
    fun country(): String? {
        val phone = runCatching { app.clearcast.android.ClearcastApp.app.getSystemService(android.telephony.TelephonyManager::class.java) }.getOrNull()
        return listOfNotNull(runCatching { phone?.simCountryIso }.getOrNull(), runCatching { phone?.networkCountryIso }.getOrNull(),
            java.util.Locale.getDefault().country)
            .map { it.trim().lowercase(java.util.Locale.ROOT) }.firstOrNull { it.length == 2 && it.all { c -> c in 'a'..'z' } }
    }
}

/** OPML, the format Overcast and other apps export subscriptions in: import, and Settings › Export shows. */
object Opml {
    /** [shows] (title to feed address) as an OPML file that any podcast app, CompactCast included, can import. */
    fun write(shows: List<Pair<String, String>>): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        append("<opml version=\"2.0\">\n  <head>\n    <title>${attr(Words.of(R.string.work_opml_title))}</title>\n  </head>\n  <body>\n")
        for ((title, url) in shows) {
            val t = attr(title)
            append("    <outline type=\"rss\" text=\"$t\" title=\"$t\" xmlUrl=\"${attr(url)}\"/>\n")
        }
        append("  </body>\n</opml>\n")
    }

    /** Text safe inside an XML attribute: the five escapes, and no control characters XML can't hold. */
    private fun attr(s: String) = s.filter { it == '\t' || it >= ' ' }
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")

    fun parse(xml: String): List<Pair<String, String>> {
        val p = Xml.newPullParser()
        // A byte-order mark (or blank lines) ahead of <?xml failed the parse: some apps save OPML that way (review 6.5).
        p.setInput(StringReader(xml.trimStart('\uFEFF', ' ', '\t', '\r', '\n')))
        val out = mutableListOf<Pair<String, String>>()
        var e = p.eventType
        while (e != XmlPullParser.END_DOCUMENT) {
            if (e == XmlPullParser.START_TAG && p.name.equals("outline", true)) {
                val url = p.getAttributeValue(null, "xmlUrl") ?: p.getAttributeValue(null, "xmlurl")
                if (url != null) out += (p.getAttributeValue(null, "title") ?: p.getAttributeValue(null, "text") ?: url) to url
            }
            e = p.next()
        }
        return out
    }
}

/** Podcasting 2.0 JSON chapters published with an episode. */
object FeedChapters {
    fun fetch(url: String): List<Chapter> {
        val root = Json.parseToJsonElement(Net.getText(url)).jsonObject
        val list = root["chapters"]?.jsonArray ?: return emptyList()
        return list.mapNotNull { c ->
            val o = c.jsonObject
            if (o["toc"]?.jsonPrimitive?.booleanOrNull == false) return@mapNotNull null
            val start = o["startTime"]?.jsonPrimitive?.doubleOrNull.asTime() ?: return@mapNotNull null
            Chapter(start, o["title"]?.jsonPrimitive?.contentOrNull ?: Words.of(R.string.work_chapter_untitled), "feed")
        }.sortedBy { it.start }
    }
}
