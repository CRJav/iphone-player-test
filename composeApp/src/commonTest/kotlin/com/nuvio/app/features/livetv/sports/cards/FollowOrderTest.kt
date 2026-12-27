package com.nuvio.app.features.livetv.sports.cards

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FollowOrderTest {
    private val nba = "basketball/nba"

    private fun game(league: String, away: Int?, home: Int?, period: Int? = null, clock: Int? = null, id: String = league, startMs: Long = 0L) =
        CardGame(id, league, CardGameState.LIVE, startMs, id, CardTeam("$id-1", "Reds", "RED", away), CardTeam("$id-2", "Blues", "BLU", home), period, clock)

    @Test
    fun aSavedOrderKeepsWhatExistsAndGetsTheRestOnce() {
        val order = followOrder(listOf("nhl", "gone", "nfl", "nhl"))
        assertEquals(listOf("nhl", "nfl", "college-football", "nba", "soccer"), order.take(5))
        assertEquals(FOLLOW_ORDER_DEFAULT.toSet(), order.toSet())
        assertEquals(FOLLOW_ORDER_DEFAULT.size, order.size)
        assertEquals(FOLLOW_ORDER_DEFAULT, followOrder(emptyList()))
    }

    @Test
    fun allOfSoccerIsOneAndAnUnknownLeagueIsOther() {
        assertEquals("soccer", followOrderKey("soccer/eng.1"))
        assertEquals("nba", followOrderKey(nba))
        assertEquals("other", followOrderKey("nothing/known"))
    }

    @Test
    fun closeAndLateComesFirstAndADecidedGameLast() {
        val nfl = "football/nfl"
        assertEquals(FollowCloseness.CLOSE_AND_LATE, followCloseness(game(nfl, 20, 28, period = 4)))
        assertEquals(FollowCloseness.CLOSE, followCloseness(game(nfl, 20, 28, period = 3)))
        assertEquals(FollowCloseness.OTHER, followCloseness(game(nfl, 20, 29, period = 4)))
        assertEquals(FollowCloseness.BLOWOUT, followCloseness(game(nfl, 0, 17, period = 4)))
        assertEquals(FollowCloseness.OTHER, followCloseness(game(nfl, null, null, period = 4)))
        assertEquals(FollowCloseness.OTHER, followCloseness(game(nfl, 0, 0)))
        assertEquals(FollowCloseness.CLOSE_AND_LATE, followCloseness(game("soccer/eng.1", 1, 1, clock = 70 * 60)))
        assertEquals(FollowCloseness.CLOSE, followCloseness(game("soccer/eng.1", 1, 1, clock = 69 * 60)))
        assertEquals(FollowCloseness.CLOSE_AND_LATE, followCloseness(game("baseball/mlb", 3, 5, period = 7)))
        assertEquals(FollowCloseness.CLOSE, followCloseness(game("baseball/mlb", 3, 5, period = 6)))
    }

    @Test
    fun followedTeamsThenTheLeagueThenTheGame() {
        val blowout = game("football/nfl", 0, 30, period = 4, id = "blowout")
        val close = game("football/nfl", 20, 21, period = 4, id = "close")
        val basket = game(nba, 90, 91, period = 4, id = "basket")
        val mine = game("hockey/nhl", 0, 5, period = 3, id = "mine")
        val games = listOf(basket, blowout, mine, close)
        assertEquals(listOf("mine", "close", "blowout", "basket"),
            followStartOrder(games, mapOf("basket" to 9L), FollowRank { it.id == "mine" }).map { it.id })
        // The viewer's own order; and every live game comes up once before one repeats.
        assertEquals(listOf("basket", "blowout", "close"),
            followNextOrder(games, emptyMap(), "mine", listOf("close"), FollowRank(followOrder(listOf("nba")))).map { it.id })
    }

    // ---- The NBA rule of Follow the action ----

    @Test
    fun aBasketOfACloseFourthQuarterIsForFollowOnlyUntilTheLastFiveMinutes() {
        val before = game(nba, 88, 90, period = 4, clock = 600)
        val after = game(nba, 90, 90, period = 4, clock = 590)
        assertNull(cardEventBetween(before, after, 1L))
        val basket = assertNotNull(followOnlyEventBetween(before, after, 1L))
        assertEquals(CardKind.SCORE, basket.kind)
        assertTrue(basket.followOnly)
        // From there on it is an event like any other, and never both.
        val late = game(nba, 92, 90, period = 4, clock = 300)
        assertNotNull(cardEventBetween(after, late, 1L))
        assertNull(followOnlyEventBetween(after, late, 1L))
        assertNull(followOnlyEventBetween(before, game(nba, 90, 96, period = 4, clock = 590), 1L))
        assertNull(followOnlyEventBetween(game(nba, 88, 90, period = 3), game(nba, 90, 90, period = 3), 1L))
        val college = "basketball/mens-college-basketball"
        assertNull(followOnlyEventBetween(game(college, 60, 62, period = 2, clock = 600), game(college, 62, 62, period = 2, clock = 590), 1L))
    }

    @Test
    fun theTrackerKeepsThoseBasketsApart() {
        val tracker = CardTracker()
        tracker.update(listOf(game(nba, 88, 90, period = 4, clock = 600)), 1L)
        assertTrue(tracker.update(listOf(game(nba, 90, 90, period = 4, clock = 590)), 2L).isEmpty())
        assertEquals(listOf(nba), tracker.followOnly.map { it.gameId })
        assertTrue(tracker.update(listOf(game(nba, 90, 90, period = 4, clock = 580)), 3L).isEmpty())
        assertTrue(tracker.followOnly.isEmpty())
    }

    @Test
    fun aCloseNbaFourthQuarterIsNotLeftInItsLastFiveMinutesOnly() {
        assertFalse(followLateWindow(game(nba, 74, 76, period = 4, clock = 7 * 60 + 31)))
        assertTrue(followLateWindow(game(nba, 74, 76, period = 4, clock = 4 * 60 + 50)))
        assertFalse(followLateWindow(game(nba, 90, 95, period = 3, clock = 10)))
        assertTrue(followLateWindow(game(nba, 90, 99, period = 5, clock = 200)))
    }
}
