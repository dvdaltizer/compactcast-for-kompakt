package app.clearcast.android

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.clearcast.android.ui.AddScreen
import app.clearcast.android.ui.EpisodeScreen
import app.clearcast.android.ui.HomeScreen
import app.clearcast.android.ui.PlayingScreen
import app.clearcast.android.ui.SettingsScreen
import app.clearcast.android.ui.ShowScreen
import app.clearcast.android.ui.ShowSettingsScreen
import app.clearcast.android.ui.SignInScreen
import com.mudita.mmd.ThemeMMD
import com.mudita.mmd.components.buttons.ButtonMMD
import com.mudita.mmd.components.divider.HorizontalDividerMMD
import com.mudita.mmd.components.text.TextMMD

sealed interface Screen {
    data object Home : Screen
    data class Show(val id: String) : Screen
    /** A show found by search, before it's added. */
    data class ShowPreview(val show: app.clearcast.android.feeds.SearchResult) : Screen
    data class ShowSettings(val id: String) : Screen
    /** One part of a show's settings: "editing", "episodes", "cuts" or "listening". */
    data class ShowSettingsPart(val id: String, val part: String) : Screen
    data class Episode(val id: String) : Screen
    data object Playing : Screen
    data object Settings : Screen
    /** Settings › search: any setting on any Settings screen, by name. */
    data object SettingsSearch : Screen
    /** Search your shows' episodes (1.0.58), from the home screen's magnifier. */
    data object EpisodeSearch : Screen
    data object SettingsPlayback : Screen
    data object SettingsBackground : Screen
    data object SettingsAi : Screen
    data object SettingsEditor : Screen
    data object SettingsTranscription : Screen
    data object SettingsClean : Screen
    data object SettingsFeed : Screen
    data object SettingsLook : Screen
    /** One setting's choices on a screen of their own (Speed, Order, New shows…). */
    data class SettingsPick(val which: String) : Screen
    data object SettingsSnips : Screen
    data object SettingsTabs : Screen
    /** The tabs switched off in Settings › Tabs, each still a tap away. */
    data object SettingsHidden : Screen
    /** One home-screen tab on its own screen (a hidden one, from Settings › Hidden tabs). */
    data class Tab(val id: Int) : Screen
    data object SettingsAbout : Screen
    /** Settings › About › Buy me a coffee: the tip page's address, as a QR code and in plain words. */
    data object Coffee : Screen
    /** Privacy and terms: the list of documents, with who made the app (1.0.61). */
    data object SettingsLegal : Screen
    /** One of them, by [app.clearcast.android.ui.Document]'s id. */
    data class LegalDoc(val id: String) : Screen
    data object Report : Screen
    data class SpeakerName(val episodeId: String, val speakerId: Int) : Screen
    data object Add : Screen
    data object SignIn : Screen
    /** Instructions editor: every show (null) or one show. */
    data class Instructions(val showId: String?) : Screen
    data object GroqKey : Screen
    data object GeminiKey : Screen
    data object ScanSetup : Screen
    data object Snips : Screen
    /** Connecting a snip tool ("notion", "readwise", "obsidian"). */
    data class SnipTool(val tool: String) : Screen
    data object Welcome : Screen
    /** A playlist, and adding episodes to one (or a new one). */
    data class PlaylistView(val id: String) : Screen
    data class AddToPlaylist(val ids: List<String>) : Screen
    /** Choosing a snip's lines: around [at] in an episode, or changing snip [snipId]. */
    data class SnipEdit(val episodeId: String, val at: Double, val snipId: String?) : Screen
}

/** A plain back stack: no transitions, which suits E Ink. [closed] is told about each screen that's left for good. */
class Nav(private val stack: SnapshotStateList<Screen>, private val closed: (Screen) -> Unit = {}) {
    fun open(s: Screen) {
        // The player is opened from many places; keep one copy of it, on top.
        if (s == Screen.Playing) { if (stack.last() == s) return; stack.remove(s) }
        stack.add(s)
    }
    /** Puts [s] where the top screen is, so back skips what it replaced. */
    fun replace(s: Screen) { closed(stack.removeAt(stack.lastIndex)); stack.add(s) }
    fun back() { if (stack.size > 1) closed(stack.removeAt(stack.lastIndex)) }
    fun home() { while (stack.size > 1) closed(stack.removeAt(stack.lastIndex)) }
}

class MainActivity : ComponentActivity() {
    private val stack = mutableStateListOf<Screen>(Screen.Home)

    /** False while the library moves in from the old package, or once this one has moved out (Move.kt). */
    private val ready get() = Move.state == Move.State.NONE
    private var showingMove = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Startup.mark("activity")
        if (!ready) {
            showingMove = true
            setContent { ThemeMMD { app.clearcast.android.ui.MoveScreen(this) } }
            return
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerForActivityResult(ActivityResultContracts.RequestPermission()) {}.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        // Volume buttons change playback volume here, not the ringer.
        volumeControlStream = android.media.AudioManager.STREAM_MUSIC
        ClearcastApp.player.restoreLast()
        Startup.mark("restore")
        // The welcome, once, for someone new (people who already follow shows skip it).
        if (!ClearcastApp.settings.welcomed) {
            ClearcastApp.settings.welcomed = true
            if (ClearcastApp.lib.state.value.podcasts.isEmpty()) stack.add(Screen.Welcome)
        }
        openFromIntent(intent)
        setContent { ThemeMMD { App(stack) } }
        androidx.core.view.OneShotPreDrawListener.add(window.decorView) { window.decorView.post { Startup.done() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (ready) openFromIntent(intent)
    }

    private fun openFromIntent(i: Intent?) {
        // clearcast://follow?url=<feed>: a show to look at and maybe add (Actions.openFollowLink). Handled once, so
        // reopening Clearcast later doesn't bring the page back.
        val link = i?.data
        if (link?.scheme == "clearcast" && link.host == "follow") {
            val feed = link.getQueryParameter("url")?.trim()
            if (feed != null && (feed.startsWith("https://") || feed.startsWith("http://"))) {
                Actions.openFollowLink(feed) { stack.add(it) }
            }
            i.data = null
            return
        }
        // Each handled once: kept on the intent, they opened the screen again whenever the app was rebuilt or reopened
        // from recent apps (review 4.4).
        if (i?.getStringExtra(OPEN) == OPEN_BACKGROUND) {
            i.removeExtra(OPEN)
            if (stack.last() != Screen.SettingsBackground) stack.add(Screen.SettingsBackground)
            return
        }
        val id = i?.getStringExtra("episodeId") ?: return
        i.removeExtra("episodeId")
        // An "Episode ready" notification for an episode deleted since opens nothing.
        if (ClearcastApp.lib.episode(id) == null) return
        stack.add(Screen.Episode(id))
    }

    companion object {
        /** A screen to open from outside the UI (the feedback bar's Allow). */
        const val OPEN = "open"
        const val OPEN_BACKGROUND = "backgroundPlay"
    }

    /**
     * The side buttons change podcast volume while Clearcast is open, playing
     * or not (the stream setting alone leaves them on the ringer when nothing plays). Paused in the transcript's reading
     * mode, they turn its pages, as the Bible's do.
     */
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent?): Boolean {
        val turn = app.clearcast.android.ui.PageTurns.handler
        if (turn != null && !ClearcastApp.player.player.isPlaying && (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP || keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN)) {
            if (event?.repeatCount == 0) turn(keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN)
            return true
        }
        val dir = when (keyCode) {
            android.view.KeyEvent.KEYCODE_VOLUME_UP -> android.media.AudioManager.ADJUST_RAISE
            android.view.KeyEvent.KEYCODE_VOLUME_DOWN -> android.media.AudioManager.ADJUST_LOWER
            else -> return super.onKeyDown(keyCode, event)
        }
        getSystemService(android.media.AudioManager::class.java)
            .adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, dir, android.media.AudioManager.FLAG_SHOW_UI)
        return true
    }

    override fun onResume() {
        super.onResume()
        // Moved out while this screen was in the background: it says where the library went instead.
        if (!ready) { if (!showingMove) recreate(); return }
        ClearcastApp.resumed.value = true
        app.clearcast.android.play.BackgroundPlay.onAppResumed(this)
        ClearcastApp.player.keepForeground()
    }
    override fun onPause() { if (ready) { ClearcastApp.resumed.value = false; Actions.cancelNotice() }; super.onPause() }

    override fun onStart() {
        super.onStart()
        if (!ready) return
        ClearcastApp.foreground.value = true
        app.clearcast.android.edit.EditRunner.appOpened(this)
        // Edits the background job left unfinished carry on here, faster and with progress.
        app.clearcast.android.edit.WorkService.kick(this)
    }

    override fun onStop() {
        super.onStop()
        if (!ready) return
        ClearcastApp.foreground.value = false
        Actions.commitPending()
        ClearcastApp.lib.saveNow()
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun App(stack: SnapshotStateList<Screen>) {
    // Each screen on the stack keeps its place (its tab, its page) while another is open over it; closing it forgets.
    val places = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val nav = androidx.compose.runtime.remember(stack, places) { Nav(stack) { places.removeState(it.toString()) } }
    BackHandler(enabled = stack.size > 1) { nav.back() }
    val top = stack.last()
    // E Ink shows nothing while a finger is down, so a tap that drifts a little and gets taken for the start of a swipe
    // just looks like the app ignoring you. It takes a clearer movement to be a swipe here (2 mm, not 1.3).
    val touch = androidx.compose.ui.platform.LocalViewConfiguration.current
    val slop = with(androidx.compose.ui.platform.LocalDensity.current) { TAP_DRIFT.toPx() }
    val steady = androidx.compose.runtime.remember(touch, slop) {
        object : androidx.compose.ui.platform.ViewConfiguration by touch { override val touchSlop = maxOf(touch.touchSlop, slop) }
    }
    val keyboard = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
    // The mini player is for browsing: it stays off the player itself and off settings and
    // typing screens, where it would sit on top of the last buttons. While selecting, the bottom row has its place.
    val noMiniPlayer = top == Screen.Playing || top == Screen.Settings || top == Screen.SettingsSearch || top == Screen.SettingsPlayback || top == Screen.SettingsBackground || top == Screen.SettingsAi ||
        top == Screen.SettingsEditor || top == Screen.SettingsTranscription || top == Screen.SettingsClean ||
        top == Screen.SettingsFeed || top == Screen.SettingsLook || top is Screen.SettingsPick || top == Screen.SettingsSnips ||
        top == Screen.SettingsTabs || top == Screen.SettingsHidden || top == Screen.SettingsAbout || top == Screen.Coffee || top == Screen.SettingsLegal || top is Screen.LegalDoc || top == Screen.Report || top is Screen.SpeakerName || top == Screen.Add || top == Screen.SignIn ||
        top == Screen.GroqKey || top == Screen.GeminiKey || top == Screen.ScanSetup || top is Screen.Instructions || top is Screen.ShowSettings || top is Screen.ShowSettingsPart ||
        top is Screen.SnipTool || top == Screen.Welcome || top is Screen.SnipEdit || top is Screen.AddToPlaylist || app.clearcast.android.ui.Picking.anyOn
    val loaded = ClearcastApp.player.loaded.collectAsState()
    val hasEpisode by androidx.compose.runtime.remember { androidx.compose.runtime.derivedStateOf { loaded.value.episodeId != null } }
    val mini = !keyboard && !noMiniPlayer && hasEpisode
    // With a mini player or on an episode list the banner sits over the screen's bottom, above the mini player, so nothing changes size.
    // Now Playing too: taking its own room there shrank the artwork and moved everything up, and back, two whole-screen
    // redraws for a confirmation (Snipped, the sleep timer). It covers the bottom row for those seconds; ✕ clears it.
    val over = mini || top == Screen.Home || top is Screen.Tab || top is Screen.Show || top is Screen.PlaylistView || top == Screen.Playing
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalViewConfiguration provides steady) {
    Column(Modifier.fillMaxSize().background(Color.White).systemBarsPadding()) {
        Box(Modifier.weight(1f)) {
            places.SaveableStateProvider(top.toString()) { when (top) {
                Screen.Home -> HomeScreen(nav)
                is Screen.Show -> ShowScreen(nav, top.id)
                is Screen.ShowPreview -> app.clearcast.android.ui.ShowPreviewScreen(nav, top.show)
                is Screen.ShowSettings -> ShowSettingsScreen(nav, top.id)
                is Screen.Episode -> EpisodeScreen(nav, top.id)
                is Screen.ShowSettingsPart -> app.clearcast.android.ui.ShowSettingsPartScreen(nav, top.id, top.part)
                Screen.Playing -> PlayingScreen(nav)
                Screen.Settings -> SettingsScreen(nav)
                Screen.SettingsSearch -> app.clearcast.android.ui.SettingsSearchScreen(nav)
                Screen.EpisodeSearch -> app.clearcast.android.ui.EpisodeSearchScreen(nav)
                Screen.SettingsPlayback -> app.clearcast.android.ui.SettingsPlaybackScreen(nav)
                Screen.SettingsBackground -> app.clearcast.android.ui.SettingsBackgroundScreen(nav)
                Screen.SettingsAi -> app.clearcast.android.ui.SettingsAiScreen(nav)
                Screen.SettingsEditor -> app.clearcast.android.ui.SettingsEditorScreen(nav)
                Screen.SettingsTranscription -> app.clearcast.android.ui.SettingsTranscriptionScreen(nav)
                Screen.SettingsClean -> app.clearcast.android.ui.SettingsCleanScreen(nav)
                Screen.SettingsFeed -> app.clearcast.android.ui.SettingsFeedScreen(nav)
                Screen.SettingsLook -> app.clearcast.android.ui.SettingsLookScreen(nav)
                is Screen.SettingsPick -> app.clearcast.android.ui.SettingsPickScreen(nav, top.which)
                Screen.SettingsSnips -> app.clearcast.android.ui.SettingsSnipsScreen(nav)
                Screen.SettingsTabs -> app.clearcast.android.ui.SettingsTabsScreen(nav)
                Screen.SettingsHidden -> app.clearcast.android.ui.SettingsHiddenScreen(nav)
                is Screen.Tab -> HomeScreen(nav, only = top.id)
                Screen.SettingsAbout -> app.clearcast.android.ui.SettingsAboutScreen(nav)
                Screen.Coffee -> app.clearcast.android.ui.CoffeeScreen(nav)
                Screen.SettingsLegal -> app.clearcast.android.ui.SettingsLegalScreen(nav)
                is Screen.LegalDoc -> app.clearcast.android.ui.Document.of(top.id)?.let { app.clearcast.android.ui.DocumentScreen(nav, it) }
                Screen.Report -> app.clearcast.android.ui.ReportScreen(nav)
                is Screen.SpeakerName -> app.clearcast.android.ui.SpeakerNameScreen(nav, top.episodeId, top.speakerId)
                Screen.Add -> AddScreen(nav)
                Screen.SignIn -> SignInScreen(nav)
                is Screen.Instructions -> app.clearcast.android.ui.InstructionsScreen(nav, top.showId)
                Screen.GroqKey -> app.clearcast.android.ui.GroqKeyScreen(nav)
                Screen.GeminiKey -> app.clearcast.android.ui.GeminiKeyScreen(nav)
                Screen.ScanSetup -> app.clearcast.android.ui.ScanSetupScreen(nav)
                Screen.Snips -> app.clearcast.android.ui.SnipsScreen(nav)
                is Screen.SnipTool -> app.clearcast.android.ui.SnipToolScreen(nav, top.tool)
                Screen.Welcome -> app.clearcast.android.ui.WelcomeScreen(nav)
                is Screen.SnipEdit -> app.clearcast.android.ui.SnipEditScreen(nav, top.episodeId, top.at, top.snipId)
                is Screen.PlaylistView -> app.clearcast.android.ui.PlaylistScreen(nav, top.id)
                is Screen.AddToPlaylist -> app.clearcast.android.ui.AddToPlaylistScreen(nav, top.ids)
            } }
            if (over) {
                // A page turn starts at the first row it hides. Known only once it's laid out.
                Box(Modifier.align(Alignment.BottomCenter).onSizeChanged { app.clearcast.android.ui.Feedback.covering = it.height }) {
                    app.clearcast.android.ui.FeedbackBar()
                }
                androidx.compose.runtime.DisposableEffect(Unit) { onDispose { app.clearcast.android.ui.Feedback.covering = 0 } }
            }
        }
        // Elsewhere it takes its own room, so it never covers a screen's buttons.
        if (!over) app.clearcast.android.ui.FeedbackBar()
        if (mini) Column(Modifier.onSizeChanged { if (it.height > 0) app.clearcast.android.ui.Feedback.slot = it.height }) { MiniPlayer(nav) }
    }
    }
}

private val TAP_DRIFT = 13.dp

/**
 * The mini player, MuditaOS style: one flat full-width bar under a thin line,
 * with the artwork, show and title (tap to open the player) and a plain
 * play/pause icon. It stays on every browsing screen once an episode is loaded.
 */
@Composable
fun MiniPlayer(nav: Nav) {
    val ui by ClearcastApp.player.loaded.collectAsState()
    val data by ClearcastApp.lib.state.collectAsState()
    val e = ui.episodeId?.let { data.episodes[it] } ?: return
    val p = data.podcasts.firstOrNull { it.id == e.podcastId }
    // Artwork in the player (Settings › Display) goes for this small player too: off, its words start at the margin.
    val art = ClearcastApp.settings.values.collectAsState().value.playerArt
    // The player's bigger artwork, ready before it's opened, so it opens in one draw.
    if (art) (e.artworkUrl ?: p?.artworkUrl)?.let { url -> androidx.compose.runtime.LaunchedEffect(url) { app.clearcast.android.ui.ArtCache.load(url, 600) } }
    app.clearcast.android.ui.Hairline()
    Row(
        Modifier.fillMaxWidth().background(Color.White).clickable { nav.open(Screen.Playing) }
            .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Without the picture the bar keeps its height (lists measure their pages by it).
        if (art) app.clearcast.android.ui.Artwork(e.artworkUrl ?: p?.artworkUrl, Modifier.size(40.dp), corner = 4.dp, maxPx = 160)
        else androidx.compose.foundation.layout.Spacer(Modifier.size(width = 0.dp, height = 40.dp))
        Column(Modifier.weight(1f).padding(start = if (art) 12.dp else 0.dp, end = 12.dp)) {
            TextMMD((if (ui.playing) p?.let { app.clearcast.android.ui.shortShowName(it.title) } ?: "" else Words.of(R.string.home_paused)),
                style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            TextMMD(e.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.size(48.dp).semantics { contentDescription = if (ui.playing) Words.of(R.string.common_pause) else Words.of(R.string.common_play) }.clickable(role = Role.Button) { ClearcastApp.player.toggle() }, contentAlignment = Alignment.Center) {
            app.clearcast.android.ui.PlayPauseIcon(ui.playing, 24.dp)
        }
    }
}
