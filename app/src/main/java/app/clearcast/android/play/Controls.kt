@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package app.clearcast.android.play

import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import app.clearcast.android.ClearcastApp

/**
 * The player as the media session's controllers see it: the lock screen, MuditaOS 2.0's music widget on the home and
 * lock screens, Bluetooth headphones and wired remotes. Next and previous skip ahead and back by your skip lengths, as
 * podcast players do. Left to Media3, previous went back to the start of the episode, and next did nothing with one
 * episode loaded. Play readies a stopped player first.
 */
class Controls(player: Player, private val hub: PlayerHub) : ForwardingPlayer(player) {
    override fun getAvailableCommands(): Player.Commands =
        super.getAvailableCommands().buildUpon().addAll(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS).build()

    override fun isCommandAvailable(command: Int) =
        command == Player.COMMAND_SEEK_TO_NEXT || command == Player.COMMAND_SEEK_TO_PREVIOUS || super.isCommandAvailable(command)

    override fun seekToNext() = hub.skipBy(ClearcastApp.settings.v.skipForward)
    override fun seekToPrevious() = hub.skipBy(-ClearcastApp.settings.v.skipBack)
    override fun seekToNextMediaItem() = seekToNext()
    override fun seekToPreviousMediaItem() = seekToPrevious()

    override fun play() = hub.resume()

    // Fast-forward and rewind (Bluetooth, the lock screen) use your skip lengths, not ExoPlayer's 15 s and 5 s, and step
    // over cuts like the app's own buttons; a scrubbed seek lands past a cut it would land in (review 3.5).
    override fun seekForward() = hub.skipBy(ClearcastApp.settings.v.skipForward)
    override fun seekBack() = hub.skipBy(-ClearcastApp.settings.v.skipBack)
    override fun seekTo(positionMs: Long) = hub.seek(positionMs / 1000.0)
    override fun seekTo(mediaItemIndex: Int, positionMs: Long) = hub.seek(positionMs / 1000.0)
}
