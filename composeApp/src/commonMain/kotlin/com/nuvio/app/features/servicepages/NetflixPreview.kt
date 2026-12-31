package com.nuvio.app.features.servicepages

import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.WatchTrailer
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.trailer.AutoTrailer
import com.nuvio.app.features.trailer.AutoTrailers
import com.nuvio.app.features.trailer.TrailerRequest
import com.nuvio.app.features.trailer.TrailerTitle
import com.nuvio.app.features.trailer.rememberAutoTrailer
import com.nuvio.app.features.trailer.rememberMayPlayTrailer
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first

/** Where the pictures are in their items and what covers the list's bottom, in px. */
private data class PictureInsets(
    val topItem: String,
    val top: Int,
    val wide: Int,
    val wideHeight: Int,
    val covered: Int,
) {
    fun placeOf(item: LazyListItemInfo): PicturePlace? =
        if (item.key == topItem) {
            // Its height from the layout itself: when the phone is turned, the page knows the new one a frame before the list.
            (item.size - 2 * top).takeIf { it > 0 }?.let { picturePlace(item.offset, item.size, top, height = it) }
        } else {
            picturePlace(item.offset, item.size, wide, wideHeight)
        }

    fun freeSpace(layout: LazyListLayoutInfo) = FreeSpace(
        top = layout.viewportStartOffset + layout.beforeContentPadding,
        bottom = layout.viewportEndOffset - covered,
    )
}

/** The trailer of [choice] as the page was composed last. */
private data class ChosenTrailer(val choice: PictureChoice?, val trailer: AutoTrailer, val details: CardDetailsStep) {
    fun progress(preview: ServicePreview): TrailerProgress {
        val isOnPage = choice != null && preview.of(choice.key.item) === trailer
        return TrailerProgress(choice, trailerStep(trailer, isOnPage, details))
    }
}

private sealed interface PageMotion {
    /** The list or a row with a wide card. */
    data object Moves : PageMotion

    /** Only a row that plays nothing. */
    data object Waits : PageMotion
    data class Rests(val page: PicturePage, val progress: TrailerProgress) : PageMotion
}

/**
 * Netflix's own [ChooseServicePreview]: [PictureTurn] says whose turn it is, by where the pictures are. [topItem] is the
 * item of the large card, which is as high as its picture and its margins; the other items with a title are [wideRows].
 */
@Composable
internal fun ChooseNetflixPreview(
    preview: ServicePreview,
    data: ServicePageData,
    listState: LazyListState,
    topItem: String,
    wideRows: Map<String, WideRowState>,
    allowed: () -> Boolean,
    isRowMoving: () -> Boolean,
    titleOf: (itemKey: Any) -> MetaPreview?,
) {
    val latestData by rememberUpdatedState(data)
    val latestWideRows by rememberUpdatedState(wideRows)
    val latestAllowed by rememberUpdatedState(allowed)
    val latestIsRowMoving by rememberUpdatedState(isRowMoving)
    val latestTitleOf by rememberUpdatedState(titleOf)
    val covered = nuvioSafeBottomPadding()
    val insets by rememberUpdatedState(
        with(LocalDensity.current) {
            PictureInsets(
                topItem = topItem,
                top = CARD_MARGIN.roundToPx(),
                wide = SERVICE_ROW_TITLE_HEIGHT.roundToPx() + CARD_MARGIN.roundToPx(),
                wideHeight = WIDE_ROW_CARD_HEIGHT.dp.roundToPx(),
                covered = covered.roundToPx(),
            )
        },
    )
    val turn = remember(listState) { PictureTurn() }
    val choice = turn.choice

    fun titleAt(key: PictureKey): MetaPreview? = latestTitleOf(key.item)?.takeIf { it.stableKey() == key.title }

    fun page(): PicturePage {
        val layout = listState.layoutInfo
        val items = layout.visibleItemsInfo
        return PicturePage(
            pictures = items.mapNotNull { item ->
                val title = latestTitleOf(item.key) ?: return@mapNotNull null
                val place = insets.placeOf(item) ?: return@mapNotNull null
                val hasTrailer = title.serviceTitleKey()?.let { latestData.details[it] }?.trailer != null
                PagePicture(PictureKey(item.key.toString(), title.stableKey()), place, hasTrailer)
            },
            space = insets.freeSpace(layout),
            topItem = insets.topItem,
            top = topEnd(
                first = items.firstOrNull()?.takeIf { it.index == 0 }?.asCandidate(),
                padding = layout.beforeContentPadding,
                viewportStart = layout.viewportStartOffset,
            ),
            bottom = bottomEnd(
                last = items.lastOrNull()?.takeIf { it.index == layout.totalItemsCount - 1 }?.asCandidate(),
                padding = layout.afterContentPadding,
                viewportEnd = layout.viewportEndOffset,
            ),
        )
    }

    fun isPlaced(itemKey: String, inSpace: FreeSpace.(PicturePlace) -> Boolean): Boolean {
        val layout = listState.layoutInfo
        val place = layout.visibleItemsInfo.firstOrNull { it.key == itemKey }?.let { insets.placeOf(it) }
        return place != null && insets.freeSpace(layout).inSpace(place)
    }

    val service by remember(data) { derivedStateOf { data.page.service } }
    // Null when another title has come into its place.
    val title by remember(turn, choice) { derivedStateOf { choice?.let { titleAt(it.key) } } }
    val shown = title
    val details = shown?.let { data.detailsOf(it) }
    val failed by ServiceCardRepository.failed.collectAsState()
    val request = when {
        shown == null || details == null -> null
        // Its first trailer or nothing: no search.
        choice?.isNext == true -> TrailerRequest(details.trailers.take(1))
        else -> TrailerRequest(details.trailers, TrailerTitle(shown.name, details.originalName, details.year, service.title))
    }
    // The page's own part of whether it may play. Not from the layout: this is asked together with the VPN.
    val isOnPage = { choice != null && preview.of(choice.key.item) != null }
    val trailer = rememberAutoTrailer(
        key = "service:${choice?.key}",
        page = service.title,
        request = request,
        // Of this turn alone, so what comes late from another one changes nothing here.
        played = remember(turn, choice) { mutableStateOf(choice?.isOver == true) },
        // The page has been still for long enough when the turn passes on.
        stillMs = if (choice?.isNext == true) 0L else TRAILER_STILL_MILLIS,
        onScreen = isOnPage,
    )
    val mayShow by remember(turn, choice, trailer) {
        derivedStateOf {
            choice != null && title != null && latestAllowed() &&
                // Without a movement it can leave the screen too: the phone is turned, or a row opens above it.
                mayBeOnPage(
                    isShowing = trailer.showing,
                    isMoving = { listState.isScrollInProgress || latestIsRowMoving() },
                    isOwnRowMoving = { latestWideRows[choice.key.item]?.isScrollInProgress == true },
                    isVisible = { isPlaced(choice.key.item) { shows(it) } },
                    keepsPlaying = { isPlaced(choice.key.item) { keepsPlaying(it, choice.startShare) } },
                )
        }
    }
    // Not in an effect: that would show and end every trailer a frame later.
    preview.set(choice?.key?.item.takeIf { mayShow }, trailer)

    // Of a title that has been replaced nothing more is said: another one is chosen.
    val detailsStep = if (shown == null) {
        CardDetailsStep.COMING
    } else {
        cardDetailsStep(shown.serviceTitleKey(), hasDetails = details != null, failed)
    }
    val chosen by rememberUpdatedState(ChosenTrailer(choice, trailer, detailsStep))
    // The turn changes only here and below, never while composing: what is composed depends on it.
    LaunchedEffect(turn) {
        snapshotFlow<PageMotion> {
            when {
                listState.isScrollInProgress || latestWideRows.values.any { it.isScrollInProgress } -> PageMotion.Moves
                latestIsRowMoving() -> PageMotion.Waits
                else -> PageMotion.Rests(page(), chosen.progress(preview))
            }
        }.collect { motion ->
            when (motion) {
                PageMotion.Moves -> turn.moved()
                PageMotion.Waits -> Unit
                is PageMotion.Rests -> turn.rests(motion.page, motion.progress)
            }
        }
    }
    if (AutoTrailers.available) {
        val mayPlay by rememberUpdatedState(rememberMayPlayTrailer(isOnPage))
        LaunchedEffect(turn, trailer) {
            if (choice == null || choice.isNext || choice.isOver) return@LaunchedEffect
            snapshotFlow { mayPlay() && !trailer.over }.collectLatest { isWaiting ->
                if (!isWaiting) return@collectLatest
                passOnWhenSlow(awaitAddress = { snapshotFlow { trailer.source != null }.first { it } }) {
                    // The VPN is no state, so what was collected above may be out of date.
                    !listState.isScrollInProgress && !latestIsRowMoving() && mayPlay() &&
                        turn.passOn(choice, page(), chosen.progress(preview)) { next ->
                            titleAt(next)?.serviceTitleKey()?.let { latestData.details[it] }?.trailer
                                ?.let { AutoTrailers.isKnown(it) } == true
                        }
                }
            }
        }
    }
    LookUpTrailersAhead(data, listState, allowed, isRowMoving, titleOf, chosen = { turn.choice?.key?.item })
    WatchTrailer { trailer.source != null }
}

/** Above and below every card that plays. */
private val CARD_MARGIN = 4.dp
