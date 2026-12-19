package app.clearcast.android.ui

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi

import app.clearcast.android.model.mode
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.vector.path
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.clearcast.android.Actions
import app.clearcast.android.ClearcastApp
import app.clearcast.android.Nav
import app.clearcast.android.R
import app.clearcast.android.Words
import app.clearcast.android.model.Clock
import app.clearcast.android.model.Episode
import com.mudita.mmd.components.buttons.ButtonMMD
import com.mudita.mmd.components.buttons.OutlinedButtonMMD
import com.mudita.mmd.components.divider.HorizontalDividerMMD
import com.mudita.mmd.components.text.TextMMD
import com.mudita.mmd.components.top_app_bar.TopAppBarMMD
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.zIndex

/** Black row boundaries stay legible on E Ink. */
val LineGrey = Color.Black

/** A 1 dp black line between rows or sections. */
@Composable
fun Hairline(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(LineGrey))
}

/**
 * The header, as in Mudita's own apps (SMS, Notes, Phone): a bold title on the
 * left, plain icons on the right, and a thick rule underneath. (MMD's top bar
 * draws a thin line; the native apps don't.)
 */
@Composable
fun Bar(title: String, nav: Nav?, actions: @Composable () -> Unit = {}) =
    Header(title, nav?.let { n -> { n.back() } }, Words.of(R.string.common_back), actions)

/** [Bar] for a pane inside the player (chapters, transcript): the same header, with ← back to the player. */
@Composable
fun PaneHeader(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) =
    Header(title, onBack, Words.of(R.string.home_back_to_player), actions)

@Composable
private fun Header(title: String, onBack: (() -> Unit)?, backLabel: String, actions: @Composable () -> Unit) {
    // Above the list beside it (zIndex), so a row hanging past the list's top (the transcript's passage above the
    // page, a page's sliver) doesn't take the lower part of ← or an action for TalkBack. Nothing looks different.
    Row(Modifier.zIndex(1f).fillMaxWidth().height(Space.Header).padding(start = if (onBack != null) 0.dp else Space.Margin, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) BackSlot(backLabel, onBack, Modifier.fillMaxHeight())
        TextMMD(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, fontSize = 26.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Row(verticalAlignment = Alignment.CenterVertically) { actions() }
    }
    Box(Modifier.zIndex(1f).fillMaxWidth().height(Space.Rule).background(Color.Black))
}

/** The ← at the left edge, [Space.BackSlot] wide, so what follows starts where a header's title does. */
@Composable
fun BackSlot(label: String, onBack: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.width(Space.BackSlot)
        .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null,
            role = androidx.compose.ui.semantics.Role.Button, onClick = onBack)
        .semantics { contentDescription = label }, contentAlignment = Alignment.CenterStart) { BackArrow() }
}

/** MuditaOS's ←: a long, thin arrow (35 × 31 px, 3 px lines), 25 px from the edge. */
@Composable
private fun BackArrow() {
    androidx.compose.foundation.Canvas(Modifier.padding(start = 19.dp).size(width = 26.dp, height = 23.dp)) {
        val w = 2.25.dp.toPx()
        val mid = size.height / 2
        val cap = androidx.compose.ui.graphics.StrokeCap.Square
        drawLine(Color.Black, androidx.compose.ui.geometry.Offset(w / 2, mid), androidx.compose.ui.geometry.Offset(size.width, mid), w, cap)
        drawLine(Color.Black, androidx.compose.ui.geometry.Offset(w / 2, mid), androidx.compose.ui.geometry.Offset(mid, w / 2), w, cap)
        drawLine(Color.Black, androidx.compose.ui.geometry.Offset(w / 2, mid), androidx.compose.ui.geometry.Offset(mid, size.height - w / 2), w, cap)
    }
}

/** MuditaOS's thin ✕: 32 px, 3 px lines. */
@Composable
fun CloseX(modifier: Modifier = Modifier) {
    androidx.compose.foundation.Canvas(modifier.size(24.dp)) {
        val w = 2.25.dp.toPx()
        val a = w / 2
        val cap = androidx.compose.ui.graphics.StrokeCap.Square
        drawLine(Color.Black, androidx.compose.ui.geometry.Offset(a, a), androidx.compose.ui.geometry.Offset(size.width - a, size.height - a), w, cap)
        drawLine(Color.Black, androidx.compose.ui.geometry.Offset(size.width - a, a), androidx.compose.ui.geometry.Offset(a, size.height - a), w, cap)
    }
}

/**
 * Mudita's small outlined button, as SMS's Delete: 36 dp to the eye, 48 dp to a finger, faded when it can't be used.
 * [wide] fills the room it's given.
 */
@Composable
fun PillButton(label: String, modifier: Modifier = Modifier, enabled: Boolean = true, wide: Boolean = false, onClick: () -> Unit) {
    Box(modifier.height(48.dp).clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null,
        enabled = enabled, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Box((if (wide) Modifier.fillMaxWidth() else Modifier).height(36.dp).alpha(if (enabled) 1f else 0.3f)
            .border(2.25.dp, Color.Black, RoundedCornerShape(10.5.dp)).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
            TextMMD(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, fontSize = 20.sp, maxLines = 1)
        }
    }
}

/**
 * A header icon, pressed as in MuditaOS's own apps: nothing changes on screen while it's held, and the
 * tap acts as soon as the finger lifts.
 */
@Composable
fun PressIcon(description: String, onClick: () -> Unit, icon: @Composable () -> Unit) {
    Box(Modifier.size(48.dp)
        .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null,
            role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
        .semantics { contentDescription = description }, contentAlignment = Alignment.Center) { icon() }
}

/** The fine dotted line Mudita's lists use between rows (solid lines are for sections): black, 3 px on, 2 px off. */
@Composable
fun Dotted(modifier: Modifier = Modifier) {
    androidx.compose.foundation.Canvas(modifier.fillMaxWidth().height(1.dp)) {
        drawLine(Color.Black, androidx.compose.ui.geometry.Offset(0f, 0.5f), androidx.compose.ui.geometry.Offset(size.width, 0.5f),
            strokeWidth = 1f, pathEffect = dots)
    }
}

private val dots = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(3f, 2f))

/** A row's dotted divider: from under its text (after an icon column, if it has one) to just short of the scroll bar. */
@Composable
fun RowDivider(start: androidx.compose.ui.unit.Dp = Space.Margin) = Dotted(Modifier.rowFoot().padding(start = start, end = Space.DividerEnd))

/** Mudita's settings icon: three lines, each with a knob at a different place (not a gear). */
val SlidersIcon: androidx.compose.ui.graphics.vector.ImageVector by lazy {
    androidx.compose.ui.graphics.vector.ImageVector.Builder("Sliders", 24.dp, 24.dp, 24f, 24f).apply {
        for ((y, x) in listOf(6f to 15f, 12f to 9f, 18f to 14f)) {
            val r = 2.2f
            path(stroke = androidx.compose.ui.graphics.SolidColor(Color.Black), strokeLineWidth = 2f,
                strokeLineCap = androidx.compose.ui.graphics.StrokeCap.Round) {
                // The line, broken around its knob.
                moveTo(3f, y); lineTo(x - r, y)
                moveTo(x + r, y); lineTo(21f, y)
                // The knob.
                moveTo(x - r, y)
                arcToRelative(r, r, 0f, true, true, 2 * r, 0f)
                arcToRelative(r, r, 0f, true, true, -2 * r, 0f)
                close()
            }
        }
    }.build()
}

/** Mudita's "add" button: a white plus on a black rounded square, in a 48dp target. */
@Composable
fun AddSquare(label: String, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).semantics { contentDescription = label }
        .clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Box(Modifier.size(34.dp).background(Color.Black, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
            androidx.compose.foundation.Canvas(Modifier.size(18.dp)) {
                val w = 2.dp.toPx()
                drawLine(Color.White, androidx.compose.ui.geometry.Offset(size.width / 2, 0f), androidx.compose.ui.geometry.Offset(size.width / 2, size.height), w)
                drawLine(Color.White, androidx.compose.ui.geometry.Offset(0f, size.height / 2), androidx.compose.ui.geometry.Offset(size.width, size.height / 2), w)
            }
        }
    }
}

/**
 * The white space between one tab's name and the next: about what My Feed, New and Shows had between them centred in
 * thirds (76 and 85 px), so a set of those three looks as it did.
 */
private val TAB_GAP = 56.dp

/**
 * One rule for every set of tabs (the author, Nov 24: "make that margin act like a magnet. No matter what is there, it stays
 * locked to that side"): the first name starts at the margin, where the header's title and the rows' words start, and
 * each name after it follows one gap on ([TAB_GAP]; less only when three long names wouldn't fit). White space is left on
 * the right. Centred in thirds, a set's first name started wherever its length put it ("Downloads" 12 px in, "My Feed"
 * 26), so the left edge moved from set to set and with the order of the tabs.
 *
 * Each name keeps the room it takes in bold, chosen or not, so choosing a tab moves nothing. The underline is under the
 * word. A tab's touch area runs half a gap either side of its name.
 */
@Composable
fun Tabs(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    var page by remember { mutableIntStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(selected, labels) { page = selected.coerceAtLeast(0) / 3 }
    val last = (labels.size - 1).coerceAtLeast(0) / 3
    val currentSelect by rememberUpdatedState(onSelect)
    // Above the list (zIndex), like the header: a page's sliver row mustn't take the tabs' lower half for TalkBack.
    Row(Modifier.zIndex(1f).fillMaxWidth().pointerInput(last) {
        var distance = 0f
        detectHorizontalDragGestures(onDragStart = { distance = 0f }, onDragEnd = {
            if (distance < -32.dp.toPx()) page = (page + 1).coerceAtMost(last)
            else if (distance > 32.dp.toPx()) page = (page - 1).coerceAtLeast(0)
        }) { change, dx -> change.consume(); distance += dx }
    }) {
        val count = (labels.size - page * 3).coerceIn(0, 3)
        androidx.compose.ui.layout.Layout(modifier = Modifier.weight(1f).height(56.dp), content = {
            for (slot in 0 until count) {
                val i = page * 3 + slot
                Box(Modifier.semantics { this.selected = i == selected }
                    .clickable(role = androidx.compose.ui.semantics.Role.Tab) { currentSelect(i) }, contentAlignment = Alignment.Center) {
                    // As wide as the name in bold (drawn unseen, to hold the room), whichever weight shows.
                    Box(Modifier.width(androidx.compose.foundation.layout.IntrinsicSize.Max)) {
                        TextMMD(labels[i], style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false, fontWeight = FontWeight.Bold,
                            modifier = Modifier.alpha(0f).clearAndSetSemantics { })
                        Column(Modifier.fillMaxWidth()) {
                            TextMMD(labels[i], style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false,
                                fontWeight = if (i == selected) FontWeight.Bold else FontWeight.Normal)
                            Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(3.dp).background(if (i == selected) Color.Black else Color.White))
                        }
                    }
                }
            }
        }) { measurables, constraints ->
            val h = constraints.maxHeight
            val names = measurables.map { it.maxIntrinsicWidth(h) }
            val margin = Space.Margin.roundToPx()
            // Up to the ‹ › key, or to the right margin when there's none.
            val room = constraints.maxWidth - margin - (if (last > 0) 0 else margin)
            val gap = if (names.size < 2) TAB_GAP.roundToPx()
                else minOf(TAB_GAP.roundToPx(), (room - names.sum()) / (names.size - 1)).coerceAtLeast(8.dp.roundToPx())
            val tabs = measurables.mapIndexed { i, m -> m.measure(androidx.compose.ui.unit.Constraints.fixed(names[i] + gap, h)) }
            layout(constraints.maxWidth, h) {
                var x = margin
                tabs.forEachIndexed { i, t -> t.place(x - gap / 2, 0); x += names[i] + gap }
            }
        }
        if (last > 0) Box(Modifier.size(48.dp).semantics { contentDescription = if (page < last) Words.of(R.string.home_more_tabs) else Words.of(R.string.home_previous_tabs) }
            .clickable(role = androidx.compose.ui.semantics.Role.Button) { page = if (page < last) page + 1 else 0 }, contentAlignment = Alignment.Center) {
            TextMMD(if (page < last) "›" else "‹", style = MaterialTheme.typography.headlineSmall)
        }
    }
    // No line under the tabs: the header's rule above and the chosen tab's underline are enough.
}

/**
 * A page whose show or episode is gone (deleted, or opened from an old notification): the header with ← and one line,
 * not a blank screen with no way back but the phone's own Back (review 2.5). It isn't closed by itself: an episode still
 * being read from the archive at start-up comes in a moment later, and the page fills in.
 */
@Composable
fun GonePage(title: String, nav: app.clearcast.android.Nav) {
    androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
        Bar(title, nav)
        Note(Words.of(R.string.home_gone))
    }
}

@Composable
fun SectionTitle(text: String) {
    TextMMD(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = Space.Margin, end = Space.Margin, top = Space.Section, bottom = 6.dp))
}

@Composable
fun Note(text: String, modifier: Modifier = Modifier) {
    TextMMD(text, style = MaterialTheme.typography.bodySmall, modifier = modifier.padding(horizontal = Space.Margin, vertical = 6.dp))
}

fun shortDate(ms: Long): String {
    val days = ((System.currentTimeMillis() - ms) / 86_400_000).toInt()
    return when {
        days <= 0 -> Words.of(R.string.home_today)
        days == 1 -> Words.of(R.string.home_yesterday)
        days < 7 -> SimpleDateFormat("EEEE", Locale.getDefault()).format(Date(ms))
        else -> SimpleDateFormat(datePattern("MMMd", "MMM d"), Locale.getDefault()).format(Date(ms))
    }
}

/** [shortDate], with the year once it's nearly a year old: whether a show is still going matters before adding it. */
fun longDate(ms: Long): String =
    if (System.currentTimeMillis() - ms < 300L * 86_400_000) shortDate(ms)
    else SimpleDateFormat(datePattern("yMMMd", "MMM d, yyyy"), Locale.getDefault()).format(Date(ms))

/**
 * A date's pattern in the phone's language, from Android's own for [skeleton] ("MMMd": "d MMM" in Polish, "d. MMM" in
 * German), worked out once per language: rows ask while they're drawn. English keeps [english], exactly as it was
 * ("Nov 5", "Nov 5, 2025"), and so does a test with no Android to ask.
 */
private fun datePattern(skeleton: String, english: String): String {
    val locale = Locale.getDefault()
    if (locale.language == "en") return english
    return datePatterns.getOrPut("$locale $skeleton") {
        runCatching { android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton) }.getOrNull() ?: english
    }
}

private val datePatterns = java.util.concurrent.ConcurrentHashMap<String, String>()

/** An edit waiting to try again: until Gemini's free daily allowance resets, or a quiet retry in a few minutes. */
private fun waitingText(s: app.clearcast.android.model.EditState) =
    if (s.message == app.clearcast.android.edit.Gemini.DAILY_LIMIT) Words.of(R.string.home_wait_daily_limit) else Words.of(R.string.home_trying_again_soon)

/** "6 cuts · 12 chapters · 1 h 10 min", or what the editor is doing. */
/** [withSaved] false where the time saved is shown on its own (the episode page's tally). */
fun status(e: Episode, withSaved: Boolean = true): String {
    val s = e.state
    val length = (if (e.isInProgress) e.remaining else e.duration)?.let { if (e.isInProgress) Words.of(R.string.home_time_left, Clock.minutes(it)) else Clock.minutes(it) }
    return when (s.kind) {
        "queued" -> if ((e.retryAt ?: 0) > System.currentTimeMillis()) waitingText(s)
        else if (app.clearcast.android.edit.WorkService.heldForWifi(e)) Words.of(R.string.home_waiting_wifi) else {
            val i = app.clearcast.android.edit.WorkService.queue(ClearcastApp.lib).indexOfFirst { it.id == e.id }
            if (i <= 0) Words.of(R.string.home_waiting_next) else Words.of(R.string.home_waiting_in_line, ordinal(i + 1))
        }
        // s.step is an English id (brief() below tells the steps apart by it); s.stepText is its words in the phone's language.
        "running" -> listOfNotNull(
            if (s.progress >= 0) Words.of(R.string.home_step_percent, s.stepText, (s.progress * 100).toInt()) else s.stepText,
            if (s.eta > 0) Words.of(R.string.home_about_left, Clock.minutes(maxOf(60.0, s.eta))) else null,
        ).joinToString(" · ")
        "done" -> listOfNotNull(
            if (withSaved) savedText(e) else null,
            if (s.cuts > 0) Words.many(R.plurals.home_cuts_count, s.cuts, Words.number(s.cuts))
            else when (app.clearcast.android.edit.WorkService.modeNow(e)) { "asIs" -> Words.of(R.string.home_mode_as_is); "chapters", "transcript" -> null; else -> Words.of(R.string.home_no_cuts) },
            if (s.chapters > 0) Words.many(R.plurals.home_chapters_count, s.chapters, Words.number(s.chapters)) else null, length,
        ).joinToString(" · ")
        // As the edit saved it.
        "failed" -> s.messageText
        else -> listOfNotNull(length, if (e.isDownloaded) Words.of(R.string.home_downloaded) else null).joinToString(" · ")
    }
}

/**
 * A show's name, shortened for lists: "The Diary Of A CEO with Steven
 * Bartlett" → "Diary Of A CEO", "MacBreak Weekly (Audio)" → "MacBreak Weekly".
 */
fun shortShowName(title: String): String = shortNames.getOrPut(title) {
    var t = title.trim()
    t = t.replace(bracketsAtEnd, "")
    t = t.replace(hostedBy, "")
    t = t.replace(afterDash, "")
    t = t.removePrefix("The ")
    t.ifBlank { title }
}

// Every row asks for its show's short name each time it's drawn, and a Regex is slow to make.
private val shortNames = java.util.concurrent.ConcurrentHashMap<String, String>()
private val bracketsAtEnd = Regex("\\s*[(\\[][^)\\]]*[)\\]]\\s*$")
private val hostedBy = Regex("(?i)\\s+(with|w/|hosted by|featuring)\\s+.*$")
private val afterDash = Regex("\\s+[|–—-]\\s+.*$")

/**
 * The one short status for lists: what's happening to the episode, else how
 * long it is. The full detail (cuts, chapters, time saved) is on its page.
 */
fun brief(e: Episode): String {
    val s = e.state
    val mode = app.clearcast.android.edit.WorkService.modeNow(e)
    return when (s.kind) {
        "queued" -> if ((e.retryAt ?: 0) > System.currentTimeMillis()) waitingText(s)
        else if (app.clearcast.android.edit.WorkService.heldForWifi(e)) Words.of(R.string.home_waiting_wifi) else {
            val i = app.clearcast.android.edit.WorkService.queue(ClearcastApp.lib).indexOfFirst { it.id == e.id }
            if (i <= 0) Words.of(R.string.home_up_next) else Words.of(R.string.home_in_line, ordinal(i + 1))
        }
        "running" -> {
            // One rising percentage for the whole edit, rather than one per step.
            val p = s.progress.coerceIn(0.0, 1.0)
            val overall = when {
                s.step.startsWith("Downloading") -> return Words.of(R.string.home_downloading_percent, (p * 100).toInt())
                s.step.startsWith("Preparing") || s.step.startsWith("Transcribing on") -> 0.05 + p * 0.65
                s.step.startsWith("Transcribing with") || s.step.startsWith("Waiting") -> 0.7 + p * 0.15
                s.step.startsWith("Editing") -> 0.9
                else -> 0.03
            }
            Words.of(when (mode) {
                "asIs" -> R.string.home_getting_percent; "chapters" -> R.string.home_adding_chapters_percent
                "transcript" -> R.string.home_transcribing_percent; else -> R.string.home_editing_percent
            }, (overall * 100).toInt())
        }
        "failed" -> Words.of(R.string.home_couldnt_finish)
        else -> (if (e.isInProgress) e.remaining?.let { Words.of(R.string.home_time_left, Clock.minutes(it)) } else e.duration?.let { Clock.minutes(it) }) ?: ""
    }
}

/** "Saves 8 min" for an edited episode. Older edits compute it once from their cuts. */
fun savedText(e: Episode): String? {
    var saved = e.state.savedSeconds
    if (saved <= 0 && e.state.isDone) {
        val rules = ClearcastApp.lib.podcast(e.podcastId)?.rules
        // Only if it's in memory: this runs while drawing, and reading an edit from disk would hold up the tap.
        val a = ClearcastApp.lib.analysisIfLoaded(e.id)
        if (rules != null && a != null) saved = a.segments.filter { it.isSkipped(rules) }.sumOf { it.duration }
    }
    return when {
        saved >= 60 -> Words.of(R.string.home_saves, Clock.minutes(saved))
        saved > 0 -> Words.many(R.plurals.home_saves_seconds, saved.toInt(), Words.number(saved.toInt()))
        else -> null
    }
}

/** "3rd": a place in a line. The forms are chosen the English way; a language with one form gives the same in all four. */
fun ordinal(n: Int) = Words.of(when {
    n % 100 in 11..13 -> R.string.home_ordinal_th
    n % 10 == 1 -> R.string.home_ordinal_st
    n % 10 == 2 -> R.string.home_ordinal_nd
    n % 10 == 3 -> R.string.home_ordinal_rd
    else -> R.string.home_ordinal_th
}, n)

/** The one feed row whose swipe buttons are showing (only one at a time, as in Overcast). */
object RowSwipe {
    var openId by mutableStateOf<String?>(null)
}

/**
 * A list row you can swipe left on, like Overcast but suited to E Ink:
 * nothing slides. A short swipe snaps open [buttons]; a long one turns the
 * row black ("Release to delete") and calls [onDelete] when you let go.
 * Callers offer Undo for every delete.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SwipeRow(
    key: String,
    enabled: Boolean,
    title: String,
    onDelete: () -> Unit,
    onClick: () -> Unit,
    buttons: @Composable () -> Unit,
    trailing: @Composable () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onTouch: (() -> Unit)? = null,
    dividerStart: androidx.compose.ui.unit.Dp = Space.Margin,
    content: @Composable RowScope.() -> Unit,
) {
    val open = enabled && RowSwipe.openId == key
    // 0 = resting, 1 = far enough to show the buttons, 2 = far enough to delete on release.
    var phase by remember(key) { mutableIntStateOf(0) }
    val reveal = with(LocalDensity.current) { 48.dp.toPx() }
    val delete by rememberUpdatedState(onDelete)
    val gestures = if (!enabled) Modifier else Modifier.pointerInput(key) {
        var total = 0f
        detectHorizontalDragGestures(
            onDragStart = { total = 0f },
            onDragEnd = {
                when {
                    phase == 2 -> { RowSwipe.openId = null; delete() }
                    total < -reveal -> RowSwipe.openId = key
                    total > reveal / 2 && RowSwipe.openId == key -> RowSwipe.openId = null
                }
                phase = 0
            },
            onDragCancel = { phase = 0 },
        ) { change, dx ->
            change.consume()
            total += dx
            // Redraw only when the step changes: two refreshes at most on E Ink.
            val next = when {
                total < -size.width * 0.6f -> 2
                total < -reveal -> 1
                else -> 0
            }
            if (next != phase) phase = next
        }
    }

    // The finger lands a tenth of a second or so before it lifts, and the tap only counts when it lifts: time to get ready.
    val touch by rememberUpdatedState(onTouch)
    val touched = if (onTouch == null) Modifier else Modifier.pointerInput(Unit) {
        awaitEachGesture { awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial); touch?.invoke() }
    }
    // The gesture sits on this box, which stays put while the row inside changes.
    Box(Modifier.fillMaxWidth().then(touched).then(gestures)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = Space.Row).combinedClickable(
                onLongClick = onLongClick?.let { l -> { RowSwipe.openId = null; l() } },
                onClick = { if (open || RowSwipe.openId != null) RowSwipe.openId = null else onClick() },
            ).padding(start = Space.Margin, end = Space.Margin, top = Space.RowPad, bottom = Space.RowPad),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            content()
            Spacer(Modifier.width(10.dp))
            trailing()
        }
        // Both sit over the row, which keeps its size and wrapping, so the rows below don't move during a swipe.
        if (phase == 2) Row(Modifier.matchParentSize().background(Color.Black).padding(horizontal = Space.Margin), verticalAlignment = Alignment.CenterVertically) {
            TextMMD(title, color = Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            TextMMD(Words.of(R.string.home_release_to_delete), color = Color.White, style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 12.dp))
        } else if (open || phase == 1) Row(Modifier.align(Alignment.CenterEnd).background(Color.White).padding(start = 10.dp, end = Space.DividerEnd),
            verticalAlignment = Alignment.CenterVertically) { buttons() }
    }
    RowDivider(dividerStart)
}

/**
 * An episode in a list, in two lines: the title, then the show (or date) and
 * one short status; a thin line shows how far you've listened. [swipe] adds
 * swipe-left Played and Delete; [detail] replaces the status (e.g. a size).
 */
@Composable
fun EpisodeRow(e: Episode, nav: Nav, showPodcast: Boolean, swipe: Boolean = false, note: String? = null, picking: Picking? = null, showDay: Boolean = false,
               art: Boolean = false) {
    val podcast = ClearcastApp.lib.podcast(e.podcastId)
    val pickingNow = picking?.on == true
    SwipeRow(
        key = e.id, enabled = swipe && !pickingNow, title = e.title,
        onDelete = { Actions.deleteFromFeed(e) },
        // While picking, a tap picks; press and hold starts picking with this row.
        onClick = { if (pickingNow) picking!!.toggle(e.id) else nav.open(app.clearcast.android.Screen.Episode(e.id)) },
        onLongClick = picking?.let { p -> { if (!p.on) p.start(e.id) } },
        // Its page and the player both need the edit, a transcript that takes a while to read.
        onTouch = { ClearcastApp.lib.warmAnalysis(e.id) },
        buttons = {
            SwipeButton(Words.of(R.string.home_played), filled = false, icon = Icons.Default.Check) { RowSwipe.openId = null; Actions.markPlayedFromFeed(e) }
            Spacer(Modifier.width(6.dp))
            SwipeButton(Words.of(R.string.common_delete), filled = true, icon = Icons.Default.Delete) { RowSwipe.openId = null; Actions.deleteFromFeed(e) }
        },
        // The mark takes the row button's place, the same size, so the text stays put and doesn't wrap differently.
        trailing = {
            if (pickingNow) Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { PickMark(e.id in picking!!.picked) }
            else RowAction(e, nav)
        },
        // With its picture beside it, the dotted line starts under the words, as in Mudita's rows with an icon.
        dividerStart = if (art) Space.RowArtText else Space.Margin,
    ) {
        // The episode's own picture, or its show's (Settings › Look). It's there before the words, so nothing moves.
        if (art) {
            Artwork(e.artworkUrl ?: podcast?.artworkUrl, Modifier.size(Space.RowArt), corner = 6.dp, maxPx = ROW_ART_PX)
            Spacer(Modifier.width(Space.RowArtText - Space.Margin - Space.RowArt))
        }
        Column(Modifier.weight(1f)) {
            TextMMD(e.title, style = MaterialTheme.typography.titleSmall, fontWeight = if (e.played) FontWeight.Normal else FontWeight.Bold,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            val first = if (showPodcast) podcast?.let { shortShowName(it.title) } else shortDate(e.pubDate)
            // The New tab adds the day it came out after the show: "Huberman Lab · Today · 39 min".
            val day = if (showDay && showPodcast) shortDate(e.pubDate) else null
            TextMMD(withExplicit(listOfNotNull(first, day, (note ?: brief(e)).ifBlank { null }).joinToString(" · "), e.explicit),
                style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp), inlineContent = ExplicitMark)
            val d = e.duration
            if (e.isInProgress && !e.state.isBusy && d != null && d > 0) {
                val frac = (e.position / d).toFloat().coerceIn(0f, 1f)
                Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(3.dp)) {
                    Box(Modifier.fillMaxWidth().height(1.dp).align(Alignment.CenterStart).background(LineGrey))
                    Box(Modifier.fillMaxWidth(frac).fillMaxSize().background(Color.Black))
                }
            }
        }
    }
}

/**
 * The mark for explicit that Apple Podcasts and Spotify use, an E in a small square, in black and white: a filled square
 * with a white E, so it's pure black and white on E Ink. It sits in a line of text ([withExplicit]) and is read out as
 * "Explicit".
 */
val ExplicitMark = mapOf(EXPLICIT to androidx.compose.foundation.text.InlineTextContent(
    androidx.compose.ui.text.Placeholder(1.1.em, 1.em, androidx.compose.ui.text.PlaceholderVerticalAlign.TextCenter),
) {
    Box(Modifier.fillMaxSize().background(Color.Black, RoundedCornerShape(2.dp)), contentAlignment = Alignment.Center) {
        TextMMD("E", color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
    }
})

private const val EXPLICIT = "explicit"

/** [text], with the explicit mark ([ExplicitMark]) before it when [explicit]. Draw it with `inlineContent = ExplicitMark`. */
fun withExplicit(text: String, explicit: Boolean) = androidx.compose.ui.text.buildAnnotatedString {
    if (explicit) {
        appendInlineContent(EXPLICIT, Words.of(R.string.home_explicit))
        if (text.isNotEmpty()) append("  ")
    }
    append(text)
}

/** A row's picture in pixels, for the cache: 56 dp on the Kompakt is 75 px. */
const val ROW_ART_PX = 96

/** A small section label in a list, e.g. "NEW". */
@Composable
fun ListLabel(text: String) {
    TextMMD(text, style = MaterialTheme.typography.labelMedium,
        modifier = Modifier.padding(start = Space.Margin, end = Space.Margin, top = 14.dp, bottom = 2.dp))
}

/**
 * The start of a group in a list: white space above (none for the first
 * group, which sits under the tabs) and a small bold label. No extra lines.
 */
@Composable
fun SectionBreak(label: String, first: Boolean) {
    TextMMD(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = Space.Margin, end = Space.Margin, top = if (first) 12.dp else 36.dp, bottom = 2.dp))
}

/** "48 MB" or "1.2 GB". */
fun sizeText(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> String.format(java.util.Locale.getDefault(), "%.1f GB", bytes / 1e9)
    else -> "${maxOf(1, Math.round(bytes / 1e6))} MB"
}

/** Overcast's round swipe buttons, in black lines: outlined, or filled for Delete. */
@Composable
fun SwipeButton(label: String, filled: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Column(Modifier.width(60.dp).clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(44.dp).then(if (filled) Modifier.background(Color.Black, CircleShape) else Modifier.border(1.5.dp, Color.Black, CircleShape)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = label, tint = if (filled) Color.White else Color.Black)
        }
        TextMMD(label, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 2.dp))
    }
}

/** The row's round button: play or pause, stop an edit, get (as is) or edit. */
@Composable
fun RowAction(e: Episode, nav: Nav) {
    val ui by ClearcastApp.player.loaded.collectAsState()
    val current = ui.episodeId == e.id
    val mode = app.clearcast.android.edit.WorkService.modeNow(e)
    // Transcript only cuts nothing, so there's nothing to wait for: it plays at once, from the web until it's downloaded,
    // and its transcript is made behind it (Actions.play), filling in by itself, muted words and all.
    val transcriptOnly = mode == "transcript"
    when {
        e.state.isBusy && !transcriptOnly -> RoundButton(Words.of(R.string.home_row_stop), { Actions.stopEditing(e) }) { StopIcon() }
        current && ui.playing -> RoundButton(Words.of(R.string.common_pause), { ClearcastApp.player.toggle() }) { PlayPauseIcon(true, 18.dp) }
        // Play only what's on the phone: a deleted episode shows Edit (or Get) again, even if it was played.
        transcriptOnly || current || (e.isDownloaded && (e.state.isDone || e.played || !e.editRequested)) ->
            // Playing opens the player, as in Overcast.
            RoundButton(Words.of(R.string.common_play), {
                if (current) ClearcastApp.player.toggle() else Actions.play(e)
                if (e.isDownloaded || transcriptOnly) nav.open(app.clearcast.android.Screen.Playing)
            }) { PlayPauseIcon(false, 18.dp) }
        // Shows played as is are only downloaded: get rather than edit.
        mode == "asIs" -> RoundButton(Words.of(R.string.home_row_get), { Actions.requestEdit(e) }) { DownloadIcon() }
        mode == "chapters" -> RoundButton(Words.of(R.string.home_row_add_chapters), { Actions.requestEdit(e) }) { ChapterListIcon(20.dp) }
        else -> RoundButton(Words.of(R.string.home_row_edit), { Actions.requestEdit(e) }) { ScissorsIcon() }
    }
}

/** A 36 dp outlined circle with an icon, in a 44 dp touch target. */
@Composable
fun RoundButton(label: String, onClick: () -> Unit, icon: @Composable () -> Unit) {
    Box(Modifier.size(44.dp).clickable(onClick = onClick).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(36.dp).border(1.5.dp, Color.Black, CircleShape), contentAlignment = Alignment.Center) { icon() }
    }
}

/**
 * Mudita's radio circle, measured from its System Language list on the Kompakt: 35 px across (26 dp), a 3 px ring and a
 * 19 px dot. MMD's RadioButtonMMD is smaller (about 26 px), so it looked off beside Mudita's own lists (1.0.29).
 * Only a picture: the row it's in is the control a screen reader announces.
 */
@Composable
fun RadioCircle(selected: Boolean, modifier: Modifier = Modifier) {
    androidx.compose.foundation.Canvas(modifier.size(26.dp)) {
        val ring = 2.25.dp.toPx()
        drawCircle(Color.Black, radius = (size.minDimension - ring) / 2, style = androidx.compose.ui.graphics.drawscope.Stroke(ring))
        if (selected) drawCircle(Color.Black, radius = 7.dp.toPx())
    }
}

@Composable
fun SwitchRow(label: String, detail: String? = null, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    // Faded and still when it doesn't apply (another switch is off), so it can't look like it's doing something.
    // The whole row is the switch, so a screen reader says its name, detail and state as one ("Smart Speed, Shorter
    // silences, switch, on"); the switch only shows it.
    Row(Modifier.fillMaxWidth().heightIn(min = Space.Row).alpha(if (enabled) 1f else 0.3f)
        .toggleable(value = checked, enabled = enabled,
            role = Role.Switch) { onChange(it) }
        .padding(horizontal = Space.Margin, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            // The size of Settings' own rows and Mudita's lists (App Layout's switches), not a size smaller (1.0.29).
            TextMMD(label, style = MaterialTheme.typography.titleMedium)
            if (detail != null) TextMMD(detail, style = MaterialTheme.typography.labelMedium)
        }
        com.mudita.mmd.components.switcher.SwitchMMD(checked = checked, onCheckedChange = null)
    }
}

/**
 * In place of chapters or a transcript that aren't there yet. While the episode
 * is being processed: what's happening now (keep listening; they fill in by
 * themselves when it's done). Otherwise why they're missing, with a way to
 * start or retry.
 */
@Composable
fun ProcessingNote(e: app.clearcast.android.model.Episode, chapters: Boolean, modifier: Modifier = Modifier) {
    val st = e.state
    val mode = app.clearcast.android.edit.WorkService.modeNow(e)
    Column(modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        when {
            st.isBusy -> {
                TextMMD(Words.of(R.string.home_processing), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                val step = when {
                    st.kind == "running" && st.progress in 0.0..0.999 -> Words.of(R.string.home_step_dot_percent, st.stepText, (st.progress * 100).toInt())
                    st.kind == "running" && st.step.isNotEmpty() -> st.stepText
                    !e.isDownloaded -> Words.of(R.string.home_downloading)
                    else -> Words.of(R.string.home_waiting_to_start)
                }
                TextMMD(step, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
                TextMMD(Words.of(if (chapters) R.string.home_processing_chapters else R.string.home_processing_transcript), style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center, modifier = Modifier.padding(top = 10.dp))
            }
            st.kind == "failed" -> {
                TextMMD(Words.of(R.string.home_couldnt_process), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                if (st.message.isNotEmpty()) TextMMD(st.messageText, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
                OutlinedButtonMMD(onClick = { app.clearcast.android.Actions.requestEdit(e) }, modifier = Modifier.padding(top = 12.dp)) { TextMMD(Words.of(R.string.common_try_again)) }
            }
            // Finished before its show went Transcript only: there's still a transcript to get.
            mode == "asIs" || (st.isDone && (chapters || mode != "transcript")) ->
                TextMMD(Words.of(if (chapters) R.string.home_no_chapters else R.string.home_no_transcript),
                    style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            else -> {
                TextMMD(Words.of(R.string.home_not_processed), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                TextMMD(Words.of(if (chapters) R.string.home_not_processed_chapters else R.string.home_not_processed_transcript), style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
                OutlinedButtonMMD(onClick = { app.clearcast.android.Actions.requestEdit(e) }, modifier = Modifier.padding(top = 12.dp)) { TextMMD(Words.of(R.string.home_process_episode)) }
            }
        }
    }
}


/**
 * An outlined rounded square holding one glyph, like a Calculator key: unchanged while pressed, faded when
 * it can't be used. A 48 dp target around a 36 dp key.
 */
@Composable
fun SquareKey(description: String, enabled: Boolean = true, onClick: () -> Unit, glyph: @Composable () -> Unit) {
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp)
    Box(Modifier.size(48.dp).alpha(if (enabled) 1f else 0.3f)
        .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null,
            enabled = enabled, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
        .semantics { contentDescription = description; if (!enabled) disabled() },
        contentAlignment = Alignment.Center) {
        Box(Modifier.size(36.dp).clip(shape).border(2.dp, Color.Black, shape), contentAlignment = Alignment.Center) { glyph() }
    }
}

/** A small solid triangle, pointing up or down. */
@Composable
fun Triangle(up: Boolean) {
    androidx.compose.foundation.Canvas(Modifier.size(width = 16.dp, height = 10.dp)) {
        val p = androidx.compose.ui.graphics.Path().apply {
            if (up) { moveTo(size.width / 2, 0f); lineTo(size.width, size.height); lineTo(0f, size.height) }
            else { moveTo(0f, 0f); lineTo(size.width, 0f); lineTo(size.width / 2, size.height) }
            close()
        }
        drawPath(p, Color.Black)
    }
}
