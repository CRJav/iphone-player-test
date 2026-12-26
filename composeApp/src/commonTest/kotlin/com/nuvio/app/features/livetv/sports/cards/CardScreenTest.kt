package com.nuvio.app.features.livetv.sports.cards

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CardScreenTest {
    private val queue = CardQueue(showMs = 10_000L)
    private val screen = CardScreen(queue)
    private val none: (CardEvent) -> Boolean = { false }

    private fun score(id: String, atMs: Long = 0L) =
        CardEvent(CardKind.SCORE, CardWord.SCORE, CardGame(id, "football/nfl", CardGameState.LIVE, 0L), atMs)

    @Test
    fun onlyTheTimeItCouldBeSeenCounts() {
        queue.offer(score("a"), 0L, null)
        screen.advance(0L, true, null, none)
        assertFalse(screen.advance(5_000L, true, null, none))
        // The controls are up for 20 seconds.
        assertFalse(screen.advance(25_000L, false, null, none))
        assertFalse(screen.advance(29_000L, true, null, none))
        assertEquals("a", queue.current?.gameId)
        assertTrue(screen.advance(30_000L, true, null, none))
        assertNull(queue.current)
    }

    @Test
    fun aCardHiddenTooLongGoes() {
        queue.offer(score("a"), 0L, null)
        screen.advance(0L, false, null, none)
        assertFalse(screen.advance(30_000L, false, null, none))
        assertTrue(screen.advance(32_000L, false, null, none))
        assertNull(queue.current)
    }

    @Test
    fun theNextCardGetsItsOwnTime() {
        queue.offer(score("a"), 0L, null)
        queue.offer(score("b"), 0L, null)
        screen.advance(0L, true, null, none)
        assertTrue(screen.advance(10_000L, true, null, none))
        assertEquals("b", queue.current?.gameId)
        assertFalse(screen.advance(19_000L, true, null, none))
        assertTrue(screen.advance(20_000L, true, null, none))
    }

    @Test
    fun aCardGoesAtOnceWhenItsGameIsWatchedOrNoLongerAllowed() {
        queue.offer(score("a"), 0L, null)
        screen.advance(0L, true, null, none)
        assertTrue(screen.advance(1_000L, true, "a", none))
        queue.offer(score("b"), 1_000L, null)
        screen.advance(1_000L, true, null, none)
        assertTrue(screen.advance(2_000L, true, null) { it.gameId == "b" })
        assertNull(queue.current)
    }
}
