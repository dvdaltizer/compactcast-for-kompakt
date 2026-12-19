package app.clearcast.android.edit

import android.content.Context
import app.clearcast.android.model.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * "Only the newest 5": the episodes got as is before AI editing was set up are asked for once per set-up, not at every
 * start of the app (from the Light Phone version's review, Dec 8).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class BacklogTest {
    private val both = "ai=true,transcription=true"
    private val transcriptionOnly = "ai=false,transcription=true"

    @Test fun takenOnceWhenSetUp() {
        val first = WorkService.backlog(aiReady = true, transcribes = true, takenFor = "")
        assertTrue(first.take)
        assertEquals(both, first.takenFor)
        // Every start after that, with the same set-up: nothing more.
        repeat(5) {
            val again = WorkService.backlog(aiReady = true, transcribes = true, takenFor = first.takenFor)
            assertFalse(again.take)
            assertEquals(both, again.takenFor)
        }
    }

    @Test fun nothingSetUpTakesNothingAndForgets() {
        assertEquals(WorkService.Backlog(false, ""), WorkService.backlog(false, false, ""))
        // A new install, or one from before that never set anything up: noted as nothing, so setting up later takes.
        val new = WorkService.backlog(false, false, null)
        assertEquals(WorkService.Backlog(false, ""), new)
        assertTrue(WorkService.backlog(true, true, new.takenFor).take)
        // The keys were taken out: what was remembered goes, so setting up again takes a fresh few.
        val cleared = WorkService.backlog(false, false, both)
        assertEquals(WorkService.Backlog(false, ""), cleared)
        assertTrue(WorkService.backlog(true, true, cleared.takenFor).take)
    }

    @Test fun eachHalfOfTheSetUpTakesItsOwn() {
        // Transcription first (On this phone, or a Groq key): Transcript only shows can go. Then the editor: the rest can.
        val transcription = WorkService.backlog(aiReady = false, transcribes = true, takenFor = "")
        assertEquals(WorkService.Backlog(true, transcriptionOnly), transcription)
        val ai = WorkService.backlog(aiReady = true, transcribes = true, takenFor = transcription.takenFor)
        assertEquals(WorkService.Backlog(true, both), ai)
    }

    @Test fun losingTheEditorTakesNothingAndGettingItBackTakesAgain() {
        // A ChatGPT sign-in that ran out, or a Gemini key taken away.
        val lost = WorkService.backlog(aiReady = false, transcribes = true, takenFor = both)
        assertEquals(WorkService.Backlog(false, transcriptionOnly), lost)
        assertTrue(WorkService.backlog(aiReady = true, transcribes = true, takenFor = lost.takenFor).take)
    }

    @Test fun anInstallFromBeforeIsNotedWithoutOneMore() {
        // Never saved, and already set up (every phone updated to this version): its backlog was taken when it was set
        // up, and at every start since. Not five more now.
        val old = WorkService.backlog(aiReady = true, transcribes = true, takenFor = null)
        assertEquals(WorkService.Backlog(false, both), old)
        assertFalse(WorkService.backlog(true, true, old.takenFor).take)
        // The same with only transcription set up (On this phone, no editor yet): noted, and the editor still takes its own.
        val half = WorkService.backlog(aiReady = false, transcribes = true, takenFor = null)
        assertEquals(WorkService.Backlog(false, transcriptionOnly), half)
        assertTrue(WorkService.backlog(true, true, half.takenFor).take)
    }

    @Test fun whatItWasTakenForIsSavedAndReadBack() {
        val app = RuntimeEnvironment.getApplication()
        val s1 = Settings(app)
        assertNull(s1.plainBacklogFor)
        s1.plainBacklogFor = both
        // Saving any other setting leaves it be.
        s1.update { it.copy(speed = 1.5f) }
        val s2 = Settings(app)
        assertEquals(both, s2.plainBacklogFor)
        assertEquals(1.5f, s2.v.speed)
        s2.plainBacklogFor = ""
        // Cleared is still "saved": it isn't taken for an install from before.
        assertEquals("", Settings(app).plainBacklogFor)
        assertTrue(app.getSharedPreferences("settings", Context.MODE_PRIVATE).contains("plainBacklogFor"))
    }
}
