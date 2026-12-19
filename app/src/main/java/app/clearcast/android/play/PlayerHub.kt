@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package app.clearcast.android.play

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.PlayerMessage
import androidx.media3.session.MediaSession
import app.clearcast.android.ClearcastApp
import app.clearcast.android.R
import app.clearcast.android.Words
import app.clearcast.android.model.Analysis
import app.clearcast.android.model.Chapter
import app.clearcast.android.model.Clock
import app.clearcast.android.model.Episode
import app.clearcast.android.model.Kinds
import app.clearcast.android.model.Line
import app.clearcast.android.model.Profanity
import app.clearcast.android.model.Segment
import app.clearcast.android.model.Span
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

/** A stretch playback jumps over. [kind] is the cut's kind ("ad", "themeSong"…), or null for a skipped chapter or fixed skip. */
data class Skip(val id: String, val start: Double, val end: Double, val label: String, val kind: String? = null) {
    /**
     * [label] as the listener sees it, in the phone's language. [label] itself stays in English: it's kept in the
     * show's lessons for the AI and sent to the Mac link. The player's own names ("intro", "outro", "sexual content",
     * a chapter switched off) are translated; a cut's name from its edit is shown as it is.
     */
    val shownLabel: String get() = when {
        label == SEXUAL -> Words.of(R.string.player_cut_sexual)
        label == INTRO -> Words.of(R.string.player_cut_intro)
        label == OUTRO -> Words.of(R.string.player_cut_outro)
        label.startsWith(CHAPTER_OPEN) && label.endsWith(CHAPTER_CLOSE) && label.length >= CHAPTER_OPEN.length + CHAPTER_CLOSE.length ->
            Words.of(R.string.player_cut_chapter, label.substring(CHAPTER_OPEN.length, label.length - CHAPTER_CLOSE.length))
        kind != null && label == app.clearcast.android.model.Kinds.saved(kind) -> app.clearcast.android.model.Kinds.short(kind)
        else -> label
    }

    /** [shownLabel] inside a sentence ("Skipped sponsor"): it starts small, except in German, where every noun is capitalised. */
    val inSentence: String get() = shownLabel.let { if (java.util.Locale.getDefault().language == "de") it else it.replaceFirstChar { c -> c.lowercase() } }

    companion object {
        /** The player's own labels, as saved and sent (English); [shownLabel] translates them. */
        internal const val INTRO = "intro"
        internal const val OUTRO = "outro"
        internal const val SEXUAL = "sexual content"
        internal const val CHAPTER_OPEN = "chapter “"
        internal const val CHAPTER_CLOSE = "”"
    }
}

/**
 * The one player in the app. Cuts are skipped with player messages placed at
 * each cut's start, so nothing polls; Smart Speed uses Media3's own silence
 * skipping. The UI's position updates only every few seconds, to spare the
 * E Ink screen.
 */
class PlayerHub(private val context: Context) {
    data class Ui(
        val episodeId: String? = null,
        val playing: Boolean = false,
        val position: Double = 0.0,
        val duration: Double = 0.0,
        val chapters: List<Chapter> = emptyList(),
        val skips: List<Skip> = emptyList(),
        val speed: Float = 1f,
        val lastSkip: String? = null,
        /** The cut [lastSkip] is about, for Play anyway. */
        val lastSkipId: String? = null,
        val sleepAt: Long? = null,
        val sleepEndOfEpisode: Boolean = false,
        /** Where "stop after this chapter" pauses. */
        val sleepChapterEnd: Double? = null,
        /** The sleep timer's time left while paused: it pauses with playback, so it's shown as it stands. */
        val sleepPausedLeft: Long? = null,
    ) {
        val sleepOn get() = sleepAt != null || sleepEndOfEpisode || sleepChapterEnd != null
        /** The sleep timer's time left in ms: as it stands while paused, counting down while playing. */
        fun sleepLeftMs(now: Long = System.currentTimeMillis()): Long? = sleepPausedLeft ?: sleepAt?.let { maxOf(0L, it - now) }
        val chapterIndex get() = chapters.indexOfLast { it.start <= position + 0.5 }.takeIf { it >= 0 }
        fun chapterRange(i: Int): Pair<Double, Double> = chapters[i].start to (chapters.getOrNull(i + 1)?.start ?: duration)
    }

    /**
     * Downloaded MP3s are seeked through an index of their own frames, not the bitrate their header implies. Shows that
     * stitch sponsor reads in keep the original's "Info" frame count, which can be seconds off: Media3 then takes a bitrate
     * slightly wrong (Diary of a CEO: 95.86 kbps for 96), and after every seek (resuming, a skipped cut, a tap on a line)
     * the audio was up to 0.15% of the way in away from where the player said, more than 7 s near the end of a long
     * episode. The transcript read behind or ahead by a line or two, and cuts and muted words moved with it (Nov 27).
     * Streams keep the usual seeking: indexing one would mean downloading it up to each seek.
     */
    private val exactLocalSeeking: androidx.media3.extractor.ExtractorsFactory = object : androidx.media3.extractor.ExtractorsFactory {
        private val local = androidx.media3.extractor.DefaultExtractorsFactory()
            .setMp3ExtractorFlags(androidx.media3.extractor.mp3.Mp3Extractor.FLAG_ENABLE_INDEX_SEEKING)
        private val web = androidx.media3.extractor.DefaultExtractorsFactory()
        override fun createExtractors() = web.createExtractors()
        override fun createExtractors(uri: android.net.Uri, responseHeaders: Map<String, List<String>>) =
            if (uri.scheme == "file") local.createExtractors(uri, responseHeaders) else web.createExtractors(uri, responseHeaders)
    }

    /** Voice Boost, a step in the player's own sound (VoiceBoost.kt); it does nothing until switched on. */
    private val boost = VoiceBoostProcessor().apply { on = ClearcastApp.settings.v.voiceBoost }

    val player: ExoPlayer = ExoPlayer.Builder(context, object : androidx.media3.exoplayer.DefaultRenderersFactory(context) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): androidx.media3.exoplayer.audio.AudioSink =
            androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .setAudioProcessorChain(BoostChain(boost))
                .build()
    })
        .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(), true)
        .setHandleAudioBecomingNoisy(true)
        // Keeps the CPU and Wi-Fi awake while playing with the screen off (held only while playing or buffering), so a
        // stream, a cut's seek or the next episode doesn't stall on the locked phone (review 3.6).
        .setWakeMode(C.WAKE_MODE_NETWORK)
        // Streaming (before the download is in): podcast links often redirect through trackers, some from http to
        // https, which ExoPlayer doesn't follow by default. Same User-Agent as the downloads.
        .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(context,
            DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setUserAgent(app.clearcast.android.feeds.Net.USER_AGENT)),
            exactLocalSeeking))
        .build()
    val ui = MutableStateFlow(Ui())


    /** What's loaded and whether it's playing: all a list row or the mini player needs, without [ui]'s every update. */
    data class Loaded(val episodeId: String? = null, val playing: Boolean = false)
    val loaded = MutableStateFlow(Loaded())

    /**
     * The media session lives as long as the app, not just the service, so
     * headphone buttons (AirPods, wired remotes) and the lock screen can
     * always play and pause, even after a long pause.
     */
    val session: MediaSession = MediaSession.Builder(context, Controls(player, this))
        .setSessionActivity(app.clearcast.android.edit.WorkService.openIntent(context, null))
        // Skip, chapters, speed and sleep from the Buttons app's volume and headset gestures.
        .setCallback(ButtonsCommands(this))
        .build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val main = Handler(Looper.getMainLooper())
    init { scope.launch(Dispatchers.Main.immediate) { ui.collect { loaded.value = Loaded(it.episodeId, it.playing) } } }
    private val loadingPublished = mutableSetOf<String>()
    private var messages = listOf<PlayerMessage>()
    /** Clean listening: a message at each swear word's start (mute) and end (sound back). */
    private var muteMessages = listOf<PlayerMessage>()
    private var mutes = listOf<Profanity.MuteWindow>()
    /** The audio [muteMessages] were made for. */
    private var mutesItem: MediaItem? = null
    /** Cuts let through with Play anyway, until another episode loads. */
    private val allowed = mutableSetOf<String>()
    private var ticker: Job? = null
    private var clearSkip: Job? = null
    private var sleepMessage: PlayerMessage? = null
    /** Sleep-timer time left while paused: the timer only counts down during playback. */
    private var sleepLeftWhilePaused: Long? = null
    private var fade: Job? = null
    private var sleepGain = 1f
    /** The chapter and spot at the last check, to tell listening on from jumping ahead. */
    private var trackChapter: Int? = null
    private var trackPos = 0.0

    init {
        player.addListener(object : Player.Listener {
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                applyMute(player.currentPosition / 1000.0)
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (playWhenReady) app.clearcast.android.Actions.cancelNotice()
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                // The sleep timer pauses with playback, as in Overcast.
                val u = ui.value
                if (!isPlaying && u.sleepAt != null) {
                    if (sleepLeftWhilePaused == null) sleepLeftWhilePaused = maxOf(0L, u.sleepAt - System.currentTimeMillis())
                    ui.value = u.copy(sleepPausedLeft = sleepLeftWhilePaused)
                    fade?.cancel(); sleepGain = 1f; applyMute(player.currentPosition / 1000.0)
                } else if (isPlaying && sleepLeftWhilePaused != null) {
                    ui.value = u.copy(sleepAt = System.currentTimeMillis() + sleepLeftWhilePaused!!, sleepPausedLeft = null)
                    sleepLeftWhilePaused = null
                }
                refresh()
                savePosition()
                if (!isPlaying) flushTallies()
                // Headphone buttons can start playback without the app; keep the background service up then too.
                if (isPlaying) { startService(); startTicker() }
            }

            /**
             * Playing from the web failed (no signal, a dead link). If the download is in by now, carry on from it
             * at the same spot; otherwise say so, instead of stopping without a word.
             */
            override fun onPlayerError(error: PlaybackException) {
                app.clearcast.android.model.Problems.note("Playback", error)
                val id = ui.value.episodeId ?: return
                val e = ClearcastApp.lib.episode(id) ?: return
                val file = ClearcastApp.lib.localFile(e)
                val streaming = isStreaming()
                if (streaming && file != null) return continueFromFile(e, file)
                savePosition()
                refresh()
                app.clearcast.android.ui.Feedback.show(Words.of(if (streaming) R.string.player_error_stream else R.string.player_error_play))
            }

            override fun onPlaybackStateChanged(state: Int) {
                // stop() empties the player, which reports "ended": not the end of the episode (that started the next one).
                if (stopping) return
                if (state == Player.STATE_ENDED) finished()
                // Stopped by something else (a media controller's stop) stays stopped until Play: every Play readies it
                // ([toggle], [resume], and Media3 for controllers). Readying it at once here looped on MuditaOS 2.0,
                // whose launcher clears a paused player's notification, which stopped it again (Kompakt 1.0.19).
            }
        })
    }

    // region Loading

    fun play(e: Episode, autoplay: Boolean = true) {
        app.clearcast.android.Actions.cancelNotice()
        // Pause first, always: the pause saves where the episode playing now got to. Loading the next one resets the
        // player to 0:00 at once, and without this, that 0:00 was saved onto the old episode (review 1.1).
        player.pause()
        val lib = ClearcastApp.lib
        // Downloaded: the file. Not yet: straight from the web while it downloads (no waiting to start).
        val uri = lib.localFile(e)?.let { android.net.Uri.fromFile(it) } ?: android.net.Uri.parse(e.audioUrl)
        sleepMessage?.cancel(); sleepMessage = null
        trackChapter = null
        if (ui.value.sleepChapterEnd != null) ui.value = ui.value.copy(sleepChapterEnd = null)
        val p = lib.podcast(e.podcastId)
        val meta = MediaMetadata.Builder().setTitle(e.title).setArtist(p?.title).setAlbumTitle(p?.title).build()
        player.setMediaItem(MediaItem.Builder().setUri(uri).setMediaId(e.id).setMediaMetadata(meta).build())
        player.prepare()
        if (ui.value.episodeId != e.id) allowed.clear()
        val speed = p?.rules?.speed ?: ClearcastApp.settings.v.speed
        player.playbackParameters = PlaybackParameters(speed)
        player.skipSilenceEnabled = ClearcastApp.settings.v.smartSpeed
        ui.value = ui.value.copy(episodeId = e.id, duration = e.duration ?: 0.0, speed = speed, lastSkip = null, lastSkipId = null)
        refreshSkips(e.id)
        loadPublished(e)
        // A spot saved inside a cut (or the very start, in an opening ad) opens just after it.
        val saved = if (e.played || (e.duration != null && e.position > e.duration - 5)) 0.0 else e.position
        val start = pastCuts(saved, JUMP_LEAD)
        player.seekTo((start * 1000).toLong())
        ui.value = ui.value.copy(position = start)
        applyMute(start)
        // Only when it plays: loaded paused (What's in it, or the last episode at start), it isn't "played" yet, so a
        // Cancel on What's in it shows the card again next time (the author, Nov 26), and opening the app writes nothing.
        // Pressing Play later saves the time through onIsPlayingChanged.
        if (autoplay) {
            lib.updateEpisode(e.id) { it.copy(lastPlayedAt = System.currentTimeMillis(), played = false) }
            startService(); player.play()
        }
        refresh()
    }

    /**
     * After a restart, loads the last episode paused, so the mini player is there as in Overcast. The mini player
     * shows it at once; its edit (cuts, chapters, muted words) is read off the main thread first, since reading it
     * there held up the first page by a fifth of a second.
     */
    fun restoreLast() {
        if (ui.value.episodeId != null) return
        val e = ClearcastApp.lib.data.episodes.values
            .filter { it.isDownloaded && !it.played && it.lastPlayedAt != null }
            .maxByOrNull { it.lastPlayedAt ?: 0 } ?: return
        ui.value = ui.value.copy(episodeId = e.id, duration = e.duration ?: 0.0, position = e.position)
        scope.launch {
            withContext(Dispatchers.Default) {
                ClearcastApp.lib.analysis(e.id)
                ClearcastApp.lib.published(e.id)
                mutesFor(e)
            }
            // Unless something was loaded meanwhile (Play in the mini player loads the episode itself).
            if (ui.value.episodeId != e.id || player.mediaItemCount > 0) return@launch
            ClearcastApp.lib.episode(e.id)?.let { play(it, autoplay = false) }
        }
    }

    /**
     * Keeps playback running with the app in the background. Started from the background (AirPods, a headphone
     * button, the lock screen), Android 12 refuses a plain start but allows a foreground one for media, so that's
     * the fallback; and if even that's refused, playback carries on rather than the app crashing.
     */
    private fun startService() {
        // Played from the app while Android would stop it off screen: offer to allow background play.
        if (ClearcastApp.resumed.value) BackgroundPlay.offer(context)
        val intent = Intent(context, PlaybackService::class.java)
        try {
            context.startService(intent)
        } catch (_: IllegalStateException) {
            runCatching { androidx.core.content.ContextCompat.startForegroundService(context, intent) }
                .onFailure {
                    android.util.Log.w("Clearcast", "Couldn't start the playback service from the background", it)
                    app.clearcast.android.model.Problems.note("Background playback start", it)
                }
        }
    }

    /** The app is back on screen: if playing, the service is (again) a foreground one, so it plays on off screen. */
    fun keepForeground() {
        if (!player.isPlaying) return
        PlaybackService.running?.keepForeground() ?: startService()
    }

    private fun isStreaming() = player.currentMediaItem?.localConfiguration?.uri?.scheme?.startsWith("http") == true

    /**
     * The download is in while this episode plays from the web: carry on from the file, at the same spot, as the
     * iPhone does. The edit is made from the file, and some shows put different ads into each copy
     * they hand out, so a streamed copy can run many seconds off the edit: its cuts, muted words and transcript
     * would land in the wrong places for as long as the stream played.
     */
    fun adoptDownload(episodeId: String) {
        if (ui.value.episodeId != episodeId || !isStreaming()) return
        val e = ClearcastApp.lib.episode(episodeId) ?: return
        continueFromFile(e, ClearcastApp.lib.localFile(e) ?: return)
    }

    private fun continueFromFile(e: Episode, file: File) {
        android.util.Log.i("Clearcast", "Carrying on from the downloaded copy at ${player.currentPosition / 1000} s")
        val go = player.playWhenReady
        player.setMediaItem(MediaItem.Builder().setUri(android.net.Uri.fromFile(file)).setMediaId(e.id)
            .setMediaMetadata(player.mediaMetadata).build(), player.currentPosition)
        player.prepare()
        if (go) player.play()
        // Loading the file drops the player's messages: "stop after this chapter" is set again (review 3.7).
        ui.value.sleepChapterEnd?.let { armChapterSleep(it) }
        refreshSkips(e.id)
    }

    /** Re-reads cuts and chapters (after an edit finishes or a switch changes). */
    fun refreshSkips(episodeId: String) {
        if (ui.value.episodeId != episodeId) return
        val e = ClearcastApp.lib.episode(episodeId) ?: return
        soonJob?.cancel()
        applySkips(skipsFor(e), chaptersFor(e))
        // Worked out already: at once. Otherwise off the main thread: over a long transcript it once took 7 s on the
        // Kompakt, and a tap on Play waited for it until Android closed the app. The words are muted from when it's
        // done, a moment later; until then this episode keeps the mutes it had (a new one has none yet).
        mutesJob?.cancel()
        cachedMutes(e)?.let { installMutes(episodeId, it); return }
        installMutes(episodeId, if (mutesEpisode == episodeId) mutes else emptyList())
        mutesJob = scope.launch {
            val worked = withContext(Dispatchers.Default) { mutesFor(e) }
            if (ui.value.episodeId == episodeId) installMutes(episodeId, worked)
        }
    }

    private var mutesJob: Job? = null
    /** The episode [mutes] belong to. */
    private var mutesEpisode: String? = null

    /** The player's mute points for [now], unless they're already set for this audio. */
    private fun installMutes(episodeId: String, now: List<Profanity.MuteWindow>) {
        mutesEpisode = episodeId
        // Loading the audio again (Play on the episode's page, or the download taking over from the stream) drops
        // the player's messages, so they're made again then too, not only when the words change: before, a second
        // load of the same episode left every swear word audible.
        val item = player.currentMediaItem
        if (now !== mutes || item !== mutesItem) {
            muteMessages.forEach { it.cancel() }
            mutes = now
            mutesItem = item
            // Each step sets the volume for its own moment: reading the position instead can come back a few
            // milliseconds early, which left a word at 15% volume (ducked, still heard) instead of silent.
            muteMessages = mutes.flatMap { it.edges() }.distinct().sorted().map { t ->
            player.createMessage { _, _ ->
                // Delivered a moment after it's due, through the main thread: a seek or skip in that moment means the
                // player is elsewhere, and this edge's volume (0 at a word) would stick there (review 3.1).
                val pos = player.currentPosition / 1000.0
                applyMute(if (kotlin.math.abs(pos - t) < 0.5) t else pos)
            }
                .setLooper(Looper.getMainLooper())
                .setPosition((t * 1000).toLong())
                .setDeleteAfterDelivery(false)
                .send()
            }
        }
        applyMute(player.currentPosition / 1000.0)
    }

    private var soonJob: Job? = null

    /**
     * After a chapter tick: the cuts once the taps stop, worked out off the main thread. A tick changes no
     * mute windows, and the playing audio isn't touched (no seek, no prepare).
     */
    fun refreshSkipsSoon(episodeId: String) {
        soonJob?.cancel()
        soonJob = scope.launch {
            delay(300)
            if (ui.value.episodeId != episodeId) return@launch
            val e = ClearcastApp.lib.episode(episodeId) ?: return@launch
            val (skips, chapters) = withContext(Dispatchers.Default) { skipsFor(e) to chaptersFor(e) }
            if (ui.value.episodeId != episodeId) return@launch
            applySkips(skips, chapters)
        }
    }

    private fun applySkips(skips: List<Skip>, chapters: List<Chapter>) {
        messages.forEach { it.cancel() }
        messages = skips.map { s ->
            player.createMessage { _, _ -> main.post { jumped(s) } }
                .setLooper(Looper.getMainLooper())
                .setPosition((s.start * 1000).toLong())
                .setDeleteAfterDelivery(false)
                .send()
        }
        ui.value = ui.value.copy(chapters = chapters, skips = skips)
    }

    private fun jumped(s: Skip) {
        // Still a cut: one switched off a moment before its message came in is left to play (review 8.4).
        if (s.id in allowed || ui.value.skips.none { it.id == s.id }) return
        // Only when playback reaches the cut's start, not after a deliberate seek into it.
        val pos = player.currentPosition / 1000.0
        if (pos < s.start - 1 || pos >= s.end) return
        val to = pastCuts(s.start)
        player.seekTo((to * 1000).toLong())
        applyMute(to)
        // "Stop after this chapter" whose end was inside the cut (an ad running past a chapter start): stop here, not
        // play on past it (review 3.7).
        ui.value.sleepChapterEnd?.let { end -> if (end > pos - 1 && end <= to) sleepAtChapterEnd() }
        pendingSaved += to - s.start
        showSkipped(s, to)
        refresh()
        trackListening()
    }

    /** "Skipped ad · 1:20" under the controls for a while, with Play anyway. */
    private fun showSkipped(s: Skip, to: Double) {
        ui.value = ui.value.copy(lastSkip = Words.of(R.string.player_skipped_line,
            s.inSentence, Clock.format(to - s.start)), lastSkipId = s.id)
        clearSkip?.cancel()
        // Long enough to reach for Play anyway on the Kompakt.
        clearSkip = scope.launch { delay(30_000); ui.value = ui.value.copy(lastSkip = null, lastSkipId = null) }
    }

    /**
     * The cut being skipped at [t], if any (not one let through with Play
     * anyway). A jump uses a [lead]: cuts sit in the pause just after a line
     * or chapter starts, so landing a moment before one counts as landing in it.
     */
    private fun cutAt(t: Double, lead: Double = 0.05): Skip? =
        ui.value.skips.firstOrNull { it.id !in allowed && it.start - lead <= t && t < it.end }

    /** Where playback picks up after the cut at [t] (with [lead], as in [cutAt]), and any cut straight after it. */
    private fun pastCuts(t: Double, lead: Double = 0.05): Double {
        var at = t
        var c = cutAt(at, lead)
        while (c != null && c.end > at) {
            at = c.end
            c = cutAt(at)
        }
        return at
    }

    fun skipsFor(e: Episode): List<Skip> {
        val lib = ClearcastApp.lib
        val rules = lib.podcast(e.podcastId)?.rules ?: return emptyList()
        val a = lib.analysis(e.id)
        // An edit without a transcript may not know the length; the feed or the player does.
        // The player's length only for the episode it holds: another episode's cuts were counted from it (review 8.4).
        val duration = a?.duration?.takeIf { it > 0 } ?: e.duration ?: ui.value.duration.takeIf { e.id == ui.value.episodeId } ?: 0.0
        val out = mutableListOf<Skip>()
        if (ClearcastApp.settings.v.autoSkip) {
            if (rules.skipIntroSeconds > 0) out += Skip("rule-intro", 0.0, rules.skipIntroSeconds, Skip.INTRO, "intro")
            if (rules.skipOutroSeconds > 0 && duration > rules.skipOutroSeconds) out += Skip("rule-outro", duration - rules.skipOutroSeconds, duration, Skip.OUTRO, "outro")
            if (rules.aiEnabled && !rules.chaptersOnly) for (s in a?.segments ?: emptyList()) {
                if (!s.isSkipped(rules) || !s.worthCutting(duration)) continue
                out += Skip(s.id, musicStart(s, a?.transcript ?: emptyList()), s.end, s.shortLabel, s.kind)
            }
        }
        // Clean listening: sexual content is skipped like a cut (with Play anyway), whatever Skip cuts says.
        if (a != null && ClearcastApp.settings.v.skipSexual && app.clearcast.android.Actions.isClean(e)) {
            for ((k, s) in a.sexual.withIndex()) out += Skip("sexual-$k", s.start, s.end, Skip.SEXUAL, "sexual")
        }
        val chapters = chaptersFor(e)
        for (start in a?.disabledChapterStarts ?: emptyList()) {
            val i = chapters.indexOfFirst { kotlin.math.abs(it.start - start) < 0.5 }
            if (i < 0) continue
            out += Skip("chapter-$i", chapters[i].start, chapters.getOrNull(i + 1)?.start ?: duration, Skip.CHAPTER_OPEN + chapters[i].title + Skip.CHAPTER_CLOSE)
        }
        out += bridges(out)
        return out.sortedBy { it.start }
    }

    /**
     * Music or a sting before an ad has no transcript lines, so the AI's cut
     * starts at the ad's first words and the music plays first. When nobody
     * speaks for a while right before an ad, the cut starts where the speech stopped.
     */
    private fun musicStart(s: Segment, transcript: List<Line>): Double {
        if (s.kind !in setOf("ad", "selfPromotion", "themeSong")) return s.start
        val prev = transcript.lastOrNull { it.start < s.start - 0.3 } ?: return s.start
        val gap = s.start - prev.end
        return if (gap > 1.5 && gap < 30) maxOf(prev.end + 0.25, s.start - gap) else s.start
    }

    /** A few seconds between two cuts are almost always the tail of one ad or the sting before the next: cut them too. */
    private fun bridges(cuts: List<Skip>): List<Skip> {
        val out = mutableListOf<Skip>()
        var end = Double.NEGATIVE_INFINITY
        var last: Skip? = null
        for (c in cuts.sortedBy { it.start }) {
            val l = last
            if (l != null && c.start > end && c.start - end < 5) out += Skip("bridge-${(end * 10).toInt()}", end, c.start, l.label, l.kind)
            if (c.end > end) { end = c.end; last = c }
        }
        return out
    }

    /** Clean listening: where to mute. Exact with word-timed transcripts, estimated within each line otherwise. */
    /** An episode's mute windows (worked out if need be, which takes a while over a long transcript: any thread). */
    fun mutesFor(e: Episode): List<Profanity.MuteWindow> {
        if (!app.clearcast.android.Actions.isClean(e)) return emptyList()
        val a = ClearcastApp.lib.analysis(e.id) ?: return emptyList()
        cachedMutes(e.id, a)?.let { return it }
        val from = mutesFrom(a)
        return Profanity.windows(a, ClearcastApp.settings.v.muteGodsName).also { synchronized(mutesMade) { mutesMade[e.id] = from to it } }
    }

    /** An episode's mute windows if they're already worked out for what they're made from now; else null. */
    fun cachedMutes(e: Episode): List<Profanity.MuteWindow>? {
        if (!app.clearcast.android.Actions.isClean(e)) return emptyList()
        val a = ClearcastApp.lib.analysisIfLoaded(e.id) ?: return null
        return cachedMutes(e.id, a)
    }

    private fun cachedMutes(id: String, a: Analysis): List<Profanity.MuteWindow>? {
        val from = mutesFrom(a)
        val (was, windows) = synchronized(mutesMade) { mutesMade[id] } ?: return null
        return windows.takeIf { was.size == from.size && was.indices.all { was[it] === from[it] || was[it] == from[it] && from[it] !is List<*> } }
    }

    // Kept until what they're made from changes (a chapter tick copies the analysis but not its transcript).
    private fun mutesFrom(a: Analysis) = listOf(a.episodeId, a.wordTimings, a.transcript, a.explicitTimes, a.vainTimes, a.profanityTimingVersion, ClearcastApp.settings.v.muteGodsName)

    /** The last few episodes' mutes (the playing one, and pages opened): newest last, four at most. */
    private val mutesMade = object : LinkedHashMap<String, Pair<List<Any?>, List<Profanity.MuteWindow>>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<List<Any?>, List<Profanity.MuteWindow>>>?) = size > 4
    }

    /** Silent inside a swear word, full volume elsewhere (after a seek, the messages alone can't tell). */
    private fun applyMute(t: Double) {
        val v = sleepGain * (mutes.minOfOrNull { it.gain(t) } ?: 1f)
        // In the system log, so a phone on USB shows each word going quiet (adb logcat -s Clearcast).
        if ((v == 0f) != (player.volume == 0f)) android.util.Log.d("Clearcast", (if (v == 0f) "Muted at %.2f s" else "Sound back at %.2f s").format(t))
        // A word going quiet as it plays (not the sleep timer's fade) counts toward the tally, once it's quiet.
        val counts = v == 0f && player.volume != 0f && player.isPlaying && mutes.any { it.gain(t) == 0f }
        player.volume = v
        if (counts) pendingWords++
    }

    // The tallies (Settings › About) are added up here and saved now and then: saving each muted word or skipped cut
    // rewrote every setting and redrew everything that reads settings, mid-playback (review 8.2).
    private var pendingWords = 0
    private var pendingSaved = 0.0

    private fun flushTallies() {
        if (pendingWords == 0 && pendingSaved == 0.0) return
        val words = pendingWords
        val saved = pendingSaved
        pendingWords = 0
        pendingSaved = 0.0
        ClearcastApp.settings.update { it.copy(wordsMuted = it.wordsMuted + words, timeSaved = it.timeSaved + saved) }
    }

    /**
     * An intro, theme or outro playing now that isn't being cut, for the Skip
     * Intro button (at least 8 s long, and not in its last 2 s).
     */
    fun skippableIntro(t: Double): Segment? {
        val id = ui.value.episodeId ?: return null
        val a = ClearcastApp.lib.analysis(id) ?: return null
        val cutting = ui.value.skips.map { it.id }.toSet() - allowed
        return a.segments.firstOrNull { s ->
            s.kind in setOf("intro", "themeSong", "outro") && s.start <= t && t < s.end - 2 && s.duration >= 8 && s.id !in cutting
        }
    }

    fun chaptersFor(e: Episode): List<Chapter> {
        val lib = ClearcastApp.lib
        val mode = lib.podcast(e.podcastId)?.rules?.chapterMode ?: "whenMissing"
        return lib.shown(e.id)?.chapters(mode) ?: emptyList()
    }

    /**
     * The show's own chapters (its chapters file, else the MP3's ID3 tag, read from the web if it isn't
     * downloaded) and transcript, fetched once the first time an episode plays, so they're there
     * before any download or edit.
     */
    private fun loadPublished(e: Episode) {
        val lib = ClearcastApp.lib
        if (lib.published(e.id) != null || loadingPublished.contains(e.id)) return
        lib.analysis(e.id)?.let { if (it.showChapters.isNotEmpty() && it.transcript.isNotEmpty()) return }
        loadingPublished += e.id
        scope.launch {
            val p = withContext(Dispatchers.IO) {
                val chapters = e.chaptersUrl?.let { url -> runCatching { app.clearcast.android.feeds.FeedChapters.fetch(url) }.getOrNull() }
                    ?.takeIf { it.isNotEmpty() }
                    ?: lib.localFile(e)?.let { app.clearcast.android.feeds.MP3Chapters.read(it) }
                    ?: app.clearcast.android.feeds.MP3Chapters.readRemote(e.audioUrl)
                val transcript = if (e.transcripts.isEmpty()) emptyList() else
                    app.clearcast.android.feeds.PublishedTranscript.fetch(e.transcripts).orEmpty()
                app.clearcast.android.feeds.PublishedTranscript.withSpeakers(app.clearcast.android.model.Published(chapters, transcript))
            }
            loadingPublished -= e.id
            // Checked against the real length once the player knows it: inserted ads shift a transcript's times.
            val real = if (ui.value.episodeId == e.id && player.duration > 0) player.duration / 1000.0 else 0.0
            val length = real.takeIf { it > 0 } ?: e.duration ?: 0.0
            val fitted = if (length > 0 && !app.clearcast.android.feeds.PublishedTranscript.fits(p.transcript, length)) p.copy(transcript = emptyList()) else p
            lib.savePublished(e.id, fitted)
            refreshSkips(e.id)
        }
    }

    // endregion

    // region Transport

    /** Plays on from where it is, readying the player first if something stopped it. */
    fun resume() {
        if (player.playbackState == Player.STATE_IDLE && player.mediaItemCount > 0) player.prepare()
        player.play()
    }

    fun toggle() {
        if (player.isPlaying) return player.pause()
        // Nothing loaded in the player (only shown in the mini player): load it again.
        if (player.mediaItemCount == 0) {
            ui.value.episodeId?.let { ClearcastApp.lib.episode(it) }?.let { play(it) }
            return
        }
        // Idle (stopped, or after an error) or at the very end, the player won't start until it's readied.
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
        startService()
        player.play()
    }

    /**
     * Jumps to a spot. Landing in a cut skips past it, with Play anyway in
     * the feedback bar (so a chapter that opens with an ad starts after it).
     */
    fun seek(seconds: Double) {
        val t = seconds.coerceAtLeast(0.0)
        val cut = cutAt(t, JUMP_LEAD)
        val to = if (cut != null) pastCuts(t, JUMP_LEAD) else t
        player.seekTo((to * 1000).toLong())
        applyMute(to)
        if (cut != null) {
            showSkipped(cut, to)
            app.clearcast.android.ui.Feedback.show(Words.of(R.string.player_skipped, cut.inSentence), 6,
                Words.of(R.string.player_play_anyway)) { playCut(cut.id) }
        }
        refresh()
        // A jump you made yourself: chapters it passes over weren't heard.
        trackChapter = ui.value.chapterIndex
        trackPos = ui.value.position
        // Remember the spot even when paused, so a restart picks up here.
        if (!player.isPlaying) savePosition()
    }

    /**
     * Back or ahead by that much of what you hear: cuts don't count, so +30
     * is 30 seconds of the show even with an ad in between.
     */
    fun skipBy(seconds: Int) {
        val cuts = ui.value.skips.filter { it.id !in allowed }.map { it.start to it.end }
        val from = player.currentPosition / 1000.0
        val t = skipTarget(cuts, from, seconds.toDouble())
        // Not past the end (when the length is known yet).
        val to = if (ui.value.duration > 1) t.coerceIn(0.0, ui.value.duration - 1) else t.coerceAtLeast(0.0)
        // Quietly: stepping over a cut isn't news. Going back, no lead: landing just before a cut's start would bounce
        // forward over it again.
        val lead = if (seconds < 0) 0.0 else 0.05
        val to2 = if (cutAt(to, lead) != null) pastCuts(to, lead) else to
        player.seekTo((to2 * 1000).toLong())
        applyMute(to2)
        if (seconds > 0) ui.value.episodeId?.let { app.clearcast.android.Learn.skippedAhead(it, from, to2) }
        refresh()
        trackChapter = ui.value.chapterIndex
        trackPos = ui.value.position
        if (!player.isPlaying) savePosition()
    }

    /** Plays a cut after all (Play anyway), from its start. */
    fun playCut(id: String) {
        val s = ui.value.skips.firstOrNull { it.id == id } ?: return
        // Hearing sexual content once is a Clean listening choice, not a lesson about what to cut.
        if (s.kind != "sexual") ui.value.episodeId?.let { app.clearcast.android.Learn.keptCut(it, s) }
        allowed += id
        player.seekTo((s.start * 1000).toLong())
        applyMute(s.start)
        ui.value = ui.value.copy(lastSkip = null, lastSkipId = null)
        refresh()
        if (!player.isPlaying) toggle()
    }

    fun nextChapter() {
        refresh() // the live position: ui's can be 5 s old, and Next could restart the chapter just begun (review 8.3)
        val u = ui.value
        val i = (u.chapterIndex ?: -1) + 1
        if (i < u.chapters.size) seek(u.chapters[i].start)
    }

    fun setSpeed(s: Float) {
        player.playbackParameters = PlaybackParameters(s)
        ui.value = ui.value.copy(speed = s)
    }

    fun setSmartSpeed(on: Boolean) {
        player.skipSilenceEnabled = on
    }

    /** Voice Boost on or off, heard within a moment: the sound already on its way to the speaker plays out first. */
    fun setVoiceBoost(on: Boolean) {
        boost.on = on
    }

    fun setSleep(minutes: Int?, endOfEpisode: Boolean = false) {
        sleepMessage?.cancel(); sleepMessage = null
        fade?.cancel(); sleepGain = 1f; applyMute(player.currentPosition / 1000.0)
        // Set while paused, it waits for Play like a timer that was running: it pauses with playback (review 8.4).
        val left = minutes?.let { it * 60_000L }
        sleepLeftWhilePaused = if (left != null && !player.isPlaying) left else null
        ui.value = ui.value.copy(sleepAt = left?.let { System.currentTimeMillis() + it }, sleepPausedLeft = sleepLeftWhilePaused,
            sleepEndOfEpisode = endOfEpisode, sleepChapterEnd = null)
    }

    /** Pauses exactly where the current chapter ends. */
    fun setSleepEndOfChapter() {
        setSleep(null)
        // The live position: ui's is up to 5 s old, and in a chapter's first seconds that picked the chapter before,
        // whose end had passed, so it played on all night (review 3.7).
        refresh()
        val u = ui.value
        val i = u.chapterIndex ?: return setSleep(null, endOfEpisode = true)
        val end = u.chapterRange(i).second
        if (end >= u.duration - 1) return setSleep(null, endOfEpisode = true)
        armChapterSleep(end)
        ui.value = ui.value.copy(sleepChapterEnd = end)
    }

    /** Pauses when playback reaches [end] (stop after this chapter). */
    private fun armChapterSleep(end: Double) {
        sleepMessage?.cancel()
        sleepMessage = player.createMessage { _, _ ->
            main.post { sleepAtChapterEnd() }
        }.setLooper(Looper.getMainLooper()).setPosition((end * 1000).toLong()).setDeleteAfterDelivery(true).send()
    }

    private fun sleepAtChapterEnd() {
        player.pause()
        sleepMessage?.cancel()
        ui.value = ui.value.copy(sleepChapterEnd = null)
        sleepMessage = null
    }

    /** True inside [stop], so the player's own state changes there are ignored. */
    private var stopping = false

    fun stop() {
        app.clearcast.android.Actions.cancelNotice()
        savePosition()
        flushTallies()
        stopping = true
        try {
            player.stop()
            player.clearMediaItems()
        } finally {
            stopping = false
        }
        messages.forEach { it.cancel() }
        muteMessages.forEach { it.cancel() }; muteMessages = emptyList(); mutes = emptyList()
        allowed.clear()
        sleepMessage?.cancel(); sleepMessage = null
        sleepLeftWhilePaused = null
        fade?.cancel(); sleepGain = 1f; applyMute(player.currentPosition / 1000.0)
        ui.value = Ui()
    }

    // endregion

    private fun startTicker() {
        ticker?.cancel()
        ticker = scope.launch {
            var ticks = 0
            while (isActive && player.isPlaying) {
                delay(5_000)
                refresh()
                trackListening()
                // The spot is saved every 30 s while playing (and on every pause and seek).
                if (++ticks % 6 == 0) { savePosition(); flushTallies() }
                ui.value.sleepAt?.let { at -> if (at - System.currentTimeMillis() <= FADE_MS && fade?.isActive != true) fadeOutAndPause(at) }
            }
        }
    }

    /** The sleep timer's last seconds: the voice fades away, then playback pauses. */
    private fun fadeOutAndPause(at: Long) {
        fade = scope.launch {
            while (isActive) {
                val left = at - System.currentTimeMillis()
                if (left <= 0) break
                sleepGain = (left.toFloat() / FADE_MS).coerceIn(0f, 1f)
                applyMute(player.currentPosition / 1000.0)
                delay(250)
            }
            if (!isActive) return@launch
            player.pause()
            sleepGain = 1f; applyMute(player.currentPosition / 1000.0)
            sleepLeftWhilePaused = null
            ui.value = ui.value.copy(sleepAt = null, sleepPausedLeft = null)
        }
    }

    fun refresh() {
        val d = player.duration.takeIf { it != C.TIME_UNSET }?.div(1000.0) ?: ui.value.duration
        val learned = ui.value.duration <= 1 && d > 1
        ui.value = ui.value.copy(playing = player.isPlaying, position = player.currentPosition / 1000.0, duration = d)
        // A stream whose feed gave no length: now it's known, rules that count from the end (skip outro) apply.
        if (learned) ui.value.episodeId?.let { refreshSkips(it) }
    }

    private fun savePosition() {
        val id = ui.value.episodeId ?: return
        // Mid-switch the player already holds the next episode (at 0:00): never save its place onto this one.
        if (player.currentMediaItem?.mediaId != id) return
        val pos = player.currentPosition / 1000.0
        ClearcastApp.lib.updateEpisode(id) { it.copy(position = pos, lastPlayedAt = System.currentTimeMillis()) }
    }

    /**
     * At the end of an episode: it's marked played, and the next ready one
     * from My Feed (in its sort order) plays, or waits paused in the mini
     * player when continuous playback is off. The player clears if there's none.
     */
    private fun finished() {
        val id = ui.value.episodeId ?: return
        // Played to the end: the last chapter was heard too.
        trackChapter?.let { if (it == ui.value.chapters.lastIndex) markHeard(it) }
        val lib = ClearcastApp.lib
        val title = lib.episode(id)?.title ?: ""
        lib.markPlayed(id, true)
        // "Stop after this episode" means stop, even with continuous playback on.
        val sleepAfter = ui.value.sleepEndOfEpisode
        ui.value = ui.value.copy(sleepEndOfEpisode = false)
        val settings = ClearcastApp.settings.v
        // A playlist started with its Play button plays through, in its order, with or without "Play the next episode"
        // (the author, Nov 26); it streams what isn't downloaded yet. Pressing Play on anything else ends it (Actions.play).
        val queue = lib.data.upNext
        val queued = queue.firstNotNullOfOrNull { q -> lib.episode(q)?.takeIf { it.id != id && !it.played && !it.dismissed } }
        if (queued != null) {
            lib.edit { d -> d.copy(upNext = d.upNext.drop(d.upNext.indexOf(queued.id) + 1)) }
            if (!queued.state.isDone && !queued.state.isBusy && !queued.editRequested) app.clearcast.android.Actions.requestEdit(queued, quiet = true)
            play(queued, autoplay = !sleepAfter)
            app.clearcast.android.ui.Feedback.show(Words.of(if (!sleepAfter) R.string.player_playing_next else R.string.player_up_next, queued.title), 6)
            return
        }
        if (queue.isNotEmpty()) lib.edit { it.copy(upNext = emptyList()) }
        val next = lib.sortFeed(lib.myFeed().filter { it.id != id && it.isDownloaded && it.state.isDone }, settings.feedSort).firstOrNull()
            ?: lib.myFeed().firstOrNull { it.id != id && it.isDownloaded }
        if (next != null) {
            val go = settings.continuousPlayback && next.state.isDone && !sleepAfter
            play(next, autoplay = go)
            app.clearcast.android.ui.Feedback.show(Words.of(if (go) R.string.player_playing_next else R.string.player_up_next, next.title), 6)
        } else {
            stop()
            app.clearcast.android.ui.Feedback.show(Words.of(R.string.player_finished))
        }
    }

    fun file(e: Episode): File? = ClearcastApp.lib.localFile(e)

    /**
     * Marks a chapter heard when playback moves on from it by itself (not by
     * your own jump). Chapters skipped on the way (unticked ones) aren't.
     */
    private fun trackListening() {
        val u = ui.value
        val i = u.chapterIndex
        val prev = trackChapter
        if (prev != null && i != null && i > prev && u.position >= trackPos) markHeard(prev)
        trackChapter = i
        trackPos = u.position
    }

    private fun markHeard(i: Int) {
        val id = ui.value.episodeId ?: return
        val start = ui.value.chapters.getOrNull(i)?.start ?: return
        ClearcastApp.lib.updateEpisode(id) { e ->
            if (e.heardChapters.any { kotlin.math.abs(it - start) < 0.5 }) e else e.copy(heardChapters = e.heardChapters + start)
        }
    }

    companion object {
        private const val FADE_MS = 10_000L
        /** How far before a cut a jump may land and still count as landing in it. */
        private const val JUMP_LEAD = 1.5

        /**
         * Where a skip of [seconds] (back when negative) from [from] lands, counting only time that isn't cut: [cuts]
         * (start to end) are stepped over as if they weren't there. Cuts that overlap or nest (an unticked chapter
         * around an ad) count as one; skipping back from just after one used to land inside it and bounce forward
         * again, every time (review 3.2).
         */
        internal fun skipTarget(cuts: List<Pair<Double, Double>>, from: Double, seconds: Double): Double {
            val merged = mergeCuts(cuts)
            var t = from
            var left = kotlin.math.abs(seconds)
            if (seconds > 0) {
                while (left > 0) {
                    val next = merged.firstOrNull { it.second > t }
                    if (next == null || next.first >= t + left) { t += left; break }
                    if (next.first > t) left -= next.first - t
                    t = next.second
                }
            } else {
                while (left > 0) {
                    val prev = merged.lastOrNull { it.first < t }
                    if (prev == null || prev.second <= t - left) { t -= left; break }
                    if (prev.second < t) left -= t - prev.second
                    t = prev.first
                }
            }
            return t
        }

        /** [cuts] as separate, sorted stretches: overlapping or touching ones joined. */
        internal fun mergeCuts(cuts: List<Pair<Double, Double>>): List<Pair<Double, Double>> {
            val out = mutableListOf<Pair<Double, Double>>()
            for (c in cuts.filter { it.second > it.first }.sortedBy { it.first }) {
                val last = out.lastOrNull()
                if (last != null && c.first <= last.second) out[out.size - 1] = last.first to maxOf(last.second, c.second)
                else out += c
            }
            return out
        }
    }
}
