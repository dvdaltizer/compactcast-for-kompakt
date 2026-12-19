package app.clearcast.android.play

import org.junit.Assert.assertEquals
import org.junit.Test

/** Skip back and ahead count only time that isn't cut (review 3.2). */
class SkipTargetTest {
    private fun target(cuts: List<Pair<Double, Double>>, from: Double, s: Double) = PlayerHub.skipTarget(cuts, from, s)

    @Test fun nestedCutsCountAsOne() {
        // An unticked chapter (100–600) with an ad inside it (200–260): skipping back from just after it used to land
        // inside the chapter and bounce forward to 600 every time.
        val cuts = listOf(100.0 to 600.0, 200.0 to 260.0)
        assertEquals(87.0, target(cuts, 602.0, -15.0), 1e-9)
        assertEquals(listOf(100.0 to 600.0), PlayerHub.mergeCuts(cuts))
    }

    @Test fun overlappingAndTouchingCutsJoin() {
        assertEquals(listOf(10.0 to 40.0, 50.0 to 60.0), PlayerHub.mergeCuts(listOf(30.0 to 40.0, 10.0 to 20.0, 20.0 to 35.0, 50.0 to 60.0)))
    }

    @Test fun aheadStepsOverCuts() {
        val cuts = listOf(110.0 to 170.0)
        // 10 s to the cut, then 20 more after it.
        assertEquals(190.0, target(cuts, 100.0, 30.0), 1e-9)
        assertEquals(130.0, target(emptyList(), 100.0, 30.0), 1e-9)
    }

    @Test fun backStepsOverCuts() {
        val cuts = listOf(110.0 to 170.0)
        assertEquals(95.0, target(cuts, 180.0, -25.0), 1e-9)
        assertEquals(175.0, target(cuts, 190.0, -15.0), 1e-9)
    }
}
