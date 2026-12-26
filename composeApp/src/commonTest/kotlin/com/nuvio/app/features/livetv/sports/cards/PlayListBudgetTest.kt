package com.nuvio.app.features.livetv.sports.cards

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlayListBudgetTest {
    private val now = 1_000_000L

    private fun games(prefix: String, count: Int) =
        (1..count).map { CardGame("$prefix$it", "football/college-football", CardGameState.LIVE, 0L) }

    private fun PlayListBudget.ids(games: List<CardGame>, nowMs: Long): List<String> =
        pick(games, { it.id.startsWith("mine") }, nowMs).map { it.id }

    @Test
    fun noMoreThanEightInARoundAndTwentyFourInAMinute() {
        val budget = PlayListBudget()
        var sent = 0
        for (round in 0 until 6) {
            val at = now + round * 5_000L
            budget.pick(games("a", 40), { false }, at)
            val before = sent
            repeat(20) { if (budget.take(at)) sent++ }
            assertTrue(sent - before <= 8)
        }
        assertEquals(24, sent)
        assertEquals(emptyList<String>(), budget.ids(games("a", 40), now + 59_000L))
        // The first eight are a minute old now.
        assertEquals(8, budget.ids(games("a", 40), now + 60_000L).size)
    }

    @Test
    fun followedGamesGoFirstButNeverTakeEveryPlace() {
        val budget = PlayListBudget()
        assertEquals(listOf("mine1", "mine2", "a1", "a2", "a3", "a4", "a5", "a6"), budget.ids(games("a", 9) + games("mine", 2), now))
        val ids = budget.ids(games("a", 9) + games("mine", 12), now)
        assertEquals(7, ids.count { it.startsWith("mine") })
        assertEquals("a1", ids.last())
        assertEquals(8, budget.ids(games("mine", 12), now).size)
    }

    @Test
    fun everyGameGetsItsTurn() {
        val budget = PlayListBudget()
        val all = games("a", 20) + games("mine", 9)
        val seen = HashSet<String>()
        for (round in 0 until 20) {
            val at = now + round * 20_000L
            for (id in budget.ids(all, at)) {
                if (budget.take(at)) budget.read(id, at)
                seen += id
            }
        }
        assertEquals(all.map { it.id }.toSet<String>(), seen.toSet<String>())
    }

    @Test
    fun aGameCutOffHalfwayGoesOnFirst() {
        val budget = PlayListBudget(perRound = 2)
        assertEquals(listOf("a1", "a2"), budget.ids(games("a", 4), now))
        budget.read("a2", now)
        assertEquals(listOf("a1", "a3"), budget.ids(games("a", 4), now + 1))
        assertTrue(budget.readLately("a2", now + 59_999L))
        assertFalse(budget.readLately("a2", now + 60_000L))
        assertFalse(budget.readLately("a1", now))
    }

    @Test
    fun forgettingTheGamesKeepsTheRequestsCounted() {
        val budget = PlayListBudget(perRound = 1, perMinute = 1)
        budget.pick(games("a", 1), { false }, now)
        assertTrue(budget.take(now))
        budget.forgetExcept(emptySet())
        budget.pick(games("a", 1), { false }, now + 1)
        assertFalse(budget.take(now + 1))
    }
}
