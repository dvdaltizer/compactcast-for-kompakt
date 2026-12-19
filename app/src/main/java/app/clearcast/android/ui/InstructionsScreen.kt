package app.clearcast.android.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.dp
import app.clearcast.android.ClearcastApp
import app.clearcast.android.Nav
import app.clearcast.android.R
import app.clearcast.android.Words
import com.mudita.mmd.components.buttons.ButtonMMD
import com.mudita.mmd.components.buttons.OutlinedButtonMMD
import com.mudita.mmd.components.text.TextMMD
import com.mudita.mmd.components.text_field.TextFieldMMD
import kotlinx.coroutines.delay

/** Where instructions are saved: every show (null) or one show. */
private fun read(showId: String?): String =
    if (showId == null) ClearcastApp.settings.v.globalInstructions
    else ClearcastApp.lib.podcast(showId)?.rules?.customInstructions ?: ""

private fun write(showId: String?, text: String) {
    val t = text.trim()
    if (t == read(showId)) return
    if (showId == null) ClearcastApp.settings.update { it.copy(globalInstructions = t) }
    else ClearcastApp.lib.updateRules(showId) { it.copy(customInstructions = t) }
}

/**
 * A full screen for long instructions. The text scrolls inside a box of
 * fixed size, so pasting a long prompt never pushes anything off screen, and
 * it saves itself as you type and when you leave.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun InstructionsScreen(nav: Nav, showId: String?) {
    val title = if (showId == null) Words.of(R.string.settings_your_instructions) else (ClearcastApp.lib.podcast(showId)?.title ?: Words.of(R.string.settings_instructions_this_show))
    var text by remember(showId) { mutableStateOf(read(showId)) }
    var saved by remember { mutableStateOf(true) }

    // Save a moment after typing stops, and always on the way out.
    LaunchedEffect(text) {
        delay(1500)
        write(showId, text)
        saved = true
    }
    DisposableEffect(showId) { onDispose { write(showId, text) } }
    BackHandler { write(showId, text); nav.back() }

    val keyboard = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
    Column(Modifier.fillMaxSize()) {
        Bar(title, nav) {
            ButtonMMD(onClick = { write(showId, text); nav.back() }, modifier = Modifier.padding(end = 8.dp)) { TextMMD(Words.of(R.string.common_done)) }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = Space.Margin, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            TextMMD(
                if (saved) Words.of(R.string.settings_instructions_saved) + " · " + instructionsLength(text.trim().length) else Words.of(R.string.settings_instructions_saving),
                style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f),
            )
            if (text.isNotEmpty()) OutlinedButtonMMD(onClick = { text = ""; saved = false }) { TextMMD(Words.of(R.string.settings_instructions_clear)) }
        }
        // The box grows with the text and the page turns a screen at a time, like every list here (a text box
        // that scrolls smoothly inside itself smears on E Ink). It's text you write as one piece, so no scroll bar:
        // it keeps the full width as it grows.
        PagedColumn(Modifier.weight(1f).fillMaxWidth(), scrollBar = false) {
            item {
                // A plain text box that reports where its lines are, so pages break at the start of a line.
                val breaks = LocalPageBreaks.current
                val breakKey = remember { Any() }
                DisposableEffect(breaks, breakKey) { onDispose { breaks?.forget(breakKey) } }
                val layout = remember { arrayOfNulls<androidx.compose.ui.text.TextLayoutResult>(1) }
                fun report(coords: androidx.compose.ui.layout.LayoutCoordinates) {
                    val l = layout[0] ?: return
                    breaks?.report(breakKey, coords, (0 until l.lineCount).map { l.getLineTop(it) to (l.getLineBottom(it) - l.getLineTop(it)) })
                }
                val style = MaterialTheme.typography.bodySmall.copy(color = androidx.compose.ui.graphics.Color.Black)
                androidx.compose.foundation.text.BasicTextField(
                    value = text,
                    onValueChange = { text = it; saved = false },
                    textStyle = style,
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(androidx.compose.ui.graphics.Color.Black),
                    onTextLayout = { layout[0] = it },
                    modifier = Modifier.fillMaxWidth().padding(start = 32.dp, end = 8.dp, top = 12.dp, bottom = 16.dp)
                        .onPlaced { report(it) },
                    decorationBox = { inner ->
                        Box {
                            if (text.isEmpty()) TextMMD(Words.of(R.string.settings_instructions_hint), style = style)
                            inner()
                        }
                    },
                )
            }
        }
        // While typing, the text box gets every bit of the screen the keyboard leaves.
        if (!keyboard) Note(if (showId == null) Words.of(R.string.settings_instructions_all_note)
             else Words.of(R.string.settings_instructions_show_note))
    }
}

/** "120 characters": how long instructions are. */
internal fun instructionsLength(n: Int) = Words.many(R.plurals.settings_characters, n, Words.number(n))

/** One line in Settings: what's saved, with a button to edit it. */
@Composable
fun InstructionsSummary(nav: Nav, showId: String?, current: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.Margin, vertical = 4.dp)) {
        TextMMD(
            if (current.isBlank()) Words.of(R.string.settings_instructions_none)
            else current.lines().first { it.isNotBlank() }.take(90) + if (current.length > 90) "…" else "",
            style = MaterialTheme.typography.bodySmall, maxLines = 2,
        )
        if (current.isNotBlank()) TextMMD(instructionsLength(current.length), style = MaterialTheme.typography.labelSmall)
        OutlinedButtonMMD(onClick = { nav.open(app.clearcast.android.Screen.Instructions(showId)) }, modifier = Modifier.padding(top = 6.dp)) {
            TextMMD(Words.of(if (current.isBlank()) R.string.settings_instructions_add else R.string.settings_instructions_edit))
        }
    }
}
