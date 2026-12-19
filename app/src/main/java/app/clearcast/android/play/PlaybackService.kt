@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package app.clearcast.android.play

import android.content.Intent
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import com.google.common.collect.ImmutableList
import androidx.media3.session.MediaSessionService
import app.clearcast.android.ClearcastApp

/** Background playback with lock-screen, headset and notification controls. */
class PlaybackService : MediaSessionService() {
    // The session belongs to PlayerHub, so headphone buttons work even when this service isn't running.
    private val session get() = ClearcastApp.player.session

    /** Moving between package names (Move.kt): no player to offer. */
    private val moving get() = app.clearcast.android.Move.state != app.clearcast.android.Move.State.NONE

    override fun onCreate() {
        super.onCreate()
        if (moving) { stopSelf(); return }
        // The lock-screen and status-bar controls use Clearcast's own small icon.
        setMediaNotificationProvider(KeepOnDismiss(
            androidx.media3.session.DefaultMediaNotificationProvider.Builder(this).build()
                .apply { setSmallIcon(app.clearcast.android.R.drawable.ic_notification) }
        ))
        addSession(session)
        running = this
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = if (moving) null else session

    /**
     * Playing, with the app back on screen: makes sure the player is a foreground service again. Android takes
     * that away from an app restricted in the background when it leaves the screen ([BackgroundPlay]), and
     * Media3 only asks for it again on the next change, so allowing background play mid-episode wouldn't help
     * until the next pause and play.
     */
    fun keepForeground() {
        if (session.player.isPlaying) onUpdateNotification(session, true)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (moving) return stopSelf()
        val p = session.player
        if (!p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        if (moving) return super.onDestroy()
        // Stopped while playing: Android has dropped the player (background play blocked), so it can be killed soon.
        if (session.player.isPlaying) {
            android.util.Log.w("Clearcast", "Playback service stopped while playing; background blocked: ${BackgroundPlay.check(this)}")
            app.clearcast.android.model.Problems.note("Android stopped the playback service while playing (background blocked: ${BackgroundPlay.blocked.value})")
        }
        if (running === this) running = null
        // The player and session belong to the app (PlayerHub); they stay.
        removeSession(session)
        super.onDestroy()
    }

    /**
     * Media3's notification, except that clearing it doesn't stop the player. MuditaOS 2.0's launcher clears the
     * notifications of apps it doesn't let through, a paused player's included, and Media3's "stop" on clearing then
     * stopped the episode under the listener (and, while Clearcast readied it again at once, did so 12 times a second).
     * Playing or paused, the episode stays where it is; the session, and the music widget, go on as before.
     */
    private class KeepOnDismiss(private val base: MediaNotification.Provider) : MediaNotification.Provider by base {
        override fun createNotification(
            mediaSession: MediaSession,
            customLayout: ImmutableList<CommandButton>,
            actionFactory: MediaNotification.ActionFactory,
            onNotificationChangedCallback: MediaNotification.Provider.Callback,
        ): MediaNotification =
            base.createNotification(mediaSession, customLayout, actionFactory) { changed ->
                changed.notification.deleteIntent = null
                onNotificationChangedCallback.onNotificationChanged(changed)
            }.also { it.notification.deleteIntent = null }
    }

    companion object {
        /** The service while it runs, for [keepForeground]. */
        var running: PlaybackService? = null
            private set
    }
}
