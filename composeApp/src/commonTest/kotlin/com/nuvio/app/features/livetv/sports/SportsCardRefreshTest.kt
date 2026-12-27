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
    }

    @Test
    fun theLoopWaitsAsUsualUnlessACardLeagueIsDueSooner() {
        assertEquals(30_000L, sportsCardWaitMs(30_000L, emptyList(), now))
        assertEquals(30_000L, sportsCardWaitMs(30_000L, listOf(now + 5 * minute), now))
        assertEquals(20_200L, sportsCardWaitMs(30_000L, listOf(now + 5 * minute, now + 20_000L), now))
        assertEquals(5_000L, sportsCardWaitMs(30_000L, listOf(0L), now))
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

    @Test
    fun aWebPageIsNoDayWithoutGames() {
        assertEquals("{\"events\":[]}", sportsScoresText("{\"events\":[]}"))
        assertFailsWith<FeedError> { sportsScoresText("\n<!DOCTYPE html><html></html>") }
        assertFailsWith<FeedError> { sportsScoresText(" ") }
    }
}
