package app.clearcast.android.edit

import app.clearcast.android.feeds.Net
import app.clearcast.android.feeds.WaitForWifi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Download on Wi-Fi only: what waits, when it's picked and all the way through a transfer. And with no connection at
 * all: what's picked, and what a step that broke then comes to. (From the Light Phone version's review, Dec 8.)
 */
class WifiHoldTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun offWifiADownloadOrAGroqUploadWaits() {
        // Not downloaded yet: it waits, whoever transcribes.
        assertTrue(WorkService.waitsForWifi(wifiOnly = true, wifi = false, downloaded = false, usesGroq = false))
        assertTrue(WorkService.waitsForWifi(wifiOnly = true, wifi = false, downloaded = false, usesGroq = true))
        // Downloaded, but its audio would go up to Groq: as big as the download.
        assertTrue(WorkService.waitsForWifi(wifiOnly = true, wifi = false, downloaded = true, usesGroq = true))
    }

    @Test fun nothingWaitsOnWifiOrWithTheSettingOff() {
        for (downloaded in listOf(false, true)) for (groq in listOf(false, true)) {
            assertFalse(WorkService.waitsForWifi(wifiOnly = true, wifi = true, downloaded = downloaded, usesGroq = groq))
            assertFalse(WorkService.waitsForWifi(wifiOnly = false, wifi = false, downloaded = downloaded, usesGroq = groq))
            assertFalse(WorkService.waitsForWifi(wifiOnly = false, wifi = true, downloaded = downloaded, usesGroq = groq))
        }
    }

    @Test fun transcribingOnThisPhoneIsNotHeld() {
        // Downloaded, nothing to upload: nothing of an episode's size moves, so mobile data is no reason to wait.
        assertFalse(WorkService.waitsForWifi(wifiOnly = true, wifi = false, downloaded = true, usesGroq = false))
    }

    @Test fun aDownloadOffWifiEndsWaitingBeforeItAsksForAnything() {
        val dest = File(tmp.newFolder(), "episode.mp3")
        var stopChecks = 0
        try {
            // No such host: if it tried to connect, it would fail another way.
            Net.download("https://nowhere.invalid/episode.mp3", dest, isStopped = { stopChecks++; false }, offWifi = { true }) { }
            fail("It went ahead off Wi-Fi")
        } catch (w: WaitForWifi) {
            // Waiting, not failed, and nothing left behind.
        }
        assertEquals(0, stopChecks)
        assertFalse(dest.exists())
        assertFalse(File(dest.path + ".part").exists())
    }

    // With no connection at all.

    /** A queued episode, as the rules see it. */
    private data class Q(val id: String, val downloaded: Boolean, val held: Boolean = false, val wantsConnection: Boolean = false)

    private fun pick(queue: List<Q>, online: Boolean, usesGroq: Boolean) =
        WorkService.canRun(queue, online, { it.held }) { WorkService.worksOffline(it.downloaded, usesGroq, it.wantsConnection) }.map { it.id }

    @Test fun withAConnectionEverythingNotHeldForWifiIsPicked() {
        val queue = listOf(Q("a", downloaded = false), Q("b", downloaded = true), Q("c", downloaded = false, held = true),
            Q("d", downloaded = true, wantsConnection = true))
        assertEquals(listOf("a", "b", "d"), pick(queue, online = true, usesGroq = false))
        assertEquals(listOf("a", "b", "d"), pick(queue, online = true, usesGroq = true))
    }

    @Test fun withNoConnectionNothingThatNeedsOneIsPicked() {
        val queue = listOf(Q("toDownload", downloaded = false), Q("downloaded", downloaded = true))
        // Groq transcribes: every step left needs a connection. Nothing is picked, so nothing fails and nothing is counted.
        assertEquals(emptyList<String>(), pick(queue, online = false, usesGroq = true))
        // This phone transcribes (the setting is called Offline): the downloaded one goes on; the download waits.
        assertEquals(listOf("downloaded"), pick(queue, online = false, usesGroq = false))
    }

    @Test fun oneThatBrokeForWantOfAConnectionIsNotPickedAgainUntilThereIsOne() {
        // Transcribed on the phone, then the AI editor couldn't be reached: it must wait, not be picked again at once.
        val queue = listOf(Q("needsEditor", downloaded = true, wantsConnection = true))
        assertEquals(emptyList<String>(), pick(queue, online = false, usesGroq = false))
        assertEquals(listOf("needsEditor"), pick(queue, online = true, usesGroq = false))
        assertFalse(WorkService.worksOffline(downloaded = true, usesGroq = false, wantsConnection = true))
        assertFalse(WorkService.worksOffline(downloaded = false, usesGroq = false, wantsConnection = false))
        assertFalse(WorkService.worksOffline(downloaded = true, usesGroq = true, wantsConnection = false))
        assertTrue(WorkService.worksOffline(downloaded = true, usesGroq = false, wantsConnection = false))
    }

    @Test fun waitingForWifiStillCountsWithNoConnection() {
        // Held for Wi-Fi is held, connection or none.
        val queue = listOf(Q("held", downloaded = true, held = true))
        assertEquals(emptyList<String>(), pick(queue, online = false, usesGroq = false))
        assertEquals(emptyList<String>(), pick(queue, online = true, usesGroq = false))
    }

    @Test fun aStepThatBrokeAsTheNetworkWentIsNotAFailure() {
        // No connection at all: whatever the step, it isn't this episode's failure.
        assertTrue(WorkService.networkWent(online = false, transfer = false, transferHeld = false))
        assertTrue(WorkService.networkWent(online = false, transfer = true, transferHeld = true))
        // Wi-Fi went mid-download or mid-upload, with Download on Wi-Fi only on (mobile data is still there).
        assertTrue(WorkService.networkWent(online = true, transfer = true, transferHeld = true))
    }

    @Test fun aStepThatBrokeWithTheNetworkThereIsAFailure() {
        assertFalse(WorkService.networkWent(online = true, transfer = false, transferHeld = false))
        assertFalse(WorkService.networkWent(online = true, transfer = true, transferHeld = false))
        // Off Wi-Fi with the setting on, but nothing was being transferred (transcribing on this phone, or the AI
        // editor, which goes over mobile data by design): Wi-Fi isn't why it broke.
        assertFalse(WorkService.networkWent(online = true, transfer = false, transferHeld = true))
    }
}
