package com.nuvio.app.features.servicepages

import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.structuralEqualityPolicy
import com.nuvio.app.core.build.AppFeaturePolicy
import com.nuvio.app.core.ui.WatchTrailer
import com.nuvio.app.features.details.youtubePlaybackUrl
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.trailer.AutoTrailer
import com.nuvio.app.features.trailer.AutoTrailers
import com.nuvio.app.features.trailer.TrailerRequest
import com.nuvio.app.features.trailer.TrailerTitle
import com.nuvio.app.features.trailer.rememberAutoTrailer
import com.nuvio.app.features.trailer.rememberMayPlayTrailer
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

internal enum class ServicePageTab(val rows: ServiceTab?) {
    HOME(ServiceTab.HOME),
    SHOWS(ServiceTab.SHOWS),
    MOVIES(ServiceTab.MOVIES),
    MY_LIST(null),
}

/** What a page remembers from its opening until it is left, also while another page lies over it. */
@Stable
internal class ServicePageVisit(tab: ServicePageTab = ServicePageTab.HOME) {
    var tab by mutableStateOf(tab)

    /** The top card of each tab stays the same during the visit. */
    val topCards = mutableStateMapOf<ServicePageTab, MetaPreview>()

    /** The titles of a top that shows several, empty until they are chosen. They stay the same during the visit. */
    val topTitles: MutableList<MetaPreview> get() = topTitlesOn(ServicePageTab.HOME)

    /** The same for a page with several tabs, each of which has its own. */
    private val tabTitles = ServicePageTab.entries.associateWith { mutableStateListOf<MetaPreview>() }

    fun topTitlesOn(tab: ServicePageTab): MutableList<MetaPreview> = tabTitles.getValue(tab)

    /** For another profile or language: the tops are chosen anew. */
    fun forgetTops() {
        topCards.clear()
        tabTitles.values.forEach { it.clear() }
    }

    private val wideRows = mutableMapOf<String, WideRowState>()
    private val movingRows = mutableStateListOf<String>()

    fun wideRow(tab: ServicePageTab, rowId: String): WideRowState =
        wideRows.getOrPut("${tab.name}:$rowId") { WideRowState() }

    /** For the plain rows; a [WideRowState] tells by itself. */
    fun setMoving(rowId: String, moving: Boolean) {
        movingRows.remove(rowId)
        if (moving) movingRows.add(rowId)
    }

    val isPlainRowMoving: Boolean get() = movingRows.isNotEmpty()

    companion object {
        /** One flat list of texts: the tab, how many rows and top titles of each tab, the rows' keys and cards, the titles, the top cards. */
        val Saver: Saver<ServicePageVisit, Any> = listSaver<ServicePageVisit, String>(
            save = { visit ->
                listOf(visit.tab.name, visit.wideRows.size.toString()) +
                    ServicePageTab.entries.map { visit.topTitlesOn(it).size.toString() } +
                    visit.wideRows.flatMap { (key, row) -> listOf(key, row.position.roundToInt().toString()) } +
                    ServicePageTab.entries.flatMap { tab -> visit.topTitlesOn(tab).flatMap { it.saved() } } +
                    visit.topCards.flatMap { (tab, title) -> listOf(tab.name) + title.saved() }
            },
            restore = { saved ->
                val rowsStart = 2 + ServicePageTab.entries.size
                val rowsEnd = rowsStart + 2 * saved[1].toInt()
                val titleTabs = ServicePageTab.entries.flatMapIndexed { i, tab -> List(saved[2 + i].toInt()) { tab } }
                val titlesEnd = rowsEnd + SAVED_TITLE_SIZE * titleTabs.size
                ServicePageVisit(ServicePageTab.valueOf(saved[0])).apply {
                    saved.subList(rowsStart, rowsEnd).chunked(2)
                        .forEach { (key, card) -> wideRows[key] = WideRowState(card.toInt()) }
                    saved.subList(rowsEnd, titlesEnd).chunked(SAVED_TITLE_SIZE)
                        .forEachIndexed { i, title -> topTitlesOn(titleTabs[i]).add(savedTitle(title)) }
                    saved.drop(titlesEnd).chunked(1 + SAVED_TITLE_SIZE)
                        .forEach { topCards[ServicePageTab.valueOf(it[0])] = savedTitle(it.drop(1)) }
                }
            },
        )
    }
}

/** What a card and the opening of the title page show; the rest is loaded again. [SAVED_TITLE_SIZE] texts. */
internal fun MetaPreview.saved(): List<String> =
    listOf(id, type, name, poster, banner, logo, description, releaseInfo, rawReleaseDate).map { it.orEmpty() }

internal fun savedTitle(saved: List<String>): MetaPreview = MetaPreview(
    id = saved[0],
    type = saved[1],
    name = saved[2],
    poster = saved[3].ifEmpty { null },
    banner = saved[4].ifEmpty { null },
    logo = saved[5].ifEmpty { null },
    description = saved[6].ifEmpty { null },
    releaseInfo = saved[7].ifEmpty { null },
    rawReleaseDate = saved[8].ifEmpty { null },
)

internal const val SAVED_TITLE_SIZE = 9

/**
 * Asks for the rows on the screen and the next [ahead] ones. [rowIds] are in the list's order, their items have the ids
 * as keys. The scope's opening changes with every [ServicePageRepository.open], after which a row may have to be asked for
 * again.
 */
@Composable
internal fun RequestRowsNear(
    scope: ServicePageScope,
    listState: LazyListState,
    rowIds: List<String>,
    ahead: Int = 2,
) {
    val service = scope.service
    LaunchedEffect(service, listState, rowIds, scope.opening) {
        snapshotFlow {
            val keys = listState.layoutInfo.visibleItemsInfo.map { it.key }
            val shown = rowIds.indices.filter { rowIds[it] in keys }
            val from = shown.minOrNull() ?: 0
            rowIds.subList(from, ((shown.maxOrNull() ?: 0) + ahead + 1).coerceIn(from, rowIds.size)).toList()
        }.collect { near -> near.forEach { ServicePageRepository.request(service, it) } }
    }
}

/**
 * Asks for the details of the titles that stand still on the screen: [titleOf] is the title an item of the list shows
 * large, or null. Nothing is asked for while anything moves.
 */
@Composable
internal fun RequestCardDetails(
    scope: ServicePageScope,
    listState: LazyListState,
    isRowMoving: () -> Boolean,
    titleOf: (itemKey: Any) -> MetaPreview?,
) {
    val latestIsRowMoving by rememberUpdatedState(isRowMoving)
    val latestTitleOf by rememberUpdatedState(titleOf)
    LaunchedEffect(listState, scope.opening) {
        snapshotFlow {
            if (listState.isScrollInProgress || latestIsRowMoving()) {
                emptyList()
            } else {
                listState.layoutInfo.visibleItemsInfo.mapNotNull { latestTitleOf(it.key) }
            }
        }.collectLatest { titles ->
            if (titles.isEmpty()) return@collectLatest
            delay(CARD_STILL_MILLIS)
            titles.forEach(ServiceCardRepository::request)
        }
    }
}

/**
 * Asks for the details of the [wanted] titles of a top a moment after they have changed, and again after every opening.
 * [wanted] may read state: only this is composed anew by it, not the page.
 */
@Composable
internal fun RequestTopDetails(scope: ServicePageScope, wanted: () -> List<MetaPreview>) {
    val latestWanted by rememberUpdatedState(wanted)
    val titles by remember { derivedStateOf(structuralEqualityPolicy()) { latestWanted() } }
    val now = titles
    LaunchedEffect(now, scope.opening) {
        if (now.isEmpty()) return@LaunchedEffect
        delay(TOP_STILL_MILLIS)
        now.forEach(ServiceCardRepository::request)
    }
}

/**
 * The one preview of a page: the item of the list it belongs to, null when there is none now, and its trailer.
 * [ChooseServicePreview] fills it, on Netflix's page [ChooseNetflixPreview].
 */
@Stable
internal class ServicePreview {
    private var itemKey by mutableStateOf<Any?>(null)
    private var trailer by mutableStateOf<AutoTrailer?>(null)

    fun set(itemKey: Any?, trailer: AutoTrailer?) {
        this.itemKey = itemKey
        this.trailer = trailer
    }

    /** For effects and derived states; what draws it takes [trailerOf]. */
    fun of(itemKey: Any): AutoTrailer? = trailer.takeIf { this.itemKey == itemKey }

    /** Call it in the item that shows it: only that is drawn anew when its trailer comes or goes. */
    @Composable
    fun trailerOf(itemKey: Any): AutoTrailer? {
        val own by remember(this, itemKey) { derivedStateOf { of(itemKey) } }
        return own
    }
}

/** Remembers whether the title chosen last has had its trailer, until another one is chosen. */
private class LastPreview {
    var key: String? = null
    var played: MutableState<Boolean> = mutableStateOf(false)
}

/**
 * Chooses the item that may play a trailer, see [previewKey], and plays it. None while anything moves or [allowed] is
 * false. The trailer itself comes with the card's details. It draws nothing and gives nothing back, so that the start and
 * the end of a scroll compose only this anew. Call it before everything that shows [preview].
 */
@Composable
internal fun ChooseServicePreview(
    preview: ServicePreview,
    data: ServicePageData,
    listState: LazyListState,
    allowed: () -> Boolean,
    isRowMoving: () -> Boolean,
    titleOf: (itemKey: Any) -> MetaPreview?,
) {
    val latestAllowed by rememberUpdatedState(allowed)
    val latestIsRowMoving by rememberUpdatedState(isRowMoving)
    val latestTitleOf by rememberUpdatedState(titleOf)
    val chosen by remember(listState) {
        derivedStateOf {
            if (!latestAllowed() || listState.isScrollInProgress || latestIsRowMoving()) return@derivedStateOf null
            val layout = listState.layoutInfo
            previewKey(
                candidates = layout.visibleItemsInfo.filter { it.size > 0 && latestTitleOf(it.key) != null }
                    .map { it.asCandidate() },
                viewportStart = layout.viewportStartOffset,
                viewportEnd = layout.viewportEndOffset,
                isScrolling = false,
                top = topEnd(
                    first = layout.visibleItemsInfo.firstOrNull()?.takeIf { it.index == 0 }?.asCandidate(),
                    padding = layout.beforeContentPadding,
                    viewportStart = layout.viewportStartOffset,
                ),
                bottom = bottomEnd(
                    last = layout.visibleItemsInfo.lastOrNull()?.takeIf { it.index == layout.totalItemsCount - 1 }?.asCandidate(),
                    padding = layout.afterContentPadding,
                    viewportEnd = layout.viewportEndOffset,
                ),
            )
        }
    }
    val service by remember(data) { derivedStateOf { data.page.service } }
    val itemKey = chosen
    val title = itemKey?.let(titleOf)
    val key = title?.let { "$itemKey:${it.stableKey()}" }
    val last = remember { LastPreview() }
    val played = remember(key) {
        if (key != null && key != last.key) {
            last.key = key
            last.played = mutableStateOf(false)
        }
        last.played
    }
    val trailer = rememberAutoTrailer(
        key = "service:$key",
        page = service.title,
        request = title?.let { shown ->
            data.detailsOf(shown)?.let { TrailerRequest(it.trailers, TrailerTitle(shown.name, it.originalName, it.year, service.title)) }
        },
        played = played,
        stillMs = TRAILER_STILL_MILLIS,
        onScreen = { itemKey != null && chosen == itemKey },
    )
    LookUpTrailersAhead(data, listState, allowed, isRowMoving, titleOf, chosen = { chosen })
    // Not in an effect: that would show and end every trailer a frame later.
    preview.set(itemKey.takeIf { title != null }, trailer)
    WatchTrailer { trailer.source != null }
}

/**
 * While the page stands still, looks up where the trailers of the titles on the screen are, the [chosen] item's first, so
 * that one starts sooner when its turn comes. Under the conditions of playing, and nothing begins while something moves.
 */
@Composable
internal fun LookUpTrailersAhead(
    data: ServicePageData,
    listState: LazyListState,
    allowed: () -> Boolean,
    isRowMoving: () -> Boolean,
    titleOf: (itemKey: Any) -> MetaPreview?,
    chosen: () -> String?,
) {
    if (!AutoTrailers.available || !AppFeaturePolicy.youTubeTrailerPlaybackEnabled) return
    val mayPlay by rememberUpdatedState(rememberMayPlayTrailer(allowed))
    val latestIsRowMoving by rememberUpdatedState(isRowMoving)
    val latestTitleOf by rememberUpdatedState(titleOf)
    val latestChosen by rememberUpdatedState(chosen)
    LaunchedEffect(data, listState) {
        fun isStill() = !listState.isScrollInProgress && !latestIsRowMoving()
        fun videoUrls(): List<String> {
            val items = listOfNotNull(latestChosen()) + listState.layoutInfo.visibleItemsInfo.filter { it.size > 0 }.map { it.key }
            return items.distinct().mapNotNull { itemKey ->
                val trailer = latestTitleOf(itemKey)?.serviceTitleKey()?.let { data.details[it] }?.trailer
                trailer?.takeIf { it.url.isNullOrBlank() }?.youtubePlaybackUrl()
            }.distinct()
        }
        snapshotFlow { mayPlay() }.collectLatest { may ->
            if (!may) return@collectLatest
            // What is under way ends with this scope: not by a scroll, but with the page or when playing isn't allowed.
            coroutineScope {
                snapshotFlow { isStill() }.collectLatest { still ->
                    if (!still) return@collectLatest
                    delay(CARD_STILL_MILLIS)
                    snapshotFlow { videoUrls() }.collectLatest { videoUrls ->
                        AutoTrailers.addresses.lookAhead(videoUrls, running = this@coroutineScope) { mayPlay() && isStill() }
                    }
                }
            }
        }
    }
}

internal fun LazyListItemInfo.asCandidate() = PreviewCandidate(key.toString(), offset, size)

private const val CARD_STILL_MILLIS = 250L
private const val TOP_STILL_MILLIS = 250L

/** Home and the title page wait longer: there the user hasn't just come to rest on a card. */
internal const val TRAILER_STILL_MILLIS = 300L
