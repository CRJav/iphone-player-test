package com.nuvio.app.features.livetv.sports.cards

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FollowActionTest {

    private fun game(id: String, start: Long = 0L, state: CardGameState = CardGameState.LIVE) =
        CardGame(id = id, leagueId = "football/nfl", state = state, startMs = start)

    private fun event(id: String, kind: CardKind = CardKind.SCORE) = CardEvent(kind, CardWord.SCORE, game(id), 0L)

    private fun following(id: String) = FollowState().apply { start(id, 0L) }

    // ---- The least time on one game ----

    @Test
    fun aScoreElsewhereSwitchesOnceTheTimeIsOver() {
        val f = following("a")
        assertEquals(60_000L, f.remainingMs(0L))
        assertNull(f.onEvent(event("b"), 59_999L))
        assertEquals("b", f.onEvent(event("b"), 60_000L)?.gameId)
        assertEquals("b", f.currentGameId)
    }

    @Test
    fun theNewestEventInsideTheTimeWaitsUntilItIsOver() {
        val f = following("a")
        assertNull(f.onEvent(event("b"), 10_000L))
        assertNull(f.onEvent(event("c"), 40_000L))
        assertNull(f.tick(59_999L))
        assertEquals("c", f.tick(60_000L)?.gameId)
        assertNull(f.tick(200_000L)) // used up
    }

    @Test
    fun anOlderEventNeverTakesThePlaceOfANewerOne() {
        val f = following("a")
        f.keep(event("b").copy(atMs = 5_000L))
        f.keep(event("c").copy(atMs = 4_000L))
        assertNull(f.onEvent(event("d").copy(atMs = 3_000L), 6_000L))
        assertEquals("b", f.pending?.gameId)
        f.keep(event("c").copy(atMs = 6_000L))
        assertEquals("c", f.pending?.gameId)
        // Not the followed game itself, and no final.
        f.keep(event("a").copy(atMs = 9_000L))
        f.keep(event("e", CardKind.FINAL).copy(atMs = 9_000L))
        assertEquals("c", f.pending?.gameId)
    }

    @Test
    fun theFollowedGameAFinalAndABigPlayNeverSwitch() {
        val f = following("a")
        assertNull(f.onEvent(event("a"), 100_000L))
        assertNull(f.onEvent(event("b", CardKind.FINAL), 100_000L))
        assertNull(f.onEvent(event("b", CardKind.BIG_PLAY), 100_000L))
        f.queueIfEmpty(event("b", CardKind.BIG_PLAY))
        assertNull(f.pending)
        assertEquals("b", f.onEvent(event("b", CardKind.START), 100_000L)?.gameId)
    }

    @Test
    fun nothingHappensWhileFollowIsOff() {
        val f = FollowState()
        assertNull(f.onEvent(event("b"), 200_000L))
        f.moveTo("b", 5L)
        assertNull(f.currentGameId)
        f.start("a", 0L)
        f.onEvent(event("b"), 1_000L)
        f.stop()
        assertNull(f.pending)
        assertNull(f.tick(200_000L))
    }

    @Test
    fun ofTwoEventsInOneReadTheSecondWaitsTheFullTime() {
        val f = following("a")
        assertEquals("b", f.onEvent(event("b"), 100_000L)?.gameId)
        assertNull(f.onEvent(event("c"), 100_000L))
        assertEquals("c", f.pending?.gameId)
        assertNull(f.tick(159_999L))
        assertEquals("c", f.tick(160_000L)?.gameId)
    }

    @Test
    fun releasePutsTheGameBeforeBackUntilTheSwitchIsMade() {
        val f = following("a")
        f.onEvent(event("b"), 100_000L)
        f.release()
        assertEquals("a", f.currentGameId)
        assertEquals(60_000L, f.allowedAtMs)
        assertEquals("b", f.onEvent(event("b"), 100_000L)?.gameId) // may be tried again
        f.switched()
        f.release()
        assertEquals("b", f.currentGameId)
    }

    @Test
    fun aQueuedFallbackNeverReplacesAWaitingEvent() {
        val f = following("a")
        f.queueIfEmpty(event("a"))
        assertNull(f.pending)
        val fallback = event("b")
        f.queueIfEmpty(fallback)
        f.queueIfEmpty(event("c"))
        assertEquals("b", f.pending?.gameId)
        f.dropPending(event("b")) // equal, but not this very object
        assertNotNull(f.pending)
        f.dropPending(fallback)
        assertNull(f.pending)
    }

    @Test
    fun aBasketForFollowAloneWaitsOnlyWhenNothingElseDoes() {
        fun basket(id: String, atMs: Long) = event(id).copy(atMs = atMs, followOnly = true)
        val f = following("a")
        f.keep(basket("b", 5_000L))
        f.keep(basket("c", 6_000L))
        assertEquals("c", f.pending?.gameId)
        // A touchdown takes its place, also one that is older.
        f.keep(event("d").copy(atMs = 4_000L))
        assertEquals("d", f.pending?.gameId)
        f.keep(basket("b", 7_000L))
        assertNull(f.onEvent(basket("b", 8_000L), 8_000L))
        f.queueIfEmpty(basket("b", 8_000L))
        assertEquals("d", f.pending?.gameId)
        // Not either when the time is over and only the provider holds the touchdown back.
        assertNull(f.onEvent(basket("b", 70_000L), 70_000L))
        assertEquals("d", f.tick(70_000L)?.gameId)
        assertEquals("b", f.onEvent(basket("b", 140_000L), 140_000L)?.gameId)
    }

    @Test
    fun aMoveByChoiceStartsTheTimeAgainAndKeepsAnotherGamesEvent() {
        val f = following("a")
        f.onEvent(event("c"), 10_000L)
        f.moveTo("b", 50_000L)
        assertEquals("b", f.currentGameId)
        assertNull(f.tick(109_999L))
        assertEquals("c", f.tick(110_000L)?.gameId)

        val own = following("a")
        own.onEvent(event("b"), 10_000L)
        own.moveTo("b", 20_000L) // the waiting event was about b itself
        assertNull(own.pending)
    }

    // ---- Which game ----

    private fun ids(games: List<CardGame>) = games.map { it.id }

    @Test
    fun theLastEventComesFirstThenTheLatestStart() {
        val games = listOf(game("a"), game("b", start = 100L), game("c"), game("d", start = 900L))
        assertEquals(listOf("c", "a", "d", "b"), ids(followStartOrder(games, mapOf("a" to 100L, "c" to 200L))))
        assertEquals(listOf("a", "c"), ids(followStartOrder(listOf(game("a"), game("c")), emptyMap()))) // same start: as given
    }

    @Test
    fun nextGameTriesGamesAlreadyLeftLast() {
        val games = listOf(game("a"), game("b"), game("c"), game("d"))
        val events = mapOf("b" to 300L, "c" to 200L)
        assertEquals(listOf("b", "c", "d"), ids(followNextOrder(games, events, "a", emptyList())))
        assertEquals(listOf("d", "b", "c"), ids(followNextOrder(games, events, "a", listOf("b", "c"))))
        assertEquals(listOf("a", "d", "c"), ids(followNextOrder(games, events, "b", listOf("b", "c"))))
        assertEquals(listOf("b"), ids(followNextOrder(listOf(game("a"), game("b")), events, "a", listOf("gone", "b"))))
        assertEquals(emptyList(), ids(followNextOrder(listOf(game("a")), events, "a", emptyList())))
    }

    @Test
    fun nextGameShowsEveryGameBeforeOneRepeats() {
        val games = listOf(game("a"), game("b"), game("c"))
        val events = mapOf("a" to 100L, "b" to 200L)
        var current = "a"
        var left = emptyList<String>()
        val picks = (1..4).map {
            val next = followNextOrder(games, events, current, left).first().id
            left = followLeftAfter(left, current, next)
            current = next
            next
        }
        assertEquals(listOf("b", "c", "a", "b"), picks)
    }

    @Test
    fun aScoreInBetweenAlsoCountsAsAGameThatCameUp() {
        val games = listOf(game("a"), game("b"), game("c"), game("d"))
        val events = mapOf("a" to 100L, "b" to 200L, "c" to 300L)
        // From a to c for a score, then on after quiet times.
        var left = followLeftAfter(emptyList(), "a", "c")
        var current = "c"
        val picks = (1..4).map {
            val next = followNextOrder(games, events, current, left).first().id
            left = followLeftAfter(left, current, next)
            current = next
            next
        }
        assertEquals(listOf("b", "d", "a", "c"), picks)
    }

    @Test
    fun theGamesLeftHaveNoDoubles() {
        assertEquals(listOf("a"), followLeftAfter(emptyList(), "a", "b"))
        assertEquals(listOf("c", "a"), followLeftAfter(listOf("b", "c"), "a", "b"))
        assertEquals(listOf("c", "a"), followLeftAfter(listOf("a", "c"), "a", "b"))
        assertEquals(listOf("c"), followLeftAfter(listOf("c"), null, "b"))
    }

    @Test
    fun theFallbackIsTheBestOtherLiveGameAsAStart() {
        val games = listOf(game("a"), game("b", start = 10L), game("c", start = 20L))
        val fallback = followFallbackEvent(games, "a", emptyMap(), 5L)
        assertEquals("c", fallback?.gameId)
        assertEquals(CardKind.START, fallback?.kind)
        assertEquals("b", followFallbackEvent(games, "a", mapOf("b" to 50L), 5L)?.gameId)
        assertNull(followFallbackEvent(listOf(game("a")), "a", emptyMap(), 5L))
    }

    @Test
    fun onlyTheEndOfTheFollowedGameCounts() {
        assertTrue(followedGameEnded(event("a", CardKind.FINAL), "a"))
        assertFalse(followedGameEnded(event("a"), "a"))
        assertFalse(followedGameEnded(event("b", CardKind.FINAL), "a"))
        assertFalse(followedGameEnded(event("a", CardKind.FINAL), null))
        assertFalse(followReturnedGameOver(game("a")))
        assertTrue(followReturnedGameOver(game("a", state = CardGameState.FINISHED)))
        assertTrue(followReturnedGameOver(null))
    }

    @Test
    fun theCountdownIsRoundedUp() {
        assertEquals("0:48", followCountdown(48_000L))
        assertEquals("0:48", followCountdown(47_100L))
        assertEquals("1:30", followCountdown(90_000L))
        assertEquals("0:01", followCountdown(1L))
        assertEquals("0:00", followCountdown(-5L))
    }

    // ---- Cards while following ----

    @Test
    fun cardsOfTheLeaguesFollowRunsAreHeldBack() {
        assertTrue(followHoldsBackCard(following = true, leagueRun = true, kind = CardKind.SCORE, bigPlaysWhileFollowing = true))
        assertTrue(followHoldsBackCard(following = true, leagueRun = true, kind = CardKind.BIG_PLAY, bigPlaysWhileFollowing = false))
        assertFalse(followHoldsBackCard(following = true, leagueRun = true, kind = CardKind.BIG_PLAY, bigPlaysWhileFollowing = true))
        assertFalse(followHoldsBackCard(following = true, leagueRun = false, kind = CardKind.SCORE, bigPlaysWhileFollowing = false))
        assertFalse(followHoldsBackCard(following = false, leagueRun = true, kind = CardKind.SCORE, bigPlaysWhileFollowing = false))
    }

    @Test
    fun aTappedCardKeepsFollowExceptAFinal() {
        for (kind in CardKind.entries) {
            assertEquals(kind != CardKind.FINAL, cardTapKeepsFollow(true, kind), "$kind")
            assertFalse(cardTapKeepsFollow(false, kind), "$kind")
        }
    }

    @Test
    fun onlyAScoreThatMustWaitGetsAHeldCard() {
        assertEquals(58_000L, heldScoreCard(CardKind.SCORE, 10_000L, 58_000L))
        assertNull(heldScoreCard(CardKind.SCORE, 58_000L, 58_000L)) // switched to at once
        for (kind in listOf(CardKind.START, CardKind.FINAL, CardKind.BIG_PLAY)) assertNull(heldScoreCard(kind, 10_000L, 58_000L), "$kind")
    }

    @Test
    fun theLineOfAHeldCardStaysWhileItsGameIsTheOneWaiting() {
        fun line(following: Boolean = true, now: Long = 10_000L, pending: String? = "b") =
            heldScoreLine(CardKind.SCORE, following, now, 58_000L, pending, "b")
        assertEquals(58_000L, line())
        assertNull(line(pending = "c"))
        assertNull(line(pending = null))
        assertNull(line(following = false))
        assertNull(line(now = 58_000L))
    }

    @Test
    fun anyOtherChannelEndsFollow() {
        assertFalse(followEndsOnReport(true, "x", "x"))
        assertTrue(followEndsOnReport(true, "x", "y"))
        assertTrue(followEndsOnReport(true, "x", null)) // a film
        assertFalse(followEndsOnReport(false, "x", "y"))
    }

    // ---- Channels that fail ----

    @Test
    fun aFailedChannelIsSkippedForHalfAnHourForItsGameOnly() {
        val failed = FailedPicks<String>()
        failed.mark("a", "x", 0L)
        failed.mark("a", "y", 60_000L)
        assertEquals(setOf("x", "y"), failed.failed("a", FAILED_PICK_TTL_MS - 1))
        assertEquals(setOf("y"), failed.failed("a", FAILED_PICK_TTL_MS))
        assertEquals(emptySet(), failed.failed("a", FAILED_PICK_TTL_MS + 60_000L))
        assertEquals(emptySet(), failed.failed("b", 0L))
    }

    @Test
    fun aPickByHandOrTheEndOfTheGameForgetsTheFailure() {
        val failed = FailedPicks<String>()
        failed.mark("a", "x", 0L)
        failed.mark("a", "y", 0L)
        failed.forgive("a", "x")
        assertEquals(setOf("y"), failed.failed("a", 1L))
        failed.clear("a")
        assertEquals(emptySet(), failed.failed("a", 1L))
    }

    @Test
    fun threeFailuresInsideAMinuteAreAStreak() {
        val s = FailureStreak<Int>()
        assertNull(s.record(0L, "a", 1))
        assertNull(s.record(20_000L, "a", 2))
        assertEquals(listOf("a" to 1, "a" to 2, "b" to 3), s.record(40_000L, "b", 3))
        assertNull(s.record(41_000L, "a", 4)) // a new streak begins

        val slow = FailureStreak<Int>()
        assertNull(slow.record(0L, "a", 1))
        assertNull(slow.record(30_000L, "a", 2))
        assertNull(slow.record(60_000L, "a", 3)) // the first is a minute old
        slow.clear()
        assertNull(slow.record(61_000L, "a", 4))
    }
}
