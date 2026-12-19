package app.clearcast.android.feeds

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpmlWriteTest {
    @Test fun eachShowIsAnOutlineWithItsFeed() {
        val xml = Opml.write(listOf("Buzzcast" to "https://feeds.buzzsprout.com/1.rss", "ATP" to "https://atp.fm/rss"))
        assertTrue(xml.startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"))
        assertTrue("<opml version=\"2.0\">" in xml)
        assertTrue("<outline type=\"rss\" text=\"Buzzcast\" title=\"Buzzcast\" xmlUrl=\"https://feeds.buzzsprout.com/1.rss\"/>" in xml)
        assertEquals(2, Regex("<outline ").findAll(xml).count())
    }

    @Test fun namesAndAddressesAreEscaped() {
        val xml = Opml.write(listOf("Tom & Jerry's \"Show\" <Live>\u0007" to "https://x.fm/rss?a=1&b=2"))
        assertTrue("text=\"Tom &amp; Jerry&apos;s &quot;Show&quot; &lt;Live&gt;\"" in xml)
        assertTrue("xmlUrl=\"https://x.fm/rss?a=1&amp;b=2\"" in xml)
        assertFalse('\u0007' in xml)
    }

    @Test fun noShowsIsStillAFile() {
        val xml = Opml.write(emptyList())
        assertTrue("<body>" in xml && "</opml>" in xml)
    }
}
