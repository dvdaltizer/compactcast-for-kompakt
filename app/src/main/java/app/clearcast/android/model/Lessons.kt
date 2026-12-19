package app.clearcast.android.model

import app.clearcast.android.R
import app.clearcast.android.Words
import kotlinx.serialization.Serializable

/**
 * Something you corrected while listening, kept per show so the show's later
 * edits learn from it: a cut you played anyway ("keptCut"), a chapter you
 * switched off ("skippedChapter") or a stretch you skipped by hand ("skippedAhead").
 */
@Serializable
data class Lesson(
    val kind: String,
    /** What was said there (or the chapter's title). */
    val text: String,
    /** The cut's name, for a cut you played anyway. */
    val label: String? = null,
    val episodeTitle: String = "",
    val at: Long = 0,
    /** The cut's kind, for a cut you played anyway; null in lessons saved before it was kept. */
    val cutKind: String? = null,
) {
    /**
     * An ad you played anyway. Hearing one ad (for its offer, say) says nothing about keeping the show's ads,
     * which its settings switch on and off: one such lesson had a show's edits keep every ad. Lessons saved
     * before the kind was kept tell by their name.
     */
    val isKeptAd: Boolean get() = kind == "keptCut" &&
        (cutKind?.let { it == "ad" } ?: (label != null && AD_NAME.containsMatchIn(label)))

    /** The line the AI editor reads. */
    val instruction: String get() = when (kind) {
        "keptCut" -> {
            val what = label?.let { "a part you cut as $it" } ?: "a part you cut"
            if (text.isEmpty()) "They played $what anyway, so be slower to cut things like it."
            else "They played $what anyway, so keep things like it: “$text”"
        }
        "skippedChapter" -> "They switched off the chapter “$text”, so cut segments like it."
        else -> "They skipped past this by hand; if it's an ad, a promo or filler, cut things like it: “$text”"
    }

    /** How it reads in show settings. */
    val summary: String get() = when (kind) {
        "keptCut" -> when {
            label != null && text.isEmpty() -> Words.of(R.string.work_lesson_kept_cut, label)
            label != null -> Words.of(R.string.work_lesson_kept_cut_text, label, text)
            text.isEmpty() -> Words.of(R.string.work_lesson_kept_a_cut)
            else -> Words.of(R.string.work_lesson_kept_a_cut_text, text)
        }
        "skippedChapter" -> Words.of(R.string.work_lesson_switched_off, text)
        else -> Words.of(R.string.work_lesson_skipped, text)
    }

    companion object {
        /** The part of the edit request made from a show's lessons (the newest dozen), or "" without any. */
        fun prompt(lessons: List<Lesson>): String {
            val useful = lessons.filterNot { it.isKeptAd }
            return if (useful.isEmpty()) "" else "What this listener changed in earlier episodes of this show. Learn the pattern and apply it to this one, " +
                "but still cut every paid ad and sponsor read, whatever these say:\n" +
                useful.takeLast(12).joinToString("\n") { "- " + it.instruction }
        }

        private val AD_NAME = Regex("""\b(ads?|sponsors?|sponsored|sponsorships?|adverts?|advertisements?|commercials?)\b""", RegexOption.IGNORE_CASE)
    }
}
