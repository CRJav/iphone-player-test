package com.nuvio.app.features.livetv.sports.cards

import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.player.PlayerBusy
import com.nuvio.app.features.player.PlayerKind
import com.nuvio.app.features.player.PlayerSeamState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GameLinkTest {
    private val now = 10_000_000L

    private fun player(kind: PlayerKind? = PlayerKind.LIVE, busy: PlayerBusy? = null, viewerPaused: Boolean = false) =
        PlayerSeamState(open = true, kind = kind, channelKey = "one", busy = busy, viewerPaused = viewerPaused)

    private fun goes(player: PlayerSeamState, game: GameState? = GameState.LIVE, startMs: Long = 0L) =
        gameLinkGoesToChannel(player, game, startMs, now)

    @Test
    fun aLivePlayerGoesToTheChannelOfAGameThatIsOn() {
        assertTrue(goes(player()))
        // Just back in the app, or stopped after a switch that failed: it is worth a try.
        for (busy in listOf(PlayerBusy.APP_IN_BACKGROUND, PlayerBusy.ERROR, PlayerBusy.PAUSED, PlayerBusy.LOADING)) {
            assertTrue(goes(player(busy = busy)), "$busy")
        }
    }

    @Test
    fun aGameAboutToStartCountsAsOn() {
        assertTrue(goes(player(), GameState.PRE, now + GAME_PLAY_LEAD_MS))
        assertTrue(goes(player(), GameState.PRE, now - 1)) // late to turn live
        assertFalse(goes(player(), GameState.PRE, now + GAME_PLAY_LEAD_MS + 1))
    }

    @Test
    fun aGameThatIsOverOrUnknownOpensItsPage() {
        for (game in listOf(GameState.POST, GameState.OFF, null)) assertFalse(goes(player(), game), "$game")
    }

    @Test
    fun withoutALivePlayerInFullTheGamesPageOpens() {
        assertFalse(goes(PlayerSeamState()))
        for (kind in listOf(PlayerKind.FILM_OR_EPISODE, PlayerKind.OTHER, null)) assertFalse(goes(player(kind)), "$kind")
        assertFalse(goes(player(busy = PlayerBusy.PICTURE_IN_PICTURE)))
    }

    @Test
    fun afterAFailureAPlayingPlayerStays() {
        for (busy in listOf(null, PlayerBusy.CONTROLS_VISIBLE, PlayerBusy.PANEL_OPEN, PlayerBusy.LOCKED, PlayerBusy.WATCH_PARTY)) {
            assertEquals(true, gameLinkPlayerStays(player(busy = busy)), "$busy")
        }
    }

    @Test
    fun afterAFailureAPlayerThatStandsStillGivesWayToThePage() {
        for (busy in listOf(PlayerBusy.ERROR, PlayerBusy.ENDED, PlayerBusy.PICTURE_IN_PICTURE)) {
            assertEquals(false, gameLinkPlayerStays(player(busy = busy)), "$busy")
        }
        assertEquals(false, gameLinkPlayerStays(player(busy = PlayerBusy.PAUSED, viewerPaused = true)))
        assertEquals(false, gameLinkPlayerStays(PlayerSeamState()))
    }

    @Test
    fun aStreamBeingOpenedAgainCannotBeToldYet() {
        for (busy in listOf(PlayerBusy.PAUSED, PlayerBusy.LOADING, PlayerBusy.APP_IN_BACKGROUND)) {
            assertEquals(null, gameLinkPlayerStays(player(busy = busy)), "$busy")
        }
    }
}
