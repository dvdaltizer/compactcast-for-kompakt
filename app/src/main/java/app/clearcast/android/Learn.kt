package app.clearcast.android

import android.os.Handler
import android.os.Looper
import app.clearcast.android.model.Lesson
import app.clearcast.android.play.Skip

/** Remembers your corrections per show, so its next edits learn from them (the newest 20 are kept). */
object Learn {
    private fun learn(episodeId: String, kind: String, text: String, label: String? = null, cutKind: String? = null) {
        val lib = ClearcastApp.lib
        val e = lib.episode(episodeId) ?: return
        val t = text.trim()
        if (t.isEmpty() && label == null) return
        lib.updateRules(e.podcastId) { r ->
            val kept = r.lessons.filterNot { it.kind == kind && it.text.take(60) == t.take(60) && it.label == label }
            r.copy(lessons = (kept + Lesson(kind, t, label, e.title, System.currentTimeMillis(), cutKind)).takeLast(20))
        }
    }

    /** What was said in a stretch, cut to a sentence or two. */
    private fun excerpt(episodeId: String, a: Double, b: Double): String {
        val text = ClearcastApp.lib.analysis(episodeId)?.transcript.orEmpty().filter { it.end > a && it.start < b }.joinToString(" ") { it.text }
        return if (text.length > 160) text.take(157) + "…" else text
    }

    /**
     * A cut played anyway (Play anyway, or from the transcript). Not an ad: hearing one ad (for its offer, say)
     * is no reason to keep the show's ads.
     */
    fun keptCut(episodeId: String, cut: Skip) {
        if (cut.kind == "ad") return
        learn(episodeId, "keptCut", excerpt(episodeId, cut.start, cut.end), cut.label, cut.kind)
    }

    fun chapter(episodeId: String, title: String, enabled: Boolean) {
        if (!enabled) { learn(episodeId, "skippedChapter", title); return }
        val e = ClearcastApp.lib.episode(episodeId) ?: return
        ClearcastApp.lib.updateRules(e.podcastId) { r -> r.copy(lessons = r.lessons.filterNot { it.kind == "skippedChapter" && it.text == title }) }
    }

    // Ticks made in quick succession are learned once, as they end up (on, off, on again is no lesson).
    private val chapterTicks = linkedMapOf<Pair<String, String>, Boolean>()
    private val flushTicks = Runnable {
        val ticks = chapterTicks.toList()
        chapterTicks.clear()
        for ((k, enabled) in ticks) chapter(k.first, k.second, enabled)
    }

    fun chapterSoon(episodeId: String, title: String, enabled: Boolean) {
        chapterTicks[episodeId to title] = enabled
        main.removeCallbacks(flushTicks)
        main.postDelayed(flushTicks, 1_500)
    }

    fun forget(podcastId: String, lesson: Lesson? = null) =
        ClearcastApp.lib.updateRules(podcastId) { r -> r.copy(lessons = if (lesson == null) emptyList() else r.lessons - lesson) }

    // Two or more skips ahead in a row (a few seconds apart, each starting where the last landed) mean a stretch
    // you didn't want that wasn't cut: remembered once the run ends.
    private class Run(val episodeId: String, val start: Double, var end: Double, var count: Int, var at: Long)
    private var run: Run? = null
    private val main = Handler(Looper.getMainLooper())
    private val flush = Runnable { flushRun() }

    fun skippedAhead(episodeId: String, from: Double, to: Double) {
        val now = System.currentTimeMillis()
        val r = run
        if (r != null && r.episodeId == episodeId && now - r.at < 12_000 && kotlin.math.abs(from - r.end) < 5) {
            r.end = to; r.count++; r.at = now
        } else {
            flushRun()
            run = Run(episodeId, from, to, 1, now)
        }
        main.removeCallbacks(flush)
        main.postDelayed(flush, 12_000)
    }

    private fun flushRun() {
        val r = run ?: return
        run = null
        if (r.count >= 2) learn(r.episodeId, "skippedAhead", excerpt(r.episodeId, r.start, r.end))
    }
}
