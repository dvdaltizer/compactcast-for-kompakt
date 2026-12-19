package app.clearcast.android.ui

import app.clearcast.android.model.SearchFold
import org.junit.Assert.assertEquals
import org.junit.Test

/** Search your shows (1.0.58): words that begin words, title before notes, newest first. */
class EpisodeSearchTest {
    private fun entry(id: String, pub: Long, title: String, notes: String = "") =
        EpisodeSearch.Entry(id, pub, SearchFold.fold(title), SearchFold.fold(notes, html = true))

    private val index = listOf(
        entry("old", 1, "Texas Brigade Civil War Weekly"),
        entry("new", 3, "Texas vs. Iron Civil War Weekly"),
        entry("notes", 5, "Gettysburg Civil War Weekly", "Hood's Texas Brigade at Little Round Top"),
        entry("café", 2, "Le café du matin French Show"),
    )

    @Test fun titleFirstThenNotesNewestFirst() = assertEquals(listOf("new", "old", "notes"), EpisodeSearch.search(index, "texas"))
    @Test fun everyWordCounts() = assertEquals(listOf("old", "notes"), EpisodeSearch.search(index, "tex brig"))
    @Test fun wordsBeginWords() = assertEquals(emptyList<String>(), EpisodeSearch.search(index, "exas"))
    @Test fun accentsDontMatter() = assertEquals(listOf("café"), EpisodeSearch.search(index, "cafe"))
    @Test fun nothingTypedFindsNothing() = assertEquals(emptyList<String>(), EpisodeSearch.search(index, "  "))
}
