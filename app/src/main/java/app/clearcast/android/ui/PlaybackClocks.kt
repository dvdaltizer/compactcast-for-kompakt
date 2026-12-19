package app.clearcast.android.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.media3.common.Player
import app.clearcast.android.ClearcastApp
import app.clearcast.android.R
import app.clearcast.android.Words
import app.clearcast.android.model.Clock
import app.clearcast.android.play.PlayerHub
import com.mudita.mmd.components.text.TextMMD
import kotlinx.coroutines.delay

/**
 * Only the readouts observe this clock. Library/UI persistence stays on the existing 30-second cadence.
 * Make one per screen and hand it to every readout, so they all change in the same frame: the chapter bar and the
 * playing chapter's row each ran a clock of their own, and redrew the screen twice a second, about 50 ms apart.
 */
@Composable
internal fun rememberPlaybackSeconds(): State<Double> {
    val player = ClearcastApp.player.player
    val resumed by ClearcastApp.resumed.collectAsState()
    val active by rememberUpdatedState(resumed)
    // Whole seconds from the start, like every sample, so opening the player doesn't redraw its times a moment later.
    val seconds = remember(player) { mutableDoubleStateOf(kotlin.math.floor(player.currentPosition / 1000.0)) }
    fun sample() { seconds.doubleValue = kotlin.math.floor(player.currentPosition / 1000.0) }
    DisposableEffect(player) {
        val listener = object : Player.Listener { override fun onEvents(p: Player, events: Player.Events) { if (active) sample() } }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    // Ticks once a second only while playing (the author: the playing chapter's time ticks); paused, the player's own events
    // (a seek, Play) sample it, and nothing wakes every second (review 5.2).
    val playing by ClearcastApp.player.loaded.collectAsState()
    LaunchedEffect(resumed, playing.playing) { if (resumed && playing.playing) while (true) { sample(); delay(1_000) } }
    return seconds
}

@Composable
internal fun ClockReadouts(ui: PlayerHub.Ui, whole: Boolean, at: Double) {
    val chapter = ui.chapters.indexOfLast { it.start <= at }.takeIf { it >= 0 }
    val (start, end) = if (!whole && chapter != null) ui.chapterRange(chapter) else 0.0 to ui.duration
    val episodeTime by ClearcastApp.settings.values.collectAsState()
    Row(Modifier.fillMaxWidth()) {
        TextMMD(Clock.format(maxOf(0.0, at - start)), style = MaterialTheme.typography.labelSmall)
        // Where you are in the whole episode, as plain text in Mudita's light grey: there to read off, quieter than
        // the chapter's own times either side. The bar itself is only ever the chapter's.
        // With large text (Android's Largest) "0:00:17 / 1:04:40" can't fit between the chapter's times and lost its end.
        // Whether it fits is measured once per episode and text size (not every second): if not, the place alone.
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f)) {
            val style = MaterialTheme.typography.labelSmall
            val measurer = androidx.compose.ui.text.rememberTextMeasurer()
            val fits = remember(ui.duration, constraints.maxWidth, style) {
                val widest = episodePlace(ui.duration, ui.duration).let { "$it / $it" }
                measurer.measure(widest, style).size.width * 1.08f <= constraints.maxWidth
            }
            val place = episodePlace(at, ui.duration)
            TextMMD(if (!whole && episodeTime.showEpisodeTime) (if (fits) "$place / ${episodePlace(ui.duration, ui.duration)}" else place) else "",
                style = style, color = androidx.compose.ui.graphics.Color(0xFF8A8A8A),
                textAlign = TextAlign.Center, maxLines = 1, modifier = Modifier.fillMaxWidth())
        }
        TextMMD("−" + Clock.format(maxOf(0.0, end - at)), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
internal fun SleepCaption(ui: PlayerHub.Ui) {
    val resumed by ClearcastApp.resumed.collectAsState()
    fun label(): String? = when {
        ui.sleepAt != null -> maxOf(1, kotlin.math.ceil((ui.sleepLeftMs() ?: 0L) / 60_000.0).toInt())
            .let { m -> Words.many(R.plurals.player_sleep_short_minutes, m, Words.number(m)) }
        ui.sleepChapterEnd != null -> Words.of(R.string.player_sleep_short_chapter)
        ui.sleepEndOfEpisode -> Words.of(R.string.player_sleep_short_episode)
        else -> null
    }
    var text by remember(ui.sleepAt, ui.sleepPausedLeft, ui.sleepChapterEnd, ui.sleepEndOfEpisode) { mutableStateOf(label()) }
    // Counts down only while playing (the timer pauses with playback; paused, it showed a minute fewer each minute and
    // redrew the still screen), waking just when the minute shown changes (review 5.2).
    LaunchedEffect(resumed, ui.sleepAt, ui.sleepPausedLeft, ui.playing) {
        val at = ui.sleepAt
        if (!resumed || !ui.playing || at == null || ui.sleepPausedLeft != null) return@LaunchedEffect
        while (true) {
            text = label()
            val left = at - System.currentTimeMillis()
            if (left <= 0) break
            delay((left % 60_000).let { if (it == 0L) 60_000L else it } + 50)
        }
    }
    text?.let { TextMMD(it, style = MaterialTheme.typography.labelSmall, maxLines = 1) }
}

/** Position and length on one line. Hours show on both when the episode is an hour or longer; a shorter episode uses the same m:ss as [Clock.format]. */
private fun episodePlace(t: Double, duration: Double): String {
    if (duration < 3600.0) return Clock.format(t)
    val s = t.toLong().coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return "%d:%02d:%02d".format(h, m, sec)
}
