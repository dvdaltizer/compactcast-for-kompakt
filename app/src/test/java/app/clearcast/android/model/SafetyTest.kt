package app.clearcast.android.model

import app.clearcast.android.feeds.FeedParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Values from outside that must never reach the library, and files written whole or not at all (review 1.4, 1.8). */
class SafetyTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun nanAndInfinityAreNotTimes() {
        for (s in listOf("NaN", "Infinity", "-Infinity", "NaN:NaN", "1:NaN", "-5")) {
            assertNull(s, Clock.parse(s))
            assertNull(s, FeedParser.parseDuration(s))
        }
        assertEquals(3723.0, Clock.parse("1:02:03")!!, 0.0)
        assertEquals(3723.0, FeedParser.parseDuration("1:02:03")!!, 0.0)
        assertNull(Double.NaN.asTime())
        assertEquals(1.5, 1.5.asTime()!!, 0.0)
    }

    @Test fun writeWholeReplacesTheFileAndLeavesNoTemp() {
        val f = tmp.newFile("a.json")
        f.writeText("old")
        assertTrue(writeWhole(f, "new"))
        assertEquals("new", f.readText())
        assertFalse(java.io.File(f.path + ".tmp").exists())
    }

    @Test fun aFailedWriteKeepsTheOldFile() {
        val dir = tmp.newFolder("d")
        val f = java.io.File(dir, "a.json").apply { writeText("old") }
        // A folder where the temp file would go makes the write fail.
        java.io.File(f.path + ".tmp").mkdirs()
        assertFalse(writeWhole(f, "new"))
        assertEquals("old", f.readText())
    }
}
