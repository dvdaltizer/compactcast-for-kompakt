package app.clearcast.android.ui

import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.clearcast.android.Actions
import app.clearcast.android.ClearcastApp
import app.clearcast.android.Nav
import app.clearcast.android.R
import app.clearcast.android.Screen
import app.clearcast.android.Words
import app.clearcast.android.model.Clock
import com.mudita.mmd.components.text.TextMMD

/**
 * Your snips, newest first: the AI's title and summary, the words, and where
 * they're from. Tap one to play from there; swipe left to copy or delete.
 */
@Composable
fun SnipsScreen(nav: Nav) {
    val snips by ClearcastApp.snips.all.collectAsState()
    Column(Modifier.fillMaxSize()) {
        Bar(Words.of(R.string.snips_title), nav)
        PagedLazyColumn(Modifier.fillMaxSize()) {
            if (snips.isEmpty()) item { Note(Words.of(R.string.snips_none)) }
            snipRows(snips, nav)
        }
    }
}

/** The snips as rows (in Snips, and in the home screen's Snips tab): tap to play from there; swipe left to copy, edit, send or delete. */
fun androidx.compose.foundation.lazy.LazyListScope.snipRows(snips: List<app.clearcast.android.model.Snip>, nav: Nav) {
    items(snips, key = { it.id }) { s ->
        val context = LocalContext.current
        SwipeRow(
            key = "snip:" + s.id, enabled = true, title = s.title,
            onDelete = { Actions.deleteSnip(s) },
            onClick = { if (Actions.playSnip(s)) nav.open(Screen.Playing) },
            buttons = {
                // Copy, to paste into Notes (Mudita's apps don't take shared text).
                SwipeButton(Words.of(R.string.snips_copy), filled = false, icon = Icons.Default.Done) {
                    RowSwipe.openId = null
                    val clip = context.getSystemService(android.content.ClipboardManager::class.java)
                    clip.setPrimaryClip(android.content.ClipData.newPlainText(Words.of(R.string.snips_clip_label), s.shareText))
                    Feedback.show(Words.of(R.string.snips_copied))
                }
                // Choose its lines again, from the transcript.
                if (ClearcastApp.lib.episode(s.episodeId)?.isDownloaded == true) {
                    Spacer(Modifier.width(6.dp))
                    SwipeButton(Words.of(R.string.snips_edit), filled = false, icon = Icons.Default.Edit) {
                        RowSwipe.openId = null
                        nav.open(Screen.SnipEdit(s.episodeId, s.end, s.id))
                    }
                }
                if (app.clearcast.android.edit.SnipExport.connected().isNotEmpty()) {
                    Spacer(Modifier.width(6.dp))
                    SwipeButton(Words.of(R.string.snips_send), filled = false, icon = Icons.AutoMirrored.Filled.Send) { RowSwipe.openId = null; Actions.sendSnipEverywhere(s.id) }
                }
                Spacer(Modifier.width(6.dp))
                SwipeButton(Words.of(R.string.common_delete), filled = true, icon = Icons.Default.Delete) { RowSwipe.openId = null; Actions.deleteSnip(s) }
            },
            trailing = {},
        ) {
            Column(Modifier.weight(1f)) {
                TextMMD(s.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
                if (s.summary.isNotBlank()) TextMMD(s.summary, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 2.dp))
                if (s.quote.isNotBlank()) TextMMD("“${s.quote}”", style = MaterialTheme.typography.bodySmall, color = Color(0xFF6A6A6A),
                    maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                TextMMD("${shortShowName(s.showTitle)} · ${s.episodeTitle} · ${Clock.format(s.start)}",
                    style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}
