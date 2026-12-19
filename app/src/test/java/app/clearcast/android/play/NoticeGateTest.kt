package app.clearcast.android.play

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What's in it: a 5 s countdown from when the card shows, played once, and Cancel ends it for good. */
class NoticeGateTest {
    @Test fun playsOnceAfterFiveSecondsWhileOnScreen() {
        val g = NoticeGate()
        val t = g.offer("ep")
        assertTrue(g.begin(t.id, 1_000))
        assertEquals(5, g.remaining(t.id, 1_000))
        assertEquals(1, g.remaining(t.id, 5_500))
        assertFalse(g.consume(t.id, "ep", 5_999, resumed = true, manual = false)) // not yet
        assertFalse(g.consume(t.id, "ep", 6_000, resumed = false, manual = false)) // not while off screen
        assertTrue(g.consume(t.id, "ep", 6_000, resumed = true, manual = false))
        assertFalse(g.consume(t.id, "ep", 7_000, resumed = true, manual = false)) // only once
    }

    @Test fun playNowSkipsTheWaitAndCancelEndsIt() {
        val g = NoticeGate()
        val t = g.offer("ep")
        g.begin(t.id, 0)
        assertTrue(g.consume(t.id, "ep", 100, resumed = true, manual = true))
        val u = g.offer("ep")
        g.begin(u.id, 0)
        g.cancel(u.id)
        assertNull(g.current)
        assertFalse(g.consume(u.id, "ep", 9_000, resumed = true, manual = false))
    }

    @Test fun aNewerCardReplacesTheOld() {
        val g = NoticeGate()
        val old = g.offer("a")
        val new = g.offer("b")
        assertFalse(g.begin(old.id, 0))
        assertTrue(g.begin(new.id, 0))
    }
}
