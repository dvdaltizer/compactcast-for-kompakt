package app.clearcast.android.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FeedbackTextTest {
    @Test fun oneSentenceLosesItsFullStop() {
        assertEquals("Marked played", bannerText("Marked played."))
        assertEquals("Following Hard Fork. Editing the newest.", bannerText("Following Hard Fork. Editing the newest."))
        assertEquals("Adding…", bannerText("Adding…"))
    }

    @Test fun countsReadAsSentences() {
        assertEquals("Episode deleted", deletedText(1))
        assertEquals("3 episodes deleted", deletedText(3))
        assertEquals("Delete this episode?", deleteQuestion(1))
        assertEquals("Delete 3 episodes?", deleteQuestion(3))
        assertEquals("No new episodes", newEpisodesText(0))
        assertEquals("1 new episode", newEpisodesText(1))
        assertEquals("2 new episodes", newEpisodesText(2))
    }

    @Test fun showCounts() {
        assertEquals("1 show", showsText(1))
        assertEquals("17 shows", showsText(17))
    }

    @Test fun aCheckThatReadNothingSaysWhy() {
        val c = { fresh: Int, shows: Int, failed: Int -> app.clearcast.android.model.Library.Checked(fresh, shows, failed) }
        assertEquals("No connection", checkedText(c(0, 17, 17), online = false))
        assertEquals("Couldn't check for new episodes", checkedText(c(0, 17, 17), online = true))
        // Some shows read: what they brought, as before (one show's server being down isn't news).
        assertEquals("2 new episodes", checkedText(c(2, 17, 3), online = true))
        assertEquals("No new episodes", checkedText(c(0, 17, 1), online = false))
        // No shows at all: nothing to read, nothing failed.
        assertEquals("No new episodes", checkedText(c(0, 0, 0), online = false))
    }
}
