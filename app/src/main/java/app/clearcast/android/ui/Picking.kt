package app.clearcast.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.clearcast.android.R
import app.clearcast.android.Words
import com.mudita.mmd.components.buttons.ButtonMMD
import com.mudita.mmd.components.text.TextMMD

/**
 * Picking several episodes at once (press and hold a row to start), laid out like Edit in Mudita's SMS app: which are
 * picked, and whether the Delete sheet is up. Rows then show a check and a tap picks them; the list's swipes are off
 * meanwhile. Nothing in the list moves: the header, each row's button and the mini player are swapped for parts the
 * same size.
 */
class Picking {
    var on by mutableStateOf(false)
        private set
    var picked by mutableStateOf(setOf<String>())
        private set
    var asking by mutableStateOf(false)

    fun start(first: String? = null) { on = true; picked = setOfNotNull(first); anyOn = true }
    fun stop() { on = false; picked = emptySet(); asking = false; anyOn = false }
    fun toggle(id: String) { picked = if (id in picked) picked - id else picked + id }
    fun pickAll(ids: List<String>) { picked = if (ids.isNotEmpty() && picked.containsAll(ids)) emptySet() else ids.toSet() }

    companion object {
        /** Something's being picked, so the bottom row has the mini player's place. Set with [on], for one draw. */
        var anyOn by mutableStateOf(false)
            private set
    }
}

@Composable
fun rememberPicking(): Picking {
    val p = remember { Picking() }
    DisposableEffect(p) { onDispose { p.stop() } }
    return p
}

/** The screen's header while picking, exactly as tall: the ✕, Edit, and [action] with a count once something's picked. */
@Composable
fun PickHeader(p: Picking, action: String = Words.of(R.string.common_delete), onAction: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(Space.Header).padding(end = Space.Margin), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(Space.BackSlot).fillMaxHeight()
            .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button) { p.stop() }
            .semantics { contentDescription = Words.of(R.string.common_done) }, contentAlignment = Alignment.CenterStart) { CloseX(Modifier.padding(start = 18.dp)) }
        TextMMD(Words.of(R.string.home_pick_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontSize = 26.sp, modifier = Modifier.weight(1f))
        if (p.picked.isNotEmpty()) PillButton(Words.of(R.string.home_pick_action_count, action, Words.number(p.picked.size)), onClick = onAction)
    }
    Box(Modifier.fillMaxWidth().height(Space.Rule).background(Color.Black))
}

/** The row under the list while picking, in the mini player's place and at its height, so the list keeps its size. */
@Composable
fun PickActions(p: Picking, all: List<String>, onPlayed: (Set<String>) -> Unit, onPlaylist: ((Set<String>) -> Unit)? = null, playedLabel: String = Words.of(R.string.home_played)) {
    val some = p.picked.isNotEmpty()
    Box(Modifier.fillMaxWidth().bottomSlot().background(Color.White)) {
        Box(Modifier.fillMaxWidth().height(Space.SheetRule).background(Color.Black))
        Row(Modifier.fillMaxWidth().align(Alignment.Center).padding(start = Space.Sheet, end = Space.Sheet, top = Space.SheetRule),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(if (all.isNotEmpty() && p.picked.containsAll(all)) Words.of(R.string.home_pick_none) else Words.of(R.string.home_pick_all), Modifier.weight(1f), enabled = all.isNotEmpty(), wide = true) { p.pickAll(all) }
            PillButton(playedLabel, Modifier.weight(1f), enabled = some, wide = true) { onPlayed(p.picked); p.stop() }
            if (onPlaylist != null) PillButton(Words.of(R.string.home_pick_playlist), Modifier.weight(1f), enabled = some, wide = true) { onPlaylist(p.picked); p.stop() }
        }
    }
}

/**
 * Mudita's sheet for a delete: what's about to happen, and Delete. The ✕ or the phone's back key returns to the list
 * with the picks kept (Mudita also has a Back button, which does the same). It sits over the list, which stays where it
 * is; taps there do nothing while it's up.
 */
@Composable
fun BoxScope.PickSheet(p: Picking, onDelete: (Set<String>) -> Unit) {
    if (!p.asking) return
    val n = p.picked.size
    BackHandler { p.asking = false }
    Box(Modifier.matchParentSize().clickable(remember { MutableInteractionSource() }, indication = null) {})
    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.White)) {
        Box(Modifier.fillMaxWidth().height(Space.SheetRule).background(Color.Black))
        Row(Modifier.padding(start = Space.Sheet, end = 6.dp, top = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            TextMMD(deleteQuestion(n), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontSize = 24.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            PressIcon(Words.of(R.string.common_close), { p.asking = false }) { CloseX() }
        }
        TextMMD(Words.many(R.plurals.home_delete_sheet_detail, n),
            fontSize = Space.BannerText, modifier = Modifier.padding(start = Space.Sheet, end = Space.Sheet, top = 4.dp, bottom = 24.dp))
        ButtonMMD(onClick = { onDelete(p.picked); p.stop() }, modifier = Modifier.fillMaxWidth().padding(start = Space.Sheet, end = Space.Sheet, bottom = 12.dp).height(56.dp)) {
            TextMMD(Words.of(R.string.common_delete), fontWeight = FontWeight.Bold, fontSize = 22.sp)
        }
    }
}

/** A row's check while picking: Mudita's square, empty, or black with a white tick. */
@Composable
fun PickMark(picked: Boolean, size: Dp = 20.dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension
        val w = 2.25.dp.toPx()
        val corner = CornerRadius(3.dp.toPx())
        if (picked) {
            drawRoundRect(Color.Black, cornerRadius = corner)
            drawLine(Color.White, Offset(s * 0.25f, s * 0.52f), Offset(s * 0.43f, s * 0.70f), w, StrokeCap.Round)
            drawLine(Color.White, Offset(s * 0.43f, s * 0.70f), Offset(s * 0.75f, s * 0.31f), w, StrokeCap.Round)
        } else {
            drawRoundRect(Color.Black, topLeft = Offset(w / 2, w / 2), size = Size(s - w, s - w), cornerRadius = corner, style = Stroke(w))
        }
    }
}
