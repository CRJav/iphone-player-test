package com.nuvio.app.features.livetv.sports.cards

/**
 * How many play-list requests the cards may make, over all games together: [perRound] in one round and [perMinute] in any
 * minute. [pick] says whose turn it is, [take] is asked before every request, [read] notes that a game had its turn.
 * Use from one thread.
 */
internal class PlayListBudget(private val perRound: Int = PLAY_REQUESTS_PER_ROUND, private val perMinute: Int = PLAY_REQUESTS_PER_MINUTE) {
    private val sentAt = ArrayList<Long>()
    private val readAt = HashMap<String, Long>()
    private var leftInRound = perRound

    private fun leftInMinute(nowMs: Long): Int {
        sentAt.removeAll { nowMs - it >= MINUTE_MS }
        return perMinute - sentAt.size
    }

    /**
     * Begins a round: the games to read in it, best first, no more than there are requests for. Games of teams you follow
     * go first, in both groups the one read longest ago. One place is kept for the other games, or many followed ones
     * would keep them out for good.
     */
    fun pick(games: List<CardGame>, isFollowed: (CardGame) -> Boolean, nowMs: Long): List<CardGame> {
        leftInRound = perRound
        val room = minOf(perRound, leftInMinute(nowMs))
        if (room <= 0) return emptyList()
        val (mine, others) = games.sortedBy { readAt[it.id] ?: 0L }.partition(isFollowed)
        val first = mine.take(if (others.isEmpty() || room == 1) room else room - 1)
        return first + others.take(room - first.size)
    }

    /** Whether one more request may go out now; it counts at once. */
    fun take(nowMs: Long): Boolean {
        if (leftInRound <= 0 || leftInMinute(nowMs) <= 0) return false
        leftInRound--
        sentAt += nowMs
        return true
    }

    /** [gameId] had its turn: it is up to date, or its request failed. One cut off halfway is not noted and goes on first. */
    fun read(gameId: String, nowMs: Long) {
        readAt[gameId] = nowMs
    }

    /** Whether [gameId] had its turn within the last minute: one that waits longer can't be relied on for a card. */
    fun readLately(gameId: String, nowMs: Long): Boolean = readAt[gameId]?.let { nowMs - it < MINUTE_MS } == true

    /** Forgets the games not in [gameIds], never the requests made: they count for their minute whatever happens. */
    fun forgetExcept(gameIds: Set<String>) {
        readAt.keys.retainAll(gameIds)
    }

    private companion object {
        const val MINUTE_MS = 60_000L
    }
}

internal const val PLAY_REQUESTS_PER_ROUND: Int = 8
internal const val PLAY_REQUESTS_PER_MINUTE: Int = 24
