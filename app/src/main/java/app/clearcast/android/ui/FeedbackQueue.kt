package app.clearcast.android.ui

/** Undo offers are FIFO. Their lifetime begins when visible, never while waiting behind another offer. */
internal class FeedbackQueue {
    data class Entry(val id: Long, val text: String, val seconds: Long,
                     val actionLabel: String?, val onAction: (() -> Unit)?, val onExpire: (() -> Unit)?) {
        val protected get() = actionLabel != null && onAction != null
    }
    var active: Entry? = null
        private set
    private val offers = ArrayDeque<Entry>()
    private var notice: Entry? = null
    private var nextId = 0L

    fun show(text: String, seconds: Long, label: String?, action: (() -> Unit)?, expire: (() -> Unit)?) {
        val entry = Entry(++nextId, text, seconds.coerceAtLeast(1), label, action, expire)
        if (entry.protected) {
            // A stale informational toast should not reappear after the newer action.
            notice = null
            if (active?.protected == true) offers.addLast(entry) else active = entry
        } else if (active?.protected == true) notice = entry else active = entry
    }
    private fun advance() {
        active = if (offers.isNotEmpty()) offers.removeFirst() else notice.also { notice = null }
    }
    fun expire(id: Long) {
        val entry = active?.takeIf { it.id == id } ?: return
        advance()
        entry.onExpire?.invoke()
    }
    fun runAction() {
        val entry = active?.takeIf { it.protected } ?: return
        advance()
        entry.onAction?.invoke()
    }
    fun dismissNotice() { if (active?.protected != true) advance() }
    /** Activity stop commits all outstanding destructive work exactly once, matching the existing lifecycle. */
    fun finishActions() {
        val pending = listOfNotNull(active).filter { it.protected } + offers.toList()
        active = null
        offers.clear()
        notice = null
        pending.forEach { it.onExpire?.invoke() }
    }
}
