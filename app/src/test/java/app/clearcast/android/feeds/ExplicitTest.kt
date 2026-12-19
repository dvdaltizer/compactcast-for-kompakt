package app.clearcast.android.feeds

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Feeds' itunes:explicit (1.0.44): what each value means, and an episode's own mark over its show's. */
class ExplicitTest {
    @Test fun valuesOldAndNew() {
        for (v in listOf("true", "yes", "explicit", " True ", "YES")) assertEquals(v, true, FeedParser.explicitFlag(v))
        for (v in listOf("false", "no", "clean", "False")) assertEquals(v, false, FeedParser.explicitFlag(v))
        for (v in listOf("", "maybe", "1")) assertNull(v, FeedParser.explicitFlag(v))
    }

    @Test fun anEpisodeSaysForItselfElseItsShowDoes() {
        val show = ParsedFeed(explicit = true)
        assertTrue(show.explicitOf(ParsedItem()))
        assertFalse(show.explicitOf(ParsedItem(explicit = false)))
        val clean = ParsedFeed(explicit = false)
        assertTrue(clean.explicitOf(ParsedItem(explicit = true)))
        assertFalse(clean.explicitOf(ParsedItem()))
        assertFalse(ParsedFeed().explicitOf(ParsedItem()))
    }
}
