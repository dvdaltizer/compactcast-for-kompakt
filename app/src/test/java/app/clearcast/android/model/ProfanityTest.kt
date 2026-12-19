package app.clearcast.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Clean listening mutes the swear word, not the words around it. */
class ProfanityTest {
    private val words = listOf(TimedWord("what", 1.0, 1.3), TimedWord("the", 1.3, 1.45), TimedWord("fuck", 1.45, 1.8),
        TimedWord("is", 1.8, 1.9), TimedWord("this", 1.9, 2.2))

    @Test fun aMuteKeepsToTheSwearWord() {
        val m = Profanity.wordWindows(words).single()
        // All of "fuck", and no further than the middle of "the" before it or "is" after it.
        assertTrue(m.start <= 1.45 && m.start >= 1.375)
        assertTrue(m.end >= 1.8 && m.end <= 1.85)
    }

    @Test fun aShortWordStillGetsEnough() {
        val m = Profanity.wordWindows(listOf(TimedWord("shit", 9.0, 9.1))).single()
        assertTrue(m.end - m.start >= 0.35 - 1e-9)
    }

    @Test fun noGuessingWithinAWordTimedLine() {
        val a = Analysis(episodeId = "e", fileName = "f", duration = 60.0,
            transcript = listOf(Line(1.0, 2.2, "what the fuck is this, shit")), wordTimings = words, profanityTimingVersion = 2)
        assertEquals(1, Profanity.windows(a, godsName = false).size)
    }

    @Test fun untimedLinesInOnePass() {
        // Lines with words, lines without (a gap the word timings missed), and lines out of order: the one pass
        // finds the same lines as checking every word against every line, which froze the app on a long episode.
        val words = (0 until 300).filter { it % 50 !in 20..29 }.map { TimedWord("w", it * 1.0, it * 1.0 + 0.8) }
        val lines = (0 until 30).map { Line(it * 10.0, it * 10.0 + 9.5, "line $it") }.shuffled(java.util.Random(4))
        val slow = lines.filter { l -> words.none { it.start < l.end && it.end > l.start } }.toSet()
        assertEquals(slow, Profanity.untimedLines(lines, words).toSet())
        assertEquals(6, slow.size)
    }

    @Test fun theKompaktsOtherLanguagesSwearToo() {
        for (w in listOf("kurwa", "spierdalaj", "wkurwiony", "chuj", "Scheiße", "beschissen", "Arschloch", "putain", "merde",
            "connard", "mierda", "joder", "coño", "cazzo", "incazzato", "vaffanculo", "caralho", "foda", "godverdomme", "klootzak",
            "píča", "kurva", "hovno", "zasraný", "prdel"))
            assertTrue(w, Profanity.isProfane(w))
        assertEquals("Das ist S******, oder?", Profanity.censor("Das ist Scheiße, oder?"))
        assertEquals("To k**** prawda", Profanity.censor("To kurwa prawda"))
    }

    @Test fun everydayWordsStayHeardInEveryLanguage() {
        // Each of these is an ordinary word in one of the Kompakt's nine languages.
        for (w in listOf("fickle", "technique", "Monique", "hoera", "cipolla", "Troia", "porra", "puto", "con", "hostia", "kanker",
            "assess", "Dickens", "Chianti", "Chicago", "cholera", "bordel", "figa", "cabra", "dupla", "kokos", "teef", "Gott", "Dios"))
            assertFalse(w, Profanity.isProfane(w))
    }

    @Test fun godsNameInOtherLanguagesOnlyAsAnExclamation() {
        assertEquals("O mój B***, co to było", Profanity.censor("O mój Boże, co to było", godsName = true))
        assertEquals("Ach du lieber G***!", Profanity.censor("Ach du lieber Gott!", godsName = true))
        assertEquals("Dios es amor", Profanity.censor("Dios es amor", godsName = true))
        assertEquals("Gott ist treu", Profanity.censor("Gott ist treu", godsName = true))
        assertEquals("O mój Boże", Profanity.censor("O mój Boże", godsName = false))
    }
}
