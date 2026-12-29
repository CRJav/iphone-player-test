package com.nuvio.app.features.servicepages

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.trailer.AutoTrailer
import com.nuvio.app.features.watchprogress.CurrentDateProvider
import kotlinx.coroutines.delay

/**
 * Large pictures on top and rows that scroll as usual under them; the first list row has larger cards than the others.
 * What differs between the services is in [settings].
 */
@Composable
internal fun ShelfPage(scope: ServicePageScope, settings: ShelfPageSettings) {
    val style = settings.style
    val visit = scope.visit
    val service = scope.page.service
    val rows = remember(scope.page) { scope.page.rowsOf(ServiceTab.HOME) }
    val rowIds = remember(service, rows.map { it.row.id }) { rows.map { it.row.id } }
    val listState = rememberLazyListState()

    val openness = rememberRowOpenness(service, rows, scope.calm)
    val chosen = remember(rows, openness.closed) { topTitlesOf(rows, openness.closed) }
    val titles: List<MetaPreview>? = visit.topTitles.toList().ifEmpty { chosen }
    LaunchedEffect(titles) {
        if (visit.topTitles.isEmpty() && titles != null) visit.topTitles.addAll(titles)
    }
    val topState = remember(visit) { visit.wideRow(ServicePageTab.HOME, STAGE_TOP) }
    val topIndex by remember(topState, titles?.size) { derivedStateOf { topState.selected(titles?.size ?: 0) } }
    // In landscape it has to leave room for the first row.
    val topHeight = minOf(style.topCardHeight, maxOf(scope.height * 0.85f, 300.dp))
    val topHeightPx = with(LocalDensity.current) { topHeight.toPx() }

    // Once its cards are there it stays the large one, also when a row above it comes back after a failure.
    var keptRow by rememberSaveable(service) { mutableStateOf<String?>(null) }
    val largeRow = remember(rows, keptRow, openness.closed) { largeRowOf(rows, keptRow, openness.closed) }
    val largeItems = (rows.firstOrNull { it.row.id == largeRow }?.state as? ServiceRowState.Ready)?.items
    LaunchedEffect(largeRow, largeItems != null) { if (largeItems != null) keptRow = largeRow }
    val largeState = remember(visit, largeRow) { visit.wideRow(ServicePageTab.HOME, largeRow.orEmpty()) }

    val isRowMoving = { visit.isPlainRowMoving || topState.isScrollInProgress || largeState.isScrollInProgress }
    val titleOf = { itemKey: Any ->
        when {
            itemKey == STAGE_TOP -> titles?.getOrNull(topIndex)
            itemKey == largeRow && settings.firstRow == ShelfCards.WIDE_FIRST ->
                largeItems?.let { it[largeState.selected(it.size)].title }
            else -> null
        }
    }
    RequestRowsNear(service, listState, rowIds, scope.opening)
    RequestCardDetails(listState, scope.opening, isRowMoving, titleOf)
    // The next one of the top too, so that its logo is there when it comes in.
    LaunchedEffect(titles, topIndex, scope.opening) {
        delay(TOP_STILL_MILLIS)
        titles?.getOrNull(topIndex + 1)?.let(ServiceCardRepository::request)
    }
    val saving = if (settings.top.savesTitles) rememberServiceSaving() else null
    // Only two places have a preview, so one that is half gone may have no rival.
    val inView by remember(listState) {
        derivedStateOf {
            val layout = listState.layoutInfo
            centersInView(
                items = layout.visibleItemsInfo.map { PreviewCandidate(it.key as String, it.offset, it.size) },
                viewportStart = layout.viewportStartOffset,
                viewportEnd = layout.viewportEndOffset,
            )
        }
    }
    val preview = rememberServicePreview(
        listState = listState,
        allowed = scope.mayPreview && settings.hasPreviews && saving?.pendingRemoval == null,
        details = scope.details,
        isRowMoving = isRowMoving,
        titleOf = { itemKey -> if (inView.any { it == itemKey }) titleOf(itemKey) else null },
    )
    val ranks = remember(scope.page) { scope.page.topTenRanks() }
    val today = CurrentDateProvider.todayIsoDate()
    val label: @Composable (MetaPreview) -> String? = { serviceLabelText(it, serviceLabels(it, ranks, today)) }

    Box(Modifier.fillMaxSize().background(style.pageMiddle)) {
        if (rows.all { it.state == ServiceRowState.Hidden }) {
            ServiceNothingToShow(style, scope.onRetry)
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = nuvioSafeBottomPadding(40.dp)),
            ) {
                item(key = STAGE_TOP, contentType = STAGE_TOP) {
                    when {
                        titles == null -> Box(
                            Modifier.fillMaxWidth().height(topHeight)
                                .background(Brush.verticalGradient(0f to style.card, 1f to style.pageMiddle)),
                        )
                        // Only Continue watching has something: it begins below the name.
                        titles.isEmpty() -> Spacer(
                            Modifier
                                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                                .height(SERVICE_BAR_HEIGHT),
                        )
                        else -> StageTop(
                            scope, style, settings.top, titles, topState, topHeight, preview.of(STAGE_TOP), label, saving,
                        )
                    }
                }
                items(
                    items = rows,
                    key = { it.row.id },
                    contentType = { if (it.row.id == largeRow) settings.firstRow else ShelfCards.WITH_TEXT },
                ) { pageRow ->
                    ShelfRow(
                        scope = scope,
                        settings = settings,
                        pageRow = pageRow,
                        openness = openness,
                        cards = if (pageRow.row.id == largeRow) settings.firstRow else ShelfCards.WITH_TEXT,
                        largeState = largeState,
                        trailer = preview.of(pageRow.row.id),
                        label = label,
                    )
                }
            }
        }
        ServicePageBar(style, listState, topHeightPx, service.title, scope.onBack)
    }
}

@Composable
private fun ShelfRow(
    scope: ServicePageScope,
    settings: ShelfPageSettings,
    pageRow: ServicePageRow,
    openness: ServiceRowOpenness,
    cards: ShelfCards,
    largeState: WideRowState,
    trailer: AutoTrailer?,
    label: @Composable (MetaPreview) -> String?,
) {
    val style = settings.style
    val row = pageRow.row
    val inset = WindowInsets.safeDrawing.asPaddingValues().calculateStartPadding(LocalLayoutDirection.current)
    // Beyond the usual margin, for the camera of a phone that lies on its side.
    val extra = (inset - 16.dp).coerceAtLeast(0.dp)
    ServiceRowSlot(
        pageRow = pageRow,
        height = cards.rowHeight,
        openness = openness,
        placeholder = { Box(Modifier.padding(start = extra)) { ShelfPlaceholder(cards, settings, scope.width - extra) } },
    ) { ready ->
        Column {
            Box(Modifier.padding(start = extra)) { ServiceRowTitle(pageRow.title(scope.page.service), style) }
            when (cards) {
                ShelfCards.WIDE_FIRST -> Box(Modifier.padding(start = extra)) {
                    ServiceWideRow(
                        items = ready.items,
                        state = largeState,
                        screenWidth = scope.width - extra,
                        style = style,
                        calm = scope.calm,
                        details = scope.details,
                        trailer = trailer,
                        label = { null },
                        onOpen = { scope.onOpen(it.title) },
                        onLongClick = { scope.onLongClick(it.title) },
                        showsText = false,
                    )
                }
                ShelfCards.LARGE, ShelfCards.WITH_TEXT -> ServiceSideRow(
                    items = ready.items,
                    gap = settings.gap,
                    onScrolling = { scope.visit.setMoving(row.id, it) },
                    contentPadding = PaddingValues(start = 16.dp + extra, end = 16.dp),
                ) { item ->
                    val details = item.title.serviceTitleKey()?.let { scope.details[it] }
                    val held = if (settings.heldCard == 1f) Modifier else Modifier.growWhilePressed(scope.calm, settings.heldCard)
                    if (cards == ShelfCards.LARGE) {
                        ShelfLargeCard(
                            item = item,
                            details = details,
                            label = label(item.title),
                            style = style,
                            onClick = { scope.onOpen(item.title) },
                            onLongClick = { scope.onLongClick(item.title) },
                            modifier = held,
                        )
                    } else {
                        ShelfTextCard(
                            item = item,
                            details = details,
                            style = style,
                            onClick = { scope.onOpen(item.title) },
                            onLongClick = { scope.onLongClick(item.title) },
                            modifier = held,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ShelfPlaceholder(cards: ShelfCards, settings: ShelfPageSettings, screenWidth: Dp) = when (cards) {
    ShelfCards.WIDE_FIRST -> ServiceRowPlaceholder(
        style = settings.style,
        height = WIDE_ROW_CARD_HEIGHT.dp,
        widths = listOf(WideFirstRow(minOf(screenWidth, WIDE_ROW_MAX_WIDTH).value, 1).wideWidth.dp, 118.dp),
        gap = 8.dp,
    )
    ShelfCards.LARGE ->
        ServiceRowPlaceholder(settings.style, SHELF_LARGE_CARD_HEIGHT, List(4) { SHELF_CARD_WIDTH }, settings.gap.dp)
    ShelfCards.WITH_TEXT ->
        ServiceRowPlaceholder(settings.style, SHELF_CARD_HEIGHT, List(4) { SHELF_CARD_WIDTH }, settings.gap.dp)
}

private const val TOP_STILL_MILLIS = 250L
