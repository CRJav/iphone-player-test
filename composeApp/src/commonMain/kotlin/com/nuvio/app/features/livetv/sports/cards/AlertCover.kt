package com.nuvio.app.features.livetv.sports.cards

/**
 * Whether a card tells of a game's score, so the scoring alert stays out: one goal, one notice. A score counts from the
 * moment it is seen, because its card may wait a few seconds for the text of its play. Use from one thread.
 */
internal class AlertCover {
    private val cardAt = HashMap<String, Long>()
    private val onItsWay = HashMap<String, Long>()

    /** A score that will make a card, by the same rules the card is made by. */
    fun detected(gameId: String, nowMs: Long) {
        onItsWay[gameId] = nowMs
    }

    /** Its card (or that of an end) was handed to the queue. */
    fun offered(gameId: String, nowMs: Long) {
        onItsWay.remove(gameId)
        cardAt[gameId] = nowMs
    }

    /** No card after all: an alert asked for from now on shows again. */
    fun dropped(gameId: String) {
        onItsWay.remove(gameId)
    }

    /** [windowMs]: how long after its card an alert would still repeat it. */
    fun covers(gameId: String, nowMs: Long, windowMs: Long): Boolean =
        onItsWay[gameId]?.let { nowMs - it < ON_ITS_WAY_MS } == true || cardAt[gameId]?.let { nowMs - it < windowMs } == true

    fun clear() {
        cardAt.clear()
        onItsWay.clear()
    }

    companion object {
        /** Longer than the reader holds a score back; a card that never came must not keep alerts away. */
        const val ON_ITS_WAY_MS: Long = 10_000L
    }
}
