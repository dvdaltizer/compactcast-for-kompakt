package app.clearcast.android.edit

import app.clearcast.android.model.Line
import app.clearcast.android.model.Segment
import app.clearcast.android.model.TimedWord
import org.junit.Assert.assertEquals
import org.junit.Test

/** Cuts start and end in the pauses between sentences, not on the AI's rounded seconds. */
class CutEdgesTest {
    // Mark Cuban's Cometeer ad: Groq's line began with the guest's last words, so the cut took them too.
    private val lines = listOf(
        Line(2310.0, 2319.9, "Whatever is in your best interest or whatever interest"),
        Line(2320.62, 2326.0, "that is. You'd think the former president of Nespresso"),
        Line(2326.4, 2330.0, "would know coffee."),
    )
    private val words = listOf(
        "Whatever" to 2310.0, "is" to 2310.5, "in" to 2310.8, "your" to 2311.0, "best" to 2311.3, "interest" to 2311.7,
        "or" to 2318.0, "whatever" to 2318.3, "interest" to 2318.9,
        "that" to 2320.62, "is." to 2320.9, "You'd" to 2321.6, "think" to 2321.9, "the" to 2322.2, "former" to 2322.4,
        "president" to 2322.9, "of" to 2323.5, "Nespresso" to 2323.7,
        "would" to 2326.4, "know" to 2326.8, "coffee." to 2327.2,
    ).map { (w, t) -> TimedWord(w, t, t + 0.25) }

    @Test fun splitsLinesAtSentenceEnds() {
        val s = CutEdges.sentences(lines, words)
        assertEquals(listOf("that is.", "You'd think the former president of Nespresso"), s.drop(1).take(2).map { it.text })
        assertEquals(2321.6, s[2].start, 1e-9)
        assertEquals(4, s.size)
    }

    @Test fun leavesALineWhoseWordsDontMatch() {
        val s = CutEdges.sentences(lines, words.drop(1))
        assertEquals("Whatever is in your best interest or whatever interest", s[0].text)
    }

    @Test fun cutsInThePauseBeforeTheSentence() {
        val s = CutEdges.sentences(lines, words)
        // The AI copies "[38:41]" for the sentence at 2321.6: the cut starts after "that is." ends (2321.15), in the pause.
        val ad = CutEdges.align(listOf(Segment("x", 2321.0, 2326.0, "ad", "Cometeer ad")), s).single()
        assertEquals(2321.15 + 0.225, ad.start, 1e-9)
        // It resumes just before "would know coffee." (2326.4), keeping a quarter second of the pause.
        assertEquals(2326.4 - 0.25, ad.end, 1e-9)
    }

    @Test fun anOpeningAdStartsAtZero() {
        assertEquals(0.0, CutEdges.edge(0.0, listOf(Line(0.4, 3.0, "Hi.")), starting = true), 1e-9)
    }
}
