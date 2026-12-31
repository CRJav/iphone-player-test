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

    /**
     * What is chosen at each scroll position of a list, from its top to its end. A row whose name begins with "-" plays
     * nothing. As a real list does, it tells only of the items on the screen.
     */
    private fun chosenOnTheWay(rows: List<Pair<String, Int>>, height: Int = 800, above: Int = 100, below: Int = 80): List<String> {
        val start = -above
        val end = height - above
        val furthest = (rows.sumOf { it.second } + above + below - height).coerceAtLeast(0)
        return (0..furthest).mapNotNull { scrolled ->
            var offset = -scrolled
            val items = rows.map { (key, size) -> PreviewCandidate(key, offset, size).also { offset += size } }
            val seen = items.filter { it.offset < end && it.offset + it.size > start }
            previewKey(
                candidates = seen.filter { !it.key.startsWith("-") && it.size > 0 },
                viewportStart = start,
                viewportEnd = end,
                isScrolling = false,
                top = topEnd(seen.firstOrNull()?.takeIf { it == items.first() }, above, start),
                bottom = bottomEnd(seen.lastOrNull()?.takeIf { it == items.last() }, below, end),
            )
        }
    }

    /** The chosen ones in their order, each run of the same one once. */
    private fun turns(chosen: List<String>) = chosen.filterIndexed { i, key -> i == 0 || chosen[i - 1] != key }

    @Test
    fun everyRowGetsItsTurnFromTheFirstToTheLast() {
        val lists = listOf(
            List(8) { 260 },
            listOf(480, 230, 230, 230, 230),
            listOf(120, 90, 300, 150, 420, 90, 90, 90),
            listOf(700, 200, 200, 200, 200, 60),
            listOf(300, 300, 300),
            // Shorter to scroll than the first row is high.
            listOf(400, 360, 250, 150),
        )
        for (sizes in lists) {
            val rows = sizes.mapIndexed { i, size -> "$i" to size }
            for (height in listOf(600, 800, 900)) {
                assertEquals(rows.map { it.first }, turns(chosenOnTheWay(rows, height)), "$sizes in $height")
            }
        }
    }

    @Test
    fun rowsWithoutAPreviewAtTheEndsTakeNoTurn() {
        val rows = listOf("-bar" to 60, "a" to 300, "-posters" to 220, "b" to 260, "c" to 260, "-posters2" to 220, "-foot" to 40)
        assertEquals(listOf("a", "b", "c"), turns(chosenOnTheWay(rows)))
        // Closed rows at the end have no height.
        assertEquals(listOf("a", "b", "c"), turns(chosenOnTheWay(rows + listOf("-closed" to 0, "-closed2" to 0))))
    }

    @Test
    fun theLastRowOfAListWithoutKnownEndsIsNotReached() {
        val rows = List(5) { PreviewCandidate("$it", it * 200 - 200, 200) }
        assertEquals("2", previewKey(rows, 0, 800, isScrolling = false))
    }

    @Test
    fun aListThatCannotScrollKeepsTheLine() {
        val rows = listOf("a" to 200, "b" to 200, "c" to 200)
        // The line is at 260 of 0 to 600.
        assertEquals(listOf("b"), chosenOnTheWay(rows, height = 800))
        assertEquals(listOf("only"), chosenOnTheWay(listOf("only" to 200)))
        assertEquals(listOf("low"), chosenOnTheWay(listOf("-top" to 400, "low" to 200)))
    }

    @Test
    fun anEndIsNearOnlyOverItsRange() {
        assertEquals(listOf(1f, 0.5f, 0f, 0f), listOf(0, 50, 100, 900).map { ListEnd(it, 100).nearness })
        assertEquals(1f, ListEnd(0, 0).nearness)
        assertEquals(0f, ListEnd(5, 0).nearness)
        assertNull(topEnd(null, 10, 0))
        assertNull(bottomEnd(null, 10, 0))
        // Its lower edge is where the viewport ends, so only the padding is left to scroll.
        assertEquals(ListEnd(80, 380), bottomEnd(PreviewCandidate("last", 400, 300), 80, 700))
        assertEquals(ListEnd(40, 400), topEnd(PreviewCandidate("first", -40, 300), 100, -100))
    }

    @Test
    fun anItemCountsAsInViewWithItsMiddle() {
        val items = listOf(
            PreviewCandidate("top", -400, 580),
            PreviewCandidate("closed", 180, 0),
            PreviewCandidate("row", 180, 300),
            PreviewCandidate("next", 900, 300),
        )
        assertEquals(listOf("row"), centersInView(items, 0, 1000))
        assertEquals(listOf("row", "next"), centersInView(items, 0, 1051))
        assertEquals(listOf("top"), centersInView(listOf(PreviewCandidate("top", -290, 580)), 0, 800))
    }
}
