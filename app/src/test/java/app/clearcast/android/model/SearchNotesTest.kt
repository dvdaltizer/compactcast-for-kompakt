package app.clearcast.android.model

import app.clearcast.android.ui.SettingsIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Search your shows: the words it looks through, and the file they're kept in. */
class SearchNotesTest {
    @Test fun theSameWordsAsSettingsSearch() {
        // The one-pass fold must find what the slower, pattern-made one did, in each of the Kompakt's languages.
        for (text in listOf("Download on Wi-Fi only", "God's name in vain", "Episode 255a: Texas vs. Iron", "Zażółć gęślą jaźń — Łódź",
            "Die Straße nach Köln", "U.S. Grant at example.com/path", "Café crème, naïve coöperation", "Привет, мир! Й", "¿Qué pasó?  ¡Mañana!",
            "L’émission d’hier", "3.5 mm jack, 2nd ed.", "")) {
            val old = SettingsIndex.words(text).joinToString("") { " $it" }
            assertEquals(text, old, SearchFold.fold(text))
        }
    }

    @Test fun markupIsPassedOver() {
        // Tags and their addresses aren't words; a curly apostrophe written as a mark joins like one.
        assertEquals(" get the book today toms notes more",
            SearchFold.fold("<p>Get <a href=\"https://example.com/b?utm=1\">the book</a>&nbsp;today.</p><br/>Tom&rsquo;s notes &amp; more", html = true))
        assertEquals(" a b", SearchFold.fold("a < b", html = true))
        assertEquals(" one two", SearchFold.fold("one two three four", cap = 8))
    }

    @Test fun keptAndReadBack() {
        val dir = File(System.getProperty("java.io.tmpdir"), "search-notes-" + System.nanoTime()).apply { mkdirs() }
        try {
            val notes = SearchNotes(dir)
            assertNull(notes.load())
            notes.add(mapOf("early" to "never kept: nothing is built yet"))
            notes.build(mapOf("a" to "<p>The Texas Brigade</p>", "b" to "Café notes"))
            // A new start: only the file is read.
            val again = SearchNotes(dir)
            assertEquals(mapOf("a" to " the texas brigade", "b" to " cafe notes"), again.load())
            // New notes arrive, and one changes.
            again.add(mapOf("c" to "Gettysburg", "a" to "The Iron Brigade"))
            assertEquals(mapOf("a" to " the iron brigade", "b" to " cafe notes", "c" to " gettysburg"), SearchNotes(dir).load())
            // The app closed mid-write: what came before the cut still stands.
            val file = File(dir, "search-notes.bin")
            file.appendBytes(byteArrayOf(0, 5, 'x'.code.toByte()))
            assertEquals(3, SearchNotes(dir).load()!!.size)
            // Not this app's file: built again rather than read wrongly.
            file.writeBytes(byteArrayOf(1, 2, 3, 4, 5, 6))
            assertNull(SearchNotes(dir).load())
            assertTrue(!file.exists())
        } finally { dir.deleteRecursively() }
    }
}
