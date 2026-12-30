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
import com.nuvio.app.core.ui.WatchScrolls
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.trailer.AutoTrailer

/**
 * Large pictures on top and rows that scroll as usual under them; the first list row has larger cards than the others.
 * What differs between the services is in [settings].
 */
@Composable
internal fun ShelfPage(scope: ServicePageScope, settings: ShelfPageSettings) {
    val style = settings.style
    val visit = scope.visit
    val service = scope.service
    val rows = remember(scope.data) { ServiceTabRows(scope.data, ServiceTab.HOME) }
    val listState = rememberLazyListState()

    val openness = rememberRowOpenness(service, rows, scope.calm)
    val titles = rememberTopTitles(visit, ServicePageTab.HOME, rows, openness)
    val topState = remember(visit) { visit.wideRow(ServicePageTab.HOME, STAGE_TOP) }
    val topIndex by remember(topState, titles?.size) { derivedStateOf { topState.selected(titles?.size ?: 0) } }
    // In landscape it has to leave room for the first row.
    val topHeight = minOf(style.topCardHeight, maxOf(scope.height * 0.85f, 300.dp))
    val topHeightPx = with(LocalDensity.current) { topHeight.toPx() }

    // Once its cards are there it stays the large one, also when a row above it comes back after a failure.
    var keptRow by rememberSaveable(service) { mutableStateOf<String?>(null) }
    val latestLargeRow by remember(rows, openness) { derivedStateOf { largeRowOf(rows.all, keptRow, openness.closed) } }
    val largeRow = latestLargeRow
    val hasLargeItems by remember(rows, largeRow) { derivedStateOf { rows.itemsOf(largeRow) != null } }
    LaunchedEffect(largeRow, hasLargeItems) { if (hasLargeItems) keptRow = largeRow }
    val largeState = remember(visit, largeRow) { visit.wideRow(ServicePageTab.HOME, largeRow.orEmpty()) }

    val isRowMoving = { visit.isPlainRowMoving || topState.isScrollInProgress || largeState.isScrollInProgress }
    val titleOf = { itemKey: Any ->
        when {
            itemKey == STAGE_TOP -> titles?.getOrNull(topIndex)
            itemKey == largeRow && settings.firstRow == ShelfCards.WIDE_FIRST ->
                rows.itemsOf(largeRow)?.let { it[largeState.selected(it.size)].title }
            else -> null
        }
    }
    RequestRowsNear(scope, listState, rows.ids)
    RequestCardDetails(scope, listState, isRowMoving, titleOf)
    // The next one of the top too, so that its logo is there when it comes in.
    RequestTopDetails(scope) { listOfNotNull(titles?.getOrNull(topIndex + 1)) }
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
    val preview = remember(listState) { ServicePreview() }
    ChooseServicePreview(
        preview = preview,
        data = scope.data,
        listState = listState,
        allowed = { scope.mayPreview && settings.hasPreviews && saving?.pendingRemoval == null },
        isRowMoving = isRowMoving,
        titleOf = { itemKey -> if (inView.any { it == itemKey }) titleOf(itemKey) else null },
    )
    WatchScrolls("${service.title} home", listState, isRowMoving)
    val label: @Composable (MetaPreview) -> String? = { scope.data.labelOf(it) }

    Box(Modifier.fillMaxSize().background(style.pageMiddle)) {
        if (rows.areAllHidden) {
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
                            scope, style, settings.top, titles, topState, topHeight, preview.trailerOf(STAGE_TOP), label,
                            saving,
                        )
                    }
                }
                items(
                    items = rows.plan,
                    key = { it.id },
                    contentType = { if (it.id == largeRow) settings.firstRow else ShelfCards.WITH_TEXT },
                ) { row ->
                    val pageRow = rows.row(row.id) ?: return@items
                    ShelfRow(
                        scope = scope,
                        settings = settings,
                        pageRow = pageRow,
                        openness = openness,
                        cards = if (row.id == largeRow) settings.firstRow else ShelfCards.WITH_TEXT,
                        largeState = largeState,
                        trailer = preview.trailerOf(row.id),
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
            Box(Modifier.padding(start = extra)) { ServiceRowTitle(pageRow.title(scope.service), style) }
            when (cards) {
                ShelfCards.WIDE_FIRST -> Box(Modifier.padding(start = extra)) {
                    ServiceWideRow(
                        items = ready.items,
                        state = largeState,
                        screenWidth = scope.width - extra,
                        style = style,
                        calm = scope.calm,
                        data = scope.data,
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
                    val details = scope.data.detailsOf(item.title)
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
