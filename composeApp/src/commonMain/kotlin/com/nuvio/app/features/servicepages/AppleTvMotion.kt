package com.nuvio.app.features.servicepages

import androidx.compose.ui.geometry.Rect
import kotlin.math.abs

/** The part of the screen through which a title page shows, in px. The corners below are square once it is open. */
internal data class TitleWindow(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val topRadius: Float,
    val bottomRadius: Float,
)

/** The sizes the movement of the title page is made of, in px. */
internal data class TitleWindowSizes(
    val screenWidth: Float,
    val screenHeight: Float,
    val sideMargin: Float,
    val topMargin: Float,
    val pageRadius: Float,
    /** How much of the titles beside it shows while the page is narrow, counted from its own edge. */
    val peek: Float,
)

/**
 * The window at [grow] between the [card] (0) and the page (1), which itself is at [wide] between narrow with margins (0)
 * and the full screen (1).
 */
internal fun titleWindow(sizes: TitleWindowSizes, card: Rect?, cardRadius: Float, grow: Float, wide: Float): TitleWindow {
    val margin = sizes.sideMargin * (1f - wide)
    val top = sizes.topMargin * (1f - wide)
    val radius = sizes.pageRadius * (1f - wide)
    val page = TitleWindow(margin, top, sizes.screenWidth - 2 * margin, sizes.screenHeight - top, radius, 0f)
    if (card == null || grow >= 1f) return page
    return TitleWindow(
        left = between(card.left, page.left, grow),
        top = between(card.top, page.top, grow),
        width = between(card.width, page.width, grow),
        height = between(card.height, page.height, grow),
        topRadius = between(cardRadius, page.topRadius, grow),
        bottomRadius = between(cardRadius, page.bottomRadius, grow),
    )
}

/**
 * How far to the side a page stands that is [distance] pages after the one in the middle. While the pages are narrow
 * the next ones stand closer, so that their edges show.
 */
internal fun titlePageShift(sizes: TitleWindowSizes, distance: Float, wide: Float): Float =
    distance * (sizes.screenWidth - sizes.peek * (1f - wide))

/** The card's own picture hides the page's while the window is small. */
internal fun cardPictureAlpha(grow: Float): Float = ((1f - grow) / (1f - CARD_PICTURE_UNTIL)).coerceIn(0f, 1f)

/** Where the pages stand after the finger has moved them to [slide]: they give way a little where nothing follows. */
internal fun heldSlide(slide: Float, hasPrevious: Boolean, hasNext: Boolean): Float = when {
    slide > 0f && !hasNext || slide < 0f && !hasPrevious -> slide * END_RESISTANCE
    else -> slide
}.coerceIn(-1f, 1f)

/** Which title follows when the finger lets go: -1, 0 or 1. [velocity] in pages per second counts before the distance. */
internal fun slideStep(slide: Float, velocity: Float, hasPrevious: Boolean, hasNext: Boolean): Int {
    val step = when {
        abs(velocity) >= FLING_PAGES_PER_SECOND -> if (velocity > 0f) 1 else -1
        slide >= SLIDE_ENOUGH -> 1
        slide <= -SLIDE_ENOUGH -> -1
        else -> 0
    }
    return when {
        // Thrown back towards where it came from: it stays.
        step > 0 && (slide < 0f || !hasNext) -> 0
        step < 0 && (slide > 0f || !hasPrevious) -> 0
        else -> step
    }
}

/** No trailer while anything around it moves: it is shown through a hole that has to stay in step with the page. */
internal fun mayTrailerStart(hasEntered: Boolean, grow: Float, wide: Float, isSliding: Boolean): Boolean =
    hasEntered && !isSliding && grow >= 1f && wide >= 1f

private fun between(from: Float, to: Float, part: Float): Float = from + (to - from) * part

private const val CARD_PICTURE_UNTIL = 0.55f
private const val END_RESISTANCE = 0.25f
private const val SLIDE_ENOUGH = 0.4f
private const val FLING_PAGES_PER_SECOND = 1f
