package app.clearcast.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import app.clearcast.android.R
import app.clearcast.android.Words
import com.mudita.mmd.components.text.TextMMD
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * A short confirmation after a tap. With ripples off on E Ink there's no
 * visible press, so every action answers with a banner that stays a few
 * seconds (one refresh to show it, one to clear it).
 */
object Feedback {
    internal val state = MutableStateFlow<FeedbackQueue.Entry?>(null)
    private val queue = FeedbackQueue()
    private val scope = CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main)
    private var clear: Job? = null
    private var timedId: Long? = null
    /** How much of an episode list the banner is covering, in px. A page turn starts at the first row it hides. Plain: nothing draws from it. */
    var covering = 0
    /** The mini player's height, in px, for what takes its place. Plain: it's read while laying out. */
    var slot = 0

    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    /** On the main thread, where the queue lives: background work (a refresh) called it from its own (review 2.5). */
    private fun onMain(block: () -> Unit) {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) block() else main.post(block)
    }

    fun show(text: String, seconds: Long = 5, actionLabel: String? = null,
             onExpire: (() -> Unit)? = null, onAction: (() -> Unit)? = null) = onMain {
        // A callback that throws is noted, not allowed to take the app or the banners with it (review 2.5).
        fun guarded(f: (() -> Unit)?) = f?.let { { runCatching(it).onFailure { e -> app.clearcast.android.model.Problems.note("Banner action", e) }; Unit } }
        queue.show(text, seconds, actionLabel, guarded(onAction), guarded(onExpire))
        publish()
    }

    private fun publish() {
        val active = queue.active
        state.value = active
        // An unrelated notice must neither replace Undo nor restart its clock.
        if (timedId == active?.id) return
        clear?.cancel()
        timedId = active?.id
        clear = active?.let { entry -> scope.launch {
            delay(entry.seconds * 1000)
            queue.expire(entry.id)
            publish()
        } }
    }
    fun dismiss() = onMain { queue.dismissNotice(); publish() }
    fun runAction() = onMain { queue.runAction(); publish() }
    fun finishActions() = onMain { queue.finishActions(); publish() }

}

/**
 * Mudita's banner: white, with a line along the top. On the right it has one control: the action if there is one
 * (Undo), or the ✕. It's the mini player's height, and always sits above it, so the mini player stays in reach.
 */
@Composable
fun FeedbackBar() {
    val entry by Feedback.state.collectAsState()
    val current = entry ?: return
    // The whole banner takes the tap, or one on its text would reach the row under it.
    Box(Modifier.fillMaxWidth().bottomSlot().background(Color.White)
        .clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = Words.of(R.string.home_dismiss)) { Feedback.dismiss() }) {
        Box(Modifier.fillMaxWidth().height(Space.SheetRule).background(Color.Black))
        Row(Modifier.fillMaxWidth().align(Alignment.CenterStart).padding(top = Space.SheetRule), verticalAlignment = Alignment.CenterVertically) {
            TextMMD(bannerText(current.text), fontSize = Space.BannerText,
                modifier = Modifier.weight(1f).padding(start = Space.Sheet, end = 8.dp, top = 8.dp, bottom = 8.dp))
            val label = current.actionLabel
            if (label != null) PillButton(label, Modifier.padding(end = Space.Margin)) { Feedback.runAction() }
            else Box(Modifier.padding(end = 8.dp)) { PressIcon(Words.of(R.string.home_dismiss), { Feedback.dismiss() }) { CloseX() } }
        }
    }
}

/**
 * At least the mini player's height, so what takes its place doesn't resize the list. Read while laying out, as nothing
 * may compose from a layout's result.
 */
fun Modifier.bottomSlot() = layout { measurable, constraints ->
    val height = (if (Feedback.slot > 0) Feedback.slot else Space.Slot.roundToPx()).coerceAtMost(constraints.maxHeight)
    val placeable = measurable.measure(constraints.copy(minHeight = maxOf(constraints.minHeight, height)))
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

/** Mudita's banner has no full stop after a single short sentence. */
internal fun bannerText(text: String) = if (text.endsWith(".") && ". " !in text) text.dropLast(1) else text

internal fun deletedText(n: Int) = Words.many(R.plurals.home_episodes_deleted, n, Words.number(n))

internal fun deleteQuestion(n: Int) = Words.many(R.plurals.home_delete_question, n, Words.number(n))

internal fun newEpisodesText(n: Int) = if (n == 0) Words.of(R.string.home_no_new_episodes) else Words.many(R.plurals.home_new_episodes, n, Words.number(n))

internal fun showsText(n: Int) = Words.many(R.plurals.home_shows, n, Words.number(n))

/** What a check for new episodes says: the count, or, when no show could be read, why not. */
internal fun checkedText(c: app.clearcast.android.model.Library.Checked, online: Boolean) = when {
    !c.noneRead -> newEpisodesText(c.fresh)
    online -> Words.of(R.string.home_check_failed)
    else -> Words.of(R.string.home_no_connection)
}
