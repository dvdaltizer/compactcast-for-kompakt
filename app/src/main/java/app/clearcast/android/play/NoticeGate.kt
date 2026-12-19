package app.clearcast.android.play

/** A visible offer owns one deadline. Cancellation consumes it permanently; no resumed countdowns. */
class NoticeGate {
    data class Ticket(val id: Long, val episode: String)
    var current: Ticket? = null
        private set
    private var serial = 0L
    private var deadline: Long? = null
    fun offer(episode: String): Ticket = Ticket(++serial, episode).also { current = it; deadline = null }
    fun begin(id: Long, now: Long): Boolean {
        if (current?.id != id) return false
        if (deadline == null) deadline = now + 5_000
        return true
    }
    fun remaining(id: Long, now: Long): Int? = if (current?.id == id) deadline?.let { ((it - now).coerceAtLeast(0) + 999).div(1000).toInt() } else null
    fun consume(id: Long, episode: String, now: Long, resumed: Boolean, manual: Boolean): Boolean {
        if (!resumed || current?.id != id || current?.episode != episode || deadline == null) return false
        if (!manual && now < deadline!!) return false
        cancel(id)
        return true
    }
    fun cancel(id: Long? = null) { if (id == null || current?.id == id) { current = null; deadline = null } }
}
