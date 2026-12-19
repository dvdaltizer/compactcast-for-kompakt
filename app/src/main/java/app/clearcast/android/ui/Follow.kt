package app.clearcast.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.clearcast.android.ClearcastApp
import app.clearcast.android.play.PlayerHub
import kotlinx.coroutines.delay

/** How far ahead of the audio following text is drawn: about what the E Ink screen takes to change. */
private const val INK_LEAD = 0.4

/**
 * The playback position for text that follows the audio (the transcript's
 * lines, a scripture reading), snapped to the last of [marks] reached. The
 * player's own position only updates every few seconds to spare the screen;
 * this wakes right when the next mark is due, a moment early so the redraw
 * lands with the words, and changes nothing in between.
 */
@Composable
fun followPosition(ui: PlayerHub.Ui, marks: List<Double>): Double {
    val hub = ClearcastApp.player
    fun snapped(t: Double): Double {
        val i = marks.binarySearch(t).let { if (it >= 0) it else -it - 2 }
        return if (i >= 0) marks[i] else -1.0
    }
    var pos by remember(marks) { mutableDoubleStateOf(snapped(ui.position + INK_LEAD)) }
    // Off screen (locked, or another app in front) it stops, and catches up when the screen is back (review 5.1).
    val resumed by ClearcastApp.resumed.collectAsState()
    LaunchedEffect(ui.playing, ui.position, ui.speed, marks, resumed) {
        while (true) {
            val now = hub.player.currentPosition / 1000.0 + INK_LEAD
            pos = snapped(now)
            if (!ui.playing || !resumed) break
            val i = marks.binarySearch(now).let { if (it >= 0) it + 1 else -it - 1 }
            val next = marks.getOrNull(i) ?: break
            // At most a second at a time: Smart Speed shortens pauses, so the audio can get there sooner.
            delay(((next - now) / ui.speed * 1000).toLong().coerceIn(30, 1000))
        }
    }
    return pos
}
