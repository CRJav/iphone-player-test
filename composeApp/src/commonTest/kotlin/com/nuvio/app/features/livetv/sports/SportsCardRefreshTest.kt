package com.nuvio.app.features.livetv.sports

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SportsCardRefreshTest {
    private val minute = 60_000L
    /** 2026-12-26 18:00 UTC: 13:00 US Eastern. */
    private val now = 1_798_308_000_000L
    private val days = listOf(now - 24 * 60 * minute, now, now + 24 * 60 * minute).map { SportsDates.dayKey(it) }

    private fun game(id: String, startMs: Long, state: GameState, status: String? = null, hasTime: Boolean = true) =
        SportsEvent(id, "football/nfl", startMs, hasTime, state, id, null, status, null, null)

    @Test
    fun aGameIsOnWhenLiveOrAboutToStart() {
        assertTrue(sportsCardGameOn(game("a", now - 180 * minute, GameState.LIVE), now))
        assertTrue(sportsCardGameOn(game("a", now + 10 * minute, GameState.PRE), now))
        assertTrue(sportsCardGameOn(game("a", now - 30 * minute, GameState.PRE), now))
        assertFalse(sportsCardGameOn(game("a", now + 11 * minute, GameState.PRE), now))
        assertFalse(sportsCardGameOn(game("a", now, GameState.PRE, hasTime = false), now))
        assertFalse(sportsCardGameOn(game("a", now - 180 * minute, GameState.POST), now))
    }

    @Test
    fun readsAreFastOnlyWithAGameOn() {
        assertEquals(20_000L, sportsCardReadEveryMs(gameOn = true, playerOpen = true))
        assertEquals(30_000L, sportsCardReadEveryMs(gameOn = true, playerOpen = false))
        assertEquals(5 * minute, sportsCardReadEveryMs(gameOn = false, playerOpen = true))
        // The league on screen.
        assertEquals(10_000L, sportsCardReadEveryMs(gameOn = true, playerOpen = false, onPage = true))
        assertEquals(10_000L, sportsCardReadEveryMs(gameOn = true, playerOpen = true, onPage = true))
        assertEquals(5 * minute, sportsCardReadEveryMs(gameOn = false, playerOpen = false, onPage = true))
    }

    @Test
    fun aPageOfTwoLeaguesIsNoneOfOneLeague() {
        assertEquals(setOf("football/nfl"), sportsFrontPage(setOf("football/nfl")))
        // Boxing has no ESPN scores; the page still shows two leagues.
        assertEquals(emptySet(), sportsFrontPage(setOf("football/nfl", "guide/boxing")))
        assertEquals(emptySet(), sportsFrontPage(setOf("guide/boxing")))
        assertEquals(emptySet(), sportsFrontPage(emptySet()))
    }

    @Test
    fun onlyTheLeagueOnScreenGoesOnToAFullReadAtOnce() {
        assertTrue(sportsFullReadAtOnce(onPage = true, watched = false))
        assertFalse(sportsFullReadAtOnce(onPage = true, watched = true))
        assertFalse(sportsFullReadAtOnce(onPage = false, watched = false))
    }

    @Test
    fun onlyTheOneLeagueOnScreenWithAGameOnIsReadFaster() {
        val live = setOf("football/nfl", "football/college-football")
        fun leagues(vararg pages: Set<String>, refused: Boolean = false, covered: Boolean = false) =
            sportsPageLeagues(pages.toList(), refused, covered) { it in live }
        val college = setOf("football/college-football")
        assertEquals(college, leagues(college))
        // No game on, no page in front.
        assertEquals(emptySet(), leagues(setOf("basketball/nba")))
        assertEquals(emptySet(), leagues())
        // The start page and Today show many leagues: they keep the usual pace.
        assertEquals(emptySet(), leagues(live))
        assertEquals(college, leagues(live, college))
        // ESPN turns the phone away, or a video lies over the page.
        assertEquals(emptySet(), leagues(college, refused = true))
        assertEquals(emptySet(), leagues(college, covered = true))
    }

    @Test
    fun theLoopWaitsAsUsualUnlessACardLeagueIsDueSooner() {
        assertEquals(30_000L, sportsCardWaitMs(30_000L, emptyList(), now))
        assertEquals(30_000L, sportsCardWaitMs(30_000L, listOf(now + 5 * minute), now))
        assertEquals(20_200L, sportsCardWaitMs(30_000L, listOf(now + 5 * minute, now + 20_000L), now))
        assertEquals(5_000L, sportsCardWaitMs(30_000L, listOf(0L), now))
        // The league on screen was read 4 seconds ago: due 10 seconds after that read.
        val dueAt = now - 4_000L + sportsCardReadEveryMs(gameOn = true, playerOpen = false, onPage = true)
        assertEquals(6_200L, sportsCardWaitMs(10_000L, listOf(dueAt), now))
    }

    @Test
    fun aCardReadAsksOnlyForTheDaysOfItsGames() {
        assertEquals(listOf(days[1]), sportsCardDays(emptyList(), days, now))
        assertEquals(listOf(days[1]), sportsCardDays(listOf(game("a", now - 60 * minute, GameState.LIVE)), days, now))
        // Began yesterday evening and still on, next to one of today.
        val late = game("b", now - 20 * 60 * minute, GameState.LIVE)
        assertEquals(listOf(days[0], days[1]), sportsCardDays(listOf(late, game("a", now, GameState.PRE)), days, now))
        // A tournament that began days ago.
        assertEquals(listOf(days[1]), sportsCardDays(listOf(game("c", now - 72 * 60 * minute, GameState.LIVE)), days, now))
    }

    @Test
    fun aCardReadUpdatesItsGamesAndKeepsTheOthers() {
        val yesterday = game("y", now - 24 * 60 * minute, GameState.POST, "Final")
        val before = listOf(yesterday, game("a", now, GameState.PRE))
        val merged = sportsMergeCardRead(before, listOf(game("a", now, GameState.LIVE, "1st"), game("n", now, GameState.PRE)))
        assertEquals(listOf("y", "a", "n"), merged.map { it.id })
        assertEquals(GameState.LIVE, merged[1].state)
        assertEquals(yesterday, merged[0])
        assertEquals(before, sportsMergeCardRead(before, emptyList()))
    }

    @Test
    fun aReadWithoutTodayIsNoRead() {
        assertEquals(SportsRoundGot.NOTHING, sportsRoundGot(days, emptySet()))
        assertEquals(SportsRoundGot.NOTHING, sportsRoundGot(days, setOf(days[0], days[2])))
        assertEquals(SportsRoundGot.TODAY, sportsRoundGot(days, setOf(days[1])))
        assertEquals(SportsRoundGot.TODAY, sportsRoundGot(days, setOf(days[1], days[2])))
        assertEquals(SportsRoundGot.ALL, sportsRoundGot(days, days.toSet()))
    }

    @Test
    fun aDayThatDidNotComeKeepsItsGames() {
        val day = 24 * 60 * minute
        val before = listOf(
            game("old", now - 3 * day, GameState.POST), game("y", now - day, GameState.POST),
            game("a", now, GameState.PRE), game("gone", now, GameState.PRE), game("t", now + day, GameState.PRE),
        )
        val today = listOf(game("a", now, GameState.LIVE, "1st"))
        // Yesterday failed; today and tomorrow came, tomorrow without its game.
        assertEquals(listOf("y", "a"), sportsKeepDays(before, today, listOf(days[0])).map { it.id })
        // Nobody knows which day came: every game of the three days stays, the one that came is new.
        val unsure = sportsKeepDays(before, today, days)
        assertEquals(listOf("y", "gone", "t", "a"), unsure.map { it.id })
        assertEquals(GameState.LIVE, unsure.last().state)
    }

    private fun live(status: String, startMs: Long = now - 60 * minute) = game("a", startMs, GameState.LIVE, status)
    private fun readAt(at: Long) = days.associateWith { at }

    @Test
    fun anOlderCopyNeverReplacesTheScoresHeld() {
        // Held 14-7, read a minute ago; the copy of 20 minutes ago still has 7-7.
        val held = listOf(live("14-7"))
        val copy = days.associateWith { SportsDayRead(if (it == days[1]) listOf(live("7-7")) else emptyList(), now - 20 * minute, copy = true) }
        val took = sportsTake(held, readAt(now - minute), copy, days, now, whole = true)
        assertEquals(setOf(days[1]), took.older)
        assertEquals("14-7", took.events.single().status)
        assertEquals(now - minute, took.dayAt[days[1]])
        // A newer one does, and its own age counts from then on.
        val newer = sportsTake(held, readAt(now - 30 * minute), copy, days, now, whole = true)
        assertTrue(newer.older.isEmpty())
        assertEquals("7-7", newer.events.single().status)
        assertEquals(now - 20 * minute, newer.dayAt[days[1]])
    }

    @Test
    fun aCopyOfUnknownAgeCountsAsOlderWhenThereAreGamesToLose() {
        val held = listOf(live("14-7"))
        val unknown = mapOf(days[1] to 0L)
        assertEquals(setOf(days[1]), sportsHeldNewer(held, emptyMap(), unknown, days, now))
        assertTrue(sportsHeldNewer(emptyList(), readAt(now), unknown, days, now).isEmpty())
        // Only games of other days: nothing of today to lose.
        assertTrue(sportsHeldNewer(listOf(game("y", now - 24 * 60 * minute, GameState.POST)), readAt(now), unknown, days, now).isEmpty())
    }

    @Test
    fun aClockThatWasSetBackDoesNotStopTheReads() {
        val took = sportsTake(listOf(live("7-7")), readAt(now + 60 * minute), mapOf(days[1] to SportsDayRead(listOf(live("14-7")), now - 5)), days, now, whole = false)
        assertEquals("14-7", took.events.single().status)
    }

    @Test
    fun aLateGameOfYesterdayKeepsItsScoreNextToANewerToday() {
        // After midnight Eastern: the game on now is one of yesterday's, and only that day was read again.
        val late = game("late", now - 24 * 60 * minute, GameState.LIVE, "28-24")
        val heldAt = mapOf(days[0] to now - minute, days[1] to now - 40 * minute, days[2] to now - 40 * minute)
        val copy = mapOf(
            days[0] to SportsDayRead(listOf(game("late", now - 24 * 60 * minute, GameState.LIVE, "21-24")), now - 10 * minute, copy = true),
            days[1] to SportsDayRead(listOf(game("n", now, GameState.PRE)), now - 10 * minute, copy = true),
            days[2] to SportsDayRead(emptyList(), now - 10 * minute, copy = true),
        )
        val took = sportsTake(listOf(late), heldAt, copy, days, now, whole = true)
        assertEquals(setOf(days[0]), took.older)
        assertEquals(listOf("late", "n"), took.events.map { it.id })
        assertEquals("28-24", took.events.first().status)
    }

    @Test
    fun anEventOfSeveralDaysIsTakenFromItsNewestDay() {
        val start = now - 72 * 60 * minute
        val read = mapOf(
            days[0] to SportsDayRead(listOf(live("round 2", start)), now - 80 * minute),
            days[1] to SportsDayRead(listOf(live("round 3", start)), now - 5 * minute),
        )
        assertEquals("round 3", sportsTake(emptyList(), emptyMap(), read, days, now, whole = true).events.single().status)
    }

    @Test
    fun aDayThatKeepsFailingIsAskedForByItself() {
        val minuteAgo = readAt(now - minute)
        assertEquals(listOf(days[0]), sportsLateDays(days, setOf(days[0]), minuteAgo - days[0], now))
        // The day that did come is asked for too once it's as old as a full read may get.
        assertEquals(listOf(days[0], days[2]), sportsLateDays(days, setOf(days[0]), mapOf(days[1] to now - minute, days[2] to now - 46 * minute), now))
        assertEquals(emptyList(), sportsLateDays(days, emptySet(), minuteAgo, now))
    }

    @Test
    fun aMissingDayWithAGameOnIsTriedEveryMinute() {
        val yesterdays = now - 24 * 60 * minute
        assertTrue(sportsGameOnIn(listOf(game("late", yesterdays, GameState.LIVE, "28-24")), setOf(days[0]), now))
        assertFalse(sportsGameOnIn(listOf(game("late", yesterdays, GameState.LIVE, "28-24")), setOf(days[2]), now))
        assertFalse(sportsGameOnIn(listOf(game("over", yesterdays, GameState.POST, "28-24")), setOf(days[0]), now))
        assertEquals(minute, sportsLateRetryMs("timeout", 5, gameOn = true))
        assertEquals(15 * minute, sportsLateRetryMs("timeout", 5))
    }

    @Test
    fun aFullReadWithoutTheGamesDayLeftOutWhatCounts() {
        val late = listOf(game("late", now - 24 * 60 * minute, GameState.LIVE, "28-24"))
        // Yesterday's game is still on and yesterday didn't come.
        assertTrue(sportsFeedLeftOut(today = true, late, listOf(days[0]), now))
        assertFalse(sportsFeedLeftOut(today = true, late, listOf(days[2]), now))
        assertFalse(sportsFeedLeftOut(today = true, late, emptyList(), now))
        assertTrue(sportsFeedLeftOut(today = false, emptyList(), emptyList(), now))
    }

    @Test
    fun aWebPageIsNoDayWithoutGames() {
        assertEquals("{\"events\":[]}", sportsScoresText("{\"events\":[]}"))
        assertFailsWith<FeedError> { sportsScoresText("\n<!DOCTYPE html><html></html>") }
        assertFailsWith<FeedError> { sportsScoresText(" ") }
    }

    @Test
    fun aWatchedLeagueTakesACopyOnlyWhileEspnTurnsThePhoneAway() {
        assertFalse(sportsMayTakeCopy(watched = true, refused = false))
        assertTrue(sportsMayTakeCopy(watched = true, refused = true))
        assertTrue(sportsMayTakeCopy(watched = false, refused = false))
    }

    @Test
    fun anOlderCopyIsntDownloadedAgainEveryMinute() {
        assertEquals(minute, sportsRetryAfterMs("timed out", olderCopy = false))
        assertEquals(5 * minute, sportsRetryAfterMs("timed out", olderCopy = true))
        assertEquals(15 * minute, sportsRetryAfterMs("HTTP 404", olderCopy = true))
    }

    @Test
    fun whatComesStraightFromTheFeedIsAlwaysTaken() {
        // Some feeds answer from what they kept for a while: still the feed's own word.
        val direct = mapOf(days[1] to SportsDayRead(listOf(live("14-7")), now - 25 * minute))
        val took = sportsTake(listOf(live("7-7")), readAt(now - minute), direct, days, now, whole = false, marginMs = SPORTS_COPY_MARGIN_MS)
        assertTrue(took.older.isEmpty())
        assertEquals("14-7", took.events.single().status)
    }

    @Test
    fun aWatchedLeagueWantsACopyThatIsClearlyNewer() {
        val held = listOf(live("14-7"))
        fun older(copyAt: Long, marginMs: Long) =
            sportsHeldNewer(held, readAt(now - 10 * minute), mapOf(days[1] to copyAt), days, now, marginMs).isNotEmpty()
        assertTrue(older(now - 9 * minute, SPORTS_COPY_MARGIN_MS))
        assertFalse(older(now - 9 * minute, 0L))
        assertFalse(older(now - 8 * minute, SPORTS_COPY_MARGIN_MS))
        // The very copy that is held: nothing older, nothing failed.
        assertFalse(older(now - 10 * minute, SPORTS_COPY_MARGIN_MS))
    }

    @Test
    fun aDayThatFailsAgainAndAgainWaitsLonger() {
        assertEquals(listOf(1L, 5L, 15L, 15L), (1..4).map { sportsLateRetryMs("timed out", it) / minute })
        assertEquals(15 * minute, sportsLateRetryMs("HTTP 404", 1))
    }
}
