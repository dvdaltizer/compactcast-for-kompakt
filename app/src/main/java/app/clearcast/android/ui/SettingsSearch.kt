package app.clearcast.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.clearcast.android.ClearcastApp
import app.clearcast.android.Nav
import app.clearcast.android.R
import app.clearcast.android.Screen
import app.clearcast.android.Words
import app.clearcast.android.edit.SnipExport
import com.mudita.mmd.components.text.TextMMD

/**
 * Every setting a listener can reach from Settings, so the search there finds any of them (the author, Nov 27). Each one
 * opens the screen it's on, or its own picker. [words] are other words someone might type for it ("wifi", "swearing",
 * "backup"); they're only searched, never shown.
 */
object SettingsIndex {
    data class Entry(val title: String, val where: String, val screen: Screen, val words: String = "")

    /** What the screens show now, so a result is never a row its screen has hidden. */
    data class Shown(
        val gemini: Boolean = true,
        val groq: Boolean = true,
        val hiddenTabs: Boolean = false,
        val snipsConnected: Boolean = false,
        val timeSaved: Boolean = false,
    )

    fun entries(s: Shown): List<Entry> = buildList {
        // Names and places in the very words of the Settings screens (the same strings), so a result always reads as the
        // row it opens; the other words are each language's own.
        fun w(id: Int) = Words.of(id)
        fun path(a: Int, b: Int) = "${w(a)} › ${w(b)}"
        val settings = w(R.string.common_settings)
        val playback = w(R.string.settings_playback)
        val feed = w(R.string.settings_tab_my_feed)
        val display = w(R.string.settings_display)
        val clean = w(R.string.settings_clean_listening)
        val ai = w(R.string.settings_ai_editing)
        val snips = w(R.string.settings_tab_snips)
        val about = w(R.string.settings_about)
        // In Settings' own order, which is also the order results keep among equals.
        add(Entry(playback, settings, Screen.SettingsPlayback, w(R.string.search_words_playback)))
        add(Entry(w(R.string.settings_speed), playback, Screen.SettingsPick("speed"), w(R.string.search_words_speed)))
        add(Entry(w(R.string.settings_skip_back), playback, Screen.SettingsPick("skipBack"), w(R.string.search_words_skip_back)))
        add(Entry(w(R.string.settings_skip_ahead), playback, Screen.SettingsPick("skipAhead"), w(R.string.search_words_skip_ahead)))
        add(Entry(w(R.string.settings_smart_speed), playback, Screen.SettingsPlayback, w(R.string.search_words_smart_speed)))
        add(Entry(w(R.string.settings_play_next), playback, Screen.SettingsPlayback, w(R.string.search_words_play_next)))
        add(Entry(w(R.string.settings_full_time), playback, Screen.SettingsPlayback, w(R.string.search_words_full_time)))
        add(Entry(w(R.string.settings_background_play), playback, Screen.SettingsBackground, w(R.string.search_words_background_play)))

        add(Entry(feed, settings, Screen.SettingsFeed, w(R.string.search_words_my_feed)))
        add(Entry(w(R.string.settings_order), feed, Screen.SettingsPick("order"), w(R.string.search_words_order)))
        add(Entry(w(R.string.settings_per_show), feed, Screen.SettingsPick("perShow"), w(R.string.search_words_per_show)))
        add(Entry(w(R.string.settings_group_feed), feed, Screen.SettingsFeed, w(R.string.search_words_group_feed)))
        add(Entry(w(R.string.home_show_new_episodes), feed, Screen.SettingsPick("newEpisodes"), w(R.string.search_words_new_episodes)))
        add(Entry(w(R.string.settings_check_new), feed, Screen.SettingsPick("refresh"), w(R.string.search_words_check_new)))
        add(Entry(w(R.string.settings_wifi_only), feed, Screen.SettingsFeed, w(R.string.search_words_wifi_only)))

        add(Entry(display, settings, Screen.SettingsLook, w(R.string.search_words_display)))
        add(Entry(w(R.string.settings_tabs), display, Screen.SettingsTabs, w(R.string.search_words_tabs)))
        add(Entry(w(R.string.settings_art_feed), display, Screen.SettingsLook, w(R.string.search_words_look_feed)))
        add(Entry(w(R.string.settings_art_shows), display, Screen.SettingsLook, w(R.string.search_words_look_shows)))
        add(Entry(w(R.string.settings_art_player), display, Screen.SettingsLook, w(R.string.search_words_player_art)))
        add(Entry(w(R.string.settings_notes_links), display, Screen.SettingsLook, w(R.string.search_words_notes_links)))

        add(Entry(clean, settings, Screen.SettingsClean, w(R.string.search_words_clean_listening)))
        add(Entry(w(R.string.settings_hide_explicit), clean, Screen.SettingsClean, w(R.string.search_words_hide_explicit)))
        add(Entry(w(R.string.settings_gods_name), clean, Screen.SettingsClean, w(R.string.search_words_gods_name)))
        add(Entry(w(R.string.settings_skip_sexual), clean, Screen.SettingsClean, w(R.string.search_words_skip_sexual)))
        add(Entry(w(R.string.settings_content_summary), clean, Screen.SettingsClean, w(R.string.search_words_content_summary)))
        add(Entry(w(R.string.settings_notice_autoplay), clean, Screen.SettingsClean, w(R.string.search_words_notice_autoplay)))

        add(Entry(ai, settings, Screen.SettingsAi, w(R.string.search_words_ai_editing)))
        add(Entry(w(R.string.settings_scan_setup_qr), ai, Screen.ScanSetup, w(R.string.search_words_scan_setup)))
        add(Entry(w(R.string.settings_ai_editor), ai, Screen.SettingsEditor, w(R.string.search_words_ai_editor)))
        if (s.gemini) add(Entry(w(R.string.settings_gemini_key), path(R.string.settings_ai_editing, R.string.settings_ai_editor), Screen.GeminiKey, w(R.string.search_words_gemini_key)))
        add(Entry(w(R.string.settings_transcription), ai, Screen.SettingsTranscription, w(R.string.search_words_transcription)))
        if (s.groq) add(Entry(w(R.string.settings_groq_key), path(R.string.settings_ai_editing, R.string.settings_transcription), Screen.GroqKey, w(R.string.search_words_groq_key)))
        else add(Entry(w(R.string.settings_turbo), path(R.string.settings_ai_editing, R.string.settings_transcription), Screen.SettingsTranscription, w(R.string.search_words_turbo)))
        // "ads" and "sponsors" are only searched: the screens say Skip cuts and Sponsors.
        add(Entry(w(R.string.settings_skip_cuts), ai, Screen.SettingsAi, w(R.string.search_words_skip_cuts)))
        add(Entry(w(R.string.settings_new_shows), ai, Screen.SettingsPick("newShows"), w(R.string.search_words_new_shows)))
        add(Entry(w(R.string.settings_your_instructions), ai, Screen.Instructions(null), w(R.string.search_words_your_instructions)))

        add(Entry(snips, settings, Screen.SettingsSnips, w(R.string.search_words_snips)))
        for (t in SnipExport.Tool.entries) add(Entry(t.label, snips, Screen.SnipTool(t.id), w(R.string.search_words_snip_tool)))
        if (s.snipsConnected) add(Entry(w(R.string.settings_snips_auto_send), snips, Screen.SettingsSnips, w(R.string.search_words_snips_auto_send)))

        if (s.hiddenTabs) add(Entry(w(R.string.settings_hidden_tabs), settings, Screen.SettingsHidden, w(R.string.search_words_hidden_tabs)))

        add(Entry(about, settings, Screen.SettingsAbout, w(R.string.search_words_about)))
        add(Entry(w(R.string.settings_version), about, Screen.SettingsAbout, w(R.string.search_words_version)))
        add(Entry(w(R.string.settings_buy_coffee), about, Screen.Coffee, w(R.string.search_words_buy_coffee)))
        add(Entry(w(R.string.settings_export_shows), about, Screen.SettingsAbout, w(R.string.search_words_export_shows)))
        if (s.timeSaved) add(Entry(w(R.string.settings_time_saved), about, Screen.SettingsAbout, w(R.string.search_words_time_saved)))
        add(Entry(w(R.string.settings_report_problem), about, Screen.Report, w(R.string.search_words_report_problem)))
        val legal = w(R.string.settings_legal)
        add(Entry(legal, about, Screen.SettingsLegal, w(R.string.search_words_legal)))
        for (d in Document.entries) add(Entry(d.label, "$about › $legal", Screen.LegalDoc(d.id), w(R.string.search_words_legal_doc)))
        // Welcome has no row of its own since 1.0.61 (Privacy and terms took its place in About): search is the way to it.
        add(Entry(w(R.string.settings_welcome), settings, Screen.Welcome, w(R.string.search_words_welcome)))
    }

    /**
     * The entries [query] finds: every word typed must begin a word of the setting's name, where it is, or its other
     * words ("wifi" finds Wi-Fi, "god" God's). A match in the name comes first, then the rest, each in Settings' order.
     */
    fun search(entries: List<Entry>, query: String): List<Entry> {
        val typed = words(query)
        if (typed.isEmpty()) return emptyList()
        return entries.mapNotNull { e ->
            val title = words(e.title)
            val all = title + words(e.where) + words(e.words)
            if (!typed.all { t -> all.any { it.startsWith(t) } }) null
            else e to when {
                squash(e.title).startsWith(squash(query)) -> 0
                typed.all { t -> title.any { it.startsWith(t) } } -> 1
                else -> 2
            }
        }.sortedBy { it.second }.map { it.first }
    }

    /**
     * Lower-case words, with hyphens and apostrophes joined up: "Wi-Fi" is "wifi", "God's" is "gods". Accents don't
     * matter either way, so "wylacz" finds "Wyłącz" and "strasse" "Straße".
     */
    internal fun words(text: String): List<String> =
        java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFD).replace(marks, "")
            .replace('ł', 'l').replace("ß", "ss")
            .replace(joiners, "").split(notWords).map { it.trim('.') }.filter { it.isNotEmpty() }

    // Made once: a pattern made at every call was most of this function's time.
    private val marks = Regex("\\p{Mn}+")
    private val joiners = Regex("[-'’]")
    private val notWords = Regex("[^\\p{L}\\p{N}.]+")

    private fun squash(text: String) = words(text).joinToString(" ")
}

/** Notes' magnifier: a ring and its handle, line-drawn like the sliders beside it. */
@Composable
fun Magnifier(size: androidx.compose.ui.unit.Dp = 28.dp) {
    Canvas(Modifier.size(size)) {
        val w = 2.25.dp.toPx()
        val r = this.size.width * 0.34f
        val c = Offset(r + w, r + w)
        drawCircle(Color.Black, r, c, style = Stroke(w))
        val start = r * 0.72f
        drawLine(Color.Black, Offset(c.x + start, c.y + start), Offset(this.size.width - w / 2, this.size.height - w / 2), w, StrokeCap.Round)
    }
}

/**
 * Settings › search: ← and Notes' search box in the header's place, then every setting whose name (or what it's for)
 * starts with the words typed, found as each letter is typed. A result opens the screen it's on; ← comes back here,
 * with the words and results as they were.
 */
@Composable
fun SettingsSearchScreen(nav: Nav) {
    var query by rememberSaveable { mutableStateOf("") }
    val settings by ClearcastApp.settings.values.collectAsState()
    val hidden = hiddenTabCount()
    val shown = SettingsIndex.Shown(
        gemini = settings.editor == "gemini",
        groq = settings.transcriber != "device",
        hiddenTabs = hidden > 0,
        snipsConnected = SnipExport.connected().isNotEmpty(),
        timeSaved = settings.timeSaved > 60,
    )
    val entries = remember(shown) { SettingsIndex.entries(shown) }
    val results = remember(entries, query) { SettingsIndex.search(entries, query) }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val field = remember { FocusRequester() }
    fun putKeyboardAway() { keyboard?.hide(); focus.clearFocus() }

    // Ready to type at once, unless this is coming back from a result.
    LaunchedEffect(Unit) { if (query.isEmpty()) runCatching { field.requestFocus() } }
    // Once the keyboard goes (Back, or the search key), the box lets go too, so its cursor doesn't blink on E Ink. Read
    // from the window, as the screen is laid out again: the app's window doesn't hand Compose the keyboard's insets.
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(view) {
        var had = false
        val watch = android.view.ViewTreeObserver.OnGlobalLayoutListener {
            val up = androidx.core.view.ViewCompat.getRootWindowInsets(view)?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true
            if (up) had = true else if (had) { had = false; focus.clearFocus() }
        }
        view.viewTreeObserver.addOnGlobalLayoutListener(watch)
        onDispose { view.viewTreeObserver.removeOnGlobalLayoutListener(watch) }
    }

    Column(Modifier.fillMaxSize()) {
        // The header's place, the same height: ← and the box, as in Mudita's Notes.
        Row(Modifier.zIndex(1f).fillMaxWidth().height(Space.Header).padding(end = Space.Margin), verticalAlignment = Alignment.CenterVertically) {
            BackSlot(Words.of(R.string.common_back), { putKeyboardAway(); nav.back() }, Modifier.fillMaxHeight())
            Row(Modifier.weight(1f).height(46.dp).border(2.25.dp, Color.Black, RoundedCornerShape(23.dp)).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Magnifier(20.dp)
                Box(Modifier.weight(1f).padding(start = 10.dp), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) TextMMD(Words.of(R.string.settings_search), style = MaterialTheme.typography.titleMedium, color = Color(0xFF8A8A8A),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    BasicTextField(query, { query = it.replace("\n", "").take(40) }, singleLine = true,
                        textStyle = MaterialTheme.typography.titleMedium.copy(color = Color.Black),
                        cursorBrush = SolidColor(Color.Black),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { putKeyboardAway() }),
                        // A keyboard's Enter key (Bluetooth, or adb) puts the keyboard away and goes no further: its release
                        // reached ← once the focus had gone, and closed the screen (as Add a podcast found in 1.0.20).
                        modifier = Modifier.fillMaxWidth().focusRequester(field).semantics { contentDescription = Words.of(R.string.settings_search) }
                            .onPreviewKeyEvent { e ->
                                val enter = e.key == androidx.compose.ui.input.key.Key.Enter || e.key == androidx.compose.ui.input.key.Key.NumPadEnter
                                if (enter && e.type == androidx.compose.ui.input.key.KeyEventType.KeyUp) putKeyboardAway()
                                enter
                            })
                }
            }
        }
        Box(Modifier.zIndex(1f).fillMaxWidth().height(Space.Rule).background(Color.Black))
        // A new list for each set of results, starting at the top, so a shorter one doesn't keep the last one's page or
        // scroll bar.
        // Search results follow the finger (1.0.67, see Scrolling.kt). A finger moving them puts the keyboard away, so the
        // results have the screen. Only then: the list settling as the keyboard comes up moved it too, and took the box's
        // focus after the first letter typed.
        androidx.compose.runtime.key(results) { ScrollLazyColumn(Modifier.fillMaxSize(), onDrag = { putKeyboardAway() }) {
            if (query.isNotBlank() && results.isEmpty()) item { Note(Words.of(R.string.settings_search_none), Modifier.padding(top = 8.dp)) }
            items(results, key = { it.title + "|" + it.where }) { e ->
                Row(Modifier.fillMaxWidth().heightIn(min = Space.Row).clickable(role = Role.Button) { putKeyboardAway(); nav.open(e.screen) }
                    .padding(start = Space.Margin, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(top = 10.dp, bottom = 10.dp, end = 8.dp)) {
                        TextMMD(e.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        TextMMD(e.where, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Chevron(Modifier.padding(end = 12.dp))   // its right edge on the 16 dp margin, with the switches'
                }
                RowDivider()
            }
        } }
    }
}

/** How many tabs are switched off (the same count as Settings › Hidden tabs). */
@Composable
private fun hiddenTabCount(): Int {
    val settings by ClearcastApp.settings.values.collectAsState()
    val data by ClearcastApp.lib.state.collectAsState()
    val snips by ClearcastApp.snips.all.collectAsState()
    return app.clearcast.android.model.Settings.availableTabs(settings.tabOrder, data.playlists.isNotEmpty(), snips.isNotEmpty())
        .count { !settings.tabOn(it) && it != 4 }
}
