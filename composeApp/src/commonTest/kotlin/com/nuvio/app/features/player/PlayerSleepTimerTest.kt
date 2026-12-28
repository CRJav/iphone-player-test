package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlayerSleepTimerTest {
    private val timer = PlayerSleepTimer()

    private fun check(nowMs: Long, isPlaying: Boolean = true, itemEnded: Boolean = false, offered: Boolean = true) =
        timer.check(nowMs, isPlaying, itemEnded, offered)

    @Test
    fun itEndsAtItsTimeAndOnlyOnce() {
        timer.start(15, nowMs = 1_000L)
        assertFalse(check(15 * 60_000L + 999L))
        assertTrue(check(15 * 60_000L + 1_000L))
        assertFalse(timer.isOn)
        assertFalse(check(15 * 60_000L + 1_500L))
    }

    @Test
    fun aPhoneThatSleptInBetweenFindsItOver() {
        timer.start(30, nowMs = 0L)
        assertFalse(check(500L))
        assertTrue(check(8 * 3_600_000L))
    }

    @Test
    fun theMinutesLeftAreRoundedUp() {
        timer.start(30, nowMs = 0L)
        check(1_000L)
        assertEquals(30, timer.minutesLeft)
        check(29 * 60_000L + 30_000L)
        assertEquals(1, timer.minutesLeft)
    }

    @Test
    fun theEndOfTheItemHoldsTheNextEpisodeFromTheStart() {
        timer.startUntilItemEnd()
        assertTrue(timer.holdsNextEpisode)
        assertFalse(check(8 * 3_600_000L))
        assertTrue(check(8 * 3_600_000L, isPlaying = false, itemEnded = true))
        assertTrue(timer.holdsNextEpisode)
    }

    @Test
    fun aTimeLetsEpisodesGoOnUntilItIsOver() {
        timer.start(45, nowMs = 0L)
        assertFalse(check(60_000L, isPlaying = false, itemEnded = true))
        assertFalse(timer.holdsNextEpisode)
        // The next episode, or another source, is loading.
        assertFalse(check(61_000L, isPlaying = false))
        assertEquals(45, timer.minutes)
        assertTrue(check(45 * 60_000L))
        assertTrue(timer.holdsNextEpisode)
    }

    @Test
    fun afterTheEndEpisodesGoOnOnlyOnceItPlaysAgain() {
        timer.start(15, nowMs = 0L)
        assertTrue(check(15 * 60_000L))
        // The pause does not show yet.
        check(15 * 60_000L + 500L)
        assertTrue(timer.hasStopped)
        check(15 * 60_000L + 1_000L, isPlaying = false)
        assertTrue(timer.hasStopped)
        check(20 * 60_000L)
        assertFalse(timer.isActive)
        assertFalse(timer.keepsPaused)
    }

    @Test
    fun aSourceOpenedByTheAppStaysPausedAndOneOfTheViewerPlays() {
        timer.start(15, nowMs = 0L)
        assertFalse(timer.keepsPaused)
        check(15 * 60_000L)
        assertTrue(timer.keepsPaused)
        timer.viewerChose()
        assertFalse(timer.keepsPaused)
        assertTrue(timer.holdsNextEpisode)
    }

    @Test
    fun onlyItsOwnPauseStaysUntilItPlaysAgain() {
        timer.start(15, nowMs = 0L)
        // The viewer pauses while it runs.
        assertFalse(check(60_000L, isPlaying = false))
        assertFalse(timer.keepsPaused)
        assertTrue(check(15 * 60_000L))
        check(15 * 60_000L + 500L, isPlaying = false)
        assertTrue(timer.keepsPaused)
        // Play on the lock screen: only the player tells.
        check(8 * 3_600_000L)
        assertFalse(timer.keepsPaused)
        check(8 * 3_600_000L + 500L, isPlaying = false)
        assertFalse(timer.keepsPaused)
    }

    @Test
    fun joiningAPartyTurnsItOff() {
        timer.start(15, nowMs = 0L)
        assertFalse(check(15 * 60_000L, offered = false))
        assertFalse(timer.isActive)
        assertNull(timer.minutesLeft)

        timer.startUntilItemEnd()
        assertFalse(check(0L, itemEnded = true, offered = false))
        assertFalse(timer.holdsNextEpisode)
    }

    @Test
    fun anotherChoiceReplacesTheFirst() {
        timer.startUntilItemEnd()
        timer.start(60, nowMs = 0L)
        assertFalse(timer.atItemEnd)
        assertFalse(check(1_000L, itemEnded = true))
        timer.turnOff()
        assertFalse(timer.isActive)
    }

    @Test
    fun theNextEpisodeIsDecidedAgainOnceWhenTheTimerLetsGo() {
        fun decides(shown: Boolean, held: Boolean) =
            decidesNextEpisode(cardDue = true, cardShown = shown, held = held, holds = timer.holdsNextEpisode)
        timer.startUntilItemEnd()
        assertTrue(decides(shown = false, held = false))
        assertFalse(decides(shown = true, held = true))
        // Off, or minutes instead.
        timer.start(30, nowMs = 0L)
        assertTrue(decides(shown = true, held = true))
        // Decided now, so no longer held.
        assertFalse(decides(shown = true, held = false))
        assertFalse(decidesNextEpisode(cardDue = false, cardShown = true, held = true, holds = false))
    }

    @Test
    fun twoTimersShareNothing() {
        val other = PlayerSleepTimer()
        timer.start(15, nowMs = 0L)
        assertFalse(other.isActive)
        other.turnOff()
        assertEquals(15, timer.minutes)
    }
}
