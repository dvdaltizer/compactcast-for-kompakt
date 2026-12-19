@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package app.clearcast.android.play

import android.os.Bundle
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import app.clearcast.android.ClearcastApp
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * Commands from Buttons (`app.kompaktkeys`), the author's app for the Kompakt's volume and headset buttons: play, skip,
 * chapters (next and previous), speed and sleep, carried out with Clearcast's own settings (skip lengths, speeds, cuts).
 * Only that app is offered them, and only that app's are carried out; everyone else gets the session's usual commands.
 * Nothing leaves the phone: it's one app talking to another through the media session.
 */
class ButtonsCommands(private val hub: PlayerHub) : MediaSession.Callback {
    override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
        if (controller.packageName != BUTTONS) return super.onConnect(session, controller)
        val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
            .apply { NAMES.forEach { add(SessionCommand(PREFIX + it, Bundle.EMPTY)) } }
            .build()
        return MediaSession.ConnectionResult.AcceptedResultBuilder(session).setAvailableSessionCommands(commands).build()
    }

    /**
     * Play from headphones, the lock screen or the widget with nothing loaded (after Stop playing, a finished episode, or
     * Android starting the app without its screen): the episode last listened to carries on, as Buttons' "play" does
     * (the author, Nov 26). CompactCast loads it itself, with its cuts and muted words; Media3 loading it would replace that
     * item and drop them, so its request is turned down, and Media3 then just presses Play (review 3.5).
     */
    override fun onPlaybackResumption(session: MediaSession, controller: MediaSession.ControllerInfo): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        if (hub.ui.value.episodeId == null) hub.restoreLast()
        if (!hub.player.isPlaying) hub.toggle()
        return Futures.immediateFailedFuture(IllegalStateException("Loaded by CompactCast itself"))
    }

    override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand,
                                 args: Bundle): ListenableFuture<SessionResult> {
        if (controller.packageName != BUTTONS) return result(SessionResult.RESULT_ERROR_PERMISSION_DENIED)
        val settings = ClearcastApp.settings.v
        hub.refresh() // the live position for the chapter commands: ui's can be 5 s old (review 8.3)
        val u = hub.ui.value
        when (customCommand.customAction.removePrefix(PREFIX)) {
            // The episode last listened to, from where it was left, without opening the app.
            "play" -> {
                if (u.episodeId == null) hub.restoreLast()
                if (!hub.player.isPlaying) hub.toggle()
            }
            "skip_back" -> hub.skipBy(-settings.skipBack)
            "skip_ahead" -> hub.skipBy(settings.skipForward)
            "next_chapter" -> hub.nextChapter()
            // Like a player's previous button: this chapter's start, or the one before when it's only just begun.
            "previous_chapter" -> u.chapterIndex?.let { i ->
                val start = u.chapters[i].start
                hub.seek(if (u.position - start > RESTART_SECONDS || i == 0) start else u.chapters[i - 1].start)
            }
            "skip_intro" -> hub.skippableIntro(u.position)?.let { hub.seek(it.end) }
            // The speeds the Audio sheet offers, one step up each time, then back to the slowest.
            "speed" -> {
                val speeds = (SPEEDS + settings.speed).distinct().sorted()
                hub.setSpeed(speeds.firstOrNull { it > u.speed + 0.01f } ?: speeds.first())
            }
            // Again turns it off, so one button can set and cancel it.
            "sleep_15" -> if (u.sleepAt != null) hub.setSleep(null) else hub.setSleep(15)
            "sleep_chapter" -> if (u.sleepChapterEnd != null) hub.setSleep(null) else hub.setSleepEndOfChapter()
            else -> return result(SessionResult.RESULT_ERROR_NOT_SUPPORTED)
        }
        return result(SessionResult.RESULT_SUCCESS)
    }

    private fun result(code: Int) = Futures.immediateFuture(SessionResult(code))

    companion object {
        const val BUTTONS = "app.kompaktkeys"
        /** Buttons' commands are named for it, so they can't be mistaken for anyone else's. */
        const val PREFIX = "app.kompaktkeys."
        val NAMES = listOf("play", "skip_back", "skip_ahead", "next_chapter", "previous_chapter", "skip_intro", "speed", "sleep_15",
            "sleep_chapter")
        private const val RESTART_SECONDS = 3.0
        private val SPEEDS = listOf(1f, 1.2f, 1.5f, 1.8f, 2f)
    }
}
