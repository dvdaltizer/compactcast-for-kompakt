package app.clearcast.android.model

import android.content.Context
import app.clearcast.android.R
import app.clearcast.android.Words
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** App-wide preferences. */
class Settings(context: Context) {
    private val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    data class Values(
        val chatModel: String,
        val globalInstructions: String,
        val skipBack: Int,
        val skipForward: Int,
        val speed: Float,
        val smartSpeed: Boolean,
        /** Voice Boost: louder, more even voices (1.0.63). Off unless switched on. */
        val voiceBoost: Boolean = false,
        val autoSkip: Boolean,
        val notify: Boolean,
        val refreshHours: Int,
        val timeSaved: Double,
        /** Swear words muted by Clean listening as they played. */
        val wordsMuted: Int = 0,
        /** Faster transcription settings, and top priority while the app is open. */
        val turbo: Boolean,
        /** "groq" (cloud) or "device" (offline on this phone). */
        val transcriber: String,
        /** Groq API key, kept in this app's private storage. */
        val groqKey: String,
        /** Who decides the cuts: "chatgpt" (sign in, a paid plan) or "gemini" (free key; a new install's choice). */
        val editor: String,
        val geminiKey: String,
        /** Unused since 1.0.48: Gemini picks its models by job (Gemini.kt). Kept so old settings still read. */
        val geminiModel: String,
        /** Most episodes of one show waiting in My Feed (-1 = no limit); shows can override it. */
        val feedLimit: Int,
        /** Show where you are in the whole episode beside the chapter times (for sharing timestamps). */
        val showEpisodeTime: Boolean,
        /** My Feed's order: "newest", "oldest", "shortest" or "show". */
        val feedSort: String,
        /** At the end of an episode, the next ready one in My Feed plays. */
        val continuousPlayback: Boolean,
        /** My Feed in sections (Ready, Editing, In progress, Not edited); off, one list in the chosen order. */
        val groupFeed: Boolean,
        /** A Snips tab on the home screen once you've snipped something (off: snips stay in the player's More menu). */
        val snipsTab: Boolean,
        /** Mutes swearing and censors it in transcripts. */
        val cleanListening: Boolean,
        /** With Clean listening: God's name in vain ("oh my God") is muted too. */
        val muteGodsName: Boolean,
        /** With Clean listening: sexual content is skipped. */
        val skipSexual: Boolean,
        /** Before a new episode first plays, what's in it (swearing, God's name, sexual content). */
        val contentNotice: Boolean,
        /** What's in it plays the episode by itself after a 5-second countdown; off, it waits for Play. */
        val noticeAutoplay: Boolean = true,
        /** Snip tools: keys you pasted, Notion's database, and the Obsidian folder (a document-tree URI). */
        val notionKey: String,
        val notionDatabase: String,
        val notionDatabaseName: String,
        val readwiseKey: String,
        val obsidianFolder: String,
        val obsidianFolderName: String,
        /** New snips go to the connected tools on their own. */
        val snipAutoSend: Boolean,
        val tabOrder: List<Int> = listOf(0, 5, 1, 2, 3, 4),
        /** Tabs switched off in Settings › Tabs, by number. Snips' own switch is [snipsTab]. */
        val hiddenTabs: Set<Int> = emptySet(),
        /** How a newly followed show is handled: "edit" (AI edits), "chapters" (chapters only), "transcript" (transcript only) or "asIs". */
        val newShowMode: String = "edit",
        /** Downloads and uploads to Groq wait for Wi-Fi (an unmetered network); Play still streams on mobile data. */
        val wifiOnly: Boolean = false,
        /** My Feed and New as plain rows ("list"), or with each episode's artwork beside it ("art"). */
        val feedLook: String = "list",
        /** Shows as a grid of their artwork ("art"), or as a list ("list"). */
        val showsLook: String = "art",
        /** The player shows the episode's artwork; off, its show and title in large words instead (forum, Nov 30). */
        val playerArt: Boolean = true,
        /**
         * Show notes' links are underlined and open in a browser; off, the notes are plain text and bare web addresses
         * are left out (forum, Nov 30). Off on a new install: the Kompakt keeps its browser out of sight on purpose.
         */
        val notesLinks: Boolean = true,
        /** "autoEdit", "ask" or "ignore": what a newly followed show does with its new episodes (Settings › My Feed). */
        val newEpisodes: String = "autoEdit",
        /**
         * Episodes their feed marks explicit are left out of My Feed, New and show pages, and aren't downloaded by
         * themselves. On for a new install, as Mudita recommends for InkApps (Nov 25); a switch in Clean listening.
         */
        val hideExplicit: Boolean = false,
    ) {
        /** Whether tab [id] is switched on (Snips has its own switch, also in Settings › Snips). */
        fun tabOn(id: Int) = if (id == 4) snipsTab else id !in hiddenTabs

        /** Tab [id] switched on or off. */
        fun withTab(id: Int, on: Boolean) = if (id == 4) copy(snipsTab = on) else copy(hiddenTabs = if (on) hiddenTabs - id else hiddenTabs + id)

        val useGroq get() = transcriber == "groq" && groqKey.isNotBlank()
        /** Transcription can run: on this phone, or Groq with a key. */
        val transcriptionReady get() = transcriber == "device" || groqKey.isNotBlank()
    }

    /** The service keys, kept sealed (security check-up 2026-11-12, SEC-1); ones saved plain before are sealed now. */
    private val secretKeys = SECRET_KEYS

    init {
        // A new install has no settings at all yet. It starts with three tabs, as Mudita's design asks (2 or 3): My Feed,
        // New and Shows. Snips stay in the player's More menu and Downloads among the hidden tabs, each a switch away in
        // Settings › Tabs. Saved once, so an update never hides anyone's tabs (1.0.22).
        val fresh = p.all.isEmpty()
        val e = p.edit()
        var changed = false
        for (k in secretKeys) Sealed.migrate(p.getString(k, null))?.let { e.putString(k, it); changed = true }
        if (!p.contains("hiddenTabs")) { e.putString("hiddenTabs", if (fresh) NEW_INSTALL_HIDDEN.joinToString(",") else ""); changed = true }
        if (!p.contains("snipsTab")) { e.putBoolean("snipsTab", !fresh); changed = true }
        // The next episode doesn't play by itself on a new install (1.0.24); it's a switch in Settings › Playback.
        // What's in it keeps its 5 s countdown (the author, 1.0.25: someone who presses Play in the car shouldn't have to
        // touch the screen again). It only plays what the listener just pressed Play on, and Clean listening's
        // "Play after 5 seconds" turns it off.
        if (fresh) { e.putBoolean("continuousPlayback", false); changed = true }
        // Downloads wait for Wi-Fi on a new install (1.0.27): an episode is 50–150 MB, and many Kompakt owners have small
        // data plans. Installs from before keep downloading as they did; it's a switch in Settings › My Feed.
        if (fresh) { e.putBoolean("wifiOnly", true); changed = true }
        // Explicit episodes are hidden on a new install (1.0.44, Mudita's recommendation for InkApps: an explicit filter
        // on by default that listeners can turn off). Installs from before keep seeing them.
        if (fresh) { e.putBoolean("hideExplicit", true); changed = true }
        // Gemini is the editor a new install offers first (1.0.46): it works with a free key, where ChatGPT's sign-in
        // needs a paid plan. Installs from before keep the editor they had.
        if (fresh) { e.putString("editor", "gemini"); changed = true }
        // Show notes are plain text on a new install (1.0.58, a listener on Mudita's forum): links lead to a browser the
        // Kompakt keeps out of sight. Installs from before keep their links; it's a switch in Settings › Display.
        if (fresh) { e.putBoolean("notesLinks", false); changed = true }
        if (changed) e.apply()
    }

    private val _values = MutableStateFlow(read())
    val values: StateFlow<Values> = _values
    val v get() = _values.value

    private fun read() = Values(
        chatModel = p.getString("chatModel", "") ?: "",
        globalInstructions = p.getString("globalInstructions", "") ?: "",
        skipBack = p.getInt("skipBack", 15),
        skipForward = p.getInt("skipForward", 30),
        speed = p.getFloat("speed", 1f),
        smartSpeed = p.getBoolean("smartSpeed", true),
        voiceBoost = p.getBoolean("voiceBoost", false),
        autoSkip = p.getBoolean("autoSkip", true),
        notify = p.getBoolean("notify", true),
        refreshHours = p.getInt("refreshHours", 2),
        timeSaved = p.getFloat("timeSaved", 0f).toDouble(),
        wordsMuted = p.getInt("wordsMuted", 0),
        turbo = p.getBoolean("turbo", true),
        transcriber = p.getString("transcriber", "groq") ?: "groq",
        groqKey = Sealed.open(p.getString("groqKey", "")),
        editor = p.getString("editor", "chatgpt") ?: "chatgpt",
        geminiKey = Sealed.open(p.getString("geminiKey", "")),
        geminiModel = p.getString("geminiModel", "") ?: "",
        feedLimit = p.getInt("feedLimit", 3),
        showEpisodeTime = p.getBoolean("showEpisodeTime", true),
        feedSort = p.getString("feedSort", "newest") ?: "newest",
        continuousPlayback = p.getBoolean("continuousPlayback", true),
        groupFeed = p.getBoolean("groupFeed", p.getBoolean("welcomed", false)),
        snipsTab = p.getBoolean("snipsTab", true),
        cleanListening = p.getBoolean("cleanListening", false),
        muteGodsName = p.getBoolean("muteGodsName", true),
        skipSexual = p.getBoolean("skipSexual", true),
        contentNotice = p.getBoolean("contentNotice", true),
        noticeAutoplay = p.getBoolean("noticeAutoplay", true),
        notionKey = Sealed.open(p.getString("notionKey", "")),
        notionDatabase = p.getString("notionDatabase", "") ?: "",
        notionDatabaseName = p.getString("notionDatabaseName", "") ?: "",
        readwiseKey = Sealed.open(p.getString("readwiseKey", "")),
        obsidianFolder = p.getString("obsidianFolder", "") ?: "",
        obsidianFolderName = p.getString("obsidianFolderName", "") ?: "",
        snipAutoSend = p.getBoolean("snipAutoSend", true),
        tabOrder = validTabOrder(p.getString("tabOrder", "0,1,2,3,4").orEmpty().split(",").mapNotNull { it.toIntOrNull() }),
        hiddenTabs = p.getString("hiddenTabs", "").orEmpty().split(",").mapNotNull { it.toIntOrNull() }.filter { it in TAB_NAMES.indices && it != 4 }.toSet(),
        newShowMode = p.getString("newShowMode", "edit")?.takeIf { it in setOf("edit", "chapters", "transcript", "asIs") } ?: "edit",
        wifiOnly = p.getBoolean("wifiOnly", false),
        // 1.0.30's grids of My Feed ("art2", "art3") are artwork beside the rows now.
        feedLook = when (p.getString("feedLook", "list")) { "art", "art2", "art3" -> "art"; else -> "list" },
        showsLook = if (p.getString("showsLook", "art") == "list") "list" else "art",
        playerArt = p.getBoolean("playerArt", true),
        notesLinks = p.getBoolean("notesLinks", true),
        newEpisodes = p.getString("newEpisodes", "autoEdit")?.takeIf { it in setOf("autoEdit", "ask", "ignore") } ?: "autoEdit",
        hideExplicit = p.getBoolean("hideExplicit", false),
    )

    /** The welcome has been shown (kept apart from [Values]: nothing on screen follows it). */
    var welcomed: Boolean
        get() = p.getBoolean("welcomed", false)
        set(value) { p.edit().putBoolean("welcomed", value).apply() }

    /** How to turn a page and go back has been said, the first time the transcript's reading mode opened. */
    var readingHint: Boolean
        get() = p.getBoolean("readingHint", false)
        set(value) { p.edit().putBoolean("readingHint", value).apply() }

    /**
     * The set-up the backlog of as-is episodes was last taken for ("ai=true,transcription=true"; empty with nothing
     * set up): the newest few are asked for once per set-up, not at every start of the app (from the Light Phone
     * version's review, Dec 8; [app.clearcast.android.edit.WorkService.backlog]). Null until first saved, which is an
     * install from before. Kept apart from [Values]: nothing on screen follows it.
     */
    var plainBacklogFor: String?
        get() = p.getString("plainBacklogFor", null)
        set(value) { p.edit().putString("plainBacklogFor", value.orEmpty()).apply() }

    /** When the bar last offered to allow background play ([app.clearcast.android.play.BackgroundPlay]). */
    var backgroundOfferedAt: Long
        get() = p.getLong("backgroundOfferedAt", 0)
        set(value) { p.edit().putLong("backgroundOfferedAt", value).apply() }

    /** Tabs: 0 My Feed, 1 Shows, 2 Downloads, 3 Playlists, 4 Snips. A saved order missing a newer tab gets it at the end. */
    companion object {
        /** The settings kept sealed; a move to the new package hands them over opened (Move.kt). */
        val SECRET_KEYS = listOf("groqKey", "geminiKey", "notionKey", "readwiseKey")
        /**
         * Tabs by number, as saved in "tabOrder" (New, 5, came last, in 1.0.14). Only the numbers are saved; the names
         * are in today's language.
         */
        val TAB_NAMES: List<String> get() = listOf(
            Words.of(R.string.settings_tab_my_feed), Words.of(R.string.settings_tab_shows), Words.of(R.string.settings_tab_downloads),
            Words.of(R.string.settings_tab_playlists), Words.of(R.string.settings_tab_snips), Words.of(R.string.settings_tab_new))

        /** Tabs a new install starts with switched off: Downloads (Snips has its own switch, off too; see init). */
        val NEW_INSTALL_HIDDEN = setOf(2)

        /** Every tab once. New, if an order saved before it doesn't have it, goes right after My Feed. */
        fun validTabOrder(order: List<Int>): List<Int> {
            val known = order.filter { it in TAB_NAMES.indices }.distinct().ifEmpty { listOf(0) }
            val withNew = if (5 in known) known else known.indexOf(0).let { i ->
                if (i < 0) known + 5 else known.take(i + 1) + 5 + known.drop(i + 1)
            }
            return (withNew + TAB_NAMES.indices).distinct()
        }

        /**
         * The tabs that can be on the home screen, in order: Playlists once you've made one, Snips once you've snipped
         * something. Settings › Tabs lists these, switched on or off.
         */
        fun availableTabs(order: List<Int>, hasPlaylists: Boolean, hasSnips: Boolean) =
            order.filter { (it != 3 || hasPlaylists) && (it != 4 || hasSnips) }

        /** The home screen's tabs: the available ones switched on, and My Feed if that leaves none. */
        fun shownTabs(available: List<Int>, on: (Int) -> Boolean) = available.filter(on).ifEmpty { listOf(0) }
    }

    /** One change at a time: it's called from the main thread and from background work (review 1.7). */
    @Synchronized fun update(change: (Values) -> Values) {
        val o = v
        val n = change(o)
        val e = p.edit()
            .putString("chatModel", n.chatModel)
            .putString("globalInstructions", n.globalInstructions)
            .putInt("skipBack", n.skipBack)
            .putInt("skipForward", n.skipForward)
            .putFloat("speed", n.speed)
            .putBoolean("smartSpeed", n.smartSpeed)
            .putBoolean("voiceBoost", n.voiceBoost)
            .putBoolean("autoSkip", n.autoSkip)
            .putBoolean("notify", n.notify)
            .putInt("refreshHours", n.refreshHours)
            .putFloat("timeSaved", n.timeSaved.toFloat())
            .putInt("wordsMuted", n.wordsMuted)
            .putBoolean("turbo", n.turbo)
            .putString("transcriber", n.transcriber)
            .putString("editor", n.editor)
            .putString("geminiModel", n.geminiModel)
            .putInt("feedLimit", n.feedLimit)
            .putBoolean("showEpisodeTime", n.showEpisodeTime)
            .putString("feedSort", n.feedSort)
            .putBoolean("continuousPlayback", n.continuousPlayback)
            .putBoolean("groupFeed", n.groupFeed)
            .putBoolean("snipsTab", n.snipsTab)
            .putBoolean("cleanListening", n.cleanListening)
            .putBoolean("muteGodsName", n.muteGodsName)
            .putBoolean("skipSexual", n.skipSexual)
            .putBoolean("contentNotice", n.contentNotice)
            .putBoolean("noticeAutoplay", n.noticeAutoplay)
            .putString("notionDatabase", n.notionDatabase)
            .putString("notionDatabaseName", n.notionDatabaseName)
            .putString("obsidianFolder", n.obsidianFolder)
            .putString("obsidianFolderName", n.obsidianFolderName)
            .putBoolean("snipAutoSend", n.snipAutoSend)
            .putString("tabOrder", validTabOrder(n.tabOrder).joinToString(","))
            .putString("hiddenTabs", n.hiddenTabs.sorted().joinToString(","))
            .putString("newShowMode", n.newShowMode)
            .putBoolean("wifiOnly", n.wifiOnly)
            .putString("feedLook", n.feedLook)
            .putString("showsLook", n.showsLook)
            .putBoolean("playerArt", n.playerArt)
            .putBoolean("notesLinks", n.notesLinks)
            .putString("newEpisodes", n.newEpisodes)
            .putBoolean("hideExplicit", n.hideExplicit)
        // Sealing is a keystore operation, so a key is only sealed again when it changes. Most saves (the muted-word
        // tally among them, once per word) leave the keys as they are.
        fun secret(key: String, was: String, now: String) { if (now != was) e.putString(key, Sealed.seal(now)) }
        secret("groqKey", o.groqKey, n.groqKey)
        secret("geminiKey", o.geminiKey, n.geminiKey)
        secret("notionKey", o.notionKey, n.notionKey)
        secret("readwiseKey", o.readwiseKey, n.readwiseKey)
        e.apply()
        _values.value = n
    }

    /** A stable ID for this installation (used by Sign in with ChatGPT). */
    @Synchronized fun hostId(): String {
        p.getString("hostId", null)?.let { return it }
        val id = "urn:uuid:" + java.util.UUID.randomUUID().toString()
        p.edit().putString("hostId", id).apply()
        return id
    }

    var issuedClientId: String?
        get() = p.getString("chatgptClientId", null)
        set(value) { p.edit().putString("chatgptClientId", value).apply() }
}
