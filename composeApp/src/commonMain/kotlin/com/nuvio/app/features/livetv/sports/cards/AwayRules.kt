package com.nuvio.app.features.livetv.sports.cards

import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.SportsFollows

/*
 * Follow the action and goal notifications after the app was left with the small window open: when the window may go to
 * another game by itself, what is told instead, and in which words. Pure, like the other rules here.
 */

/** Between two switches while away. Nobody may be looking, and each one can meet another device on the provider. */
internal const val AWAY_SWITCH_GAP_MS: Long = 3 * 60_000L

/** The most switches by itself within [AWAY_HOUR_MS]. */
internal const val AWAY_SWITCHES_AN_HOUR: Int = 6
internal const val AWAY_HOUR_MS: Long = 60 * 60_000L

/** Away for longer than this, the window stays on its game. */
internal const val AWAY_MAX_MS: Long = 2 * 60 * 60_000L

/** Switch on a notification older than this opens the app: the moment has passed. */
internal const val AWAY_NOTICE_FRESH_MS: Long = 10 * 60_000L

/** Why the window doesn't switch by itself now. */
internal enum class AwayBlock { FAILED_BEFORE, TOO_MANY_STREAMS, TOO_LONG_AWAY, NOT_PLAYING, IN_CALL, LOCKED, LOW_POWER, TOO_SOON, HOURLY_LIMIT }

/** Whose stream the phone really holds: a window that stands still holds none, whatever its channel is. */
internal fun <P : Any> awayHolds(plays: Boolean, provider: P?): P? = provider.takeIf { plays }

/** Whether the stream that was [counted] as our own when the provider was asked is still held. Null: none was counted. */
internal fun <P : Any> awayStillHeld(counted: P?, holdsNow: P?): Boolean = counted == null || counted == holdsNow

/** The limits of one run of the app. Use from one thread. */
internal class AwayLimits {
    private val byItself = ArrayList<Long>()
    private var lastAt: Long? = null
    private var failed = false
    private var tooMany = false

    /** False: from now on Switch on a notification opens the app instead of changing the window. */
    val windowUsable: Boolean get() = !failed && !tooMany

    /** [asked]: the viewer pressed Switch. It doesn't count for the hour, but the next one by itself waits for it too. */
    fun switched(nowMs: Long, asked: Boolean) {
        lastAt = nowMs
        if (!asked) byItself += nowMs
    }

    /** Neither the channel nor another one of the game played: notifications only, until the app is started again. */
    fun failed() {
        failed = true
    }

    /** The provider said "too many connections": no more until the viewer is back ([back]). */
    fun tooMany() {
        tooMany = true
    }

    fun back() {
        tooMany = false
    }

    /** Nothing can end this block while the viewer stays away. */
    fun isOver(nowMs: Long, awaySinceMs: Long): Boolean = !windowUsable || nowMs - awaySinceMs > AWAY_MAX_MS

    /** Null: it may switch now. [arrivedAtMs]: when Follow the action came to its game or began on it, also with the app in front. */
    fun block(
        nowMs: Long, awaySinceMs: Long, locked: Boolean, lowPower: Boolean, arrivedAtMs: Long? = null,
        plays: Boolean = true, inCall: Boolean = false
    ): AwayBlock? {
        // The phone's clock was set back: what lies ahead of it counts from now, or it would block for as long as that was.
        lastAt = lastAt?.let { minOf(it, nowMs) }
        for (i in byItself.indices) byItself[i] = minOf(byItself[i], nowMs)
        byItself.removeAll { nowMs - it >= AWAY_HOUR_MS }
        val last = listOfNotNull(lastAt, arrivedAtMs?.takeIf { it <= nowMs }).maxOrNull()
        return when {
            failed -> AwayBlock.FAILED_BEFORE
            tooMany -> AwayBlock.TOO_MANY_STREAMS
            nowMs - awaySinceMs > AWAY_MAX_MS -> AwayBlock.TOO_LONG_AWAY
            !plays -> AwayBlock.NOT_PLAYING
            inCall -> AwayBlock.IN_CALL
            locked -> AwayBlock.LOCKED
            lowPower -> AwayBlock.LOW_POWER
            last != null && nowMs - last < AWAY_SWITCH_GAP_MS -> AwayBlock.TOO_SOON
            byItself.size >= AWAY_SWITCHES_AN_HOUR -> AwayBlock.HOURLY_LIMIT
            else -> null
        }
    }
}

/**
 * Whether a notification tells of [kind]: scores only, of a team you follow or of a game Follow the action would go to
 * ([followWants]) and didn't. Never of the game that is watched.
 */
internal fun awayNotifies(kind: CardKind, switchedOn: Boolean, watched: Boolean, followed: Boolean, followWants: Boolean): Boolean =
    switchedOn && kind == CardKind.SCORE && !watched && (followed || followWants)

/** Whether Switch on a notification changes the small window; otherwise it opens the app on the game. */
internal fun awayNoticeSwitchesWindow(nowMs: Long, noticeAtMs: Long, gameIsLive: Boolean, liveWindowOpen: Boolean, switchedOn: Boolean, windowUsable: Boolean): Boolean =
    switchedOn && windowUsable && liveWindowOpen && gameIsLive && nowMs - noticeAtMs in 0L..AWAY_NOTICE_FRESH_MS

/** The word of a notification. [SOMETHING]: Hide scores is on, and it says nothing about a score. */
internal enum class AwayWord { SOMETHING, TOUCHDOWN, FIELD_GOAL, GOAL, RUN, SCORE }

internal fun awayWord(event: CardEvent, hideScores: Boolean): AwayWord = when {
    hideScores -> AwayWord.SOMETHING
    event.word == CardWord.TOUCHDOWN -> AwayWord.TOUCHDOWN
    event.word == CardWord.FIELD_GOAL -> AwayWord.FIELD_GOAL
    event.word == CardWord.GOAL -> AwayWord.GOAL
    event.game.sportKey == "baseball" -> AwayWord.RUN
    else -> AwayWord.SCORE
}

/** "Newcastle - Man City": always both, in the sport's own order, so nothing says who scored. */
internal fun awayNames(game: CardGame, homeFirst: Boolean): String {
    val teams = game.teams.let { if (homeFirst) it.reversed() else it }
    return if (teams.size == 2) teams.joinToString(" - ") { it.name } else game.title
}

/** The leagues to keep fresh for goal notifications: those where a team you follow plays now or soon. */
internal fun awayTeamLeagues(events: List<SportsEvent>, nowMs: Long, hiddenLeagueIds: Set<String>, follows: SportsFollows): Set<String> =
    events.filter { event ->
        event.leagueId !in hiddenLeagueIds && event.sides.size == 2 && cardGameNear(event, nowMs) &&
            cardGameIsFollowed(event.leagueId, event.sides.map { it.team.id }, follows)
    }.mapTo(LinkedHashSet()) { it.leagueId }
