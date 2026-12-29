package app.clearcast.android.car

import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.util.Log

/**
 * Exported bound service implementing the Light Car app protocol (v1).
 * Light Car discovers it from the manifest entry (action [LightCarProtocol.ACTION_APP],
 * protocol 1, kind MEDIA) and polls [PodcastCarApp] over a [Messenger].
 */
class LightCarAppService : Service() {
    private var handlerInitialized = false

    private val messenger = Messenger(Handler(Looper.getMainLooper()) { message ->
        onProtocolMessage(message)
        true
    })

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    private fun onProtocolMessage(message: Message) {
        if (!isAuthorizedHost(message.sendingUid)) {
            Log.w(TAG, "Rejected Light Car protocol message from an unauthorized uid")
            return
        }
        initializeHandler()
        when (message.what) {
            LightCarProtocol.MSG_STATE_REQUEST -> replyState(message)
            LightCarProtocol.MSG_COMMAND -> {
                val command = message.data?.getString(LightCarProtocol.KEY_COMMAND)
                val itemIndex = message.data?.getInt(LightCarProtocol.KEY_ITEM_INDEX, -1) ?: -1
                if (command != null) {
                    runCatching { PodcastCarApp.onCommand(command, itemIndex) }
                        .onFailure { Log.e(TAG, "Light Car app command failed: $command", it) }
                }
                replyState(message)
            }
        }
    }

    private fun initializeHandler() {
        if (handlerInitialized) return
        handlerInitialized = true
        runCatching { PodcastCarApp.onServiceCreated() }
            .onFailure { Log.e(TAG, "Light Car app setup failed", it) }
    }

    private fun isAuthorizedHost(callingUid: Int): Boolean {
        val hostUid = runCatching {
            packageManager.getPackageUid(LightCarProtocol.HOST_PACKAGE_NAME, 0)
        }.getOrNull() ?: return false
        // Do not authorize a shared UID that also belongs to another package.
        return callingUid == hostUid &&
            packageManager.getPackagesForUid(callingUid)?.contentEquals(arrayOf(LightCarProtocol.HOST_PACKAGE_NAME)) == true
    }

    private fun replyState(message: Message) {
        val replyTo = message.replyTo ?: return
        val state = runCatching { PodcastCarApp.state() }.getOrNull()
            ?: LightCarAppState(ready = false, status = "Starting")
        val reply = Message.obtain(null, LightCarProtocol.MSG_STATE_REPLY).apply {
            data = state.toBundle()
        }
        runCatching { replyTo.send(reply) }
            .onFailure { Log.w(TAG, "Light Car app state reply failed: ${it.message}") }
    }

    private companion object {
        const val TAG = "LightCarAppService"
    }
}
