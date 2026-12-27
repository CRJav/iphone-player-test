package com.nuvio.app.features.livetv.sports

/*
 * How often a league with score cards (or being followed) is read, and what such a read asks for.
 * A full read of a league is three requests (yesterday, today, tomorrow); a card read is one: only
 * the day its game is on. Full reads keep their own clock, so lists and pages are read as before.
 */

/** The leagues the card engine wants fresh, see [SportsRepository.setCardLeagues]. */
internal data class SportsCardLeagues(
    val leagues: Set<String> = emptySet(),
    val playerOpen: Boolean = false,
    /** The app is in the background and its small window plays. */
    val away: Boolean = false
)

/** A card league's three days are read again at least this often (the others' slowest rate). */
internal const val SPORTS_CARD_FULL_EVERY_MS = 45 * 60_000L

/** The loop never wakes sooner than this for a card league. */
private const val CARD_MIN_WAIT_MS = 5_000L

/** Live, about to start (10 minutes), or due to have started within the last hour. */
internal fun sportsCardGameOn(ev: SportsEvent, now: Long): Boolean = ev.state == GameState.LIVE ||
    (ev.state == GameState.PRE && ev.hasTime && ev.startMs in (now - 60 * 60_000L)..(now + 10 * 60_000L))

/** How old a card league's scores may get. */
internal fun sportsCardReadEveryMs(gameOn: Boolean, playerOpen: Boolean): Long = when {
    !gameOn -> 5 * 60_000L
    playerOpen -> 20_000L
    else -> 30_000L
}

/** The loop's wait: [usual], or shorter when a card league is due before that ([dueAt]: when each one is). */
internal fun sportsCardWaitMs(usual: Long, dueAt: List<Long>, now: Long): Long {
    val next = dueAt.minOrNull() ?: return usual
    // A little past the moment itself: waking a hair early would cost another whole wait.
    return minOf(usual, (next - now + 200L).coerceAtLeast(CARD_MIN_WAIT_MS))
}

/**
 * The days a card read asks for, out of [days] (yesterday, today, tomorrow as ESPN counts them): the
 * days of the games on now; today when there are none, or for an event that began before [days].
 */
internal fun sportsCardDays(events: List<SportsEvent>, days: List<String>, now: Long): List<String> {
    val today = days[1]
    return events.filter { sportsCardGameOn(it, now) }
        .map { ev -> SportsDates.dayKey(ev.startMs).takeIf { it in days } ?: today }
        .distinct().ifEmpty { listOf(today) }
}

/**
 * The days a league with [missing] days (they didn't come with its last full read) is asked for when
 * those are tried again: them, and any other that got as old as a full read may get. Not all three.
 */
internal fun sportsLateDays(days: List<String>, missing: Set<String>, dayAt: Map<String, Long>, now: Long): List<String> =
    days.filter { it in missing || now - (dayAt[it] ?: 0L) > SPORTS_CARD_FULL_EVERY_MS }

/** [raw], unless it is a web page or nothing (the login page of a hotel's Wi-Fi, say): that is a failure, not a day without games. */
internal fun sportsScoresText(raw: String): String =
    if (raw.isBlank() || raw.trimStart().startsWith("<")) throw FeedError("no scores in the answer") else raw

/**
 * Whether a league may take its scores from a copy. One the score cards or Follow the action watch
 * ([watched]) may not: a copy is minutes behind, and ESPN answers again soon. While ESPN turns the
 * phone away ([refused]) it may, or its scores would stand still all that time; an older copy
 * never replaces newer scores then either ([sportsTake]).
 */
internal fun sportsMayTakeCopy(watched: Boolean, refused: Boolean): Boolean = !watched || refused

/** How long to wait after a failure ([error]). [olderCopy]: ESPN turns the phone away and the copy, a big file, was older than the scores held. */
internal fun sportsRetryAfterMs(error: String, olderCopy: Boolean): Long =
    maxOf(sportsScoreRetryDelayMs(error), if (olderCopy) 5 * 60_000L else 0L)

/** What a full read of a league comes to, by the days that came. */
internal enum class SportsRoundGot {
    /** Without today it isn't a read, whatever else came. */
    NOTHING,
    /** Today, but not every other day. */
    TODAY,
    ALL,
}

/** [days]: yesterday, today, tomorrow; [got]: the ones that came. */
internal fun sportsRoundGot(days: List<String>, got: Set<String>): SportsRoundGot = when {
    days[1] !in got -> SportsRoundGot.NOTHING
    got.containsAll(days) -> SportsRoundGot.ALL
    else -> SportsRoundGot.TODAY
}

/** [read], with the games [before] had on the [missing] days, which didn't come or may not have. Games of days gone by go. */
internal fun sportsKeepDays(before: List<SportsEvent>, read: List<SportsEvent>, missing: List<String>): List<SportsEvent> {
    val came = read.mapTo(HashSet()) { it.id }
    return before.filter { it.id !in came && SportsDates.dayKey(it.startMs) in missing } + read
}

/** One day of a league as it came: its games, and when they were right ([at]; 0: not known). [raw]: the answer itself, where there is one. */
internal class SportsDayRead(val games: List<SportsEvent>, val at: Long, val raw: String? = null)

/** The one of [days] (yesterday, today, tomorrow) that [ev] counts to: the day it began, or today for one that began before them. */
internal fun sportsDayOf(ev: SportsEvent, days: List<String>): String = SportsDates.dayKey(ev.startMs).takeIf { it in days } ?: days[1]

/** When the held scores of [day] were right; 0 when that isn't known (or lies ahead: the clock was changed). */
private fun heldTime(heldAt: Map<String, Long>, day: String, now: Long): Long = (heldAt[day] ?: 0L).takeIf { it <= now } ?: 0L

/**
 * The days of a read that may not replace the games [held], because those are newer. [heldAt] and
 * [readAt]: when the scores of each day were right. A read of unknown age counts as older; a day
 * without games held has none to lose.
 */
internal fun sportsHeldNewer(
    held: List<SportsEvent>, heldAt: Map<String, Long>, readAt: Map<String, Long>, days: List<String>, now: Long,
): Set<String> = readAt.filter { (day, at) ->
    held.any { sportsDayOf(it, days) == day } && (at <= 0L || at < heldTime(heldAt, day, now))
}.keys

/** A league's games after a read, when each day's were right, and the days of the read that were [older] than the ones held. */
internal class SportsTaken(val events: List<SportsEvent>, val dayAt: Map<String, Long>, val older: Set<String>)

/**
 * The games [held] with [read] (per day, out of [days]) in them, never an older score over a newer
 * one. [whole]: the days of the read are complete, so a game that is gone from them goes; else
 * only the games that came are brought up to date.
 */
internal fun sportsTake(
    held: List<SportsEvent>, heldAt: Map<String, Long>, read: Map<String, SportsDayRead>, days: List<String>, now: Long, whole: Boolean,
): SportsTaken {
    val older = sportsHeldNewer(held, heldAt, read.mapValues { it.value.at }, days, now)
    val fresh = read.filterKeys { it !in older }
    val had = held.associateBy { it.id }
    // An event of several days comes with each of them: its newest version counts.
    val newest = LinkedHashMap<String, Pair<SportsEvent, Long>>()
    for (day in days) {
        val r = fresh[day] ?: continue
        for (ev in r.games) if (r.at > (newest[ev.id]?.second ?: Long.MIN_VALUE)) newest[ev.id] = ev to r.at
    }
    val games = newest.values.map { (ev, at) -> had[ev.id]?.takeIf { at < heldTime(heldAt, sportsDayOf(it, days), now) } ?: ev }
    return SportsTaken(
        if (whole) sportsKeepDays(held, games, days.filter { it !in fresh }) else sportsMergeCardRead(held, games),
        heldAt.filterKeys { it in days } + fresh.mapValues { it.value.at }, older,
    )
}

/** [before] with the games of a card read brought up to date; games the read didn't cover stay. */
internal fun sportsMergeCardRead(before: List<SportsEvent>, read: List<SportsEvent>): List<SportsEvent> {
    if (read.isEmpty()) return before
    val fresh = read.associateBy { it.id }
    val had = before.mapTo(HashSet()) { it.id }
    return before.map { fresh[it.id] ?: it } + read.filter { it.id !in had }
}
