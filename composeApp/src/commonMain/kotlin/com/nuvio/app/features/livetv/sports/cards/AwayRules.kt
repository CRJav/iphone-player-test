package com.nuvio.app.features.livetv.sports.cards

import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.SportsFollows
import com.nuvio.app.features.player.WindowKind

/*
 * Follow the action and goal notifications after the app was left with the small window open: when the window may go to
 * another game by itself, what is told instead, and in which words. Pure, like the other rules here.
 */

/**
 * Between two switches by itself while away. Nobody may be looking, and each one can meet another device on the provider.
 * The first one after leaving, and the next one after a switch the viewer pressed, only wait for [FOLLOW_DWELL_MS] on the game.
 */
internal const val AWAY_SWITCH_GAP_MS: Long = 2 * 60_000L // was 3

/** The most switches by itself within [AWAY_HOUR_MS]. */
internal const val AWAY_SWITCHES_AN_HOUR: Int = 20 // was 6
internal const val AWAY_HOUR_MS: Long = 60 * 60_000L

/** Away for longer than this, the window stays on its game. */
internal const val AWAY_MAX_MS: Long = 2 * 60 * 60_000L

/** Held by one and the same thing for this long although it would move: the viewer is told, once until the return. */
internal const val AWAY_HELD_MS: Long = 3 * 60_000L

/** After [AWAY_MAX_MS] it goes on for this long at most, to tell that: a quiet time, [AWAY_HELD_MS] and some more. */
internal const val AWAY_TELLS_LATE_MS: Long = 10 * 60_000L

/** The window plays nothing for this long, and another channel is tried. iOS lets an app without sound run for about 30 seconds in all. */
internal const val AWAY_SILENCE_MS: Long = 20_000L

/** So long after the last sound no further channel is tried: the notification that the window was given up still has to get out. */
internal const val AWAY_NO_MORE_TRIES_MS: Long = 25_000L

/** Switch on a notification older than this opens the app: the moment has passed. */
internal const val AWAY_NOTICE_FRESH_MS: Long = 10 * 60_000L

/** Where the engine of the cards works. */
internal enum class CardWork { NONE, FRONT, AWAY }

/**
 * The same whatever comes first on leaving: that the app isn't in front any more, that the window opened, or that the app is
 * in the background. In between there may be nothing to work for ([CardWork.NONE]) for a moment.
 * [frontWanted]: cards, pop-ups or Follow the action want it in front; [awayWanted]: a switch or a notification may come of it.
 */
internal fun cardWork(inFront: Boolean, window: WindowKind, playerOpen: Boolean, frontWanted: Boolean, awayWanted: Boolean): CardWork = when {
    inFront -> if (frontWanted) CardWork.FRONT else CardWork.NONE
    window == WindowKind.AWAY && playerOpen && awayWanted -> CardWork.AWAY
    else -> CardWork.NONE
}

/** What the engine knew of the scores is still good after a pause this long: going from the app to the small window is one. */
internal const val CARD_MEMORY_KEEP_MS: Long = 60_000L

/** Why the window doesn't switch by itself now. */
internal enum class AwayBlock { FAILED_BEFORE, TOO_MANY_STREAMS, TOO_LONG_AWAY, NOT_PLAYING, IN_CALL, LOCKED, TOO_SOON, HOURLY_LIMIT }

/**
 * Ends by itself soon: news that is refused for it waits. Behind any other block it is dropped. A window that doesn't play is
 * loading, or [AwayFollow] looks for another channel or gives up.
 */
internal val AwayBlock.passes: Boolean
    get() = this == AwayBlock.TOO_SOON || this == AwayBlock.NOT_PLAYING || this == AwayBlock.IN_CALL || this == AwayBlock.HOURLY_LIMIT

/** What is told of it when it lasts ([AWAY_HELD_MS]); null: it ends soon, was told already, or the viewer knows. */
internal val AwayBlock.hold: FollowHold?
    get() = when (this) {
        AwayBlock.TOO_LONG_AWAY -> FollowHold.LONG_AWAY
        AwayBlock.LOCKED -> FollowHold.PHONE_LOCKED
        AwayBlock.HOURLY_LIMIT -> FollowHold.HOUR_LIMIT
        AwayBlock.FAILED_BEFORE, AwayBlock.TOO_MANY_STREAMS, AwayBlock.NOT_PLAYING, AwayBlock.IN_CALL, AwayBlock.TOO_SOON -> null
    }

/** Whose stream the phone really holds: a window that stands still holds none, whatever its channel is. */
internal fun <P : Any> awayHolds(plays: Boolean, provider: P?): P? = provider.takeIf { plays }

/** Whether the stream that was [counted] as our own when the provider was asked is still held. Null: none was counted. */
internal fun <P : Any> awayStillHeld(counted: P?, holdsNow: P?): Boolean = counted == null || counted == holdsNow

private val POSITIONS = listOf("first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth", "tenth")

/**
 * The log's line when a provider that doesn't tell its count holds back a switch by itself. [position]: the playlist's place
 * in the viewer's list, from 1. Never its name.
 */
internal fun streamsUntoldLine(position: Int?, game: String): String {
    val playlist = when {
        position == null -> "a source that is no playlist"
        position in 1..POSITIONS.size -> POSITIONS[position - 1] + " playlist"
        else -> "playlist $position"
    }
    return "$playlist doesn't say how many streams are in use: no switch to $game"
}

/** The limits of one run of the app. Use from one thread. */
internal class AwayLimits {
    private val byItself = ArrayList<Long>()
    private var lastByItselfAt: Long? = null
    private var lastAskedAt: Long? = null
    private var failed = false
    private var tooMany = false

    /** False: from now on Switch on a notification opens the app instead of changing the window. */
    val windowUsable: Boolean get() = !failed && !tooMany

    /** [asked]: the viewer pressed Switch. It doesn't count for the hour, but the next one by itself waits for it too. */
    fun switched(nowMs: Long, asked: Boolean) {
        if (asked) {
            lastAskedAt = nowMs
        } else {
            lastByItselfAt = nowMs
            byItself += nowMs
        }
    }

    /** Channels of two games didn't play, or nothing took the place of a dead one: notifications only until the viewer is back ([back]). */
    fun failed() {
        failed = true
    }

    /** The provider said "too many connections": no more until the viewer is back ([back]). */
    fun tooMany() {
        tooMany = true
    }

    /** The viewer is back, or starts Follow the action. */
    fun back() {
        failed = false
        tooMany = false
    }

    /** Nothing can end this block while the viewer stays away. */
    fun isOver(nowMs: Long, awaySinceMs: Long): Boolean = !windowUsable || nowMs - awaySinceMs > AWAY_MAX_MS

    /** Null: it may switch now. [arrivedAtMs]: when Follow the action came to its game or began on it, also with the app in front. */
    fun block(
        nowMs: Long, awaySinceMs: Long, locked: Boolean, arrivedAtMs: Long? = null,
        plays: Boolean = true, inCall: Boolean = false
    ): AwayBlock? {
        // The phone's clock was set back: what lies ahead of it counts from now, or it would block for as long as that was.
        lastByItselfAt = lastByItselfAt?.let { minOf(it, nowMs) }
        lastAskedAt = lastAskedAt?.let { minOf(it, nowMs) }
        for (i in byItself.indices) byItself[i] = minOf(byItself[i], nowMs)
        byItself.removeAll { nowMs - it >= AWAY_HOUR_MS }
        val tooSoon = lastByItselfAt?.let { nowMs - it < AWAY_SWITCH_GAP_MS } == true ||
            listOfNotNull(lastAskedAt, arrivedAtMs?.takeIf { it <= nowMs }).any { nowMs - it < FOLLOW_DWELL_MS }
        return when {
            failed -> AwayBlock.FAILED_BEFORE
            tooMany -> AwayBlock.TOO_MANY_STREAMS
            nowMs - awaySinceMs > AWAY_MAX_MS -> AwayBlock.TOO_LONG_AWAY
            !plays -> AwayBlock.NOT_PLAYING
            inCall -> AwayBlock.IN_CALL
            locked -> AwayBlock.LOCKED
            tooSoon -> AwayBlock.TOO_SOON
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
