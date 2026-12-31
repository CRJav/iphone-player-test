package com.nuvio.app.features.servicepages

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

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

    private val space = FreeSpace(0, 600)

    private fun picture(item: String, top: Int, bottom: Int) =
        PagePicture(PictureKey(item, "t"), PicturePlace(top, bottom), hasTrailer = true)

    private fun page(vararg pictures: PagePicture, top: ListEnd? = null, bottom: ListEnd? = null) =
        PicturePage(pictures.toList(), space, topItem = "top", top = top, bottom = bottom)

    @Test
    fun onlyThePictureCountsNotTheTextUnderIt() {
        // The item reaches to 666, its picture to 574.
        val place = picturePlace(itemOffset = 324, itemSize = 342, inset = 60, height = 190)
        assertEquals(PicturePlace(384, 574), place)
        assertTrue(space.showsWhole(PicturePlace(384, 574)))
        assertNull(picturePlace(324, 0, 60, 190), "a closed row")
        assertNull(picturePlace(324, 200, 60, 190), "a closing row")
    }

    @Test
    fun whatTheBarOrTheBottomCoversIsNotWhole() {
        assertTrue(space.showsWhole(PicturePlace(-1, 189)))
        assertFalse(space.showsWhole(PicturePlace(-2, 188)))
        assertTrue(space.showsWhole(PicturePlace(411, 601)))
        assertFalse(space.showsWhole(PicturePlace(412, 602)))
        assertFalse(space.shows(PicturePlace(-190, 0)))
        assertFalse(space.shows(PicturePlace(600, 790)))
    }

    @Test
    fun aPictureHigherThanTheSpaceIsWholeWhenItFillsIt() {
        assertTrue(space.showsWhole(PicturePlace(-50, 650)))
        assertFalse(space.showsWhole(PicturePlace(20, 720)))
    }

    @Test
    fun aWholePictureComesBeforeANearerCutOne() {
        // The first is higher and cut, its middle nearer to the middle of the space.
        assertEquals("b", page(picture("a", -80, 400), picture("b", 405, 595)).best()?.item)
        assertEquals("a", page(picture("a", -80, 400), picture("b", 460, 650)).best()?.item)
        assertNull(page(picture("a", -200, 0), picture("b", 600, 800)).best())
        assertEquals("a", page(picture("b", 350, 450), picture("a", 150, 250)).best()?.item, "the upper one of two")
    }

    @Test
    fun atTheVeryTopTheLargeCardGoesFirst() {
        val top = ListEnd(0, 500)
        val pictures = arrayOf(picture("top", 4, 484), picture("a", 300, 490))
        assertEquals("top", page(*pictures, top = top).best()?.item)
        assertEquals("a", page(*pictures, top = top).best(skip = setOf(PictureKey("top", "t")))?.item)
        assertEquals("top", page(picture("top", 4, 700), picture("a", 300, 490), top = top).best()?.item, "also when it is cut")
    }

    @Test
    fun theNextOneIsWholeOrHasItsMiddleInTheSpace() {
        val first = setOf(PictureKey("a", "t"))
        assertEquals("c", page(picture("a", 200, 390), picture("b", -80, 110), picture("c", 405, 595)).best(first, asNext = true)?.item)
        assertEquals("b", page(picture("a", 200, 390), picture("b", 460, 650)).best(first, asNext = true)?.item)
        assertNull(page(picture("a", 200, 390), picture("b", 560, 750)).best(first, asNext = true))
        assertEquals("b", page(picture("a", 200, 390), picture("b", 560, 750)).best(first)?.item)
    }

    private class Item(val key: String, val size: Int, val inset: Int = 60, val picture: Int = 190)

    /** Like [chosenOnTheWay], for the pictures of Netflix's page: whose turn it is at each scroll position. */
    private fun pictureTurns(items: List<Item>, height: Int, skip: Set<PictureKey> = emptySet()): List<String> {
        val bar = 140
        val below = 130
        val end = height - bar
        val furthest = (items.sumOf { it.size } + bar + below - height).coerceAtLeast(0)
        return turns(
            (0..furthest).mapNotNull { scrolled ->
                var offset = -scrolled
                val places = items.map { item -> PreviewCandidate(item.key, offset, item.size).also { offset += item.size } }
                val seen = places.indices.filter { places[it].offset < end && places[it].offset + places[it].size > -bar }
                PicturePage(
                    pictures = seen.filter { items[it].picture > 0 }.mapNotNull { i ->
                        picturePlace(places[i].offset, places[i].size, items[i].inset, items[i].picture)
                            ?.let { PagePicture(PictureKey(items[i].key, "t"), it, hasTrailer = true) }
                    },
                    space = FreeSpace(0, end - 80),
                    topItem = "top",
                    top = topEnd(places.first().takeIf { 0 in seen }, bar, -bar),
                    bottom = bottomEnd(places.last().takeIf { places.lastIndex in seen }, below, end),
                ).best(skip)?.item
            },
        )
    }

    @Test
    fun everyPictureGetsItsTurnAlsoOnATallScreen() {
        val card = Item("top", 488, inset = 4, picture = 480)
        fun wide(key: String) = Item(key, 346)
        fun posters(key: String) = Item(key, 260, picture = 0)
        val lists = listOf(
            listOf(card) + ('a'..'g').map { wide("$it") },
            listOf(card, posters("-1"), wide("a"), posters("-2"), wide("b"), wide("c"), wide("d"), posters("-3")),
            listOf(Item("-none", 0, picture = 0)) + ('a'..'f').map { wide("$it") },
            listOf(card, wide("a"), wide("b")),
        )
        for (items in lists) {
            val playing = items.filter { it.picture > 0 }.map { it.key }
            for (height in listOf(400, 667, 852, 956, 1366)) {
                assertEquals(playing, pictureTurns(items, height), "$playing in $height")
                // The large card has no trailer.
                assertEquals(playing - "top", pictureTurns(items, height, setOf(PictureKey("top", "t"))), "$playing in $height")
            }
        }
        assertEquals(listOf("top") + ('a'..'g').map { "$it" }, pictureTurns(lists.first(), 2400))
    }

    @Test
    fun aTrailerGoesOnUntilAQuarterOfItsPictureIsCut() {
        assertTrue(space.keepsPlaying(PicturePlace(-50, 150), startShare = 1f), "three quarters at the top")
        assertFalse(space.keepsPlaying(PicturePlace(-60, 140), startShare = 1f))
        assertTrue(space.keepsPlaying(PicturePlace(450, 650), startShare = 1f), "and at the bottom")
        assertFalse(space.keepsPlaying(PicturePlace(460, 660), startShare = 1f))
    }

    @Test
    fun ofAPictureHigherThanTheSpaceItCountsHowMuchItFills() {
        assertEquals(1f, space.share(PicturePlace(-100, 900)))
        assertEquals(0.75f, space.share(PicturePlace(150, 1150)))
        assertTrue(space.keepsPlaying(PicturePlace(150, 1150), startShare = 1f))
        assertFalse(space.keepsPlaying(PicturePlace(170, 1170), startShare = 1f))
    }

    @Test
    fun aCutPictureThatWasChosenGoesOnUntilItIsCutFurther() {
        val chosen = PicturePlace(-100, 100)
        val share = space.share(chosen)
        assertEquals(0.5f, share)
        assertTrue(space.keepsPlaying(chosen, share))
        assertTrue(space.keepsPlaying(PicturePlace(-103, 97), share), "a rounding")
        assertFalse(space.keepsPlaying(PicturePlace(-110, 90), share))
        // Of one that was hardly visible at least something has to be left.
        assertTrue(space.keepsPlaying(PicturePlace(-198, 2), space.share(PicturePlace(-198, 2))))
        assertFalse(space.keepsPlaying(PicturePlace(-200, 0), space.share(PicturePlace(-198, 2))))
        assertEquals(0f, space.share(PicturePlace(-200, 0)))
    }

    @Test
    fun theLargeCardIsAsHighAsTheListHasIt() {
        // Turned upright: the page already wants 640, the list still has the item of 320.
        assertNull(picturePlace(0, 320, inset = 4, height = 640))
        assertEquals(PicturePlace(4, 316), topPicturePlace(0, 320, margin = 4))
        assertEquals(PicturePlace(-96, 544), topPicturePlace(-100, 648, margin = 4))
        assertNull(topPicturePlace(0, 0, margin = 4))
    }

    @Test
    fun inLandscapeTheLargeCardIsChosenAndGoesOnNearTheTop() {
        val low = FreeSpace(0, 225)
        val places = (0..8).map { PicturePlace(4 - it, 316 - it) }
        fun best(scrolled: Int, below: PicturePlace, topItem: String? = "top"): String? {
            val pictures = listOf("top" to places[scrolled], "row" to below)
                .map { (item, place) -> PagePicture(PictureKey(item, "t"), place, hasTrailer = true) }
            return PicturePage(pictures, low, topItem = topItem, top = ListEnd(scrolled, 460)).best()?.item
        }
        // At the very top also before one that is whole, which would have the turn otherwise.
        val whole = PicturePlace(20, 210)
        assertEquals("row", best(0, whole, topItem = null))
        assertEquals("top", best(0, whole))
        places.forEachIndexed { scrolled, place ->
            // Where the next row's picture really is.
            assertEquals("top", best(scrolled, PicturePlace(380 - scrolled, 570 - scrolled)))
            places.forEach { assertTrue(low.keepsPlaying(it, low.share(place))) }
        }
    }
}
