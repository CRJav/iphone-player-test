package com.nuvio.app.features.servicepages

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.toSize
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Where the cards of a page are, for a title page that grows out of its card and shrinks back into it. Read when it is
 * needed, never while drawing: nothing here is observed.
 */
internal class ServiceCardPlaces {
    /** The page itself; it is as large as the layer over it. */
    var page: LayoutCoordinates? = null

    private val cards = mutableMapOf<Pair<String, String>, LayoutCoordinates>()
    private val rows = mutableMapOf<String, LazyListState>()

    fun setCard(rowId: String, itemKey: String, coordinates: LayoutCoordinates?) {
        if (coordinates == null) cards.remove(rowId to itemKey) else cards[rowId to itemKey] = coordinates
    }

    fun setRow(rowId: String, state: LazyListState?) {
        if (state == null) rows.remove(rowId) else rows[rowId] = state
    }

    /** The card's place on the page in px; null when it isn't on the screen. */
    fun placeOf(rowId: String, itemKey: String): Rect? {
        val page = page?.takeIf { it.isAttached } ?: return null
        val card = cards[rowId to itemKey]?.takeIf { it.isAttached } ?: return null
        val place = Rect(page.localPositionOf(card, Offset.Zero), card.size.toSize())
        return place.takeIf { isOnPage(it, page.size.toSize()) }
    }

    /** Scrolls the row, not the page, until its card number [index] is completely there. */
    suspend fun scrollTo(rowId: String, index: Int) {
        val row = rows[rowId] ?: return
        val layout = row.layoutInfo
        val card = layout.visibleItemsInfo.firstOrNull { it.index == index }
        val isWhole = card != null && card.offset >= layout.viewportStartOffset &&
            card.offset + card.size <= layout.viewportEndOffset
        if (isWhole) return
        // A row that isn't laid out would wait forever.
        withTimeoutOrNull(ROW_WAIT_MILLIS) { row.scrollToItem(index) }
        repeat(2) { withFrameNanos { } }
    }
}

/** At least the card's center has to be there. */
internal fun isOnPage(card: Rect, page: Size): Boolean =
    card.width > 0f && card.height > 0f && card.center.x in 0f..page.width && card.center.y in 0f..page.height

/** Tells [places] where this card is, as long as it is there. */
@Composable
internal fun Modifier.reportPlace(places: ServiceCardPlaces, rowId: String, itemKey: String): Modifier {
    DisposableEffect(places, rowId, itemKey) {
        onDispose { places.setCard(rowId, itemKey, null) }
    }
    return onGloballyPositioned { places.setCard(rowId, itemKey, it) }
}

private const val ROW_WAIT_MILLIS = 200L
