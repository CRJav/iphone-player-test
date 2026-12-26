package com.nuvio.app.features.livetv.sports.cards

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** "before" played when the card was tapped, "card" is the channel of its game, "next" the one the app tries after it, "other" any other. */
class CardReturnTest {

    private fun tapped() = CardReturn<String, String>().apply { set("before", "data", "card") }

    private fun arrived() = tapped().apply { onPlaying("card") }

    private fun assertBack(expected: CardReturn.Back<String>, way: CardReturn<String, String>) = assertEquals(expected, way.take())

    private fun assertGoes(way: CardReturn<String, String>) {
        assertBack(CardReturn.Back.Go("data"), way)
        assertTrue(way.finishReturn())
    }

    @Test
    fun oneBackReturnsAndTheNextLeavesAsUsual() {
        val r = arrived()
        assertTrue(r.isSet)
        assertGoes(r)
        assertFalse(r.isSet)
        r.onPlaying("before")
        assertBack(CardReturn.Back.None, r)
    }

    @Test
    fun theWayBackOpensOnceTheCardsChannelPlays() {
        val r = tapped()
        assertBack(CardReturn.Back.None, r)
        r.onPlaying("before") // the old player, just before it is gone
        assertTrue(r.isSet)
        r.onPlaying("card")
        r.onPlaying("card")
        assertGoes(r)
    }

    @Test
    fun anythingElseThatPlaysClearsIt() {
        for (key in listOf("other", "before", null)) {
            val r = arrived()
            r.onPlaying(key)
            assertFalse(r.isSet, "$key")
            assertBack(CardReturn.Back.None, r)
        }
        val early = tapped()
        early.onPlaying("other")
        assertFalse(early.isSet)
        val closed = arrived()
        closed.clear()
        assertFalse(closed.isSet)
    }

    @Test
    fun noWayBackFromNothingOrToTheSameChannel() {
        val r = CardReturn<String, String>()
        r.set(null, "data", "card")
        assertFalse(r.isSet)
        r.set("before", null, "card")
        assertFalse(r.isSet)
        r.set("card", "data", "card")
        assertFalse(r.isSet)
    }

    @Test
    fun aSecondTapReplacesTheFirst() {
        val r = arrived()
        r.set("card", "data 2", "other")
        r.onPlaying("other")
        assertBack(CardReturn.Back.Go("data 2"), r)
    }

    // ---- The app moves the card's game to another channel ----

    @Test
    fun aRetryMovesTheWayBackAlong() {
        val r = arrived()
        r.retarget("card", "next")
        r.onPlaying("card") // the old player's late report
        assertTrue(r.isSet)
        r.onPlaying("next")
        assertGoes(r)

        val before = arrived()
        before.retarget("card", "next")
        assertGoes(before) // Back before the next channel reports
    }

    @Test
    fun aRetryBeforeTheCardsChannelPlayedArrivesOnTheNextOne() {
        val r = tapped()
        r.retarget("card", "next")
        r.onPlaying("before")
        assertBack(CardReturn.Back.None, r)
        r.onPlaying("next")
        assertGoes(r)
    }

    @Test
    fun onceTheNextChannelPlaysTheOldOneClearsItToo() {
        val r = arrived()
        r.retarget("card", "next")
        r.onPlaying("next")
        r.onPlaying("card")
        assertFalse(r.isSet)
        val unrelated = arrived()
        unrelated.retarget("other", "next")
        unrelated.onPlaying("next")
        assertFalse(unrelated.isSet)
    }

    // ---- While the return is being made ----

    @Test
    fun aSecondBackWhileReturningDoesNothing() {
        val r = arrived()
        assertBack(CardReturn.Back.Go("data"), r)
        assertBack(CardReturn.Back.InProgress, r)
        assertTrue(r.finishReturn())
        assertFalse(r.finishReturn())
        assertBack(CardReturn.Back.None, r)
    }

    @Test
    fun anotherChannelOrClosingCancelsTheReturn() {
        val changed = arrived()
        changed.take()
        changed.onPlaying("other")
        assertFalse(changed.finishReturn())
        val closed = arrived()
        closed.take()
        closed.clear()
        assertFalse(closed.finishReturn())
    }

    @Test
    fun theCardsOwnChannelAndARetryDoNotCancelTheReturn() {
        val r = arrived()
        r.take()
        r.onPlaying("card")
        r.retarget("card", "next")
        r.onPlaying("card")
        r.onPlaying("next")
        assertTrue(r.finishReturn())
    }

    // ---- Follow the action comes along ----

    private val before = FollowBefore("a", "before")

    @Test
    fun followIsRememberedOnlyWhenItsOwnChannelPlays() {
        assertEquals(before, followSnapshotForCard(true, false, "before", before))
        assertNull(followSnapshotForCard(false, false, "before", before))
        assertNull(followSnapshotForCard(true, true, "before", before)) // in the middle of its own switch
        assertNull(followSnapshotForCard(true, false, "other", before))
        assertNull(followSnapshotForCard(true, false, null, before))
    }

    @Test
    fun followGoesBackOnlyToTheChannelItWasOnAndOnlyWhileOn() {
        assertEquals(before, followAfterReturn(before, true, "before"))
        assertNull(followAfterReturn(before, false, "before"))
        assertNull(followAfterReturn(before, true, "other"))
        assertNull(followAfterReturn(FollowBefore(null, "before"), true, "before"))
        assertNull(followAfterReturn(null, true, "before"))
    }

    @Test
    fun afterTheWayBackFollowStaysTheFullTimeAndKeepsTheWaitingEvent() {
        val f = FollowState()
        f.start("a", 0L)
        f.onEvent(CardEvent(CardKind.SCORE, CardWord.SCORE, CardGame("c", "football/nfl", CardGameState.LIVE, 0L), 0L), 10_000L)
        f.moveTo("b", 50_000L) // the card was tapped
        f.moveTo("a", 80_000L) // one Back
        assertEquals("a", f.currentGameId)
        assertNull(f.tick(139_999L))
        assertEquals("c", f.tick(140_000L)?.gameId)
    }
}
