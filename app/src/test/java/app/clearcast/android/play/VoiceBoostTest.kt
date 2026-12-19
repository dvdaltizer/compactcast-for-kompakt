package app.clearcast.android.play

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Voice Boost's arithmetic: quiet voices come up, loud ones don't clip, and silence stays silence. */
class VoiceBoostTest {
    private val rate = 44100

    /** A second of a steady tone at [db] below full volume, through the boost; how loud it comes out (dB), and its peak. */
    private fun through(db: Float): Pair<Double, Float> {
        val curve = BoostCurve(rate)
        val amp = 10.0.pow(db / 20.0)
        var sum = 0.0; var n = 0; var peak = 0f
        for (i in 0 until rate) {
            val x = (amp * sin(2 * PI * 220 * i / rate)).toFloat()
            val y = BoostCurve.limit(x * curve.gain(abs(x)))
            // Measured once it has settled.
            if (i > rate / 2) { sum += y * y; n++; if (abs(y) > peak) peak = abs(y) }
        }
        // A sine's own level is 3 dB under its peak.
        return (20 * log10(sqrt(sum / n)) + 3.01) to peak
    }

    @Test fun aQuietVoiceComesUpByTheWholeMakeUp() {
        val (out, _) = through(-34f)
        assertEquals(-34.0 + BoostCurve.MAKE_UP, out, 1.5)
    }

    @Test fun ordinarySpeechComesUpByAboutSixDecibels() {
        val (out, _) = through(-16f)
        assertTrue("came out at $out", out - (-16.0) in 4.0..9.0)
    }

    @Test fun theLoudestStaysUnderFullVolumeAndIsNoLouderThanItWas() {
        val (out, peak) = through(-0.5f)
        assertTrue("peak $peak", peak <= BoostCurve.CEILING)
        assertTrue("came out at $out", out <= 0.0)
    }

    @Test fun whatWasLouderStaysLouder() {
        val levels = listOf(-40f, -30f, -20f, -10f, -3f).map { through(it).first }
        assertEquals(levels.sorted(), levels)
        // And the gap between a quiet voice and a loud one is narrower than it was: more even.
        assertTrue(levels.last() - levels.first() < 37.0 - 8)
    }

    @Test fun silenceStaysSilenceAndRoomNoiseIsNotRaised() {
        val curve = BoostCurve(rate)
        repeat(rate) { assertEquals(1f, curve.gain(0f), 0f) }
        val (out, _) = through(-66f)
        assertEquals(-66.0, out, 1.0)
    }

    @Test fun nothingEverGoesOverTheCeilingEvenOnASuddenShout() {
        val curve = BoostCurve(rate)
        // Half a second of quiet, so the gain is all the way up, then full volume at once.
        repeat(rate / 2) { curve.gain(0.02f) }
        var worst = 0f
        for (i in 0 until rate / 10) {
            val x = if (i % 2 == 0) 1f else -1f
            val y = BoostCurve.limit(x * curve.gain(1f))
            if (abs(y) > worst) worst = abs(y)
        }
        assertTrue("went to $worst", worst <= BoostCurve.CEILING + 1e-4f)
        assertEquals(0.5f, BoostCurve.limit(0.5f), 0f)
        assertEquals(-0.5f, BoostCurve.limit(-0.5f), 0f)
    }

    /** A tenth of a second of a quiet stereo tone through the player's own step; how loud it is at the end. */
    private fun throughThePlayer(on: Boolean): Double {
        val step = VoiceBoostProcessor()
        step.on = on
        step.configure(androidx.media3.common.audio.AudioProcessor.AudioFormat(rate, 2, androidx.media3.common.C.ENCODING_PCM_16BIT))
        step.flush()
        val frames = rate
        val input = java.nio.ByteBuffer.allocateDirect(frames * 4).order(java.nio.ByteOrder.nativeOrder())
        for (i in 0 until frames) {
            val v = (0.02 * 32767 * sin(2 * PI * 220 * i / rate)).toInt().toShort()
            input.putShort(v); input.putShort(v)
        }
        input.flip()
        step.queueInput(input)
        val out = step.output
        assertEquals(frames * 4, out.remaining())
        var sum = 0.0; var n = 0
        for (i in 0 until frames) {
            val l = out.short / 32768.0; out.short
            if (i > frames / 2) { sum += l * l; n++ }
        }
        return 20 * log10(sqrt(sum / n)) + 3.01
    }

    @Test fun thePlayersStepLeavesSoundAloneWhenOffAndRaisesItWhenOn() {
        val quiet = 20 * log10(0.02)
        assertEquals(quiet, throughThePlayer(on = false), 0.1)
        assertEquals(quiet + BoostCurve.MAKE_UP, throughThePlayer(on = true), 1.5)
    }
}
