package com.nuvio.app.features.servicepages

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.nuvio.app.core.ui.NuvioBackButton
import com.nuvio.app.core.ui.isVoiceOverRunning
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.watchprogress.CurrentDateProvider
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_nav_home
import nuvio.composeapp.generated.resources.media_movies
import nuvio.composeapp.generated.resources.media_tv
import nuvio.composeapp.generated.resources.service_row_my_list
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The arrangement of HBO Max, Paramount+, Peacock and Prime Video: large pictures, and rows that come to rest under an
 * upper half, which shows the selected title of that row. What differs between them is in [settings].
 */
@Composable
internal fun StagePage(scope: ServicePageScope, settings: StagePageSettings) {
    val style = settings.style
    val visit = scope.visit
    val tab = visit.tab.takeIf { it in settings.tabs } ?: ServicePageTab.HOME
    // Each tab finds its rows where they were left.
    val tabStates = rememberSaveableStateHolder()
    var wasTouched by rememberSaveable { mutableStateOf(false) }
    Box(
        Modifier
            .fillMaxSize()
            .background(style.pageMiddle)
            .then(
                // It stays after the first touch: the modifiers don't change while a finger is down.
                if (settings.changesByItself) {
                    Modifier.pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            if (!wasTouched) wasTouched = true
                        }
                    }
                } else {
                    Modifier
                },
            ),
    ) {
        tabStates.SaveableStateProvider(tab.name) {
            StageRows(scope, settings, tab, wasTouched)
        }
        StageBar(settings, scope.page.service.title, tab, onSelect = { visit.tab = it }, onBack = scope.onBack)
    }
}

/** The way back, and the name or the menu. The rows disappear under the upper half, so it needs no ground. */
@Composable
private fun StageBar(
    settings: StagePageSettings,
    name: String,
    selected: ServicePageTab,
    onSelect: (ServicePageTab) -> Unit,
    onBack: () -> Unit,
) {
    val style = settings.style
    Row(
        Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .height(STAGE_BAR_HEIGHT)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NuvioBackButton(
            onClick = onBack,
            containerColor = Color.Transparent,
            contentColor = style.text,
            buttonSize = 44.dp,
        )
        if (settings.tabs.size < 2) {
            Text(
                text = name,
                modifier = Modifier.semantics { heading() },
                style = serviceTextStyle(19, FontWeight.Bold).onPicture(),
                color = style.text,
                maxLines = 1,
            )
        } else {
            StageMenu(settings, selected, onSelect, Modifier.weight(1f))
        }
    }
}

@Composable
private fun StageMenu(
    settings: StagePageSettings,
    selected: ServicePageTab,
    onSelect: (ServicePageTab) -> Unit,
    modifier: Modifier,
) {
    val style = settings.style
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        settings.tabs.forEach { tab ->
            val isSelected = tab == selected
            Box(
                modifier = Modifier
                    .height(44.dp)
                    .selectable(selected = isSelected, role = Role.Tab, onClick = { onSelect(tab) }),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(tab.stageTitle),
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (isSelected) style.text.copy(alpha = 0.22f) else Color.Transparent)
                        .padding(horizontal = 13.dp, vertical = 7.dp),
                    style = serviceTextStyle(14, FontWeight.SemiBold).onPicture(),
                    color = style.text,
                    maxLines = 1,
                )
            }
        }
    }
}

private val ServicePageTab.stageTitle: StringResource
    get() = when (this) {
        ServicePageTab.HOME -> Res.string.compose_nav_home
        ServicePageTab.MOVIES -> Res.string.media_movies
        ServicePageTab.SHOWS -> Res.string.media_tv
        ServicePageTab.MY_LIST -> Res.string.service_row_my_list
    }

@Composable
private fun StageRows(scope: ServicePageScope, settings: StagePageSettings, tab: ServicePageTab, wasTouched: Boolean) {
    val style = settings.style
    val visit = scope.visit
    val service = scope.page.service
    val density = LocalDensity.current
    val rows = remember(scope.page, tab) { scope.page.rowsOf(tab.rows ?: ServiceTab.HOME) }
    val rowIds = remember(service, rows.map { it.row.id }) { rows.map { it.row.id } }
    val listState = rememberLazyListState()
    val rowStates = rowIds.associateWith { id -> key(id) { rememberLazyListState() } }

    val openness = rememberRowOpenness(service, rows, scope.calm)
    val chosen = remember(rows, openness.closed) { topTitlesOf(rows, openness.closed) }
    val titles: List<MetaPreview>? = visit.topTitlesOn(tab).toList().ifEmpty { chosen }
    LaunchedEffect(titles) {
        val kept = visit.topTitlesOn(tab)
        if (kept.isEmpty() && titles != null) kept.addAll(titles)
    }
    val hasTop = titles == null || titles.isNotEmpty()
    val topState = remember(visit, tab) { visit.wideRow(tab, STAGE_TOP) }
    val topIndex by remember(topState, titles?.size) { derivedStateOf { topState.selected(titles?.size ?: 0) } }

    val bottomInset = nuvioSafeBottomPadding()
    val sizes = stageSizes(scope.height, bottomInset, settings.rowHeight, style.topCardHeight, hasTop)
    val topPx = with(density) { sizes.top.roundToPx() }
    val upperPx = with(density) { sizes.upperHalf.roundToPx() }
    val rowPx = with(density) { settings.rowHeight.roundToPx() }
    val firstRestPx = (topPx - upperPx).toFloat()
    val rowGeometry = stageRowGeometry(scope, settings)

    val upperAlpha = {
        val scrolled = if (listState.firstVisibleItemIndex > 0) firstRestPx else listState.firstVisibleItemScrollOffset.toFloat()
        upperHalfAlpha(scrolled, firstRestPx)
    }
    val previewPlace by remember(listState, firstRestPx, hasTop) {
        derivedStateOf { stagePreviewPlace(upperAlpha(), hasTop) }
    }
    // It takes the touches while it is there. A swipe that began on it keeps going when it leads back to the top.
    var takesTouches by remember { mutableStateOf(false) }
    LaunchedEffect(listState, firstRestPx) {
        snapshotFlow { (upperAlpha() > 0f) to listState.isScrollInProgress }.collect { (isThere, isMoving) ->
            if (isThere) takesTouches = true else if (!isMoving) takesTouches = false
        }
    }
    val resting = remember(listState, upperPx) {
        derivedStateOf {
            rowAtRest(
                rows = listState.layoutInfo.visibleItemsInfo.filter { it.key != STAGE_TOP }
                    .map { PreviewCandidate(it.key as String, it.offset, it.size) },
                upperHalf = upperPx,
            )
        }
    }
    val selected = remember(resting, rows, rowGeometry) {
        derivedStateOf {
            val rowId = resting.value ?: return@derivedStateOf null
            val state = rows.firstOrNull { it.row.id == rowId }?.state as? ServiceRowState.Ready
            val listOfRow = rowStates[rowId]
            if (state == null || listOfRow == null) return@derivedStateOf null
            val geometry = rowGeometry.copy(cards = state.items.size)
            StageSelected(rowId, state.items[geometry.selected(listOfRow.scrolledIn(geometry))])
        }
    }

    // Both ask only for the title that stands: that of the top, or the one in the upper half.
    val isRowMoving = { visit.isPlainRowMoving || topState.isScrollInProgress }
    val titleOf = { itemKey: Any ->
        when (previewPlace) {
            StagePreviewPlace.TOP -> titles?.getOrNull(topIndex).takeIf { itemKey == STAGE_TOP }
            StagePreviewPlace.UPPER_HALF -> selected.value?.takeIf { it.rowId == itemKey }?.item?.title
            null -> null
        }
    }
    RequestRowsNear(service, listState, rowIds, scope.opening)
    RequestCardDetails(listState, scope.opening, isRowMoving, titleOf)
    // The next one of the top too, so that its logo is there when it comes in.
    LaunchedEffect(titles, topIndex, scope.opening, previewPlace) {
        if (previewPlace != StagePreviewPlace.TOP) return@LaunchedEffect
        delay(TOP_STILL_MILLIS)
        titles?.getOrNull(topIndex + 1)?.let(ServiceCardRepository::request)
    }
    val preview = rememberServicePreview(listState, scope.mayPreview, scope.details, isRowMoving, titleOf)
    val topTrailer = preview.of(STAGE_TOP)

    val isInFront = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.RESUMED)
    TopChanges(
        mayChange = { hasVoiceOver ->
            mayTopChange(
                changesByItself = settings.changesByItself,
                titles = titles?.size ?: 0,
                calm = scope.calm,
                wasTouched = wasTouched,
                mayPreview = scope.mayPreview,
                isInFront = isInFront,
                isTopInView = previewPlace == StagePreviewPlace.TOP,
                hasTrailer = topTrailer?.source != null,
                hasVoiceOver = hasVoiceOver,
            )
        },
        state = topState,
        count = titles?.size ?: 0,
        widthPx = with(density) { scope.width.toPx() },
    )

    val ranks = remember(scope.page) { scope.page.topTenRanks() }
    val today = CurrentDateProvider.todayIsoDate()
    val label: @Composable (MetaPreview) -> String? = { serviceLabelText(it, serviceLabels(it, ranks, today)) }

    if (rows.all { it.state == ServiceRowState.Hidden }) {
        ServiceNothingToShow(style, scope.onRetry)
        return
    }
    // As drawn at this moment, also while a row opens or closes.
    val stops = {
        val heights = listOf(topPx) + rows.map { drawnRowHeight(rowPx, openness.part(it.row.id)) }
        val seen = listState.layoutInfo.visibleItemsInfo.filter { it.size > 0 }.minByOrNull { abs(it.offset - upperPx) }
        if (seen == null || seen.index > heights.lastIndex) {
            emptyList<Float>()
        } else {
            stageStops(heights, seen.index, seen.offset, upperPx)
        }
    }
    val latestStops by rememberUpdatedState(stops)
    val swipePx = with(density) { SWIPE_PER_SECOND.toPx() }
    val fling = remember(listState, scope.calm, swipePx) {
        RestingFling(restAnimation(scope.calm)) { velocity, travel ->
            nextStop(latestStops(), travel, abs(velocity) > swipePx)
        }
    }
    // A row that opens or closes moves the others until it is done.
    KeepAtRest(listState, scope.calm) {
        if (openness.isMoving) 0f else nextStop(stops(), travel = 0f, isSwipe = false)
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        // The last row can come up to the upper half as well.
        contentPadding = PaddingValues(
            bottom = maxOf(scope.height - sizes.upperHalf - settings.rowHeight, nuvioSafeBottomPadding(16.dp)),
        ),
        flingBehavior = fling,
    ) {
        item(key = STAGE_TOP, contentType = STAGE_TOP) {
            when {
                titles == null -> Box(
                    Modifier.fillMaxWidth().height(sizes.top)
                        .background(Brush.verticalGradient(0f to style.card, 1f to style.pageMiddle)),
                )
                // Only Continue watching has something: the upper half is there from the start.
                titles.isEmpty() -> Spacer(Modifier.height(sizes.top))
                else -> StageTop(scope, style, settings.top, titles, topState, sizes.top, topTrailer, label)
            }
        }
        items(rows, key = { it.row.id }, contentType = { "row" }) { pageRow ->
            StageRow(
                scope = scope,
                settings = settings,
                pageRow = pageRow,
                openness = openness,
                listState = rowStates.getValue(pageRow.row.id),
                geometry = rowGeometry,
                resting = resting,
                selected = selected,
                label = label,
            )
        }
    }
    StageUpperHalf(
        settings = settings,
        selected = { selected.value },
        details = scope.details,
        trailer = resting.value?.let { preview.of(it) },
        height = sizes.upperHalf,
        calm = scope.calm,
        alpha = upperAlpha,
        label = label,
        modifier = if (takesTouches) {
            // It keeps touches from the cards below it, and a swipe on it moves the page.
            Modifier.scrollable(listState, Orientation.Vertical, reverseDirection = true, flingBehavior = fling)
        } else {
            Modifier.clearAndSetSemantics { }
        },
    )
}

/**
 * Goes on to the next title by itself, and from the last to the first. VoiceOver can be turned on at any time and
 * announces itself to no state, so it is asked for before each change.
 */
@Composable
private fun TopChanges(mayChange: (hasVoiceOver: Boolean) -> Boolean, state: WideRowState, count: Int, widthPx: Float) {
    val latestMayChange by rememberUpdatedState(mayChange)
    val coroutines = rememberCoroutineScope()
    LaunchedEffect(state, count, widthPx) {
        snapshotFlow { latestMayChange(false) }.collectLatest { may ->
            while (may) {
                delay(CHANGE_AFTER_MILLIS)
                if (!latestMayChange(isVoiceOverRunning())) continue
                // Outside of this coroutine: a touch elsewhere must not leave the picture halfway.
                coroutines.launch {
                    val next = (state.selected(count) + 1) % count
                    untilTouched { state.scrollable.animateScrollBy((next - state.position) * widthPx, restAnimation(false)) }
                    state.rest()
                }.join()
            }
        }
    }
}

private const val TOP_STILL_MILLIS = 250L
private const val CHANGE_AFTER_MILLIS = 4_000L

/** Slower than this the page goes back to the nearest place. */
private val SWIPE_PER_SECOND = 250.dp
