package com.nuvio.app.features.servicepages

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.nuvio.app.core.ui.prefersReducedMotion
import com.nuvio.app.features.details.DetailTop
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.watchprogress.CurrentDateProvider
import com.nuvio.app.navigation.DetailRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

/** What a service's own arrangement gets from [ServicePageScreen]. It stays the same one as long as the page is there. */
@Stable
internal class ServicePageScope(
    val service: StreamingService,
    val data: ServicePageData,
    val visit: ServicePageVisit,
    openingState: State<Int>,
    private val mayPreviewNow: () -> Boolean,
    /** Reduce Motion is on. */
    val calm: Boolean,
    widthState: State<Dp>,
    heightState: State<Dp>,
    val onOpen: (MetaPreview) -> Unit,
    /** Opens the title and presses its Play once it has loaded. */
    val onPlay: (MetaPreview) -> Unit,
    /** Opens a title from its card in the row, for a service whose title page grows out of the card. */
    val onOpenFrom: (rowId: String, itemKey: String, title: MetaPreview, play: Boolean) -> Unit,
    /** Where such a service tells where its cards are. */
    val places: ServiceCardPlaces,
    val onLongClick: (MetaPreview) -> Unit,
    /** Opens the app's search with a name, for a card without a title. */
    val onSearch: (name: String) -> Unit,
    /** Asks once more for what has failed. */
    val onRetry: () -> Unit,
    val onBack: () -> Unit,
) {
    /** Changes with every opening of the page's data, see [RequestRowsNear]. */
    val opening: Int by openingState

    /** False while something lies over the page. */
    val mayPreview: Boolean get() = mayPreviewNow()
    val width: Dp by widthState
    val height: Dp by heightState
}

/**
 * The page of [service] with the title page over it. Everything a service arranges itself is in its own file; here is
 * only what is the same for all: the data, what the visit remembers, and the title layer. [covered]: a menu or a dialog
 * of the app lies over the page.
 */
@Composable
internal fun ServicePageScreen(
    service: StreamingService,
    covered: Boolean,
    onBack: () -> Unit,
    onLongClick: (MetaPreview) -> Unit,
    onSearch: (name: String) -> Unit,
    titlePage: @Composable (route: DetailRoute, onBack: () -> Unit, top: DetailTop) -> Unit,
) {
    val calm = remember { prefersReducedMotion() }
    val visit = rememberSaveable(service, saver = ServicePageVisit.Saver) { ServicePageVisit() }
    val layer = rememberSaveable(service, saver = ServiceTitleLayerState.Saver) { ServiceTitleLayerState() }
    val places = remember(service) { ServiceCardPlaces() }
    var pages by remember(service) { mutableStateOf(ServicePageRepository.open(service)) }
    val opening = remember(service) { mutableIntStateOf(0) }
    val today = remember { mutableStateOf(CurrentDateProvider.todayIsoDate()) }
    var retries by remember { mutableIntStateOf(0) }
    var answeredRetries by remember { mutableIntStateOf(0) }
    var owner by remember { mutableStateOf(pageOwner()) }
    val resumed = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.RESUMED)
    val cleared by ServicePageRepository.cleared.collectAsState()

    // Back from another page or from a title: new progress and saved titles, and what has failed is asked for again.
    // After another profile or language the rows belong to a new page, which only a new opening gives. Under an open title
    // nothing is renewed: that waits until it has closed.
    LaunchedEffect(service, resumed, layer.isOpen, cleared, retries) {
        if (!resumed || layer.isOpen) return@LaunchedEffect
        pages = ServicePageRepository.open(service, isRetry = retries != answeredRetries)
        answeredRetries = retries
        today.value = CurrentDateProvider.todayIsoDate()
        opening.intValue++
        val now = pageOwner()
        if (now != owner) {
            owner = now
            visit.forgetTops()
        }
    }
    // History, library and Home's saved next episodes can arrive while the page is in front.
    LaunchedEffect(service, resumed, layer.isOpen) {
        if (!resumed || layer.isOpen) return@LaunchedEffect
        ServicePageRepository.historyChanges.collectLatest {
            delay(HISTORY_STILL_MILLIS)
            withContext(Dispatchers.Default) { ServicePageRepository.renewHistory(service) }
        }
    }
    val page = pages.collectAsState()
    val details = ServiceCardRepository.details.collectAsState()
    val data = remember(page, details, today) { ServicePageData(page, details, today) }
    val latestCovered by rememberUpdatedState(covered)
    val latestOnLongClick by rememberUpdatedState(onLongClick)
    val latestOnSearch by rememberUpdatedState(onSearch)
    val latestOnBack by rememberUpdatedState(onBack)

    Box(Modifier.fillMaxSize()) {
        BoxWithConstraints(
            // VoiceOver must not find the cards under an open title.
            Modifier.fillMaxSize().then(if (layer.isOpen) Modifier.clearAndSetSemantics { } else Modifier),
        ) {
            val width = rememberUpdatedState(maxWidth)
            val height = rememberUpdatedState(maxHeight)
            val scope = remember(service, data, visit, layer, places, opening, width, height) {
                ServicePageScope(
                    service = service,
                    data = data,
                    visit = visit,
                    openingState = opening,
                    mayPreviewNow = { !latestCovered && !layer.isOpen },
                    calm = calm,
                    widthState = width,
                    heightState = height,
                    onOpen = { layer.open(it, play = false) },
                    onPlay = { layer.open(it, play = true) },
                    onOpenFrom = { rowId, itemKey, title, play -> layer.open(title, play, rowId, itemKey) },
                    places = places,
                    onLongClick = { latestOnLongClick(it) },
                    onSearch = { latestOnSearch(it) },
                    onRetry = { retries++ },
                    onBack = { latestOnBack() },
                )
            }
            when (service) {
                StreamingService.NETFLIX -> NetflixPage(scope)
                StreamingService.APPLE_TV -> AppleTvPage(scope)
                else -> {
                    service.stageSettings?.let { StagePage(scope, it) }
                    service.shelfSettings?.let { ShelfPage(scope, it) }
                }
            }
        }
        when (service) {
            StreamingService.NETFLIX -> ServiceTitleLayer(
                state = layer,
                style = NetflixStyle,
                calm = calm,
                top = { title, state, playIsPending ->
                    NetflixTitleTop(title, data.detailsOf(title), state, playIsPending)
                },
                titlePage = titlePage,
            )
            StreamingService.APPLE_TV -> AppleTvTitleLayer(
                state = layer,
                data = data,
                places = places,
                calm = calm,
                titlePage = titlePage,
            )
            else -> {
                service.stageSettings?.let {
                    StageTitleLayer(layer, it.style, it.title, data, calm, titlePage, rowHeight = it.rowHeight)
                }
                service.shelfSettings?.let { StageTitleLayer(layer, it.style, it.title, data, calm, titlePage) }
            }
        }
    }
}

/** What arrives together is taken in once. */
private const val HISTORY_STILL_MILLIS = 1_000L

private fun pageOwner(): Pair<Int, String> = LiveServicePageSource.profileId to LiveServicePageSource.language
