package com.nuvio.app.features.servicepages

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy
import com.nuvio.app.features.home.MetaPreview

/**
 * What has been loaded for a service page. Everything on the page reads its own part of it: an answer draws anew only what
 * shows it, so nothing may read [page] or [details] in the page's own composition.
 */
@Stable
internal class ServicePageData(
    pageState: State<ServicePageState>,
    detailsState: State<Map<ServiceTitleKey, ServiceCardDetails>>,
    todayState: State<String>,
) {
    val page: ServicePageState by pageState
    val details: Map<ServiceTitleKey, ServiceCardDetails> by detailsState

    /** ISO date, that of the last opening. */
    private val today: String by todayState
    private val ranks: Map<ServiceTitleKey, Int> by derivedStateOf(structuralEqualityPolicy()) { page.topTenRanks() }

    /** Call it where they are shown: only that is drawn anew when the details of [title] arrive. */
    @Composable
    fun detailsOf(title: MetaPreview): ServiceCardDetails? {
        val key = title.serviceTitleKey()
        val known by remember(this, key) { derivedStateOf { key?.let { details[it] } } }
        return known
    }

    /** What the page says about [title], see [serviceLabelText]. Call it where it is shown, like [detailsOf]. */
    @Composable
    fun labelOf(title: MetaPreview): String? {
        val labels by remember(this, title) { derivedStateOf { serviceLabels(title, ranks, today) } }
        return serviceLabelText(title, labels)
    }
}

/** The rows of one tab. The page's own composition may read [plan], [ids] and [areAllHidden], which hardly ever change. */
@Stable
internal class ServiceTabRows(private val data: ServicePageData, private val tab: ServiceTab) {
    /** Changes with every answer: not for the page's own composition. */
    val all: List<ServicePageRow> by derivedStateOf(structuralEqualityPolicy()) { data.page.rowsOf(tab) }

    /** What the rows are, without what they show. */
    val plan: List<ServiceRow> by derivedStateOf(structuralEqualityPolicy()) { all.map { it.row } }
    val ids: List<String> by derivedStateOf(structuralEqualityPolicy()) { plan.map { it.id } }
    val areAllHidden: Boolean by derivedStateOf { all.all { it.state == ServiceRowState.Hidden } }

    fun find(rowId: String?): ServicePageRow? = all.firstOrNull { it.row.id == rowId }

    /** Null for a row that has nothing to show now. */
    fun itemsOf(rowId: String?): List<ServiceRowItem>? = (find(rowId)?.state as? ServiceRowState.Ready)?.items

    /** Call it in the row's own item: only that is drawn anew by the row's answer. */
    @Composable
    fun row(rowId: String): ServicePageRow? {
        val row by remember(this, rowId) { derivedStateOf { find(rowId) } }
        return row
    }
}

/**
 * The titles of a top that shows several: those the visit keeps, else what the rows give now, see [topTitlesOf]. What is
 * found first is kept.
 */
@Composable
internal fun rememberTopTitles(
    visit: ServicePageVisit,
    tab: ServicePageTab,
    rows: ServiceTabRows,
    openness: ServiceRowOpenness,
): List<MetaPreview>? {
    val latest by remember(visit, tab, rows, openness) {
        derivedStateOf<List<MetaPreview>?>(structuralEqualityPolicy()) {
            visit.topTitlesOn(tab).toList().ifEmpty { topTitlesOf(rows.all, openness.closed) }
        }
    }
    val titles = latest
    LaunchedEffect(titles) {
        val kept = visit.topTitlesOn(tab)
        if (kept.isEmpty() && titles != null) kept.addAll(titles)
    }
    return titles
}
