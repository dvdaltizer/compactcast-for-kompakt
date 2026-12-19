package app.clearcast.android.feeds

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Whether the phone is on Wi-Fi (any network that isn't metered), for "Download on Wi-Fi only". Kept as state, so the
 * rows that say "Waiting for Wi-Fi" can read it while drawing without asking Android, and they change when it does.
 * And whether it has any connection at all ([online]), which the edit queue asks before it picks anything.
 */
object Connection {
    /** An unmetered network that reaches the internet is up. */
    var wifi by mutableStateOf(true)
        private set

    /**
     * Any network that reaches the internet is up, Wi-Fi or mobile data. True until the phone says otherwise, and when
     * it can't be asked: then the queue carries on as it always did. Read from the queue's own threads, and by nothing
     * that draws.
     */
    @Volatile var online = true
        private set

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var onBack: (() -> Unit)? = null

    /**
     * Starts following the default network; [onBack] runs (on the main thread) each time Wi-Fi comes back, or any
     * connection does after there was none: what was waiting for either can go on.
     */
    fun watch(ctx: Context, onBack: () -> Unit) {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return
        this.onBack = onBack
        cm.getNetworkCapabilities(cm.activeNetwork).let { wifi = unmetered(it); online = reaches(it) }
        runCatching {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { main.post { set(unmetered(caps), reaches(caps)) } }
                override fun onLost(network: Network) { main.post { set(false, false) } }
            })
        }.onFailure {
            // Nothing will say when a connection comes back, so it never counts as gone.
            online = true
        }
    }

    /**
     * Asks the phone again, now: for the background job, which can start in a process that was asleep while the network
     * changed, a moment before Android tells it so ([watch]). A reading with no network in it changes nothing: Android
     * also gives that to an app it's holding back from the network for a moment, and nothing would say when that ended.
     * So this never takes the connection for gone; only the phone's own word does.
     */
    fun look(ctx: Context) {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return
        val caps = runCatching { cm.getNetworkCapabilities(cm.activeNetwork) }.getOrNull() ?: return
        set(unmetered(caps), online || reaches(caps))
    }

    /** A reading of the network, whoever brings it. When something came back, [onBack] hears, on the main thread as ever. */
    private fun set(nowWifi: Boolean, nowOnline: Boolean) {
        val back = synchronized(this) {
            val back = (nowWifi && !wifi) || (nowOnline && !online)
            wifi = nowWifi
            online = nowOnline
            back
        }
        if (!back) return
        val tell = onBack ?: return
        if (Looper.myLooper() == Looper.getMainLooper()) tell() else main.post(tell)
    }

    private fun unmetered(caps: NetworkCapabilities?) = reaches(caps) &&
        caps!!.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)

    /** The same question [app.clearcast.android.Actions.online] asks for the refresh banner. */
    private fun reaches(caps: NetworkCapabilities?) = caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
}
