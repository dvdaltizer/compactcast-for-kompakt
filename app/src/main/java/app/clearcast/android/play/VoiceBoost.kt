@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package app.clearcast.android.play

import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessorChain
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.exoplayer.audio.DefaultAudioSink
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max

/**
 * Voice Boost (the author, Dec 3: "the mudita speakers are really soft, so a bit of a boost will really help"): a compressor
 * with make-up gain, worked on the sound inside the player, so it's the same on every Kompakt whatever effects the
 * phone has. Quiet voices come up about 13 dB, ordinary speech about 6, and the loudest stays under full volume, so
 * an episode is louder and more even without ever clipping. Silence and room noise aren't raised.
 *
 * This is the arithmetic alone, so it can be tested without a player: give it each moment's loudest sample
 * (0..1 of full volume) and it says what to multiply that moment by.
 */
class BoostCurve(sampleRate: Int) {
    /** How loud it has been just now: rises in about 3 ms, falls in about 120. */
    private var level = 0f
    private val attack = exp(-1.0 / (0.003 * sampleRate)).toFloat()
    private val release = exp(-1.0 / (0.120 * sampleRate)).toFloat()

    fun reset() { level = 0f }

    /** The gain for a moment whose loudest sample is [peak]. */
    fun gain(peak: Float): Float {
        level = if (peak > level) attack * level + (1 - attack) * peak else release * level + (1 - release) * peak
        if (level < 1e-5f) return 1f
        val db = (20.0 / LN10 * ln(level.toDouble())).toFloat()
        // Above the threshold, 3 dB in comes out as 1.
        val squeezed = if (db > THRESHOLD) (db - THRESHOLD) * (1 - 1 / RATIO) else 0f
        // Below the floor it's the room, not a voice: the make-up fades away over 15 dB, so noise isn't raised.
        val lift = when {
            db >= FLOOR -> MAKE_UP
            db <= FLOOR - 15 -> 0f
            else -> MAKE_UP * (db - (FLOOR - 15)) / 15
        }
        return exp((lift - squeezed) * LN10 / 20.0).toFloat()
    }

    companion object {
        private const val LN10 = 2.302585092994046
        const val THRESHOLD = -26f
        const val RATIO = 3f
        const val MAKE_UP = 13f
        const val FLOOR = -48f
        /** Nothing goes out louder than this share of full volume: anything over the knee is bent under it. */
        const val CEILING = 0.94f
        private const val KNEE = 0.8f

        /** A sample after its gain, bent smoothly under the ceiling so it can't clip. */
        fun limit(x: Float): Float {
            val a = abs(x)
            if (a <= KNEE) return x
            val over = (a - KNEE) / (CEILING - KNEE)
            val bent = KNEE + (CEILING - KNEE) * (over / (1 + over))
            return if (x < 0) -bent else bent
        }
    }
}

/** The boost as a step in the player's sound. Off, sound passes through untouched. */
class VoiceBoostProcessor : BaseAudioProcessor() {
    @Volatile var on = false
    private var curve: BoostCurve? = null
    private var channels = 2
    private var wasOn = false

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        // Podcasts decode to 16-bit sound. Anything else is left alone.
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) return AudioProcessor.AudioFormat.NOT_SET
        channels = max(1, inputAudioFormat.channelCount)
        curve = BoostCurve(inputAudioFormat.sampleRate)
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        val out = replaceOutputBuffer(size)
        val c = curve
        val boosting = on && c != null
        if (boosting && !wasOn) c!!.reset()
        wasOn = boosting
        if (!boosting) {
            out.put(inputBuffer)
        } else {
            val frame = FloatArray(channels)
            while (inputBuffer.remaining() >= channels * 2) {
                var peak = 0f
                for (k in 0 until channels) {
                    val v = inputBuffer.short / 32768f
                    frame[k] = v
                    if (abs(v) > peak) peak = abs(v)
                }
                val g = c!!.gain(peak)
                for (k in 0 until channels) out.putShort((BoostCurve.limit(frame[k] * g) * 32767f).toInt().toShort())
            }
            // A stray byte at the end of a buffer (there shouldn't be one) goes through as it is.
            while (inputBuffer.hasRemaining()) out.put(inputBuffer.get())
        }
        out.flip()
    }

    override fun onFlush() { curve?.reset() }
    override fun onReset() { curve = null }
}

/**
 * The player's usual steps (Smart Speed's shorter silences, then speed), with the boost last: silences are found in
 * the sound as it was recorded, and it's what is finally heard that is made louder.
 */
class BoostChain(boost: AudioProcessor) : AudioProcessorChain {
    private val usual = DefaultAudioSink.DefaultAudioProcessorChain()
    private val all: Array<AudioProcessor> = arrayOf(*usual.audioProcessors, boost)
    override fun getAudioProcessors(): Array<AudioProcessor> = all
    override fun applyPlaybackParameters(playbackParameters: PlaybackParameters): PlaybackParameters = usual.applyPlaybackParameters(playbackParameters)
    override fun applySkipSilenceEnabled(skipSilenceEnabled: Boolean): Boolean = usual.applySkipSilenceEnabled(skipSilenceEnabled)
    override fun getMediaDuration(playoutDuration: Long): Long = usual.getMediaDuration(playoutDuration)
    override fun getSkippedOutputFrameCount(): Long = usual.skippedOutputFrameCount
}
