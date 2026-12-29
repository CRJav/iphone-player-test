package com.nuvio.app.features.servicepages

import kotlin.math.abs

/** A row on the screen that has a picture to play a trailer in; [offset] and [size] as in a list's layoutInfo. */
internal data class PreviewCandidate(val key: String, val offset: Int, val size: Int)

/**
 * The one row that may play its preview: its center is the nearest to a line at 45 % of the height. None while the page
 * or a row on it moves. Of two equally near ones it is the upper one.
 */
internal fun previewKey(
    candidates: List<PreviewCandidate>,
    viewportStart: Int,
    viewportEnd: Int,
    isScrolling: Boolean,
): String? {
    if (isScrolling) return null
    val line = viewportStart + (viewportEnd - viewportStart) * PREVIEW_LINE
    return candidates.sortedBy { it.offset }.minByOrNull { abs(it.offset + it.size / 2f - line) }?.key
}

/** The items whose middle is on the screen. A closed row has none. */
internal fun centersInView(items: List<PreviewCandidate>, viewportStart: Int, viewportEnd: Int): List<String> =
    items.filter { it.size > 0 && it.offset + it.size / 2 in viewportStart until viewportEnd }.map { it.key }

private const val PREVIEW_LINE = 0.45f
