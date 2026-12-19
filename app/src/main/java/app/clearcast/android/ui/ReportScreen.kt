package app.clearcast.android.ui

import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.clearcast.android.BuildConfig
import app.clearcast.android.ClearcastApp
import app.clearcast.android.Nav
import app.clearcast.android.R
import app.clearcast.android.Words
import app.clearcast.android.edit.ChatGPT
import app.clearcast.android.model.Problems
import app.clearcast.android.model.Settings
import com.mudita.mmd.components.buttons.ButtonMMD
import com.mudita.mmd.components.text.TextMMD
import com.mudita.mmd.components.text_field.TextFieldMMD
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings › About › Report a problem: the listener's own words, plus the versions, the AI setup and what went
 * wrong lately, all shown below the box exactly as they're sent. Nothing goes until Send is tapped.
 * The box and Send sit at the top, like the key screens, so they stay above the keyboard.
 */
@Composable
fun ReportScreen(nav: Nav) {
    val settings by ClearcastApp.settings.values.collectAsState()
    val session by ChatGPT.session.collectAsState()
    val canSend = BuildConfig.REPORT_URL.isNotBlank()
    var words by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf(if (canSend) null else Words.of(R.string.app_report_cant_send)) }
    val details = remember(settings, session) { reportDetails(settings, app.clearcast.android.edit.ChatGPT.planAllowed(session)) }
    val scope = rememberCoroutineScope()
    fun send() {
        if (sending || !canSend) return
        sending = true
        message = Words.of(R.string.app_report_sending)
        // The listener's words go as written (an address to reply to included); only their own keys are hidden.
        val note = Problems.secrets().filter { it.length >= 8 }.fold(words.trim()) { t, k -> t.replace(k, "[key]") }
        val report = (listOf(note.ifBlank { "(No note)" }, "") + details).joinToString("\n")
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { Problems.send(BuildConfig.REPORT_URL, BuildConfig.REPORT_FIELD, report) } }
                .onSuccess {
                    Problems.clear()
                    Feedback.show(Words.of(R.string.app_report_sent))
                    nav.back()
                }
                .onFailure {
                    message = Words.of(R.string.app_report_failed)
                    sending = false
                }
        }
    }
    Column(Modifier.fillMaxSize()) {
        Bar(Words.of(R.string.app_report_title), nav)
        Row(Modifier.fillMaxWidth().padding(start = Space.Margin, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextFieldMMD(value = words, onValueChange = { words = it }, maxLines = 4,
                placeholder = { TextMMD(Words.of(R.string.app_report_placeholder)) },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.weight(1f))
            ButtonMMD(onClick = { send() }, enabled = canSend && !sending, modifier = Modifier.padding(start = 8.dp)) { TextMMD(Words.of(R.string.app_report_send)) }
        }
        message?.let { Note(it) }
        PagedColumn(Modifier.fillMaxSize()) {
            // The heading stays with the first line, so a page never ends on it.
            details.forEachIndexed { i, line ->
                item {
                    val row = @Composable {
                        Note(line.trimStart(), if (line.startsWith("  ")) Modifier.padding(start = 12.dp) else Modifier)
                    }
                    if (i == 0) Column { SectionTitle(Words.of(R.string.app_report_sent_with_it)); row() } else row()
                }
            }
        }
    }
}

/** Everything a report carries besides the listener's words: versions, the AI setup, and the problems noted. */
private fun reportDetails(s: Settings.Values, signedIn: Boolean): List<String> = buildList {
    add("CompactCast ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
    add("${Build.DISPLAY} · Android ${Build.VERSION.RELEASE} · ${Build.MODEL}")
    val missing = listOfNotNull(
        if (!editorReady(s, signedIn)) "editor not set up" else null,
        if (!s.transcriptionReady) "transcription not set up" else null,
    )
    add("AI editing: ${aiSummary(s)}" + if (missing.isEmpty()) "" else " (${missing.joinToString(", ")})")
    // Which Gemini models do what, and which wrote the last edit, so a bad edit can be traced (1.0.48).
    if (s.editor == "gemini") {
        val (edit, quick) = app.clearcast.android.edit.Gemini.plan()
        val last = app.clearcast.android.edit.Gemini.lastEditModel
        add("Gemini: edits $edit, small jobs $quick" + (last?.let { "; last edit $it" } ?: ""))
    }
    add("Shows followed: ${ClearcastApp.lib.shows().size}")
    val problems = Problems.lines()
    if (problems.isEmpty()) add("No problems noted.") else addAll(problems)
}
