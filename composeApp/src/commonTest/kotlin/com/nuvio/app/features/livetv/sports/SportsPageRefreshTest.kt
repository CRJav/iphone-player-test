package com.nuvio.app.features.livetv.sports

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SportsPageRefreshTest {
    private val second = 1_000L
    private val minute = 60_000L
    private val hour = 60 * minute
    /** 2026-12-26 18:00 UTC: 13:00 US Eastern. */
    private val now = 1_798_308_000_000L
    private val days = listOf(now - 24 * hour, now, now + 24 * hour).map { SportsDates.dayKey(it) }

    private fun game(id: String, startMs: Long, state: GameState, hasTime: Boolean = true) =
        SportsEvent(id, "football/nfl", startMs, hasTime, state, id, null, null, null, null)

    private fun need(trigger: SportsPageTrigger, todayAge: Long, fullAge: Long = todayAge, vararg events: SportsEvent, retryIn: Long = 0L) =
        sportsPageNeed(trigger, events.toList(), now - todayAge, now - fullAge, now + retryIn, now)

    @Test
    fun aPullTakesWhatIsOlderThanFifteenSeconds() {
        assertEquals(SportsPageNeed.NOTHING, need(SportsPageTrigger.PULL, 15 * second))
        assertEquals(SportsPageNeed.ALL, need(SportsPageTrigger.PULL, 16 * second))
        // Also a league that failed a moment ago.
        assertEquals(SportsPageNeed.ALL, need(SportsPageTrigger.PULL, 16 * second, retryIn = 15 * minute))
    }

    @Test
    fun aReturnOrAnOpenedPageGoesByTheAge() {
        val live = game("a", now - hour, GameState.LIVE)
        val late = game("b", now - 5 * minute, GameState.PRE)
        val over = game("c", now - 5 * hour, GameState.POST)
        for (trigger in listOf(SportsPageTrigger.OPENED, SportsPageTrigger.RETURNED)) {
            assertEquals(SportsPageNeed.NOTHING, need(trigger, 30 * second, 30 * second, live))
            assertEquals(SportsPageNeed.ALL, need(trigger, 31 * second, 31 * second, live))
            assertEquals(SportsPageNeed.ALL, need(trigger, 31 * second, 31 * second, late))
            assertEquals(SportsPageNeed.NOTHING, need(trigger, 5 * minute, 5 * minute, over))
            assertEquals(SportsPageNeed.ALL, need(trigger, 6 * minute, 6 * minute, over))
        }
    }

    @Test
    fun aReadForTheScoreCardsCountsForToday() {
        val live = game("a", now - hour, GameState.LIVE)
        assertEquals(SportsPageNeed.OTHER_DAYS, need(SportsPageTrigger.RETURNED, 10 * second, 40 * minute, live))
        assertEquals(SportsPageNeed.NOTHING, need(SportsPageTrigger.RETURNED, 10 * second, 25 * second, live))
    }

    @Test
    fun onlyAReturnTriesAJustFailedLeagueAgain() {
        assertEquals(SportsPageNeed.NOTHING, need(SportsPageTrigger.OPENED, hour, retryIn = minute))
        assertEquals(SportsPageNeed.ALL, need(SportsPageTrigger.RETURNED, hour, retryIn = minute))
        assertEquals(SportsPageNeed.NOTHING, need(SportsPageTrigger.RETURNED, hour, retryIn = 15 * minute))
    }

    @Test
    fun todayComesFirstThenTheDayOfAGameThatIsNotOver() {
        assertEquals(listOf(days[1]), sportsPageFirstDays(emptyList(), days, now))
        // Left live last night, as the saved scores still have it.
        assertEquals(listOf(days[1], days[0]), sportsPageFirstDays(listOf(game("a", now - 20 * hour, GameState.LIVE)), days, now))
        assertEquals(listOf(days[1], days[0]), sportsPageFirstDays(listOf(game("a", now - 20 * hour, GameState.PRE)), days, now))
        assertEquals(listOf(days[1]), sportsPageFirstDays(listOf(game("a", now - 20 * hour, GameState.POST), game("b", now + 24 * hour, GameState.PRE)), days, now))
        // Without a start time nobody knows that it should have begun.
        assertFalse(sportsGameUnfinished(game("a", now - hour, GameState.PRE, hasTime = false), now))
        assertFalse(sportsGameUnfinished(game("a", now - 48 * hour, GameState.PRE), now))
    }

    @Test
    fun updatedMovesOnlyWhenTodayAndTheDaysOfUnfinishedGamesCame() {
        val old = now - 10 * minute
        val late = game("late", now - 20 * hour, GameState.LIVE)
        fun at(yesterday: Long, today: Long, vararg events: SportsEvent) =
            sportsScoresAt(events.toList(), mapOf(days[0] to yesterday, days[1] to today, days[2] to old), days, now)
        // Yesterday's game still on: today alone isn't enough, nor is yesterday alone.
        assertEquals(old, at(old, now, late))
        assertEquals(old, at(now, old, late))
        assertEquals(now, at(now, now, late))
        // Over: only today counts.
        assertEquals(now, at(old, now, game("late", now - 20 * hour, GameState.POST)))
        // A day that never came.
        assertEquals(0L, sportsScoresAt(listOf(late), mapOf(days[1] to now), days, now))
    }

    @Test
    fun scoresComeBackAfterMoreThanFiveMinutes() {
        assertTrue(sportsScoresResumed(now - 5 * minute - 1, now, playing = false))
        assertTrue(sportsScoresResumed(now - 9 * hour, now, playing = false))
        assertFalse(sportsScoresResumed(now - 5 * minute, now, playing = false))
        // The usual rounds.
        for (age in listOf(150 * second, 210 * second)) assertFalse(sportsScoresResumed(now - age, now, playing = false))
        // Not known before or now, or the clock went backward.
        assertFalse(sportsScoresResumed(0L, now, playing = false))
        assertFalse(sportsScoresResumed(now - 9 * hour, 0L, playing = false))
        assertFalse(sportsScoresResumed(now + 9 * hour, now, playing = false))
        assertFalse(sportsScoresResumed(now - 9 * hour, now, playing = true))
    }

    @Test
    fun leaguesWithAGameOnComeFirstThenFollowedOnes() {
        val ranks = listOf(sportsPageRank(true, true), sportsPageRank(true, false), sportsPageRank(false, true), sportsPageRank(false, false))
        assertEquals(ranks.sortedDescending(), ranks)
        assertEquals(4, ranks.distinct().size)
    }

    @Test
    fun aRunningReadIsJoinedNeverStartedAgain() {
        val page = setOf("a", "b")
        fun meet(running: SportsPageTrigger, next: SportsPageTrigger, leagues: Set<String> = page, connected: Boolean = true) =
            sportsPageMeet(running, page, connected, next, leagues)
        assertEquals(SportsPageMeet.JOIN, meet(SportsPageTrigger.PULL, SportsPageTrigger.PULL))
        assertEquals(SportsPageMeet.JOIN, meet(SportsPageTrigger.PULL, SportsPageTrigger.RETURNED))
        assertEquals(SportsPageMeet.JOIN, meet(SportsPageTrigger.OPENED, SportsPageTrigger.OPENED, setOf("a")))
        assertEquals(SportsPageMeet.AFTER, meet(SportsPageTrigger.OPENED, SportsPageTrigger.PULL))
        // Another page is on screen now.
        assertEquals(SportsPageMeet.REPLACE, meet(SportsPageTrigger.PULL, SportsPageTrigger.OPENED, setOf("a", "c")))
        // Its connections didn't survive the time away.
        assertEquals(SportsPageMeet.REPLACE, meet(SportsPageTrigger.PULL, SportsPageTrigger.RETURNED, connected = false))
        assertEquals(SportsPageMeet.REPLACE, meet(SportsPageTrigger.PULL, SportsPageTrigger.PULL, connected = false))
    }

    @Test
    fun thePullsLimitsLeaveRoomForTheReadBeforeIt() {
        // A pull behind a read that just began waits all of that one's time, then has its own in full.
        assertTrue(sportsPageWaitMs(after = true) > SPORTS_PAGE_LIMIT_MS)
        assertTrue(SPORTS_PAGE_PULL_END_MS > sportsPageWaitMs(after = true) + SPORTS_PAGE_LIMIT_MS)
        // With nothing before it, it gives up as soon as before.
        assertEquals(SPORTS_PAGE_LIMIT_MS, sportsPageWaitMs(after = false))
    }

    @Test
    fun aGlanceAtTheControlCentreKeepsTheConnections() {
        assertFalse(sportsConnectionsLost(1_500L))
        assertTrue(sportsConnectionsLost(8 * hour))
        assertTrue(sportsConnectionsLost(-5L))
    }

    @Test
    fun anOlderReadNeverReplacesANewerOne() {
        assertTrue(sportsMayWrite(last = 0, order = 1))
        assertTrue(sportsMayWrite(last = 4, order = 4))
        assertFalse(sportsMayWrite(last = 5, order = 4))
    }

    @Test
    fun aStoppedReadIsNoFailureAndNoAnswer() = runTest {
        val started = CompletableDeferred<Unit>()
        var firstDay: Result<String>? = null
        var secondDay: Result<String>? = null
        val job = launch {
            // One day fails for real, the next one is stopped half-way.
            firstDay = sportsRead { error("HTTP 503") }
            secondDay = sportsRead { started.complete(Unit); awaitCancellation() }
        }
        started.await()
        job.cancel()
        job.join()
        assertEquals("HTTP 503", firstDay?.exceptionOrNull()?.message)
        assertNull(secondDay)
    }

    @Test
    fun anAnswerThatCameWithTheStopIsLeftOut() = runTest {
        var kept: Result<String>? = null
        val job = launch {
            val self = coroutineContext[kotlinx.coroutines.Job]
            kept = sportsRead { self?.cancel(); "late" }
        }
        job.join()
        assertNull(kept)
    }

    @Test
    fun aRequestOverItsLimitIsAFailure() = runTest {
        val slow = sportsReadWithin<String>(SPORTS_PAGE_REQUEST_MS) { awaitCancellation() }
        assertEquals("timed out", slow.exceptionOrNull()?.message)
        assertEquals("ok", sportsReadWithin(SPORTS_PAGE_REQUEST_MS) { "ok" }.getOrNull())
    }

    @Test
    fun thePageShowsOneLine() {
        val page = setOf("a", "b")
        val read = mapOf("a" to now, "b" to now - minute, "other" to 5L)
        fun line(updating: Set<String> = emptySet(), failed: Map<String, String> = emptyMap(), readAt: Map<String, Long> = read, problem: String? = null, leagues: Set<String> = page) =
            sportsPageLine(leagues, updating, failed, readAt, problem)
        assertEquals(SportsPageLine.Updating, line(updating = setOf("b"), failed = mapOf("a" to "x")))
        // Another page's read, failure or time says nothing about this one.
        assertEquals(SportsPageLine.Updated(now - minute), line(updating = setOf("other"), failed = mapOf("other" to "x")))
        assertEquals(SportsPageLine.SomeFailed(listOf("b")), line(failed = mapOf("b" to "timed out")))
        assertEquals(SportsPageLine.Unreachable("timed out"), line(failed = mapOf("a" to "timed out", "b" to "HTTP 503")))
        assertEquals(SportsPageLine.Problem("down"), line(problem = "down"))
        // One league that was never read: no time at all.
        assertEquals(SportsPageLine.Nothing, line(readAt = mapOf("a" to now)))
        assertEquals(SportsPageLine.Nothing, line(leagues = emptySet()))
    }
}
