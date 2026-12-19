package app.clearcast.android.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.clearcast.android.ClearcastApp
import app.clearcast.android.Nav
import app.clearcast.android.R
import app.clearcast.android.Words
import app.clearcast.android.edit.Speakers
import com.mudita.mmd.components.buttons.ButtonMMD
import com.mudita.mmd.components.text.TextMMD
import com.mudita.mmd.components.text_field.TextFieldMMD

/**
 * Names one speaker in an episode's transcript, opened by holding a passage (never a plain tap). The box and
 * Save sit at the top, like the key screens, so they stay above the keyboard; under them, the first thing
 * this speaker says, so you can tell who it is. A blank name goes back to "Speaker 2".
 */
@Composable
fun SpeakerNameScreen(nav: Nav, episodeId: String, speakerId: Int) {
    // What the transcript shows: the edit's, or the show's own transcript (it opened empty for those, review 3.3).
    val a = remember { ClearcastApp.lib.shownIfLoaded(episodeId) ?: ClearcastApp.lib.shown(episodeId) }
    val speaker = a?.speakers?.firstOrNull { it.id == speakerId }
    val first = remember {
        a?.turns?.firstOrNull { it.speaker == speakerId }?.let { t -> a.transcript.firstOrNull { it.start >= t.start - 0.01 }?.text }
    }
    var name by remember { mutableStateOf(speaker?.name.orEmpty()) }
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { field.requestFocus() } }
    fun save() {
        Speakers.rename(episodeId, speakerId, name)
        nav.back()
    }
    Column(Modifier.fillMaxSize()) {
        Bar(speaker?.let { speakerLabel(it) } ?: Words.of(R.string.player_speaker), nav)
        Row(Modifier.fillMaxWidth().padding(start = Space.Margin, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextFieldMMD(value = name, onValueChange = { name = it }, singleLine = true,
                placeholder = { TextMMD(Words.of(R.string.player_speaker_number, Words.number(speakerId))) },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { save() }),
                modifier = Modifier.weight(1f).focusRequester(field))
            ButtonMMD(onClick = { save() }, modifier = Modifier.padding(start = 8.dp)) { TextMMD(Words.of(R.string.common_save)) }
        }
        if (first != null) Note(Words.of(R.string.player_speaker_quote, first.take(160) + if (first.length > 160) "…" else ""))
    }
}

/**
 * A speaker as the transcript shows them: their name, or "Speaker 2" in the phone's language while they have none.
 * Only the name is saved (empty until known), never "Speaker 2", so the number's words can follow the phone.
 */
internal fun speakerLabel(s: app.clearcast.android.model.Speaker): String =
    s.name.ifBlank { Words.of(R.string.player_speaker_number, Words.number(s.id)) }
