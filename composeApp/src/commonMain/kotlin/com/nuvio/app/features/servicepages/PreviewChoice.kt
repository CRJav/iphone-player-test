package com.nuvio.app.features.servicepages

import kotlin.math.abs

/** A row on the screen that has a picture to play a trailer in; [offset] and [size] as in a list's layoutInfo. */
internal data class PreviewCandidate(val key: String, val offset: Int, val size: Int)

/**
 * An end of the list that is near: how far the list can still be scrolled to it, and over how much of that the line
 * moves, in px. [range] must not be more than [distance] when the end first becomes known, or the line would jump.
 */
internal data class ListEnd(val distance: Int, val range: Int) {
    /** 0 far away, 1 at the end. */
    val nearness: Float
        get() = when {
            distance <= 0 -> 1f
            distance >= range -> 0f
            else -> 1f - distance.toFloat() / range
        }

    /** How much this end leaves to the [other] one: 1 far away and also when the list is at the other end. */
    fun leavesTo(other: ListEnd): Float = 1f - copy(range = minOf(range, distance + other.distance)).nearness
}

/** [first]: the list's first item, null while it isn't on the screen. [padding]: the space above it. */
internal fun topEnd(first: PreviewCandidate?, padding: Int, viewportStart: Int): ListEnd? =
    first?.let { ListEnd(distance = viewportStart + padding - it.offset, range = it.size + padding) }

/** [last]: the list's last item, null while it isn't on the screen. [padding]: the space below it. */
internal fun bottomEnd(last: PreviewCandidate?, padding: Int, viewportEnd: Int): ListEnd? =
    last?.let { ListEnd(distance = it.offset + it.size + padding - viewportEnd, range = it.size + padding) }

/**
 * The one row that may play its preview: its center is the nearest to a line at 45 % of the height. None while the page
 * or a row on it moves. Of two equally near ones it is the upper one.
 *
 * Near the list's ends ([top], [bottom]; null: far away) the line moves to the center of the first or the last row, or
 * these could never be the nearest. Each end holds back the other's part. So the line, seen from the rows, only ever
 * moves on while the list is scrolled, and passes every one of them; and in a list that can't be scrolled it stays.
 */
internal fun previewKey(
    candidates: List<PreviewCandidate>,
    viewportStart: Int,
    viewportEnd: Int,
    isScrolling: Boolean,
    top: ListEnd? = null,
    bottom: ListEnd? = null,
): String? {
    if (isScrolling || candidates.isEmpty()) return null
    val middle = viewportStart + (viewportEnd - viewportStart) * PREVIEW_LINE
    val rows = candidates.sortedBy { it.offset }
    // Where the first and the last center are when the list is at that end.
    val up = top?.let { (rows.first().center + it.distance - middle).coerceAtMost(0f) } ?: 0f
    val down = bottom?.let { (rows.last().center - it.distance - middle).coerceAtLeast(0f) } ?: 0f
    val toTop = if (top == null) 0f else top.nearness * (bottom?.leavesTo(top) ?: 1f)
    val toBottom = if (bottom == null) 0f else bottom.nearness * (top?.leavesTo(bottom) ?: 1f)
    val line = middle + up * toTop + down * toBottom
    return rows.minByOrNull { abs(it.center - line) }?.key
}

private val PreviewCandidate.center: Float get() = offset + size / 2f

/** The items whose middle is on the screen. A closed row has none. */
internal fun centersInView(items: List<PreviewCandidate>, viewportStart: Int, viewportEnd: Int): List<String> =
    items.filter { it.size > 0 && it.offset + it.size / 2 in viewportStart until viewportEnd }.map { it.key }

private const val PREVIEW_LINE = 0.45f
