package app.clearcast.android.edit

import app.clearcast.android.ClearcastApp
import app.clearcast.android.feeds.Html
import app.clearcast.android.model.Line
import app.clearcast.android.model.Problems
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Who speaks in an episode, asked of the AI editor once its transcript is in: after an edit, or the first time an
 * older episode's transcript is opened. Quiet: no state on screen, and a failure only notes a problem (it's
 * tried again next time). Transcripts the show publishes with names in them are left as they are.
 */
object Speakers {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    fun findLater(episodeId: String) {
        // The cheap check first; reading the edit and scanning its transcript happen off the main thread (opening a
        // transcript ran them there, every time, even with no AI set up, review 2.4).
        if (!WorkService.aiReady() || !running.add(episodeId)) return
        scope.launch {
            try {
                if (needed(episodeId)) find(episodeId)
            } catch (ce: CancellationException) {
                throw ce
            } catch (ex: Exception) {
                // A used-up free day isn't a problem to report: it's tried again next time (review 8.14).
                if (ex !is Gemini.DailyLimit) Problems.note("Speakers", ex)
            } finally {
                running.remove(episodeId)
            }
        }
    }

    private fun needed(episodeId: String): Boolean {
        val a = ClearcastApp.lib.analysis(episodeId) ?: return false
        return !a.speakersChecked && a.transcript.size >= 10 && !named(a.transcript)
    }

    private val NAME_LABEL = Regex("""^[A-Z][\w.'\- ]{0,30}: """)

    /** A published transcript that already says who's talking ("Name: …" on most lines). */
    private fun named(transcript: List<Line>): Boolean = transcript.count { NAME_LABEL.containsMatchIn(it.text) } > transcript.size / 3

    private suspend fun find(episodeId: String) {
        val lib = ClearcastApp.lib
        val e = lib.episode(episodeId) ?: return
        val p = lib.podcast(e.podcastId) ?: return
        val a = lib.analysis(episodeId) ?: return
        val s = ClearcastApp.settings.v
        val notes = Html.plain(lib.notes(e.id))
        val result = if (s.editor == "gemini") {
            // Flash-Lite: its own free allowance, so Flash's is kept for episode edits.
            Gemini.speakers(p.title, e.title, notes, a.transcript, s.geminiKey)
        } else {
            if (ChatGPT.models.value.isEmpty()) ChatGPT.loadModels()
            val model = s.chatModel.ifBlank { ChatGPT.models.value.firstOrNull()?.slug ?: return }
            AIEditor.speakers(p.title, e.title, notes, a.transcript, model)
        }
        // Saved onto the latest edit, which may have changed while the AI was thinking.
        val now = lib.analysis(episodeId) ?: return
        if (now.transcript.size != a.transcript.size) return
        lib.saveAnalysis(now.copy(speakers = result.speakers, turns = result.turns, speakersChecked = true))
    }

    /** The listener's own name for a speaker, in this episode. */
    fun rename(episodeId: String, speakerId: Int, name: String) {
        val lib = ClearcastApp.lib
        fun named(s: List<app.clearcast.android.model.Speaker>) = s.map { if (it.id == speakerId) it.copy(name = name.trim().take(60)) else it }
        val a = lib.analysis(episodeId)
        if (a != null && a.transcript.isNotEmpty()) return lib.saveAnalysis(a.copy(speakers = named(a.speakers)))
        // The show's own transcript, on screen until (or instead of) an edit's.
        val p = lib.published(episodeId) ?: return
        lib.savePublished(episodeId, p.copy(speakers = named(p.speakers)))
    }
}
