package app.clearcast.android.feeds

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities

/**
 * What the phone says about its network, as the edit queue hears it: on Wi-Fi or not, any connection or none, and
 * the word that something came back (from the Light Phone version's review, Dec 8).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ConnectionTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val cm get() = app.getSystemService(ConnectivityManager::class.java)

    private fun caps(internet: Boolean, unmetered: Boolean): NetworkCapabilities = ShadowNetworkCapabilities.newInstance().also {
        if (internet) shadowOf(it).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        if (unmetered) shadowOf(it).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private val mobileData get() = caps(internet = true, unmetered = false)
    private val wifi get() = caps(internet = true, unmetered = true)

    /** Lets what Android said reach the main thread, where it's taken in. */
    private fun settle() = shadowOf(Looper.getMainLooper()).idle()

    @Test fun theQueueHearsWhenWifiOrAnyConnectionComesBack() {
        val net = cm.activeNetwork!!
        shadowOf(cm).setNetworkCapabilities(net, mobileData)
        var back = 0
        Connection.watch(app) { back++ }
        // The first reading is taken at once, before anything can be picked.
        assertTrue(Connection.online)
        assertFalse(Connection.wifi)
        val phone = shadowOf(cm).networkCallbacks.single()

        // No signal: nothing comes back, so nothing is told.
        phone.onLost(net); settle()
        assertFalse(Connection.online)
        assertFalse(Connection.wifi)
        assertEquals(0, back)

        // Mobile data again: a connection, though not Wi-Fi. What waited for any connection can go on.
        phone.onCapabilitiesChanged(net, mobileData); settle()
        assertTrue(Connection.online)
        assertFalse(Connection.wifi)
        assertEquals(1, back)

        // Home: Wi-Fi. What waited for that can go on too.
        phone.onCapabilitiesChanged(net, wifi); settle()
        assertTrue(Connection.wifi)
        assertEquals(2, back)

        // The same again, or Wi-Fi going with mobile data still there: nothing came back.
        phone.onCapabilitiesChanged(net, wifi); settle()
        phone.onCapabilitiesChanged(net, mobileData); settle()
        assertTrue(Connection.online)
        assertFalse(Connection.wifi)
        assertEquals(2, back)
    }

    @Test fun aFreshLookNeverTakesTheConnectionForGone() {
        val net = cm.activeNetwork!!
        shadowOf(cm).setNetworkCapabilities(net, wifi)
        var back = 0
        Connection.watch(app) { back++ }
        assertTrue(Connection.online && Connection.wifi)

        // Android gives no network to an app it's holding back for a moment: that changes nothing.
        shadowOf(cm).setActiveNetworkInfo(null)
        Connection.look(app); settle()
        assertTrue(Connection.online && Connection.wifi)
        assertEquals(0, back)
    }

    @Test fun aFreshLookFindsTheConnectionBeforeAndroidHasSaidSo() {
        val net = cm.activeNetwork!!
        shadowOf(cm).setNetworkCapabilities(net, mobileData)
        var back = 0
        Connection.watch(app) { back++ }
        val phone = shadowOf(cm).networkCallbacks.single()
        phone.onLost(net); settle()
        assertFalse(Connection.online)

        // The background job starts because the network is back; Android's word to the app hasn't arrived yet.
        shadowOf(cm).setNetworkCapabilities(net, wifi)
        Connection.look(app)
        assertTrue(Connection.online && Connection.wifi)
        // The queue still hears, on the main thread, as if Android had said so.
        settle()
        assertEquals(1, back)
        // And Android's own word, when it comes, isn't a second coming back.
        phone.onCapabilitiesChanged(net, wifi); settle()
        assertEquals(1, back)
    }
}
