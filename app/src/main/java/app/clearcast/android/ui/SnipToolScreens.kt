package app.clearcast.android.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.clearcast.android.ClearcastApp
import app.clearcast.android.Nav
import app.clearcast.android.R
import app.clearcast.android.Screen
import app.clearcast.android.Words
import app.clearcast.android.edit.SnipExport
import app.clearcast.android.model.Settings
import com.mudita.mmd.components.buttons.ButtonMMD
import com.mudita.mmd.components.buttons.OutlinedButtonMMD
import com.mudita.mmd.components.text.TextMMD
import com.mudita.mmd.components.text_field.TextFieldMMD
import kotlinx.coroutines.launch

/** Settings › Snips: one row per tool (opening its page), and sending on its own. One item per row. */
fun PagedScope.snipItems(nav: Nav, settings: Settings.Values) {
    item(heading = true) { SectionTitle(Words.of(R.string.snips_title)) }
    for (t in SnipExport.Tool.entries) item {
        val on = SnipExport.isConnected(t)
        Row(Modifier.fillMaxWidth().clickable { nav.open(Screen.SnipTool(t.id)) }.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            TextMMD(t.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            TextMMD(if (on) SnipExport.detail(t) ?: Words.of(R.string.snips_connected) else Words.of(R.string.common_off), style = MaterialTheme.typography.labelMedium, maxLines = 1)
            TextMMD("  ›", style = MaterialTheme.typography.bodyMedium)
        }
    }
    if (SnipExport.connected().isNotEmpty()) item {
        SwitchRow(Words.of(R.string.snips_send_automatically), null, settings.snipAutoSend) { on -> ClearcastApp.settings.update { it.copy(snipAutoSend = on) } }
    }
    item { Hairline(Modifier.padding(top = 4.dp)) }
}

/**
 * Connecting one tool, laid out like the Groq key screen: the box and button
 * at the top (above the keyboard), then the steps. The key is pasted by you.
 */
@Composable
fun SnipToolScreen(nav: Nav, toolId: String) {
    val tool = SnipExport.Tool.entries.firstOrNull { it.id == toolId } ?: return
    val settings by ClearcastApp.settings.values.collectAsState() // redraws when a connection changes
    var key by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        val ok = runCatching { SnipExport.connectObsidian(uri) }
        message = ok.map { Words.of(R.string.snips_obsidian_saved_in, ClearcastApp.settings.v.obsidianFolderName) }.getOrElse { it.message ?: Words.of(R.string.snips_couldnt_use_folder) }
        // Only when it worked (it said so either way, review 8.12).
        if (ok.isSuccess) Feedback.show(Words.of(R.string.snips_obsidian_folder_chosen))
    }
    fun connect() {
        if (key.trim().length < 10 || busy) return
        busy = true
        message = Words.of(R.string.snips_connecting)
        scope.launch {
            message = runCatching {
                if (tool == SnipExport.Tool.Notion) Words.of(R.string.snips_connected_to, SnipExport.connectNotion(key))
                else { SnipExport.connectReadwise(key); Words.of(R.string.snips_connected_done) }
            }.getOrElse { it.message ?: Words.of(R.string.snips_couldnt_connect) }
            if (SnipExport.isConnected(tool)) { key = ""; Feedback.show(Words.of(R.string.snips_tool_connected, tool.label)) }
            busy = false
        }
    }
    Column(Modifier.fillMaxSize()) {
        Bar(tool.label, nav)
        if (tool == SnipExport.Tool.Obsidian) {
            OutlinedButtonMMD(onClick = { folder.launch(null) }, modifier = Modifier.padding(start = 16.dp, top = 8.dp)) {
                TextMMD(if (SnipExport.isConnected(tool)) Words.of(R.string.snips_choose_other_folder) else Words.of(R.string.snips_choose_folder))
            }
        } else {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextFieldMMD(value = key, onValueChange = { key = it.trim() }, singleLine = true,
                    placeholder = { TextMMD(if (tool == SnipExport.Tool.Notion) Words.of(R.string.snips_paste_notion_secret) else Words.of(R.string.snips_paste_token)) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { connect() }),
                    modifier = Modifier.weight(1f))
                ButtonMMD(onClick = { connect() }, enabled = key.length >= 10 && !busy, modifier = Modifier.padding(start = 8.dp)) { TextMMD(Words.of(R.string.snips_connect)) }
            }
        }
        message?.let { Note(it) }
        if (message == null && SnipExport.isConnected(tool)) Note(Words.of(R.string.snips_connected_to, SnipExport.detail(tool) ?: ""))
        PagedColumn(Modifier.fillMaxSize()) {
            item(heading = true) { SectionTitle(Words.of(R.string.snips_how_to_connect)) }
            items(when (tool) {
                SnipExport.Tool.Notion -> listOf(R.string.snips_notion_step_1, R.string.snips_notion_step_2, R.string.snips_notion_step_3)
                SnipExport.Tool.Readwise -> listOf(R.string.snips_readwise_step_1, R.string.snips_readwise_step_2, R.string.snips_readwise_step_3)
                SnipExport.Tool.Obsidian -> listOf(R.string.snips_obsidian_step_1, R.string.snips_obsidian_step_2, R.string.snips_obsidian_step_3)
            }) { Note(Words.of(it)) }
            if (SnipExport.isConnected(tool)) item {
                OutlinedButtonMMD(onClick = { SnipExport.disconnect(tool); message = null; Feedback.show(Words.of(R.string.snips_tool_disconnected, tool.label)) },
                    modifier = Modifier.padding(16.dp)) { TextMMD(Words.of(R.string.snips_disconnect)) }
            }
        }
    }
}
