package com.nuvio.app.features.livetv.sports.cards

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CardQueueTest {

    private fun event(id: String, kind: CardKind = CardKind.SCORE, word: CardWord = CardWord.SCORE, at: Long = 0L) =
        CardEvent(kind, word, CardGame(id = id, leagueId = "football/nfl", state = CardGameState.LIVE, startMs = 0L), at)

    // ---- The delay ----

    @Test
    fun theDelayIsForTheGameWatchedOnly() {
        assertEquals(30_000L, cardDelayMs(30_000L, true, "a", "a"))
        assertEquals(0L, cardDelayMs(30_000L, true, "a", "b"))
    }

    @Test
    fun anUnknownGameWaitsToo() {
        assertEquals(30_000L, cardDelayMs(30_000L, true, null, "b"))
        assertEquals(30_000L, cardDelayMs(30_000L, true, "a", null))
    }

    @Test
    fun noDelayWithoutALiveChannelOrWithTheDelayOff() {
        assertEquals(0L, cardDelayMs(30_000L, false, "a", "a"))
        assertEquals(0L, cardDelayMs(30_000L, false, null, "b"))
        assertEquals(0L, cardDelayMs(0L, true, "a", "a"))
    }

    // ---- One card at a time ----

    @Test
    fun theFirstCardShowsAtOnceAndClosesAfterFifteenSeconds() {
        val q = CardQueue()
        assertTrue(q.offer(event("a"), 0L, null))
        assertEquals("a", q.current?.gameId)
        assertFalse(q.tick(14_999L, null))
        assertTrue(q.tick(15_000L, null))
        assertNull(q.current)
        assertNull(q.msUntilNextChange(15_000L))
    }

    @Test
    fun theNextCardWaitsForTheOneOnScreen() {
        val q = CardQueue(showMs = 10_000L)
        q.offer(event("a"), 0L, null)
        assertFalse(q.offer(event("b"), 1_000L, null))
        assertEquals("a", q.current?.gameId)
        assertEquals(1, q.waitingCount)
        assertTrue(q.tick(10_000L, null))
        assertEquals("b", q.current?.gameId)
        assertEquals(0, q.waitingCount)
        assertEquals(10_000L, q.msUntilNextChange(10_000L))
    }

    @Test
    fun aSwipeShowsTheNextOne() {
        val q = CardQueue()
        q.offer(event("a"), 0L, null)
        q.offer(event("b"), 0L, null)
        assertTrue(q.dismiss(2_000L, null))
        assertEquals("b", q.current?.gameId)
        assertTrue(q.dismiss(3_000L, null))
        assertNull(q.current)
        assertFalse(q.dismiss(4_000L, null))
    }

    @Test
    fun waitingCardsShowByRankAndEqualRanksInTheOrderTheyCame() {
        val q = CardQueue(showMs = 1_000L)
        q.offer(event("shown"), 0L, null)
        q.offer(event("start", CardKind.START, CardWord.START), 1L, null)
        q.offer(event("final", CardKind.FINAL, CardWord.FINAL), 2L, null)
        q.offer(event("big", CardKind.BIG_PLAY, CardWord.SACK), 3L, null)
        q.offer(event("fg", word = CardWord.FIELD_GOAL), 4L, null)
        q.offer(event("score"), 5L, null)
        q.offer(event("goal", word = CardWord.GOAL), 6L, null)
        q.offer(event("td", word = CardWord.TOUCHDOWN), 7L, null)
        val order = (1..7).map {
            q.tick(it * 1_000L, null)
            q.current?.gameId
        }
        assertEquals(listOf<String?>("goal", "td", "fg", "score", "big", "final", "start"), order)
    }

    @Test
    fun aNewTimeOnScreenCountsFromTheNextCard() {
        val q = CardQueue(showMs = 5_000L)
        q.offer(event("a"), 0L, null)
        q.offer(event("b"), 0L, null)
        q.showMs = 15_000L
        assertFalse(q.tick(4_999L, null))
        assertTrue(q.tick(5_000L, null))
        assertEquals("b", q.current?.gameId)
        assertEquals(15_000L, q.msUntilNextChange(5_000L))
    }

    // ---- At most four waiting for one game ----

    @Test
    fun aGameKeepsFourWaitingCardsAndAScoreOutlivesAPlainPlay() {
        val q = CardQueue()
        q.offer(event("a"), 0L, null)
        q.offer(event("b", word = CardWord.TOUCHDOWN), 1L, null)
        repeat(6) { q.offer(event("b", CardKind.BIG_PLAY, CardWord.RUN), 2L + it, null) }
        q.offer(event("c"), 9L, null) // another game has its own four
        assertEquals(CARD_MAX_WAITING_PER_GAME + 1, q.waitingCount)
        q.dismiss(100L, null)
        assertEquals(CardWord.TOUCHDOWN, q.current?.word)
    }

    @Test
    fun theCapNeverDropsAFinalOrAStart() {
        val q = CardQueue()
        q.offer(event("a"), 0L, null)
        q.offer(event("b", CardKind.FINAL, CardWord.FINAL), 1L, null)
        q.offer(event("b", CardKind.START, CardWord.START), 2L, null)
        repeat(5) { q.offer(event("b", word = CardWord.TOUCHDOWN), 3L + it, null) }
        assertEquals(4, q.waitingCount)
        val kinds = (1..4).map {
            q.dismiss(100L + it, null)
            q.current?.kind
        }
        assertEquals(listOf<CardKind?>(CardKind.SCORE, CardKind.SCORE, CardKind.FINAL, CardKind.START), kinds)
    }

    // ---- Held back ----

    @Test
    fun aDelayedCardShowsWhenDueWithItsOwnData() {
        val q = CardQueue(showMs = 10_000L)
        val e = event("a", at = 1_000L)
        assertFalse(q.offer(e, 1_000L, null, delayMs = 30_000L))
        assertNull(q.current)
        assertEquals(30_000L, q.msUntilNextChange(1_000L))
        assertFalse(q.tick(30_999L, null))
        assertTrue(q.tick(31_000L, null))
        assertEquals(e, q.current)
        assertFalse(q.tick(40_999L, null)) // the time on screen starts when it appears
        assertTrue(q.tick(41_000L, null))
    }

    @Test
    fun theDelayCountsFromThePlayItself() {
        val q = CardQueue()
        q.offer(event("a", at = 1_000L), 21_000L, null, delayMs = 30_000L) // seen 20 s after the play
        assertEquals(10_000L, q.msUntilNextChange(21_000L))
        val late = CardQueue()
        assertTrue(late.offer(event("a", at = 1_000L), 40_000L, null, delayMs = 30_000L)) // already past: now
    }

    @Test
    fun aWaitingCardIsDroppedWhenItIsOldNews() {
        assertEquals(31_000L, cardMaxWaitMs(10_000L))
        assertEquals(61_000L, cardMaxWaitMs(30_000L))
        val q = CardQueue()
        q.offer(event("a"), 0L, null)
        q.offer(event("b"), 0L, null)
        q.offer(event("c", at = 25_000L), 25_000L, null)
        q.dismiss(32_000L, null) // b is 32 s past its due time
        assertEquals("c", q.current?.gameId)
        assertEquals(0, q.waitingCount)
    }

    @Test
    fun oldNewsCountsFromTheDueTimeNotFromThePlay() {
        val q = CardQueue()
        q.offer(event("a"), 0L, null, delayMs = 60_000L)
        assertTrue(q.tick(91_000L, null))
        val late = CardQueue()
        late.offer(event("a"), 0L, null, delayMs = 60_000L)
        assertFalse(late.tick(91_001L, null))
        assertEquals(0, late.waitingCount)
    }

    // ---- Cards that may not show ----

    @Test
    fun noCardForTheGamePlaying() {
        val q = CardQueue()
        assertFalse(q.offer(event("a"), 0L, "a"))
        assertNull(q.current)
        assertEquals(0, q.waitingCount)
        q.offer(event("b"), 0L, "a")
        assertTrue(q.tick(1_000L, "b")) // its game is now the one playing
        assertNull(q.current)
    }

    @Test
    fun thePlayingGameAndSkipAreAskedWhenTheCardWouldAppear() {
        val q = CardQueue()
        for (id in listOf("a", "b", "c")) q.offer(event(id), 0L, null, delayMs = 30_000L)
        assertTrue(q.tick(30_000L, "a", skip = { it.gameId == "b" }))
        assertEquals("c", q.current?.gameId)
        assertEquals(0, q.waitingCount)
    }

    @Test
    fun removeWaitingLeavesTheCardOnScreen() {
        val q = CardQueue()
        for (id in listOf("a", "b", "c")) q.offer(event(id), 0L, null)
        assertEquals(1, q.removeWaiting { it.gameId == "b" })
        assertEquals(0, q.removeWaiting { it.gameId == "a" })
        assertEquals("a", q.current?.gameId)
        assertEquals(1, q.waitingCount)
    }

    @Test
    fun clearDropsTheWaitingCardsToo() {
        val q = CardQueue()
        q.offer(event("a"), 0L, null, delayMs = 30_000L)
        q.clear()
        assertNull(q.msUntilNextChange(1L))
        assertFalse(q.tick(30_000L, null))
    }

    @Test
    fun theDefaultTimeOnScreenIsOneOfTheChoices() {
        assertEquals(15, CARD_SHOW_DEFAULT_SECONDS)
        assertTrue(CARD_SHOW_DEFAULT_SECONDS in CARD_SHOW_SECONDS)
    }
}
