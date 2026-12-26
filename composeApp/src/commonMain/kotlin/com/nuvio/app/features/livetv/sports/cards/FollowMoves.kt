package com.nuvio.app.features.livetv.sports.cards

import com.nuvio.app.features.player.PlayerBusy

/* When Follow the action may change the channel by itself, and whose change a reported channel is. */

internal enum class FollowMove {
    NOT_NOW,
    /** Nothing in the way. */
    FREE,
    /** The followed channel stopped with an error: only that is in the way, and moving on is the cure. */
    AFTER_FAILURE
}

/**
 * Asked again right before every switch: the answers of a provider take a moment, and the viewer may have paused or opened
 * a menu. [viewerPaused]: an error doesn't end the viewer's pause. A provider closes a connection nobody reads from, and
 * moving on would start a video the viewer stopped.
 */
internal fun followMoveNow(
    busy: PlayerBusy?,
    channelFailed: Boolean,
    staying: Boolean,
    nowMs: Long,
    blockedUntilMs: Long,
    viewerPaused: Boolean = false
): FollowMove = when {
    staying || nowMs < blockedUntilMs -> FollowMove.NOT_NOW
    busy == null -> FollowMove.FREE
    busy == PlayerBusy.ERROR && channelFailed && !viewerPaused -> FollowMove.AFTER_FAILURE
    else -> FollowMove.NOT_NOW
}

/** This long on one game without another game's start or score, and Follow the action goes to the next one. */
internal const val FOLLOW_QUIET_MS: Long = 5 * 60_000L

/** The last part of [FOLLOW_QUIET_MS], in which the line says where it goes. */
internal const val FOLLOW_QUIET_ANNOUNCE_MS: Long = 15_000L

/** One tick (every second) counts for this much at most: more time went by only when the app didn't run. */
internal const val FOLLOW_QUIET_STEP_MS: Long = 3_000L

/**
 * The quiet time on the game being followed. Only the time between ticks that [count] adds up; [hold] at a tick where
 * something is in the way. The move is announced for the last [announceMs]. A [hold] or a gap in that part takes the
 * announcement back to its beginning, so a jump always comes after all of it. Use from one thread.
 */
internal class FollowQuiet(
    private val quietMs: Long = FOLLOW_QUIET_MS,
    private val announceMs: Long = FOLLOW_QUIET_ANNOUNCE_MS,
    private val stepMs: Long = FOLLOW_QUIET_STEP_MS
) {
    private var elapsedMs = 0L
    private var lastTickMs: Long? = null

    /** The game that is announced; null outside the announcement. */
    var nextGameId: String? = null
        private set

    /** When it goes there, as long as nothing gets in the way. */
    var switchAtMs: Long = 0L
        private set

    /** The time to announce the next game has come: pick one and [announce] it, or [restart] without one. */
    val mayAnnounce: Boolean get() = nextGameId == null && elapsedMs >= quietMs - announceMs

    /** The announcement is over: go. */
    val isOver: Boolean get() = nextGameId != null && elapsedMs >= quietMs

    fun restart() {
        elapsedMs = 0L
        lastTickMs = null
        nextGameId = null
    }

    fun hold(nowMs: Long) {
        lastTickMs = nowMs
        takeBack()
    }

    fun count(nowMs: Long) {
        val passed = lastTickMs?.let { (nowMs - it).coerceAtLeast(0L) } ?: 0L
        lastTickMs = nowMs
        if (passed > stepMs) takeBack()
        // Without an announcement it never gets past the point where that begins.
        val limit = if (nextGameId == null) quietMs - announceMs else quietMs
        elapsedMs = minOf(elapsedMs + minOf(passed, stepMs), limit)
        if (nextGameId != null) switchAtMs = nowMs + quietMs - elapsedMs
    }

    fun announce(gameId: String, nowMs: Long) {
        nextGameId = gameId
        switchAtMs = nowMs + quietMs - elapsedMs
    }

    private fun takeBack() {
        nextGameId = null
        elapsedMs = minOf(elapsedMs, quietMs - announceMs)
    }
}

private const val FOOTBALL_LATE_SECONDS = 2 * 60
private const val HOCKEY_LATE_SECONDS_LEFT = 2 * 60
private const val SOCCER_LATE_MINUTE = 88

/** Innings before extra innings. */
private fun regularInnings(leagueId: String): Int = when (leagueId) {
    "baseball/college-softball" -> 7
    "baseball/llb" -> 6
    else -> 9
}

/**
 * The end of a game, which Follow the action doesn't leave because it is quiet elsewhere: the last 2:00 of football and
 * hockey, the clutch window of basketball whatever the margin, soccer from the 88th minute, and any overtime or extra
 * innings. An unknown period or clock is not late, and neither is any other sport.
 */
internal fun followLateWindow(game: CardGame): Boolean {
    val period = game.period
    val clock = game.clockSeconds
    return when (game.sportKey) {
        "football" -> lateInLastPeriod(game.leagueId, period, clock, FOOTBALL_LATE_SECONDS)
        "hockey" -> lateInLastPeriod(game.leagueId, period, clock, HOCKEY_LATE_SECONDS_LEFT)
        "basketball" -> basketballClutchWindow(game.leagueId, period, clock?.toDouble())
        // Its clock counts up and goes on in extra time.
        "soccer" -> clock != null && clock >= SOCCER_LATE_MINUTE * 60
        "baseball" -> period != null && period > regularInnings(game.leagueId)
        else -> false
    }
}

private fun lateInLastPeriod(leagueId: String, period: Int?, clockSeconds: Int?, lateSeconds: Int): Boolean {
    val last = cardRegulationPeriods(leagueId)
    if (period == null || period < last) return false
    return period > last || (clockSeconds != null && clockSeconds <= lateSeconds)
}

internal enum class ChannelReport {
    /** Follow the action's own channel, or the one it is just leaving. */
    OWN,
    /** The player moved to a backup feed by itself: still the followed game. */
    BACKUP,
    /** The viewer chose another channel. */
    VIEWER
}

/**
 * The channel Follow the action is on. [goTo] before a switch, so the reports it causes are its own; [stayed] when the
 * switch was not made. The player counts the changes the viewer makes ([report]'s `viewerChanges`): that is what tells
 * a zap from the player's own backup feed. Use from one thread.
 */
internal class FollowChannel(key: String, private var viewerChanges: Int) {
    var key: String = key
        private set
    private var leaving: String? = null
    private var viewerChoseAt: Long? = null

    fun goTo(next: String) {
        if (next == key) return
        // Only made when the viewer isn't choosing: a choice of before that didn't work out has no say in it.
        viewerChoseAt = null
        leaving = key
        key = next
    }

    fun stayed() {
        key = leaving ?: return
        leaving = null
    }

    /** The viewer picked another channel a moment ago and it may not play yet: nothing else may take its place. */
    fun viewerIsChoosing(viewerChanges: Int, nowMs: Long): Boolean =
        viewerChanges != this.viewerChanges || viewerChoseAt?.let { nowMs - it < VIEWER_CHANGE_MS } == true

    fun report(reported: String, viewerChanges: Int, nowMs: Long): ChannelReport {
        if (viewerChanges != this.viewerChanges) {
            this.viewerChanges = viewerChanges
            viewerChoseAt = nowMs
        }
        if (reported == key) {
            leaving = null
            return ChannelReport.OWN
        }
        // The choice is counted at the press, the channel reported once its link is there.
        if (viewerChoseAt?.let { nowMs - it < VIEWER_CHANGE_MS } == true) return ChannelReport.VIEWER
        if (reported == leaving) return ChannelReport.OWN
        key = reported
        leaving = null
        return ChannelReport.BACKUP
    }

    companion object {
        const val VIEWER_CHANGE_MS: Long = 20_000L
    }
}
