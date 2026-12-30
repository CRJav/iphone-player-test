package com.nuvio.app.features.servicepages

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.InPageBackGesture
import com.nuvio.app.features.details.DetailTop
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.navigation.DetailRoute
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Shows [state]'s title over the page. It grows out of its card, stands with margins and round corners for a moment while
 * its text fades in, and widens to the full screen. From there a swipe on its top part goes to the next title of the same
 * row, and closing lets it shrink into the card of the title it shows then.
 *
 * The title page itself always has the size of the screen and is never scaled or laid out anew: a window in front of it
 * grows, widens and slides. So the trailer's hole stays true, and a movement costs no composition. Only the title in the
 * middle has the app's title page; the ones beside it show their picture and logo.
 */
@Composable
internal fun AppleTvTitleLayer(
    state: ServiceTitleLayerState,
    rows: List<ServicePageRow>,
    details: Map<ServiceTitleKey, ServiceCardDetails>,
    places: ServiceCardPlaces,
    calm: Boolean,
    titlePage: @Composable (route: DetailRoute, onBack: () -> Unit, top: DetailTop) -> Unit,
) {
    InPageBackGesture(enabled = state.isOpen, onBack = state::closeBySwipe)
    val scope = rememberCoroutineScope()
    val motion = remember(state) { AppleTvTitleMotion(state, places, scope, calm) }
    val title = state.title ?: return
    val style = AppleTvStyle
    val items = remember(rows, state.rowId) {
        (rows.firstOrNull { it.row.id == state.rowId }?.state as? ServiceRowState.Ready)?.items.orEmpty()
    }
    val index = items.indexOfFirst { it.key == state.itemKey }
    val previous = items.getOrNull(index - 1).takeIf { index > 0 }
    val next = items.getOrNull(index + 1).takeIf { index >= 0 }

    val latestItems by rememberUpdatedState(items)
    LaunchedEffect(state.openings, state.isLeaving) {
        if (state.isLeaving) motion.leave(latestItems = { latestItems }) else motion.enter()
    }
    // The logo and the facts come sooner this way than with the whole page. Asked once per title and kept.
    LaunchedEffect(state.itemKey, state.openings, motion.hasEntered) {
        ServiceCardRepository.request(title)
        if (!motion.hasEntered) return@LaunchedEffect
        delay(NEIGHBOR_DETAILS_DELAY_MILLIS)
        listOfNotNull(next, previous).forEach { ServiceCardRepository.request(it.title) }
    }
    val mayPlayTrailer by remember(motion) {
        derivedStateOf { mayTrailerStart(motion.hasEntered, motion.grow.value, motion.wide.value, motion.isSliding) }
    }
    if (!motion.isPlaced) return

    val colors = MaterialTheme.colorScheme
    MaterialTheme(colorScheme = remember(colors) { colors.copy(background = style.titlePage) }) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .drawBehind { drawRect(DIMMED, alpha = DIMMED_ALPHA * motion.grow.value * state.alpha.value) }
                .onGloballyPositioned { motion.layer = it }
                // It also keeps touches from the page below.
                .sidewaysSwipe(motion, previous, next),
        ) {
            val density = LocalDensity.current
            val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
            val sizes = remember(constraints, density, statusBar) {
                with(density) {
                    TitleWindowSizes(
                        screenWidth = constraints.maxWidth.toFloat(),
                        screenHeight = constraints.maxHeight.toFloat(),
                        sideMargin = 16.dp.toPx(),
                        topMargin = maxOf(40.dp, statusBar).toPx(),
                        pageRadius = 26.dp.toPx(),
                        peek = 24.dp.toPx(),
                    )
                }
            }
            val isFromTop = state.rowId == APPLE_TV_TOP
            val cardRadius = if (isFromTop) 0f else with(density) { style.cardRadius.toPx() }
            val pageHeight = maxHeight
            val isPortrait = maxHeight > maxWidth

            // The ones beside it wait outside the screen, with their pictures loaded.
            val hasNeighbors = motion.hasEntered && !state.isLeaving && !calm
            val pages = buildList {
                if (hasNeighbors && previous != null) add(AppleTvPageItem(previous.key, previous.title, -1))
                add(AppleTvPageItem(state.itemKey ?: title.stableKey(), title, 0))
                if (hasNeighbors && next != null) add(AppleTvPageItem(next.key, next.title, 1))
            }
            pages.forEach { page ->
                key(page.key) {
                    val isCurrent = page.distance == 0
                    val latestDistance by rememberUpdatedState(page.distance)
                    val latestPosition by rememberUpdatedState(motion.steps + page.distance)
                    val latestSizes by rememberUpdatedState(sizes)
                    val rightToLeft = LocalLayoutDirection.current == LayoutDirection.Rtl
                    val window = {
                        titleWindow(
                            sizes = latestSizes,
                            card = motion.card.takeIf { latestDistance == 0 },
                            cardRadius = cardRadius,
                            grow = motion.grow.value,
                            wide = motion.wide.value,
                        )
                    }
                    Box(
                        Modifier
                            .then(if (isCurrent) Modifier else Modifier.clearAndSetSemantics { })
                            .layout { measurable, constraints ->
                                val place = window()
                                val placeable = measurable.measure(
                                    Constraints.fixed(
                                        place.width.roundToInt().coerceAtLeast(0),
                                        place.height.roundToInt().coerceAtLeast(0),
                                    ),
                                )
                                val shift = titlePageShift(latestSizes, latestPosition - motion.position, motion.wide.value)
                                layout(constraints.maxWidth, constraints.maxHeight) {
                                    placeable.place(
                                        x = (place.left + if (rightToLeft) -shift else shift).roundToInt(),
                                        y = place.top.roundToInt(),
                                    )
                                }
                            }
                            .graphicsLayer {
                                val place = window()
                                clip = true
                                shape = RoundedCornerShape(
                                    topStart = place.topRadius,
                                    topEnd = place.topRadius,
                                    bottomEnd = place.bottomRadius,
                                    bottomStart = place.bottomRadius,
                                )
                                // 1 for the one in the middle whenever a trailer can run in it.
                                alpha = if (latestDistance == 0) state.alpha.value else motion.logo.value
                            }
                            .background(style.titlePage),
                    ) {
                        Box(
                            Modifier.layout { measurable, constraints ->
                                val width = latestSizes.screenWidth.roundToInt()
                                val height = latestSizes.screenHeight.roundToInt()
                                val placeable = measurable.measure(Constraints.fixed(width, height))
                                layout(constraints.maxWidth, constraints.maxHeight) {
                                    placeable.place((constraints.maxWidth - width) / 2, 0)
                                }
                            },
                        ) {
                            ServiceTitleContent(
                                state = state,
                                title = page.title,
                                hasEntered = motion.hasEntered,
                                isCurrent = isCurrent,
                                mayPlayTrailer = mayPlayTrailer,
                                top = { shown, loaded, playIsPending ->
                                    AppleTvTitleTop(
                                        title = shown,
                                        details = shown.serviceTitleKey()?.let { details[it] },
                                        page = loaded,
                                        playIsPending = playIsPending,
                                        pageHeight = pageHeight,
                                        isPortrait = isPortrait,
                                        logoAlpha = { motion.logo.value },
                                        textAlpha = { if (latestDistance == 0) motion.text.value else 0f },
                                        onPlaced = { if (latestDistance == 0) motion.topPart = it },
                                    )
                                },
                                titlePage = titlePage,
                            )
                        }
                        if (isCurrent && motion.card != null) {
                            // Measured first at the card's size, for which it is still in memory.
                            AsyncImage(
                                model = cardPicture(title, items.getOrNull(index), isFromTop),
                                contentDescription = null,
                                modifier = Modifier.matchParentSize().graphicsLayer { alpha = cardPictureAlpha(motion.grow.value) },
                                contentScale = ContentScale.Crop,
                            )
                        }
                    }
                }
            }
            if (motion.hasEntered && !state.isLeaving) {
                ServiceTitleCloseButton(state, modifier = Modifier.align(Alignment.TopEnd))
            }
        }
    }
}

private data class AppleTvPageItem(val key: String, val title: MetaPreview, val distance: Int)

private fun cardPicture(title: MetaPreview, item: ServiceRowItem?, isFromTop: Boolean): String? = when {
    isFromTop -> title.banner ?: title.poster
    item?.progress != null -> item.continuePicture
    else -> title.poster ?: title.banner
}

/** Where the title page stands on its way, and what moves it. */
@Stable
private class AppleTvTitleMotion(
    private val state: ServiceTitleLayerState,
    private val places: ServiceCardPlaces,
    private val scope: CoroutineScope,
    private val calm: Boolean,
) {
    // A title that is there from the start has come back from another page or was restored: it simply stands there.
    private val start = if (state.isOpen) 1f else 0f

    /** From the card (0) to the page (1). */
    val grow = Animatable(start)

    /** From the page with margins (0) to the full screen (1). */
    val wide = Animatable(start)
    val logo = Animatable(start)

    /** Everything below the logo. */
    val text = Animatable(start)

    /** How many titles further it stands than when it was opened. */
    var steps by mutableIntStateOf(0)
        private set

    /**
     * The same while the pages slide. It isn't set back after a step: the new title is composed a frame later, and until
     * then the pages have to stay where they are.
     */
    var position by mutableFloatStateOf(0f)
        private set
    var isSliding by mutableStateOf(false)
        private set

    /** The card it grows out of or shrinks into; null for a fade. */
    var card by mutableStateOf<Rect?>(null)
        private set

    /** Where the title page begins is known, so it can be shown. */
    var isPlaced by mutableStateOf(state.isOpen)
        private set

    /** The app's title page may be there. */
    var hasEntered by mutableStateOf(state.isOpen)
        private set

    var layer: LayoutCoordinates? = null

    /** The picture and the text of the title in the middle. */
    var topPart: LayoutCoordinates? = null

    private var dragged = 0f
    private var slideJob: Job? = null
    private var revealJob: Job? = null

    suspend fun enter() {
        if (hasEntered) return
        val rowId = state.rowId
        val itemKey = state.itemKey
        card = if (calm || rowId == null || itemKey == null) null else places.placeOf(rowId, itemKey)
        if (card == null) {
            listOf(grow, wide, logo, text).forEach { it.snapTo(1f) }
            isPlaced = true
            state.alpha.animateTo(1f, tween(if (calm) CALM_FADE_MILLIS else AppleTvStyle.openMillis))
            hasEntered = true
            return
        }
        // The large picture is already as wide as the screen.
        wide.snapTo(if (rowId == APPLE_TV_TOP) 1f else 0f)
        isPlaced = true
        // Unseen for a moment, until the card's picture has come from memory.
        repeat(3) { withFrameNanos { } }
        state.alpha.snapTo(1f)
        grow.animateTo(1f, tween(AppleTvStyle.openMillis, easing = MOVE_EASING))
        hasEntered = true
        reveal()
    }

    /** The text, and then the full width. The trailer waits for both. */
    private fun reveal() {
        revealJob?.cancel()
        revealJob = scope.launch {
            delay(TEXT_DELAY_MILLIS)
            launch { logo.animateTo(1f, tween(TEXT_MILLIS)) }
            text.animateTo(1f, tween(TEXT_MILLIS))
            delay(WIDEN_DELAY_MILLIS)
            wide.animateTo(1f, tween(WIDEN_MILLIS, easing = MOVE_EASING))
        }
    }

    suspend fun leave(latestItems: () -> List<ServiceRowItem>) {
        revealJob?.cancel()
        slideJob?.join()
        position = steps.toFloat()
        isSliding = false
        // The trailer is taken away in the frame that begins now; only then may anything move or fade.
        withFrameNanos { }
        val rowId = state.rowId
        val itemKey = state.itemKey
        val target = if (calm || rowId == null || itemKey == null) {
            null
        } else {
            val index = latestItems().indexOfFirst { it.key == itemKey }
            if (index >= 0) places.scrollTo(rowId, index)
            places.placeOf(rowId, itemKey)
        }
        if (target == null) {
            state.alpha.animateTo(0f, tween(if (calm) CALM_FADE_MILLIS else AppleTvStyle.openMillis))
        } else {
            card = target
            grow.animateTo(0f, tween(AppleTvStyle.openMillis, easing = MOVE_EASING))
            state.alpha.snapTo(0f)
        }
        listOf(grow, wide, logo, text).forEach { it.snapTo(0f) }
        card = null
        isPlaced = false
        hasEntered = false
        topPart = null
        state.onClosed()
    }

    /**
     * Whether a finger that comes down at [position] may slide the pages: only on the picture and the text, so that the
     * rows further down keep their own swipes, and not at the edge, where a swipe closes the page. Not under
     * an open menu either.
     */
    fun mayDragFrom(position: Offset, edgePx: Float, rightToLeft: Boolean): Boolean {
        val layer = layer?.takeIf { it.isAttached } ?: return false
        val top = topPart?.takeIf { it.isAttached } ?: return false
        if (!hasEntered || state.isLeaving || state.menuIsOpen || slideJob?.isActive == true) return false
        val fromEdge = if (rightToLeft) layer.size.width - position.x else position.x
        return fromEdge > edgePx && position.y < layer.localPositionOf(top, Offset(0f, top.size.height.toFloat())).y
    }

    fun beginDrag() {
        dragged = 0f
        // The finger was down before the X was tapped.
        if (state.isLeaving) return
        isSliding = true
        revealJob?.cancel()
        if (!calm) revealJob = scope.launch { wide.animateTo(0f, tween(NARROW_MILLIS)) }
    }

    /** [pages]: how much further towards the next title. */
    fun dragBy(pages: Float, hasPrevious: Boolean, hasNext: Boolean) {
        dragged += pages
        // The X can be tapped while a finger still holds the page; from then on [leave] has the position.
        if (!calm && !state.isLeaving) position = steps + heldSlide(dragged, hasPrevious, hasNext)
    }

    /** [velocity] in pages per second towards the next title. */
    fun endDrag(velocity: Float, previous: ServiceRowItem?, next: ServiceRowItem?) {
        val step = if (state.isLeaving) 0 else slideStep(dragged, velocity, previous != null, next != null)
        val target = when (step) {
            1 -> next
            -1 -> previous
            else -> null
        }
        slideJob = scope.launch {
            if (calm) {
                if (target != null) {
                    state.alpha.animateTo(0f, tween(CALM_FADE_MILLIS))
                    state.moveTo(target)
                    state.alpha.animateTo(1f, tween(CALM_FADE_MILLIS))
                }
            } else {
                val end = (steps + step).toFloat()
                animate(position, end, animationSpec = tween(SLIDE_MILLIS, easing = MOVE_EASING)) { value, _ ->
                    position = value
                }
                if (target != null) {
                    text.snapTo(0f)
                    state.moveTo(target)
                    steps += step
                }
            }
            isSliding = false
            if (!calm && !state.isLeaving) reveal()
        }
    }
}

/** Slides [motion]'s pages with the finger. A swipe that a row or a list has taken stays theirs. */
@Composable
private fun Modifier.sidewaysSwipe(
    motion: AppleTvTitleMotion,
    previous: ServiceRowItem?,
    next: ServiceRowItem?,
): Modifier {
    val latestPrevious by rememberUpdatedState(previous)
    val latestNext by rememberUpdatedState(next)
    val rightToLeft = LocalLayoutDirection.current == LayoutDirection.Rtl
    return pointerInput(motion, rightToLeft) {
        val edge = EDGE_SWIPE_WIDTH.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (latestPrevious == null && latestNext == null) return@awaitEachGesture
            if (!motion.mayDragFrom(down.position, edge, rightToLeft)) return@awaitEachGesture
            // In pages towards the next title, which comes from the right, or from the left in right-to-left text.
            val pagesPerPx = (if (rightToLeft) 1f else -1f) / size.width.coerceAtLeast(1)
            val velocity = VelocityTracker()
            velocity.addPosition(down.uptimeMillis, down.position)
            var beyondSlop = 0f
            val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, overSlop ->
                change.consume()
                beyondSlop = overSlop
            } ?: return@awaitEachGesture
            motion.beginDrag()
            velocity.addPosition(start.uptimeMillis, start.position)
            motion.dragBy(beyondSlop * pagesPerPx, latestPrevious != null, latestNext != null)
            val wasLifted = horizontalDrag(start.id) { change ->
                velocity.addPosition(change.uptimeMillis, change.position)
                motion.dragBy(change.positionChange().x * pagesPerPx, latestPrevious != null, latestNext != null)
                change.consume()
            }
            motion.endDrag(
                velocity = if (wasLifted) velocity.calculateVelocity().x * pagesPerPx else 0f,
                previous = latestPrevious,
                next = latestNext,
            )
        }
    }
}

/** The row id of the large pictures, which are no row of the page. */
internal const val APPLE_TV_TOP = "top"

private val MOVE_EASING = CubicBezierEasing(0.3f, 0.8f, 0.3f, 1f)
private val DIMMED = Color(0xFF0B090D)
private const val DIMMED_ALPHA = 0.85f

/** The system's own swipe from the edge begins within about 20 points. */
private val EDGE_SWIPE_WIDTH = 30.dp
private const val SLIDE_MILLIS = 400
private const val NARROW_MILLIS = 200
private const val TEXT_DELAY_MILLIS = 150L
private const val TEXT_MILLIS = 400
private const val WIDEN_DELAY_MILLIS = 300L
private const val WIDEN_MILLIS = 450
private const val NEIGHBOR_DETAILS_DELAY_MILLIS = 250L
