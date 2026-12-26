package com.nuvio.app.features.livetv.sports.cards

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AlertCoverTest {
    @Test
    fun aScoreCountsFromTheMomentItIsSeen() {
        val cover = AlertCover()
        cover.detected("g", 0L)
        assertTrue(cover.covers("g", 1_500L, 60_000L))
        // Its play's text came, or the wait was over.
        cover.offered("g", 5_000L)
        assertTrue(cover.covers("g", 64_999L, 60_000L))
        assertFalse(cover.covers("g", 65_000L, 60_000L))
    }

    @Test
    fun withoutACardTheAlertStays() {
        val cover = AlertCover()
        assertFalse(cover.covers("g", 0L, 60_000L))
        cover.detected("other", 0L)
        assertFalse(cover.covers("g", 1_500L, 60_000L))
    }

    @Test
    fun aDroppedCardGivesTheAlertBack() {
        val cover = AlertCover()
        cover.detected("g", 0L)
        cover.dropped("g")
        assertFalse(cover.covers("g", 1_500L, 60_000L))
    }

    @Test
    fun aDroppedCardLeavesTheOneBeforeIt() {
        val cover = AlertCover()
        cover.offered("g", 0L)
        cover.detected("g", 20_000L)
        cover.dropped("g")
        assertTrue(cover.covers("g", 21_500L, 60_000L))
    }

    @Test
    fun aCardThatNeverCameKeepsNoAlertAway() {
        val cover = AlertCover()
        cover.detected("g", 0L)
        assertFalse(cover.covers("g", AlertCover.ON_ITS_WAY_MS, 60_000L))
    }
}
