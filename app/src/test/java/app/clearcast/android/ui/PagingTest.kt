package app.clearcast.android.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class PagingTest {
    private fun rows(vararg heights: Int): List<Pair<Int, Int>> {
        var top = 0
        return heights.map { h -> (top to h).also { top += h } }
    }

    @Test fun eachPageStartsOnTheRowThePageBeforeCutOff() {
        // Ten 100 px rows on a 350 px screen: three whole rows a page, the fourth starts the next.
        assertArrayEquals(intArrayOf(0, 300, 600, 900), pageStarts(rows(*IntArray(10) { 100 }), 350))
    }

    @Test fun aHeadingNeverEndsAPage() {
        // Rows of 100 with a 40 px heading over the fourth: it doesn't fit under the third, so the heading goes to the
        // next page with it (the author, Nov 24: whole rows only, a heading travels with its first row).
        assertArrayEquals(intArrayOf(0, 200), pageStarts(rows(100, 100, 40, 100, 100), 300, headings = setOf(200)))
        // Without the heading rule, the page would start on the row and leave the heading behind.
        assertArrayEquals(intArrayOf(0, 240), pageStarts(rows(100, 100, 40, 100, 100), 300))
    }

    @Test fun aListThatFitsIsOnePage() {
        assertArrayEquals(intArrayOf(0), pageStarts(rows(100, 100, 100), 350))
    }

    @Test fun aRowTallerThanTheScreenGoesNineTenthsOfAPageAtATimeToItsEnd() {
        assertArrayEquals(intArrayOf(0, 90, 180, 200), pageStarts(rows(300), 100))
    }

    @Test fun theThumbIsOnePageLongAndEndsAtTheBottom() {
        val starts = intArrayOf(0, 300, 600, 900)
        assertEquals(0f to 0.25f, pagePlace(starts, 0))
        assertEquals(0.25f to 0.25f, pagePlace(starts, 300))
        assertEquals(0.75f to 0.25f, pagePlace(starts, 900))
        // Halfway between two page starts (going back lined up on a row): halfway between their places.
        assertEquals(0.125f, pagePlace(starts, 150).first, 0.001f)
    }

    @Test fun twoPagesIsHalfTheBar() {
        assertEquals(0.5f, pagePlace(pageStarts(rows(*IntArray(6) { 100 }), 350), 0).second)
    }

    /** Where [Bar] draws the thumb for the page starting at [at]: its top and height on a [track] that tall. */
    private fun drawnThumb(starts: IntArray, at: Int, track: Float, least: Float = 20f): Pair<Float, Float> {
        val (start, span) = pagePlace(starts, at)
        val h = thumbHeight(track, span, least)
        val top = if (span >= 1f) 0f else (start / (1f - span)).coerceIn(0f, 1f) * (track - h)
        return top to h
    }

    @Test fun aTapOnTheThumbIsThePageItIsOn() {
        // An InkApps review (Dec 4): tap the bar to go somewhere instead of pressing the arrow again and again.
        val starts = pageStarts(rows(*IntArray(40) { 100 }), 350) // 14 pages
        val track = 500f
        for ((i, at) in starts.withIndex()) {
            val (top, h) = drawnThumb(starts, at, track)
            assertEquals("middle of page ${i + 1}'s thumb", i, pageAt(top + h / 2, track, h, starts.size))
            assertEquals("just inside its top", i, pageAt(top + 1, track, h, starts.size))
            assertEquals("just inside its foot", i, pageAt(top + h - 1, track, h, starts.size))
        }
    }

    @Test fun theTopOfTheTrackIsTheFirstPageAndTheFootTheLast() {
        val h = thumbHeight(400f, 0.1f, 20f)
        assertEquals(0, pageAt(0f, 400f, h, 10))
        assertEquals(9, pageAt(400f, 400f, h, 10))
        // On the space between the arrow and the track, or past it: the nearest end.
        assertEquals(0, pageAt(-8f, 400f, h, 10))
        assertEquals(9, pageAt(410f, 400f, h, 10))
    }

    @Test fun everyPageCanBeReachedWhenTheThumbIsAtItsShortest() {
        // 200 pages: the thumb is 20 px, not a two-hundredth of the track, and every page still has its place.
        val track = 400f
        val h = thumbHeight(track, 1f / 200, 20f)
        assertEquals(20f, h)
        val reached = (0..400).map { pageAt(it.toFloat(), track, h, 200) }.toSet()
        assertEquals(200, reached.size)
        assertEquals(100, pageAt(track / 2, track, h, 200))
    }

    @Test fun oneOrNoPageIsAlwaysTheFirst() {
        assertEquals(0, pageAt(300f, 400f, 400f, 1))
        assertEquals(0, pageAt(300f, 400f, 20f, 0))
    }

    private fun page(vararg heights: Int) = rows(*heights).map { (t, h) -> PageRow(t, h, false) }

    @Test fun aPagesWhiteSpaceIsSharedBetweenItsRows() {
        // Three 100 px rows on a 360 px page: 60 px over, 20 for each, half above a row and half below.
        val gap = pageGap(360, 300, 3, 32)
        assertEquals(20, gap)
        val fit = pageFit(page(100, 100, 100, 100), 0, 300, 360, gap)
        assertEquals(listOf(10, 30, 50, 0), fit.shifts)
        assertEquals(300, fit.hidden)
        assertEquals(-1, fit.clip)
        // The last row ends as far from the foot of the page as the first is from its top.
        assertEquals(350, fit.foot)
        // Never so much that a page of two tall rows falls apart, and never less than none.
        assertEquals(32, pageGap(600, 300, 2, 32))
        assertEquals(0, pageGap(300, 301, 3, 32))
        assertEquals(0, pageGap(300, 0, 0, 32))
    }

    @Test fun aHeadingStaysWithTheRowUnderIt() {
        val list = listOf(PageRow(0, 40, true), PageRow(40, 100, false), PageRow(140, 100, false), PageRow(240, 100, false))
        assertEquals(2, pageRows(list, 0, 240))
        assertEquals(listOf(5, 5, 15, 0), pageFit(list, 0, 240, 260, 10).shifts)
    }

    @Test fun textTurnsThePageBetweenLinesButNeverLeavesOneAlone() {
        // Six 30 px lines in a 190 px row (5 above, 5 below): breaks after lines 2, 3 and 4.
        val ends = IntArray(6) { 5 + 30 * (it + 1) }
        assertEquals(listOf(100 to 65, 165 to 30, 195 to 30, 225 to 65), textPieces(100, 190, ends))
        // Three lines or fewer keep together, and so does a row of no text.
        assertEquals(listOf(0 to 100), textPieces(0, 100, IntArray(3) { 30 * (it + 1) }))
        assertEquals(listOf(0 to 100), textPieces(0, 100, IntArray(0)))
        // A page that ends in the text shows the lines that fit, then starts the next with the line after.
        val units = listOf(0 to 100) + textPieces(100, 190, ends)
        assertArrayEquals(intArrayOf(0, 195), pageStarts(units, 200))
        val text = listOf(PageRow(0, 100, false), PageRow(100, 190, false))
        assertEquals(199, pageFit(text, 0, 195, 200, 4).clip.let { it - 2 })
        // The rest of it starts at the top of its page, not moved down: the line before would show.
        assertEquals(0, pageFit(text, 195, null, 200, 4).shifts[1])
    }
}
