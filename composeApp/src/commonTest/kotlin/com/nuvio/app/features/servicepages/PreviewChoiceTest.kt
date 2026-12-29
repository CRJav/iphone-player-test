package com.nuvio.app.features.servicepages

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PreviewChoiceTest {
    private fun choose(vararg rows: PreviewCandidate, start: Int = 0, end: Int = 1000, isScrolling: Boolean = false) =
        previewKey(rows.toList(), start, end, isScrolling)

    @Test
    fun theCenterNearestToTheLineWins() {
        // The line is at 450.
        assertEquals("b", choose(PreviewCandidate("a", 0, 400), PreviewCandidate("b", 400, 200)))
        assertEquals("a", choose(PreviewCandidate("a", 250, 200), PreviewCandidate("b", 600, 200)))
        // With 200 of padding above, the line is at 250.
        assertEquals("a", choose(PreviewCandidate("a", 0, 400), PreviewCandidate("b", 400, 200), start = -200, end = 800))
    }

    @Test
    fun equallyNearRowsGiveTheUpperOne() {
        assertEquals("a", choose(PreviewCandidate("b", 450, 200), PreviewCandidate("a", 250, 200)))
    }

    @Test
    fun nothingPlaysWhileScrollingOrWithoutARow() {
        assertNull(choose(PreviewCandidate("a", 400, 100), isScrolling = true))
        assertNull(choose())
    }
}
