package app.clearcast.android.car

import android.os.Bundle

/**
 * Light Car app protocol, version 1 (https://github.com/jbriones95/light-car).
 *
 * Light Car (the Light Phone III Android Auto bridge) discovers installed apps that export a
 * bound service with the [ACTION_APP] intent filter and the protocol/kind meta-data, binds it
 * and swaps [Messenger] messages with it. The string values are the on-wire contract and must
 * stay stable.
 */
object LightCarProtocol {
    /** Package allowed to drive the exported app protocol service. */
    const val HOST_PACKAGE_NAME = "dev.jbrio.lightcar"
    const val ACTION_APP = "dev.jbrio.lightcar.action.APP"
    const val META_PROTOCOL = "dev.jbrio.lightcar.protocol"
    const val META_KIND = "dev.jbrio.lightcar.kind"
    const val PROTOCOL_VERSION = 1

    const val KIND_MEDIA = "MEDIA"

    const val MSG_STATE_REQUEST = 1
    const val MSG_STATE_REPLY = 2
    const val MSG_COMMAND = 3

    const val KEY_READY = "ready"
    const val KEY_STATUS = "status"
    const val KEY_TITLE = "title"
    const val KEY_SUBTITLE = "subtitle"
    const val KEY_ALBUM = "album"
    const val KEY_PLAYING = "playing"
    const val KEY_BUFFERING = "buffering"
    const val KEY_HAS_QUEUE = "has_queue"
    const val KEY_POSITION_MS = "position_ms"
    const val KEY_DURATION_MS = "duration_ms"
    const val KEY_ERROR = "error"
    const val KEY_COMMAND = "command"
    const val KEY_ITEM_IDS = "item_ids"
    const val KEY_ITEM_TITLES = "item_titles"
    const val KEY_ITEM_SUBTITLES = "item_subtitles"
    const val KEY_ACTIVE_ITEM = "active_item"
    const val KEY_SHUFFLE = "shuffle"
    const val KEY_ICON = "icon"
    const val KEY_ITEM_INDEX = "item_index"

    const val ICON_PODCAST = "podcast"

    const val CMD_TOGGLE = "toggle"
    const val CMD_PLAY = "play"
    const val CMD_PAUSE = "pause"
    const val CMD_NEXT = "next"
    const val CMD_PREVIOUS = "previous"
    const val CMD_PLAY_ITEM = "play_item"
    const val CMD_SHUFFLE = "shuffle"
}

/** State a Light Car protocol app returns for the projected screen. */
data class LightCarAppState(
    val ready: Boolean = false,
    val status: String = "",
    val title: String = "",
    val subtitle: String = "",
    val album: String = "",
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val hasQueue: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val error: String = "",
    val itemIds: List<String> = emptyList(),
    val itemTitles: List<String> = emptyList(),
    val itemSubtitles: List<String> = emptyList(),
    val activeItem: Int = -1,
    val shuffle: Boolean = false,
    val icon: String = "",
) {
    fun toBundle(): Bundle = Bundle().apply {
        putBoolean(LightCarProtocol.KEY_READY, ready)
        putString(LightCarProtocol.KEY_STATUS, status)
        putString(LightCarProtocol.KEY_TITLE, title)
        putString(LightCarProtocol.KEY_SUBTITLE, subtitle)
        putString(LightCarProtocol.KEY_ALBUM, album)
        putBoolean(LightCarProtocol.KEY_PLAYING, playing)
        putBoolean(LightCarProtocol.KEY_BUFFERING, buffering)
        putBoolean(LightCarProtocol.KEY_HAS_QUEUE, hasQueue)
        putLong(LightCarProtocol.KEY_POSITION_MS, positionMs)
        putLong(LightCarProtocol.KEY_DURATION_MS, durationMs)
        putString(LightCarProtocol.KEY_ERROR, error)
        putStringArrayList(LightCarProtocol.KEY_ITEM_IDS, ArrayList(itemIds))
        putStringArrayList(LightCarProtocol.KEY_ITEM_TITLES, ArrayList(itemTitles))
        putStringArrayList(LightCarProtocol.KEY_ITEM_SUBTITLES, ArrayList(itemSubtitles))
        putInt(LightCarProtocol.KEY_ACTIVE_ITEM, activeItem)
        putBoolean(LightCarProtocol.KEY_SHUFFLE, shuffle)
        putString(LightCarProtocol.KEY_ICON, icon)
    }
}
