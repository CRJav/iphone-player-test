package com.nuvio.app.features.servicepages

import kotlin.math.floor

/** Where a card stands in its row, in dp from the left edge of the screen in left-to-right order. */
internal data class CardPlace(val x: Float, val width: Float)

/**
 * The row whose first card is wide and the others narrow, all [WIDE_ROW_CARD_HEIGHT] high. All values are in dp.
 *
 * A position counts cards: at 2 the third card is the wide one, at 2.5 the third has given half of its extra width to
 * the fourth. Moving on by one card is [WIDE_ROW_STEP] of finger travel.
 */
internal class WideFirstRow(screenWidth: Float, private val cardCount: Int) {
    val wideWidth: Float = (screenWidth - WIDE_ROW_REST).coerceAtLeast(NARROW_WIDTH)

    /** The last card can be the wide one too. */
    val lastPosition: Float get() = (cardCount - 1).coerceAtLeast(0).toFloat()

    fun place(index: Int, position: Float): CardPlace {
        val at = position.coerceIn(0f, lastPosition)
        val first = floor(at).toInt()
        val moved = at - first
        val firstX = MARGIN - moved * WIDE_ROW_STEP
        val extra = wideWidth - NARROW_WIDTH
        val firstWidth = NARROW_WIDTH + extra * (1 - moved)
        val nextWidth = NARROW_WIDTH + extra * moved
        val nextX = firstX + firstWidth + GAP
        return when {
            index <= first -> CardPlace(
                x = firstX - (first - index) * WIDE_ROW_STEP,
                width = if (index == first) firstWidth else NARROW_WIDTH,
            )
            index == first + 1 -> CardPlace(nextX, nextWidth)
            else -> CardPlace(nextX + nextWidth + GAP + (index - first - 2) * WIDE_ROW_STEP, NARROW_WIDTH)
        }
    }

    /** The cards worth composing: those on the screen and one or two beyond. Empty for an empty row. */
    fun cardsNear(position: Float): IntRange {
        val first = floor(position.coerceIn(0f, lastPosition)).toInt()
        return (first - 1).coerceAtLeast(0)..(first + 4).coerceAtMost(cardCount - 1)
    }
}

internal const val WIDE_ROW_CARD_HEIGHT = 190f

/** One narrow card and its gap. */
internal const val WIDE_ROW_STEP = 126f

private const val NARROW_WIDTH = 118f
private const val GAP = 8f
private const val MARGIN = 16f

/** What the wide card leaves of the screen: the margin, the gap and the start of the next card. */
private const val WIDE_ROW_REST = 76f
