package com.nuvio.app.features.home.components

import com.nuvio.app.features.watchprogress.ContinueWatchingItem
import com.nuvio.app.features.watchprogress.ContinueWatchingPreferencesUiState
import com.nuvio.app.features.watchprogress.ContinueWatchingSectionStyle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ContinueWatchingPhoneCardTest {

    private fun item(positionMin: Long, lengthMin: Long, fraction: Float) = ContinueWatchingItem(
        parentMetaId = "tt1",
        parentMetaType = "movie",
        videoId = "tt1",
        title = "Day Harbor",
        subtitle = "",
        imageUrl = null,
        resumePositionMs = positionMin * 60_000L,
        durationMs = lengthMin * 60_000L,
        progressFraction = fraction,
    )

    @Test
    fun `time left in hours and minutes`() {
        assertEquals(ContinueWatchingTimeLeft(1, 12), continueWatchingTimeLeft(item(38, 110, 0.34f)))
        assertEquals(ContinueWatchingTimeLeft(0, 18), continueWatchingTimeLeft(item(44, 62, 0.71f)))
    }

    @Test
    fun `without a position the share that was watched decides`() {
        assertEquals(ContinueWatchingTimeLeft(0, 50), continueWatchingTimeLeft(item(0, 100, 0.5f)))
    }

    @Test
    fun `at least one minute is left`() {
        assertEquals(ContinueWatchingTimeLeft(0, 1), continueWatchingTimeLeft(item(100, 100, 0.99f)))
    }

    @Test
    fun `no label when the length is unknown or it is not begun`() {
        assertNull(continueWatchingTimeLeft(item(38, 0, 0.34f)))
        assertNull(continueWatchingTimeLeft(item(0, 110, 0f)))
    }

    @Test
    fun `the default style shows the new card and a chosen one stays`() {
        assertTrue(showsPhoneContinueWatchingCard(ContinueWatchingPreferencesUiState().style, phoneDesign = true))
        assertFalse(showsPhoneContinueWatchingCard(ContinueWatchingSectionStyle.Wide, phoneDesign = true))
        assertFalse(showsPhoneContinueWatchingCard(ContinueWatchingSectionStyle.Poster, phoneDesign = true))
    }

    @Test
    fun `iPad and Android keep their card`() {
        assertFalse(showsPhoneContinueWatchingCard(ContinueWatchingSectionStyle.Card, phoneDesign = false))
    }
}
