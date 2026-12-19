package app.clearcast.android.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.clearcast.android.R
import app.clearcast.android.Words
import app.clearcast.android.model.Analysis
import app.clearcast.android.model.Clock
import app.clearcast.android.model.Profanity
import com.mudita.mmd.components.text.TextMMD

/**
 * What an episode holds, as VidAngel shows before a film: swearing (each word,
 * censored, and how often), God's name in vain, and sexual content. Language
 * comes from the transcript; sexual content from the AI editor, so episodes
 * edited before it looked say so.
 */
class Content(a: Analysis) {
    val tally = Profanity.tallyOf(a.transcript)
    val sexual = a.sexual
    val checked = a.contentChecked
    /** No AI has edited it (as is, transcript only, or no AI set up yet), so nothing looked for sexual content. */
    val edited = a.provider.isNotEmpty()
    val any get() = tally.swearCount > 0 || tally.godsName > 0 || sexual.isNotEmpty()

    val language: String get() = when (val n = tally.swearCount) {
        0 -> Words.of(R.string.player_content_none)
        else -> Words.many(R.plurals.player_content_swear_words, n, Words.number(n),
            tally.swearing.take(4).joinToString(", ") { (w, k) -> "$w $k" } + if (tally.swearing.size > 4) ", …" else "")
    }
    val godsName: String get() = when (val n = tally.godsName) {
        0 -> Words.of(R.string.player_content_none)
        1 -> Words.of(R.string.player_content_once)
        else -> Words.many(R.plurals.player_content_times, n, Words.number(n))
    }
    /** The three lines, each what was looked for and what was found. */
    val rows: List<Pair<String, String>> get() = listOf(Words.of(R.string.player_content_language) to language,
        Words.of(R.string.player_content_gods_name) to godsName, Words.of(R.string.player_content_sexual) to sexualText)
    val sexualText: String get() = when {
        !edited && sexual.isEmpty() -> Words.of(R.string.player_content_not_checked_no_ai)
        !checked && sexual.isEmpty() -> Words.of(R.string.player_content_not_checked_old)
        sexual.isEmpty() -> Words.of(R.string.player_content_none)
        else -> Words.many(R.plurals.player_content_moments, sexual.size, Words.number(sexual.size)) + " · " +
            Clock.minutes(sexual.sumOf { it.end - it.start }.coerceAtLeast(60.0))
    }
}

/** [Content] if its transcript has been gone through already, so it costs nothing to draw. */
fun contentIfKnown(a: Analysis): Content? = if (a.transcript.isNotEmpty() && Profanity.tallyKnown(a.transcript)) Content(a) else null

/** The three lines of [Content], laid out like Settings rows. */
@Composable
fun ContentRows(c: Content, modifier: Modifier = Modifier) {
    Column(modifier) {
        for ((label, detail) in c.rows) ContentRow(label, detail)
    }
}

@Composable
internal fun ContentRow(label: String, detail: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        TextMMD(label, style = MaterialTheme.typography.bodyMedium)
        TextMMD(detail, style = MaterialTheme.typography.labelMedium)
    }
}

/** What Clean listening does with the settings now: "Mutes swearing and God's name in vain · skips sexual content". */
fun cleanDetail(muteGodsName: Boolean, skipSexual: Boolean): String =
    Words.of(if (muteGodsName) R.string.player_clean_mutes_swearing_gods_name else R.string.player_clean_mutes_swearing) +
        if (skipSexual) " · " + Words.of(R.string.player_clean_skips_sexual) else ""
