package app.clearcast.android.feeds

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Import OPML reads what Export shows writes, and what other apps write (Android's XML parser: Robolectric). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class OpmlParseTest {
    @Test fun readsBackWhatExportWrites() {
        // (title, feed), titles with characters that must be escaped.
        val shows = listOf("Show & Tell" to "https://example.com/a.xml", "\"Quoted\" <Show>" to "https://example.com/b.xml?x=1&y=2")
        assertEquals(shows, Opml.parse(Opml.write(shows)))
    }

    @Test fun aByteOrderMarkAndBlankLinesBeforeTheXml() {
        val xml = "﻿\n  <?xml version=\"1.0\"?><opml><body><outline type=\"rss\" text=\"A\" xmlUrl=\"https://example.com/a.xml\"/></body></opml>"
        assertEquals(listOf("A" to "https://example.com/a.xml"), Opml.parse(xml))
    }
}
