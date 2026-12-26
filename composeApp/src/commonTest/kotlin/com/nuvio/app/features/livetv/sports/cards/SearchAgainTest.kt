package com.nuvio.app.features.livetv.sports.cards

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SearchAgainTest {
    @Test
    fun aSearchThatRanWaitsHalfAnHour() {
        val again = SearchAgain()
        assertTrue(again.begin("g", 0L))
        assertFalse(again.begin("g", SearchAgain.AFTER_FAILURE_MS))
        assertFalse(again.begin("g", SearchAgain.AFTER_SEARCH_MS - 1))
        assertTrue(again.begin("g", SearchAgain.AFTER_SEARCH_MS))
    }

    @Test
    fun aSearchThatFailedMayRunAgainSoon() {
        val again = SearchAgain()
        assertTrue(again.begin("g", 0L))
        again.failed("g", 1_000L)
        assertFalse(again.begin("g", 1_000L + SearchAgain.AFTER_FAILURE_MS - 1))
        assertTrue(again.begin("g", 1_000L + SearchAgain.AFTER_FAILURE_MS))
        // This one ran.
        assertFalse(again.begin("g", 1_000L + 2 * SearchAgain.AFTER_FAILURE_MS))
    }

    @Test
    fun aCancelledSearchBlocksNothingAndNoOtherGame() {
        val again = SearchAgain()
        assertTrue(again.begin("g", 0L))
        assertTrue(again.begin("h", 0L))
        again.cancelled("g")
        assertTrue(again.begin("g", 1L))
        assertFalse(again.begin("h", 1L))
    }
}
