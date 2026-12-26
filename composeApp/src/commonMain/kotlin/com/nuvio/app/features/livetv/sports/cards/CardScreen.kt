package com.nuvio.app.features.livetv.sports.cards

/**
 * Time on screen for [queue]'s card: only the time it could be seen counts, so a card doesn't run out behind the
 * player's controls. One that stayed hidden longer than a card may wait is old news and goes. The caller calls
 * [advance] about every second and whenever what it passes changes. Use from one thread.
 */
internal class CardScreen(private val queue: CardQueue) {
    private var card: CardEvent? = null
    private var showForMs: Long = 0L
    private var seenMs: Long = 0L
    private var hiddenMs: Long = 0L
    private var lastMs: Long = 0L

    /** True when what is on screen changed. [visible]: whether a card could be seen since the last call. */
    fun advance(nowMs: Long, visible: Boolean, playingGameId: String?, skip: (CardEvent) -> Boolean): Boolean {
        val shown = queue.current
        if (shown == null) {
            val changed = queue.tick(nowMs, playingGameId, skip)
            follow(nowMs)
            return changed
        }
        if (shown !== card) {
            follow(nowMs)
        } else {
            val passed = (nowMs - lastMs).coerceAtLeast(0L)
            lastMs = nowMs
            if (visible) {
                seenMs += passed
                hiddenMs = 0L
            } else {
                hiddenMs += passed
            }
        }
        val over = shown.gameId == playingGameId || skip(shown) || seenMs >= showForMs || hiddenMs > cardMaxWaitMs(showForMs)
        if (!over) return false
        queue.dismiss(nowMs, playingGameId, skip)
        follow(nowMs)
        return true
    }

    private fun follow(nowMs: Long) {
        card = queue.current
        showForMs = queue.showMs
        seenMs = 0L
        hiddenMs = 0L
        lastMs = nowMs
    }
}
