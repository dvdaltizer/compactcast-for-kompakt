package app.clearcast.android.edit

import app.clearcast.android.model.Scripture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import app.clearcast.android.ClearcastApp
import app.clearcast.android.MainActivity
import app.clearcast.android.R
import app.clearcast.android.Words
import app.clearcast.android.feeds.FeedChapters
import app.clearcast.android.feeds.Html
import app.clearcast.android.feeds.Net
import app.clearcast.android.feeds.StoppedException
import app.clearcast.android.feeds.WaitForWifi
import app.clearcast.android.model.Analysis
import app.clearcast.android.model.Clock
import app.clearcast.android.model.EditState
import app.clearcast.android.model.Episode
import app.clearcast.android.model.ShowRules
import app.clearcast.android.model.needsAi
import app.clearcast.android.model.needsTranscript
import app.clearcast.android.model.withMode
import app.clearcast.android.model.mode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import kotlin.coroutines.coroutineContext

/**
 * Works through requested edits one at a time: download, transcription
 * (Groq in the cloud or Vosk on the phone), then the AI editor. Two things
 * drive it: [WorkService] while Clearcast is open (a foreground service, so
 * nothing stops a long transcription), and [EditWorker] when it's closed,
 * because Android 12 doesn't let a closed app start a foreground service.
 */
object EditRunner {
    /** The episode being edited now. */
    val current = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    @Volatile private var currentJob: Job? = null
    private val stopped: MutableSet<String> = java.util.Collections.synchronizedSet(mutableSetOf())
    /**
     * Episodes put back in line because the phone had no connection when a step needed one ([waitForConnection]). Until
     * there's a connection again they aren't picked ([WorkService.worksOffline]), or the queue would pick the same one
     * again at once, for ever. Only for as long as the app runs: started afresh with no connection, one is found out again.
     */
    private val wantConnection: MutableSet<String> = java.util.Collections.synchronizedSet(mutableSetOf())
    fun wantsConnection(id: String) = id in wantConnection
    private val lock = Mutex()

    /**
     * Edits until the queue is empty. Only one runner works at a time: with
     * [wait] it waits its turn (the service), otherwise it gives way (the
     * background job). [status] gets a line for the progress notification.
     */
    suspend fun runQueue(ctx: Context, wait: Boolean, status: (String) -> Unit) {
        if (!wait && lock.isLocked) return
        lock.withLock {
            coroutineScope {
                while (isActive) {
                    // On mobile data with Download on Wi-Fi only, what needs a download or an upload waits; with no
                    // connection at all, so does everything that needs one.
                    val next = WorkService.runnable(ClearcastApp.lib).firstOrNull() ?: break
                    current.value = next.id
                    // Off the main thread: sorting tens of thousands of word timings, building and reading the AI's
                    // prompt and answer took the main thread for seconds on long episodes (review 2.4). What must run
                    // there (the player) is handed to it inside.
                    val job = launch(Dispatchers.Default) { process(ctx, next.id, status) }
                    currentJob = job
                    job.join()
                    currentJob = null
                    current.value = null
                }
            }
        }
    }

    /** Stops the edit for an episode, waiting or running. */
    fun stop(id: String) {
        if (current.value == id) {
            stopped += id
            currentJob?.cancel()
        }
    }

    /** After a Groq key is saved: an on-phone transcription starts over with Groq. */
    fun restartIfOnDevice() {
        val id = current.value ?: return
        val step = ClearcastApp.lib.episode(id)?.state?.step ?: return
        if (step != "Transcribing on this phone" && step != "Loading speech model") return
        stopped += id
        currentJob?.cancel()
        // Still requested, so the queue picks it up again right away, now with Groq.
        ClearcastApp.lib.updateEpisode(id) { it.copy(state = EditState("queued")) }
        WorkService.kick(ClearcastApp.app)
    }

    /** A step's name ("Downloading") is saved and compared in English; [EditState.stepText] is what's shown. */
    private fun setState(id: String, s: EditState, status: (String) -> Unit) {
        // Ignore late progress from an edit that was stopped or has finished.
        if (stopped.contains(id) || current.value != id) return
        ClearcastApp.lib.updateEpisode(id) { it.copy(state = s) }
        val title = ClearcastApp.lib.episode(id)?.title ?: ""
        val text = if (s.progress >= 0) Words.of(R.string.work_step_percent, s.stepText, (s.progress * 100).toInt()) else s.stepText
        status("$text · $title")
    }

    private suspend fun process(ctx: Context, id: String, status: (String) -> Unit) {
        val lib = ClearcastApp.lib
        val settings = ClearcastApp.settings
        val job = coroutineContext[Job]!!
        val isStopped = { job.isCancelled || stopped.contains(id) }
        // Download on Wi-Fi only was looked at when an episode was picked and never again, so a download or an upload
        // that began on Wi-Fi carried on over mobile data when Wi-Fi went. Asked all the way through now (from the
        // Light Phone version's review, Dec 8).
        val offWifi = { WorkService.transferHeld() }
        // A download or an upload to Groq is under way: if it breaks, Wi-Fi going may be why ([connectionWent]).
        var transfer = false
        // Picked with a connection: whatever it once waited for one for, it has it now.
        if (app.clearcast.android.feeds.Connection.online) wantConnection.remove(id)
        var lastUpdate = 0L
        var stepName = ""
        var stepStart = 0L
        fun progress(step: String, p: Double) {
            val now = System.currentTimeMillis()
            if (step != stepName) { stepName = step; stepStart = now }
            if (now - lastUpdate < 8000) return // gentle on the E Ink screen
            lastUpdate = now
            // Time left, once there's enough progress to judge the pace.
            val elapsed = (now - stepStart) / 1000.0
            val eta = if (p > 0.02 && elapsed > 20) elapsed * (1 - p) / p else -1.0
            setState(id, EditState("running", step, p, eta = eta), status)
        }
        try {
            var e = lib.episode(id) ?: return
            // No longer asked for: marked played, or stopped, in the moment since it was picked. Nothing to do.
            if (!e.editRequested) return
            // Its show is gone: it's taken out of the queue, which otherwise picked it again at once, forever.
            val p = lib.podcast(e.podcastId) ?: run {
                lib.updateEpisode(id) { it.copy(editRequested = false, state = EditState()) }
                return
            }

            // 1. Download.
            if (!e.isDownloaded) {
                setState(id, EditState("running", "Downloading", 0.0), status)
                val ext = e.audioUrl.substringBefore('?').substringAfterLast('.', "mp3").lowercase().takeIf { it.length in 2..4 } ?: "mp3"
                val name = "$id-${System.currentTimeMillis() / 1000}.$ext"
                transfer = true
                withContext(Dispatchers.IO) {
                    Net.download(e.audioUrl, File(lib.episodesDir, name), isStopped, offWifi) { progress("Downloading", it) }
                }
                transfer = false
                lib.updateEpisode(id) { it.copy(localFile = name) }
                // Playing it from the web? Carry on from this copy, the one the edit is made from.
                withContext(Dispatchers.Main) { ClearcastApp.player.adoptDownload(id) }
                e = lib.episode(id) ?: return
            }
            val file = lib.localFile(e) ?: return
            var a = lib.analysis(id) ?: Analysis(episodeId = id, fileName = e.localFile!!, duration = e.duration ?: 0.0)

            // 2. Chapters the show publishes (fetched first: a Chapters only show that has them needs nothing else):
            // the ones already read when it first played, else the feed's chapter file, else the MP3's own.
            if (a.showChapters.isEmpty()) lib.published(id)?.chapters?.takeIf { it.isNotEmpty() }?.let { a = a.copy(showChapters = it) }
            if (a.showChapters.isEmpty() && e.chaptersUrl != null) {
                runCatching { withContext(Dispatchers.IO) { FeedChapters.fetch(e.chaptersUrl!!) } }.getOrNull()?.let { a = a.copy(showChapters = it) }
            }
            if (a.showChapters.isEmpty()) {
                withContext(Dispatchers.IO) { app.clearcast.android.feeds.MP3Chapters.read(file) }.takeIf { it.isNotEmpty() }?.let { a = a.copy(showChapters = it) }
            }

            val plain = WorkService.needsSetup(p.rules, p.language)
            val rules = WorkService.rulesNow(p.rules, p.language)
            val aiNeeded = rules.needsAi(a.showChapters.isNotEmpty())

            // 3. Transcript and pauses: Groq in the cloud, or offline on this phone. Unless the show's own will do
            // (1.0.60): a Transcript only show whose published transcript fits this download has nothing to
            // transcribe, and no audio leaves the phone. Clean listening needs each word's time, which only our own
            // transcript has, so with it on the episode is transcribed as before.
            val own = if (a.transcript.isEmpty() && rules.transcriptOnly && !aiNeeded && !app.clearcast.android.Actions.isClean(e))
                ownTranscript(e, file, a.showChapters) else null
            if (own != null) {
                lib.savePublished(id, own)
                android.util.Log.i("Clearcast", "Transcript: the show's own fits (${own.transcript.size} lines), nothing transcribed")
            } else if (a.transcript.isEmpty() && rules.needsTranscript(a.showChapters.isNotEmpty())) {
                if (settings.v.useGroq) {
                    val dir = File(ctx.cacheDir, "groq-$id")
                    val scanDir = File(ctx.cacheDir, "scan-$id")
                    transfer = true
                    try {
                        val lang = p.language?.take(2)?.lowercase()?.takeIf { it.length == 2 }
                        // MP3s are cut at frame boundaries at once; anything else is re-encoded first (slow).
                        val sliced = withContext(Dispatchers.IO) { CloudTranscribe.sliceMp3(file, dir) }
                        val result = coroutineScope {
                            val prep = if (sliced == null) {
                                setState(id, EditState("running", "Preparing audio", 0.0), status)
                                stepName = "Preparing audio"; stepStart = System.currentTimeMillis()
                                withContext(Dispatchers.Default) { CloudTranscribe.prepare(file, dir, isStopped) { progress("Preparing audio", it) } }
                            } else null
                            val chunks = sliced?.chunks ?: prep!!.chunks
                            // A few pieces at a time: quick, and within Groq's free limits.
                            val gate = kotlinx.coroutines.sync.Semaphore(3)  // the Kompakt's Wi-Fi is the limit, not Groq
                            var finished = 0
                            setState(id, EditState("running", "Transcribing with Groq", 0.0), status)
                            val heard = chunks.map { chunk ->
                                async(Dispatchers.IO) {
                                    // This piece's own job too: when another piece fails, the rest are cancelled, and one
                                    // sleeping through Groq's limit kept going for up to an hour (review 6.1).
                                    val piece = this
                                    gate.withPermit {
                                        CloudTranscribe.transcribe(settings.v.groqKey, chunk, lang, { !piece.isActive || isStopped() }, offWifi) { wait ->
                                            setState(id, EditState("running", "Waiting for Groq's free limit", finished.toDouble() / chunks.size, eta = wait.toDouble()), status)
                                        }.also {
                                            synchronized(this@coroutineScope) { finished++ }
                                            setState(id, EditState("running", "Transcribing with Groq", finished.toDouble() / chunks.size), status)
                                        }
                                    }
                                }
                            }.map { it.await() }
                            Triple(heard, prep, chunks.size)
                        }
                        val (heard, prep, _) = result
                        val lines = heard.flatMap { it.lines }
                        // An MP3's pauses come from the word timings and its length from its frames: no decoding,
                        // which on this phone takes about as long as the episode itself.
                        val duration = prep?.duration ?: sliced!!.duration
                        val silences = prep?.silences ?: CloudTranscribe.pauses(heard, heard.flatMap { it.pauses })
                        // Exact swear times only if every piece came back word-timed; otherwise the player estimates them.
                        val explicit = if (heard.all { it.explicit != null }) heard.flatMap { it.explicit!! } else null
                        val vain = if (heard.all { it.vain != null }) heard.flatMap { it.vain!! } else null
                        val rawWords = if (heard.all { it.wordTimings != null }) heard.flatMap { it.wordTimings!! }.sortedBy { it.start } else null
                        a = a.copy(duration = duration, transcript = lines.sortedBy { it.start }, silences = silences,
                            explicitTimes = explicit?.sortedBy { it.start }, vainTimes = vain?.sortedBy { it.start },
                            wordTimings = rawWords, profanityTimingVersion = if (rawWords != null && app.clearcast.android.model.Profanity.sanitizedWords(rawWords) != null) 2 else 0)
                    } finally {
                        dir.deleteRecursively()
                        scanDir.deleteRecursively()
                    }
                    transfer = false
                } else {
                    setState(id, EditState("running", "Loading speech model"), status)
                    val model = AudioPass.loadModel(ctx, settings.v.turbo)
                    setState(id, EditState("running", "Transcribing on this phone", 0.0), status)
                    stepName = "Transcribing on this phone"; stepStart = System.currentTimeMillis()
                    val r = withContext(Dispatchers.Default) {
                        AudioPass.run(file, model, isStopped) { progress("Transcribing on this phone", it) }
                    }
                    a = a.copy(duration = r.duration, transcript = r.transcript, silences = r.silences)
                }
                lib.updateEpisode(id) { it.copy(duration = a.duration) }
                if (isStopped()) return
                lib.saveAnalysis(a)
            }

            // 4. The AI editor decides the cuts (none for Chapters only) and chapters.
            var note: String? = null
            // Gemini's free daily allowance used up: the edit waits for its reset instead of failing.
            var waitUntil: Long? = null
            if (aiNeeded) {
                try {
                    val instructions = listOf(settings.v.globalInstructions, p.rules.customInstructions, app.clearcast.android.model.Lesson.prompt(p.rules.lessons)).map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
                    // Split at sentence ends, so cuts can start and end between sentences (CutEdges).
                    val aiLines = CutEdges.sentences(a.transcript, a.wordTimings)
                    val request = EditRequest(p.title, e.title, Html.plain(lib.notes(e.id)), a.duration, aiLines, instructions,
                        rules.aiEnabled && (rules.chapterMode == "always" || a.showChapters.isEmpty()),
                        wantCuts = rules.aiEnabled && !rules.chaptersOnly, showChapters = a.showChapters, findScripture = rules.scripture)
                    val (result, providerLabel) = if (settings.v.editor == "gemini") {
                        val key = settings.v.geminiKey
                        if (key.isBlank()) throw java.io.IOException(Words.of(R.string.work_error_add_gemini_key))
                        setState(id, EditState("running", "Editing with Gemini"), status)
                        // The best Flash model with free requests left today; the edit keeps which one wrote it.
                        val (edited, model) = Gemini.edit(request, key)
                        edited to "Gemini ($model)"
                    } else {
                        if (ChatGPT.session.value == null) throw java.io.IOException(Words.of(R.string.work_error_sign_in_chatgpt))
                        if (!ChatGPT.planAllowed(ChatGPT.session.value)) throw java.io.IOException(ChatGPT.PLAN_NOT_ALLOWED)
                        if (ChatGPT.models.value.isEmpty()) ChatGPT.loadModels()
                        val model = settings.v.chatModel.ifBlank { ChatGPT.models.value.firstOrNull()?.slug ?: "" }
                        if (model.isBlank()) throw java.io.IOException(Words.of(R.string.work_error_chatgpt_no_model))
                        setState(id, EditState("running", "Editing with ChatGPT"), status)
                        AIEditor.edit(request, model) to "ChatGPT ($model)"
                    }
                    val previous = a.segments
                    val length = a.duration
                    // "Custom" means the listener's instructions asked for it; with none, such a cut is invented (it has
                    // cut real discussion), so it goes.
                    val asked = instructions.isNotBlank()
                    val fresh = CutEdges.align(AIEditor.extendOverSponsorLines(result.segments.filter { asked || it.kind != "custom" }, aiLines), aiLines)
                        .filter { it.worthCutting(length) }.toMutableList()
                    // Chapters the show itself titles as sponsors are cut at the show's exact times, unless the AI already covers them.
                    for ((k, c) in a.showChapters.withIndex()) {
                        if (!app.clearcast.android.feeds.MP3Chapters.isSponsor(c.title)) continue
                        val end = a.showChapters.getOrNull(k + 1)?.start ?: length
                        if (end - c.start < 10 || end - c.start >= 600) continue
                        val covered = fresh.any { it.kind == "ad" && minOf(it.end, end) - maxOf(it.start, c.start) > (end - c.start) * 0.5 }
                        if (!covered) fresh += app.clearcast.android.model.Segment("chapter-${c.start.toInt()}", c.start, end, "ad", c.title, source = "chapter")
                    }
                    val kept = fresh.map { s ->
                        val old = previous.firstOrNull { kotlin.math.abs(it.start - s.start) < 5 && it.kind == s.kind }
                        if (old?.userChoice != null) s.copy(userChoice = old.userChoice) else s
                    }.sortedBy { it.start }
                    val scripture = if (!rules.scripture) a.scripture else app.clearcast.android.model.Scripture.fillSkippedVerses(
                        result.scripture.map { if (it.text.isEmpty()) app.clearcast.android.model.Scripture.withText(it, a.transcript) else it }, a.transcript)
                    a = a.copy(segments = if (rules.aiEnabled && !rules.chaptersOnly) kept else emptyList(),
                        aiChapters = result.chapters.ifEmpty { a.aiChapters }, summary = result.summary.ifBlank { a.summary }, provider = providerLabel,
                        scripture = scripture, scriptureVersion = if (rules.scripture) Scripture.VERSION else a.scriptureVersion,
                        sexual = result.sexual, contentChecked = true)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (ex: Exception) {
                    if (ex is Gemini.DailyLimit) waitUntil = ex.until else app.clearcast.android.model.Problems.note("Edit (AI step)", ex)
                    note = ex.message ?: Words.of(R.string.work_error_editing_failed)
                }
            }
            if (isStopped() || lib.episode(id)?.localFile != e.localFile) return
            lib.saveAnalysis(a)
            if (note != null) {
                // The editor couldn't be reached because the phone has no connection: not this episode's failure. It
                // waits in line with nothing counted, its transcript kept, and goes on when there's a connection again.
                // (A limit that resets on a clock was the editor's own answer, so there was one.)
                if (waitUntil == null && withContext(kotlinx.coroutines.NonCancellable) { connectionWent(transfer = false) }) waitForConnection(id)
                else failEdit(ctx, id, note, status, waitUntil)
            } else {
                val cut = a.segments.filter { it.isSkipped(rules) && it.worthCutting(a.duration) }
                val chapters = a.chapters(rules.chapterMode).size
                setState(id, EditState("done", cuts = cut.size, chapters = chapters, savedSeconds = cut.sumOf { it.duration }), status)
                lib.updateEpisode(id) { it.copy(editAttempts = 0, retryAt = null, plain = plain) }
                notifyReady(ctx, id)
                // Then, quietly, who's speaking, for the transcript.
                Speakers.findLater(id)
            }
            withContext(Dispatchers.Main) { ClearcastApp.player.refreshSkips(id) }
        } catch (ce: CancellationException) {
            // Stopped by the user, or Android ended the background job: then it waits in line again.
            backInLine(id)
            throw ce
        } catch (w: WaitForWifi) {
            // Wi-Fi went while it was downloading or going up to Groq, with Download on Wi-Fi only on: nothing has
            // failed and nothing is counted. Its row reads Waiting for Wi-Fi ([WorkService.heldForWifi]), the queue
            // passes over it, and Wi-Fi coming back starts it by itself. The download, or the upload, starts over then.
            backInLine(id)
            android.util.Log.i("Clearcast", "Wi-Fi went mid-transfer: the episode waits for it")
        } catch (se: StoppedException) {
        } catch (ex: Exception) {
            if (!isStopped()) {
                // A step that broke as the connection went isn't a failure: each try used to fail at once and count,
                // so a quarter of an hour without signal left every queued episode "failed" for good, to be tried
                // again by hand. The same for a download or an upload that broke as Wi-Fi went, with Download on Wi-Fi
                // only on. The phone is given a moment to say so, without a cancel cutting that short (the episode
                // would be left looking busy). (From the Light Phone version's review, Dec 8.)
                val went = withContext(kotlinx.coroutines.NonCancellable) { connectionWent(transfer) }
                when {
                    stopped.contains(id) -> {}
                    went -> waitForConnection(id)
                    // Android ended the background job meanwhile: it waits in line again, as above.
                    job.isCancelled -> backInLine(id)
                    else -> {
                        app.clearcast.android.model.Problems.note("Edit", ex)
                        failEdit(ctx, id, ex.message ?: Words.of(R.string.work_error_something_wrong), status)
                    }
                }
            }
        } finally {
            stopped.remove(id)
        }
    }

    /** Back to waiting in line, as it was before it was picked: nothing counted against it, nothing failed. */
    private fun backInLine(id: String) {
        if (!stopped.contains(id)) ClearcastApp.lib.updateEpisode(id) { if (it.editRequested && !it.state.isDone) it.copy(state = EditState("queued")) else it }
    }

    /**
     * A step broke because the network went ([connectionWent]): the episode waits in line, nothing counted. With no
     * connection at all it's also kept from being picked until there is one ([wantConnection]): the connection coming
     * back starts the queue (Connection.watch in ClearcastApp.start, and the background job's own network condition).
     */
    private fun waitForConnection(id: String) {
        if (!app.clearcast.android.feeds.Connection.online) wantConnection += id
        backInLine(id)
        android.util.Log.i("Clearcast", "The connection went: the episode waits for it")
    }

    /**
     * After a step broke: whether the network going was why ([WorkService.networkWent]). A connection usually dies a
     * moment before the phone reports the network gone, so it's asked for a few seconds; a failure with the network
     * still there is a failure after that.
     */
    private suspend fun connectionWent(transfer: Boolean): Boolean {
        fun went() = WorkService.networkWent(app.clearcast.android.feeds.Connection.online, transfer, WorkService.transferHeld())
        repeat(6) {
            if (went()) return true
            kotlinx.coroutines.delay(500)
        }
        return went()
    }

    /**
     * The show's own transcript for [e], when it fits the downloaded [file]; null when there's none or it doesn't. A
     * show that puts different sponsor reads into each download gives a file longer than its transcript, and every
     * time after the first one is off: then it doesn't fit ([app.clearcast.android.feeds.PublishedTranscript.fits]),
     * and the episode is transcribed from its own audio instead. The file never changes once it's downloaded, so a
     * transcript that fits it keeps fitting.
     */
    private suspend fun ownTranscript(e: Episode, file: File, chapters: List<app.clearcast.android.model.Chapter>): app.clearcast.android.model.Published? {
        if (e.transcripts.isEmpty()) return null
        val lib = ClearcastApp.lib
        return withContext(Dispatchers.IO) {
            val length = fileSeconds(file)
            if (length <= 0) return@withContext null
            val kept = lib.published(e.id)
            val lines = kept?.transcript?.takeIf { it.isNotEmpty() }
                ?: app.clearcast.android.feeds.PublishedTranscript.fetch(e.transcripts) ?: return@withContext null
            if (!app.clearcast.android.feeds.PublishedTranscript.fits(lines, length)) return@withContext null
            if (kept != null && kept.transcript.isNotEmpty()) kept
            else app.clearcast.android.feeds.PublishedTranscript.withSpeakers(app.clearcast.android.model.Published(kept?.chapters?.ifEmpty { chapters } ?: chapters, lines))
        }
    }

    /** A downloaded file's length in seconds, as the file itself says; 0 when it can't be told. */
    private fun fileSeconds(file: File): Double = runCatching {
        val x = android.media.MediaExtractor()
        try {
            x.setDataSource(file.path)
            (0 until x.trackCount).map { x.getTrackFormat(it) }
                .firstOrNull { it.getString(android.media.MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?.getLong(android.media.MediaFormat.KEY_DURATION)?.let { it / 1_000_000.0 } ?: 0.0
        } finally { x.release() }
    }.getOrDefault(0.0)

    /**
     * A failed edit is tried again quietly, after 1, 3 and 9 minutes; only
     * then does it show as failed (in the app, never as a notification).
     */
    private fun failEdit(ctx: Context, id: String, message: String, status: (String) -> Unit, waitUntil: Long? = null) {
        val e = ClearcastApp.lib.episode(id) ?: return
        if (waitUntil != null && e.editRequested) {
            // A limit that resets on a clock: no attempts counted, and it plays as is meanwhile. A minute past the reset.
            val at = waitUntil + 60_000L
            ClearcastApp.lib.updateEpisode(id) { it.copy(retryAt = at, state = EditState("queued", message = message)) }
            EditWorker.enqueueRetry(ctx, maxOf(60_000L, at - System.currentTimeMillis()))
        } else if (e.editAttempts < 3 && e.editRequested) {
            val wait = longArrayOf(1, 3, 9)[e.editAttempts] * 60_000L
            ClearcastApp.lib.updateEpisode(id) {
                it.copy(editAttempts = it.editAttempts + 1, retryAt = System.currentTimeMillis() + wait, state = EditState("queued", message = message))
            }
            EditWorker.enqueueRetry(ctx, wait)
        } else {
            setState(id, EditState("failed", message = message), status)
        }
    }

    /**
     * One notification for everything that's ready, updated in place
     * ("3 episodes ready"), and none at all while Clearcast is open.
     */
    private fun notifyReady(ctx: Context, id: String) {
        if (!ClearcastApp.settings.v.notify || ClearcastApp.foreground.value) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val prefs = ctx.getSharedPreferences("ready", Context.MODE_PRIVATE)
        // A batch the notification no longer shows (swiped away) starts over.
        val showing = nm.activeNotifications.any { it.id == NOTE_READY }
        val ids = (if (showing) prefs.getStringSet("batch", emptySet()).orEmpty() else emptySet()) + id
        prefs.edit().putStringSet("batch", ids).apply()
        val eps = ids.mapNotNull { ClearcastApp.lib.episode(it) }.filter { !it.played }
        val e = eps.firstOrNull { it.id == id } ?: return
        val saved = eps.sumOf { it.state.savedSeconds }
        val title = (if (eps.size <= 1) Words.of(R.string.work_note_ready_one)
            else Words.many(R.plurals.work_note_episodes_ready, eps.size, Words.number(eps.size))) +
            (if (saved >= 30) " · " + Words.of(R.string.work_note_saved, Clock.minutes(saved)) else "")
        val text = if (eps.size <= 1) e.title else eps.joinToString(" · ") { it.title }
        val n = Notification.Builder(ctx, WorkService.CHANNEL_READY)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(eps.joinToString("\n") { it.title }))
            .setContentIntent(WorkService.openIntent(ctx, if (eps.size <= 1) id else null))
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .build()
        nm.notify(NOTE_READY, n)
    }

    /** Opening Clearcast clears the ready notification and its batch. */
    fun appOpened(ctx: Context) {
        (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTE_READY)
        ctx.getSharedPreferences("ready", Context.MODE_PRIVATE).edit().remove("batch").apply()
    }

    private const val NOTE_READY = 2
}

/** Runs the edit queue while Clearcast is open, with a progress notification. */
class WorkService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var loop: Job? = null
    private var priorityWatch: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        channels(this)
        val n = progressNotification(Words.of(R.string.work_note_getting_ready))
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTE_WORK, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(NOTE_WORK, n)
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "clearcast:edit").apply { acquire(6 * 3600_000L) }
    }

    /** The latest start: stopping with it lets a start that arrives meanwhile keep the service going (review 2.1). */
    private var lastStartId = 0

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        // Moving between package names (Move.kt): nothing to run here.
        if (app.clearcast.android.Move.state != app.clearcast.android.Move.State.NONE) {
            stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(startId); return START_NOT_STICKY
        }
        if (loop?.isActive != true) loop = scope.launch {
            EditRunner.runQueue(this@WorkService, wait = true) { text -> notificationManager().notify(NOTE_WORK, progressNotification(text)) }
            EditWorker.scheduleNextRetry(this@WorkService)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(lastStartId)
        }
        if (priorityWatch?.isActive != true) priorityWatch = scope.launch {
            // Turbo: transcription outranks other apps while Clearcast is on screen, but never
            // Clearcast's own screen, so taps stay quick.
            kotlinx.coroutines.flow.combine(ClearcastApp.foreground, ClearcastApp.settings.values) { fg, v -> fg && v.turbo }
                .collect { turbo ->
                    AudioPass.setPriority(if (turbo) android.os.Process.THREAD_PRIORITY_FOREGROUND else android.os.Process.THREAD_PRIORITY_DEFAULT)
                }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        instance = null
        scope.cancel()
        wakeLock?.let { if (it.isHeld) it.release() }
        // Anything still waiting goes to the background job, not nowhere: a start that came as the service stopped, and
        // what waits for Wi-Fi or for any connection, which that job's own network condition then starts, app open or not.
        if (app.clearcast.android.Move.state == app.clearcast.android.Move.State.NONE && queue(ClearcastApp.lib).isNotEmpty()) EditWorker.enqueue(this)
        super.onDestroy()
    }

    private fun progressNotification(text: String): Notification =
        Notification.Builder(this, CHANNEL_WORK)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(Words.of(R.string.work_note_editing_title))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent(this, null))
            .build()

    private fun notificationManager() = getSystemService(NOTIFICATION_SERVICE) as NotificationManager

    /** Whether to take the as-is backlog now ([take]), and what to remember it was taken for ([takenFor]): see [backlog]. */
    internal data class Backlog(val take: Boolean, val takenFor: String)

    companion object {
        const val CHANNEL_WORK = "work"
        const val CHANNEL_READY = "ready"
        private const val NOTE_WORK = 1
        @Volatile private var instance: WorkService? = null
        /** The episode being edited now. */
        val current get() = EditRunner.current

        /**
         * Episodes waiting to be edited, in the order Edit was tapped, except the one in the player, which goes first:
         * its transcript, muted words and cuts are wanted now. (One already being edited finishes first.)
         */
        fun queue(lib: app.clearcast.android.model.Library): List<Episode> {
            val due = lib.requested().filter { (it.retryAt ?: 0) <= System.currentTimeMillis() }
            val playing = ClearcastApp.player.ui.value.episodeId
            val i = due.indexOfFirst { it.id == playing }
            return if (i <= 0) due else listOf(due[i]) + due.filterIndexed { k, _ -> k != i }
        }

        /**
         * Waits for Wi-Fi: Download on Wi-Fi only is on, the phone isn't on Wi-Fi, and the episode still needs downloading
         * or would go to Groq to be transcribed (the audio, as big as the download). Cheap: rows call it while drawing.
         */
        fun heldForWifi(e: Episode): Boolean {
            val v = ClearcastApp.settings.v
            return waitsForWifi(v.wifiOnly, app.clearcast.android.feeds.Connection.wifi, e.isDownloaded, v.useGroq)
        }

        /**
         * The rule behind [heldForWifi], by itself. Playing isn't in it (Play streams on mobile data by design), nor is
         * transcribing on this phone, which sends nothing.
         */
        internal fun waitsForWifi(wifiOnly: Boolean, wifi: Boolean, downloaded: Boolean, usesGroq: Boolean): Boolean =
            wifiOnly && !wifi && (!downloaded || usesGroq)

        /**
         * A download or an upload to Groq that's under way must stop and wait: the same rule, asked all the way through
         * a transfer and not only when its episode was picked (from the Light Phone version's review, Dec 8). Either
         * transfer is what the rule holds an episode for, so here it comes down to the setting and the network, as they
         * are this moment.
         */
        fun transferHeld(): Boolean =
            waitsForWifi(ClearcastApp.settings.v.wifiOnly, app.clearcast.android.feeds.Connection.wifi, downloaded = false, usesGroq = true)

        /**
         * What can be worked on now: [queue] without the episodes waiting for Wi-Fi and, with no connection at all,
         * without those that need one. Each try used to fail at once and count, so a quarter of an hour without signal
         * left every queued episode "failed" for good, to be tried again by hand (from the Light Phone version's review,
         * Dec 8). The connection coming back starts the queue (Connection.watch, and [EditWorker]'s network condition).
         */
        fun runnable(lib: app.clearcast.android.model.Library): List<Episode> {
            val online = app.clearcast.android.feeds.Connection.online
            val usesGroq = ClearcastApp.settings.v.useGroq
            return canRun(queue(lib), online, { heldForWifi(it) }) { worksOffline(it.isDownloaded, usesGroq, EditRunner.wantsConnection(it.id)) }
        }

        /** The rule behind [runnable], by itself: not [held] for Wi-Fi, and with no connection only what [offline] says needs none. */
        internal fun <T> canRun(queue: List<T>, online: Boolean, held: (T) -> Boolean, offline: (T) -> Boolean): List<T> =
            queue.filter { !held(it) && (online || offline(it)) }

        /**
         * Whether an episode can be worked on with no connection. The Light Phone version picks nothing then; here a
         * downloaded episode that this phone transcribes itself needs none for that (the setting is called Offline), so
         * it goes on. One that has since been found to want a connection (the AI editor comes after the transcript)
         * waits for it ([EditRunner.wantsConnection]).
         */
        internal fun worksOffline(downloaded: Boolean, usesGroq: Boolean, wantsConnection: Boolean): Boolean =
            downloaded && !usesGroq && !wantsConnection

        /**
         * Whether a step that just broke did so because the network went: no connection at all, or, for a download or
         * an upload to Groq under way ([transfer]), Wi-Fi gone with Download on Wi-Fi only on ([transferHeld]). Then
         * nothing has failed and nothing is counted. Work on the phone itself isn't a transfer: Wi-Fi going is never why
         * that broke.
         */
        internal fun networkWent(online: Boolean, transfer: Boolean, transferHeld: Boolean): Boolean =
            !online || (transfer && transferHeld)

        /**
         * Both halves of AI editing work: something to write the transcript of a show in [language], and an editor to
         * decide the cuts.
         */
        fun aiReady(language: String? = null): Boolean {
            val s = ClearcastApp.settings.v
            val editor = if (s.editor == "gemini") s.geminiKey.isNotBlank() else ChatGPT.planAllowed(ChatGPT.session.value)
            return editor && transcribes(language)
        }

        /**
         * Whether a show in [language] (from its feed: "en-us", "pl") can be transcribed now. The speech model built into
         * the phone knows English only, so a show in another language needs Groq, which hears its own language; a show
         * that doesn't say counts as English.
         */
        fun transcribes(language: String?): Boolean {
            val s = ClearcastApp.settings.v
            return if (s.transcriber == "device") isEnglish(language) else s.groqKey.isNotBlank()
        }

        fun isEnglish(language: String?): Boolean =
            language.isNullOrBlank() || language.trim().lowercase(java.util.Locale.ROOT).let { it == "en" || it.startsWith("en-") || it.startsWith("en_") }

        /**
         * What a show's episodes need isn't set up yet: the AI, or for Transcript only, just the transcription. A show
         * in another language with on-phone transcription is handled as is until Groq is set up.
         */
        fun needsSetup(r: ShowRules, language: String? = null): Boolean = when {
            r.aiEnabled || r.scripture -> !aiReady(language)
            r.transcriptOnly -> !transcribes(language)
            else -> false
        }

        /**
         * The rules an episode is handled by now. Until its show's AI (or, for Transcript only, transcription) is set up,
         * it's handled as is, like any podcast player: downloaded, with the show's own chapters and transcript. The AI only adds.
         */
        fun rulesNow(r: ShowRules, language: String? = null): ShowRules =
            if (needsSetup(r, language)) r.withMode("asIs").copy(scripture = false) else r
        fun modeNow(e: Episode): String? = ClearcastApp.lib.podcast(e.podcastId)?.let { rulesNow(it.rules, it.language).mode }

        /**
         * The backlog is taken once per set-up, not once per start (from the Light Phone version's review, Dec 8).
         * [editPlain] used to run every time the app started: the five it took stopped being as-is once edited, so
         * each start took the next five, and ones that had failed were asked for again with their tries forgotten.
         * "Only the newest five" became the whole backlog, five at a time.
         *
         * [takenFor] is what's saved ([app.clearcast.android.model.Settings.plainBacklogFor]): the set-up the backlog
         * was last taken for, "ai=true,transcription=true". [aiReady] is an editor that works (a Gemini key, or a
         * ChatGPT sign-in with a plan) together with something to transcribe for it; [transcribes] is transcription by
         * itself (on this phone, or a Groq key), which is all a Transcript only show waits for. It's taken when
         * something is set up now that wasn't then. With nothing set up it's cleared, so setting up again later takes a
         * fresh five; losing only the editor forgets just that, so getting it back does too. Null is an install from
         * before this was saved: whatever it has set up took its backlog long ago, so it's noted without taking one more.
         */
        internal fun backlog(aiReady: Boolean, transcribes: Boolean, takenFor: String?): Backlog {
            if (!aiReady && !transcribes) return Backlog(false, "")
            val now = "ai=$aiReady,transcription=$transcribes"
            if (takenFor == null) return Backlog(false, now)
            val had = takenFor.split(',').toSet()
            return Backlog((aiReady && "ai=true" !in had) || (transcribes && "transcription=true" !in had), now)
        }

        /**
         * At start, and each time AI editing or transcription is set up or stops being: takes the backlog if it's due
         * ([backlog]).
         */
        fun setUpChanged() {
            val s = ClearcastApp.settings
            val was = s.plainBacklogFor
            val move = backlog(aiReady(), s.v.transcriptionReady, was)
            if (move.take) editPlain()
            // Saved after the asking, so an app closed in between takes the same five again, not none.
            if (move.takenFor != was) s.plainBacklogFor = move.takenFor
        }

        /**
         * Once setup is done, the episodes got as is in the meantime that haven't been played are edited: only the
         * newest [PLAIN_BACKLOG] from the last week, so setting up never sends a whole backlog at once (a free daily
         * allowance can be a handful of episodes). The rest stay as they are; Edit on an episode's page still edits one.
         * Called once per set-up ([setUpChanged]), never at every start.
         */
        fun editPlain() {
            val lib = ClearcastApp.lib
            val since = System.currentTimeMillis() - 7 * 86_400_000L
            lib.state.value.episodes.values.asSequence()
                // Not one you deleted (it was downloaded again), nor one hidden as explicit (review 6.3).
                .filter { it.plain && !it.played && !it.dismissed && !it.state.isBusy && it.pubDate >= since && !lib.hidesExplicit(it) }
                .filter { e -> lib.podcast(e.podcastId)?.let { p -> p.rules.mode != "asIs" && !needsSetup(p.rules, p.language) } == true }
                .sortedByDescending { it.pubDate }.take(PLAIN_BACKLOG).toList()
                .forEach { app.clearcast.android.Actions.requestEdit(it, quiet = true) }
        }

        /** How many episodes got as is before setup are edited once it's done. */
        const val PLAIN_BACKLOG = 5

        fun channels(ctx: Context) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(NotificationChannel(CHANNEL_WORK, Words.of(R.string.work_channel_editing), NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel(CHANNEL_READY, Words.of(R.string.work_channel_ready), NotificationManager.IMPORTANCE_DEFAULT))
        }

        fun openIntent(ctx: Context, episodeId: String?): PendingIntent {
            val i = Intent(ctx, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                if (episodeId != null) putExtra("episodeId", episodeId)
            }
            return PendingIntent.getActivity(ctx, episodeId?.hashCode() ?: 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }

        /**
         * Starts editing if anything is waiting: the foreground service when
         * Android allows it, otherwise (app closed, Android 12+) a background job.
         */
        fun kick(ctx: Context) {
            val lib = ClearcastApp.lib
            if (runnable(lib).isEmpty()) {
                // Only waiting for Wi-Fi, or for any connection: the background job runs once the phone has it, even
                // with the app closed.
                if (queue(lib).isNotEmpty()) EditWorker.enqueue(ctx)
                return
            }
            val i = Intent(ctx, WorkService::class.java)
            try {
                if (instance == null) ctx.startForegroundService(i) else ctx.startService(i)
            } catch (e: IllegalStateException) {
                // ForegroundServiceStartNotAllowedException: Clearcast isn't on screen.
                EditWorker.enqueue(ctx)
            }
        }

        fun restartIfOnDevice() = EditRunner.restartIfOnDevice()

        fun stop(id: String) = EditRunner.stop(id)
    }
}

/**
 * Edits in the background while Clearcast is closed (new episodes from
 * Auto-edit shows). Android gives a background job about ten minutes, enough
 * for the Groq path; anything unfinished waits in line and carries on next time.
 */
class EditWorker(ctx: Context, params: androidx.work.WorkerParameters) : androidx.work.CoroutineWorker(ctx, params) {
    override suspend fun doWork(): androidx.work.ListenableWorker.Result {
        if (app.clearcast.android.Move.state != app.clearcast.android.Move.State.NONE) return androidx.work.ListenableWorker.Result.success()
        // Android starts this job because the network is there. Asked afresh, so a queue that was waiting for it isn't
        // passed over on an old reading that hasn't caught up yet.
        app.clearcast.android.feeds.Connection.look(applicationContext)
        EditRunner.runQueue(applicationContext, wait = false) {}
        scheduleNextRetry(applicationContext)
        return androidx.work.ListenableWorker.Result.success()
    }

    companion object {
        /** Any network, or with Download on Wi-Fi only, an unmetered one (Android then waits for Wi-Fi itself). */
        private fun network() = if (ClearcastApp.settings.v.wifiOnly) androidx.work.NetworkType.UNMETERED else androidx.work.NetworkType.CONNECTED

        fun enqueue(ctx: Context) {
            val req = androidx.work.OneTimeWorkRequestBuilder<EditWorker>()
                .setConstraints(androidx.work.Constraints.Builder().setRequiredNetworkType(network()).build())
                .build()
            androidx.work.WorkManager.getInstance(ctx).enqueueUniqueWork("edits", androidx.work.ExistingWorkPolicy.KEEP, req)
        }

        /** After the queue runs: the soonest retry still waiting (others may have been due later) gets the job. */
        fun scheduleNextRetry(ctx: Context) {
            val now = System.currentTimeMillis()
            ClearcastApp.lib.requested().mapNotNull { it.retryAt?.takeIf { at -> at > now } }.minOrNull()?.let { enqueueRetry(ctx, it - now) }
        }

        /** Runs the queue again once a failed edit's quiet retry is due. */
        fun enqueueRetry(ctx: Context, delayMs: Long) {
            // One job for every waiting retry, so it's set for the soonest of them: a later one used to replace an
            // earlier one (a 1-minute retry pushed back by a midnight one, or the other way round, review 6.3).
            val now = System.currentTimeMillis()
            val soonest = ClearcastApp.lib.requested().mapNotNull { it.retryAt?.takeIf { at -> at > now } }.minOrNull()
            val wait = minOf(delayMs, soonest?.let { it - now } ?: delayMs).coerceAtLeast(0L)
            val req = androidx.work.OneTimeWorkRequestBuilder<EditWorker>()
                .setInitialDelay(wait + 2_000, java.util.concurrent.TimeUnit.MILLISECONDS)
                .setConstraints(androidx.work.Constraints.Builder().setRequiredNetworkType(network()).build())
                .build()
            androidx.work.WorkManager.getInstance(ctx).enqueueUniqueWork("edit-retry", androidx.work.ExistingWorkPolicy.REPLACE, req)
        }
    }
}
