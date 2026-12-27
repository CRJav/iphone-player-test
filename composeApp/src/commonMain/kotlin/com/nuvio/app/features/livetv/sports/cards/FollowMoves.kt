package com.nuvio.app.features.livetv.sports.cards

import com.nuvio.app.features.livetv.sports.SportsSettings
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

/** Why Follow the action isn't moving by itself now, for the line in the player and the log. */
internal enum class FollowHold {
    PAUSED,
    /** The player's controls or a menu are open. */
    CONTROLS_OPEN,
    /** The viewer locked the player's controls. */
    CONTROLS_LOCKED,
    /** The end of the game ([followLateWindow]). With Hide scores on it is shown and logged as [WAITING]. */
    CLOSE_FINISH,
    STREAMS_IN_USE,
    STREAMS_UNKNOWN,
    RECORDING,
    NO_OTHER_GAME,
    /** Moving after a quiet time is switched off. */
    QUIET_MOVES_OFF,
    /** A channel or a provider refused, and it waits a little. */
    AFTER_FAILURE,
    WATCH_PARTY,
    /** In the small window only: [AWAY_SWITCHES_AN_HOUR] switches within the hour. */
    HOUR_LIMIT,
    /** In the small window only: in other apps for longer than [AWAY_MAX_MS]. */
    LONG_AWAY,
    /** In the small window only. */
    PHONE_LOCKED,
    /** The player loads, the viewer is choosing, the window is open: nothing worth a word. */
    WAITING
}

/** What the player's own reason means for Follow the action. */
internal fun followHoldOf(busy: PlayerBusy): FollowHold = when (busy) {
    PlayerBusy.PAUSED -> FollowHold.PAUSED
    PlayerBusy.PANEL_OPEN, PlayerBusy.CONTROLS_VISIBLE -> FollowHold.CONTROLS_OPEN
    PlayerBusy.LOCKED -> FollowHold.CONTROLS_LOCKED
    PlayerBusy.WATCH_PARTY -> FollowHold.WATCH_PARTY
    PlayerBusy.ERROR -> FollowHold.AFTER_FAILURE
    PlayerBusy.APP_IN_BACKGROUND, PlayerBusy.PICTURE_IN_PICTURE, PlayerBusy.ENDED, PlayerBusy.LOADING -> FollowHold.WAITING
}

/** The last part of the quiet time, in which the line says where it goes. */
internal const val FOLLOW_QUIET_ANNOUNCE_MS: Long = 15_000L

/** One tick (every second) counts for this much at most: more time went by only when the app didn't run. */
internal const val FOLLOW_QUIET_STEP_MS: Long = 3_000L

/**
 * The quiet time on the game being followed: [quietMs] without another game's start or score, and Follow the action goes to
 * the next one ([SportsSettings.followQuietMinutes], see [setTime]). Only the time between ticks that [count] adds up;
 * [hold] at a tick where something is in the way. The move is announced for the last [announceMs]. A [hold] or a gap in that
 * part takes the announcement back to its beginning, so a jump always comes after all of it. Use from one thread.
 */
internal class FollowQuiet(
    private var quietMs: Long,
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

    /** The whole time is over, announced or not (see [countAway]). */
    val isDone: Boolean get() = elapsedMs >= quietMs

    /** What is left of the quiet time. */
    val leftMs: Long get() = quietMs - elapsedMs

    /** When the time is over if nothing gets in the way; null before the first tick. */
    val overAtMs: Long? get() = lastTickMs?.let { it + leftMs }

    /**
     * The viewer chose another time: what went by counts for it too. An announcement begins again, so also when the new time
     * is over already a jump comes after all of it.
     */
    fun setTime(quietMs: Long) {
        if (quietMs == this.quietMs) return
        this.quietMs = quietMs
        takeBack()
    }

    fun restart() {
        elapsedMs = 0L
        lastTickMs = null
        nextGameId = null
    }

    fun hold(nowMs: Long) {
        lastTickMs = nowMs
        takeBack()
    }

    /** The time counts, but nothing may move or be announced now: the player's controls are open. */
    fun countHeld(nowMs: Long) {
        takeBack()
        count(nowMs)
    }

    /** In the small window there is no line to announce anything on: it counts straight on to [isDone]. */
    fun countAway(nowMs: Long) {
        nextGameId = null
        elapsedMs = minOf(elapsedMs + minOf(passedSince(nowMs), stepMs), quietMs)
    }

    /** The time since the last tick; this is the new last one. */
    private fun passedSince(nowMs: Long): Long {
        val passed = lastTickMs?.let { (nowMs - it).coerceAtLeast(0L) } ?: 0L
        lastTickMs = nowMs
        return passed
    }

    fun count(nowMs: Long) {
        val passed = passedSince(nowMs)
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
internal fun regularInnings(leagueId: String): Int = when (leagueId) {
    "baseball/college-softball" -> 7
    "baseball/llb" -> 6
    else -> 9
}

/**
 * The end of a game, which Follow the action doesn't leave because it is quiet elsewhere: the last 2:00 of football and
 * hockey, the clutch window of basketball whatever the margin, soccer from the 88th minute, and any overtime or extra
 * innings. An unknown period or clock is not late, and neither is any other sport. A close NBA game before its last 5:00 is
 * left too, although its baskets make Follow the action go there ([followOnlyEventBetween]).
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
