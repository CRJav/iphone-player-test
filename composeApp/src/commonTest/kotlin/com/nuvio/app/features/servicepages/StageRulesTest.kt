package com.nuvio.app.features.servicepages

import androidx.compose.ui.unit.dp
import com.nuvio.app.features.home.MetaPreview
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StageRulesTest {
    private fun row(cards: Int, selection: StageSelection) =
        StageRowGeometry(cards, cardWidth = 100f, gap = 10f, start = 16f, screenWidth = 390f, selection = selection)

    @Test
    fun atTheLeftEdgeEveryCardCanBeSelected() {
        val row = row(10, StageSelection.LEFT_EDGE)
        assertEquals(0, row.selected(0f))
        assertEquals(0, row.selected(54f))
        assertEquals(1, row.selected(56f))
        assertEquals(9, row.selected(990f))
        assertEquals(9, row.selected(5000f))
        assertEquals(0, row(1, StageSelection.LEFT_EDGE).selected(0f))
        // Shorter than the screen: it moves all the same, up to its last card.
        val short = row(2, StageSelection.LEFT_EDGE)
        assertEquals(1, short.selected(110f))
        assertEquals(274f, short.endSpace)
    }

    @Test
    fun aWalkingSelectionGoesFromTheFirstCardToTheLast() {
        val row = row(10, StageSelection.WALKS)
        // 16 + 10 * 110 - 10 + 16 - 390
        val end = 732f
        assertEquals(0, row.selected(0f))
        assertEquals(5, row.selected(end * 0.51f))
        assertEquals(9, row.selected(end))
        assertEquals(9, row.selected(end + 30f))
        assertEquals(0, row(1, StageSelection.WALKS).selected(0f))
        assertEquals(0, row(3, StageSelection.WALKS).selected(0f), "a row that can't move keeps its first card")
    }

    @Test
    fun aRowStopsAtACard() {
        val row = row(4, StageSelection.LEFT_EDGE)
        assertEquals(50f, row.restDistance(scroll = 60f, travel = 0f), 0.01f)
        assertEquals(-40f, row.restDistance(scroll = 40f, travel = 0f), 0.01f)
        assertEquals(290f, row.restDistance(scroll = 40f, travel = 4000f), 0.01f)
        assertEquals(0f, row(1, StageSelection.LEFT_EDGE).restDistance(scroll = 0f, travel = 500f), 0.01f)
    }

    @Test
    fun theRowAtRestIsTheNearestToTheUpperHalf() {
        val rows = listOf(
            PreviewCandidate("a", offset = 90, size = 240),
            PreviewCandidate("closed", offset = 330, size = 0),
            PreviewCandidate("b", offset = 331, size = 240),
            PreviewCandidate("c", offset = 571, size = 240),
        )
        assertEquals("b", rowAtRest(rows, 330))
        assertEquals("c", rowAtRest(rows, 500))
        assertEquals("a", rowAtRest(rows, 0))
        assertNull(rowAtRest(rows.filter { it.size == 0 }, 330))
    }

    @Test
    fun thePageStopsAtTheTopAndAtEveryOpenRow() {
        val heights = listOf(580, 240, 0, 240, 240)
        assertEquals(listOf(0f, 250f, 490f, 730f), stageStops(heights, seen = 0, seenOffset = 0, upperHalf = 330))
        // The fourth item stands under the upper half.
        assertEquals(listOf(-490f, -240f, 0f, 240f), stageStops(heights, seen = 3, seenOffset = 330, upperHalf = 330))
    }

    @Test
    fun aRowCountsWithTheHeightItIsDrawnWith() {
        fun stops(vararg parts: Float) =
            stageStops(listOf(580) + parts.map { drawnRowHeight(240, it) }, seen = 0, seenOffset = 0, upperHalf = 330)
        assertEquals(listOf(0f, 250f, 490f), stops(1f, 0f, 1f), "closed, also while it is asked for again")
        assertEquals(listOf(0f, 250f, 490f, 550f), stops(1f, 0.25f, 1f), "on its way")
        assertEquals(listOf(0f, 250f, 490f, 730f), stops(1f, 1f, 1f))
    }

    @Test
    fun aSwipeNeverGoesBack() {
        val stops = listOf(-250f, 0f, 240f, 480f)
        assertEquals(0f, nextStop(stops, travel = 60f, isSwipe = false))
        assertEquals(240f, nextStop(stops, travel = 60f, isSwipe = true))
        assertEquals(-250f, nextStop(stops, travel = -20f, isSwipe = true))
        assertEquals(480f, nextStop(stops, travel = 3000f, isSwipe = true))
        assertEquals(0f, nextStop(listOf(-240f, 0f), travel = 300f, isSwipe = true), "nothing follows the last row")
        assertEquals(0f, nextStop(emptyList(), travel = 300f, isSwipe = true))
    }

    @Test
    fun theUpperHalfLeavesRoomForARow() {
        val phone = stageSizes(780.dp, 34.dp, 235.dp, fullTop = 580.dp)
        assertEquals(StageSizes(580.dp, 330.dp), phone)
        assertEquals(250.dp, phone.firstRest)
        val lying = stageSizes(430.dp, 21.dp, 235.dp, fullTop = 580.dp)
        assertEquals(174.dp, lying.upperHalf)
        assertTrue(lying.firstRest > 0.dp)
        assertEquals(0.dp, stageSizes(780.dp, 34.dp, 235.dp, fullTop = 580.dp, hasTop = false).firstRest)
    }

    @Test
    fun onlyOnePlaceHasAPreview() {
        assertEquals(0f, upperHalfAlpha(scrolled = 0f, firstRest = 250f))
        assertEquals(1f, upperHalfAlpha(scrolled = 250f, firstRest = 250f))
        assertEquals(1f, upperHalfAlpha(scrolled = 0f, firstRest = 0f))
        assertEquals(StagePreviewPlace.TOP, stagePreviewPlace(0f, hasTop = true))
        assertEquals(StagePreviewPlace.UPPER_HALF, stagePreviewPlace(1f, hasTop = true))
        assertNull(stagePreviewPlace(0.5f, hasTop = true))
        assertNull(stagePreviewPlace(0f, hasTop = false))
    }

    @Test
    fun theTopChangesByItselfOnlyWhenNothingSpeaksAgainstIt() {
        fun may(
            changes: Boolean = true,
            titles: Int = 5,
            calm: Boolean = false,
            touched: Boolean = false,
            preview: Boolean = true,
            front: Boolean = true,
            view: Boolean = true,
            trailer: Boolean = false,
            voiceOver: Boolean = false,
        ) = mayTopChange(changes, titles, calm, touched, preview, front, view, trailer, voiceOver)

        assertTrue(may())
        assertEquals(
            List(9) { false },
            listOf(
                may(changes = false), may(titles = 1), may(calm = true), may(touched = true),
                may(preview = false), may(front = false), may(view = false), may(trailer = true),
                may(voiceOver = true),
            ),
        )
    }

    @Test
    fun aSwipeOnTheTopGoesOneTitleFurther() {
        assertEquals(0.8f, topStep(position = 1.2f, velocity = 9f, last = 4), 0.001f)
        assertEquals(-0.2f, topStep(position = 1.2f, velocity = -9f, last = 4), 0.001f)
        assertEquals(-0.2f, topStep(position = 1.2f, velocity = 0f, last = 4), 0.001f)
        assertEquals(0f, topStep(position = 4f, velocity = 9f, last = 4), 0.001f)
    }

    @Test
    fun onlyTheShownPictureLiesOverTheTrailer() {
        StageTopMovement.entries.forEach { movement ->
            assertEquals(listOf(0f, 1f, 0f), listOf(-1f, 0f, 1f).map { topPictureAlpha(it, movement) })
        }
        assertEquals(0.25f, topPictureAlpha(0.75f, StageTopMovement.CROSSFADE), 0.001f)
        assertEquals(1f, topPictureAlpha(0.75f, StageTopMovement.SLIDE), 0.001f)
    }

    @Test
    fun onlyPrimeVideoHasAMenuAndEachTabHasOnlyItsTitles() {
        val withStage = StreamingService.entries.filter { it.stageSettings != null }
        assertEquals(
            setOf(
                StreamingService.HBO_MAX, StreamingService.PARAMOUNT_PLUS, StreamingService.PEACOCK, StreamingService.PRIME_VIDEO,
            ),
            withStage.toSet(),
        )
        assertEquals(listOf(StreamingService.PRIME_VIDEO), withStage.filter { it.stageSettings!!.tabs.size > 1 })
        val tabs = StreamingService.PRIME_VIDEO.stageSettings!!.tabs
        assertEquals(listOf(ServicePageTab.HOME, ServicePageTab.MOVIES, ServicePageTab.SHOWS), tabs)

        val film = ServiceRowItem(MetaPreview(id = "tmdb:1", type = "movie", name = "Film"))
        val show = ServiceRowItem(MetaPreview(id = "tmdb:2", type = "series", name = "Show"))
        val page = ServicePageState(
            service = StreamingService.PRIME_VIDEO,
            rows = servicePageRows(StreamingService.PRIME_VIDEO, "2026-12-29")
                .map { ServicePageRow(it, ServiceRowState.Ready(listOf(film, show))) },
        )
        fun shown(tab: ServicePageTab) = page.rowsOf(tab.rows!!)
            .flatMap { (it.state as ServiceRowState.Ready).items }
            .toSet()
        assertEquals(listOf(setOf(film, show), setOf(film), setOf(show)), tabs.map(::shown))
    }
}
