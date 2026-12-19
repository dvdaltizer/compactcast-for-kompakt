package app.clearcast.android

import app.clearcast.android.model.mode
import android.app.Application
import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.clearcast.android.edit.ChatGPT
import app.clearcast.android.edit.WorkService
import app.clearcast.android.feeds.Connection
import app.clearcast.android.model.EditState
import app.clearcast.android.model.Episode
import app.clearcast.android.model.Library
import app.clearcast.android.model.Problems
import app.clearcast.android.model.Settings
import app.clearcast.android.model.SnipStore
import app.clearcast.android.model.waitingForWork
import app.clearcast.android.play.PlayerHub
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class ClearcastApp : Application() {
    /**
     * On a full phone WorkManager's own little database refuses to open, on a thread of its own, and that took Clearcast
     * down at every start: no way in to delete a download and make room. Refreshes just wait instead. It's set here, not in
     * onCreate, because WorkManager starts before that.
     */
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(base)
        val others = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            if (thread.name.startsWith("WM.task") && e is android.database.SQLException) android.util.Log.w("Clearcast", "WorkManager stopped", e)
            else others?.uncaughtException(thread, e)
        }
    }

    override fun onCreate() {
        super.onCreate()
        Startup.mark("app")
        app = this
        // The app's words, in the phone's language (Words.kt), before anything can show or note one.
        Words.resources = resources
        // First, so a crash while starting up is kept for Report a problem too.
        Problems.install(this)
        // Moving the library in from the old package name, or moved out to the new one: nothing else starts (Move.kt).
        Move.state = Move.check(this)
        if (Move.state == Move.State.NONE) start()
    }

    /** Everything the app runs: the library, settings, player and background work. After a move, called once it's in. */
    fun start() {
        // The library takes a third of a second to read on the Kompakt: the player gets ready alongside it.
        val reading = kotlin.concurrent.thread(name = "Library") { lib = Library(this); Startup.mark("library") }
        settings = Settings(this)
        // The ChatGPT sign-in's tokens too (review 4.3).
        Problems.secrets = {
            settings.v.let { listOf(it.groqKey, it.geminiKey, it.notionKey, it.readwiseKey) } +
                listOfNotNull(ChatGPT.session.value?.accessToken, ChatGPT.session.value?.refreshToken)
        }
        snips = SnipStore(filesDir)
        player = PlayerHub(this)
        Startup.mark("player")
        reading.join()
        ChatGPT.load()
        WorkService.channels(this)
        lib.explicitHidden = { settings.v.hideExplicit }
        lib.onNewEpisodes = { eps -> autoEdit(eps) }
        // A hidden explicit episode isn't downloaded or edited by itself: it wouldn't be listed anywhere to play.
        lib.onFollowed = { e -> if (!lib.hidesExplicit(e)) Actions.requestEdit(e, quiet = true) }
        // Marked played with its download, transcript or edit unfinished: that work stops (it's no longer asked for).
        lib.onNotWanted = { id -> WorkService.stop(id) }
        scheduleRefresh(this)
        lib.cleanUp(keep = null)
        // Christian shows: episodes edited before scripture was found verse by verse are checked again. Off the main
        // thread: it reads every downloaded episode's edit, which held up the first page by a quarter of a second.
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
            for (p in lib.shows().filter { it.rules.scripture }) Actions.findScripture(p.id)
        }
        // Download on Wi-Fi only: what waited on mobile data starts by itself when Wi-Fi comes back. And what waited
        // with no connection at all starts when there's one again.
        Connection.watch(this) { WorkService.kick(this) }
        // Edits that were waiting or running when the app closed pick up again.
        WorkService.kick(this)
        Startup.mark("app ready")
        // Once AI editing or transcription is set up (a key saved, a sign-in), the newest few episodes got as is
        // meanwhile are edited: once per set-up, which is remembered. It used to be done at every start as well, so
        // "only the newest 5" took five more each time the app was opened (from the Light Phone version's review,
        // Dec 8). The first value is the start's own, when a set-up whose backlog has been taken changes nothing
        // ([WorkService.setUpChanged]).
        kotlinx.coroutines.MainScope().launch {
            kotlinx.coroutines.flow.combine(settings.values, ChatGPT.session) { v, _ -> WorkService.aiReady() to v.transcriptionReady }
                .distinctUntilChanged().collect { WorkService.setUpChanged(); WorkService.kick(this@ClearcastApp) }
        }
        // Download on Wi-Fi only switched off on mobile data: what was waiting starts now.
        kotlinx.coroutines.MainScope().launch {
            settings.values.map { it.wifiOnly }.distinctUntilChanged().drop(1).collect { WorkService.kick(this@ClearcastApp) }
        }
    }

    /** Edits new releases of Auto-edit shows, newest first, while the show is under its My Feed limit. */
    private fun autoEdit(eps: List<Episode>) {
        val week = System.currentTimeMillis() - 7L * 86_400_000
        for (e in eps.sortedByDescending { it.pubDate }) {
            if (e.pubDate < week || lib.hidesExplicit(e)) continue
            val p = lib.podcast(e.podcastId) ?: continue
            if (p.rules.newEpisodes != "autoEdit") continue
            val limit = lib.feedLimit(p, settings.v.feedLimit)
            if (limit >= 0 && lib.inFeed(p.id) >= limit) continue
            // Quietly: from a refresh, a banner per episode covered the list mid-check, and checking shows no banner
            // until it's done (the author's rule; review 2.5).
            Actions.requestEdit(e, quiet = true)
        }
    }

    companion object {
        lateinit var app: ClearcastApp
        lateinit var lib: Library
        lateinit var settings: Settings
        lateinit var player: PlayerHub
        lateinit var snips: SnipStore
        /** True while a Clearcast screen is visible (Turbo runs flat out then). */
        val foreground = kotlinx.coroutines.flow.MutableStateFlow(false)
        val resumed = kotlinx.coroutines.flow.MutableStateFlow(false)

        fun scheduleRefresh(ctx: Context) {
            val hours = settings.v.refreshHours.toLong().coerceAtLeast(1)
            val req = PeriodicWorkRequestBuilder<RefreshWorker>(hours, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            runCatching { WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("refresh", ExistingPeriodicWorkPolicy.UPDATE, req) }
        }
    }
}

/** Checks every show for new episodes in the background. */
class RefreshWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        if (Move.state != Move.State.NONE) return Result.success()
        ClearcastApp.lib.refreshAll()
        ClearcastApp.lib.cleanUp(keep = ClearcastApp.player.ui.value.episodeId)
        WorkService.kick(applicationContext)
        return Result.success()
    }
}

/** Things the screens ask for. */
object Actions {
    private val actionScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main)
    /** Adds an episode to My Feed: download if needed, then edit. */
    fun requestEdit(e: Episode, quiet: Boolean = false) {
        val lib = ClearcastApp.lib
        lib.updateEpisode(e.id) {
            // Asking for it again means you want to hear it: back in My Feed even if it was played before.
            it.copy(editRequested = true, dismissed = false, played = false, playedAt = null, state = EditState("queued"), editAttempts = 0, retryAt = null,
                requestedAt = if (it.editRequested && it.requestedAt != null) it.requestedAt else System.currentTimeMillis())
        }
        WorkService.kick(ClearcastApp.app)
        if (quiet) return
        // Its place among everything waiting or being edited (the queue already includes the one in progress).
        val place = WorkService.queue(lib).indexOfFirst { it.id == e.id }
        val mode = WorkService.modeNow(e)
        app.clearcast.android.ui.Feedback.show(
            if (place <= 0 && mode == "asIs") Words.of(R.string.app_downloading)
            else if (place <= 0 && mode == "chapters") Words.of(R.string.app_adding_chapters)
            else if (place <= 0 && mode == "transcript") (if (e.isDownloaded) Words.of(R.string.app_transcribing) else Words.of(R.string.app_downloading))
            else if (place <= 0) Words.of(R.string.app_editing)
            else Words.of(R.string.app_queued_place, app.clearcast.android.ui.ordinal(place + 1))
        )
    }

    /** Stops a download or edit in progress; downloaded audio is kept. */
    fun stopEditing(e: Episode) {
        WorkService.stop(e.id)
        ClearcastApp.lib.updateEpisode(e.id) { it.copy(editRequested = false, state = if (it.state.isBusy) EditState() else it.state) }
        app.clearcast.android.ui.Feedback.show(Words.of(R.string.app_stopped))
    }

    /** Done with this episode: delete it and take it out of My Feed. */
    fun removeDownload(e: Episode) {
        WorkService.stop(e.id)
        if (ClearcastApp.player.ui.value.episodeId == e.id) ClearcastApp.player.stop()
        val lib = ClearcastApp.lib
        lib.deleteDownload(e.id)
        lib.updateEpisode(e.id) { it.copy(editRequested = false, dismissed = true, state = EditState()) }
        lib.edit { it.copy(upNext = it.upNext - e.id) }
        app.clearcast.android.ui.Feedback.show(Words.of(R.string.app_download_removed))
    }

    private val pending = mutableMapOf<Long, () -> Unit>()
    private var nextUndo = 0L

    /** The delete's timer belongs to its visible Undo offer, not a competing background timer. */
    private fun offerUndo(text: String, commit: () -> Unit, restore: () -> Unit) {
        val token = ++nextUndo
        pending[token] = commit
        app.clearcast.android.ui.Feedback.show(text, UNDO_SECONDS, Words.of(R.string.common_undo),
            onExpire = { pending.remove(token)?.invoke() }) {
            if (pending.remove(token) != null) restore()
        }
    }

    /** Leaving the activity finishes pending deletes once, as before; queued offers cannot be orphaned. */
    fun commitPending() {
        app.clearcast.android.ui.Feedback.finishActions()
        val all = pending.values.toList()
        pending.clear()
        all.forEach { it() }
    }

    /**
     * Swipe-to-delete: takes the episode out of the feed at once, but keeps
     * the audio for the few seconds Undo is offered, so an accidental swipe
     * costs nothing.
     */
    fun deleteFromFeed(e: Episode) = deleteMany(setOf(e.id))

    /** Several at once (Select): one Undo puts them all back. */
    fun deleteMany(ids: Set<String>) {
        val lib = ClearcastApp.lib
        val eps = ids.mapNotNull { lib.episode(it) }
        if (eps.isEmpty()) return
        val restores = eps.map { hideForDelete(it) }
        offerUndo(app.clearcast.android.ui.deletedText(eps.size),
            commit = {
                lib.deleteDownloads(eps.filter { lib.episode(it.id)?.dismissed == true }.map { it.id })
                lib.awaitingUndo.removeAll(eps.map { it.id }.toSet())
            }) {
            restores.forEach { it() }
            app.clearcast.android.ui.Feedback.show(Words.of(R.string.app_restored))
        }
    }

    /** Takes an episode out of the lists for a delete (its audio goes once Undo has gone); returns how to put it back. */
    private fun hideForDelete(e: Episode): () -> Unit {
        val lib = ClearcastApp.lib
        val before = lib.episode(e.id) ?: return {}
        val wasBusy = before.state.isBusy
        if (wasBusy) WorkService.stop(e.id)
        if (ClearcastApp.player.ui.value.episodeId == e.id) ClearcastApp.player.stop()
        val inUpNext = e.id in lib.data.upNext
        lib.awaitingUndo += e.id
        lib.updateEpisode(e.id) { it.copy(editRequested = false, dismissed = true, state = if (it.state.isBusy) EditState() else it.state) }
        lib.edit { it.copy(upNext = it.upNext - e.id) }
        return {
            lib.awaitingUndo -= e.id
            lib.updateEpisode(e.id) {
                it.copy(editRequested = before.editRequested, dismissed = before.dismissed, requestedAt = before.requestedAt,
                    state = if (wasBusy) EditState("queued") else before.state)
            }
            if (inUpNext) lib.edit { it.copy(upNext = it.upNext + e.id) }
            if (before.editRequested && !before.state.isDone) WorkService.kick(ClearcastApp.app)
        }
    }

    /**
     * Unsubscribes (a swipe on Shows, or Unsubscribe in its settings): its downloads and edits are deleted, except
     * episodes downloaded and ready to play, which stay ([app.clearcast.android.model.Library.unsubscribe]). The show
     * disappears at once; the deleting waits until Undo has gone.
     */
    fun deleteShow(p: app.clearcast.android.model.Podcast) {
        val lib = ClearcastApp.lib
        val ids = lib.episodes(p.id).filterNot { app.clearcast.android.model.keptAfterUnfollow(it) }.map { it.id }.toSet()
        if (ClearcastApp.player.ui.value.episodeId in ids) ClearcastApp.player.stop()
        lib.hiddenShows.value = lib.hiddenShows.value + p.id
        WorkService.current.value?.let { if (it in ids) WorkService.stop(it) }
        offerUndo(Words.of(R.string.app_unsubscribed), commit = {
            lib.unsubscribe(p.id)
            lib.hiddenShows.value = lib.hiddenShows.value - p.id
        }) {
            lib.hiddenShows.value = lib.hiddenShows.value - p.id
            WorkService.kick(ClearcastApp.app)
            app.clearcast.android.ui.Feedback.show(Words.of(R.string.app_kept))
        }
    }

    /** Swipe › Played, with Undo. */
    fun markPlayedFromFeed(e: Episode) = markPlayedMany(setOf(e.id))

    /** Several at once (Select), with one Undo. */
    fun markPlayedMany(ids: Set<String>) {
        val lib = ClearcastApp.lib
        val befores = ids.mapNotNull { lib.episode(it) }
        if (befores.isEmpty()) return
        if (ClearcastApp.player.ui.value.episodeId in ids) ClearcastApp.player.stop()
        lib.markPlayedAll(befores.map { it.id })
        val n = befores.size
        app.clearcast.android.ui.Feedback.show(if (n == 1) Words.of(R.string.app_marked_played) else Words.many(R.plurals.app_marked_n_played, n, Words.number(n)),
            UNDO_SECONDS, Words.of(R.string.common_undo)) {
            lib.restoreEpisodes(befores)
            // One that was still waiting to be downloaded or edited is asked for again, and the queue goes on.
            if (befores.any { it.waitingForWork }) WorkService.kick(ClearcastApp.app)
            app.clearcast.android.ui.Feedback.show(if (n == 1) Words.of(R.string.app_marked_unplayed) else Words.many(R.plurals.app_marked_n_unplayed, n, Words.number(n)))
        }
    }

    private const val UNDO_SECONDS = 8L

    /** Whether the refresh button's check of every show is running. */
    val checking = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** Checks every show, carrying on if you leave the screen. The icon fades meanwhile; the banner only says what came of it. */
    fun checkForNew() {
        if (checking.value) return
        checking.value = true
        actionScope.launch {
            val checked = ClearcastApp.lib.refreshAll()
            checking.value = false
            app.clearcast.android.ui.Feedback.show(app.clearcast.android.ui.checkedText(checked, online(ClearcastApp.app)))
            WorkService.kick(ClearcastApp.app)
        }
    }

    /** Whether the phone has a network that reaches the internet (Wi-Fi or mobile data). */
    fun online(c: Context): Boolean {
        val cm = c.getSystemService(android.net.ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /** A show's feed, for its details page. It's kept for adding the show, so it finishes even if the page is left. */
    fun readFeed(url: String) = actionScope.async(kotlinx.coroutines.Dispatchers.IO) {
        runCatching { app.clearcast.android.feeds.FeedParser.fetch(url) }.onFailure { Problems.note("Show details", it) }
    }

    /**
     * A follow link, clearcast://follow?url=<feed>, from Slow Pixels over the cable or anything else on the phone.
     * It never follows by itself: a show already followed opens its page; otherwise the feed is read first, so its
     * name and picture are known, and its details page opens with Add, as a search result's does.
     */
    fun openFollowLink(feedUrl: String, open: (Screen) -> Unit) {
        if (ClearcastApp.lib.following(feedUrl) != null) { open(Screen.Show(feedUrl)); return }
        app.clearcast.android.ui.Feedback.show(Words.of(R.string.app_opening), 3)
        val read = readFeed(feedUrl)
        actionScope.launch {
            val feed = read.await().getOrNull()
            if (feed == null) {
                app.clearcast.android.ui.Feedback.show(Words.of(R.string.app_couldnt_open_feed))
                return@launch
            }
            open(Screen.ShowPreview(app.clearcast.android.feeds.SearchResult(
                title = feed.title.ifBlank { feedUrl }, author = feed.author, feedUrl = feedUrl, artworkUrl = feed.artworkUrl,
                explicit = feed.explicit == true)))
        }
    }

    /**
     * One episode from a show's details page, without following the show ([Library.addOne]). With [get] it's asked for
     * straight away (edited, or downloaded for a show played as is) and comes into My Feed; otherwise its page opens,
     * with nothing done until you choose. Carries on if you leave the page. [read] is the feed the page is reading.
     */
    fun takeOne(feedUrl: String, read: kotlinx.coroutines.Deferred<Result<app.clearcast.android.feeds.ParsedFeed>>,
                item: app.clearcast.android.feeds.ParsedItem, get: Boolean, open: (Screen) -> Unit) {
        actionScope.launch {
            val feed = read.await().getOrNull()
            if (feed == null) { app.clearcast.android.ui.Feedback.show(Words.of(R.string.app_couldnt_load_feed)); return@launch }
            val e = runCatching { ClearcastApp.lib.addOne(feedUrl, feed, item) }.onFailure { Problems.note("One episode", it) }.getOrNull()
            if (e == null) { app.clearcast.android.ui.Feedback.show(Words.of(R.string.app_couldnt_get_episode)); return@launch }
            if (!get) { open(Screen.Episode(e.id)); return@launch }
            requestEdit(e, quiet = true)
            app.clearcast.android.ui.Feedback.show(when (WorkService.modeNow(e)) {
                "asIs", "transcript" -> Words.of(R.string.app_one_downloading)
                "chapters" -> Words.of(R.string.app_one_adding_chapters)
                else -> Words.of(R.string.app_one_editing)
            })
        }
    }

    /**
     * Follows a show, carrying on if you leave the screen. [read] is its feed, if its details page is reading it.
     * Gives the show, if that worked, and what to say about it (which the feedback bar has already said).
     */
    fun follow(url: String, read: kotlinx.coroutines.Deferred<Result<app.clearcast.android.feeds.ParsedFeed>>? = null) = actionScope.async {
        app.clearcast.android.ui.Feedback.show(Words.of(R.string.app_adding), 30)
        val show = runCatching { ClearcastApp.lib.subscribe(url, known = read?.await()?.getOrNull()) }.onFailure { Problems.note("Subscribe", it) }
        val said = show.fold({ followed(it) }, { Words.of(R.string.app_couldnt_subscribe, it.message ?: it.javaClass.simpleName) })
        app.clearcast.android.ui.Feedback.show(said)
        show.getOrNull() to said
    }

    private fun followed(show: app.clearcast.android.model.Podcast): String {
        // Whole sentences, the show's name and what happens to its newest together, so a language can order them.
        val sentence = when {
            else -> when (WorkService.rulesNow(show.rules, show.language).mode) {
                "asIs" -> R.string.app_following_downloading
                "chapters" -> R.string.app_following_adding_chapters
                "transcript" -> R.string.app_following_transcribing
                else -> R.string.app_following_editing
            }
        }
        return Words.of(sentence, show.title)
    }

    /** Subscribes to every show in an OPML file; carries on if you leave the Add screen. */
    fun importOpml(feeds: List<Pair<String, String>>) {
        actionScope.launch {
            var ok = 0
            for ((i, f) in feeds.withIndex()) {
                app.clearcast.android.ui.Feedback.show(Words.of(R.string.app_importing, Words.number(i + 1), Words.number(feeds.size)), 60)
                if (runCatching { ClearcastApp.lib.subscribe(f.second, editNewest = false) }.isSuccess) ok++
            }
            app.clearcast.android.ui.Feedback.show(Words.many(R.plurals.app_imported, feeds.size, Words.number(ok), Words.number(feeds.size)))
        }
    }

    /** The episode whose content notice the player shows (paused) before it first plays. */
    private val noticeGate = app.clearcast.android.play.NoticeGate()
    val notice = kotlinx.coroutines.flow.MutableStateFlow<app.clearcast.android.play.NoticeGate.Ticket?>(null)
    fun cancelNotice(id: Long? = null) { noticeGate.cancel(id); notice.value = noticeGate.current }
    fun beginNotice(id: Long): Boolean = ClearcastApp.resumed.value && noticeGate.begin(id, android.os.SystemClock.elapsedRealtime())
    fun noticeSeconds(id: Long) = noticeGate.remaining(id, android.os.SystemClock.elapsedRealtime())
    fun playNotice(id: Long, manual: Boolean): Boolean {
        val hub = ClearcastApp.player
        if (hub.player.playWhenReady) { cancelNotice(id); return false }
        val episode = hub.ui.value.episodeId ?: return false
        val go = noticeGate.consume(id, episode, android.os.SystemClock.elapsedRealtime(), ClearcastApp.resumed.value, manual)
        notice.value = noticeGate.current
        if (go) hub.resume()
        return go
    }

    /** [inPlaylist]: started by a playlist's Play, which has just set what follows; anything else ends a playlist. */
    fun play(e: Episode, inPlaylist: Boolean = false) {
        if (!inPlaylist && ClearcastApp.lib.data.upNext.isNotEmpty()) ClearcastApp.lib.edit { it.copy(upNext = emptyList()) }
        // No waiting: an episode that isn't edited yet plays at once (from the web if it isn't downloaded) while it
        // downloads and edits in the background; its cuts, chapters and transcript fill in when the edit is done.
        if (!e.state.isDone && !e.state.isBusy && !e.editRequested) requestEdit(e, quiet = true)
        // Transcript only: playing it asks for its transcript too, after a failure or when it finished before its show
        // switched (that's read off the main thread: a tap mustn't wait for an edit).
        else if (WorkService.modeNow(e) == "transcript" && !e.state.isBusy) {
            if (!e.state.isDone) requestEdit(e, quiet = true)
            else actionScope.launch {
                val (a, own) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ClearcastApp.lib.analysis(e.id) to ClearcastApp.lib.published(e.id) }
                val now = ClearcastApp.lib.episode(e.id)
                // The show's own transcript is enough (1.0.60) unless Clean listening is on now: muting needs ours.
                val needsOurs = a?.transcript.isNullOrEmpty() && (own?.transcript.isNullOrEmpty() || (now != null && isClean(now)))
                if (needsOurs && now != null && now.state.isDone) requestEdit(now, quiet = true)
            }
        }
        val first = ClearcastApp.settings.v.contentNotice && !e.played && e.position < 5 && e.lastPlayedAt == null
        val a = if (first) ClearcastApp.lib.analysis(e.id)?.takeIf { it.transcript.isNotEmpty() } else null
        if (a == null) return ClearcastApp.player.play(e)
        val t = app.clearcast.android.model.Profanity.tallyOf(a.transcript)
        if (t.swearCount > 0 || t.godsName > 0 || a.sexual.isNotEmpty()) {
            // Like VidAngel before a film: what's in it, and Clean listening, before you press Play.
            ClearcastApp.player.play(e, autoplay = false)
            notice.value = noticeGate.offer(e.id)
        } else {
            ClearcastApp.player.play(e)
            app.clearcast.android.ui.Feedback.show(if (a.contentChecked) Words.of(R.string.app_clean_episode) else Words.of(R.string.app_no_swearing))
        }
    }

    fun markPlayed(e: Episode, played: Boolean) {
        ClearcastApp.lib.markPlayed(e.id, played)
        app.clearcast.android.ui.Feedback.show(if (played) Words.of(R.string.app_marked_played) else Words.of(R.string.app_marked_unplayed))
    }

    fun setCut(episodeId: String, segmentId: String, cut: Boolean) {
        val lib = ClearcastApp.lib
        val a = lib.analysis(episodeId) ?: return
        val updated = a.copy(segments = a.segments.map { if (it.id == segmentId) it.copy(userChoice = cut) else it })
        lib.saveAnalysis(updated)
        retally(episodeId, updated)
        ClearcastApp.player.refreshSkips(episodeId)
    }

    /** Keeps the row's "Saves N min" and cut count in step with the switches. */
    private fun retally(episodeId: String, a: app.clearcast.android.model.Analysis) {
        val lib = ClearcastApp.lib
        val rules = lib.episode(episodeId)?.let { lib.podcast(it.podcastId)?.rules } ?: return
        lib.updateEpisode(episodeId) { e ->
            if (!e.state.isDone) e else {
                val cuts = a.segments.filter { it.isSkipped(rules) }
                e.copy(state = e.state.copy(cuts = cuts.size, savedSeconds = cuts.sumOf { it.duration }))
            }
        }
    }

    /**
     * Snip this moment: with a transcript, the snip editor opens on the lines
     * around now to choose exactly what to keep. Without one, the last 30
     * seconds are saved straight away.
     */
    fun snip(nav: Nav) {
        val ui = ClearcastApp.player.ui.value
        val e = ui.episodeId?.let { ClearcastApp.lib.episode(it) } ?: return
        val now = ClearcastApp.player.player.currentPosition / 1000.0
        if (ClearcastApp.lib.analysis(e.id)?.transcript?.isNotEmpty() == true) { nav.open(Screen.SnipEdit(e.id, now, null)); return }
        saveSnip(e.id, maxOf(0.0, now - 30), now, "", null)
    }

    /**
     * Saves a snip (or changes [existing]): the words, then a title and summary
     * from the AI, then on to the connected tools.
     */
    fun saveSnip(episodeId: String, start: Double, end: Double, words: String, existing: String?) {
        val e = ClearcastApp.lib.episode(episodeId) ?: return
        val p = ClearcastApp.lib.podcast(e.podcastId)
        val quote = if (isClean(e)) app.clearcast.android.model.Profanity.censor(words, ClearcastApp.settings.v.muteGodsName) else words
        val old = existing?.let { id -> ClearcastApp.snips.all.value.firstOrNull { it.id == id } }
        val s = old?.copy(start = start, end = end, quote = quote)
            ?: app.clearcast.android.model.Snip(episodeId = e.id, showTitle = p?.title ?: "", episodeTitle = e.title,
                start = start, end = end, quote = quote, title = app.clearcast.android.edit.SnipWriter.fallbackTitle(quote))
        if (old != null) ClearcastApp.snips.update(old.id) { s } else ClearcastApp.snips.add(s)
        // Say where it went: the Snips tab, or the player's More menu when that tab is off.
        app.clearcast.android.ui.Feedback.show(if (old != null) Words.of(R.string.snips_changed)
            else if (ClearcastApp.settings.v.snipsTab) Words.of(R.string.snips_snipped_tab) else Words.of(R.string.snips_snipped_more))
        actionScope.launch {
            val (title, summary) = app.clearcast.android.edit.SnipWriter.write(quote, s.showTitle, s.episodeTitle)
            ClearcastApp.snips.update(s.id) { it.copy(title = title, summary = summary) }
            // Then on to the connected tools, titled; only a problem is mentioned.
            if (old == null && ClearcastApp.settings.v.snipAutoSend) for (t in app.clearcast.android.edit.SnipExport.connected()) {
                sendSnip(s.id, t)?.let { app.clearcast.android.ui.Feedback.show(it, 8) }
            }
        }
    }

    /** Sends a snip to one tool. Returns the problem, if any. */
    suspend fun sendSnip(id: String, t: app.clearcast.android.edit.SnipExport.Tool): String? {
        val s = ClearcastApp.snips.all.value.firstOrNull { it.id == id } ?: return null
        val same = ClearcastApp.snips.all.value.filter { it.episodeId == s.episodeId }
        return runCatching { app.clearcast.android.edit.SnipExport.send(s, t, same) }.fold(
            onSuccess = { ClearcastApp.snips.update(id) { if (t.id in it.sent) it else it.copy(sent = it.sent + t.id) }; null },
            onFailure = { app.clearcast.android.model.Problems.note("Snip to ${t.label}", it)
                Words.of(R.string.snips_send_failed, t.label, it.message ?: Words.of(R.string.snips_send_failed_unknown)) },
        )
    }

    /** Sends a snip to every connected tool, with a short note. */
    fun sendSnipEverywhere(id: String) {
        val tools = app.clearcast.android.edit.SnipExport.connected()
        if (tools.isEmpty()) { app.clearcast.android.ui.Feedback.show(Words.of(R.string.snips_connect_first)); return }
        actionScope.launch {
            val problems = tools.mapNotNull { sendSnip(id, it) }
            app.clearcast.android.ui.Feedback.show(problems.firstOrNull() ?: Words.of(R.string.snips_sent_to, tools.joinToString(", ") { it.label }), 6)
        }
    }

    /** Plays a snip from its start. False when its episode isn't downloaded any more. */
    fun playSnip(s: app.clearcast.android.model.Snip): Boolean {
        val hub = ClearcastApp.player
        val e = ClearcastApp.lib.episode(s.episodeId)
        if (e == null || !e.isDownloaded) { app.clearcast.android.ui.Feedback.show(Words.of(R.string.snips_not_downloaded)); return false }
        if (hub.ui.value.episodeId != e.id) hub.play(e)
        hub.seek(s.start)
        if (!hub.player.isPlaying) hub.toggle()
        return true
    }

    /** Deletes a snip, with Undo. */
    fun deleteSnip(s: app.clearcast.android.model.Snip) {
        val at = ClearcastApp.snips.all.value.indexOfFirst { it.id == s.id }
        ClearcastApp.snips.remove(s.id)
        app.clearcast.android.ui.Feedback.show(Words.of(R.string.snips_deleted), UNDO_SECONDS, Words.of(R.string.common_undo)) { ClearcastApp.snips.restore(s, at) }
    }

    /** Clean listening on or off, for whatever is playing too. */
    /** Whether an episode plays clean: its own choice, else its show's, else the setting in Settings. */
    fun isClean(e: app.clearcast.android.model.Episode) = e.cleanListening ?: isShowClean(e.podcastId)

    /** Whether a show plays clean: its own choice, else the setting in Settings. */
    fun isShowClean(podcastId: String) = ClearcastApp.lib.podcast(podcastId)?.rules?.cleanListening ?: ClearcastApp.settings.v.cleanListening

    /** Clean listening for one episode (the player's switch). Matching its show again makes it follow the show. */
    fun setCleanListening(episodeId: String, on: Boolean) {
        val e = ClearcastApp.lib.episode(episodeId) ?: return
        val follows = on == isShowClean(e.podcastId)
        ClearcastApp.lib.updateEpisode(episodeId) { it.copy(cleanListening = if (follows) null else on) }
        ClearcastApp.player.refreshSkips(episodeId)
    }

    /** Clean listening for a whole show (show settings). Matching Settings again makes it follow Settings. */
    fun setShowCleanListening(podcastId: String, on: Boolean) {
        ClearcastApp.lib.updateRules(podcastId) { it.copy(cleanListening = if (on == ClearcastApp.settings.v.cleanListening) null else on) }
        ClearcastApp.player.ui.value.episodeId?.let { ClearcastApp.player.refreshSkips(it) }
    }

    fun setCleanListening(on: Boolean) {
        ClearcastApp.settings.update { it.copy(cleanListening = on) }
        ClearcastApp.player.ui.value.episodeId?.let { ClearcastApp.player.refreshSkips(it) }
        app.clearcast.android.ui.Feedback.show(if (on) Words.of(R.string.app_clean_listening_on) else Words.of(R.string.app_clean_listening_off))
    }

    /**
     * Christian shows: downloaded episodes without verse-by-verse scripture are
     * edited again to find it (transcribed first if they never were).
     */
    fun findScripture(podcastId: String) {
        val lib = ClearcastApp.lib
        for (e in lib.episodes(podcastId)) {
            if (!e.isDownloaded || e.played || e.state.isBusy || e.state.kind == "failed") continue
            if ((lib.analysis(e.id)?.scriptureVersion ?: 0) < app.clearcast.android.model.Scripture.VERSION) requestEdit(e, quiet = true)
        }
    }

    /** Stops cutting one stretch (it plays after all), with Undo. */
    fun removeCut(episodeId: String, segmentId: String, label: String) {
        val before = ClearcastApp.lib.analysis(episodeId)?.segments?.firstOrNull { it.id == segmentId } ?: run {
            app.clearcast.android.ui.Feedback.show(Words.of(R.string.app_cut_cant_remove))
            return
        }
        setCut(episodeId, segmentId, false)
        app.clearcast.android.ui.Feedback.show(Words.of(R.string.app_wont_cut, label), UNDO_SECONDS, Words.of(R.string.common_undo)) {
            val a = ClearcastApp.lib.analysis(episodeId) ?: return@show
            val restored = a.copy(segments = a.segments.map { if (it.id == segmentId) it.copy(userChoice = before.userChoice) else it })
            ClearcastApp.lib.saveAnalysis(restored)
            retally(episodeId, restored) // the count and time saved come back too (review 8.6)
            ClearcastApp.player.refreshSkips(episodeId)
            app.clearcast.android.ui.Feedback.show(Words.of(R.string.app_cut_again))
        }
    }

    /** Switches every chapter you turned off back on. */
    fun enableAllChapters(episodeId: String) {
        val a = ClearcastApp.lib.analysis(episodeId) ?: return
        for (start in a.disabledChapterStarts) setChapterEnabled(episodeId, start, true)
    }

    fun setChapterEnabled(episodeId: String, start: Double, enabled: Boolean) {
        val lib = ClearcastApp.lib
        val a = lib.analysis(episodeId) ?: return
        // The tick changes at once; the cuts, the file and what the show learns follow once the taps stop.
        val off = a.disabledChapterStarts.filter { kotlin.math.abs(it - start) >= 0.5 } + if (enabled) emptyList() else listOf(start)
        lib.saveAnalysis(a.copy(disabledChapterStarts = off))
        val hub = ClearcastApp.player
        val chapters = if (hub.ui.value.episodeId == episodeId) hub.ui.value.chapters else lib.episode(episodeId)?.let(hub::chaptersFor).orEmpty()
        chapters.firstOrNull { kotlin.math.abs(it.start - start) < 0.5 }
            ?.let { Learn.chapterSoon(episodeId, it.title, enabled) }
        hub.refreshSkipsSoon(episodeId)
    }
}
