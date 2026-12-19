package app.clearcast.android.edit

import app.clearcast.android.model.Analysis
import app.clearcast.android.model.Line
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The AI's list of speakers becomes names and turns at the right times, and nothing it makes up survives. */
class SpeakersParseTest {
    private val transcript = (0 until 6).map { Line(it * 10.0, it * 10.0 + 9, "line $it") }

    @Test fun turnsLandOnTheirLinesTimes() {
        val r = AIEditor.parseSpeakers("""{"speakers":[{"id":1,"name":"Andrew Huberman"},{"id":2,"name":""}],
            "turns":[{"line":0,"speaker":1},{"line":2,"speaker":2},{"line":4,"speaker":1}]}""", transcript)
        assertEquals(listOf(0.0, 20.0, 40.0), r.turns.map { it.start })
        assertEquals(listOf("Andrew Huberman", "Speaker 2"), r.speakers.map { it.label })
    }

    @Test fun dropsRepeatsUnknownSpeakersAndLines() {
        val r = AIEditor.parseSpeakers("""Here you go: {"speakers":[{"id":1,"name":"Ann"},{"id":3,"name":"Nobody"}],
            "turns":[{"line":0,"speaker":1},{"line":1,"speaker":1},{"line":2,"speaker":9},{"line":99,"speaker":1}]}""", transcript)
        assertEquals(1, r.turns.size)
        // A speaker with no turns isn't listed.
        assertEquals(listOf("Ann"), r.speakers.map { it.name })
    }

    @Test fun whoIsSpeakingAtATime() {
        val r = AIEditor.parseSpeakers("""{"speakers":[{"id":1,"name":"A"},{"id":2,"name":"B"}],
            "turns":[{"line":1,"speaker":1},{"line":3,"speaker":2}]}""", transcript)
        val a = Analysis("e", "f", speakers = r.speakers, turns = r.turns)
        assertNull(a.speakerAt(5.0))
        assertEquals("A", a.speakerAt(25.0)?.name)
        assertEquals("B", a.speakerAt(30.0)?.name)
    }
}
