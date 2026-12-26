package com.nuvio.app.features.livetv.sports.cards

/** "Time on screen" choices, in seconds. */
internal val CARD_SHOW_SECONDS: List<Int> = listOf(5, 7, 10, 15, 20, 30)

/** How long a card stays up unless chosen otherwise, in seconds. */
internal const val CARD_SHOW_DEFAULT_SECONDS: Int = 15

/** Most cards one game may have waiting at once. */
internal const val CARD_MAX_WAITING_PER_GAME: Int = 4

/** A waiting card is old news this long past its due time (at least, see [cardMaxWaitMs]). */
internal const val CARD_MAX_WAIT_MS: Long = 30_000L

/** Slack for the caller's timer, so a card isn't dropped for a late tick. */
private const val TICK_SLACK_MS: Long = 1_000L

/** The longest a card may wait past its due time: 30 s, or twice the time on screen when that is longer, so that two cards due together both show. */
internal fun cardMaxWaitMs(showMs: Long): Long = maxOf(CARD_MAX_WAIT_MS, 2 * showMs) + TICK_SLACK_MS

/**
 * How long to hold back a card. [scoreDelayMs] is the app's one score delay; there is no second setting for cards.
 *  - No live channel playing (nothing, a film, a recording): 0, there is no picture that runs behind.
 *  - A game other than the one watched: 0, so tapping the card is in time to see the play.
 *  - The game watched, or the watched game unknown (a channel that can't be tied to one game): the delay, because not
 *    giving a score away is the safe side. A card whose own game is unknown waits too.
 */
internal fun cardDelayMs(scoreDelayMs: Long, liveChannelPlaying: Boolean, watchedGameId: String?, eventGameId: String?): Long = when {
    scoreDelayMs <= 0L || !liveChannelPlaying -> 0L
    watchedGameId == null || eventGameId == null -> scoreDelayMs
    eventGameId == watchedGameId -> scoreDelayMs
    else -> 0L
}

/**
 * One card on screen at a time. A card is due its delay after the event ([CardEvent.atMs]; no delay: at once), shows the
 * event's own data, and stays [showMs] from the moment it appears. Waiting cards show by [cardRank], then in the order
 * they came, and are dropped [cardMaxWaitMs] past their due time. No card for the game that is playing and none that
 * `skip` refuses (the games Follow the action looks after, see [followHoldsBackCard]): both are asked when the card would
 * appear, not when the event was seen. The time is always passed in. Use from one thread.
 */
internal class CardQueue(
    /** How long a card stays; a change counts from the next card to appear. */
    var showMs: Long = CARD_SHOW_DEFAULT_SECONDS * 1_000L
) {
    private class Waiting(val event: CardEvent, val dueAt: Long)

    private var shownAt: Long = 0L
    private var shownFor: Long = showMs
    private val waiting = ArrayList<Waiting>()

    /** The card on screen, or null. */
    var current: CardEvent? = null
        private set

    val waitingCount: Int get() = waiting.size

    /** Takes a new event; true when what is on screen changed. */
    fun offer(
        event: CardEvent,
        nowMs: Long,
        playingGameId: String?,
        delayMs: Long = 0L,
        skip: (CardEvent) -> Boolean = { false }
    ): Boolean {
        if (event.gameId == playingGameId) return false
        // The delay counts from the play itself when the feed gave its time; a moment already past means now.
        val dueAt = if (delayMs <= 0L) nowMs else maxOf(nowMs, event.atMs + delayMs)
        waiting.add(Waiting(event, dueAt))
        dropOverCap(event.gameId)
        if (current != null) return false
        return promote(nowMs, playingGameId, skip)
    }

    /** A final or a start is never dropped for the cap: the oldest of the least important score or play cards goes. */
    private fun dropOverCap(gameId: String) {
        val ofGame = waiting.filter { it.event.gameId == gameId }
        if (ofGame.size <= CARD_MAX_WAITING_PER_GAME) return
        val droppable = ofGame.filter { it.event.kind == CardKind.SCORE || it.event.kind == CardKind.BIG_PLAY }.ifEmpty { ofGame }
        val worst = droppable.maxOf { cardRank(it.event) }
        waiting.remove(droppable.first { cardRank(it.event) == worst })
    }

    /** Closes the card once its time is up (or its game is now the one playing) and shows the next due one; true when what is on screen changed. */
    fun tick(nowMs: Long, playingGameId: String?, skip: (CardEvent) -> Boolean = { false }): Boolean {
        val shown = current ?: return promote(nowMs, playingGameId, skip)
        if (shown.gameId != playingGameId && nowMs - shownAt < shownFor) return false
        current = null
        promote(nowMs, playingGameId, skip)
        return true
    }

    /** Swiped away: closes the card on screen, the next due one shows. */
    fun dismiss(nowMs: Long, playingGameId: String?, skip: (CardEvent) -> Boolean = { false }): Boolean {
        if (current == null) return false
        current = null
        promote(nowMs, playingGameId, skip)
        return true
    }

    fun clear() {
        current = null
        waiting.clear()
    }

    /** Drops the waiting cards (never the one on screen) that [predicate] accepts; how many. */
    fun removeWaiting(predicate: (CardEvent) -> Boolean): Int {
        val before = waiting.size
        waiting.removeAll { predicate(it.event) }
        return before - waiting.size
    }

    /** Milliseconds until something changes by itself (the card closes, or the first waiting one is due); null when nothing will. */
    fun msUntilNextChange(nowMs: Long): Long? {
        if (current != null) return (shownAt + shownFor - nowMs).coerceAtLeast(0L)
        val due = waiting.minOfOrNull { it.dueAt } ?: return null
        return (due - nowMs).coerceAtLeast(0L)
    }

    /** Shows the best waiting card that is due and may show; true when one now shows. */
    private fun promote(nowMs: Long, playingGameId: String?, skip: (CardEvent) -> Boolean): Boolean {
        val maxWait = cardMaxWaitMs(showMs)
        waiting.removeAll { nowMs - it.dueAt > maxWait }
        while (true) {
            // minByOrNull keeps the first of equals, so equal ranks show in the order they came.
            val next = waiting.filter { it.dueAt <= nowMs }.minByOrNull { cardRank(it.event) } ?: return false
            waiting.remove(next)
            if (next.event.gameId == playingGameId || skip(next.event)) continue
            current = next.event
            shownFor = showMs
            shownAt = nowMs
            return true
        }
    }
}
