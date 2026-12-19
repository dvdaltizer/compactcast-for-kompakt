package app.clearcast.android.edit

import app.clearcast.android.model.Line
import app.clearcast.android.model.Segment
import org.junit.Assert.assertEquals
import org.junit.Test

class SponsorLinesTest {
    @Test fun anAdEndsWhereTheLineAfterItsLastSponsorLineStarts() {
        val lines = listOf(
            Line(100.0, 110.0, "This episode is brought to you by NetSuite."),
            Line(110.0, 113.0, "Go to netsuite.com slash podcast."),
            Line(113.8, 120.0, "Now, back to the show."),
        )
        val ad = Segment("a", 100.0, 110.0, "ad", "NetSuite ad")
        // Not 113.0 (the sponsor line's own end), which the edge snapping pulled back to 110 and the line played.
        assertEquals(113.8, AIEditor.extendOverSponsorLines(listOf(ad), lines).single().end, 1e-9)
    }
}
