package com.nuvio.app.features.servicepages

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppleTvMotionTest {
    private val sizes = TitleWindowSizes(
        screenWidth = 400f, screenHeight = 800f, sideMargin = 16f, topMargin = 40f, pageRadius = 26f, peek = 24f,
    )
    private val card = Rect(Offset(20f, 600f), Size(100f, 150f))

    private fun window(grow: Float, wide: Float, from: Rect? = card) = titleWindow(sizes, from, 12f, grow, wide)

    @Test
    fun theWindowGrowsFromTheCardToThePageAndThenToTheScreen() {
        assertEquals(TitleWindow(20f, 600f, 100f, 150f, 12f, 12f), window(grow = 0f, wide = 0f))
        assertEquals(TitleWindow(18f, 320f, 234f, 455f, 19f, 6f), window(grow = 0.5f, wide = 0f))
        assertEquals(TitleWindow(16f, 40f, 368f, 760f, 26f, 0f), window(grow = 1f, wide = 0f))
        assertEquals(TitleWindow(0f, 0f, 400f, 800f, 0f, 0f), window(grow = 1f, wide = 1f))
    }

    @Test
    fun withoutACardItIsThePageFromTheStart() {
        assertEquals(TitleWindow(0f, 0f, 400f, 800f, 0f, 0f), window(grow = 0f, wide = 1f, from = null))
    }

    @Test
    fun theTitlesBesideShowTheirEdgesOnlyWhileThePageIsNarrow() {
        assertEquals(376f, titlePageShift(sizes, distance = 1f, wide = 0f))
        assertEquals(-400f, titlePageShift(sizes, distance = -1f, wide = 1f))
        assertEquals(0f, titlePageShift(sizes, distance = 0f, wide = 0f))
    }

    @Test
    fun theCardsPictureIsGoneWhenThePageIsThere() {
        assertEquals(1f, cardPictureAlpha(0f))
        assertEquals(1f, cardPictureAlpha(0.5f))
        assertEquals(0f, cardPictureAlpha(1f))
    }

    @Test
    fun halfASwipeOrAQuickOneGoesToTheNeighbor() {
        fun step(slide: Float, velocity: Float = 0f, previous: Boolean = true, next: Boolean = true) =
            slideStep(slide, velocity, previous, next)

        assertEquals(0, step(0.3f))
        assertEquals(1, step(0.5f))
        assertEquals(-1, step(-0.5f))
        assertEquals(1, step(0.1f, velocity = 2f))
        assertEquals(-1, step(-0.1f, velocity = -2f))
        assertEquals(0, step(0.5f, velocity = -2f), "thrown back")
        assertEquals(0, step(0.9f, velocity = 3f, next = false))
        assertEquals(0, step(-0.9f, previous = false))
    }

    @Test
    fun thePagesGiveWayOnlyALittleWhereNothingFollows() {
        assertEquals(0.4f, heldSlide(0.4f, hasPrevious = false, hasNext = true))
        assertEquals(0.1f, heldSlide(0.4f, hasPrevious = true, hasNext = false))
        assertEquals(-0.1f, heldSlide(-0.4f, hasPrevious = false, hasNext = true))
        assertEquals(1f, heldSlide(1.7f, hasPrevious = true, hasNext = true))
    }

    @Test
    fun aTrailerWaitsUntilNothingMoves() {
        assertTrue(mayTrailerStart(hasEntered = true, grow = 1f, wide = 1f, isSliding = false))
        assertFalse(mayTrailerStart(hasEntered = false, grow = 1f, wide = 1f, isSliding = false))
        assertFalse(mayTrailerStart(hasEntered = true, grow = 0.9f, wide = 1f, isSliding = false))
        assertFalse(mayTrailerStart(hasEntered = true, grow = 1f, wide = 0.99f, isSliding = false))
        assertFalse(mayTrailerStart(hasEntered = true, grow = 1f, wide = 1f, isSliding = true))
    }

    @Test
    fun aCardIsThereWhenItsCenterIs() {
        val page = Size(400f, 800f)
        assertTrue(isOnPage(card, page))
        assertTrue(isOnPage(card.translate(-60f, 0f), page))
        assertFalse(isOnPage(card.translate(-80f, 0f), page))
        assertFalse(isOnPage(card.translate(0f, 200f), page))
        assertFalse(isOnPage(Rect.Zero, page))
    }
}
