package app.clearcast.android.model

import android.content.Context
import app.clearcast.android.R
import app.clearcast.android.Words
import app.clearcast.android.feeds.FeedParser
import app.clearcast.android.feeds.ParsedFeed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class LibraryData(
    val podcasts: List<Podcast> = emptyList(),
    val episodes: Map<String, Episode> = emptyMap(),
    val upNext: List<String> = emptyList(),
    /** Your playlists, in the order you made them (none until you make one). */
    val playlists: List<Playlist> = emptyList(),
)

/** A list of episodes you put together, in your order. */
@Serializable
data class Playlist(val id: String = java.util.UUID.randomUUID().toString(), val name: String, val episodeIds: List<String> = emptyList())

/**
 * Subscriptions, episodes and listening state, saved as JSON in the app's
 * private storage. Screens observe [state]; every change goes through [edit].
 */
class Library(context: Context) {
    val dir: File = context.filesDir
    val episodesDir = File(dir, "episodes").apply { mkdirs() }
    private val analysisDir = File(dir, "analysis").apply { mkdirs() }
    private val publishedDir = File(dir, "published").apply { mkdirs() }
    private val file = File(dir, "library.json")
    // Old episodes nobody has touched (most of a long-running show's back catalogue) live in archive.json, apart from
    // the library ([archivable]). On the author's phone the library had grown to 15,478 episodes and 11 MB: read at every
    // start, and written out whole every 30 s while playing. The archive is read in the background once the app is
    // open, and written only when it changes.
    private val archiveFile = File(dir, "archive.json")
    /** Whether the archive's episodes are in [data] (or there's no archive). */
    @Volatile private var archiveIn = !archiveFile.exists()
    /** archive.json is there but couldn't be read: it's never written over, and only recent new episodes are added. */
    @Volatile private var archiveLost = false
    /** What's in archive.json now. */
    @Volatile private var writtenArchive: Map<String, Episode>? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var saveJob: Job? = null
    /** The last few edits read, newest last. One long episode's transcript and word timings fill several megabytes of memory. */
    private val analysisCache = object : LinkedHashMap<String, Analysis>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Analysis>?) = size > 8
    }
    private val analysisReads = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.FutureTask<Analysis?>>()
    private val analysisWrites = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Job>()
    private val analysisWriteLock = Any()
    private val analysisWrittenAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val publishedCache = java.util.concurrent.ConcurrentHashMap<String, Published>()

    /** Show notes found in a library saved before they moved to notes.json; set by [load], moved once [notes] are read. */
    @Volatile private var notesToMove = emptyMap<String, String>()

    /** The library file couldn't be read: what's on the phone must not be tidied away as if nothing refers to it. */
    private var unreadable = false
    /**
     * library.json is still where it was, but couldn't be read (a read error, not bad contents): nothing may be written
     * over it this time, so the next start can read it as it is (review 1.2).
     */
    @Volatile private var keepFile = false
    /** A save that failed is noted once a run, not every few seconds. */
    @Volatile private var saveFailureNoted = false

    private val _state = MutableStateFlow(load())
    val state: StateFlow<LibraryData> = _state

    /** What's in library.json now. */
    @Volatile private var written: LibraryData? = _state.value

    /** Bumped when an analysis is saved, so screens showing cuts refresh. */
    val analysisVersion = MutableStateFlow(0)

    /** Called with episodes that appeared since the last refresh. */
    var onNewEpisodes: ((List<Episode>) -> Unit)? = null
    /** Called with a newly followed show's newest episode, to edit it straight away. */
    var onFollowed: ((Episode) -> Unit)? = null

    /**
     * An episode was marked played: work on it that hasn't finished isn't wanted any more, and whoever is doing it
     * stops. Played to the end from a stream on mobile data, it was otherwise still downloaded, sent to Groq and
     * edited once Wi-Fi came back (from the Light Phone version's review, Dec 8).
     */
    var onNotWanted: ((String) -> Unit)? = null

    val data get() = _state.value

    // region Archive

    private val archiveRead = scope.async(start = CoroutineStart.LAZY) { readArchive() }

    init {
        // A moment after opening, so it doesn't compete with the first page. Anything that needs every episode reads it at once.
        if (!archiveIn) scope.launch { delay(1500); archiveRead.start() }
    }

    /** Waits until every episode is in [data]: before anything that adds, prunes or tidies by what isn't there. */
    suspend fun awaitArchive() { if (!archiveIn) archiveRead.await() }

    private fun readArchive() {
        val t0 = android.os.SystemClock.elapsedRealtime()
        val text = runCatching { archiveFile.readText() }.getOrNull()
        val saved = text?.let { runCatching { json.decodeFromString<Map<String, Episode>>(it) }.getOrNull() }
        if (saved == null) {
            Problems.note("Reading the archive", IllegalStateException("archive.json couldn't be read"))
            runCatching { archiveFile.copyTo(File(dir, "archive-unreadable-${System.currentTimeMillis()}.json")) }
            archiveLost = true
            unreadable = true
            return
        }
        synchronized(this) {
            val before = _state.value
            val shows = before.podcasts.filter { it.followed }.mapTo(HashSet()) { it.id }
            // What's in the library wins: it's newer. A show unfollowed meanwhile takes its old episodes with it.
            val add = saved.filter { (id, e) -> e.podcastId in shows && id !in before.episodes }
            if (add.isNotEmpty()) {
                val after = before.copy(episodes = add + before.episodes)
                _state.value = after
                if (written === before) written = after
            }
            writtenArchive = saved
            archiveIn = true
        }
        android.util.Log.i("Clearcast", "Archive: ${text.length / 1024} KB, ${saved.size} episodes, read in ${android.os.SystemClock.elapsedRealtime() - t0} ms")
    }

    /**
     * Whether an episode can wait in archive.json: old, not among its show's newest, and nothing about it that My Feed,
     * Downloads, the player or an edit needs at start. Played ones can, since only a show's page lists them.
     */
    private fun archivable(e: Episode, now: Long, showCutoff: Long, listed: Boolean) =
        e.pubDate < showCutoff && e.pubDate < now - ARCHIVE_AFTER_MS && !listed &&
            e.localFile == null && e.state == EditState() && !e.editRequested && e.requestedAt == null &&
            e.retryAt == null && e.editAttempts == 0 && !e.plain && e.position <= 5 &&
            (e.lastPlayedAt ?: 0) < now - ARCHIVE_AFTER_MS

    /** The library's episodes, split into those read at start and those that can wait in the archive. */
    private fun split(d: LibraryData): Pair<Map<String, Episode>, Map<String, Episode>> {
        val now = System.currentTimeMillis()
        val listed = HashSet(d.upNext).apply { d.playlists.forEach { addAll(it.episodeIds) } }
        // Each show's newest stay, so its page opens on them at once.
        val cutoff = d.episodes.values.groupBy { it.podcastId }.mapValues { (_, eps) ->
            if (eps.size <= KEEP_NEWEST) Long.MIN_VALUE else eps.map { it.pubDate }.sortedDescending()[KEEP_NEWEST - 1]
        }
        val live = LinkedHashMap<String, Episode>()
        val old = LinkedHashMap<String, Episode>()
        for ((id, e) in d.episodes) {
            if (archivable(e, now, cutoff[e.podcastId] ?: Long.MIN_VALUE, id in listed)) old[id] = e else live[id] = e
        }
        return live to old
    }

    private fun sameEpisodes(a: Map<String, Episode>, b: Map<String, Episode>?) =
        b != null && a.size == b.size && a.all { (id, e) -> b[id] === e }

    /** Writes archive.json; false if it couldn't be. */
    private fun writeArchive(old: Map<String, Episode>): Boolean {
        // The first time, the library as it was is kept beside it, in case the split ever loses anything.
        val before = File(dir, "library-before-archive.json")
        if (!archiveFile.exists() && !before.exists()) runCatching { file.copyTo(before) }
        val text = runCatching { json.encodeToString(old) }.getOrNull() ?: return false
        return writeWhole(archiveFile, text)
    }

    // endregion

    // region Show notes

    // Show notes live in notes.json, apart from the library: they were three quarters of library.json (8.5 of
    // 11.4 MB on the author's phone), and reading them held up the first page by most of a second. They're read in the
    // background once the app is open.
    private val notesFile = File(dir, "notes.json")
    private val _notes = MutableStateFlow<Map<String, String>?>(null)
    /** Each episode's show notes, by id; null for the moment after the app opens before they're read. */
    val notes: StateFlow<Map<String, String>?> = _notes
    private val notesRead = scope.async(start = CoroutineStart.LAZY) { readNotes() }
    private var notesSaveJob: Job? = null
    private val notesLock = Any()

    init {
        // Read when something wants them (an episode's page, a refresh, an edit): it's 14 MB and most of a second of the
        // Kompakt's time, right when the app has just opened and is being tapped. Only moving them out of an old library
        // can't wait for that.
        if (notesToMove.isNotEmpty()) scope.launch { delay(2000); notesRead.start() }
    }

    /** One episode's show notes, read first if they haven't been yet. */
    suspend fun notes(id: String): String {
        notesRead.await()
        return _notes.value?.get(id).orEmpty()
    }

    /** Reads the show notes now if they haven't been (a screen that shows them is open). */
    fun readNotesNow() { notesRead.start() }

    private fun readNotes() {
        val t0 = android.os.SystemClock.elapsedRealtime()
        val text = if (notesFile.exists()) runCatching { notesFile.readText() }.getOrDefault("") else ""
        val saved = if (text.isEmpty()) emptyMap() else
            runCatching { json.decodeFromString<Map<String, String>>(text) }.getOrDefault(emptyMap())
        android.util.Log.i("Clearcast", "Show notes: ${text.length / 1024} KB read in ${android.os.SystemClock.elapsedRealtime() - t0} ms")
        val moving = notesToMove
        _notes.value = saved + moving
        // Into their own file first, and only then is the library saved without them.
        if (moving.isNotEmpty() && writeNotes()) {
            notesToMove = emptyMap()
            written = null
            saveNow()
        }
    }

    /** Keeps the feed's show notes for these episodes, and saves them if any changed. */
    private suspend fun keepNotes(fresh: Map<String, String>) {
        notesRead.await()
        val now = _notes.value.orEmpty()
        val changed = fresh.filter { (id, text) -> now[id].orEmpty() != text }
        if (changed.isEmpty()) return
        _notes.update { it.orEmpty() + changed }
        // Made searchable as they arrive, so Search your shows never has to read the notes itself.
        searchNotes.add(changed)
        scheduleNotes()
    }

    /**
     * Every episode's show notes as searchable words, for Search your shows ([SearchNotes]). New notes join as they
     * arrive ([keepNotes]). A library from before search existed (1.0.58) is read through once, in the background, a
     * little after the app opens, so it's ready before anyone looks for it.
     */
    val searchNotes = SearchNotes(dir)
    private val searchBuild = scope.async(start = CoroutineStart.LAZY) {
        awaitArchive()
        notesRead.await()
        val all = _notes.value.orEmpty()
        searchNotes.build(all)
        // Notes that arrived while it was reading through (a check for new episodes) join now.
        val since = _notes.value.orEmpty()
        if (since !== all) searchNotes.add(since.filter { (id, text) -> all[id] != text })
    }

    init {
        if (!searchNotes.built) scope.launch { delay(8000); searchBuild.start() }
    }

    /**
     * The searchable notes, by episode id: read from their file, a fraction of a second. If the one reading-through
     * hasn't finished yet (search opened in the first moments after the update), [onBuilding] says so and this waits.
     */
    suspend fun searchNotesIndex(onBuilding: () -> Unit = {}): Map<String, String> = withContext(Dispatchers.IO) {
        searchNotes.load() ?: run {
            onBuilding()
            searchBuild.await()
            searchNotes.load() ?: emptyMap()
        }
    }

    /** Saves the notes a few seconds after a change, going round again for changes made during the write (review 1.3). */
    private fun scheduleNotes() { synchronized(notesLock) {
        if (notesSaveJob?.isActive == true) return
        notesSaveJob = scope.launch {
            while (true) {
                delay(3000)
                val before = _notes.value
                val ok = writeNotes()
                val again = synchronized(notesLock) { (ok && _notes.value !== before).also { if (!it) notesSaveJob = null } }
                if (!again) break
            }
        }
    } }

    /** Saves the show notes; false if they couldn't be. */
    private fun writeNotes(): Boolean = synchronized(notesLock) {
        val all = _notes.value ?: return false
        // Episodes that are gone (an unsubscribed show) take their notes with them.
        val keep = data.episodes
        // Until the archive is in, its episodes' notes aren't known to be gone.
        val pruning = archiveIn
        val text = runCatching { json.encodeToString(all.filter { (id, text) -> text.isNotEmpty() && (!pruning || id in keep) }) }.getOrNull()
        text != null && writeWhole(notesFile, text)
    }

    // endregion

    /**
     * Shows swiped away and waiting out their Undo: hidden everywhere (feed,
     * New, Shows, the edit queue) and unsubscribed for good afterwards.
     */
    val hiddenShows = MutableStateFlow<Set<String>>(emptySet())
    /**
     * Not in a show waiting out its Undo (unless it's one that stays once the show goes), and not swiped away (its file
     * may stay a few seconds for Undo).
     */
    private fun visible(e: Episode) = (e.podcastId !in hiddenShows.value || keptAfterUnfollow(e)) && !e.dismissed && !hidesExplicit(e)

    /**
     * Whether Settings › Clean listening › Hide explicit episodes is on. Read when a list is worked out, so a list asked
     * for after the switch changes is right at once. Set by the app once Settings is read.
     */
    @Volatile var explicitHidden: () -> Boolean = { false }

    /** An episode marked explicit while explicit episodes are hidden: it's left out of My Feed, New and a show's page. */
    fun hidesExplicit(e: Episode) = e.explicit && explicitHidden()

    /**
     * A show's episodes as its page lists them (newest first), without explicit ones while they're hidden. [episodes]
     * keeps every one, for what's done to a whole show (unsubscribing, say).
     */
    fun shownEpisodes(podcastId: String): List<Episode> = views().let { v ->
        if (!v.hideExplicit) episodes(podcastId) else v.shownShows.getOrPut(podcastId) { episodes(podcastId).filterNot { it.explicit } }
    }

    /** How many of a show's episodes its page leaves out while explicit episodes are hidden. */
    fun hiddenExplicit(podcastId: String): Int = views().let { v -> if (!v.hideExplicit) 0 else episodes(podcastId).count { it.explicit } }

    /** Followed shows, minus any waiting out an Undo. */
    fun shows() = data.podcasts.filter { it.followed && it.id !in hiddenShows.value }

    /** Any show an episode belongs to, followed or kept for its episodes ([Podcast.followed]). */
    fun podcast(id: String) = data.podcasts.firstOrNull { it.id == id }

    /** A show you follow. */
    fun following(id: String) = podcast(id)?.takeIf { it.followed }
    fun episode(id: String) = data.episodes[id]

    // Routing preferences live separately so older APKs retain the library unchanged.
    private val routing = context.getSharedPreferences("playlistRouting", Context.MODE_PRIVATE)
    private fun readRoutes(): Map<String, String> = runCatching {
        val obj = org.json.JSONObject(routing.getString("routes", "{}")!!)
        obj.keys().asSequence().associateWith { obj.getString(it) }
    }.getOrDefault(emptyMap())
    val playlistRoutes = MutableStateFlow(readRoutes())
    private fun admitted(e: Episode) = !e.dismissed && !e.played && e.podcastId !in hiddenShows.value && (e.state.isDone || e.editRequested)
    private fun seen(show: String) = routing.getStringSet("seen:$show", emptySet()).orEmpty().toSet()

    @Synchronized fun routeShow(show: String, playlist: String?) {
        require(playlist == null || data.playlists.any { it.id == playlist })
        val routes = playlistRoutes.value.toMutableMap().apply { if (playlist == null) remove(show) else put(show, playlist) }
        routing.edit().putString("routes", org.json.JSONObject(routes).toString())
            .putStringSet("seen:$show", data.episodes.values.filter { it.podcastId == show && admitted(it) }.map { it.id }.toSet()).apply()
        playlistRoutes.value = routes
    }
    /** Explicit backfill; never downloads, edits, or removes anything from My Feed. */
    fun addExistingToRoute(show: String) {
        val target = playlistRoutes.value[show] ?: return
        addToPlaylist(target, myFeed().filter { it.podcastId == show }.map { it.id })
    }
    private fun applyRoutes(before: LibraryData, after: LibraryData): LibraryData {
        var result = after
        val valid = after.playlists.map { it.id }.toSet()
        val routes = playlistRoutes.value.filterValues { it in valid }
        if (routes != playlistRoutes.value) {
            routing.edit().putString("routes", org.json.JSONObject(routes).toString()).apply()
            playlistRoutes.value = routes
        }
        // Only episodes that changed can have just arrived: unchanged ones are the same objects. Every change used to
        // look at every episode (15,000 on the author's phone) for each routed show (review 2.4).
        if (routes.isEmpty() || after.episodes === before.episodes) return result
        val changed = after.episodes.values.filter { before.episodes[it.id] !== it }
        if (changed.isEmpty()) return result
        for ((show, target) in routes) {
            val fresh = changed.filter { it.podcastId == show && admitted(it) && before.episodes[it.id]?.let(::admitted) != true }
            if (fresh.isEmpty()) continue
            val prior = seen(show)
            val added = fresh.filter { it.id !in prior }.sortedByDescending { it.pubDate }.map { it.id }
            if (added.isEmpty()) continue
            result = result.copy(playlists = result.playlists.map { p -> if (p.id == target) p.copy(episodeIds = (p.episodeIds + added).distinct()) else p })
            routing.edit().putStringSet("seen:$show", prior + added).apply()
        }
        return result
    }

    // region Playlists

    /** Makes a playlist (with these episodes) and returns its id. */
    fun newPlaylist(name: String, ids: List<String> = emptyList()): String {
        val p = Playlist(name = name.trim().ifBlank { Words.of(R.string.work_playlist_numbered, Words.number(data.playlists.size + 1)) }, episodeIds = ids.distinct())
        edit { it.copy(playlists = it.playlists + p) }
        return p.id
    }

    /** Adds episodes to the end of a playlist (ones already in it stay where they are). */
    fun addToPlaylist(id: String, ids: List<String>) = editPlaylist(id) { p -> p.copy(episodeIds = (p.episodeIds + ids).distinct()) }

    fun removeFromPlaylist(id: String, ids: Set<String>) = editPlaylist(id) { p -> p.copy(episodeIds = p.episodeIds.filter { it !in ids }) }

    /** Moves these to the top of the playlist, in the playlist's order. */
    fun toTopOfPlaylist(id: String, ids: Set<String>) = editPlaylist(id) { p ->
        p.copy(episodeIds = p.episodeIds.filter { it in ids } + p.episodeIds.filter { it !in ids })
    }

    fun deletePlaylist(id: String) = edit { d -> d.copy(playlists = d.playlists.filter { it.id != id }) }

    /**
     * Deletes a playlist with Undo, as episodes and snips have (it had none, and the swipe button said nothing;
     * review 8.11): Undo puts it back in its place, with the shows that were routed to it.
     */
    fun deletePlaylistWithUndo(id: String) {
        val before = data.playlists
        val index = before.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: return
        val pl = before[index]
        val routed = playlistRoutes.value.filterValues { it == id }.keys
        deletePlaylist(id)
        app.clearcast.android.ui.Feedback.show(Words.of(R.string.work_playlist_deleted), 8, Words.of(R.string.common_undo)) {
            edit { d -> d.copy(playlists = d.playlists.toMutableList().apply { add(index.coerceIn(0, size), pl) }) }
            routed.forEach { routeShow(it, id) }
        }
    }


    private fun editPlaylist(id: String, change: (Playlist) -> Playlist) =
        edit { d -> d.copy(playlists = d.playlists.map { if (it.id == id) change(it) else it }) }

    // endregion
    fun localFile(e: Episode): File? = e.localFile?.let { File(episodesDir, it) }

    /**
     * The lists screens ask for, each a pass over every episode (nearly 8,000 on the author's phone, which took most of a
     * tap's time before Android had compiled the app). Each is worked out when first wanted, and kept until the library
     * changes, so going back to a list or drawing a row again costs nothing.
     */
    private inner class Views(val data: LibraryData, val hidden: Set<String>, val hideExplicit: Boolean) {
        private val all = data.episodes.values
        /** Every list but Downloads and a show's own page (which has [shownEpisodes]) leaves hidden explicit episodes out. */
        private val listed by lazy { if (hideExplicit) all.filterNot { it.explicit } else all }
        private fun visible(e: Episode) = (e.podcastId !in hidden || keptAfterUnfollow(e)) && !e.dismissed
        val myFeed by lazy { listed.filter { visible(it) && !it.played && (it.state.isDone || it.editRequested) }.sortedByDescending { it.pubDate } }
        /** Only shows you follow: one you've unsubscribed from, or that's waiting out its Undo, has nothing new. */
        val newReleases by lazy {
            val following = data.podcasts.filter { it.followed && it.id !in hidden }.mapTo(HashSet()) { it.id }
            app.clearcast.android.model.newReleases(listed, System.currentTimeMillis(), following)
        }
        val downloads by lazy { all.filter { it.isDownloaded && visible(it) }.sortedByDescending { it.pubDate } }
        val downloadSizes by lazy { downloads.associate { it.id to downloadBytes(it) } }
        val inProgress by lazy { listed.filter { it.isInProgress && visible(it) }.sortedByDescending { it.lastPlayedAt ?: 0 } }
        val requested by lazy {
            all.filter { it.editRequested && !it.state.isDone && it.state.kind != "failed" && it.podcastId !in hidden }
                .sortedWith(compareBy({ it.requestedAt ?: Long.MAX_VALUE }, { -it.pubDate }))
        }
        val unplayedRecent by lazy {
            val cutoff = System.currentTimeMillis() - 30L * 86_400_000
            listed.filter { !it.played && it.pubDate > cutoff }.groupingBy { it.podcastId }.eachCount()
        }
        val byShow by lazy { all.groupBy { it.podcastId } }
        val shows = java.util.concurrent.ConcurrentHashMap<String, List<Episode>>()
        val shownShows = java.util.concurrent.ConcurrentHashMap<String, List<Episode>>()
        val fresh = java.util.concurrent.ConcurrentHashMap<Int, List<Episode>>()
    }
    @Volatile private var kept: Views? = null
    private fun views(): Views {
        val d = data
        val hidden = hiddenShows.value
        val hideExplicit = explicitHidden()
        kept?.let { if (it.data === d && it.hidden === hidden && it.hideExplicit == hideExplicit) return it }
        return Views(d, hidden, hideExplicit).also { kept = it }
    }

    fun episodes(podcastId: String): List<Episode> = views().let { v ->
        v.shows.getOrPut(podcastId) { v.byShow[podcastId].orEmpty().sortedByDescending { it.pubDate } }
    }

    /** Your own feed: edited (or being edited) unplayed episodes, newest first. */
    fun myFeed() = views().myFeed

    /** Episodes asked for and not finished, in the order Edit was tapped. */
    fun requested() = views().requested

    /** The New tab: what your shows put out lately, in the order they came out ([newReleases]). */
    fun newReleases() = views().newReleases

    /** Most episodes of a show waiting in My Feed: the show's own limit, else [default]; -1 = no limit. */
    fun feedLimit(p: Podcast, default: Int) = p.rules.feedLimit ?: default

    /** How many of a show's episodes are in My Feed now (edited or being edited, unplayed). */
    fun inFeed(podcastId: String) = myFeed().count { it.podcastId == podcastId }

    /**
     * New episodes from "Ask me" shows from the last week: each show's newest,
     * up to its limit minus what's already waiting in My Feed.
     */
    fun newEpisodes(defaultLimit: Int): List<Episode> = views().fresh.getOrPut(defaultLimit) {
        val cutoff = System.currentTimeMillis() - 7L * 86_400_000
        val ask = data.podcasts.filter { it.followed && it.rules.newEpisodes == "ask" }.associateBy { it.id }
        val feed = myFeed().groupingBy { it.podcastId }.eachCount()
        data.episodes.values.filter {
            it.podcastId in ask && visible(it) && !it.played && !it.editRequested && !it.state.isDone && it.pubDate > cutoff
        }.groupBy { it.podcastId }.flatMap { (id, eps) ->
            val limit = feedLimit(ask.getValue(id), defaultLimit)
            val room = if (limit < 0) eps.size else maxOf(0, limit - (feed[id] ?: 0))
            eps.sortedByDescending { it.pubDate }.take(room)
        }.sortedByDescending { it.pubDate }
    }

    /** Episodes in My Feed's order: "newest", "oldest", "shortest" (time left) or "show" (A to Z, newest first). */
    fun sortFeed(eps: List<Episode>, sort: String): List<Episode> = when (sort) {
        "oldest" -> eps.sortedBy { it.pubDate }
        "shortest" -> eps.sortedBy { it.remaining ?: Double.MAX_VALUE }
        "show" -> eps.sortedWith(compareBy<Episode>({ podcast(it.podcastId)?.title?.lowercase() ?: "" }, { -it.pubDate }))
        else -> eps.sortedByDescending { it.pubDate }
    }

    /** Everything downloaded on the phone, newest first. */
    fun downloads() = views().downloads

    fun downloadBytes(e: Episode) = localFile(e)?.length() ?: 0L

    /** Each download's size, by episode. */
    fun downloadSizes() = views().downloadSizes

    fun inProgress() = views().inProgress

    fun unplayedRecent(podcastId: String) = views().unplayedRecent[podcastId] ?: 0

    // region Changes

    @Synchronized fun edit(change: (LibraryData) -> LibraryData) {
        val before = _state.value
        val after = change(before)
        // Nothing changed (an episode that's gone, say): nothing to route, publish or save (review 2.4).
        if (after === before) return
        _state.value = applyRoutes(before, after)
        scheduleSave()
    }

    /**
     * Marks many episodes played (or not) with one change: one change each copied the whole library every time (review 2.4).
     * A played one is no longer asked for, if its work hadn't finished ([notAskedFor], [stopWork]).
     */
    fun markPlayedAll(ids: Collection<String>, played: Boolean = true) {
        edit { d ->
            val now = System.currentTimeMillis()
            val eps = d.episodes.toMutableMap()
            for (id in ids) eps[id]?.let {
                eps[id] = it.copy(played = played, position = 0.0, playedAt = if (played) now else null).let { e -> if (played) e.notAskedFor() else e }
            }
            d.copy(episodes = eps, upNext = if (played) d.upNext - ids.toSet() else d.upNext)
        }
        if (played) stopWork(ids)
    }

    /**
     * After episodes were marked played: whoever is working on one stops ([onNotWanted]). They're no longer asked for
     * by then, so the queue can't pick one again; and a last word of progress that slipped in before the work stopped
     * is taken back, or a played episode would read "Downloading" from then on.
     */
    private fun stopWork(ids: Collection<String>) {
        val stop = onNotWanted ?: return
        ids.forEach(stop)
        edit { d ->
            val late = ids.filter { id -> d.episodes[id]?.let { it.played && !it.editRequested && it.state.isBusy } == true }
            if (late.isEmpty()) d else d.copy(episodes = d.episodes + late.associateWith { d.episodes.getValue(it).copy(state = EditState()) })
        }
    }

    /**
     * Puts episodes back as they were (an Undo), with one change. One that was waiting for work when it was marked
     * played is asked for again, in the place in line it had; the caller starts the queue.
     */
    fun restoreEpisodes(befores: List<Episode>) = edit { d ->
        val eps = d.episodes.toMutableMap()
        for (b in befores) eps[b.id]?.let {
            val back = it.copy(played = b.played, position = b.position, playedAt = b.playedAt)
            eps[b.id] = if (!b.waitingForWork || back.waitingForWork) back
                else back.copy(editRequested = true, requestedAt = b.requestedAt, retryAt = b.retryAt, editAttempts = b.editAttempts,
                    state = if (b.state.kind == "running") EditState("queued") else b.state)
        }
        d.copy(episodes = eps)
    }

    fun updateEpisode(id: String, change: (Episode) -> Episode) = edit { d ->
        val e = d.episodes[id] ?: return@edit d
        d.copy(episodes = d.episodes + (id to change(e)))
    }

    fun updatePodcast(id: String, change: (Podcast) -> Podcast) = edit { d ->
        d.copy(podcasts = d.podcasts.map { if (it.id == id) change(it) else it })
    }

    fun updateRules(id: String, change: (ShowRules) -> ShowRules) = updatePodcast(id) { it.copy(rules = change(it.rules)) }

    fun markPlayed(id: String, played: Boolean) {
        updateEpisode(id) {
            it.copy(played = played, position = 0.0, playedAt = if (played) System.currentTimeMillis() else null).let { e -> if (played) e.notAskedFor() else e }
        }
        if (played) { edit { it.copy(upNext = it.upNext - id) }; stopWork(listOf(id)) }
    }

    /** Deletes the audio and its edit. */
    fun deleteDownload(id: String) = deleteDownloads(listOf(id))

    /**
     * Deletes the audio and edits of [ids] with one change to the library. One change per episode copied and compared
     * the whole library each time: unsubscribing from a long show on the author's phone (15,000 episodes) spent over 8 s on
     * the main thread and Android closed the app as not responding (1.0.43).
     */
    fun deleteDownloads(ids: Collection<String>) {
        val eps = ids.mapNotNull { episode(it) }
        if (eps.isEmpty()) return
        dropFiles(eps)
        val gone = eps.mapTo(HashSet()) { it.id }
        edit { d ->
            // With its download and edit gone an episode isn't asked for any more. Every episode that came through the
            // queue keeps "asked for" once it's done; left so here, with no edit, it read as one still waiting to be
            // worked on, and the queue downloaded and edited it all over again, a day after it was played
            // (found on the emulator, Dec 8, before 1.0.65 went anywhere). Nothing is asked for again by tidying.
            d.copy(episodes = d.episodes.mapValues { (id, e) ->
                if (id in gone) e.copy(localFile = null, state = EditState(), editRequested = false, requestedAt = null, retryAt = null, editAttempts = 0) else e
            })
        }
    }

    /** The files of [eps]: audio and edits. Only the edits there are are touched, read from one listing of the folder. */
    private fun dropFiles(eps: Collection<Episode>) {
        val edits = analysisDir.list()?.toHashSet() ?: emptySet()
        for (e in eps) {
            localFile(e)?.delete()
            analysisWrites.remove(e.id)?.cancel()
            if ("${e.id}.json" in edits) File(analysisDir, "${e.id}.json").delete()
        }
        synchronized(analysisCache) { eps.forEach { analysisCache.remove(it.id) } }
    }

    /**
     * Frees space on the phone: downloads of episodes played over a day ago
     * or taken out of the feed, and files nothing refers to any more (left by
     * an interrupted download or a delete the app didn't get to finish).
     * [keep] is the episode loaded in the player.
     */
    /** Episodes deleted a moment ago whose Undo is still on screen: clean-up leaves their files (review 1.6). */
    val awaitingUndo: MutableSet<String> = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap())

    fun cleanUp(keep: String?) = scope.launch {
        awaitArchive()
        if (unreadable) return@launch
        val dayAgo = System.currentTimeMillis() - 86_400_000
        // Only an episode still waiting to be worked on is kept back. Every episode that came through the queue keeps
        // "asked for" once it's done, so asking for that alone left every played download on the phone for good (from
        // the Light Phone version's review, Dec 8).
        deleteDownloads(data.episodes.values.filter { e ->
            e.isDownloaded && e.id != keep && !e.waitingForWork && e.id !in awaitingUndo &&
                ((e.played && (e.playedAt ?: 0) < dayAgo) || e.dismissed)
        }.map { it.id })
        val files = data.episodes.values.mapNotNull { it.localFile }.toSet()
        val hourAgo = System.currentTimeMillis() - 3_600_000
        episodesDir.listFiles()?.forEach { f ->
            // Anything touched in the last hour may be a download still being saved.
            if (f.name !in files && f.lastModified() < hourAgo) f.delete()
        }
        dropShowless(keep)
        // A ".tmp" is an edit being written right now (its name doesn't match an episode): left alone for an hour.
        fun inFlight(f: File) = f.extension == "tmp" && f.lastModified() >= hourAgo
        analysisDir.listFiles()?.forEach { f -> if (!inFlight(f) && data.episodes[f.nameWithoutExtension]?.localFile == null) f.delete() }
        publishedDir.listFiles()?.forEach { f -> if (!inFlight(f) && data.episodes[f.nameWithoutExtension] == null) f.delete() }
    }

    /**
     * Episodes without a show, left by a refresh that finished just after their show was unfollowed (before 1.0.18),
     * unless they're downloaded; episodes of a show you don't follow that nothing was ever done with (one opened from a
     * show's details page and left: [addOne]); and unfollowed shows once none of their episodes are left. [keep] is the
     * episode loaded in the player.
     */
    private fun dropShowless(keep: String? = null) = edit { d ->
        val shows = d.podcasts.mapTo(HashSet()) { it.id }
        val followed = d.podcasts.filter { it.followed }.mapTo(HashSet()) { it.id }
        val listed = d.playlists.flatMapTo(HashSet()) { it.episodeIds }
        fun wanted(e: Episode) = e.podcastId in followed || e.isDownloaded || e.editRequested || e.position > 0 ||
            e.state != EditState() || e.id == keep || e.id in listed
        val eps = d.episodes.filterValues { (it.podcastId in shows || it.isDownloaded) && wanted(it) }
        val left = eps.values.mapTo(HashSet()) { it.podcastId }
        val pods = d.podcasts.filter { it.followed || it.id in left }
        if (eps.size == d.episodes.size && pods.size == d.podcasts.size) d
        else d.copy(podcasts = pods, episodes = eps, upNext = d.upNext.filter { it in eps },
            playlists = d.playlists.map { pl -> pl.copy(episodeIds = pl.episodeIds.filter { it in eps }) })
    }

    // endregion

    // region Subscribing

    /**
     * Follows a show. With [editNewest] (searching and adding one) it gets
     * easy defaults: new episodes are edited automatically, starting with the
     * newest right now. OPML imports keep "Ask me", so nothing floods the queue.
     * [known] is the feed, if a details page has already read it.
     */
    private fun newEpisodesDefault(): String = runCatching { app.clearcast.android.ClearcastApp.settings.v.newEpisodes }.getOrDefault("autoEdit")

    /**
     * Settings › My Feed › New episodes (1.0.58): every followed show at once, and new shows start the same way. A show
     * can still be set its own way afterwards, on its page.
     */
    fun setNewEpisodesForAll(policy: String) {
        edit { d -> d.copy(podcasts = d.podcasts.map { if (it.followed) it.copy(rules = it.rules.copy(newEpisodes = policy)) else it }) }
    }

    suspend fun subscribe(feedUrl: String, editNewest: Boolean = true, known: ParsedFeed? = null): Podcast {
        following(feedUrl)?.let { return it }
        // Network must stay off the UI thread (Android blocks it there).
        val feed = known ?: withContext(Dispatchers.IO) { FeedParser.fetch(feedUrl) }
        val now = System.currentTimeMillis()
        // Unfollowed with episodes kept: followed again, with the settings it had.
        val p = podcast(feedUrl)?.copy(followed = true, feedUrl = feedUrl, title = feed.title.ifBlank { feedUrl }, author = feed.author,
            artworkUrl = feed.artworkUrl, summary = feed.summary, language = feed.language, subscribedAt = now, lastRefreshed = now,
            explicit = feed.explicit == true)
            ?: Podcast(
                id = feedUrl, feedUrl = feedUrl, title = feed.title.ifBlank { feedUrl }, author = feed.author,
                artworkUrl = feed.artworkUrl, summary = feed.summary, language = feed.language,
                lastRefreshed = now, explicit = feed.explicit == true,
                // New episodes as Settings › My Feed says for every show (1.0.58); Automatic unless changed there.
                rules = ShowRules(newEpisodes = if (editNewest) newEpisodesDefault() else "ask").withMode(app.clearcast.android.ClearcastApp.settings.v.newShowMode),
            )
        edit { d -> d.copy(podcasts = d.podcasts.filter { it.id != p.id } + p) }
        val added = withContext(Dispatchers.Default) { merge(feed, p) }
        // The newest is got straight away only when new episodes come by themselves; Ask me and Ignore wait for you.
        added.maxByOrNull { it.pubDate }?.let { if (editNewest && p.rules.newEpisodes == "autoEdit") onFollowed?.invoke(it) else onNewEpisodes?.invoke(listOf(it)) }
        return p
    }

    /**
     * One episode of a show you don't follow (the author, Nov 23: "I may not want to subscribe and only listen to one"),
     * from the show's details page. The show is kept unfollowed, as after unsubscribing with episodes kept, only for
     * the episode's name, picture and rules: it's in no list of shows and never refreshed, and it goes once its
     * episodes have. Its rules are the ones following it would give, so following it later changes nothing about them.
     * A show you already follow just gets the episode, if it hasn't got it. Gives the episode, or null if the item has
     * no audio.
     */
    suspend fun addOne(feedUrl: String, feed: ParsedFeed, item: app.clearcast.android.feeds.ParsedItem): Episode? {
        val audio = item.audioUrl ?: return null
        // An old episode of a show you follow may be waiting in the archive: it's that one, not a second copy.
        awaitArchive()
        val p = podcast(feedUrl) ?: Podcast(
            id = feedUrl, feedUrl = feedUrl, title = feed.title.ifBlank { feedUrl }, author = feed.author,
            artworkUrl = feed.artworkUrl, summary = feed.summary, language = feed.language, followed = false, explicit = feed.explicit == true,
            // As Settings › My Feed has new shows, which is what following gives ([subscribe]): following it later
            // keeps these rules, and "Automatic" here made that follow Automatic whatever the listener had chosen
            // (from the Light Phone version's review, Dec 8).
            rules = ShowRules(newEpisodes = newEpisodesDefault()).withMode(app.clearcast.android.ClearcastApp.settings.v.newShowMode),
        )
        val guid = item.guid.ifBlank { audio }
        val id = Episode.makeId(p.id, guid)
        edit { d ->
            val pods = if (d.podcasts.any { it.id == p.id }) d.podcasts else d.podcasts + p
            if (d.episodes.containsKey(id)) { if (pods === d.podcasts) d else d.copy(podcasts = pods) }
            else d.copy(podcasts = pods, episodes = d.episodes + (id to Episode(id = id, podcastId = p.id, guid = guid,
                title = item.title.ifBlank { Words.of(R.string.work_untitled) }, pubDate = item.pubDate ?: System.currentTimeMillis(), audioUrl = audio,
                duration = item.duration, artworkUrl = item.artworkUrl, chaptersUrl = item.chaptersUrl,
                transcripts = item.transcripts.toList(), explicit = feed.explicitOf(item))))
        }
        keepNotes(mapOf(id to item.summary))
        return data.episodes[id]
    }

    /** The id an item of this feed has, or would have, in the library. */
    fun episodeId(feedUrl: String, item: app.clearcast.android.feeds.ParsedItem): String? {
        val audio = item.audioUrl ?: return null
        return Episode.makeId(podcast(feedUrl)?.id ?: feedUrl, item.guid.ifBlank { audio })
    }

    /**
     * Stops following a show (the author, Nov 14: "if it is downloaded and edited, leave it. But if not... they need to go").
     * Episodes downloaded and ready to play stay where they are, with the show kept, unfollowed, for their name and edit;
     * everything else of the show goes, downloads and all. With nothing kept, the show goes too.
     */
    fun unsubscribe(id: String) {
        // The files first, then one change to the library, which takes the episodes out anyway.
        dropFiles(episodes(id).filterNot(::keptAfterUnfollow))
        edit { d ->
            val eps = d.episodes.filterValues { it.podcastId != id || keptAfterUnfollow(it) }
            val keeps = eps.values.any { it.podcastId == id }
            val shows = if (keeps) d.podcasts.map { if (it.id == id) it.copy(followed = false) else it } else d.podcasts.filter { it.id != id }
            d.copy(podcasts = shows, episodes = eps, upNext = d.upNext.filter { it in eps },
                playlists = d.playlists.map { pl -> pl.copy(episodeIds = pl.episodeIds.filter { it in eps }) })
        }
    }

    suspend fun refresh(podcastId: String): Int {
        val p = following(podcastId) ?: return 0
        val feed = withContext(Dispatchers.IO) { FeedParser.fetch(p.feedUrl) }
        // Off the main thread: a long-running show has thousands of episodes to go through, and the refresh button
        // is on a screen you're still using.
        val fresh = withContext(Dispatchers.Default) {
            updatePodcast(p.id) { it.copy(lastRefreshed = System.currentTimeMillis(), artworkUrl = feed.artworkUrl ?: it.artworkUrl, explicit = feed.explicit == true) }
            merge(feed, p)
        }
        if (fresh.isNotEmpty()) onNewEpisodes?.invoke(fresh)
        return fresh.size
    }

    /** What checking every show came to: [fresh] new episodes, and how many of the [shows] couldn't be read. */
    data class Checked(val fresh: Int, val shows: Int, val failed: Int) {
        /** No show could be read (offline, say): "no new episodes" would be a guess. */
        val noneRead get() = shows > 0 && failed == shows
    }

    /** Checks every show, and says how many new episodes came in and how many shows couldn't be read. */
    suspend fun refreshAll(): Checked {
        var fresh = 0
        var failed = 0
        // Not a show waiting out its Undo: it's about to go.
        val all = shows()
        for (p in all) runCatching { refresh(p.id) }.onSuccess { fresh += it }.onFailure { failed++ }
        return Checked(fresh, all.size, failed)
    }

    /** Adds unseen items and returns them. */
    private suspend fun merge(feed: ParsedFeed, p: Podcast): List<Episode> {
        // Without the archive, its old episodes would come back as new.
        awaitArchive()
        // If it couldn't be read, they still might: only recent ones are added then.
        val addSince = if (archiveLost) System.currentTimeMillis() - ARCHIVE_AFTER_MS else Long.MIN_VALUE
        val before = data.episodes.keys
        val notes = mutableMapOf<String, String>()
        edit { d ->
            // Unfollowed while its feed was downloading: nothing comes back (before 1.0.18 a refresh brought every
            // episode back, without its show, when Undo ran out mid-download).
            if (d.podcasts.none { it.id == p.id && it.followed }) return@edit d
            val eps = d.episodes.toMutableMap()
            var changed = false
            for (item in feed.items) {
                val audio = item.audioUrl ?: continue
                val guid = item.guid.ifBlank { audio }
                val id = Episode.makeId(p.id, guid)
                val existing = eps[id]
                notes[id] = item.summary
                if (existing != null) {
                    val now = existing.copy(title = item.title, chaptersUrl = item.chaptersUrl,
                        transcripts = item.transcripts.toList(), duration = existing.duration ?: item.duration, explicit = feed.explicitOf(item))
                    // An episode that didn't change stays the same object, so nothing on screen redraws for it.
                    if (now != existing) { eps[id] = now; changed = true }
                } else if ((item.pubDate ?: Long.MAX_VALUE) >= addSince) {
                    val e = Episode(id = id, podcastId = p.id, guid = guid, title = item.title.ifBlank { Words.of(R.string.work_untitled) },
                        pubDate = item.pubDate ?: System.currentTimeMillis(), audioUrl = audio, duration = item.duration,
                        artworkUrl = item.artworkUrl, chaptersUrl = item.chaptersUrl,
                        transcripts = item.transcripts.toList(), explicit = feed.explicitOf(item))
                    eps[id] = e
                    changed = true
                }
            }
            if (changed) d.copy(episodes = eps) else d
        }
        keepNotes(notes)
        // Worked out afterwards: the edit above may run more than once if something else changes the library meanwhile.
        return data.episodes.values.filter { it.podcastId == p.id && it.id !in before }
    }

    // endregion

    // region Analysis

    /** An episode's edit, read from storage if need be: that takes a moment over a long transcript, so not while drawing. */
    fun analysis(id: String): Analysis? {
        analysisIfLoaded(id)?.let { return it }
        // One read at a time: a tap that lands while [warmAnalysis] is reading waits for that, rather than starting over.
        val read = analysisReads.getOrPut(id) { java.util.concurrent.FutureTask { readAnalysis(id) } }
        read.run()
        return try { read.get() } finally { analysisReads.remove(id, read) } // even if the read failed (review 8.7)
    }

    /** An episode's edit if it's in memory: safe while drawing. */
    fun analysisIfLoaded(id: String): Analysis? = synchronized(analysisCache) { analysisCache[id] }

    private fun readAnalysis(id: String): Analysis? {
        val f = File(analysisDir, "$id.json")
        if (!f.exists()) return null
        val a = runCatching { json.decodeFromString<Analysis>(f.readText()) }.getOrNull() ?: return null
        if (a.fileName != episode(id)?.localFile) return null
        // A newer one may have been saved while this was reading.
        return synchronized(analysisCache) { analysisCache.getOrPut(id) { a } }
    }

    /** Starts reading an edit that's about to be wanted (a finger is on its row), and what its page shows from it. */
    fun warmAnalysis(id: String) {
        if (analysisIfLoaded(id) != null || episode(id)?.localFile == null) return
        scope.launch { analysis(id)?.let { Profanity.tallyOf(it.transcript) } }
    }

    fun saveAnalysis(a: Analysis) {
        synchronized(analysisCache) { analysisCache[a.episodeId] = a }
        analysisVersion.value++
        // Written at once, so an edit's result is safe even if Android closes the app right after. Quick changes
        // after that (chapter ticks) are written once, as they end up: a long transcript takes a while to write,
        // and writes running side by side could finish out of order.
        val now = System.currentTimeMillis()
        val quick = now - (analysisWrittenAt.put(a.episodeId, now) ?: 0L) < 1_500
        analysisWrites.remove(a.episodeId)?.cancel()
        analysisWrites[a.episodeId] = scope.launch {
            if (quick) kotlinx.coroutines.delay(500)
            val f = File(analysisDir, "${a.episodeId}.json")
            val text = runCatching { json.encodeToString(a) }.getOrNull() ?: return@launch
            // Checked again once the lock is ours: a newer edit may have replaced this one while it waited (review 1.8).
            synchronized(analysisWriteLock) { if (isActive) writeWhole(f, text) }
        }
    }

    /** The show's own chapters and transcript for an episode, once read (they don't depend on the download). */
    fun published(id: String): Published? {
        publishedCache[id]?.let { return it }
        val f = File(publishedDir, "$id.json")
        if (!f.exists()) return null
        return runCatching { json.decodeFromString<Published>(f.readText()) }.getOrNull()
            // Kept before 1.0.2 with each line's label in its text.
            ?.let(app.clearcast.android.feeds.PublishedTranscript::withSpeakers)?.also { publishedCache[id] = it }
    }

    fun savePublished(id: String, p: Published) {
        publishedCache[id] = p
        analysisVersion.value++
        val f = File(publishedDir, "$id.json")
        scope.launch { runCatching { json.encodeToString(p) }.getOrNull()?.let { writeWhole(f, it) } }
    }

    /**
     * What the player shows: the edit's analysis, with the show's own chapters and transcript filling in
     * whatever it doesn't have yet (or ever, for As is shows and episodes still streaming).
     */
    fun shown(id: String): Analysis? = shown(id, analysis(id), published(id))

    /** [shown], with only what's already in memory: for a page's first draw, which mustn't wait for storage. */
    fun shownIfLoaded(id: String): Analysis? = shown(id, analysisIfLoaded(id), publishedCache[id])

    private fun shown(id: String, a: Analysis?, p: Published?): Analysis? {
        if (p == null) return a
        if (a == null) {
            if (p.chapters.isEmpty() && p.transcript.isEmpty()) return null
            return Analysis(episodeId = id, fileName = "", duration = episode(id)?.duration ?: 0.0, showChapters = p.chapters,
                transcript = p.transcript, speakers = p.speakers, turns = p.turns)
        }
        val chapters = a.showChapters.ifEmpty { p.chapters }
        if (a.transcript.isNotEmpty()) return a.copy(showChapters = chapters)
        return a.copy(showChapters = chapters, transcript = p.transcript, speakers = p.speakers, turns = p.turns)
    }

    // endregion

    // region Persistence

    private fun load(): LibraryData {
        if (!file.exists()) return LibraryData()
        val t0 = android.os.SystemClock.elapsedRealtime()
        // A read error isn't bad contents: try once more, then leave the file alone this run (nothing is saved over it, and
        // clean-up doesn't run). An empty library here used to let clean-up delete every download (review 1.2).
        val text = runCatching { file.readText() }.recoverCatching { Thread.sleep(200); file.readText() }.getOrElse {
            Problems.note("Reading the library", it)
            unreadable = true
            keepFile = true
            return LibraryData()
        }
        val t1 = android.os.SystemClock.elapsedRealtime()
        val d = runCatching { json.decodeFromString<LibraryData>(text) }.getOrElse {
            // The next save would write an empty library over this one, so it's moved aside first: a rename needs no free
            // space and can't half-fail. If neither a rename nor a copy works, it stays and nothing is saved over it.
            Problems.note("Reading the library", it)
            val aside = File(dir, "library-unreadable-${System.currentTimeMillis()}.json")
            if (!file.renameTo(aside) && runCatching { file.copyTo(aside) }.isFailure) keepFile = true
            unreadable = true
            return LibraryData()
        }
        val t2 = android.os.SystemClock.elapsedRealtime()
        app.clearcast.android.Startup.note("library.json ${text.length / 1024} KB (read ${t1 - t0}, decode ${t2 - t1}), ${d.episodes.size} episodes")
        // Saved by 0.3.34 or earlier, with each episode's show notes in it: they move to notes.json.
        notesToMove = d.episodes.filterValues { it.summary.isNotEmpty() }.mapValues { it.value.summary }
        // Work interrupted by the app closing isn't running any more; drop
        // references to files that are gone.
        return d.copy(episodes = d.episodes.mapValues { (_, e) ->
            var x = e
            // Requested edits that hadn't finished wait in line again; anything
            // else that was mid-way just stops.
            val unfinished = x.editRequested && !x.state.isDone && x.state.kind != "failed"
            if (unfinished) x = x.copy(state = EditState("queued"))
            else if (x.state.isBusy) x = x.copy(state = EditState())
            if (x.localFile != null && !File(episodesDir, x.localFile!!).exists()) x = x.copy(localFile = null)
            if (x.played && x.playedAt == null) x = x.copy(playedAt = System.currentTimeMillis())
            if (x.summary.isNotEmpty()) x = x.copy(summary = "")
            x
        })
    }

    /**
     * Saves at most every few seconds: the first change starts the clock, and
     * the save writes whatever is current then. Busy moments (playback,
     * editing progress) no longer rewrite the whole library each time.
     */
    private fun scheduleSave() {
        // Called inside [edit]'s lock. The save goes round again while something changed during the last write, and
        // only gives the job up under that same lock, so no change can slip between them unsaved (review 1.3).
        if (saveJob?.isActive == true) return
        saveJob = scope.launch {
            while (true) {
                delay(3000)
                val ok = saveNow()
                val again = synchronized(this@Library) {
                    (ok && data !== written).also { if (!it) saveJob = null }
                }
                if (!again) break
            }
        }
    }

    // Its own lock, not [edit]'s: writing a big library takes most of a second on the Kompakt, and the main
    // thread mustn't wait on it to change anything.
    private val saveLock = Any()

    /** Writes the library if it changed. False when it couldn't be (or mustn't be: [keepFile]). */
    fun saveNow(): Boolean { synchronized(saveLock) {
        // Moved to the new package name: its library is the one that counts now (Move.kt).
        if (keepFile || app.clearcast.android.Move.state == app.clearcast.android.Move.State.MOVED_OUT) return false
        // Leaving the app saves on the main thread, and writing it all out takes a moment: only if something changed.
        val now = data
        if (now === written) return true
        val tmp = File(dir, "library.json.tmp")
        // Until the archive is in, everything stays in the library: nothing may leave it for a file that isn't written.
        var episodes = now.episodes
        if (archiveIn && !archiveLost && !unreadable) {
            val (live, old) = split(now)
            // The archive first: if the app stops between the two, an episode is in both, and the library's copy wins.
            if (sameEpisodes(old, writtenArchive) || writeArchive(old).also { if (it) writtenArchive = old }) episodes = live
        }
        // Until notes.json has them, show notes from an older library are saved in it as before.
        val moving = notesToMove
        val d = if (moving.isEmpty()) now.copy(episodes = episodes)
            else now.copy(episodes = episodes.mapValues { (id, e) -> moving[id]?.let { e.copy(summary = it) } ?: e })
        return runCatching {
            tmp.writeText(json.encodeToString(d))
            if (tmp.renameTo(file)) { written = now; true } else { tmp.delete(); false }
        }.getOrElse {
            // A full phone, or a value JSON can't hold: say so once (it was silent, review 1.4), and leave no half file.
            tmp.delete()
            if (!saveFailureNoted) { saveFailureNoted = true; Problems.note("Saving the library", it) }
            false
        }
    } }

    // endregion

    companion object {
        // Default values aren't written, which keeps the library file small.
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
        /** Episodes older than this (and not played lately) can wait in the archive. */
        const val ARCHIVE_AFTER_MS = 60L * 86_400_000
        /** Each show's newest episodes always stay in the library. */
        const val KEEP_NEWEST = 30
    }
}

/** How far back the New tab looks. */
const val NEW_DAYS = 14

/**
 * The New tab (the author: "ONLY see what's new in newest order of release ... what was released from the creators"): every
 * unplayed episode of the shows you follow from the last [NEW_DAYS] days, newest release first. Unlike My Feed it doesn't
 * matter whether an episode is downloaded, edited or started, how a show's new episodes arrive, or how many a show has.
 * Ones you've cleared away (swiped, deleted) stay out, and so do shows you've unsubscribed from or that are waiting out
 * an Undo ([following] has only the shows to list).
 */
fun newReleases(episodes: Collection<Episode>, now: Long, following: Set<String>): List<Episode> {
    val cutoff = now - NEW_DAYS * 86_400_000L
    return episodes.filter { !it.played && !it.dismissed && it.podcastId in following && it.pubDate > cutoff }
        .sortedWith(compareByDescending<Episode> { it.pubDate }.thenBy { it.title })
}

/**
 * An episode that stays when you unsubscribe from its show: downloaded and ready to play (edited, or as is for a show
 * that isn't edited), and not played yet.
 */
fun keptAfterUnfollow(e: Episode) = e.isDownloaded && e.state.isDone && !e.played
