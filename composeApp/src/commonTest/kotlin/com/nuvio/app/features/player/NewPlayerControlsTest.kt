package com.nuvio.app.features.player

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NewPlayerControlsTest {

    private fun places(skip: Dp = 0.dp, card: Dp = 0.dp, status: Dp = 0.dp, narrow: Boolean = false) =
        playerOverlayPlaces(controls = 130.dp, skipButton = skip, nextCard = card, torrentStatus = status, narrow = narrow)

    @Test
    fun theSmallWindowButtonOnlyWhereThereIsOne() {
        assertEquals(PlayerBarButton.entries.toList(), playerBarButtons(hasSmallWindow = true))
        assertEquals(
            listOf(PlayerBarButton.CLOSE, PlayerBarButton.LOCK, PlayerBarButton.FILL_SCREEN, PlayerBarButton.INFO),
            playerBarButtons(hasSmallWindow = false),
        )
    }

    @Test
    fun theVolumeGivesWayWhenItDoesNotFit() {
        // An iPhone sideways, between its margins.
        assertTrue(fitsPlayerVolume(700.dp, buttons = 5))
        // The bar is 232 wide, the gap 12, the volume 190.
        assertTrue(fitsPlayerVolume(434.dp, buttons = 5))
        assertFalse(fitsPlayerVolume(433.dp, buttons = 5))
        assertTrue(fitsPlayerVolume(390.dp, buttons = 4))
        // Upright.
        assertFalse(fitsPlayerVolume(353.dp, buttons = 5))
        assertFalse(fitsPlayerVolume(353.dp, buttons = 4))
    }

    @Test
    fun theWordsGoAwayUprightAndStaySideways() {
        assertTrue(isNarrowPlayer(440.dp))
        assertFalse(isNarrowPlayer(568.dp))
    }

    @Test
    fun sidewaysSkipAndNextLieBesideEachOtherAboveTheButtons() {
        val places = places(skip = 44.dp, card = 90.dp)
        assertEquals(138.dp, places.nextCard)
        assertEquals(138.dp, places.skipButton)
        assertEquals(236.dp, places.belowCenter)
    }

    @Test
    fun uprightTheSkipButtonLiesAboveTheCard() {
        val places = places(skip = 44.dp, card = 90.dp, narrow = true)
        assertEquals(138.dp, places.nextCard)
        assertEquals(236.dp, places.skipButton)
        assertEquals(288.dp, places.belowCenter)
        assertEquals(138.dp, places(skip = 44.dp, narrow = true).skipButton)
    }

    @Test
    fun theTorrentStatusLiesAboveAllOfThem() {
        assertEquals(138.dp, places(status = 30.dp).torrentStatus)
        assertEquals(190.dp, places(skip = 44.dp, status = 30.dp).torrentStatus)
        assertEquals(236.dp, places(skip = 44.dp, card = 90.dp, status = 30.dp).torrentStatus)
        assertEquals(274.dp, places(skip = 44.dp, card = 90.dp, status = 30.dp).belowCenter)
    }

    @Test
    fun sidewaysTheSkipButtonDoesNotMoveTheMiddle() {
        assertEquals(places().belowCenter, places(skip = 44.dp).belowCenter)
    }

    @Test
    fun theMiddleMovesUpOnlyWhenItHasTo() {
        assertEquals(0.dp, playerCenterBottomPadding(places().belowCenter, 58.dp, 390.dp))
        val below = places(card = 90.dp).belowCenter
        val padding = playerCenterBottomPadding(below, 58.dp, 390.dp)
        assertEquals(154.dp, padding)
        // Its lower edge then lies exactly on the room below it.
        assertEquals(below, (390.dp + padding) / 2 - PlayerCenterHeight / 2)
        assertEquals(0.dp, playerCenterBottomPadding(below, 58.dp, 844.dp))
    }

    @Test
    fun theMiddleNeverMovesOverTheBar() {
        val padding = playerCenterBottomPadding(300.dp, 58.dp, 375.dp)
        assertEquals(187.dp, padding)
        // Its upper edge then lies exactly under the bar.
        assertEquals(58.dp, (375.dp - padding) / 2 - PlayerCenterHeight / 2)
        assertEquals(0.dp, playerCenterBottomPadding(300.dp, 58.dp, 150.dp))
    }

    private fun room(
        height: Dp,
        pill: Dp = 0.dp,
        skip: Dp = 0.dp,
        card: Dp = 0.dp,
        status: Dp = 0.dp,
        controls: Dp = 130.dp,
        narrow: Boolean = false,
    ) = playerOverlayRoom(
        height = height, topBar = 58.dp, partyPill = pill, controls = controls,
        skipButton = skip, nextCard = card, torrentStatus = status, narrow = narrow,
    )

    @Test
    fun onASmallPhoneTheTorrentStatusGivesWayFirstThenThePill() {
        listOf(375.dp, 393.dp).forEach { height ->
            assertEquals(PlayerOverlayRoom(), room(height, pill = 110.dp, status = 30.dp))
            assertEquals(PlayerOverlayRoom(torrentStatus = false), room(height, pill = 110.dp, skip = 44.dp, status = 30.dp))
            assertEquals(
                PlayerOverlayRoom(torrentStatus = false, partyPill = false),
                room(height, pill = 110.dp, skip = 44.dp, card = 90.dp, status = 30.dp),
            )
        }
    }

    @Test
    fun theCardsStatusLineGivesWayLast() {
        // Badges make the lower part higher.
        assertFalse(room(375.dp, skip = 44.dp, card = 90.dp, controls = 145.dp).nextCardLine)
        assertTrue(room(393.dp, skip = 44.dp, card = 90.dp, controls = 145.dp).nextCardLine)
    }

    @Test
    fun uprightThereIsRoomForAll() {
        assertEquals(
            PlayerOverlayRoom(),
            room(667.dp, pill = 160.dp, skip = 44.dp, card = 90.dp, status = 30.dp, narrow = true),
        )
    }
}
