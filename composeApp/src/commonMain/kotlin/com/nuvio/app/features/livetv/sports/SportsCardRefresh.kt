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
    /** The app is in the background and its small window plays: they are read there too. */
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

/** [raw], unless it is a web page or nothing (the login page of a hotel's Wi-Fi, say): that is a failure, not a day without games. */
internal fun sportsScoresText(raw: String): String =
    if (raw.isBlank() || raw.trimStart().startsWith("<")) throw FeedError("no scores in the answer") else raw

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

/** [before] with the games of a card read brought up to date; games the read didn't cover stay. */
internal fun sportsMergeCardRead(before: List<SportsEvent>, read: List<SportsEvent>): List<SportsEvent> {
    if (read.isEmpty()) return before
    val fresh = read.associateBy { it.id }
    val had = before.mapTo(HashSet()) { it.id }
    return before.map { fresh[it.id] ?: it } + read.filter { it.id !in had }
}
