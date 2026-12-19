package app.clearcast.android.ui

import app.clearcast.android.model.Chapter
import app.clearcast.android.play.Skip
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The transcript's reading mode: paragraphs, the sentences marked in them, and where pages end. */
class ReadingPagesTest {
    private fun said(start: Double, text: String, name: String? = null, end: Double = start + 5) = Block.Said(start, end, text, stamp = false, music = false, name = name)
    private fun read(vararg blocks: Block) = paragraphs(blocks.toList(), emptyList(), { it.replace("darn", "d**n") }, { it.label })

    @Test fun passagesRunOnUntilSomeoneElseSpeaks() {
        val p = read(said(0.0, "Hello and welcome", "Ana"), said(5.0, "to the show."), said(10.0, "Thanks for having me.", "Ben"))
        assertEquals(listOf("Hello and welcome to the show.", "Thanks for having me."), p.map { it.text })
        assertEquals(listOf("Ana", "Ben"), p.map { it.name })
        assertEquals(10.0, p[1].start, 0.0)
    }

    @Test fun aLongTalkIsBrokenAtTheEndOfASentence() {
        val half = "word ".repeat(40).trim()
        val p = read(said(0.0, half), said(5.0, "$half and"), said(10.0, "then it ended."), said(15.0, "Next."))
        assertEquals(2, p.size)
        assertTrue(p[0].text.endsWith("then it ended."))
        assertEquals("Next.", p[1].text)
    }

    @Test fun wordsWithNoFullStopsAreStillBroken() {
        val p = read(*Array(40) { said(it * 5.0, "word ".repeat(20).trim()) })
        assertTrue(p.size > 3)
        assertTrue(p.all { it.text.length < 900 })
    }

    @Test fun musicAndCutsStandAlone() {
        val ad = Skip("a", 10.0, 70.0, "Sponsor", "ad")
        val p = read(said(0.0, "Back after this."), Block.Cut(ad, "Buy it"), Block.Music(70.5), said(80.0, "We're back."))
        assertEquals(listOf("Back after this.", "Sponsor", "♪", "We're back."), p.map { it.text })
        // The audio jumps over the cut, so a page that starts with it turns as what follows is said.
        assertEquals(70.0, p[1].timeAt(0), 0.0)
        assertTrue(p[1].sentences.isEmpty() && p[2].sentences.isEmpty())
    }

    @Test fun aChaptersTitleGoesOverItsFirstWords() {
        val ch = listOf(Chapter(0.0, "Opening"), Chapter(5.4, "The hive"), Chapter(20.0, "Skipped"), Chapter(29.0, "After"))
        val ad = Skip("a", 20.0, 30.0, "Sponsor", "ad")
        val p = paragraphs(listOf(said(0.0, "Hello.", "Ana"), said(5.0, "It was empty."), Block.Cut(ad, "Buy"), said(30.0, "Back.")), ch, { it }, { it.label })
        assertEquals(listOf("Opening", "Hello.", "The hive", "It was empty.", "Sponsor", "After", "Back."), p.map { it.text })
        assertEquals(listOf(true, false, true, false, false, true, false), p.map { it.heading })
        assertEquals("Ana", p[1].name)
        // The page turns with the chapter's first words, not after them.
        assertEquals(5.0, p[2].timeAt(0), 0.0)
    }

    @Test fun aChapterWaitsForTheSentenceToEnd() {
        val p = paragraphs(listOf(said(0.0, "It took them"), said(5.0, "an hour."), said(10.0, "Now, questions.")), listOf(Chapter(5.0, "Questions")), { it }, { it.label })
        assertEquals(listOf("It took them an hour.", "Questions", "Now, questions."), p.map { it.text })
        assertEquals(10.0, p[1].start, 0.0)
    }

    @Test fun eachPassageIsCensored() = assertEquals("Well d**n it all.", read(said(0.0, "Well darn"), said(5.0, "it all.")).single().text)

    @Test fun aWordsTimeIsItsPlaceInItsPassage() {
        val p = read(said(0.0, "abcde", end = 10.0), said(20.0, "fghij", end = 30.0)).single()
        assertEquals(0.0, p.timeAt(0), 0.0)
        assertEquals(4.0, p.timeAt(2), 0.001)
        assertEquals(20.0, p.timeAt(6), 0.0)
        assertTrue((0..p.text.length).map { p.timeAt(it) }.zipWithNext().all { (a, b) -> b >= a })
    }

    @Test fun theMarkCoversWholeSentences() {
        val p = read(said(0.0, "It began"), said(5.0, "long ago."), said(10.0, "“Who knew?”"), said(15.0, "Nobody")).single()
        assertEquals(listOf("It began long ago.", "“Who knew?”", "Nobody"), p.sentences.map { p.text.substring(it.from, it.to) })
        assertEquals(listOf(0.0, 10.0, 15.0), p.sentences.map { it.start })
    }

    @Test fun aSentenceIsFoundInsideAPassage() {
        val p = read(said(0.0, "He left. She stayed", end = 10.0), said(10.0, "for tea.", end = 14.0)).single()
        assertEquals(listOf("He left.", "She stayed for tea."), p.sentences.map { p.text.substring(it.from, it.to) })
        assertEquals(p.sentences[0].end, p.sentences[1].start, 0.6)
        assertEquals(14.0, p.sentences[1].end, 0.001)
    }

    @Test fun shortenedWordsDontEndASentence() {
        val p = read(said(0.0, "Dr. Wren met J. Otis at 5 p.m. sharp. Then they ate.")).single()
        assertEquals(listOf("Dr. Wren met J. Otis at 5 p.m. sharp.", "Then they ate."), p.sentences.map { p.text.substring(it.from, it.to) })
    }

    @Test fun wordsWithNoFullStopsAreMarkedAPassageOrMoreAtATime() {
        val p = read(*Array(6) { said(it * 8.0, "and then we went", end = it * 8.0 + 7) })
        assertTrue(p.single().sentences.size in 2..3)
        assertTrue(p.single().sentences.zipWithNext().all { (a, b) -> b.from == a.to + 1 })
    }

    @Test fun neighboursAreKeptTogether() = assertEquals(listOf(2..4, 7..7, 9..10), runsOf(setOf(9, 4, 2, 7, 3, 10)))

    private fun cut(n: Int, room: Float, keep: Set<Int> = emptySet(), gaps: Set<Int> = emptySet()) =
        cutPages(FloatArray(n) { 10f }, FloatArray(n) { if (it in gaps) 5f else 0f }, BooleanArray(n) { it in keep }, room)

    @Test fun aPageHoldsWhatFits() = assertArrayEquals(intArrayOf(0, 3, 6), cut(8, 35f))
    @Test fun theGapOverAPagesFirstLineIsntCounted() = assertArrayEquals(intArrayOf(0, 3), cut(6, 30f, gaps = setOf(3)))
    @Test fun aGapOnThePageIs() = assertArrayEquals(intArrayOf(0, 2, 5), cut(6, 30f, gaps = setOf(1)))
    @Test fun aNameGoesOnWithItsWords() = assertArrayEquals(intArrayOf(0, 2, 5), cut(6, 30f, keep = setOf(2)))
    @Test fun linesThatCantAllStayTogetherAreStillCut() = assertArrayEquals(intArrayOf(0, 3), cut(6, 30f, keep = (0..5).toSet()))
    @Test fun nothingToCut() = assertArrayEquals(intArrayOf(), cut(0, 30f))
}
