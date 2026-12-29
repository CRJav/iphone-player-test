package com.nuvio.app.features.servicepages

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.nuvio.app.core.ui.InPageBackGesture
import com.nuvio.app.core.ui.NuvioBackButton
import com.nuvio.app.core.ui.collectMappedAsState
import com.nuvio.app.features.details.DetailTop
import com.nuvio.app.features.details.DetailTopState
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.details.components.DetailSmallButton
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.watching.domain.isSeriesLikeWatchingContentType
import com.nuvio.app.navigation.DetailRoute
import com.nuvio.app.resolvedMetaId
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_close
import org.jetbrains.compose.resources.stringResource

/** The title that lies over a service page, if any. It stays open while a page opened from it is in front. */
@Stable
internal class ServiceTitleLayerState(
    title: MetaPreview? = null,
    resolvedId: String? = null,
    playIsPending: Boolean = false,
    rowId: String? = null,
    itemKey: String? = null,
) {
    var title by mutableStateOf(title)
        private set

    /** The row and the card it was opened from or has moved on to; null where that doesn't matter. */
    var rowId by mutableStateOf(rowId)
        private set
    var itemKey by mutableStateOf(itemKey)
        private set

    /** Counts the openings, so that each has its own movement. */
    var openings by mutableIntStateOf(0)
        private set

    /** The id its page is loaded with; null until it is known. */
    var resolvedId by mutableStateOf(resolvedId)

    /** Play was pressed on the card and hasn't been carried out yet. */
    var playIsPending by mutableStateOf(playIsPending)

    var isLeaving by mutableStateOf(false)
        private set

    /** The menu of a held episode lies over the title page. The page tells it, so it isn't saved. */
    var menuIsOpen by mutableStateOf(false)

    val alpha = Animatable(if (title == null) 0f else 1f)

    val isOpen: Boolean get() = title != null

    /** Does nothing while another title is still there, also while that one fades out. */
    fun open(title: MetaPreview, play: Boolean, rowId: String? = null, itemKey: String? = null) {
        if (isOpen) return
        resolvedId = null
        playIsPending = play
        isLeaving = false
        this.rowId = rowId
        this.itemKey = itemKey
        openings++
        this.title = title
    }

    /** To another card of the same row, without closing. */
    fun moveTo(item: ServiceRowItem) {
        if (!isOpen) return
        resolvedId = null
        playIsPending = false
        itemKey = item.key
        title = item.title
    }

    fun close() {
        if (!isOpen) return
        playIsPending = false
        isLeaving = true
    }

    /** The swipe from the edge. Under an open menu the title stays, as the X isn't there either. */
    fun closeBySwipe() {
        if (!menuIsOpen) close()
    }

    fun onClosed() {
        title = null
        resolvedId = null
        isLeaving = false
    }

    companion object {
        val Saver: Saver<ServiceTitleLayerState, Any> = listSaver<ServiceTitleLayerState, String>(
            save = { layer ->
                val title = layer.title.takeUnless { layer.isLeaving }
                if (title == null) {
                    emptyList()
                } else {
                    title.saved() + layer.resolvedId.orEmpty() + layer.playIsPending.toString() +
                        layer.rowId.orEmpty() + layer.itemKey.orEmpty()
                }
            },
            restore = { saved ->
                if (saved.isEmpty()) {
                    ServiceTitleLayerState()
                } else {
                    ServiceTitleLayerState(
                        title = savedTitle(saved),
                        resolvedId = saved[SAVED_TITLE_SIZE].ifEmpty { null },
                        playIsPending = saved[SAVED_TITLE_SIZE + 1].toBoolean(),
                        rowId = saved[SAVED_TITLE_SIZE + 2].ifEmpty { null },
                        itemKey = saved[SAVED_TITLE_SIZE + 3].ifEmpty { null },
                    )
                }
            },
        )
    }
}

/**
 * Shows [state]'s title over the page: fades in, then loads the app's title page into it. [top] is the opening in the
 * service's style; with null in place of the page's state it shows what the card already knew, in the same places, so
 * that nothing jumps when the title has loaded. Its third value is true from a Play on the card until that has been
 * carried out or dropped: the Play button shows that something is happening, see [ServicePlayButton]. [titlePage] is the app's `TitlePage`.
 */
@Composable
internal fun ServiceTitleLayer(
    state: ServiceTitleLayerState,
    style: ServicePageStyle,
    calm: Boolean,
    top: @Composable (title: MetaPreview, state: DetailTopState?, playIsPending: Boolean) -> Unit,
    titlePage: @Composable (route: DetailRoute, onBack: () -> Unit, top: DetailTop) -> Unit,
) {
    InPageBackGesture(enabled = state.isOpen, onBack = state::closeBySwipe)
    val title = state.title ?: return
    val fade = tween<Float>(if (calm) CALM_FADE_MILLIS else style.openMillis)
    key(title.stableKey()) {
        var hasEntered by remember { mutableStateOf(state.alpha.value == 1f) }
        LaunchedEffect(Unit) {
            if (!hasEntered) state.alpha.animateTo(1f, fade)
            hasEntered = true
        }
        LaunchedEffect(state.isLeaving) {
            if (!state.isLeaving) return@LaunchedEffect
            // The trailer is taken away in the frame that begins now; only then may its surroundings fade.
            withFrameNanos { }
            state.alpha.animateTo(0f, fade)
            state.onClosed()
        }

        val colors = MaterialTheme.colorScheme
        MaterialTheme(colorScheme = remember(colors, style) { colors.copy(background = style.titlePage) }) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = state.alpha.value }
                    .background(style.titlePage)
                    // Keeps touches from the page below.
                    .pointerInput(Unit) { },
            ) {
                ServiceTitleContent(state, title, hasEntered = hasEntered, top = top, titlePage = titlePage)
                ServiceTitleCloseButton(state, modifier = Modifier.align(Alignment.TopEnd))
            }
        }
    }
}

/**
 * [title] with the app's title page in it, for a layer of any movement. The page is loaded and shown only for the title
 * that [isCurrent], because the app holds one at a time; it appears once the layer [hasEntered]. Until then, and for
 * any other title, only [top] shows, without the page's state. [pinnedTabs]: see [DetailTop.pinnedTabs].
 */
@Composable
internal fun ServiceTitleContent(
    state: ServiceTitleLayerState,
    title: MetaPreview,
    hasEntered: Boolean,
    top: @Composable (title: MetaPreview, state: DetailTopState?, playIsPending: Boolean) -> Unit,
    titlePage: @Composable (route: DetailRoute, onBack: () -> Unit, top: DetailTop) -> Unit,
    isCurrent: Boolean = true,
    mayPlayTrailer: Boolean = true,
    pinnedTabs: (@Composable (DetailTopState) -> Unit)? = null,
) {
    val resumed = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.RESUMED)
    // Also when another page returns to this one: it may have loaded another title in the meantime.
    LaunchedEffect(resumed, isCurrent) {
        if (!resumed || !isCurrent) return@LaunchedEffect
        val id = state.resolvedId ?: resolvedMetaId(title)
        // The layer has moved on or closed while the id was looked up: it belongs to no title that is open.
        if (state.title?.stableKey() != title.stableKey()) return@LaunchedEffect
        // Before the page is there, so that it can't show the failure of the title before.
        MetaDetailsRepository.load(title.type, id)
        state.resolvedId = id
    }
    val id = state.resolvedId
    if (isCurrent && hasEntered && id != null) {
        val route = remember(id) { DetailRoute(type = title.type, id = id, title = title.name) }
        titlePage(
            route,
            state::close,
            DetailTop(
                isLeaving = state.isLeaving,
                mayPlayTrailer = mayPlayTrailer,
                drawnButtons = DRAWN_BUTTONS,
                pinnedTabs = pinnedTabs,
                onMenuOpenChange = { state.menuIsOpen = it },
                loading = { top(title, null, state.playIsPending) },
                content = { page ->
                    CarryOutPlay(state, page)
                    top(title, page, state.playIsPending)
                },
            ),
        )
    } else {
        top(title, null, isCurrent && state.playIsPending)
    }
}

/**
 * The way out at the top right; the page itself draws none. Not there while the menu of an episode is open: it would lie
 * above the menu, and a tap would close the whole title.
 */
@Composable
internal fun ServiceTitleCloseButton(state: ServiceTitleLayerState, modifier: Modifier = Modifier) {
    if (state.menuIsOpen) return
    NuvioBackButton(
        onClick = state::close,
        modifier = modifier.padding(
            top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 6.dp,
            end = 14.dp,
        ),
        containerColor = Color(0xAA000000),
        contentColor = Color.White,
        buttonSize = 44.dp,
        contentDescription = stringResource(Res.string.action_close),
        icon = Icons.Rounded.Close,
    )
}

/** Presses the title page's Play for a Play that was pressed on the card. Once, and only while the page is in front. */
@Composable
private fun CarryOutPlay(layer: ServiceTitleLayerState, page: DetailTopState) {
    if (!layer.playIsPending) return
    val isLoading by MetaDetailsRepository.uiState.collectMappedAsState { it.isLoading }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val latestPage by rememberUpdatedState(page)
    val next = pendingPlay(
        isPending = layer.playIsPending,
        canPlay = page.playEnabled,
        isShow = page.meta.type.isSeriesLikeWatchingContentType(),
        hasEpisodes = page.meta.videos.any { it.season != null || it.episode != null },
        isLoading = isLoading,
    )
    LaunchedEffect(next) {
        if (next != PendingPlay.PRESS && next != PendingPlay.DROP) return@LaunchedEffect
        layer.playIsPending = false
        if (next == PendingPlay.PRESS && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            latestPage.onPlayClick()
        }
    }
}

private val DRAWN_BUTTONS = setOf(DetailSmallButton.SAVE, DetailSmallButton.START_OVER)
