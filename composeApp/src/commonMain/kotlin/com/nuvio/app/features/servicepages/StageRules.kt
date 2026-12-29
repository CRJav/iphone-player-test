package com.nuvio.app.features.servicepages

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** One row of [cards] cards, all sizes in px. [start] is the space before the first card. */
internal data class StageRowGeometry(
    val cards: Int,
    val cardWidth: Float,
    val gap: Float,
    val start: Float,
    val screenWidth: Float,
    val selection: StageSelection,
) {
    /** From one card to the next. */
    val step: Float get() = cardWidth + gap

    /** The space after the last card. With [StageSelection.LEFT_EDGE] the last one can get to the left edge as well. */
    val endSpace: Float
        get() = when (selection) {
            StageSelection.LEFT_EDGE -> max(start, screenWidth - start - cardWidth)
            StageSelection.WALKS -> start
        }

    private val lastScroll: Float
        get() = max(0f, start + cards * step - gap + endSpace - screenWidth)

    /** The selected card when the row has been moved by [scroll]. */
    fun selected(scroll: Float): Int {
        val last = (cards - 1).coerceAtLeast(0)
        return when (selection) {
            StageSelection.LEFT_EDGE -> (scroll / step).roundToInt().coerceIn(0, last)
            StageSelection.WALKS ->
                if (lastScroll <= 0f) 0 else ((scroll / lastScroll).coerceIn(0f, 1f) * last).roundToInt()
        }
    }

    /** How far it still goes to stand at a card, when it stands at [scroll] and would move on by [travel]. */
    fun restDistance(scroll: Float, travel: Float): Float {
        val position = scroll / step
        val card = settledCard(position, travel / step, (cards - 1).coerceAtLeast(0).toFloat())
        return (card - position) * step
    }
}

/** The heights of the top picture and of the upper half. */
internal data class StageSizes(val top: Dp, val upperHalf: Dp) {
    /** How far the page is scrolled when its first row stands right under the upper half. */
    val firstRest: Dp get() = top - upperHalf
}

/** The upper half leaves room for one whole row; the top picture lets the first row's name be seen. */
internal fun stageSizes(pageHeight: Dp, bottomInset: Dp, rowHeight: Dp, fullTop: Dp, hasTop: Boolean = true): StageSizes {
    val upperHalf = min(UPPER_HALF.value, max((pageHeight - bottomInset - rowHeight).value, LEAST_UPPER_HALF.value))
    val top = min(fullTop.value, max(pageHeight.value * 0.85f, LEAST_TOP.value))
    return StageSizes(top = (if (hasTop) top else upperHalf).dp, upperHalf = upperHalf.dp)
}

/** The upper half comes in on the way to the first row and is there before that has arrived. */
internal fun upperHalfAlpha(scrolled: Float, firstRest: Float): Float =
    if (firstRest <= 0f) 1f else ((scrolled / firstRest - 0.44f) / 0.44f).coerceIn(0f, 1f)

/** The row that stands right under the upper half, or nearest to that. Closed rows don't count. */
internal fun rowAtRest(rows: List<PreviewCandidate>, upperHalf: Int): String? =
    rows.filter { it.size > 0 }.sortedBy { it.offset }.minByOrNull { abs(it.offset - upperHalf) }?.key

/**
 * How far it is to every place where the page may stop: the top, and each row under the upper half. [heights] are those
 * of the top and of all rows, 0 for a closed one; the item number [seen] now begins at [seenOffset].
 */
internal fun stageStops(heights: List<Int>, seen: Int, seenOffset: Int, upperHalf: Int): List<Float> {
    var offset = seenOffset - heights.take(seen).sum()
    return buildList {
        heights.forEachIndexed { index, height ->
            when {
                index == 0 -> add(offset.toFloat())
                height > 0 -> add((offset - upperHalf).toFloat())
            }
            offset += height
        }
    }
}

/** Of [stops] the one nearest to where the page would go; after a real swipe never one that lies behind. */
internal fun nextStop(stops: List<Float>, travel: Float, isSwipe: Boolean): Float {
    val ahead = if (isSwipe) stops.filter { if (travel > 0f) it > 1f else it < -1f }.ifEmpty { stops } else stops
    return ahead.minByOrNull { abs(it - travel) } ?: 0f
}

/** Where a preview may run. */
internal enum class StagePreviewPlace { TOP, UPPER_HALF }

/** One place at a time, and none while the one gives way to the other. */
internal fun stagePreviewPlace(upperHalfAlpha: Float, hasTop: Boolean): StagePreviewPlace? = when {
    upperHalfAlpha >= 1f -> StagePreviewPlace.UPPER_HALF
    upperHalfAlpha <= 0f && hasTop -> StagePreviewPlace.TOP
    else -> null
}

/** Whether the top may go on to the next title by itself. [mayPreview] is false while something lies over the page. */
internal fun mayTopChange(
    changesByItself: Boolean,
    titles: Int,
    calm: Boolean,
    wasTouched: Boolean,
    mayPreview: Boolean,
    isInFront: Boolean,
    isTopInView: Boolean,
    hasTrailer: Boolean,
    hasVoiceOver: Boolean,
): Boolean = changesByItself && titles > 1 && !calm && !wasTouched && mayPreview && isInFront && isTopInView &&
    !hasTrailer && !hasVoiceOver

/** One title further for a swipe, never more. [position] in titles, [velocity] and the result in titles too. */
internal fun topStep(position: Float, velocity: Float, last: Int): Float {
    val goal = when {
        velocity > TOP_SWIPE -> kotlin.math.floor(position) + 1f
        velocity < -TOP_SWIPE -> kotlin.math.ceil(position) - 1f
        else -> kotlin.math.round(position)
    }
    return goal.coerceIn(0f, last.coerceAtLeast(0).toFloat()) - position
}

/** The picture that is [distance] titles after the one that shows. The later ones lie on top. */
internal fun topPictureAlpha(distance: Float, movement: StageTopMovement): Float = when {
    abs(distance) >= 1f -> 0f
    movement == StageTopMovement.SLIDE || distance <= 0f -> 1f
    else -> 1f - distance
}

/** Its text is gone before the next one comes. */
internal fun topTextAlpha(distance: Float): Float = (1f - abs(distance) * 2.2f).coerceIn(0f, 1f)

/** How far a small poster stands from the right edge, in dp to the right; [distance] in titles after the shown one. */
internal fun nextPosterShift(distance: Float): Float = (distance - 3f) * 74f + 60f

private val UPPER_HALF = 330.dp
private val LEAST_UPPER_HALF = 150.dp
private val LEAST_TOP = 300.dp

/** Titles per second. */
private const val TOP_SWIPE = 0.6f
