package com.nuvio.app.features.servicepages

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import com.nuvio.app.core.ui.ScrollEvent
import com.nuvio.app.core.ui.ScrollWatch
import kotlin.math.roundToInt

/**
 * Which rows of a page are open and how far, also those the list hasn't composed. The rows draw themselves by it and
 * everything that reckons with their heights uses the same, so both always agree.
 */
@Stable
internal class ServiceRowOpenness(
    /** The ids of the closed rows, see [closedRows]. */
    val closed: Set<String>,
    private val parts: Map<String, State<Float>>,
) {
    fun isOpen(rowId: String): Boolean = rowId !in closed

    /** How much of the row's height is there now, 0 to 1. Changes while it opens or closes. */
    fun part(rowId: String): Float = parts[rowId]?.value ?: 0f

    /** A row is opening or closing. */
    val isMoving: Boolean get() = parts.any { (id, part) -> part.value != if (isOpen(id)) 1f else 0f }
}

/** Comes back with the page. While all rows are hidden the page shows a notice instead, and after it they begin anew. */
@Composable
internal fun rememberRowOpenness(
    service: StreamingService,
    rows: ServiceTabRows,
    calm: Boolean,
): ServiceRowOpenness = key(service, rows.areAllHidden) {
    var before by rememberSaveable(stateSaver = CLOSED_ROWS_SAVER) { mutableStateOf(emptySet<String>()) }
    // The page is composed anew only when another row is closed, not by every answer.
    val latest by remember(rows) {
        derivedStateOf(structuralEqualityPolicy()) { closedRows(rows.all, before) }
    }
    val closed = latest
    SideEffect {
        if (closed != before) ScrollWatch.note(ScrollEvent.ROW_MOVED)
        before = closed
    }
    val parts = rows.ids.associateWith { id ->
        key(id) {
            animateFloatAsState(
                targetValue = if (id in closed) 0f else 1f,
                animationSpec = tween(if (calm) CALM_FADE_MILLIS else SLOT_MILLIS),
                label = "service_page_row",
            )
        }
    }
    remember(closed, parts) { ServiceRowOpenness(closed, parts) }
}

/**
 * The ids of the rows that take no room: a row with nothing to show closes, and stays closed while it is asked for
 * again. [before] are the ones that were closed until now.
 */
internal fun closedRows(rows: List<ServicePageRow>, before: Set<String>): Set<String> =
    rows.filter { row ->
        when (row.state) {
            is ServiceRowState.Ready -> false
            ServiceRowState.Hidden -> true
            ServiceRowState.Loading -> row.row.id in before
        }
    }.mapTo(mutableSetOf()) { it.row.id }

/** What is drawn of a row that is [full] px high, see [ServiceRowOpenness.part]. */
internal fun drawnRowHeight(full: Int, part: Float): Int = (full * part).roundToInt()

private val CLOSED_ROWS_SAVER = listSaver<Set<String>, String>(save = { it.toList() }, restore = { it.toSet() })

private const val SLOT_MILLIS = 300
