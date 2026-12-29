package app.clearcast.android.car

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The state bundle Light Car's protocol v1 host reads must carry every field CompactCast advertises. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class LightCarProtocolTest {
    @Test fun stateBundleCarriesMediaFields() {
        val state = LightCarAppState(
            ready = true,
            status = "Playing",
            title = "Episode title",
            subtitle = "Show title",
            playing = true,
            hasQueue = true,
            positionMs = 12_000L,
            durationMs = 60_000L,
            itemIds = listOf("ep-1", "ep-2"),
            itemTitles = listOf("Episode title", "Another episode"),
            itemSubtitles = listOf("Show title", "Show title"),
            activeItem = 0,
            icon = LightCarProtocol.ICON_PODCAST,
        )
        val bundle = state.toBundle()
        assertTrue(bundle.getBoolean(LightCarProtocol.KEY_READY))
        assertEquals("Playing", bundle.getString(LightCarProtocol.KEY_STATUS))
        assertEquals("Episode title", bundle.getString(LightCarProtocol.KEY_TITLE))
        assertEquals("Show title", bundle.getString(LightCarProtocol.KEY_SUBTITLE))
        assertTrue(bundle.getBoolean(LightCarProtocol.KEY_PLAYING))
        assertEquals(12_000L, bundle.getLong(LightCarProtocol.KEY_POSITION_MS))
        assertEquals(60_000L, bundle.getLong(LightCarProtocol.KEY_DURATION_MS))
        assertEquals(listOf("ep-1", "ep-2"), bundle.getStringArrayList(LightCarProtocol.KEY_ITEM_IDS))
        assertEquals(listOf("Episode title", "Another episode"), bundle.getStringArrayList(LightCarProtocol.KEY_ITEM_TITLES))
        assertEquals(listOf("Show title", "Show title"), bundle.getStringArrayList(LightCarProtocol.KEY_ITEM_SUBTITLES))
        assertEquals(0, bundle.getInt(LightCarProtocol.KEY_ACTIVE_ITEM))
        assertEquals("podcast", bundle.getString(LightCarProtocol.KEY_ICON))
    }
}
