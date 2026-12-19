package app.clearcast.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Corrections teach a show's next edits, but hearing one ad never teaches it to keep ads. */
class LessonsTest {
    // the author's old lesson, saved before lessons kept the cut's kind: every edit after it kept all the ads.
    private val keptAd = Lesson("keptCut", "This episode is brought to you by Visible.", "Visible DraftKings Squarespace ads", "#2570")
    private val keptIntro = Lesson("keptCut", "Welcome back to the show", "Intro", "A")

    @Test fun aKeptAdIsNoLesson() {
        assertTrue(keptAd.isKeptAd)
        assertEquals("", Lesson.prompt(listOf(keptAd)))
        assertTrue(Lesson("keptCut", "x", "Opening", cutKind = "ad").isKeptAd)
        assertFalse(Lesson("keptCut", "x", "Sponsor-free bonus", cutKind = "intro").isKeptAd)
    }

    @Test fun otherLessonsStillTeach() {
        val prompt = Lesson.prompt(listOf(keptAd, keptIntro, Lesson("skippedChapter", "Listener mail")))
        assertFalse(keptIntro.isKeptAd)
        assertTrue("Welcome back" in prompt && "Listener mail" in prompt && "Visible" !in prompt)
        assertTrue("still cut every paid ad" in prompt)
    }
}
