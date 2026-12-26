package com.nuvio.app.features.livetv.sports.cards

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GameEndedTest {

    private val channels = listOf("one", "two")

    private fun game(state: CardGameState, away: Int? = 17, home: Int? = 24, start: Long = 0L) = CardGame(
        id = "g", leagueId = "football/nfl", state = state, startMs = start,
        away = CardTeam("a", "Away", "AWY", away), home = CardTeam("h", "Home", "HOM", home)
    )

    @Test
    fun aFinishedGameListsNoChannelsOnlyItsFinalScore() {
        assertEquals(CardChannels<String>(emptyList(), true, 17, 24), cardChannels(game(CardGameState.FINISHED), channels, hideScores = false))
    }

    @Test
    fun hideScoresLeavesTheFinalScoreOut() {
        assertEquals(CardChannels<String>(emptyList(), true), cardChannels(game(CardGameState.FINISHED), channels, hideScores = true))
    }

    @Test
    fun theFinalScoreNeedsBothScores() {
        assertEquals(CardChannels<String>(emptyList(), true), cardChannels(game(CardGameState.FINISHED, away = null), channels, hideScores = false))
        assertEquals(CardChannels<String>(emptyList(), true), cardChannels(game(CardGameState.FINISHED, home = null), channels, hideScores = false))
    }

    @Test
    fun anyOtherGameKeepsItsChannels() {
        for (state in listOf(CardGameState.LIVE, CardGameState.SCHEDULED, CardGameState.NONE)) {
            assertEquals(CardChannels(channels, false), cardChannels(game(state), channels, hideScores = false), "$state")
        }
    }

    @Test
    fun onlyAGameOnOrAboutToStartNeedsAFreshStatus() {
        val now = 1_000_000L
        assertTrue(needsFreshStatus(game(CardGameState.LIVE), now))
        assertTrue(needsFreshStatus(game(CardGameState.SCHEDULED, start = now + GAME_PLAY_LEAD_MS), now))
        assertTrue(needsFreshStatus(game(CardGameState.SCHEDULED, start = now - 1), now)) // late to turn live
        assertFalse(needsFreshStatus(game(CardGameState.SCHEDULED, start = now + GAME_PLAY_LEAD_MS + 1), now))
        assertFalse(needsFreshStatus(game(CardGameState.FINISHED), now))
        assertFalse(needsFreshStatus(game(CardGameState.NONE), now))
    }
}
