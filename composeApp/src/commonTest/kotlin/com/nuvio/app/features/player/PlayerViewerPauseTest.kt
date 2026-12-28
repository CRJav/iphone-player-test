package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlayerViewerPauseTest {
    private fun keeps(kind: PlayerKind, partyPlays: String?, iphone: Boolean = true) =
        keepsViewerPause(kind, plays = "film", partyPlays = partyPlays, iphone = iphone)

    @Test
    fun onlyFilmsAndEpisodesStayPaused() {
        assertTrue(keeps(PlayerKind.FILM_OR_EPISODE, partyPlays = null))
        PlayerKind.entries.filter { it != PlayerKind.FILM_OR_EPISODE }.forEach {
            assertFalse(keeps(it, partyPlays = null))
        }
    }

    @Test
    fun inAPartyThePartyDecides() {
        PlayerKind.entries.forEach { assertFalse(keeps(it, partyPlays = "film")) }
    }

    @Test
    fun aFilmThePartyDoesNotWatchStaysPaused() {
        assertTrue(keeps(PlayerKind.FILM_OR_EPISODE, partyPlays = "another"))
        // So the next load by the app doesn't start it.
        assertFalse(
            playsWhenOpened(keeps(PlayerKind.FILM_OR_EPISODE, partyPlays = "another"), viewerPaused = true, timerPaused = false),
        )
        assertTrue(
            playsWhenOpened(keeps(PlayerKind.FILM_OR_EPISODE, partyPlays = "film"), viewerPaused = true, timerPaused = false),
        )
        assertFalse(keeps(PlayerKind.LIVE, partyPlays = "another"))
    }

    @Test
    fun theNextEpisodeOfWhatThePartyWatchesIsStillThePartys() {
        assertTrue(isNextInParty(playedBefore = "1:1", partyPlays = "1:1"))
        assertFalse(isNextInParty(playedBefore = "film", partyPlays = "1:1"))
        assertFalse(isNextInParty(playedBefore = null, partyPlays = null))
    }

    @Test
    fun everythingElseThanAnIphonePlaysAsBefore() {
        PlayerKind.entries.forEach { assertFalse(keeps(it, partyPlays = null, iphone = false)) }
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
        assertTrue(staysPausedAfterParty(keepsPause = true, viewerPaused = true, shouldPlay = false))
        // Started again by another member just before the party ended, whether it plays yet or buffers.
        assertFalse(staysPausedAfterParty(keepsPause = true, viewerPaused = true, shouldPlay = true))
        assertFalse(staysPausedAfterParty(keepsPause = true, viewerPaused = false, shouldPlay = false))
        // Where the pause isn't kept nothing changes.
        assertTrue(staysPausedAfterParty(keepsPause = false, viewerPaused = true, shouldPlay = true))
    }

    @Test
    fun whereThePauseIsNotKeptOnlyTheTimerHolds() {
        assertTrue(playsWhenOpened(keepsPause = false, viewerPaused = true, timerPaused = false))
        assertFalse(playsWhenOpened(keepsPause = false, viewerPaused = true, timerPaused = true))
    }
}
