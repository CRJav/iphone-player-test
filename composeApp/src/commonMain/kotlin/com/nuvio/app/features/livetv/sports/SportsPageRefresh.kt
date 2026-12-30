package com.nuvio.app.features.livetv.sports

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/*
 * The rules of a page read: the leagues of the Sports page on screen, brought up to date before
 * everything else when the page is opened, when the app comes back to it, and on a pull. The
 * reading itself is in [SportsRepository], in the same loop as the usual rounds.
 */

/** What asked for a page read; [log]: its word in the Start-Up Report. */
internal enum class SportsPageTrigger(val log: String) { PULL("pull"), OPENED("opened"), RETURNED("returned") }

/** One request of a page read may take this long (the usual limit is 30 seconds). */
internal const val SPORTS_PAGE_REQUEST_MS = 15_000L

/** A whole page read, from the moment it begins: three requests after each other at their limit. */
internal const val SPORTS_PAGE_LIMIT_MS = 45_000L

/** On top of a limit, for the end of a read itself (or a phone that sleeps in between). */
private const val PAGE_SLACK_MS = 10_000L

/** How long a page read may wait for its turn; one that comes [after] a running read gives that one its whole time. */
internal fun sportsPageWaitMs(after: Boolean): Long = if (after) SPORTS_PAGE_LIMIT_MS + PAGE_SLACK_MS else SPORTS_PAGE_LIMIT_MS

/** The pull's circle ends after this whatever happens: the longest wait and then a whole read. */
internal val SPORTS_PAGE_PULL_END_MS = sportsPageWaitMs(after = true) + SPORTS_PAGE_LIMIT_MS + PAGE_SLACK_MS

private const val PULL_AGE_MS = 15_000L
private const val LIVE_AGE_MS = 30_000L
private const val QUIET_AGE_MS = 5 * 60_000L

/** A game that didn't start in this time isn't waited for any more (postponed, say). */
private const val LATE_START_MS = 36 * 60 * 60_000L

/** iOS stops an app a few seconds after it left the screen, and its connections don't survive that. */
private const val AWAY_KEEPS_CONNECTIONS_MS = 2_000L

/** Live as far as the data knows, or it should have started by now and isn't over. */
internal fun sportsGameUnfinished(ev: SportsEvent, now: Long): Boolean = ev.state == GameState.LIVE ||
    (ev.state == GameState.PRE && ev.hasTime && ev.startMs in (now - LATE_START_MS)..now)

/** What a page read asks for a league. */
internal enum class SportsPageNeed { NOTHING, OTHER_DAYS, ALL }

/**
 * Which days of a league a page read asks for. [fetchedAt]: when today's scores were last read (a
 * read for the score cards counts); [fullAt]: when all three days were; 0: never. A league that
 * just failed waits for its [retryAfter] when a page opens; a return tries it again (what failed
 * may be the connection iOS cut), except one that is put off for longer; a pull always does.
 */
internal fun sportsPageNeed(
    trigger: SportsPageTrigger, events: List<SportsEvent>, fetchedAt: Long, fullAt: Long, retryAfter: Long, now: Long,
): SportsPageNeed {
    val putOff = when (trigger) {
        SportsPageTrigger.PULL -> false
        SportsPageTrigger.OPENED -> now < retryAfter
        SportsPageTrigger.RETURNED -> retryAfter - now > 60_000L
    }
    if (putOff) return SportsPageNeed.NOTHING
    val maxAge = when {
        trigger == SportsPageTrigger.PULL -> PULL_AGE_MS
        events.any { sportsGameUnfinished(it, now) } -> LIVE_AGE_MS
        else -> QUIET_AGE_MS
    }
    return when {
        now - fetchedAt > maxAge -> SportsPageNeed.ALL
        now - fullAt > maxAge -> SportsPageNeed.OTHER_DAYS
        else -> SportsPageNeed.NOTHING
    }
}

/** The days read first, out of [days] (yesterday, today, tomorrow): today, then the day of a game that isn't over. */
internal fun sportsPageFirstDays(events: List<SportsEvent>, days: List<String>, now: Long): List<String> =
    (listOf(days[1]) + events.filter { sportsGameUnfinished(it, now) }.map { SportsDates.dayKey(it.startMs) }.filter { it in days }).distinct()

/**
 * As of when a league's scores are right, by when each day's were ([dayAt]): the oldest of today and
 * the days of games that aren't over. After midnight US Eastern a game still on is one of
 * yesterday's, so today alone says nothing about it. 0: not known.
 */
internal fun sportsScoresAt(events: List<SportsEvent>, dayAt: Map<String, Long>, days: List<String>, now: Long): Long =
    sportsPageFirstDays(events, days, now).minOf { dayAt[it] ?: 0L }

/**
 * Scores older than this when new ones come are from before a gap: the app was away or has just
 * started, or the league is a quiet one, read only every 30 to 45 minutes.
 */
private const val SCORES_GAP_MS = 5 * 60_000L

/** So long after the last live player or small window closed, Score Delay goes on as before. */
internal const val SCORES_AFTER_VIDEO_MS = 5 * 60_000L

/**
 * Whether a league's scores come back after a gap, so that Score Delay has nothing to hold back:
 * they were right as of [before] and are now as of [after] (0: not known). Never while a channel is
 * [playing], or was until [SCORES_AFTER_VIDEO_MS] ago: its picture may still be behind, or be opened again.
 */
internal fun sportsScoresResumed(before: Long, after: Long, playing: Boolean): Boolean =
    !playing && before > 0L && after - before > SCORES_GAP_MS

/** Higher is read sooner: leagues with a game on, then the followed ones. */
internal fun sportsPageRank(gameOn: Boolean, followed: Boolean): Int = (if (gameOn) 2 else 0) + (if (followed) 1 else 0)

/** What a new page read does with the one that runs. */
internal enum class SportsPageMeet {
    /** The running one already does it. */
    JOIN,
    /** It waits for the running one, then reads only what that one left out. */
    AFTER,
    /** The running one stops; the leagues it has read stay. */
    REPLACE,
}

/** [connected]: the app wasn't away since the running read began, so its connections still live. */
internal fun sportsPageMeet(
    running: SportsPageTrigger, runningLeagues: Set<String>, connected: Boolean,
    next: SportsPageTrigger, nextLeagues: Set<String>,
): SportsPageMeet = when {
    !connected || !runningLeagues.containsAll(nextLeagues) -> SportsPageMeet.REPLACE
    // A pull takes younger scores along than an opened page does.
    next == SportsPageTrigger.PULL && running != SportsPageTrigger.PULL -> SportsPageMeet.AFTER
    else -> SportsPageMeet.JOIN
}

/** The app was away for [awayMs] (negative: the clock was changed): requests from before are taken for dead. */
internal fun sportsConnectionsLost(awayMs: Long): Boolean = awayMs !in 0L..AWAY_KEEPS_CONNECTIONS_MS

/** Whether a read begun as number [order] may replace the scores of read number [last]: never an older one a newer one's. */
internal fun sportsMayWrite(last: Int, order: Int): Boolean = order >= last

/**
 * [block]'s answer or what went wrong with it. When the reading itself was stopped, that is neither:
 * it goes on up as a cancellation, also when the answer had just come, so a stopped read never
 * writes anything and never counts as a failure.
 */
internal suspend fun <T> sportsRead(block: suspend () -> T): Result<T> {
    val result = runCatching { block() }
    currentCoroutineContext().ensureActive()
    return result
}

/** [sportsRead] with a time limit; passing it is a failure like any other. */
internal suspend fun <T : Any> sportsReadWithin(limitMs: Long, block: suspend () -> T): Result<T> =
    sportsRead { withTimeoutOrNull(limitMs) { block() } ?: throw FeedError("timed out") }

/** The one line about its scores a Sports page shows. */
internal sealed interface SportsPageLine {
    data object Nothing : SportsPageLine
    data object Updating : SportsPageLine
    /** Every league of the page is at least as new as [atMs]. */
    data class Updated(val atMs: Long) : SportsPageLine
    /** None of the page's leagues could be read. */
    data class Unreachable(val why: String) : SportsPageLine
    /** Some couldn't. */
    data class SomeFailed(val leagueIds: List<String>) : SportsPageLine
    /** The usual rounds' own message. */
    data class Problem(val text: String) : SportsPageLine
}

/**
 * The line for a page that shows [leagues]. [updating]: the leagues a page read is on; [failed]:
 * the ones the last page read couldn't get, with why; [readAt]: as of when each one's scores are.
 */
internal fun sportsPageLine(
    leagues: Set<String>, updating: Set<String>, failed: Map<String, String>, readAt: Map<String, Long>, problem: String?,
): SportsPageLine {
    if (leagues.any { it in updating }) return SportsPageLine.Updating
    val missed = leagues.filter { it in failed }
    if (missed.isNotEmpty()) {
        return if (missed.size == leagues.size) SportsPageLine.Unreachable(failed.getValue(missed.first())) else SportsPageLine.SomeFailed(missed)
    }
    if (problem != null) return SportsPageLine.Problem(problem)
    // The oldest one, so the line never promises too much.
    val oldest = leagues.minOfOrNull { readAt[it] ?: 0L } ?: 0L
    return if (oldest > 0L) SportsPageLine.Updated(oldest) else SportsPageLine.Nothing
}
