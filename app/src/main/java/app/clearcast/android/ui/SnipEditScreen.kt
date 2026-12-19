package app.clearcast.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.clearcast.android.Actions
import app.clearcast.android.ClearcastApp
import app.clearcast.android.Nav
import app.clearcast.android.R
import app.clearcast.android.Words
import app.clearcast.android.model.Clock
import app.clearcast.android.model.Line
import app.clearcast.android.model.Profanity
import com.mudita.mmd.components.buttons.ButtonMMD
import com.mudita.mmd.components.text.TextMMD

/**
 * Choosing what a snip keeps, by its words (as in Descript): the transcript
 * around the moment you pressed Snip, with the chosen lines in bold behind a
 * black bar. It opens with a guess (the last 20 seconds or so), which the AI
 * then narrows to the whole thought being made, unless you've already tapped.
 * Tap a line outside the choice to stretch it there, inside to trim to it.
 */
@Composable
fun SnipEditScreen(nav: Nav, episodeId: String, at: Double, snipId: String?) {
    val lib = ClearcastApp.lib
    val e = lib.episode(episodeId) ?: return GonePage(Words.of(R.string.snips_edit_title), nav)
    val p = lib.podcast(e.podcastId)
    val settings = ClearcastApp.settings.v
    val old = snipId?.let { id -> ClearcastApp.snips.all.value.firstOrNull { it.id == id } }
    fun around(a: app.clearcast.android.model.Analysis?): List<Line> {
        val from = minOf(at - 150, old?.start ?: at)
        return a?.transcript.orEmpty().filter { it.end > from && it.start < at + 25 }
    }
    // An old snip's episode may not be loaded: its file is read off the main thread, the header showing meanwhile (review 2.4).
    @android.annotation.SuppressLint("ProduceStateDoesNotAssignValue")
    val nearby by androidx.compose.runtime.produceState(lib.analysisIfLoaded(episodeId)?.let(::around)) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { around(lib.analysis(episodeId)) }
    }
    val lines: List<Line> = nearby ?: return Column(Modifier.fillMaxSize()) { Bar(Words.of(R.string.snips_edit_title), nav) }
    if (lines.isEmpty()) {
        Column(Modifier.fillMaxSize()) { Bar(Words.of(R.string.snips_edit_title), nav); Note(Words.of(R.string.snips_edit_no_transcript)) }
        return
    }
    val clean = Actions.isClean(e)
    fun shown(t: String) = if (clean) Profanity.censor(t, settings.muteGodsName) else t
    // The line playing at the press.
    val playing = lines.indexOfLast { it.start <= at }.coerceAtLeast(0)
    val guess = remember {
        if (old != null) {
            val a = lines.indexOfFirst { it.end > old.start + 0.1 }.coerceAtLeast(0)
            a..lines.indexOfLast { it.start < old.end - 0.1 }.coerceAtLeast(a)
        } else {
            var first = playing
            while (first > 0 && lines[playing].end - lines[first - 1].start <= 25) first--
            first..playing
        }
    }
    var range by remember { mutableStateOf(guess) }
    var touched by remember { mutableStateOf(old != null) }
    var asking by remember { mutableStateOf(old == null) }
    LaunchedEffect(Unit) {
        if (old != null) return@LaunchedEffect
        val picked = app.clearcast.android.edit.SnipWriter.pick(lines.map { it.text }, playing, p?.title ?: "", e.title)
        if (picked != null && !touched) range = picked
        asking = false
    }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = maxOf(0, guess.first - 2))

    fun tap(i: Int) {
        touched = true
        val (a, b) = range.first to range.last
        range = when {
            i < a -> i..b
            i > b -> a..i
            // Tapping an edge line drops it (when there's more than one).
            i == a && a < b -> (a + 1)..b
            i == b && a < b -> a..(b - 1)
            i == a -> range
            // Inside: trim the nearer end to this line.
            i - a <= b - i -> i..b
            else -> a..i
        }
    }

    // The audio pauses while you choose, so the lines hold still. Play previews the chosen lines from the first
    // and stops at the last; leaving puts you back where you pressed Snip, playing again if it was.
    val hub = ClearcastApp.player
    val loaded = remember { hub.ui.value.episodeId == episodeId }
    val resumeAt = remember { if (loaded) hub.player.currentPosition / 1000.0 else 0.0 }
    val wasPlaying = remember { loaded && hub.player.isPlaying }
    var previewing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (wasPlaying) hub.player.pause() }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            if (loaded) {
                hub.player.pause()
                hub.seek(resumeAt)
                if (wasPlaying) hub.resume()
            }
        }
    }
    LaunchedEffect(previewing, range) {
        if (!previewing) return@LaunchedEffect
        val stopAt = lines[range.last].end
        kotlinx.coroutines.delay(300)
        while (hub.player.isPlaying && hub.player.currentPosition / 1000.0 < stopAt) kotlinx.coroutines.delay(200)
        hub.player.pause()
        previewing = false
    }

    Column(Modifier.fillMaxSize()) {
        Bar(Words.of(R.string.snips_edit_title), nav)
        Note(when {
            asking -> Words.of(R.string.snips_edit_choosing)
            else -> Words.of(R.string.snips_edit_help)
        })
        Hairline()
        // The transcript's lines, read as running text: no scroll bar, as in the Transcript.
        PagedLazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, scrollBar = false) {
            itemsIndexed(lines) { i, l ->
                val chosen = i in range
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).clickable { tap(i) }) {
                    // A black bar beside the chosen lines, one unbroken run from first to last.
                    Box(Modifier.width(4.dp).fillMaxHeight().background(if (chosen) Color.Black else Color.White))
                    Column(Modifier.weight(1f).padding(start = 12.dp, end = 16.dp, top = 6.dp, bottom = 6.dp)) {
                        if (i == playing) TextMMD(Words.of(R.string.snips_edit_pressed) + " · " + Clock.format(l.start), style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(bottom = 2.dp))
                        TextMMD(shown(l.text), style = MaterialTheme.typography.bodyMedium,
                            color = if (chosen) Color.Black else Color(0xFF7A7A7A),
                            fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
        }
        Hairline()
        val start = lines[range.first].start
        val end = lines[range.last].end
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            if (loaded) Box(Modifier.size(48.dp).clickable {
                if (previewing) { hub.player.pause(); previewing = false }
                else { hub.seek(start); hub.resume(); previewing = true }
            }.semantics { contentDescription = if (previewing) Words.of(R.string.common_pause) else Words.of(R.string.snips_edit_play_chosen) },
                contentAlignment = androidx.compose.ui.Alignment.Center) { PlayPauseIcon(previewing, 24.dp) }
            TextMMD(Clock.format(start) + " · " + Words.of(R.string.snips_edit_length, Clock.format(end - start)), style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.weight(1f))
            ButtonMMD(onClick = {
                Actions.saveSnip(episodeId, start, end, lines.slice(range).joinToString(" ") { it.text }, old?.id)
                nav.back()
            }) { TextMMD(if (old != null) Words.of(R.string.common_save) else Words.of(R.string.snips_edit_save)) }
        }
    }
}
