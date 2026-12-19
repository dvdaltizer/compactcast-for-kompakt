package app.clearcast.android.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.clearcast.android.ClearcastApp
import app.clearcast.android.MainActivity
import app.clearcast.android.Move
import app.clearcast.android.R
import app.clearcast.android.Words
import com.mudita.mmd.components.buttons.ButtonMMD
import com.mudita.mmd.components.buttons.OutlinedButtonMMD
import com.mudita.mmd.components.text.TextMMD
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * The one-time move between package names (Move.kt), in place of everything else: in the new app, the library coming
 * in; in the old one afterwards, where it went. One page, no animation: the amount moved changes every few seconds.
 */
@Composable
fun MoveScreen(activity: MainActivity) {
    Column(Modifier.fillMaxSize()) {
        Bar("CompactCast", null)
        if (Move.state == Move.State.MOVED_OUT) MovedOut(activity) else MovingIn(activity)
    }
}

@Composable
private fun Title(text: String) = TextMMD(text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontSize = 24.sp,
    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp))

@Composable
private fun MovingIn(activity: MainActivity) {
    val progress = remember { Move.Progress() }
    var shown by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    // The screen stays on while it moves: Android pauses an app whose screen went dark.
    DisposableEffect(Unit) {
        activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { activity.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    LaunchedEffect(attempt) {
        failed = null
        val result = withContext(Dispatchers.IO) { runCatching { Move.moveIn(activity, progress) } }
        result.onSuccess { finish(activity) }
            .onFailure { failed = it.message ?: Words.of(R.string.home_move_something_wrong); android.util.Log.w("Clearcast", "Move failed", it) }
    }
    // Every few seconds, never on each write: each change is a redraw of the E Ink panel.
    LaunchedEffect(Unit) {
        while (true) {
            shown = if (progress.total > 0) Words.of(R.string.home_move_progress, size(progress.done), size(progress.total)) else Words.of(R.string.home_move_getting_ready)
            delay(3000)
        }
    }
    val error = failed
    if (error == null) {
        Title(Words.of(R.string.home_move_title))
        Note(Words.of(R.string.home_move_intro))
        Note(shown, Modifier.padding(top = 12.dp))
    } else {
        Title(Words.of(R.string.home_move_failed_title))
        Note(error)
        ButtonMMD(onClick = { attempt++ }, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp)) { TextMMD(Words.of(R.string.common_try_again)) }
        OutlinedButtonMMD(onClick = { Move.skip(activity); finish(activity) }, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp)) {
            TextMMD(Words.of(R.string.home_move_start_without))
        }
    }
}

/** The library's in (or left behind): the app starts as usual, on its home screen. */
private fun finish(activity: MainActivity) {
    Move.state = Move.State.NONE
    (activity.application as ClearcastApp).start()
    activity.recreate()
}

@Composable
private fun MovedOut(activity: MainActivity) {
    val newApp = remember { activity.packageManager.getLaunchIntentForPackage(Move.NEW) }
    Title(Words.of(R.string.home_moved_title))
    Note(Words.of(R.string.home_moved_text))
    if (newApp != null) ButtonMMD(onClick = { activity.startActivity(newApp); activity.finish() },
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp)) { TextMMD(Words.of(R.string.home_moved_open)) }
    OutlinedButtonMMD(onClick = { activity.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:" + activity.packageName))) },
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp)) { TextMMD(Words.of(R.string.home_moved_remove)) }
}

private fun size(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.1f GB".format(bytes / 1e9)
    else -> "${(bytes / 1_000_000).coerceAtLeast(if (bytes > 0) 1 else 0)} MB"
}
