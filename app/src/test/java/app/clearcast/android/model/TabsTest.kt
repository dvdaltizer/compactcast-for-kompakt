package app.clearcast.android.model

import org.junit.Assert.assertEquals
import org.junit.Test

/** Settings › Tabs: every tab can be switched off, and the home screen always keeps one. */
class TabsTest {
    private val order = listOf(0, 5, 1, 2, 3, 4)

    @Test fun playlistsAndSnipsOnlyOnceThereAreSome() {
        assertEquals(listOf(0, 5, 1, 2), Settings.availableTabs(order, hasPlaylists = false, hasSnips = false))
        assertEquals(order, Settings.availableTabs(order, hasPlaylists = true, hasSnips = true))
    }

    @Test fun switchedOffTabsAreHidden() {
        val off = setOf(5, 2)
        assertEquals(listOf(0, 1, 3), Settings.shownTabs(listOf(0, 5, 1, 2, 3)) { it !in off })
    }

    @Test fun myFeedIfNothingIsLeft() {
        // Only Playlists was on, and the last playlist was deleted.
        assertEquals(listOf(0), Settings.shownTabs(Settings.availableTabs(order, false, false)) { it == 3 })
    }
}
