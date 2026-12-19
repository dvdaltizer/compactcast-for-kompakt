package app.clearcast.android.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.clearcast.android.ClearcastApp
import app.clearcast.android.Nav
import app.clearcast.android.R
import app.clearcast.android.Screen
import app.clearcast.android.Words
import app.clearcast.android.edit.ChatGPT
import com.mudita.mmd.components.buttons.ButtonMMD
import com.mudita.mmd.components.buttons.OutlinedButtonMMD
import com.mudita.mmd.components.text.TextMMD

/**
 * First launch (and Settings › Welcome): one page. CompactCast is a calm podcast player as it comes; AI editing is
 * something to add, never pushed, and the page promises nothing that needs it (the author, Nov 18, for Mudita's InkApps).
 * Back goes to My Feed.
 */
@Composable
fun WelcomeScreen(nav: Nav) {
    val settings by ClearcastApp.settings.values.collectAsState()
    val session by ChatGPT.session.collectAsState()
    val ready = settings.transcriptionReady && (if (settings.editor == "gemini") settings.geminiKey.isNotBlank() else app.clearcast.android.edit.ChatGPT.planAllowed(session))
    Column(Modifier.fillMaxSize()) {
        Bar("CompactCast", nav)
        PagedColumn(Modifier.fillMaxSize()) {
            item {
                TextMMD(Words.of(R.string.home_welcome_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontSize = 24.sp,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp))
            }
            item { Note(Words.of(R.string.home_welcome_intro)) }
            item { Hairline(Modifier.padding(top = 12.dp)) }

            item(heading = true) { SectionTitle(Words.of(R.string.home_welcome_ai_title)) }
            item {
                Note(if (ready) Words.of(R.string.home_welcome_ai_ready)
                    else Words.of(R.string.home_welcome_ai_needs))
            }
            item {
                ButtonMMD(onClick = { nav.back(); nav.open(Screen.Add) }, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
                    TextMMD(Words.of(R.string.home_add_podcast))
                }
            }
            if (!ready) item {
                OutlinedButtonMMD(onClick = { nav.back(); nav.open(Screen.Settings); nav.open(Screen.SettingsAi) }, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp)) {
                    TextMMD(Words.of(R.string.home_welcome_set_up_ai))
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}
