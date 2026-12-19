package app.clearcast.android.model

import app.clearcast.android.ClearcastApp
import app.clearcast.android.feeds.ParsedFeed
import app.clearcast.android.feeds.ParsedItem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * From the Light Phone version's review (Dec 8): played episodes leave the queue, played downloads are tidied a day
 * later, and one episode taken from a show's preview doesn't make the show Automatic.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PlayedQueueTest {
    private fun library() = Library(RuntimeEnvironment.getApplication())

    private fun show(id: String = "show-1") =
        Podcast(id = id, feedUrl = "https://example.com/$id.xml", title = "Show $id", rules = ShowRules(newEpisodes = "ask"))

    private fun ep(id: String, podcastId: String = "show-1") =
        Episode(id = id, podcastId = podcastId, guid = id, title = "Episode $id", pubDate = System.currentTimeMillis() - 3_600_000L,
            audioUrl = "https://example.com/$id.mp3")

    @Test fun waitingForWorkIsAskedForAndNotFinishedOrFailed() {
        val asked = ep("a").copy(editRequested = true, state = EditState("queued"))
        assertTrue(asked.waitingForWork)
        assertTrue(asked.copy(state = EditState("running")).waitingForWork)
        // Waiting for Gemini's daily limit or to be tried again: still waiting.
        assertTrue(asked.copy(retryAt = System.currentTimeMillis() + 60_000).waitingForWork)
        assertFalse(asked.copy(state = EditState("done")).waitingForWork)
        assertFalse(asked.copy(state = EditState("failed")).waitingForWork)
        assertFalse(ep("b").waitingForWork)
    }

    @Test fun notAskedForLeavesFinishedWorkAlone() {
        val done = ep("done").copy(editRequested = true, requestedAt = 5L, state = EditState("done", cuts = 3))
        assertTrue(done === done.notAskedFor())
        val failed = ep("failed").copy(editRequested = true, state = EditState("failed", message = "x"))
        assertTrue(failed === failed.notAskedFor())
        val waiting = ep("waiting").copy(editRequested = true, requestedAt = 5L, retryAt = 9L, editAttempts = 2, state = EditState("running", "Downloading", 0.4))
        assertEquals(ep("waiting").copy(pubDate = waiting.pubDate), waiting.notAskedFor())
    }

    @Test fun markingPlayedStopsAskingForUnfinishedWorkAndKeepsFinishedWork() {
        val lib = library()
        val waiting = ep("waiting").copy(editRequested = true, requestedAt = 5L, retryAt = 9L, editAttempts = 2, state = EditState("queued"))
        val done = ep("done").copy(editRequested = true, localFile = "done.mp3", state = EditState("done", cuts = 3))
        lib.edit { it.copy(podcasts = listOf(show()), episodes = mapOf(waiting.id to waiting, done.id to done)) }
        val told = mutableListOf<String>()
        lib.onNotWanted = { told += it }

        lib.markPlayed(waiting.id, true)
        lib.markPlayed(done.id, true)

        val w = lib.episode(waiting.id)!!
        assertTrue(w.played)
        assertFalse(w.editRequested)
        assertNull(w.retryAt)
        assertEquals(0, w.editAttempts)
        assertFalse(w.state.isBusy)
        assertTrue(lib.requested().none { it.id == waiting.id })
        // A finished edit is what it was.
        val d = lib.episode(done.id)!!
        assertTrue(d.state.isDone)
        assertEquals(3, d.state.cuts)
        assertEquals(listOf(waiting.id, done.id), told)

        // Marking unplayed tells nobody and asks for nothing.
        told.clear()
        lib.markPlayed(waiting.id, false)
        assertTrue(told.isEmpty())
        assertFalse(lib.episode(waiting.id)!!.editRequested)
    }

    @Test fun markingManyPlayedDoesTheSame() {
        val lib = library()
        val a = ep("a").copy(editRequested = true, state = EditState("queued"))
        val b = ep("b").copy(editRequested = true, state = EditState("running"))
        lib.edit { it.copy(podcasts = listOf(show()), episodes = mapOf(a.id to a, b.id to b)) }
        val told = mutableListOf<String>()
        lib.onNotWanted = { told += it }

        lib.markPlayedAll(listOf(a.id, b.id))

        assertTrue(lib.requested().isEmpty())
        assertEquals(setOf(a.id, b.id), told.toSet())
        assertTrue(lib.myFeed().isEmpty())
    }

    @Test fun aLastWordOfProgressAsTheWorkStopsIsTakenBack() {
        val lib = library()
        val a = ep("a").copy(editRequested = true, state = EditState("running", "Downloading", 0.4))
        lib.edit { it.copy(podcasts = listOf(show()), episodes = mapOf(a.id to a)) }
        // The work, on its own thread, says where it has got to just before it hears it's to stop.
        lib.onNotWanted = { id -> lib.updateEpisode(id) { it.copy(state = EditState("running", "Downloading", 0.5)) } }

        lib.markPlayed(a.id, true)

        val after = lib.episode(a.id)!!
        assertTrue(after.played)
        assertFalse(after.editRequested)
        assertEquals(EditState(), after.state)
    }

    @Test fun undoingPlayedAsksAgainForWhatWasWaiting() {
        val lib = library()
        val queued = ep("queued").copy(editRequested = true, requestedAt = 5L, state = EditState("queued"))
        val running = ep("running").copy(editRequested = true, requestedAt = 6L, position = 120.0, state = EditState("running", "Downloading", 0.4))
        val done = ep("done").copy(editRequested = true, localFile = "done.mp3", position = 300.0, state = EditState("done", cuts = 3))
        val befores = listOf(queued, running, done)
        lib.edit { it.copy(podcasts = listOf(show()), episodes = befores.associateBy { e -> e.id }) }
        lib.onNotWanted = { }

        lib.markPlayedAll(befores.map { it.id })
        assertTrue(lib.requested().isEmpty())
        lib.restoreEpisodes(befores)

        // Back in line in the order they were asked for; the one that was being worked on waits its turn again.
        assertEquals(listOf("queued", "running"), lib.requested().map { it.id })
        assertEquals(EditState("queued"), lib.episode("running")!!.state)
        assertEquals(120.0, lib.episode("running")!!.position, 0.0)
        assertFalse(lib.episode("queued")!!.played)
        // And they're in My Feed again, with the finished one as it was.
        assertEquals(setOf("queued", "running", "done"), lib.myFeed().map { it.id }.toSet())
        assertEquals(done, lib.episode("done"))
    }

    @Test fun aPlayedDownloadGoesADayLaterEvenThoughItCameThroughTheQueue() = runBlocking {
        val lib = library()
        val twoDays = System.currentTimeMillis() - 2 * 86_400_000L
        fun file(name: String) = File(lib.episodesDir, name).apply { writeText("audio"); setLastModified(twoDays) }
        // Edited through the queue, so still "asked for", and played two days ago: it goes.
        val old = ep("old").copy(localFile = file("old.mp3").name, editRequested = true, state = EditState("done"), played = true, playedAt = twoDays)
        // Played an hour ago: stays for now.
        val fresh = ep("fresh").copy(localFile = file("fresh.mp3").name, editRequested = true, state = EditState("done"), played = true,
            playedAt = System.currentTimeMillis() - 3_600_000L)
        // Played long ago but asked for again and still waiting: kept back.
        val again = ep("again").copy(localFile = file("again.mp3").name, editRequested = true, state = EditState("queued"), played = true, playedAt = twoDays)
        // Not played: stays.
        val unplayed = ep("unplayed").copy(localFile = file("unplayed.mp3").name, editRequested = true, state = EditState("done"))
        // Played two days ago, but it's the one in the player: stays.
        val loaded = ep("loaded").copy(localFile = file("loaded.mp3").name, editRequested = true, state = EditState("done"), played = true, playedAt = twoDays)
        lib.edit { it.copy(podcasts = listOf(show()), episodes = listOf(old, fresh, again, unplayed, loaded).associateBy { e -> e.id }) }

        lib.cleanUp(keep = loaded.id).join()

        assertNull(lib.episode(old.id)!!.localFile)
        assertFalse(File(lib.episodesDir, "old.mp3").exists())
        // And tidying asks for nothing again: left "asked for" with no edit, it read as one still waiting, and the
        // queue downloaded and edited it once more. Only the one really waiting is in line.
        assertFalse(lib.episode(old.id)!!.editRequested)
        assertFalse(lib.episode(old.id)!!.waitingForWork)
        assertEquals(listOf(again.id), lib.requested().map { it.id })
        assertEquals("fresh.mp3", lib.episode(fresh.id)!!.localFile)
        assertEquals("again.mp3", lib.episode(again.id)!!.localFile)
        assertEquals("unplayed.mp3", lib.episode(unplayed.id)!!.localFile)
        assertEquals("loaded.mp3", lib.episode(loaded.id)!!.localFile)
        assertTrue(File(lib.episodesDir, "loaded.mp3").exists())
    }

    @Test fun oneEpisodeFromAPreviewTakesNewEpisodesFromSettings() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        ClearcastApp.settings = Settings(app)
        ClearcastApp.settings.update { it.copy(newEpisodes = "ask", newShowMode = "asIs") }
        val lib = Library(app)
        val feed = ParsedFeed(title = "A show")
        val item = ParsedItem(guid = "one", title = "One episode", pubDate = 1_000L, audioUrl = "https://example.com/one.mp3")

        val e = lib.addOne("https://example.com/feed.xml", feed, item)!!

        // The show is kept, unfollowed, with the rules following it would give: Ask me, as Settings › My Feed has it,
        // not Automatic. Following it later keeps them.
        val p = lib.podcast(e.podcastId)!!
        assertFalse(p.followed)
        assertEquals("ask", p.rules.newEpisodes)
        assertEquals("asIs", p.rules.mode)

        // And as the setting stands when the episode is taken.
        ClearcastApp.settings.update { it.copy(newEpisodes = "ignore") }
        val other = lib.addOne("https://example.com/other.xml", ParsedFeed(title = "Another"), item.copy(guid = "two"))!!
        assertEquals("ignore", lib.podcast(other.podcastId)!!.rules.newEpisodes)
    }
}
