package com.nuvio.app.features.livetv.sports.cards

/*
 * Follow the action: which game to move to and when. The caller plays the channels, and it alone knows when a switch is
 * out of the question (paused, a menu open, Multiview, a recording, no free stream, see [StreamGuard]).
 */

/** The least time on one game before Follow the action moves on. */
internal const val FOLLOW_DWELL_MS: Long = 60_000L

/**
 * The game being followed and the [dwellMs] rule. [start] when a game begins to play. [onEvent] and [tick] hand out the
 * event to switch to and reserve its place at once: its game becomes the current one and the time starts again, so a second
 * event in the same read can only wait. [release] takes that back when the switch could not be made. An event inside the
 * time is kept as pending, the newest one wins, until [tick] finds the time over. A basket only Follow the action goes to
 * ([CardEvent.followOnly]) waits only when nothing else does, and any other event takes its place.
 *
 * Only the start of another game or a score in it switches. A big play doesn't, and neither does a final: when the
 * followed game itself ends, the caller queues [followFallbackEvent]. Use from one thread.
 */
internal class FollowState(private val dwellMs: Long = FOLLOW_DWELL_MS) {
    private var priorGameId: String? = null
    private var priorAllowedAt: Long = 0L

    /** The game being followed; null when Follow the action is off. */
    var currentGameId: String? = null
        private set

    /** The event that is waiting for the time to be over. */
    var pending: CardEvent? = null
        private set

    /** When the next switch is allowed. */
    var allowedAtMs: Long = 0L
        private set

    fun start(gameId: String, nowMs: Long) {
        currentGameId = gameId
        allowedAtMs = nowMs + dwellMs
        pending = null
        priorGameId = null
    }

    fun stop() {
        currentGameId = null
        pending = null
        priorGameId = null
    }

    /** Milliseconds until a switch is allowed; 0 when it is allowed now. */
    fun remainingMs(nowMs: Long): Long = (allowedAtMs - nowMs).coerceAtLeast(0L)

    private fun reserve(event: CardEvent, nowMs: Long): CardEvent {
        priorGameId = currentGameId
        priorAllowedAt = allowedAtMs
        currentGameId = event.gameId
        allowedAtMs = nowMs + dwellMs
        pending = null
        return event
    }

    /** The event to switch to now (its place is reserved), or null (kept as pending when it came too soon). */
    fun onEvent(event: CardEvent, nowMs: Long): CardEvent? {
        if (currentGameId == null || event.gameId == currentGameId) return null
        if (event.kind == CardKind.FINAL || event.kind == CardKind.BIG_PLAY) return null
        if (event.followOnly && pending?.followOnly == false) return null
        if (remainingMs(nowMs) > 0L) {
            waitNewest(event)
            return null
        }
        return reserve(event, nowMs)
    }

    /** Keeps [event] as pending when nothing else is, or only a basket it may replace. */
    fun queueIfEmpty(event: CardEvent) {
        if (event.kind == CardKind.BIG_PLAY) return
        val free = pending?.let { it.followOnly && !event.followOnly } ?: true
        if (currentGameId != null && free && event.gameId != currentGameId) pending = event
    }

    /** One whose channel had to be looked for, or that was held back for the video, may come after a newer one. */
    private fun waitNewest(event: CardEvent) {
        val waiting = pending
        val replaces = when {
            waiting == null -> true
            waiting.followOnly != event.followOnly -> waiting.followOnly
            else -> waiting.atMs <= event.atMs
        }
        if (replaces) pending = event
    }

    /** [event] waits, in place of an older one: what the small window can't go to yet. */
    fun keep(event: CardEvent) {
        if (currentGameId == null || event.gameId == currentGameId) return
        if (event.kind == CardKind.FINAL || event.kind == CardKind.BIG_PLAY) return
        waitNewest(event)
    }

    /** The waiting event once the time is over (its place is reserved), else null. */
    fun tick(nowMs: Long): CardEvent? {
        val waiting = pending ?: return null
        if (currentGameId == null || remainingMs(nowMs) > 0L) return null
        return reserve(waiting, nowMs)
    }

    /** Drops the waiting event when it is this very object (the caller's own fallback); any other one stays. */
    fun dropPending(event: CardEvent) {
        if (pending === event) pending = null
    }

    /**
     * Moves to [gameId] by choice: Next game, a card that was tapped, the way back from it, or another game after a channel
     * failed. The time starts again; a waiting event is kept, unless it is about [gameId] itself.
     */
    fun moveTo(gameId: String, nowMs: Long) {
        if (currentGameId == null) return
        currentGameId = gameId
        allowedAtMs = nowMs + dwellMs
        priorGameId = null
        if (pending?.gameId == gameId) pending = null
    }

    /** The reserved switch could not be made: the previous game and its time are back. */
    fun release() {
        val prior = priorGameId ?: return
        currentGameId = prior
        allowedAtMs = priorAllowedAt
        priorGameId = null
    }

    /** The reserved switch was made. */
    fun switched() {
        priorGameId = null
    }
}

/**
 * Live games in the order to try them, for the start and for every move: those of teams you follow, then by the order of the
 * leagues ([rank]). Within a league the close and late ones, the other close ones, the rest and last the decided ones
 * ([followCloseness]); then the one that scored or started last ([CardTracker.lastEventAt]), the latest start, the id.
 */
internal fun followStartOrder(liveGames: List<CardGame>, lastEventAt: Map<String, Long>, rank: FollowRank = FollowRank()): List<CardGame> =
    liveGames.sortedWith(
        compareByDescending<CardGame> { rank.isFollowed(it) }
            .thenBy { rank.place(it.leagueId) }
            .thenBy { followCloseness(it) }
            .thenByDescending { lastEventAt[it.id] ?: 0L }
            .thenByDescending { it.startMs }
            .thenBy { it.id }
    )

/**
 * The games "Next game" and the move after a quiet time try, best first: [followStartOrder] of the other live games, with the ones already left this way
 * ([left], oldest first) at the end, so every live game comes up once before one repeats.
 */
internal fun followNextOrder(
    liveGames: List<CardGame>, lastEventAt: Map<String, Long>, currentGameId: String?, left: List<String>, rank: FollowRank = FollowRank()
): List<CardGame> {
    val others = liveGames.filter { it.id != currentGameId }
    val byId = others.associateBy { it.id }
    return followStartOrder(others.filter { it.id !in left }, lastEventAt, rank) + left.mapNotNull { byId[it] }
}

/** [left] after "Next game" or a switch by itself moved from [from] to [to]: [from] is the newest, [to] is gone from it, nothing is in it twice. */
internal fun followLeftAfter(left: List<String>, from: String?, to: String): List<String> =
    left.filter { it != to && it != from }.distinct() + listOfNotNull(from).filter { it != to }

/** Where to go when the followed game ended and nothing is waiting: the best other live game, as a start; null when there is none. */
internal fun followFallbackEvent(liveGames: List<CardGame>, currentGameId: String?, lastEventAt: Map<String, Long>, nowMs: Long, rank: FollowRank = FollowRank()): CardEvent? =
    followStartOrder(liveGames.filter { it.id != currentGameId }, lastEventAt, rank).firstOrNull()
        ?.let { CardEvent(CardKind.START, CardWord.START, it, nowMs) }

/** "0:48" on the line of Follow the action. Rounded up, so it says 0:00 only when it is over. */
internal fun followCountdown(remainingMs: Long): String {
    val seconds = (remainingMs.coerceAtLeast(0L) + 999L) / 1000L
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}

/** Whether [event] is the end of the followed game. Ask it for the events of every league: tapping a card can move Follow the action to a league it doesn't run. */
internal fun followedGameEnded(event: CardEvent, followGameId: String?): Boolean =
    followGameId != null && event.kind == CardKind.FINAL && event.gameId == followGameId

/** Follow the action was put back on a game that is over by now (or gone from the feed): it moves on. */
internal fun followReturnedGameOver(game: CardGame?): Boolean = game?.state != CardGameState.LIVE

// ---- Cards while following ----

/**
 * Whether a card is held back because Follow the action runs the event's league ([leagueRun]): it switches to the action
 * itself. A big play never makes it switch, so that card may show when [bigPlaysWhileFollowing] is on.
 */
internal fun followHoldsBackCard(following: Boolean, leagueRun: Boolean, kind: CardKind, bigPlaysWhileFollowing: Boolean): Boolean =
    following && leagueRun && !(bigPlaysWhileFollowing && kind == CardKind.BIG_PLAY)

/** Tapping a card doesn't turn Follow the action off: it moves along to that game. (A final has no channel to go to.) */
internal fun cardTapKeepsFollow(following: Boolean, kind: CardKind): Boolean = following && kind != CardKind.FINAL

/**
 * A score in another game that Follow the action can't switch to yet gets a card after all, saying when it will: that
 * moment ([allowedAtMs]). Null (no card) for any other event, and for a score it switches to at once.
 */
internal fun heldScoreCard(kind: CardKind, nowMs: Long, allowedAtMs: Long): Long? =
    allowedAtMs.takeIf { kind == CardKind.SCORE && it > nowMs }

/**
 * The same moment for the line on a held card that is on screen, asked again as things change: only while the game of the
 * card is still the one Follow the action waits to switch to. A newer score may have taken its place; the card then stays,
 * without the line.
 */
internal fun heldScoreLine(kind: CardKind, following: Boolean, nowMs: Long, allowedAtMs: Long, pendingGameId: String?, eventGameId: String): Long? =
    if (following && pendingGameId == eventGameId) heldScoreCard(kind, nowMs, allowedAtMs) else null

/**
 * Whether a channel the player reports ends Follow the action: any channel other than its own does (the viewer changed
 * channel, opened a film, a reminder took over). Set [followChannel] before a switch it makes itself, so that never counts.
 */
internal fun <K> followEndsOnReport(following: Boolean, followChannel: K?, reported: K?): Boolean =
    following && followChannel != reported

// ---- Channels that fail ----

/** How long a channel that failed for a game is skipped. */
internal const val FAILED_PICK_TTL_MS: Long = 30 * 60_000L

/**
 * The channels that failed to play for each game, kept in memory: an automatic pick skips them for [FAILED_PICK_TTL_MS],
 * until the game is over ([clear]) or the viewer picks one by hand ([forgive]). Use from one thread.
 */
internal class FailedPicks<K> {
    private val failedAt = HashMap<String, HashMap<K, Long>>()

    fun mark(gameId: String, channel: K, nowMs: Long) {
        failedAt.getOrPut(gameId) { HashMap() }[channel] = nowMs
    }

    /** The channels to skip for [gameId] now; the ones past their time are forgotten. */
    fun failed(gameId: String, nowMs: Long): Set<K> {
        val ofGame = failedAt[gameId] ?: return emptySet()
        val current = ofGame.filterValues { nowMs - it < FAILED_PICK_TTL_MS }
        if (current.isEmpty()) failedAt.remove(gameId) else if (current.size < ofGame.size) failedAt[gameId] = HashMap(current)
        return current.keys.toSet()
    }

    fun forgive(gameId: String, channel: K) {
        failedAt[gameId]?.remove(channel)
    }

    fun clear(gameId: String) {
        failedAt.remove(gameId)
    }
}

internal const val FOLLOW_FAILURE_LIMIT: Int = 3
internal const val FOLLOW_FAILURE_WINDOW_MS: Long = 60_000L

/**
 * Channels that failed one after the other: [limit] of them inside [windowMs] mean that something else is wrong than one
 * dead channel (the provider's connection limit, the network), so Follow the action stops and doesn't walk through every
 * channel. Use from one thread.
 */
internal class FailureStreak<K>(private val limit: Int = FOLLOW_FAILURE_LIMIT, private val windowMs: Long = FOLLOW_FAILURE_WINDOW_MS) {
    private class Failure<K>(val atMs: Long, val gameId: String, val channel: K)

    private val failures = ArrayList<Failure<K>>()

    /** The games and channels of the streak when this failure completes one (and a new streak begins), else null. Those channels are not to blame: don't keep them in [FailedPicks]. */
    fun record(nowMs: Long, gameId: String, channel: K): List<Pair<String, K>>? {
        failures.removeAll { nowMs - it.atMs >= windowMs }
        failures.add(Failure(nowMs, gameId, channel))
        if (failures.size < limit) return null
        val streak = failures.map { it.gameId to it.channel }
        failures.clear()
        return streak
    }

    fun clear() {
        failures.clear()
    }
}
