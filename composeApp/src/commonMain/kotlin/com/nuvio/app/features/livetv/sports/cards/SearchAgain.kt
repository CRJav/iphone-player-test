package com.nuvio.app.features.livetv.sports.cards

/** When a game's channels may be looked for again. [begin] before a search, then what became of it. Use from one thread. */
internal class SearchAgain {
    private val notBefore = HashMap<String, Long>()

    /** False: it was searched lately, or is being searched now. A search that ran counts for [AFTER_SEARCH_MS], whatever it found. */
    fun begin(gameId: String, nowMs: Long): Boolean {
        notBefore.values.removeAll { nowMs >= it }
        if (gameId in notBefore) return false
        notBefore[gameId] = nowMs + AFTER_SEARCH_MS
        return true
    }

    /** Whether [begin] would say yes. */
    fun may(gameId: String, nowMs: Long): Boolean = notBefore[gameId]?.let { nowMs >= it } != false

    /** It could not be done (the channels or the guide are still loading): soon again. */
    fun failed(gameId: String, nowMs: Long) {
        notBefore[gameId] = nowMs + AFTER_FAILURE_MS
    }

    /** It was called off: nothing is known, so nothing waits. */
    fun cancelled(gameId: String) {
        notBefore.remove(gameId)
    }

    companion object {
        const val AFTER_SEARCH_MS: Long = 30 * 60_000L
        const val AFTER_FAILURE_MS: Long = 30_000L
    }
}
