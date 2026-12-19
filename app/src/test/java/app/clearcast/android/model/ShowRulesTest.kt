package app.clearcast.android.model

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** How a show is handled decides what runs on its episodes. */
class ShowRulesTest {
    private val modes = listOf("edit", "chapters", "transcript", "asIs")

    @Test fun everyModeIsKept() {
        for (from in modes) for (to in modes) assertEquals(to, ShowRules().withMode(from).withMode(to).mode)
    }

    @Test fun transcriptOnlyTranscribesWithoutTheAi() {
        val r = ShowRules().withMode("transcript")
        for (hasChapters in listOf(true, false)) {
            assertTrue(r.needsTranscript(hasChapters))
            assertFalse(r.needsAi(hasChapters))
        }
        // Whatever chapters were asked for before, nothing here writes any.
        assertFalse(r.copy(chapterMode = "always").needsAi(false))
        assertFalse(r.aiEnabled)
    }

    @Test fun aChristianShowStillFindsItsScripture() {
        val r = ShowRules(scripture = true).withMode("transcript")
        assertTrue(r.needsAi(true))
        assertTrue(r.needsTranscript(true))
    }

    @Test fun theOtherModesAreUnchanged() {
        assertTrue(ShowRules().withMode("edit").needsAi(true))
        assertFalse(ShowRules().withMode("chapters").needsTranscript(true))
        assertTrue(ShowRules().withMode("chapters").needsAi(false))
        assertTrue(ShowRules(chapterMode = "always").withMode("chapters").needsAi(true))
        assertFalse(ShowRules().withMode("asIs").needsTranscript(false))
    }

    @Test fun showsSavedBeforeTranscriptOnlyKeepTheirMode() {
        val json = Json { ignoreUnknownKeys = true }
        assertEquals("edit", json.decodeFromString<ShowRules>("""{}""").mode)
        assertEquals("chapters", json.decodeFromString<ShowRules>("""{"chaptersOnly":true}""").mode)
        assertEquals("asIs", json.decodeFromString<ShowRules>("""{"aiEnabled":false}""").mode)
    }
}
