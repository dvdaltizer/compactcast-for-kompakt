package app.clearcast.android.edit

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import app.clearcast.android.R
import app.clearcast.android.Words
import app.clearcast.android.feeds.StoppedException
import app.clearcast.android.feeds.WaitForWifi
import app.clearcast.android.model.Line
import app.clearcast.android.model.Span
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.log10
import kotlin.math.max

/**
 * Cloud transcription with Groq's free Whisper. The phone first shrinks the
 * episode into ~15-minute pieces of 16 kHz mono AAC (Groq's free plan takes
 * files up to 25 MB), finding pauses in the same pass, then uploads them.
 */
object CloudTranscribe {
    class Chunk(val file: File, val offset: Double)
    class Prepared(val duration: Double, val chunks: List<Chunk>, val silences: List<Span>)
    /**
     * One piece's lines, and where it swears and takes God's name in vain (from the word timings, for Clean
     * listening; null when Groq gave none).
     */
    class Heard(val lines: List<Line>, val explicit: List<Span>?, val pauses: List<Span> = emptyList(), val vain: List<Span>? = null, val wordTimings: List<app.clearcast.android.model.TimedWord>? = null)
    /** An MP3 cut into pieces, and its length from counting frames. */
    class Sliced(val chunks: List<Chunk>, val duration: Double)

    /**
     * Pauses from when words start and end: any gap of 0.3 s or more between
     * one word and the next (or between lines, without word timings). Instant,
     * and as good as measuring the audio for placing cuts.
     */
    fun pauses(heard: List<Heard>, words: List<Span>): List<Span> {
        val spans = words.ifEmpty { heard.flatMap { h -> h.lines.map { Span(it.start, it.end) } } }.sortedBy { it.start }
        val out = mutableListOf<Span>()
        for (k in 1 until spans.size) {
            val gap = spans[k].start - spans[k - 1].end
            if (gap >= 0.3) out += Span(spans[k - 1].end, spans[k].start)
        }
        return out
    }

    private const val RATE = 16_000
    /** About ten minutes per request: a long piece can take Groq longer than its front door waits (error 524). */
    private const val CHUNK_SECONDS = 10 * 60

    // region Preparing the audio

    /**
     * MP3s are cut at frame boundaries into pieces of about ten minutes:
     * instant, nothing decoded or re-encoded, and each piece's start time
     * comes from counting frames, so it's exact. Null when the file isn't an
     * MP3 this can read (then [prepare] re-encodes it).
     */
    fun sliceMp3(file: File, outDir: File, seconds: Double = CHUNK_SECONDS.toDouble(), prefix: String = "piece-", fresh: Boolean = true): Sliced? {
        // Mapped rather than read in, so even a very long episode doesn't need its size in memory.
        val bytes = runCatching {
            java.io.RandomAccessFile(file, "r").use { it.channel.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, 0, it.length()) }
        }.getOrNull() ?: return null
        val frames = mp3Frames(bytes)
        if (frames.size < 100) return null
        if (fresh) outDir.deleteRecursively()
        outDir.mkdirs()
        val chunks = mutableListOf<Chunk>()
        var start = frames[0].offset
        var startTime = 0.0
        var time = 0.0
        var end = start
        fun close() {
            if (end <= start) return
            val f = File(outDir, "$prefix${chunks.size}.mp3")
            val part = bytes.duplicate().apply { position(start); limit(end) }
            java.io.FileOutputStream(f).channel.use { ch -> while (part.hasRemaining()) ch.write(part) }
            chunks += Chunk(f, startTime)
        }
        for (fr in frames) {
            if (fr.offset + fr.length - start > 20_000_000 || time - startTime >= seconds) {
                close()
                start = fr.offset
                startTime = time
            }
            end = fr.offset + fr.length
            time += fr.seconds
        }
        close()
        return Sliced(chunks, time)
    }

    /** Cuts an MP3 piece in two halves (with their times in the episode), for a piece Groq keeps timing out on. Null when it isn't an MP3 or is already short. */
    private fun halve(chunk: Chunk): List<Chunk>? {
        if (chunk.file.extension != "mp3") return null
        val bytes = runCatching {
            java.io.RandomAccessFile(chunk.file, "r").use { it.channel.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, 0, it.length()) }
        }.getOrNull() ?: return null
        val length = mp3Frames(bytes).sumOf { it.seconds }
        if (length < 120) return null
        val halves = sliceMp3(chunk.file, chunk.file.parentFile ?: return null, length / 2 + 1, "${chunk.file.nameWithoutExtension}-", fresh = false)
            ?.chunks?.takeIf { it.size > 1 } ?: return null
        return halves.map { Chunk(it.file, chunk.offset + it.offset) }
    }

    private class Frame(val offset: Int, val length: Int, val seconds: Double)

    /** MPEG audio Layer III frames after any ID3v2 tag. The Xing/Info frame at the start holds no audio, so it counts no time. */
    private fun mp3Frames(b: ByteBuffer): List<Frame> {
        val size = b.limit()
        fun u(i: Int) = b.get(i).toInt() and 0xFF
        var i = 0
        // Every ID3v2 tag at the start, not just the first: ad-inserted episodes can carry two (review 6.5).
        while (i + 10 <= size && u(i) == 0x49 && u(i + 1) == 0x44 && u(i + 2) == 0x33) {
            val tag = (u(i + 6) shl 21) or (u(i + 7) shl 14) or (u(i + 8) shl 7) or u(i + 9)
            i += 10 + tag + if (u(i + 5) and 0x10 != 0) 10 else 0
        }
        val br1 = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
        val br2 = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)
        val rates = arrayOf(intArrayOf(44100, 48000, 32000), intArrayOf(22050, 24000, 16000), intArrayOf(11025, 12000, 8000))
        val out = ArrayList<Frame>(size / 400)
        var misses = 0
        // Stopped well before the end (too much that isn't audio, or a frame running past the end): the frames found
        // would make a short episode, so none are returned and the caller decodes it instead (review 6.5).
        var early = false
        while (i + 4 <= size) {
            val b1 = u(i + 1); val b2 = u(i + 2)
            val version = (b1 shr 3) and 3
            val layer = (b1 shr 1) and 3
            val bri = b2 shr 4; val sri = (b2 shr 2) and 3
            if (u(i) != 0xFF || b1 and 0xE0 != 0xE0 || version == 1 || layer != 1 || bri == 0 || bri == 15 || sri == 3) {
                i++
                if (++misses > 1_000_000) { early = size - i > 65_536; break }
                continue
            }
            val mpeg1 = version == 3
            val rate = rates[if (mpeg1) 0 else if (version == 2) 1 else 2][sri]
            val kbps = (if (mpeg1) br1 else br2)[bri]
            val length = (if (mpeg1) 144 else 72) * kbps * 1000 / rate + ((b2 shr 1) and 1)
            if (length <= 4 || i + length > size) { early = size - i > 65_536; break }
            var seconds = (if (mpeg1) 1152 else 576).toDouble() / rate
            if (out.isEmpty()) {
                val mono = (u(i + 3) shr 6) == 3
                val tag = i + 4 + if (mpeg1) (if (mono) 17 else 32) else (if (mono) 9 else 17)
                if (tag + 4 <= size) {
                    val t = String(CharArray(4) { u(tag + it).toChar() })
                    if (t == "Xing" || t == "Info") seconds = 0.0
                }
            }
            out += Frame(i, length, seconds)
            i += length
        }
        return if (early) emptyList() else out
    }

    /**
     * Decodes the episode to find its pauses (and its exact length). With
     * [encode] it also writes the AAC pieces for Groq; without (for MP3s
     * already cut by [sliceMp3]) it skips the encoding, the slow part.
     */
    fun prepare(file: File, outDir: File, isStopped: () -> Boolean, encode: Boolean = true, progress: (Double) -> Unit): Prepared {
        outDir.deleteRecursively()
        outDir.mkdirs()
        val extractor = MediaExtractor()
        extractor.setDataSource(file.path)
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: run { extractor.release(); throw IOException(Words.of(R.string.work_error_no_audio)) }
        extractor.selectTrack(track)
        val format = extractor.getTrackFormat(track)
        val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
        val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        decoder.configure(format, null, null, 0)
        decoder.start()

        val chunks = mutableListOf<Chunk>()
        val windows = ArrayList<Float>(if (durationUs > 0) (durationUs / 20_000).toInt() + 16 else 4096)
        var acc = 0.0
        var accN = 0
        var srcRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var floatPcm = false
        var pos = 0.0
        var prev = 0f
        var total = 0L // 16 kHz samples produced
        var writer: ChunkWriter? = null
        val pcm = ShortArray(4096)
        var pcmN = 0

        fun flushPcm() {
            if (pcmN == 0) return
            val w = writer ?: ChunkWriter(File(outDir, "chunk-${chunks.size}.m4a")).also {
                writer = it
                chunks += Chunk(it.file, (total - pcmN) / RATE.toDouble())
            }
            w.write(pcm, pcmN)
            pcmN = 0
            if (w.samples >= CHUNK_SECONDS.toLong() * RATE) {
                w.finish()
                writer = null
            }
        }

        fun push(sample: Float) {
            acc += sample * sample
            accN++
            if (accN == RATE / 50) {
                windows += (10 * log10(max(acc / accN, 1e-12))).toFloat()
                acc = 0.0
                accN = 0
            }
            total++
            if (!encode) return
            pcm[pcmN++] = (sample.coerceIn(-1f, 1f) * 32767).toInt().toShort()
            if (pcmN == pcm.size) flushPcm()
        }

        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        var lastProgress = 0L
        try {
            while (!outputDone) {
                if (isStopped()) throw StoppedException()
                if (!inputDone) {
                    val i = decoder.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val n = extractor.readSampleData(decoder.getInputBuffer(i)!!, 0)
                        if (n < 0) {
                            decoder.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val o = decoder.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = decoder.outputFormat
                    srcRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    floatPcm = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        f.getInteger(MediaFormat.KEY_PCM_ENCODING) == android.media.AudioFormat.ENCODING_PCM_FLOAT
                } else if (o >= 0) {
                    val buf = decoder.getOutputBuffer(o)!!
                    buf.position(info.offset)
                    buf.limit(info.offset + info.size)
                    val ordered = buf.order(ByteOrder.nativeOrder())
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
                        while (pos < 1.0) {
                            push(prev + (s - prev) * pos.toFloat())
                            pos += step
                        }
                        pos -= 1.0
                        prev = s
                    }
                    decoder.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    if (durationUs > 0 && info.presentationTimeUs - lastProgress > 3_000_000) {
                        lastProgress = info.presentationTimeUs
                        progress(minOf(1.0, info.presentationTimeUs.toDouble() / durationUs))
                    }
                }
            }
            flushPcm()
            writer?.finish()
        } finally {
            runCatching { decoder.stop() }
            decoder.release()
            extractor.release()
            writer?.release()
        }
        val db = windows.toFloatArray()
        val silences = AudioPass.silences(db, 0.0, AudioPass.threshold(db))
        val duration = if (durationUs > 0) durationUs / 1e6 else total / RATE.toDouble()
        return Prepared(duration, chunks.filter { it.file.length() > 0 }, silences)
    }

    /** Encodes 16 kHz mono PCM to an .m4a file (AAC-LC, 32 kbps: about 3.5 MB per 15 minutes). */
    private class ChunkWriter(val file: File) {
        private val encoder: MediaCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        private val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        private var track = -1
        private var started = false
        private var released = false
        var samples = 0L
            private set
        private val info = MediaCodec.BufferInfo()

        init {
            val f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1)
            f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            f.setInteger(MediaFormat.KEY_BIT_RATE, 32_000)
            f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
            encoder.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
        }

        fun write(pcm: ShortArray, n: Int) {
            var off = 0
            while (off < n) {
                val i = encoder.dequeueInputBuffer(10_000)
                if (i < 0) { drain(false); continue }
                val buf: ByteBuffer = encoder.getInputBuffer(i)!!
                buf.clear()
                val count = minOf(n - off, buf.capacity() / 2)
                buf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pcm, off, count)
                val pts = samples * 1_000_000L / RATE
                encoder.queueInputBuffer(i, 0, count * 2, pts, 0)
                samples += count
                off += count
                drain(false)
            }
        }

        fun finish() {
            var i: Int
            do { i = encoder.dequeueInputBuffer(10_000); if (i < 0) drain(false) } while (i < 0)
            encoder.queueInputBuffer(i, 0, 0, samples * 1_000_000L / RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            drain(true)
            release()
        }

        private fun drain(untilEnd: Boolean) {
            while (true) {
                val o = encoder.dequeueOutputBuffer(info, if (untilEnd) 10_000 else 0)
                when {
                    o == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!untilEnd) return
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = muxer.addTrack(encoder.outputFormat)
                        muxer.start()
                        started = true
                    }
                    o >= 0 -> {
                        val out = encoder.getOutputBuffer(o)!!
                        if (info.size > 0 && started && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            out.position(info.offset)
                            out.limit(info.offset + info.size)
                            muxer.writeSampleData(track, out, info)
                        }
                        encoder.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                }
            }
        }

        fun release() {
            if (released) return
            released = true
            runCatching { encoder.stop() }
            encoder.release()
            runCatching { if (started) muxer.stop() }
            runCatching { muxer.release() }
        }
    }

    // endregion

    // region Groq

    /** Checks a Groq key against Groq's model list: nothing is sent but the key. Throws when it isn't accepted. */
    fun checkKey(key: String) {
        val c = URL("https://api.groq.com/openai/v1/models").openConnection() as HttpURLConnection
        c.connectTimeout = 20_000
        c.readTimeout = 20_000
        c.setRequestProperty("Authorization", "Bearer $key")
        try {
            val code = c.responseCode
            if (code !in 200..299) throw IOException(Words.of(R.string.work_groq_answered, code))
        } finally {
            c.disconnect()
        }
    }

    /**
     * Uploads one piece to Groq's Whisper and returns its lines, shifted by
     * the piece's start. Waits and retries when the free plan's limit is hit. [offWifi] says Download on Wi-Fi only
     * is on and Wi-Fi has gone: then nothing more is sent, and it ends with [WaitForWifi].
     */
    fun transcribe(key: String, chunk: Chunk, language: String?, isStopped: () -> Boolean, offWifi: () -> Boolean = { false }, waiting: (Int) -> Unit): Heard {
        var attempt = 0
        while (true) {
            if (isStopped()) throw StoppedException()
            if (offWifi()) throw WaitForWifi()
            attempt++
            val c = URL("https://api.groq.com/openai/v1/audio/transcriptions").openConnection() as HttpURLConnection
            val boundary = "clearcast" + System.nanoTime()
            c.requestMethod = "POST"
            c.doOutput = true
            c.connectTimeout = 30_000
            c.readTimeout = 300_000
            c.setRequestProperty("Authorization", "Bearer $key")
            c.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            c.setChunkedStreamingMode(64 * 1024)
            try {
                DataOutputStream(c.outputStream).use { out ->
                    fun field(name: String, value: String) {
                        out.writeBytes("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n")
                        out.write(value.toByteArray())
                        out.writeBytes("\r\n")
                    }
                    field("model", "whisper-large-v3-turbo")
                    field("response_format", "verbose_json")
                    field("temperature", "0")
                    field("timestamp_granularities[]", "segment")
                    field("timestamp_granularities[]", "word")
                    if (language != null) field("language", language)
                    out.writeBytes("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"${chunk.file.name}\"\r\n")
                    out.writeBytes("Content-Type: ${if (chunk.file.extension == "mp3") "audio/mpeg" else "audio/mp4"}\r\n\r\n")
                    // Checked as it goes up, not once a piece (ten minutes of audio): Wi-Fi going part-way, with
                    // Download on Wi-Fi only on, sends no more of it over mobile data, and Stop doesn't wait for the
                    // rest of the piece (from the Light Phone version's review, Dec 8).
                    chunk.file.inputStream().use { input ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            if (isStopped()) throw StoppedException()
                            if (offWifi()) throw WaitForWifi()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                        }
                    }
                    out.writeBytes("\r\n--$boundary--\r\n")
                }
            } catch (e: IOException) {
                c.disconnect()
                if (attempt < 4) { Thread.sleep(5_000L * attempt); continue }
                throw IOException(Words.of(R.string.work_groq_unreachable, e.message))
            } catch (e: Exception) {
                // Stopped, or waiting for Wi-Fi: the half-sent upload is let go.
                c.disconnect()
                throw e
            }
            // Timed out twice: Groq can stall on some audio, so the piece goes up as two halves instead.
            fun inHalves(): Heard? = halve(chunk)?.let { halves ->
                val parts = halves.map { transcribe(key, it, language, isStopped, offWifi, waiting) }
                chunk.file.delete()
                Heard(parts.flatMap { it.lines }, if (parts.all { it.explicit != null }) parts.flatMap { it.explicit!! } else null,
                    parts.flatMap { it.pauses }, if (parts.all { it.vain != null }) parts.flatMap { it.vain!! } else null,
                    if (parts.all { it.wordTimings != null }) parts.flatMap { it.wordTimings!! } else null)
            }
            // The answer is read inside the retry too: a dropped connection or a read timeout while Groq worked failed
            // the whole episode at once, to be uploaded again from the first piece (review 6.2).
            val (code, body) = try {
                val code = c.responseCode
                code to ((if (code in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: "")
            } catch (e: IOException) {
                if (attempt >= 2) inHalves()?.let { return it }
                if (attempt < 4) { Thread.sleep(5_000L * attempt); continue }
                throw IOException(Words.of(R.string.work_groq_unreachable, e.message))
            } finally {
                c.disconnect()
            }
            if (code >= 500 && attempt >= 2) inHalves()?.let { return it }
            when {
                code in 200..299 -> {
                    val root = Json.parseToJsonElement(body).jsonObject
                    val lines = root["segments"]?.jsonArray.orEmpty().mapNotNull { s ->
                        val o = s.jsonObject
                        val start = o["start"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
                        val end = o["end"]?.jsonPrimitive?.doubleOrNull ?: start
                        val text = o["text"]?.jsonPrimitive?.content?.trim().orEmpty()
                        if (text.isEmpty()) null else Line(chunk.offset + start, chunk.offset + end, text)
                    }
                    val words = root["words"]?.jsonArray.orEmpty().mapNotNull { w ->
                        val o = w.jsonObject
                        val start = o["start"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
                        val end = o["end"]?.jsonPrimitive?.doubleOrNull ?: start
                        Triple(o["word"]?.jsonPrimitive?.content.orEmpty(), chunk.offset + start, chunk.offset + end)
                    }
                    val raw = words.map { app.clearcast.android.model.TimedWord(it.first, it.second, it.third) }
                    // A piece with no speech at all (an outro's music) has exact timing for its nothing: it used to
                    // count as untimed, and the whole episode's muting fell back to guessing (review 6.2).
                    val silent = words.isEmpty() && lines.isEmpty()
                    val timed = silent || app.clearcast.android.model.Profanity.sanitizedWords(raw) != null
                    return Heard(lines, if (timed) app.clearcast.android.model.Profanity.times(words) else null,
                        words.map { Span(it.second, it.third) }, if (timed) app.clearcast.android.model.Profanity.times(words, vainOnly = true) else null,
                        if (silent) emptyList() else raw.takeIf { it.isNotEmpty() })
                }
                code == 429 -> {
                    // The free plan's limit: wait as long as Groq asks, then try again.
                    val wait = c.getHeaderField("retry-after")?.toDoubleOrNull()?.toInt()?.coerceIn(5, 3600) ?: 30
                    if (attempt > 30) throw IOException(Words.of(R.string.work_groq_limit))
                    waiting(wait)
                    for (s in 0 until wait) { if (isStopped()) throw StoppedException(); Thread.sleep(1000) }
                }
                code == 401 -> throw IOException(Words.of(R.string.work_groq_bad_key))
                code == 413 -> throw IOException(Words.of(R.string.work_groq_too_big))
                // Busy or timed out (524): try again, waiting longer each time (15 s up to 4 min).
                code >= 500 && attempt < 7 -> for (s in 0 until minOf(240, 15 shl (attempt - 1))) { if (isStopped()) throw StoppedException(); Thread.sleep(1000) }
                else -> {
                    val msg = runCatching { Json.parseToJsonElement(body).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.content }.getOrNull()
                    // Timeouts and outages come back as a web page, not a message.
                    val page = body.contains("<html", true) || body.contains("<!DOCTYPE", true)
                    throw IOException(when {
                        msg != null -> Words.of(R.string.work_groq_error, code, msg)
                        page && code == 524 -> Words.of(R.string.work_groq_timeout)
                        page -> Words.of(R.string.work_groq_trouble, code)
                        else -> Words.of(R.string.work_groq_error, code, body.take(200))
                    })
                }
            }
        }
    }

    // endregion
}
