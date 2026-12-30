package com.nuvio.app.features.servicepages

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.nuvio.app.navigation.DetailRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

/** What a service's own arrangement gets from [ServicePageScreen]. */
internal class ServicePageScope(
    val page: ServicePageState,
    val visit: ServicePageVisit,
    val details: Map<ServiceTitleKey, ServiceCardDetails>,
    /** Changes with every opening of the page's data, see [RequestRowsNear]. */
    val opening: Int,
    /** False while something lies over the page. */
    val mayPreview: Boolean,
    /** Reduce Motion is on. */
    val calm: Boolean,
    val width: Dp,
    val height: Dp,
    val onOpen: (MetaPreview) -> Unit,
    /** Opens the title and presses its Play once it has loaded. */
    val onPlay: (MetaPreview) -> Unit,
    /** Opens a title from its card in the row, for a service whose title page grows out of the card. */
    val onOpenFrom: (rowId: String, itemKey: String, title: MetaPreview, play: Boolean) -> Unit,
    /** Where such a service tells where its cards are. */
    val places: ServiceCardPlaces,
    val onLongClick: (MetaPreview) -> Unit,
    /** Asks once more for what has failed. */
    val onRetry: () -> Unit,
    val onBack: () -> Unit,
)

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
    titlePage: @Composable (route: DetailRoute, onBack: () -> Unit, top: DetailTop) -> Unit,
) {
    val calm = remember { prefersReducedMotion() }
    val visit = rememberSaveable(service, saver = ServicePageVisit.Saver) { ServicePageVisit() }
    val layer = rememberSaveable(service, saver = ServiceTitleLayerState.Saver) { ServiceTitleLayerState() }
    val places = remember(service) { ServiceCardPlaces() }
    var pages by remember(service) { mutableStateOf(ServicePageRepository.open(service)) }
    var opening by remember(service) { mutableIntStateOf(0) }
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
        opening++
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
    val page by pages.collectAsState()
    val details by ServiceCardRepository.details.collectAsState()

    Box(Modifier.fillMaxSize()) {
        BoxWithConstraints(
            // VoiceOver must not find the cards under an open title.
            Modifier.fillMaxSize().then(if (layer.isOpen) Modifier.clearAndSetSemantics { } else Modifier),
        ) {
            val scope = ServicePageScope(
                page = page,
                visit = visit,
                details = details,
                opening = opening,
                mayPreview = !covered && !layer.isOpen,
                calm = calm,
                width = maxWidth,
                height = maxHeight,
                onOpen = { layer.open(it, play = false) },
                onPlay = { layer.open(it, play = true) },
                onOpenFrom = { rowId, itemKey, title, play -> layer.open(title, play, rowId, itemKey) },
                places = places,
                onLongClick = onLongClick,
                onRetry = { retries++ },
                onBack = onBack,
            )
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
                    NetflixTitleTop(title, title.serviceTitleKey()?.let { details[it] }, state, playIsPending)
                },
                titlePage = titlePage,
            )
            StreamingService.APPLE_TV -> AppleTvTitleLayer(
                state = layer,
                rows = page.rows,
                details = details,
                places = places,
                calm = calm,
                titlePage = titlePage,
            )
            else -> {
                service.stageSettings?.let {
                    StageTitleLayer(layer, it.style, it.title, page, details, calm, titlePage, rowHeight = it.rowHeight)
                }
                service.shelfSettings?.let { StageTitleLayer(layer, it.style, it.title, page, details, calm, titlePage) }
            }
        }
    }
}

/** What arrives together is taken in once. */
private const val HISTORY_STILL_MILLIS = 1_000L

private fun pageOwner(): Pair<Int, String> = LiveServicePageSource.profileId to LiveServicePageSource.language
