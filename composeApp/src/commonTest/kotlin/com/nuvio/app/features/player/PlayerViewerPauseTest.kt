package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlayerViewerPauseTest {
    @Test
    fun onlyFilmsAndEpisodesStayPaused() {
        assertTrue(keepsViewerPause(PlayerKind.FILM_OR_EPISODE, inParty = false, iphone = true))
        PlayerKind.entries.filter { it != PlayerKind.FILM_OR_EPISODE }.forEach {
            assertFalse(keepsViewerPause(it, inParty = false, iphone = true))
        }
    }

    @Test
    fun inAPartyThePartyDecides() {
        PlayerKind.entries.forEach { assertFalse(keepsViewerPause(it, inParty = true, iphone = true)) }
    }

    @Test
    fun everythingElseThanAnIphonePlaysAsBefore() {
        PlayerKind.entries.forEach { assertFalse(keepsViewerPause(it, inParty = false, iphone = false)) }
    }

    /** What plays after the start of another source, when the viewer had paused. */
    private fun plays(automatic: Boolean, itemEnded: Boolean, timerPaused: Boolean = false) =
        playsWhenOpened(keepsPause = true, viewerPaused = !endsViewerPause(automatic, itemEnded), timerPaused = timerPaused)

    @Test
    fun anotherSourceOpenedByTheAppStaysPaused() {
        // An expired link, the next source after an error, a new stream for another audio track: none of them ends the pause.
        assertFalse(playsWhenOpened(keepsPause = true, viewerPaused = true, timerPaused = false))
        assertFalse(playsWhenOpened(keepsPause = true, viewerPaused = false, timerPaused = true))
        assertTrue(playsWhenOpened(keepsPause = true, viewerPaused = false, timerPaused = false))
    }

    @Test
    fun whatTheViewerOpensPlays() {
        assertTrue(plays(automatic = false, itemEnded = false))
        assertTrue(plays(automatic = false, itemEnded = true))
    }

    @Test
    fun theNextEpisodePlaysAfterOneThatEnded() {
        assertTrue(plays(automatic = true, itemEnded = true))
        // Paused during the credits.
        assertFalse(plays(automatic = true, itemEnded = false))
        assertFalse(plays(automatic = true, itemEnded = true, timerPaused = true))
    }

    @Test
    fun aPauseOutlivesTheParty() {
        assertTrue(staysPausedAfterParty(keepsPause = true, viewerPaused = true, isPlaying = false))
        // Started again by another member, just before the party ended.
        assertFalse(staysPausedAfterParty(keepsPause = true, viewerPaused = true, isPlaying = true))
        assertFalse(staysPausedAfterParty(keepsPause = true, viewerPaused = false, isPlaying = false))
        assertFalse(staysPausedAfterParty(keepsPause = false, viewerPaused = true, isPlaying = false))
    }

    @Test
    fun whereThePauseIsNotKeptOnlyTheTimerHolds() {
        assertTrue(playsWhenOpened(keepsPause = false, viewerPaused = true, timerPaused = false))
        assertFalse(playsWhenOpened(keepsPause = false, viewerPaused = true, timerPaused = true))
    }
}
