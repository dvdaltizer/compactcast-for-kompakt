package app.clearcast.android.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.zIndex
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.focus.focusRequester
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.clearcast.android.ClearcastApp
import app.clearcast.android.Nav
import app.clearcast.android.R
import app.clearcast.android.Screen
import app.clearcast.android.Words
import app.clearcast.android.edit.ChatGPT
import app.clearcast.android.edit.SnipExport
import app.clearcast.android.feeds.Directory
import app.clearcast.android.feeds.Opml
import app.clearcast.android.feeds.SearchResult
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import com.mudita.mmd.components.buttons.ButtonMMD
import com.mudita.mmd.components.buttons.OutlinedButtonMMD
import com.mudita.mmd.components.divider.HorizontalDividerMMD
import com.mudita.mmd.components.lazy.LazyColumnMMD
import com.mudita.mmd.components.radio_button.RadioButtonMMD
import com.mudita.mmd.components.text.TextMMD
import com.mudita.mmd.components.text_field.TextFieldMMD
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role

@Composable
fun SettingsScreen(nav: Nav) {
    val settings by ClearcastApp.settings.values.collectAsState()
    val session by ChatGPT.session.collectAsState()
    val version = appVersion()
    val hiddenTabs = hiddenTabs()
    val blocked by app.clearcast.android.play.BackgroundPlay.blocked.collectAsState()
    // One row per area, like Mudita's Settings, in the order a listener who may never use AI needs them (Nov 24):
    // how it plays, the feed, how it looks, then what it filters, the optional AI, snips and About. Seven rows, one page.
    // Search, as in Mudita's Notes: the one header icon, finding any setting on any of these screens (Nov 27).
    // Each row starts with its line icon, as 2.0's own Settings (1.0.67; SettingsIcons.kt). No headings: one short group.
    SettingsPage(Words.of(R.string.common_settings), nav, actions = { PressIcon(Words.of(R.string.settings_search), { nav.open(Screen.SettingsSearch) }) { Magnifier() } }) {
        item {
            val speed = if (kotlin.math.abs(settings.speed - 1f) < 0.01f) null else speedText(settings.speed)
            SettingsLink(Words.of(R.string.settings_playback), if (blocked) Words.of(R.string.settings_playback_blocked)
                else listOfNotNull(speed, Words.of(R.string.settings_playback_back_value, settings.skipBack),
                    Words.of(R.string.settings_playback_ahead_value, settings.skipForward)).joinToString(" · "), icon = { PlaybackGlyph() }) { nav.open(Screen.SettingsPlayback) }
        }
        item { SettingsLink(Words.of(R.string.settings_tab_my_feed), feedSummary(settings), icon = { FeedGlyph() }) { nav.open(Screen.SettingsFeed) } }
        item { SettingsLink(Words.of(R.string.settings_display), displaySummary(settings, hiddenTabs.size), icon = { DisplayGlyph() }) { nav.open(Screen.SettingsLook) } }
        item { SettingsLink(Words.of(R.string.settings_clean_listening), Words.of(when { settings.cleanListening -> R.string.common_on; settings.hideExplicit -> R.string.settings_clean_explicit_hidden; else -> R.string.common_off }), icon = { HeadphonesGlyph() }) { nav.open(Screen.SettingsClean) } }
        // Plain words, never "Needs setup": the app works fully without AI, and it's never pushed.
        item {
            val ready = editorReady(settings, ChatGPT.planAllowed(session)) && settings.transcriptionReady
            SettingsLink(Words.of(R.string.settings_ai_editing), Words.of(when { !ready -> R.string.settings_ai_not_set_up; settings.autoSkip -> R.string.common_on; else -> R.string.settings_ai_paused }), icon = { ScissorsGlyph() }) { nav.open(Screen.SettingsAi) }
        }
        item { SettingsLink(Words.of(R.string.settings_tab_snips), snipsSummary(), icon = { BookmarkGlyph() }) { nav.open(Screen.SettingsSnips) } }
        // Tabs switched off for a cleaner home screen, still a tap away. Just above About, so the rows above never move.
        if (hiddenTabs.isNotEmpty()) item {
            val names = app.clearcast.android.model.Settings.TAB_NAMES
            SettingsLink(Words.of(R.string.settings_hidden_tabs), hiddenTabs.joinToString(" · ") { names[it] }, icon = { HiddenGlyph() }) { nav.open(Screen.SettingsHidden) }
        }
        item { SettingsLink(Words.of(R.string.settings_about), version, icon = { InfoGlyph() }) { nav.open(Screen.SettingsAbout) } }
    }
}

/** What transcription is set to, the same words wherever it's shown (AI editing, Clean listening). */
private fun transcriptionValue(settings: app.clearcast.android.model.Settings.Values) = when {
    settings.transcriber == "device" -> Words.of(R.string.settings_transcription_device)
    settings.groqKey.isBlank() -> "Groq · " + Words.of(R.string.settings_no_key_yet)
    else -> "Groq"
}

private fun newShowLabel(mode: String) = Words.of(when (mode) {
    "chapters" -> R.string.settings_mode_chapters_only; "transcript" -> R.string.settings_mode_transcript_only; "asIs" -> R.string.settings_mode_as_is
    else -> R.string.settings_mode_ai_edits
})

@Composable
fun SettingsAiScreen(nav: Nav) {
    val settings by ClearcastApp.settings.values.collectAsState()
    val session by ChatGPT.session.collectAsState()
    val ready = editorReady(settings, ChatGPT.planAllowed(session)) && settings.transcriptionReady
    SettingsPage(Words.of(R.string.settings_ai_editing), nav) {
        // Both keys at once, from a code on a computer's screen, instead of typing them on E Ink (1.0.46).
        item { SettingsLink(Words.of(R.string.settings_scan_setup_qr), Words.of(R.string.settings_scan_setup_qr_value)) { nav.open(Screen.ScanSetup) } }
        // Both parts are needed; each says what's missing until it works.
        item {
            val name = if (settings.editor == "gemini") "Gemini" else "ChatGPT"
            SettingsLink(Words.of(R.string.settings_ai_editor), when {
                editorReady(settings, ChatGPT.planAllowed(session)) -> name
                settings.editor == "gemini" -> "Gemini · " + Words.of(R.string.settings_no_key_yet)
                session != null -> "ChatGPT · " + Words.of(R.string.settings_needs_paid_plan)
                else -> "ChatGPT · " + Words.of(R.string.settings_not_signed_in)
            }) { nav.open(Screen.SettingsEditor) }
        }
        item { SettingsLink(Words.of(R.string.settings_transcription), transcriptionValue(settings)) { nav.open(Screen.SettingsTranscription) } }
        // From Playback (Nov 24): it only does anything once an editor has marked sections, so it waits faded till then.
        item {
            SwitchRow(Words.of(R.string.settings_skip_cuts), Words.of(R.string.settings_skip_cuts_detail), settings.autoSkip, enabled = ready) { on ->
                ClearcastApp.settings.update { it.copy(autoSkip = on) }
                ClearcastApp.player.ui.value.episodeId?.let { ClearcastApp.player.refreshSkips(it) }
            }
            RowDivider()
        }
        item { SettingsLink(Words.of(R.string.settings_new_shows), newShowLabel(settings.newShowMode)) { nav.open(Screen.SettingsPick("newShows")) } }
        item {
            val n = settings.globalInstructions.trim().length
            SettingsLink(Words.of(R.string.settings_your_instructions), if (n == 0) Words.of(R.string.settings_none_yet) else instructionsLength(n)) { nav.open(Screen.Instructions(null)) }
        }
    }
}

@Composable
fun SettingsPlaybackScreen(nav: Nav) {
    val settings by ClearcastApp.settings.values.collectAsState()
    val blocked by app.clearcast.android.play.BackgroundPlay.blocked.collectAsState()
    // One page (Nov 24): each choice of several opens its own screen, as Mudita's Settings do.
    SettingsPage(Words.of(R.string.settings_playback), nav) {
        item { SettingsLink(Words.of(R.string.settings_speed), if (kotlin.math.abs(settings.speed - 1f) < 0.01f) Words.of(R.string.settings_speed_normal) else speedText(settings.speed)) { nav.open(Screen.SettingsPick("speed")) } }
        item { SettingsLink(Words.of(R.string.settings_skip_back), secondsText(settings.skipBack)) { nav.open(Screen.SettingsPick("skipBack")) } }
        item { SettingsLink(Words.of(R.string.settings_skip_ahead), secondsText(settings.skipForward)) { nav.open(Screen.SettingsPick("skipAhead")) } }
        // The same as in the player's Audio sheet, so they're found from either place.
        item {
            SwitchRow(Words.of(R.string.settings_smart_speed), Words.of(R.string.settings_smart_speed_detail), settings.smartSpeed) { on ->
                ClearcastApp.settings.update { it.copy(smartSpeed = on) }
                ClearcastApp.player.setSmartSpeed(on)
            }
            RowDivider()
        }
        item { SwitchRow(Words.of(R.string.settings_play_next), null, settings.continuousPlayback) { on -> ClearcastApp.settings.update { it.copy(continuousPlayback = on) } }; RowDivider() }
        item { SwitchRow(Words.of(R.string.settings_full_time), Words.of(R.string.settings_full_time_detail), settings.showEpisodeTime) { on -> ClearcastApp.settings.update { it.copy(showEpisodeTime = on) } }; RowDivider() }
        item { SettingsLink(Words.of(R.string.settings_background_play), Words.of(if (blocked) R.string.settings_background_blocked else R.string.common_on)) { nav.open(Screen.SettingsBackground) } }
    }
}

/**
 * One choice of several on a screen of its own (Nov 24), so the screen it came from fits on one page: Speed, Skip back,
 * Skip ahead, Order, Episodes per show, Check for new episodes and New shows. Picking one goes back.
 */
@Composable
fun SettingsPickScreen(nav: Nav, which: String) {
    val settings by ClearcastApp.settings.values.collectAsState()
    val back = { nav.back() }
    when (which) {
        "speed" -> SettingsPage(Words.of(R.string.settings_speed), nav) {
            for (s in (listOf(1f, 1.2f, 1.5f, 1.8f, 2f) + settings.speed).distinct().sorted()) item {
                ChoiceRow(if (s == 1f) Words.of(R.string.settings_speed_normal) else speedText(s), kotlin.math.abs(settings.speed - s) < 0.01f) {
                    ClearcastApp.settings.update { it.copy(speed = s) }
                    // The playing episode follows, unless its show keeps a speed of its own.
                    val hub = ClearcastApp.player
                    val show = hub.ui.value.episodeId?.let { ClearcastApp.lib.episode(it) }?.let { ClearcastApp.lib.podcast(it.podcastId) }
                    if (hub.ui.value.episodeId != null && show?.rules?.speed == null) hub.setSpeed(s)
                    back()
                }
            }
        }
        "skipBack" -> SettingsPage(Words.of(R.string.settings_skip_back), nav) {
            for (b in (listOf(10, 15, 30, 45) + settings.skipBack).distinct().sorted()) item {
                ChoiceRow(secondsText(b), settings.skipBack == b) { ClearcastApp.settings.update { it.copy(skipBack = b) }; back() }
            }
        }
        "skipAhead" -> SettingsPage(Words.of(R.string.settings_skip_ahead), nav) {
            for (f in (listOf(15, 30, 45, 60) + settings.skipForward).distinct().sorted()) item {
                ChoiceRow(secondsText(f), settings.skipForward == f) { ClearcastApp.settings.update { it.copy(skipForward = f) }; back() }
            }
        }
        "order" -> SettingsPage(Words.of(R.string.settings_order), nav) {
            for ((v, label) in feedOrders) item { ChoiceRow(label, settings.feedSort == v) { ClearcastApp.settings.update { it.copy(feedSort = v) }; back() } }
        }
        "perShow" -> SettingsPage(Words.of(R.string.settings_per_show), nav) {
            for (n in listOf(1, 3, 5, -1)) item {
                ChoiceRow(if (n < 0) Words.of(R.string.settings_per_show_all) else "$n", settings.feedLimit == n) { ClearcastApp.settings.update { it.copy(feedLimit = n) }; back() }
            }
        }
        "newEpisodes" -> SettingsPage(Words.of(R.string.home_show_new_episodes), nav) {
            item { Note(Words.of(R.string.settings_new_episodes_note)) }
            for ((v, detail) in listOf("autoEdit" to R.string.home_new_auto_as_is, "ask" to R.string.home_new_ask_detail, "ignore" to R.string.home_new_ignore_detail)) item {
                ChoiceRow(policyLabel(v), settings.newEpisodes == v, Words.of(detail)) {
                    ClearcastApp.settings.update { it.copy(newEpisodes = v) }
                    ClearcastApp.lib.setNewEpisodesForAll(v)
                    back()
                }
            }
        }
        "refresh" -> SettingsPage(Words.of(R.string.settings_check_new), nav) {
            for (h in listOf(1, 2, 6, 12)) item {
                ChoiceRow(refreshLabel(h), settings.refreshHours == h) {
                    ClearcastApp.settings.update { it.copy(refreshHours = h) }
                    ClearcastApp.scheduleRefresh(ClearcastApp.app)
                    back()
                }
            }
        }
        "newShows" -> SettingsPage(Words.of(R.string.settings_new_shows), nav) {
            for (v in listOf("edit", "chapters", "transcript", "asIs")) item {
                ChoiceRow(newShowLabel(v), settings.newShowMode == v) { ClearcastApp.settings.update { it.copy(newShowMode = v) }; back() }
            }
        }
    }
}

private val feedOrders: List<Pair<String, String>> get() = listOf("newest" to Words.of(R.string.settings_order_newest),
    "oldest" to Words.of(R.string.settings_order_oldest), "shortest" to Words.of(R.string.settings_order_shortest), "show" to Words.of(R.string.settings_order_show))
private fun refreshLabel(h: Int) = Words.many(R.plurals.settings_every_hours, h, Words.number(h))
/** "30 seconds", for the skip lengths. */
private fun secondsText(n: Int) = Words.many(R.plurals.settings_seconds, n, Words.number(n))

/**
 * Whether Android lets Clearcast play off screen, and while it doesn't, the steps in Android's settings that
 * allow it ([app.clearcast.android.play.BackgroundPlay]), with a button that opens them.
 */
@Composable
fun SettingsBackgroundScreen(nav: Nav) {
    val bg = app.clearcast.android.play.BackgroundPlay
    val blocked by bg.blocked.collectAsState()
    val ctx = LocalContext.current
    val unoptimized = remember(blocked) { bg.unoptimized(ctx) }
    SettingsPage(Words.of(R.string.settings_background_play), nav) {
        item { ValueRow(Words.of(R.string.settings_background_status), Words.of(if (blocked) R.string.settings_background_blocked else R.string.common_on)) }
        if (blocked) {
            when {
                !bg.mudita -> item { Column { SectionTitle(Words.of(R.string.settings_background_in_battery_settings)); Note(Words.of(R.string.settings_background_choose_unrestricted)) } }
                !unoptimized -> {
                    item { Column { SectionTitle(Words.of(R.string.settings_background_in_battery_optimization)); Note(Words.of(R.string.settings_background_step1)) } }
                    // The app's name as Android's list shows it, under its icon.
                    item { Note(Words.of(R.string.settings_background_step2, Words.of(R.string.app_label))) }
                    item { Note(Words.of(R.string.settings_background_step3)) }
                }
                // Already Don't optimize: choosing it again changes nothing.
                else -> {
                    item { Column { SectionTitle(Words.of(R.string.settings_background_in_battery_optimization)); Note(Words.of(R.string.settings_background_step1)) } }
                    item { Note(Words.of(R.string.settings_background_step2_again, Words.of(R.string.app_label))) }
                    item { Note(Words.of(R.string.settings_background_step3_again, Words.of(R.string.app_label))) }
                }
            }
            item {
                ButtonMMD(onClick = { bg.open(ctx) }, modifier = Modifier.fillMaxWidth().padding(horizontal = Space.Margin, vertical = Space.Section)) {
                    TextMMD(Words.of(R.string.settings_background_open_battery))
                }
            }
        }
    }
}

@Composable
fun SettingsCleanScreen(nav: Nav) {
    val settings by ClearcastApp.settings.values.collectAsState()
    SettingsPage(Words.of(R.string.settings_clean_listening), nav) {
        // The shows' own explicit marks: it needs no transcript, so it stands apart from the switches under Clean listening.
        item { SwitchRow(Words.of(R.string.settings_hide_explicit), Words.of(R.string.settings_hide_explicit_detail), settings.hideExplicit) { on -> ClearcastApp.settings.update { it.copy(hideExplicit = on) } }; RowDivider() }
        item { SwitchRow(Words.of(R.string.settings_clean_listening), Words.of(R.string.settings_clean_detail), settings.cleanListening) { on -> app.clearcast.android.Actions.setCleanListening(on) }; RowDivider() }
        // These two only work while Clean listening is on.
        item {
            SwitchRow(Words.of(R.string.settings_gods_name), Words.of(R.string.settings_gods_name_detail), settings.muteGodsName, enabled = settings.cleanListening) { on ->
                ClearcastApp.settings.update { it.copy(muteGodsName = on) }
                ClearcastApp.player.ui.value.episodeId?.let { ClearcastApp.player.refreshSkips(it) }
            }
            RowDivider()
        }
        item {
            SwitchRow(Words.of(R.string.settings_skip_sexual), Words.of(R.string.settings_skip_sexual_detail), settings.skipSexual, enabled = settings.cleanListening) { on ->
                ClearcastApp.settings.update { it.copy(skipSexual = on) }
                ClearcastApp.player.ui.value.episodeId?.let { ClearcastApp.player.refreshSkips(it) }
            }
            RowDivider()
        }
        item { SwitchRow(Words.of(R.string.settings_content_summary), Words.of(R.string.settings_content_summary_detail), settings.contentNotice) { on -> ClearcastApp.settings.update { it.copy(contentNotice = on) } }; RowDivider() }
        item {
            SwitchRow(Words.of(R.string.settings_notice_autoplay), Words.of(R.string.settings_notice_autoplay_detail), settings.noticeAutoplay, enabled = settings.contentNotice) { on ->
                ClearcastApp.settings.update { it.copy(noticeAutoplay = on) }
            }
            RowDivider()
        }
        // It hears the words through a transcript: without one set up, only shows that publish theirs have it.
        item { SettingsLink(Words.of(R.string.settings_transcription), transcriptionValue(settings)) { nav.open(Screen.SettingsTranscription) } }
    }
}

@Composable
fun SettingsEditorScreen(nav: Nav) {
    val settings by ClearcastApp.settings.values.collectAsState()
    val session by ChatGPT.session.collectAsState()
    val models by ChatGPT.models.collectAsState()
    LaunchedEffect(session) { if (session != null && models.isEmpty()) ChatGPT.loadModels() }
    SettingsPage(Words.of(R.string.settings_ai_editor), nav) {
        // Gemini first: it works with a free key. ChatGPT's sign-in uses the listener's plan, which OpenAI allows only on
        // paid plans (1.0.46).
        item { ChoiceRow("Gemini", settings.editor == "gemini", Words.of(R.string.settings_editor_gemini_detail)) { ClearcastApp.settings.update { it.copy(editor = "gemini") } } }
        item { ChoiceRow("ChatGPT", settings.editor == "chatgpt", Words.of(R.string.settings_editor_chatgpt_detail)) { ClearcastApp.settings.update { it.copy(editor = "chatgpt") } } }
        if (settings.editor == "gemini") {
            item {
                SettingsLink(Words.of(R.string.settings_gemini_key), if (settings.geminiKey.isBlank()) Words.of(R.string.settings_no_key_yet)
                    else Words.of(R.string.settings_key_ends, settings.geminiKey.takeLast(4))) {
                    nav.open(Screen.GeminiKey)
                }
            }
            // No model picker (1.0.48): Gemini's models are chosen by job and by what's left of each free day (Gemini.kt).
        } else {
            val s = session
            if (s == null) item { SettingsLink(Words.of(R.string.settings_sign_in), null) { nav.open(Screen.SignIn) } }
            else {
                item { ValueRow(Words.of(R.string.settings_signed_in), s.email ?: "ChatGPT") }
                if (!ChatGPT.planAllowed(s)) item { Note(Words.of(R.string.settings_plan_not_allowed)) }
                item {
                    OutlinedButtonMMD(onClick = { ChatGPT.signOut() }, modifier = Modifier.padding(horizontal = Space.Margin, vertical = 8.dp)) { TextMMD(Words.of(R.string.settings_sign_out)) }
                }
            }
            if (session != null && models.isNotEmpty()) item {
                ModelPicker(
                    options = models.map { it.slug to it.name },
                    selected = settings.chatModel.ifBlank { models.first().slug },
                    onPick = { slug -> ClearcastApp.settings.update { it.copy(chatModel = slug) } },
                )
            }
        }
    }
}

@Composable
fun SettingsTranscriptionScreen(nav: Nav) {
    val settings by ClearcastApp.settings.values.collectAsState()
    SettingsPage(Words.of(R.string.settings_transcription), nav) {
        item { ChoiceRow("Groq", settings.transcriber == "groq", Words.of(R.string.settings_transcription_groq_detail)) { ClearcastApp.settings.update { it.copy(transcriber = "groq") } } }
        item { ChoiceRow(Words.of(R.string.settings_transcription_device), settings.transcriber == "device", Words.of(R.string.settings_transcription_device_detail)) { ClearcastApp.settings.update { it.copy(transcriber = "device") } } }
        if (settings.transcriber == "groq") item {
            SettingsLink(Words.of(R.string.settings_groq_key), if (settings.groqKey.isBlank()) Words.of(R.string.settings_no_key_yet)
                else Words.of(R.string.settings_key_ends, settings.groqKey.takeLast(4))) { nav.open(Screen.GroqKey) }
        } else item {
            SwitchRow(Words.of(R.string.settings_turbo), Words.of(R.string.settings_turbo_detail), settings.turbo) { on -> ClearcastApp.settings.update { it.copy(turbo = on) } }
            RowDivider()
        }
    }
}

@Composable
fun SettingsFeedScreen(nav: Nav) {
    val settings by ClearcastApp.settings.values.collectAsState()
    SettingsPage(Words.of(R.string.settings_tab_my_feed), nav) {
        item { SettingsLink(Words.of(R.string.settings_order), feedOrders.firstOrNull { it.first == settings.feedSort }?.second ?: Words.of(R.string.settings_order_newest)) { nav.open(Screen.SettingsPick("order")) } }
        item { SettingsLink(Words.of(R.string.settings_per_show), if (settings.feedLimit < 0) Words.of(R.string.settings_per_show_all) else "${settings.feedLimit}") { nav.open(Screen.SettingsPick("perShow")) } }
        item { SwitchRow(Words.of(R.string.settings_group_feed), Words.of(R.string.settings_group_feed_detail), settings.groupFeed) { on -> ClearcastApp.settings.update { it.copy(groupFeed = on) } }; RowDivider() }
        // What every show does with its new episodes (1.0.58): a show set its own way afterwards makes this "Varies by show".
        item {
            val shows = ClearcastApp.lib.state.collectAsState().value.podcasts.filter { it.followed }
            SettingsLink(Words.of(R.string.home_show_new_episodes),
                if (shows.any { it.rules.newEpisodes != settings.newEpisodes }) Words.of(R.string.settings_new_episodes_mixed) else policyLabel(settings.newEpisodes)) {
                nav.open(Screen.SettingsPick("newEpisodes")) }
        }
        item { SettingsLink(Words.of(R.string.settings_check_new), refreshLabel(settings.refreshHours)) { nav.open(Screen.SettingsPick("refresh")) } }
        // Downloads, and audio sent to Groq, wait for Wi-Fi; Play still streams. On for a new install (1.0.27).
        item { SwitchRow(Words.of(R.string.settings_wifi_only), Words.of(R.string.settings_wifi_only_detail), settings.wifiOnly) { on -> ClearcastApp.settings.update { it.copy(wifiOnly = on) } }; RowDivider() }
    }
}

/**
 * Display (Nov 24, Look and Tabs together): the tabs, then where the artwork shows (the author, Nov 23): Shows as a grid of
 * their pictures, and My Feed and New as rows with the picture beside them, artwork first in both.
 */
@Composable
fun SettingsLookScreen(nav: Nav) {
    val settings by ClearcastApp.settings.values.collectAsState()
    val hidden = hiddenTabs().size
    SettingsPage(Words.of(R.string.settings_display), nav) {
        item { SettingsLink(Words.of(R.string.settings_tabs), tabSummary(settings, hidden)) { nav.open(Screen.SettingsTabs) } }
        // Where the artwork shows, one switch each, and the show notes' links (1.0.58, a listener on Mudita's forum asked
        // for a calmer player and plain notes). Switches, so the screen stays one page with the two new ones.
        item {
            SwitchRow(Words.of(R.string.settings_art_feed), Words.of(R.string.settings_art_feed_detail), settings.feedLook == "art") { on ->
                ClearcastApp.settings.update { it.copy(feedLook = if (on) "art" else "list") } }
            RowDivider()
        }
        item {
            SwitchRow(Words.of(R.string.settings_art_shows), Words.of(R.string.settings_art_shows_detail), settings.showsLook == "art") { on ->
                ClearcastApp.settings.update { it.copy(showsLook = if (on) "art" else "list") } }
            RowDivider()
        }
        item {
            SwitchRow(Words.of(R.string.settings_art_player), Words.of(R.string.settings_art_player_detail), settings.playerArt) { on ->
                ClearcastApp.settings.update { it.copy(playerArt = on) } }
            RowDivider()
        }
        item {
            SwitchRow(Words.of(R.string.settings_notes_links), Words.of(R.string.settings_notes_links_detail), settings.notesLinks) { on ->
                ClearcastApp.settings.update { it.copy(notesLinks = on) } }
            RowDivider()
        }
    }
}

/** A show's New episodes choice in words: Automatic, Ask me or Ignore. */
private fun policyLabel(v: String) = Words.of(when (v) { "ask" -> R.string.home_policy_ask; "ignore" -> R.string.home_policy_ignore; else -> R.string.home_policy_automatic })

private fun displaySummary(settings: app.clearcast.android.model.Settings.Values, tabsOff: Int): String {
    val feed = settings.feedLook == "art"
    val shows = settings.showsLook == "art"
    val player = settings.playerArt
    val look = Words.of(when {
        feed && shows && player -> R.string.settings_display_art_everywhere
        !feed && !shows && !player -> R.string.settings_display_no_art
        feed && !shows && !player -> R.string.settings_display_art_feed
        shows && !feed && !player -> R.string.settings_display_art_shows
        else -> R.string.settings_display_some_art
    })
    return if (tabsOff == 0) look else "$look · " + Words.many(R.plurals.settings_display_tabs_off, tabsOff, Words.number(tabsOff))
}

@Composable
fun SettingsSnipsScreen(nav: Nav) {
    val settings by ClearcastApp.settings.values.collectAsState()
    SettingsPage(Words.of(R.string.settings_tab_snips), nav) {
        item { Note(Words.of(R.string.settings_snips_note)) }
        // Where snips can go besides this phone. (Its tab is switched in Display › Tabs, with the others.)
        for (t in SnipExport.Tool.entries) item {
            val on = SnipExport.isConnected(t)
            SettingsLink(t.label, if (on) SnipExport.detail(t) ?: Words.of(R.string.settings_connected) else Words.of(R.string.settings_not_connected)) { nav.open(Screen.SnipTool(t.id)) }
        }
        if (SnipExport.connected().isNotEmpty()) item {
            SwitchRow(Words.of(R.string.settings_snips_auto_send), null, settings.snipAutoSend) { on -> ClearcastApp.settings.update { it.copy(snipAutoSend = on) } }
            RowDivider()
        }
    }
}

/** The tabs you could have (Playlists once you've made one, Snips once you've snipped) that are switched off, in tab order. */
@Composable
private fun hiddenTabs(): List<Int> {
    val settings by ClearcastApp.settings.values.collectAsState()
    val data by ClearcastApp.lib.state.collectAsState()
    val snips by ClearcastApp.snips.all.collectAsState()
    // Snips never counts: with its tab off, snips are under More in the player (Nov 24).
    return app.clearcast.android.model.Settings.availableTabs(settings.tabOrder, data.playlists.isNotEmpty(), snips.isNotEmpty())
        .filter { !settings.tabOn(it) && it != 4 }
}

/** Settings › Hidden tabs: each tab switched off in Settings › Tabs, opened on its own screen. */
@Composable
fun SettingsHiddenScreen(nav: Nav) {
    val hidden = hiddenTabs()
    SettingsPage(Words.of(R.string.settings_hidden_tabs), nav) {
        if (hidden.isEmpty()) item { Note(Words.of(R.string.settings_hidden_none)) }
        items(hidden, key = { "h$it" }) { id -> SettingsLink(app.clearcast.android.model.Settings.TAB_NAMES[id], null) { nav.open(Screen.Tab(id)) } }
    }
}

@Composable
fun SettingsTabsScreen(nav: Nav) {
    val settings by ClearcastApp.settings.values.collectAsState()
    val data by ClearcastApp.lib.state.collectAsState()
    val snips by ClearcastApp.snips.all.collectAsState()
    // Every tab you could have (Playlists once you've made one, Snips once you've snipped), on or off.
    val shown = app.clearcast.android.model.Settings.availableTabs(settings.tabOrder, data.playlists.isNotEmpty(), snips.isNotEmpty())
    val onCount = shown.count { settings.tabOn(it) }
    SettingsPage(Words.of(R.string.settings_tabs), nav) {
        // One item, so a page turn never splits the list: the whole order is seen at once.
        item { Column {
            for ((at, id) in shown.withIndex()) {
                val name = app.clearcast.android.model.Settings.TAB_NAMES[id]
                val on = settings.tabOn(id)
                // The last tab on can't go off: the home screen always has one.
                val canChange = !on || onCount > 1
                Row(Modifier.fillMaxWidth().heightIn(min = Space.Row).padding(start = Space.Margin, end = Space.DividerEnd),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // The name and its switch are one control, so a tap on either turns the tab on or off.
                    Row(Modifier.weight(1f).heightIn(min = 48.dp).toggleable(value = on, enabled = canChange, role = androidx.compose.ui.semantics.Role.Switch) {
                        ClearcastApp.settings.update { old -> old.withTab(id, it) }
                    }.semantics { contentDescription = Words.of(R.string.settings_tab_description, name) }, verticalAlignment = Alignment.CenterVertically) {
                        TextMMD(name, modifier = Modifier.weight(1f))
                        Box(Modifier.alpha(if (canChange) 1f else 0.3f)) { com.mudita.mmd.components.switcher.SwitchMMD(checked = on, onCheckedChange = null) }
                    }
                    // Swaps places with the next shown tab that way (hidden tabs keep their places).
                    fun move(delta: Int) { val other = shown.getOrNull(at + delta) ?: return; ClearcastApp.settings.update { old ->
                        val order = old.tabOrder.toMutableList(); val i = order.indexOf(id); val j = order.indexOf(other)
                        if (i >= 0 && j >= 0) { order[i] = other; order[j] = id }; old.copy(tabOrder = order)
                    } }
                    SquareKey(Words.of(R.string.settings_tab_move_up, name), enabled = at > 0, onClick = { move(-1) }) { Triangle(up = true) }
                    SquareKey(Words.of(R.string.settings_tab_move_down, name), enabled = at < shown.lastIndex, onClick = { move(1) }) { Triangle(up = false) }
                }
                RowDivider()
            }
        } }
    }
}

@Composable
fun SettingsAboutScreen(nav: Nav) {
    val settings by ClearcastApp.settings.values.collectAsState()
    val problems = remember { app.clearcast.android.model.Problems.count() }
    val data by ClearcastApp.lib.state.collectAsState()
    val showCount = remember(data) { ClearcastApp.lib.shows().size }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Export shows: Android's own save dialog, then the followed shows as OPML, which any podcast app can import (and
    // CompactCast's Add screen, after a reinstall or on a new phone).
    val exportShows = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/x-opml")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        val shows = ClearcastApp.lib.shows().map { it.title to it.feedUrl }
        scope.launch {
            val saved = runCatching {
                withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(Opml.write(shows).toByteArray()) } }
            }.isSuccess
            Feedback.show(if (saved) Words.many(R.plurals.settings_shows_saved, shows.size, Words.number(shows.size)) else Words.of(R.string.settings_export_failed))
        }
    }
    SettingsPage(Words.of(R.string.settings_about), nav) {
        item { ValueRow(Words.of(R.string.settings_version), "CompactCast ${appVersion()}") }
        item { SettingsLink(Words.of(R.string.settings_export_shows), if (showCount == 0) Words.of(R.string.settings_no_shows) else showsText(showCount)) { exportShows.launch(Words.of(R.string.settings_export_file)) } }
        if (settings.timeSaved > 60) item {
            val words = settings.wordsMuted
            ValueRow(Words.of(R.string.settings_time_saved), app.clearcast.android.model.Clock.minutes(settings.timeSaved) +
                if (words > 0) " · " + Words.many(R.plurals.settings_swears_muted, words, Words.number(words)) else "")
        }
        item { SettingsLink(Words.of(R.string.settings_report_problem), if (problems == 0) null else Words.many(R.plurals.settings_problems_noted, problems, Words.number(problems))) { nav.open(Screen.Report) } }
        // The privacy policy, the terms and the licences, each in full, and who to write to (1.0.61). It has the place
        // Welcome had, so About is still one page with Time saved; Welcome is found by Settings' search.
        item { SettingsLink(Words.of(R.string.settings_legal), null) { nav.open(Screen.SettingsLegal) } }
        // One block, so a page turn never splits the credits. Its Buy me a coffee is the one place the app mentions a
        // tip (the author, Nov 28): a small button under his name, never a prompt; a row of its own ran About to two pages.
        item { Credits { nav.open(Screen.Coffee) } }
    }
}

/**
 * Who made it, and the verse it was made under: centred, quiet, black on white. Spaced so the whole About
 * screen, Time saved and Report a problem included, stays on one page.
 */
@Composable
private fun Credits(onCoffee: () -> Unit) {
    val center = androidx.compose.ui.text.style.TextAlign.Center
    Column(Modifier.fillMaxWidth().padding(start = Space.Margin, end = Space.Margin, top = 2.dp, bottom = 0.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        TextMMD(Words.of(R.string.settings_credits_made_with_love), style = MaterialTheme.typography.bodySmall, textAlign = center)
        TextMMD(Words.of(R.string.settings_credits_by), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, textAlign = center,
            modifier = Modifier.padding(top = 2.dp))
        PillButton(Words.of(R.string.settings_buy_coffee), Modifier.padding(top = 2.dp), onClick = onCoffee)
        TextMMD(Words.of(R.string.settings_credits_verse), style = MaterialTheme.typography.bodySmall, textAlign = center)
        // The verse and the year share a line since Buy me a coffee came in (1.0.56), so About stays one page with Time saved.
        TextMMD(androidx.compose.ui.text.buildAnnotatedString {
            pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold)); append(Words.of(R.string.settings_credits_verse_ref)); pop()
            append("  ·  2026")
        }, style = MaterialTheme.typography.labelLarge, textAlign = center, modifier = Modifier.padding(top = 3.dp))
    }
}

@Composable
internal fun SettingsPage(title: String, nav: Nav, actions: @Composable () -> Unit = {}, content: PagedScope.() -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Bar(title, nav, actions)
        PagedColumn(Modifier.fillMaxSize(), content = content)
    }
}

/**
 * A heading and its choices, one paging row each, so pages fill to the bottom (the next one peeks in below);
 * the heading stays with the first choice, so a page never ends on a heading alone.
 */
internal fun <T> PagedScope.choices(title: String, options: List<T>, row: @Composable (T) -> Unit) {
    options.forEachIndexed { i, o -> item { if (i == 0) Column { SectionTitle(title); row(o) } else row(o) } }
}

/**
 * The title, the current value only when there is one, and ›. One row, so a page never splits it. Settings' own list
 * starts each row with a line [icon], as MuditaOS K 2.0's Settings does (1.0.67): centred 27 dp across, the words at
 * 64 dp, the dotted line from under them. The screens it opens keep plain rows, as 2.0's do.
 */
@Composable
internal fun SettingsLink(title: String, value: String?, icon: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = Space.Row).clickable(onClick = onClick).padding(start = if (icon == null) Space.Margin else 0.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        // 26 dp of room, so the sun's rays fit; the others are 22 dp, every one centred at 27 dp (36.5 px).
        if (icon != null) Box(Modifier.padding(start = 14.dp, end = 24.dp).size(26.dp), contentAlignment = Alignment.Center) { icon() }
        Column(Modifier.weight(1f).padding(top = 10.dp, bottom = 10.dp, end = 8.dp)) {
            // Regular weight, as in Mudita's own Settings list.
            TextMMD(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!value.isNullOrBlank()) TextMMD(value, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Chevron(Modifier.padding(end = 12.dp))   // its right edge on the 16 dp margin, with the switches'
    }
    RowDivider(if (icon != null) Space.IconColumn else Space.Margin)
}

/** One choice, like Mudita's language list. */
@Composable
internal fun ChoiceRow(label: String, selected: Boolean, detail: String? = null, onClick: () -> Unit) {
    // One control per choice: a screen reader says its label and whether it's chosen; the circle only shows it.
    Row(Modifier.fillMaxWidth().heightIn(min = Space.Row).selectable(selected = selected, role = Role.RadioButton, onClick = onClick).padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        // The circle in the icon column, so the label starts where its dotted line does (as in Mudita's lists), and in from
        // the edge by the screen's margin, where Mudita's Language list has it (it sat against the bezel before 1.0.28).
        Box(Modifier.width(Space.ChoiceText).padding(start = Space.Margin), contentAlignment = Alignment.CenterStart) { RadioCircle(selected) }
        Column(Modifier.padding(vertical = 8.dp)) {
            // Mudita's list size (its System Language list, Settings' own rows), not a size smaller (1.0.29).
            TextMMD(label, style = MaterialTheme.typography.titleMedium)
            if (detail != null) TextMMD(detail, style = MaterialTheme.typography.labelSmall)
        }
    }
    RowDivider(start = Space.ChoiceDivider)
}

/** A fact, as in Mudita's About: a small bold label over the value, which is the larger text. */
@Composable
internal fun ValueRow(label: String, value: String) {
    Column(Modifier.fillMaxWidth().padding(start = Space.Margin, end = Space.Margin, top = 12.dp, bottom = 10.dp)) {
        TextMMD(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        TextMMD(value, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 2.dp))
    }
    RowDivider()
}

@Composable
private fun appVersion(): String {
    val context = LocalContext.current
    return remember {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
    }
}

/** The chosen editor can work: signed in to ChatGPT, or a Gemini key. */
internal fun editorReady(settings: app.clearcast.android.model.Settings.Values, signedIn: Boolean) =
    if (settings.editor == "gemini") settings.geminiKey.isNotBlank() else signedIn

/** For Report a problem, which goes to the author in English, so it isn't translated. */
internal fun aiSummary(settings: app.clearcast.android.model.Settings.Values): String {
    val editor = if (settings.editor == "gemini") "Gemini" else "ChatGPT"
    val speech = if (settings.transcriber == "device") "On this phone" else "Groq"
    return "$editor · $speech"
}

private fun feedSummary(settings: app.clearcast.android.model.Settings.Values): String {
    val order = Words.of(when (settings.feedSort) {
        "oldest" -> R.string.settings_order_oldest; "shortest" -> R.string.settings_order_shortest; "show" -> R.string.settings_order_show
        else -> R.string.settings_order_newest
    })
    val per = if (settings.feedLimit < 0) Words.of(R.string.settings_feed_all_episodes) else Words.of(R.string.settings_feed_per_show, settings.feedLimit)
    return "$order · $per"
}

/** Where snips go besides this phone: "Notion, Obsidian", or "Not connected". */
private fun snipsSummary(): String = SnipExport.connected().joinToString(", ") { it.label }.ifBlank { Words.of(R.string.settings_not_connected) }

/** "My Feed first · 1 off": [off] counts only tabs there are (Playlists once made, Snips once snipped). */
private fun tabSummary(settings: app.clearcast.android.model.Settings.Values, off: Int): String {
    val names = app.clearcast.android.model.Settings.TAB_NAMES
    val first = Words.of(R.string.settings_tabs_first, settings.tabOrder.firstOrNull { settings.tabOn(it) }?.let { names.getOrNull(it) } ?: names[0])
    return if (off == 0) first else "$first · " + Words.many(R.plurals.settings_tabs_off, off, Words.number(off))
}

/** Search results, kept while a show's details are open over them. */
private val SearchResultsSaver = listSaver<List<SearchResult>, String>(
    save = { found -> found.flatMap { listOf(it.title, it.author, it.feedUrl, it.artworkUrl.orEmpty(), if (it.explicit) "e" else "") } },
    restore = { flat -> flat.chunked(5).map { r -> SearchResult(r[0], r[1], r[2], r[3].ifEmpty { null }, explicit = r[4] == "e") } },
)

@Composable
fun AddScreen(nav: Nav) {
    var query by rememberSaveable { mutableStateOf("") }
    var results by rememberSaveable(stateSaver = SearchResultsSaver) { mutableStateOf(emptyList()) }
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val data by ClearcastApp.lib.state.collectAsState()
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val field = remember { androidx.compose.ui.focus.FocusRequester() }
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    fun putKeyboardAway() { keyboard?.hide(); focus.clearFocus() }

    // Ready to type straight away, unless this is coming back to results; the keyboard goes away as soon as a finger
    // moves them.
    LaunchedEffect(Unit) { if (results.isEmpty()) runCatching { field.requestFocus() } }

    fun add(url: String) = scope.launch { message = app.clearcast.android.Actions.follow(url).await().second }

    fun search() {
        val q = query.trim()
        if (q.isEmpty()) return
        putKeyboardAway() // so the results have the whole screen
        if (q.startsWith("http")) { add(q); return }
        scope.launch {
            busy = true
            message = null
            results = runCatching { withContext(Dispatchers.IO) { Directory.search(q) } }.getOrElse { message = it.message; emptyList() }
            if (results.isEmpty() && message == null) message = Words.of(R.string.settings_add_none_found)
            busy = false
            // Back to the top only if it isn't there: a scroll, even one that goes nowhere, would show the bar.
            if (list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0) runCatching { list.scrollToItem(0) }
        }
    }

    val opml = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            // Any file can be picked: one that can't be read, or is far bigger than any list of shows (2 MB), is said
            // so, not a crash (review 2.5).
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        // A plain loop: InputStream.readNBytes is Android 13's, and the Kompakt runs 12.
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(64 * 1024)
                        while (out.size() <= 2 * 1024 * 1024) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n) }
                        if (out.size() > 2 * 1024 * 1024) null else out.toString("UTF-8")
                    }
                }.getOrNull()
            } ?: run { Feedback.show(Words.of(R.string.settings_add_not_opml)); return@launch }
            val feeds = runCatching { Opml.parse(text) }.getOrElse { Feedback.show(Words.of(R.string.settings_add_not_opml)); return@launch }
            app.clearcast.android.Actions.importOpml(feeds)
        }
    }

    Column(Modifier.fillMaxSize()) {
        // Mudita's header, then the search box. The hint stays on one line so the box is one line tall and the
        // cursor sits on that line; the keyboard's search key runs the search.
        Bar(Words.of(R.string.settings_add_title), nav)
        // Above the results (zIndex), as the header is: a result scrolled half out of sight under it mustn't take the box
        // for TalkBack.
        Row(Modifier.zIndex(1f).fillMaxWidth().padding(start = 4.dp, end = Space.Margin, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextFieldMMD(value = query, onValueChange = { query = it }, singleLine = true,
                placeholder = {
                    TextMMD(Words.of(R.string.settings_add_hint), style = MaterialTheme.typography.bodySmall,
                        maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { search() }),
                // A keyboard's Enter key (Bluetooth) searches too, and goes no further: its release reached ← once
                // the search had cleared the focus, and closed the screen.
                modifier = Modifier.weight(1f).focusRequester(field).onPreviewKeyEvent { e ->
                    val enter = e.key == androidx.compose.ui.input.key.Key.Enter || e.key == androidx.compose.ui.input.key.Key.NumPadEnter
                    if (enter && e.type == androidx.compose.ui.input.key.KeyEventType.KeyUp) search()
                    enter
                })
        }
        // Each search's results are a new list, not rows taken out of the last one: without the key, a shorter list kept
        // the last one's scroll bar and blank room at its end (the hold-still rule for deleting). Search results follow
        // the finger (1.0.67, see Scrolling.kt).
        androidx.compose.runtime.key(results) { ScrollLazyColumn(Modifier.fillMaxSize(), state = list, onDrag = { putKeyboardAway() }) {
            item {
                // Importing is for starting out: once there's a search or a show added, this line is about that.
                val status = when {
                    busy -> Words.of(R.string.settings_add_searching)
                    message != null -> message
                    results.isNotEmpty() -> Words.many(R.plurals.settings_add_results, results.size, Words.number(results.size))
                    else -> null
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = Space.Margin, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextMMD(status ?: Words.of(R.string.settings_add_import_prompt), style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.weight(1f).padding(end = 8.dp))
                    if (status == null) OutlinedButtonMMD(onClick = { putKeyboardAway(); opml.launch(arrayOf("*/*")) }) { TextMMD(Words.of(R.string.settings_add_import)) }
                }
                Hairline()
            }
            items(results, key = { it.feedUrl }) { r ->
                val subscribed = data.podcasts.any { it.id == r.feedUrl && it.followed }
                // The row opens the show: its details until it's added, then the show itself.
                Row(Modifier.fillMaxWidth().clickable(role = androidx.compose.ui.semantics.Role.Button) {
                    putKeyboardAway()
                    nav.open(if (subscribed) Screen.Show(r.feedUrl) else Screen.ShowPreview(r))
                }.padding(horizontal = Space.Margin, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        TextMMD(r.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        TextMMD(withExplicit(r.author, r.explicit), style = MaterialTheme.typography.labelMedium, inlineContent = ExplicitMark)
                    }
                    // Once added, straight into the show to adjust its settings.
                    if (subscribed) OutlinedButtonMMD(onClick = { putKeyboardAway(); nav.open(Screen.Show(r.feedUrl)) }) { TextMMD(Words.of(R.string.common_open)) }
                    else OutlinedButtonMMD(onClick = { add(r.feedUrl) }) { TextMMD(Words.of(R.string.common_add)) }
                }
                Hairline()
            }
        } }
    }
}

/** The chosen model, with the full list one tap away (keeps Settings short on the small screen). */
@Composable
fun ModelPicker(options: List<Pair<String, String>>, selected: String, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val name = options.firstOrNull { it.first == selected }?.second ?: selected
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.Margin, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            TextMMD(Words.of(R.string.settings_model), style = MaterialTheme.typography.labelMedium)
            TextMMD(name, style = MaterialTheme.typography.bodyMedium)
        }
        OutlinedButtonMMD(onClick = { open = !open }) { TextMMD(Words.of(if (open) R.string.settings_model_close else R.string.settings_model_change)) }
    }
    if (open) for ((id, label) in options) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected = id == selected, role = Role.RadioButton) { onPick(id); open = false }.padding(start = Space.Margin, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            RadioCircle(id == selected, Modifier.padding(end = 16.dp))
            TextMMD(label, style = MaterialTheme.typography.titleMedium)
        }
    }
}

/** The Gemini key on its own screen, laid out like the Groq one. */
@Composable
fun GeminiKeyScreen(nav: Nav) {
    val settings by ClearcastApp.settings.values.collectAsState()
    var key by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    // One check at a time: a second Save while the first was checking could go back two screens (review 8.10).
    var checking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun save() {
        if (key.length <= 10 || checking) return
        val k = key
        checking = true
        message = Words.of(R.string.settings_key_checking)
        Feedback.show(Words.of(R.string.settings_key_checking), 30)
        scope.launch {
            runCatching { app.clearcast.android.edit.Gemini.loadModels(k) }
                .onSuccess {
                    ClearcastApp.settings.update { it.copy(geminiKey = k, editor = "gemini") }
                    key = ""
                    Feedback.show(Words.of(R.string.settings_key_saved, "Gemini"))
                    nav.back()
                }
                .onFailure {
                    app.clearcast.android.model.Problems.note("Gemini key check", it)
                    // The 30 s "Checking the key…" banner goes with the answer (review 8.10).
                    Feedback.dismiss()
                    message = it.message ?: Words.of(R.string.settings_gemini_key_refused)
                    checking = false
                }
        }
    }
    Column(Modifier.fillMaxSize()) {
        Bar(Words.of(R.string.settings_gemini_key), nav)
        Row(Modifier.fillMaxWidth().padding(start = Space.Margin, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextFieldMMD(value = key, onValueChange = { key = it.trim() }, singleLine = true,
                placeholder = { TextMMD(Words.of(R.string.settings_key_paste)) },
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { save() }),
                modifier = Modifier.weight(1f))
            ButtonMMD(onClick = { save() }, enabled = key.length > 10, modifier = Modifier.padding(start = 8.dp)) { TextMMD(Words.of(R.string.common_save)) }
        }
        message?.let { Note(it) }
        if (settings.geminiKey.isNotBlank() && message == null) Note(Words.of(R.string.settings_key_saved_ends, settings.geminiKey.takeLast(4)))
        PagedColumn(Modifier.fillMaxSize()) {
            // One sentence per row, so a page never splits a step.
            item { Column { SectionTitle(Words.of(R.string.settings_key_getting)); Note(Words.of(R.string.settings_gemini_steps_intro)) } }
            item { Note(Words.of(R.string.settings_gemini_steps_free)) }
            item { Note(Words.of(R.string.settings_key_steps_online)) }
            item { Note(Words.of(R.string.settings_gemini_step1)) }
            item { Note(Words.of(R.string.settings_gemini_step2)) }
            item { Note(Words.of(R.string.settings_gemini_no_card)) }
            // New keys start "AQ." and older ones "AIza" (Google changed the format in 2026), so no prefix is named or checked.
            item { Note(Words.of(R.string.settings_gemini_step3)) }
            item { Note(Words.of(R.string.settings_key_message_yourself)) }
            item { Note(Words.of(R.string.settings_key_paste_step)) }
            item { Note(Words.of(R.string.settings_gemini_daily_limit)) }
            item { Note(Words.of(R.string.settings_gemini_limit_reached)) }
            item { Note(Words.of(R.string.settings_gemini_privacy)) }
            item { Note(Words.of(R.string.settings_gemini_privacy_only)) }
            if (settings.geminiKey.isNotBlank()) item {
                OutlinedButtonMMD(onClick = { ClearcastApp.settings.update { it.copy(geminiKey = "", geminiModel = "") } }, modifier = Modifier.padding(16.dp)) {
                    TextMMD(Words.of(R.string.settings_key_remove))
                }
            }
        }
    }
}

/**
 * The Groq key on its own screen: the box and Save sit at the top so they stay
 * visible above the keyboard on the Kompakt's 360 × 600 pt screen.
 */
@Composable
fun GroqKeyScreen(nav: Nav) {
    val settings by ClearcastApp.settings.values.collectAsState()
    var key by remember { mutableStateOf("") }
    fun save() {
        if (key.length <= 10) return
        ClearcastApp.settings.update { it.copy(groqKey = key, transcriber = "groq") }
        key = ""
        Feedback.show(Words.of(R.string.settings_key_saved, "Groq"))
        app.clearcast.android.edit.WorkService.restartIfOnDevice()
        nav.back()
    }
    Column(Modifier.fillMaxSize()) {
        Bar(Words.of(R.string.settings_groq_key), nav)
        Row(Modifier.fillMaxWidth().padding(start = Space.Margin, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextFieldMMD(value = key, onValueChange = { key = it.trim() }, singleLine = true,
                placeholder = { TextMMD(Words.of(R.string.settings_groq_key_paste)) },
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { save() }),
                modifier = Modifier.weight(1f))
            ButtonMMD(onClick = { save() }, enabled = key.length > 10, modifier = Modifier.padding(start = 8.dp)) { TextMMD(Words.of(R.string.common_save)) }
        }
        if (settings.groqKey.isNotBlank()) Note(Words.of(R.string.settings_key_saved_ends, settings.groqKey.takeLast(4)))
        PagedColumn(Modifier.fillMaxSize()) {
            // One sentence per row, so a page never splits a step.
            item { Column { SectionTitle(Words.of(R.string.settings_key_getting)); Note(Words.of(R.string.settings_groq_steps_intro)) } }
            item { Note(Words.of(R.string.settings_groq_no_card)) }
            item { Note(Words.of(R.string.settings_key_steps_online)) }
            item { Note(Words.of(R.string.settings_groq_step1)) }
            item { Note(Words.of(R.string.settings_groq_step2)) }
            item { Note(Words.of(R.string.settings_groq_step3)) }
            item { Note(Words.of(R.string.settings_key_message_yourself)) }
            item { Note(Words.of(R.string.settings_key_paste_step)) }
            item { Note(Words.of(R.string.settings_groq_daily)) }
            item { Note(Words.of(R.string.settings_groq_waits)) }
            if (settings.groqKey.isNotBlank()) item {
                OutlinedButtonMMD(onClick = { ClearcastApp.settings.update { it.copy(groqKey = "") } }, modifier = Modifier.padding(16.dp)) {
                    TextMMD(Words.of(R.string.settings_key_remove))
                }
            }
        }
    }
}

/** OpenAI's login page, inside the app. Its redirect to 127.0.0.1 is caught here. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SignInScreen(nav: Nav) {
    val pending = remember { ChatGPT.begin() }
    // Google blocks its sign-in inside apps' pages ("disallowed_useragent"), so it's said up front (review 7.2).
    var message by remember { mutableStateOf(Words.of(R.string.settings_signin_intro)) }
    var finishing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun handle(url: String): Boolean {
        if (!url.startsWith(ChatGPT.REDIRECT)) return false
        if (!finishing) {
            finishing = true
            message = Words.of(R.string.settings_signin_finishing)
            scope.launch {
                runCatching { ChatGPT.finish(pending, url) }
                    .onSuccess { nav.back() }
                    .onFailure {
                        // A plan that can't be used: back to AI editor, which says why and offers Gemini (it sat on a dead page).
                        if (it.message == ChatGPT.PLAN_NOT_ALLOWED) return@onFailure nav.back()
                        app.clearcast.android.model.Problems.note("ChatGPT sign-in", it)
                        message = it.message ?: Words.of(R.string.settings_signin_failed); finishing = false
                    }
            }
        }
        return true
    }

    Column(Modifier.fillMaxSize()) {
        Bar(Words.of(R.string.settings_signin_title), nav)
        Note(message)
        AndroidView(modifier = Modifier.fillMaxSize(), onRelease = { v ->
            // Its browser engine is let go when the screen closes (it stayed in memory after every visit, review 4.2).
            (v as? WebView)?.apply { stopLoading(); destroy() }
        }, factory = { ctx ->
            // On a full phone a WebView can't make its folder and throws: say so instead of crashing.
            runCatching { WebView(ctx) }.onFailure { message = Words.of(R.string.settings_signin_phone_full) }.getOrNull()?.apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                // Only web pages: no files or other apps' content, and only secure pages (sign-in pages are https;
                // OpenAI's, Apple's and Microsoft's alike), apart from the redirect that hands the sign-in back (review 4.2).
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                        handle(request.url.toString()) || request.url.scheme != "https"
                    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                        if (handle(url)) view.stopLoading()
                    }
                }
                loadUrl(pending.url)
            } ?: android.view.View(ctx)
        })
    }
}
