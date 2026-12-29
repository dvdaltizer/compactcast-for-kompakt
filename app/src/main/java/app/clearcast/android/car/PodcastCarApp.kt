package app.clearcast.android.car

import androidx.media3.common.Player
import app.clearcast.android.ClearcastApp
import app.clearcast.android.Move
import app.clearcast.android.model.Episode

/**
 * CompactCast's Light Car endpoint: maps the single PlayerHub onto the media
 * page Light Car projects (now playing, transport controls and a tappable
 * library) and turns Light Car's commands back into player actions.
 *
 * The Light Car library is CompactCast's My Feed, newest first, capped at
 * [MAX_ITEMS] like Light Car's reference app. Next and Previous behave like
 * CompactCast's lock-screen and headset buttons: skip forward/back by the
 * user's skip lengths. CompactCast has no shuffle, so the protocol's shuffle
 * command does nothing.
 */
object PodcastCarApp {
    private const val MAX_ITEMS = 8

    fun onServiceCreated() {
        // ClearcastApp (Application) already builds the library and player, so
        // playback works without MainActivity being open. Nothing extra to start.
    }

    fun state(): LightCarAppState {
        if (!ready()) return LightCarAppState(ready = false, status = "Starting")
        val lib = ClearcastApp.lib
        val hub = ClearcastApp.player
        val ui = hub.ui.value
        val episode = ui.episodeId?.let(lib::episode)
        val show = episode?.let { lib.podcast(it.podcastId) }
        val items = libraryItems()
        val player = hub.player
        val playing = player.isPlaying || ui.playing
        val buffering = player.playbackState == Player.STATE_BUFFERING
        val positionMs = if (player.mediaItemCount > 0) player.currentPosition.coerceAtLeast(0L) else (ui.position * 1000).toLong()
        val durationMs = when {
            player.duration > 0 -> player.duration
            ui.duration > 0 -> (ui.duration * 1000).toLong()
            episode?.duration != null && episode.duration > 0 -> (episode.duration * 1000).toLong()
            else -> 0L
        }
        return LightCarAppState(
            ready = true,
            status = when {
                buffering -> "Buffering"
                playing -> "Playing"
                episode != null -> "Paused"
                else -> "Nothing playing"
            },
            title = episode?.title.orEmpty(),
            subtitle = show?.title.orEmpty(),
            album = "",
            playing = playing,
            buffering = buffering,
            hasQueue = episode != null || items.isNotEmpty(),
            positionMs = positionMs,
            durationMs = durationMs,
            itemIds = items.map { it.id },
            itemTitles = items.map { it.title },
            itemSubtitles = items.map { e -> lib.podcast(e.podcastId)?.title.orEmpty() },
            activeItem = items.indexOfFirst { it.id == episode?.id },
            shuffle = false,
            icon = LightCarProtocol.ICON_PODCAST,
        )
    }

    fun onCommand(command: String, itemIndex: Int = -1) {
        if (!ready()) return
        val hub = ClearcastApp.player
        when (command) {
            LightCarProtocol.CMD_TOGGLE -> hub.toggle()
            LightCarProtocol.CMD_PLAY -> if (!hub.player.isPlaying) hub.toggle()
            LightCarProtocol.CMD_PAUSE -> if (hub.player.isPlaying) hub.toggle()
            LightCarProtocol.CMD_NEXT -> hub.skipBy(ClearcastApp.settings.v.skipForward)
            LightCarProtocol.CMD_PREVIOUS -> hub.skipBy(-ClearcastApp.settings.v.skipBack)
            LightCarProtocol.CMD_PLAY_ITEM -> libraryItems().getOrNull(itemIndex)?.let { hub.play(it) }
        }
    }

    private fun libraryItems(): List<Episode> = ClearcastApp.lib.myFeed().take(MAX_ITEMS)

    /** Nothing to serve while the app is moving its library between package names, or before startup. */
    private fun ready(): Boolean = runCatching {
        ClearcastApp.app
        Move.state == Move.State.NONE
    }.getOrDefault(false)
}
