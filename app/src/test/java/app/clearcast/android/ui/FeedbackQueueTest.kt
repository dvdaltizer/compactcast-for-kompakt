package app.clearcast.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Undo offers wait their turn, each commits or undoes exactly once, and a plain notice never hides an Undo. */
class FeedbackQueueTest {
    @Test fun offersQueueInOrderAndEachCommitsOnce() {
        val q = FeedbackQueue()
        val log = mutableListOf<String>()
        q.show("Deleted A.", 8, "Undo", { log += "undo A" }, { log += "commit A" })
        q.show("Deleted B.", 8, "Undo", { log += "undo B" }, { log += "commit B" })
        assertEquals("Deleted A.", q.active?.text)
        q.expire(q.active!!.id)
        assertEquals(listOf("commit A"), log)
        assertEquals("Deleted B.", q.active?.text)
        q.runAction()
        assertEquals(listOf("commit A", "undo B"), log)
        assertNull(q.active)
        // Nothing runs twice.
        q.runAction(); q.finishActions()
        assertEquals(listOf("commit A", "undo B"), log)
    }

    @Test fun aNoticeWaitsBehindAnUndoAndANewerUndoDropsIt() {
        val q = FeedbackQueue()
        q.show("Deleted.", 8, "Undo", {}, {})
        q.show("Downloading.", 5, null, null, null)
        assertEquals("Deleted.", q.active?.text)
        q.dismissNotice() // an Undo can't be dismissed as a notice
        assertEquals("Deleted.", q.active?.text)
        q.show("Marked played.", 8, "Undo", {}, {})
        q.expire(q.active!!.id)
        assertEquals("Marked played.", q.active?.text) // the stale notice doesn't come back after the newer action
    }

    @Test fun leavingTheAppCommitsEverythingWaiting() {
        val q = FeedbackQueue()
        val log = mutableListOf<String>()
        q.show("A", 8, "Undo", {}, { log += "A" })
        q.show("B", 8, "Undo", {}, { log += "B" })
        q.finishActions()
        assertEquals(listOf("A", "B"), log)
        assertNull(q.active)
    }
}
