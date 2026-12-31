package com.nuvio.app.features.home.components

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.isIphone
import com.nuvio.app.core.ui.LocalVerticalBarPadding
import com.nuvio.app.core.ui.focusedAlignment
import com.nuvio.app.core.ui.rememberBackdropFocusState
import com.nuvio.app.core.ui.revealAlpha
import com.nuvio.app.core.ui.heroStretchHeight
import com.nuvio.app.core.ui.ScreenActivityEffect
import com.nuvio.app.core.ui.WatchTrailer
import com.nuvio.app.core.ui.heroStretchZoom
import com.nuvio.app.core.ui.centeredVerticalBarPadding
import com.nuvio.app.core.ui.withVerticalBar
import com.nuvio.app.features.details.HeroTrailerAudioState
import com.nuvio.app.features.details.MetaTrailer
import com.nuvio.app.features.details.components.HeroTrailerPlayerSurface
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.trailer.AutoTrailer
import com.nuvio.app.features.trailer.AutoTrailers
import com.nuvio.app.features.trailer.TrailerRequest
import com.nuvio.app.features.trailer.TrailerSoundButton
import com.nuvio.app.features.trailer.rememberAutoTrailer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.time.TimeSource

private const val HERO_BACKGROUND_PARALLAX = 0.055f
private const val HERO_BACKGROUND_SCALE = 1.14f
private const val HERO_CONTENT_PARALLAX = 0.18f
private const val HERO_SCROLL_PARALLAX = 0.3f
private const val HERO_SCROLL_DOWN_SCALE_MULTIPLIER = 0.0001f
private const val HERO_SCROLL_UP_SCALE_MULTIPLIER = 0.002f
private const val HERO_SCROLL_MAX_SCALE = 1.3f
private const val HERO_SWIPE_THRESHOLD_FRACTION = 0.16f
private const val HERO_SWIPE_VELOCITY_THRESHOLD = 300f
internal const val HERO_AUTO_SCROLL_INTERVAL_MS = 8_000L
private const val HERO_TRAILER_SCROLLED_AWAY_FRACTION = 0.6f
private const val HERO_TRAILER_CHECK_MS = 100L
private const val MOBILE_HERO_VIEWPORT_RATIO = 0.82f
private const val MOBILE_HERO_MIN_HEIGHT_DP = 360f
private const val MOBILE_HERO_MAX_HEIGHT_DP = 760f
private const val PHONE_HERO_VIEWPORT_RATIO = 0.68f
private const val PHONE_HERO_MIN_HEIGHT_DP = 440f

/** What stands under the title art: info line, ratings, description and dots. The page colour is solid there. */
private val PHONE_HERO_TEXT_HEIGHT = 150.dp

/** How much of the hero's lower end the picture leaves free. */
private val PHONE_HERO_PICTURE_GAP = 110.dp

/** The iPhone design of Home. iPad (in a narrow window too), an iPhone on its side and Android keep the older one. */
internal fun usesPhoneHomeDesign(widthDp: Float, iphone: Boolean = isIphone): Boolean = iphone && widthDp < 600f

internal data class HomeHeroLayout(
    val isTablet: Boolean,
    val heroHeight: Dp,
    val contentMaxWidth: Dp,
    val contentWidthFraction: Float,
    val contentHorizontalPadding: Dp,
    val contentVerticalPadding: Dp,
    val bottomFadeHeight: Dp,
    val logoWidthFraction: Float,
    val phoneDesign: Boolean = false,
    /** The picture or trailer, from the top edge. */
    val pictureHeight: Dp = heroHeight,
)

@Composable
fun HomeHeroSection(
    items: List<MetaPreview>,
    modifier: Modifier = Modifier,
    viewportHeight: Dp? = null,
    mobileBelowSectionHeightHint: Dp? = null,
    listState: LazyListState? = null,
    stretchPx: () -> Float = { 0f },
    showImdbRating: Boolean = true,
    showMdbListRatings: Boolean = false,
    ratingOrder: List<String> = emptyList(),
    /** By the item's stable key. */
    trailers: Map<String, MetaTrailer> = emptyMap(),
    /** Which of them had their turn; kept by the page, because this section is gone while it is scrolled out. */
    playedTrailers: MutableMap<String, MutableState<Boolean>> = remember { mutableMapOf() },
    /** Something lies over the page. */
    covered: Boolean = false,
    phoneDesign: Boolean = false,
    /** Told which picture is in front, and its colour. Only in the [phoneDesign]. */
    pageColor: HomePageColor = remember { HomePageColor() },
    /** What the page behind the hero is painted with now. */
    paintedPageColor: () -> Color = { Color.Transparent },
    onItemClick: ((MetaPreview) -> Unit)? = null,
) {
    if (items.isEmpty()) return

    val pagerState = key(items.size) {
        rememberPagerState(
            initialPage = if (items.size > 1) {
                Int.MAX_VALUE / 2 - (Int.MAX_VALUE / 2) % items.size
            } else {
                0
            },
            pageCount = { if (items.size > 1) Int.MAX_VALUE else 1 },
        )
    }
    val coroutineScope = rememberCoroutineScope()
    val autoScrollPage = pagerState.settledPage

    LaunchedEffect(pagerState) {
        pagerState.scrollToPage(pagerState.currentPage)
    }

    ScreenActivityEffect(pagerState) { active ->
        if (!active) {
            pagerState.stopScroll(MutatePriority.PreventUserInput)
            pagerState.scrollToPage(pagerState.currentPage)
        }
    }

    // The hero's height on a phone. 0 until it is known and in the tablet layout, where no trailer plays.
    var trailerHeroHeightPx by remember { mutableFloatStateOf(0f) }
    val settledKey = items[autoScrollPage % items.size].stableKey()
    val autoTrailer = rememberAutoTrailer(
        // Its own prefix: the film page still plays the trailer that was seen here.
        key = "home:$settledKey",
        page = "Home",
        // Only the one: Home soon shows the next film.
        request = trailers[settledKey]?.let { TrailerRequest(listOf(it)) },
        played = remember(playedTrailers, settledKey) {
            playedTrailers.getOrPut(settledKey) { mutableStateOf(false) }
        },
        onScreen = {
            !covered && trailerHeroHeightPx > 0f && pagerState.isAtRest &&
                (listState == null || listState.firstVisibleItemIndex == 0 &&
                    listState.firstVisibleItemScrollOffset < trailerHeroHeightPx * HERO_TRAILER_SCROLLED_AWAY_FRACTION)
        },
    )
    val latestAutoTrailer by rememberUpdatedState(autoTrailer)
    WatchTrailer { autoTrailer.source != null }

    ScreenActivityEffect(autoScrollPage, items.size) { active ->
        if (!active || items.size <= 1) return@ScreenActivityEffect
        if (AutoTrailers.available) {
            awaitHeroTurnEnd(items.size, pagerState) { latestAutoTrailer }
        } else {
            delay(HERO_AUTO_SCROLL_INTERVAL_MS)
        }
        while (pagerState.isScrollInProgress) {
            delay(100L)
        }

        val nextPage = pagerState.currentPage + 1
        pagerState.animateScrollToPage(nextPage)
    }

    val ratingsRows = remember { mutableMapOf<String, HeroRatingsRow>() }
    val heroCoordinates = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val rightToLeft = LocalLayoutDirection.current == LayoutDirection.Rtl
    val ratingsTakeDrag: (Offset, Float) -> Boolean = { start, dx ->
        ratingsRows[items[pagerState.currentPage % items.size].stableKey()]
            ?.takesDrag(heroCoordinates[0], start, forward = (dx < 0f) != rightToLeft) == true
    }
    val latestRatingsTakeDrag by rememberUpdatedState(ratingsTakeDrag)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .onGloballyPositioned { heroCoordinates[0] = it }
            .homeHeroPagerGesture(
                pagerState = pagerState,
                itemCount = items.size,
                coroutineScope = coroutineScope,
                leavesDrag = { start, dx -> latestRatingsTakeDrag(start, dx) },
            )
            .clip(RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp)),
    ) {
        val layout = homeHeroLayout(
            maxWidthDp = maxWidth.value,
            viewportHeightDp = viewportHeight?.value,
            mobileBelowSectionHeightHintDp = mobileBelowSectionHeightHint?.value,
            phoneDesign = phoneDesign,
        )
        val heroWidthPx = with(LocalDensity.current) { maxWidth.toPx() }
        val heroHeightPx = with(LocalDensity.current) { layout.heroHeight.toPx() }
        val pictureHeightPx = with(LocalDensity.current) { layout.pictureHeight.toPx() }
        SideEffect { trailerHeroHeightPx = if (layout.isTablet) 0f else pictureHeightPx }
        val trailerSource = autoTrailer.source
        val trailerAlpha by animateFloatAsState(
            targetValue = if (autoTrailer.showing) 1f else 0f,
            animationSpec = tween(durationMillis = 300),
            label = "home_hero_trailer_alpha",
        )
        // The trailer lies behind the canvas (see DetailHero), so the still picture fades out over it. It is back at once.
        val stillAlpha = { if (trailerSource != null) 1f - trailerAlpha else 1f }
        val scrollOffsetPx by remember(listState, heroHeightPx) {
            derivedStateOf {
                when {
                    listState == null -> 0f
                    listState.firstVisibleItemIndex > 0 -> heroHeightPx
                    else -> listState.firstVisibleItemScrollOffset.toFloat()
                }
            }
        }
        val currentPage = pagerState.currentPage
        val visiblePages = listOf(
            currentPage,
            (currentPage - 1).coerceAtLeast(0),
            (currentPage + 1).coerceAtMost(pagerState.pageCount - 1),
        ).distinct()
            .mapNotNull { index ->
                val pageOffset = heroPageOffset(pagerState, index)
                val visibility = (1f - abs(pageOffset)).coerceIn(0f, 1f)
                if (visibility <= 0f) {
                    null
                } else {
                    HeroPageLayer(
                        itemIndex = index % items.size,
                        visibility = visibility,
                        offset = pageOffset,
                    )
                }
            }
            .sortedBy(HeroPageLayer::visibility)
        val currentItem = visiblePages
            .lastOrNull()
            ?.itemIndex
            ?.let(items::get)
            ?: items[currentPage % items.size]
        if (layout.phoneDesign) SideEffect { pageColor.picture = currentItem.heroPicture() }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heroStretchHeight(layout.heroHeight, stretchPx),
        ) {
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = false,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = 0.01f },
            ) {
                Box(modifier = Modifier.fillMaxSize())
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        enabled = onItemClick != null,
                        onClickLabel = stringResource(Res.string.home_view_details),
                    ) {
                        if (autoTrailer.source != null) autoTrailer.end()
                        onItemClick?.invoke(currentItem)
                    },
            ) {
                if (trailerSource != null) {
                    // No parent of this may fade, blur or feather: that closes the hole it shows through.
                    HeroTrailerPlayerSurface(
                        sourceUrl = trailerSource.videoUrl,
                        sourceAudioUrl = trailerSource.audioUrl?.takeIf { it.isNotBlank() },
                        playWhenReady = true,
                        muted = false,
                        modifier = if (layout.phoneDesign) {
                            Modifier.fillMaxWidth().heroStretchHeight(layout.pictureHeight, stretchPx)
                        } else {
                            Modifier.fillMaxSize()
                        },
                        onReady = autoTrailer::ready,
                        onEnded = autoTrailer::end,
                        onError = autoTrailer::end,
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(layout.pictureHeight)
                        .heroStretchZoom(stretchPx)
                        .then(if (layout.phoneDesign) Modifier.clipToBounds() else Modifier),
                ) {
                    visiblePages.forEach { layer ->
                        key(layer.itemIndex) {
                            val layerImageUrl = items[layer.itemIndex].heroPicture()
                            val backdropFocus = rememberBackdropFocusState(layerImageUrl)
                            var loadedPicture by remember(layerImageUrl) { mutableStateOf<Painter?>(null) }
                            if (layout.phoneDesign) {
                                HomePageColorEffect(
                                    pageColor = pageColor,
                                    picture = layerImageUrl,
                                    painter = loadedPicture,
                                    background = MaterialTheme.colorScheme.background,
                                )
                            }
                            AsyncImage(
                                model = layerImageUrl,
                                contentDescription = null,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        val offset = scrollOffsetPx
                                        val scrollScale = heroBackgroundScrollScale(offset)
                                        alpha = layer.visibility * backdropFocus.revealAlpha * stillAlpha()
                                        translationX = -layer.offset * heroWidthPx * HERO_BACKGROUND_PARALLAX
                                        translationY = heroBackgroundScrollTranslationY(offset)
                                        scaleX = HERO_BACKGROUND_SCALE * scrollScale
                                        scaleY = HERO_BACKGROUND_SCALE * scrollScale
                                    },
                                alignment = backdropFocus.focusedAlignment(
                                    if (layout.isTablet) Alignment.TopCenter else Alignment.Center,
                                ),
                                contentScale = ContentScale.Crop,
                                onSuccess = { state ->
                                    backdropFocus.onImageLoaded(state.result.image)
                                    if (layout.phoneDesign) loadedPicture = state.painter
                                },
                                onError = { backdropFocus.onImageFailed() },
                            )
                        }
                    }
                }

                if (layout.phoneDesign) {
                    // The picture's lower end goes over into the page. Nothing of the page's colour above that: a trailer plays there.
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .drawBehind {
                                val color = paintedPageColor()
                                val solidFrom = size.height - PHONE_HERO_TEXT_HEIGHT.toPx()
                                val start = solidFrom - layout.bottomFadeHeight.toPx()
                                // One pixel more, for the rounding of the picture's height.
                                val end = size.height - PHONE_HERO_PICTURE_GAP.toPx() + 1f
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        0f to color.copy(alpha = 0f),
                                        0.5f to color.copy(alpha = 0.55f),
                                        1f to color,
                                        startY = start,
                                        endY = solidFrom,
                                    ),
                                    topLeft = Offset(0f, start),
                                    size = Size(size.width, end - start),
                                )
                            },
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        MaterialTheme.colorScheme.background.copy(alpha = 0.02f),
                                        MaterialTheme.colorScheme.background.copy(alpha = 0.12f),
                                        MaterialTheme.colorScheme.background.copy(alpha = 0.34f),
                                        MaterialTheme.colorScheme.background.copy(alpha = 0.78f),
                                    ),
                                ),
                            ),
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(layout.bottomFadeHeight)
                            .align(Alignment.BottomCenter)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        MaterialTheme.colorScheme.background.copy(alpha = 0f),
                                        MaterialTheme.colorScheme.background,
                                    ),
                                ),
                            ),
                    )
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(
                            if (layout.isTablet) {
                                PaddingValues(horizontal = layout.contentHorizontalPadding).withVerticalBar()
                            } else {
                                centeredVerticalBarPadding(layout.contentHorizontalPadding)
                            },
                        )
                        .padding(vertical = layout.contentVerticalPadding),
                    horizontalAlignment = if (layout.isTablet) Alignment.Start else Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(layout.contentWidthFraction)
                            .widthIn(max = layout.contentMaxWidth),
                        contentAlignment = Alignment.BottomStart,
                    ) {
                        visiblePages.forEach { layer ->
                            val item = items[layer.itemIndex]
                            key(item.stableKey()) {
                                Box(
                                    modifier = Modifier.graphicsLayer {
                                        alpha = layer.visibility
                                        translationX = -layer.offset * heroWidthPx * HERO_CONTENT_PARALLAX
                                    },
                                ) {
                                    HeroContentBlock(
                                        item = item,
                                        layout = layout,
                                        showImdbRating = showImdbRating,
                                        showMdbListRatings = showMdbListRatings,
                                        ratingOrder = ratingOrder,
                                        ratingsRow = ratingsRows.getOrPut(item.stableKey()) { HeroRatingsRow() },
                                    )
                                }
                            }
                        }
                    }

                    if (items.size > 1) {
                        Spacer(modifier = Modifier.height(if (layout.isTablet) 14.dp else 12.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            items.forEachIndexed { index, _ ->
                                val activeFraction = visiblePages
                                    .firstOrNull { it.itemIndex == index }
                                    ?.visibility ?: 0f
                                Box(
                                    modifier = Modifier
                                        .clickable {
                                            coroutineScope.launch {
                                                pagerState.animateScrollToPage(
                                                    heroPageForItem(pagerState.currentPage, index, items.size),
                                                )
                                            }
                                        }
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.onBackground)
                                        .graphicsLayer {
                                            alpha = 0.35f + (0.57f * activeFraction)
                                        }
                                        .width(8.dp + (24.dp * activeFraction))
                                        .height(8.dp),
                                )
                            }
                        }
                    }
                }
            }

            if (trailerSource != null && autoTrailer.showing) {
                val muted by HeroTrailerAudioState.muted.collectAsState()
                TrailerSoundButton(
                    muted = muted,
                    onClick = HeroTrailerAudioState::toggleMuted,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(LocalVerticalBarPadding.current)
                        .padding(
                            // Level with the middle of the 40 dp profile button at the right.
                            top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 6.dp,
                            start = 16.dp,
                        )
                        .graphicsLayer { alpha = trailerAlpha },
                )
            }
        }
    }
}

/** A finger moves the pages with raw deltas, which do not count as a scroll in progress. */
private val PagerState.isAtRest: Boolean
    get() = !isScrollInProgress && abs(currentPageOffsetFraction) < 0.005f

/** Returns when Home may show the next film; a trailer that took too long is over by then. */
private suspend fun awaitHeroTurnEnd(films: Int, pagerState: PagerState, trailer: () -> AutoTrailer) {
    val turn = HomeHeroTurn(films)
    val start = TimeSource.Monotonic.markNow()
    while (true) {
        val current = trailer()
        val phase = when {
            current.showing -> HomeHeroTrailer.Playing
            current.searching || current.source != null -> HomeHeroTrailer.Coming
            else -> HomeHeroTrailer.None
        }
        if (turn.isOver(start.elapsedNow().inWholeMilliseconds, phase, swiping = !pagerState.isAtRest)) {
            if (phase != HomeHeroTrailer.None) current.end()
            return
        }
        delay(HERO_TRAILER_CHECK_MS)
    }
}

private fun MetaPreview.heroPicture(): String? = banner ?: poster

/** The ratings of one film. A finger that starts on them scrolls them while there is more that way, and else moves the films. */
internal class HeroRatingsRow {
    val scroll = ScrollState(0)
    var coordinates: LayoutCoordinates? = null

    fun takesDrag(hero: LayoutCoordinates?, start: Offset, forward: Boolean): Boolean {
        val row = coordinates?.takeIf { it.isAttached } ?: return false
        if (hero == null || !hero.isAttached || !hero.localBoundingBoxOf(row).contains(start)) return false
        return if (forward) scroll.canScrollForward else scroll.canScrollBackward
    }
}

private data class HeroPageLayer(
    val itemIndex: Int,
    val visibility: Float,
    val offset: Float,
)

private fun heroPageOffset(
    pagerState: PagerState,
    page: Int,
): Float = (pagerState.currentPage - page) + pagerState.currentPageOffsetFraction

internal fun heroPageForItem(currentPage: Int, itemIndex: Int, itemCount: Int): Int {
    val page = currentPage.toLong() - currentPage % itemCount + itemIndex
    return listOf(page - itemCount, page, page + itemCount)
        .filter { it in 0L until Int.MAX_VALUE.toLong() }
        .minBy { abs(it - currentPage) }
        .toInt()
}

@Composable
fun HomeHeroReservedSpace(
    modifier: Modifier = Modifier,
    viewportHeight: Dp? = null,
    mobileBelowSectionHeightHint: Dp? = null,
    phoneDesign: Boolean = false,
) {
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp)),
    ) {
        val layout = homeHeroLayout(
            maxWidthDp = maxWidth.value,
            viewportHeightDp = viewportHeight?.value,
            mobileBelowSectionHeightHintDp = mobileBelowSectionHeightHint?.value,
            phoneDesign = phoneDesign,
        )

        Spacer(
            modifier = Modifier
                .fillMaxWidth()
                .height(layout.heroHeight),
        )
    }
}

@Composable
private fun HeroContentBlock(
    item: MetaPreview,
    layout: HomeHeroLayout,
    showImdbRating: Boolean,
    showMdbListRatings: Boolean,
    ratingOrder: List<String>,
    ratingsRow: HeroRatingsRow,
) {
    var logoLoadError by remember(item.type, item.id, item.logo) {
        mutableStateOf(false)
    }
    val logoUrl = item.logo?.takeIf { it.isNotBlank() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(),
        horizontalAlignment = if (layout.isTablet) Alignment.Start else Alignment.CenterHorizontally,
    ) {
        if (logoUrl != null && !logoLoadError) {
            AsyncImage(
                model = logoUrl,
                contentDescription = item.name,
                modifier = Modifier
                    .fillMaxWidth(layout.logoWidthFraction)
                    .aspectRatio(2.6f),
                alignment = if (layout.isTablet) Alignment.CenterStart else Alignment.Center,
                contentScale = ContentScale.Fit,
                onError = { logoLoadError = true },
            )
        } else {
            Text(
                text = item.name,
                modifier = Modifier.fillMaxWidth(),
                style = if (layout.isTablet) {
                    MaterialTheme.typography.displaySmall
                } else {
                    MaterialTheme.typography.displaySmall
                },
                color = MaterialTheme.colorScheme.onBackground,
                fontWeight = FontWeight.Black,
                textAlign = if (layout.isTablet) TextAlign.Start else TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (layout.phoneDesign) {
            Spacer(modifier = Modifier.height(10.dp))
            HomeHeroPhoneRows(
                item = item,
                showImdbRating = showImdbRating,
                showMdbListRatings = showMdbListRatings,
                ratingOrder = ratingOrder,
                ratingsRow = ratingsRow,
            )
        } else {
            Spacer(modifier = Modifier.height(12.dp))
            HomeHeroMetaRows(
                item = item,
                isTablet = layout.isTablet,
                showImdbRating = showImdbRating,
                showMdbListRatings = showMdbListRatings,
                ratingOrder = ratingOrder,
            )
        }
    }
}

internal fun homeHeroLayout(
    maxWidthDp: Float,
    viewportHeightDp: Float? = null,
    mobileBelowSectionHeightHintDp: Float? = null,
    phoneDesign: Boolean = false,
): HomeHeroLayout =
    when {
        phoneDesign && maxWidthDp < 600f -> {
            val heroHeight = (viewportHeightDp ?: (maxWidthDp * 2.16f))
                .times(PHONE_HERO_VIEWPORT_RATIO)
                .coerceIn(PHONE_HERO_MIN_HEIGHT_DP, MOBILE_HERO_MAX_HEIGHT_DP)
                .dp
            HomeHeroLayout(
                isTablet = false,
                heroHeight = heroHeight,
                contentMaxWidth = 480.dp,
                contentWidthFraction = 1f,
                contentHorizontalPadding = 16.dp,
                contentVerticalPadding = 16.dp,
                bottomFadeHeight = 160.dp,
                logoWidthFraction = 0.62f,
                phoneDesign = true,
                pictureHeight = heroHeight - PHONE_HERO_PICTURE_GAP,
            )
        }
        maxWidthDp >= 1200f -> HomeHeroLayout(
            isTablet = true,
            heroHeight = (maxWidthDp * 0.42f).dp.coerceIn(360.dp, 440.dp),
            contentMaxWidth = 640.dp,
            contentWidthFraction = 0.56f,
            contentHorizontalPadding = 56.dp,
            contentVerticalPadding = 22.dp,
            bottomFadeHeight = 190.dp,
            logoWidthFraction = 0.58f,
        )
        maxWidthDp >= 840f -> HomeHeroLayout(
            isTablet = true,
            heroHeight = (maxWidthDp * 0.46f).dp.coerceIn(340.dp, 420.dp),
            contentMaxWidth = 560.dp,
            contentWidthFraction = 0.62f,
            contentHorizontalPadding = 40.dp,
            contentVerticalPadding = 20.dp,
            bottomFadeHeight = 180.dp,
            logoWidthFraction = 0.56f,
        )
        maxWidthDp >= 600f -> HomeHeroLayout(
            isTablet = true,
            heroHeight = (maxWidthDp * 0.58f).dp.coerceIn(320.dp, 380.dp),
            contentMaxWidth = 520.dp,
            contentWidthFraction = 0.72f,
            contentHorizontalPadding = 32.dp,
            contentVerticalPadding = 18.dp,
            bottomFadeHeight = 170.dp,
            logoWidthFraction = 0.54f,
        )
        else -> HomeHeroLayout(
            isTablet = false,
            heroHeight = mobileHeroHeight(
                maxWidthDp = maxWidthDp,
                viewportHeightDp = viewportHeightDp,
                mobileBelowSectionHeightHintDp = mobileBelowSectionHeightHintDp,
            ),
            contentMaxWidth = 480.dp,
            contentWidthFraction = 1f,
            contentHorizontalPadding = 24.dp,
            contentVerticalPadding = 16.dp,
            bottomFadeHeight = 220.dp,
            logoWidthFraction = 0.62f,
        )
    }

private fun mobileHeroHeight(
    maxWidthDp: Float,
    viewportHeightDp: Float?,
    mobileBelowSectionHeightHintDp: Float?,
): Dp {
    val viewportDrivenHeight = viewportHeightDp?.let { (it * MOBILE_HERO_VIEWPORT_RATIO).dp }
    val widthFallbackHeight = (maxWidthDp * 1.16f).dp
    val baseHeight = if (mobileBelowSectionHeightHintDp == null) {
        viewportDrivenHeight?.coerceAtMost(widthFallbackHeight) ?: widthFallbackHeight
    } else {
        viewportDrivenHeight ?: widthFallbackHeight
    }

    val maxAllowedFromViewportDp = if (viewportHeightDp != null && mobileBelowSectionHeightHintDp != null) {
        viewportHeightDp - mobileBelowSectionHeightHintDp
    } else {
        null
    }
    val cappedHeight = if (maxAllowedFromViewportDp != null) {
        val maxAllowedFromViewport = maxAllowedFromViewportDp.dp
        baseHeight.coerceAtMost(maxAllowedFromViewport)
    } else {
        baseHeight
    }
    val minHeight = if (maxAllowedFromViewportDp != null) {
        minOf(MOBILE_HERO_MIN_HEIGHT_DP, maxAllowedFromViewportDp.coerceAtLeast(0f)).dp
    } else {
        MOBILE_HERO_MIN_HEIGHT_DP.dp
    }

    return cappedHeight.coerceIn(minHeight, MOBILE_HERO_MAX_HEIGHT_DP.dp)
}

private fun heroBackgroundScrollScale(scrollOffsetPx: Float): Float {
    val scaleIncrease = if (scrollOffsetPx < 0f) {
        abs(scrollOffsetPx) * HERO_SCROLL_UP_SCALE_MULTIPLIER
    } else {
        scrollOffsetPx * HERO_SCROLL_DOWN_SCALE_MULTIPLIER
    }
    return (1f + scaleIncrease).coerceAtMost(HERO_SCROLL_MAX_SCALE)
}

private fun heroBackgroundScrollTranslationY(scrollOffsetPx: Float): Float {
    return scrollOffsetPx * HERO_SCROLL_PARALLAX
}

private fun Modifier.homeHeroPagerGesture(
    pagerState: PagerState,
    itemCount: Int,
    coroutineScope: CoroutineScope,
    /** True for a sideways drag (where it began, how far it went) that belongs to something in the hero. */
    leavesDrag: (start: Offset, dx: Float) -> Boolean,
): Modifier {
    if (itemCount <= 1) return this

    return pointerInput(pagerState, itemCount) {
        awaitEachGesture {
            val down = awaitFirstDown(pass = PointerEventPass.Initial)
            val widthPx = size.width.toFloat().takeIf { it > 0f } ?: return@awaitEachGesture
            val velocityTracker = VelocityTracker().apply {
                addPosition(down.uptimeMillis, down.position)
            }
            val startPage = pagerState.currentPage
            var totalDx = 0f
            var totalDy = 0f
            var dragging = false

            while (true) {
                val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                velocityTracker.addPosition(change.uptimeMillis, change.position)

                if (!change.pressed) {
                    if (dragging) {
                        val targetPage = resolveHeroTargetPage(
                            startPage = startPage,
                            pageCount = pagerState.pageCount,
                            totalDx = totalDx,
                            velocityX = velocityTracker.calculateVelocity().x,
                            widthPx = widthPx,
                        )
                        coroutineScope.launch {
                            pagerState.animateScrollToPage(targetPage)
                        }
                    }
                    break
                }

                val delta = change.position - change.previousPosition
                totalDx += delta.x
                totalDy += delta.y

                if (!dragging) {
                    val horizontalDrag =
                        abs(totalDx) > viewConfiguration.touchSlop && abs(totalDx) > abs(totalDy)
                    val verticalDrag =
                        abs(totalDy) > viewConfiguration.touchSlop && abs(totalDy) > abs(totalDx)

                    when {
                        verticalDrag -> break
                        horizontalDrag && leavesDrag(down.position, totalDx) -> break
                        horizontalDrag -> dragging = true
                        else -> continue
                    }
                }

                pagerState.dispatchRawDelta(-delta.x)
                change.consume()
            }
        }
    }
}

private fun resolveHeroTargetPage(
    startPage: Int,
    pageCount: Int,
    totalDx: Float,
    velocityX: Float,
    widthPx: Float,
): Int {
    val thresholdPassed = abs(totalDx) > widthPx * HERO_SWIPE_THRESHOLD_FRACTION ||
        abs(velocityX) > HERO_SWIPE_VELOCITY_THRESHOLD
    if (!thresholdPassed) return startPage

    val currentPage = startPage.coerceIn(0, pageCount - 1)
    return when {
        totalDx > 0f -> (currentPage - 1).coerceAtLeast(0)
        totalDx < 0f -> (currentPage + 1).coerceAtMost(pageCount - 1)
        else -> currentPage
    }
}
