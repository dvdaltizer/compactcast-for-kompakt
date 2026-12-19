package app.clearcast.android.edit

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import app.clearcast.android.R
import app.clearcast.android.Words
import app.clearcast.android.feeds.StoppedException
import app.clearcast.android.model.Line
import app.clearcast.android.model.Span
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.StorageService
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min

/**
 * One decoding pass over an episode: the audio is decoded once, converted to
 * 16 kHz mono, and fed both to Vosk (offline speech-to-text) and to a pause
 * detector (for Smart Speed and for placing cuts between sentences).
 */
object AudioPass {
    class Result(val duration: Double, val transcript: List<Line>, val silences: List<Span>)

    private const val RATE = 16_000
    private var model: Model? = null
    private var modelFast: Boolean? = null

    /** Decoder settings: the model's own, or Turbo's narrower search (faster, a little less accurate). */
    private fun conf(fast: Boolean) = buildString {
        appendLine("--min-active=200")
        appendLine(if (fast) "--max-active=1500" else "--max-active=3000")
        appendLine(if (fast) "--beam=7.5" else "--beam=10.0")
        appendLine(if (fast) "--lattice-beam=1.5" else "--lattice-beam=2.0")
        appendLine("--acoustic-scale=1.0")
        appendLine("--frame-subsampling-factor=3")
        appendLine("--endpoint.silence-phones=1:2:3:4:5:6:7:8:9:10")
        appendLine("--endpoint.rule2.min-trailing-silence=0.5")
        appendLine("--endpoint.rule3.min-trailing-silence=0.75")
        appendLine("--endpoint.rule4.min-trailing-silence=1.0")
    }

    /** Copies the bundled speech model out of the APK once, then loads it with the chosen settings. */
    suspend fun loadModel(context: Context, fast: Boolean): Model {
        model?.let { if (modelFast == fast) return it }
        LibVosk.setLogLevel(LogLevel.WARNINGS)
        val unpacked = suspendCancellableCoroutine<Model> { cont ->
            StorageService.unpack(context, "model-en-us", "model",
                { m -> cont.resume(m) },
                { e -> cont.resumeWithException(IOException(Words.of(R.string.work_error_speech_model, e.message))) })
        }
        unpacked.close()
        model?.close()
        // Vosk unpacks into model/model-en-us; older versions put it straight in model.
        val root = File(context.getExternalFilesDir(null), "model")
        val dir = File(root, "model-en-us").takeIf { File(it, "conf").isDirectory } ?: root
        File(dir, "conf/model.conf").writeText(conf(fast))
        val m = Model(dir.absolutePath)
        model = m
        modelFast = fast
        return m
    }

    // Transcription threads, so their priority can follow the screen (Turbo).
    private val workerTids = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()
    @Volatile private var workerPriority = android.os.Process.THREAD_PRIORITY_DEFAULT

    /** Applies a priority to the running transcription threads right away. */
    fun setPriority(priority: Int) {
        workerPriority = priority
        for (tid in workerTids) runCatching { android.os.Process.setThreadPriority(tid, priority) }
    }

    /** One stretch of the episode, decoded and recognized on its own thread. */
    private class Part(val offset: Double, val lines: List<Line>, val windows: FloatArray)

    /**
     * Splits longer episodes into three stretches and transcribes them at
     * the same time on separate cores (Vosk uses one core per recognizer),
     * then joins the results in time order.
     */
    fun run(file: File, model: Model?, isStopped: () -> Boolean, progress: (Double) -> Unit): Result {
        val probe = MediaExtractor()
        probe.setDataSource(file.path)
        val track = (0 until probe.trackCount).firstOrNull {
            probe.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: run { probe.release(); throw IOException(Words.of(R.string.work_error_no_audio)) }
        val fmt = probe.getTrackFormat(track)
        val durationUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
        probe.release()

        val k = if (model != null && durationUs > 8 * 60_000_000L) 3 else 1
        val done = DoubleArray(k)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(k)
        val parts: List<Part>
        try {
            val futures = (0 until k).map { i ->
                val startUs = if (k == 1) 0L else durationUs * i / k
                val endUs = if (i == k - 1) Long.MAX_VALUE else durationUs * (i + 1) / k
                pool.submit<Part> {
                    val tid = android.os.Process.myTid()
                    workerTids += tid
                    runCatching { android.os.Process.setThreadPriority(workerPriority) }
                    try { decodePart(file, track, startUs, endUs, model, isStopped) { p ->
                        synchronized(done) {
                            done[i] = p
                            progress(done.average())
                        }
                    } } finally {
                        workerTids -= tid
                    }
                }
            }
            parts = futures.map {
                try { it.get() } catch (e: java.util.concurrent.ExecutionException) { throw e.cause ?: e }
            }
        } finally {
            pool.shutdownNow()
        }

        // Pause threshold from the whole episode, then pauses per stretch.
        val all = FloatArray(parts.sumOf { it.windows.size }).also { arr ->
            var o = 0
            for (p in parts) { p.windows.copyInto(arr, o); o += p.windows.size }
        }
        val threshold = threshold(all)
        val silences = parts.flatMap { silences(it.windows, it.offset, threshold) }
        val lines = parts.flatMap { it.lines }.sortedBy { it.start }
        val duration = if (durationUs > 0) durationUs / 1e6 else all.size * 0.02
        return Result(duration, lines, silences)
    }

    private fun decodePart(
        file: File, track: Int, startUs: Long, endUs: Long, model: Model?,
        isStopped: () -> Boolean, progress: (Double) -> Unit,
    ): Part {
        val extractor = MediaExtractor()
        extractor.setDataSource(file.path)
        extractor.selectTrack(track)
        val format = extractor.getTrackFormat(track)
        if (startUs > 0) extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(format, null, null, 0)
        codec.start()

        val recognizer = model?.let { Recognizer(it, RATE.toFloat()).apply { setWords(true) } }
        val lines = mutableListOf<Line>()
        val windows = ArrayList<Float>(4096)
        val win = RATE / 50 // 20 ms
        var acc = 0.0
        var accN = 0
        var offset = -1.0 // seconds at this stretch's first decoded sample

        var srcRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var floatPcm = false
        var pos = 0.0 // resampler position in source samples
        var prev = 0f
        val out16 = ShortArray(8192)
        var outN = 0

        fun flushToRecognizer() {
            if (outN == 0) return
            if (recognizer != null && recognizer.acceptWaveForm(out16, outN)) lines += words(recognizer.result, offset)
            outN = 0
        }

        fun push(sample: Float) {
            // Pause detector on 20 ms windows of the 16 kHz signal.
            acc += sample * sample
            accN++
            if (accN == win) {
                windows += (10 * log10(max(acc / win, 1e-12))).toFloat()
                acc = 0.0
                accN = 0
            }
            out16[outN++] = (sample.coerceIn(-1f, 1f) * 32767).toInt().toShort()
            if (outN == out16.size) flushToRecognizer()
        }

        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        var lastProgress = 0L
        // The last stretch runs to the end: its length from the file's, so its progress moves (it sat at 0%, or near
        // 66% over three stretches, review 8.14).
        val durationUs = runCatching { extractor.getTrackFormat(track).getLong(MediaFormat.KEY_DURATION) }.getOrDefault(0L)
        val span = (if (endUs == Long.MAX_VALUE) maxOf(0L, durationUs - startUs) else endUs - startUs)
        try {
            while (!outputDone) {
                if (isStopped()) throw StoppedException()
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val buf = codec.getInputBuffer(i)!!
                        val n = extractor.readSampleData(buf, 0)
                        if (n < 0 || extractor.sampleTime >= endUs) {
                            codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = codec.outputFormat
                        srcRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        floatPcm = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            f.getInteger(MediaFormat.KEY_PCM_ENCODING) == android.media.AudioFormat.ENCODING_PCM_FLOAT
                    }
                    o >= 0 -> {
                        val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        // Skip what the seek landed on before this stretch starts.
                        if (info.size > 0 && info.presentationTimeUs >= startUs - 30_000) {
                            if (offset < 0) offset = info.presentationTimeUs / 1e6
                            val buf = codec.getOutputBuffer(o)!!
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            val ordered = buf.order(java.nio.ByteOrder.nativeOrder())
                            val shorts = if (floatPcm) null else ordered.asShortBuffer()
                            val floats = if (floatPcm) ordered.asFloatBuffer() else null
                            val frames = (shorts?.remaining() ?: floats!!.remaining()) / channels
                            val step = srcRate.toDouble() / RATE
                            for (fIdx in 0 until frames) {
                                var sum = 0f
                                for (c in 0 until channels) {
                                    sum += if (shorts != null) shorts.get(fIdx * channels + c) / 32768f else floats!!.get(fIdx * channels + c)
                                }
                                val s = sum / channels
                                // Linear resampling to 16 kHz.
                                while (pos < 1.0) {
                                    push(prev + (s - prev) * pos.toFloat())
                                    pos += step
                                }
                                pos -= 1.0
                                prev = s
                            }
                            if (span > 0 && info.presentationTimeUs - lastProgress > 2_000_000) {
                                lastProgress = info.presentationTimeUs
                                progress(min(1.0, (info.presentationTimeUs - startUs).toDouble() / span))
                            }
                        }
                        codec.releaseOutputBuffer(o, false)
                        if (eos) outputDone = true
                    }
                }
            }
            flushToRecognizer()
            recognizer?.let { lines += words(it.finalResult, offset) }
            progress(1.0)
        } finally {
            runCatching { codec.stop() }
            codec.release()
            extractor.release()
            recognizer?.close()
        }
        return Part(maxOf(0.0, offset), lines, windows.toFloatArray())
    }

    /** Turns a Vosk result into lines of at most ~20 words or 10 seconds. */
    private fun words(json: String, offset: Double): List<Line> {
        val base = maxOf(0.0, offset)
        val words = runCatching { Json.parseToJsonElement(json).jsonObject["result"]?.jsonArray }.getOrNull() ?: return emptyList()
        val out = mutableListOf<Line>()
        var start = -1.0
        var end = 0.0
        val sb = StringBuilder()
        var count = 0
        for (w in words) {
            val o = w.jsonObject
            val ws = o["start"]?.jsonPrimitive?.doubleOrNull ?: continue
            val we = o["end"]?.jsonPrimitive?.doubleOrNull ?: ws
            val word = o["word"]?.jsonPrimitive?.content ?: continue
            if (start >= 0 && (count >= 20 || ws - start > 10)) {
                out += Line(base + start, base + end, sb.toString())
                sb.clear(); count = 0; start = -1.0
            }
            if (start < 0) start = ws
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append(word)
            end = we
            count++
        }
        if (start >= 0) out += Line(base + start, base + end, sb.toString())
        return out
    }

    /** The pause threshold, relative to the file's own noise floor (same rule as the Mac app). */
    fun threshold(db: FloatArray): Float {
        if (db.size < 50) return -60f
        val sorted = db.sortedArray()
        return min(-35f, max(-60f, sorted[sorted.size / 10] + 12))
    }

    /** Pauses of at least [minimum] seconds, with times shifted by [offset]. */
    fun silences(db: FloatArray, offset: Double, threshold: Float, minimum: Double = 0.3): List<Span> {
        val minWindows = (minimum / 0.02).toInt()
        val out = mutableListOf<Span>()
        var runStart = -1
        for ((i, v) in db.withIndex()) {
            if (v < threshold) {
                if (runStart < 0) runStart = i
            } else if (runStart >= 0) {
                if (i - runStart >= minWindows) out += Span(offset + runStart * 0.02, offset + i * 0.02)
                runStart = -1
            }
        }
        if (runStart >= 0 && db.size - runStart >= minWindows) out += Span(offset + runStart * 0.02, offset + db.size * 0.02)
        return out
    }
}
