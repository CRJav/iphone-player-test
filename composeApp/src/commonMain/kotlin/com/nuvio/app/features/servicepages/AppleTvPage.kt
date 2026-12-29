package com.nuvio.app.features.servicepages

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.NuvioBackButton
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.core.ui.posterCardClickable
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.trailer.AutoTrailer
import com.nuvio.app.features.watchprogress.CurrentDateProvider
import kotlin.math.abs
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_play
import org.jetbrains.compose.resources.stringResource

/** The Apple TV app's arrangement: large pictures that slide, and rows of cards that begin over their lower edge. */
@Composable
internal fun AppleTvPage(scope: ServicePageScope) {
    val style = AppleTvStyle
    val visit = scope.visit
    val places = scope.places
    val service = scope.page.service
    val rows = remember(scope.page) { scope.page.rowsOf(ServiceTab.HOME) }
    val rowIds = remember(service, rows.map { it.row.id }) { rows.map { it.row.id } }
    val listState = rememberLazyListState()
    val rowStates = rowIds.associateWith { id -> key(id) { rememberLazyListState() } }
    DisposableEffect(places, rowStates) {
        rowStates.forEach { (id, state) -> places.setRow(id, state) }
        onDispose { rowStates.keys.forEach { places.setRow(it, null) } }
    }
    val chosen = remember(rows) { topTitlesOf(rows) }
    val titles: List<MetaPreview>? = visit.topTitles.toList().ifEmpty { chosen }
    LaunchedEffect(titles) {
        if (visit.topTitles.isEmpty() && titles != null) visit.topTitles.addAll(titles)
    }
    val pager = rememberPagerState { titles?.size ?: 0 }
    // In landscape it has to leave room for the first row.
    val topHeight = minOf(style.topCardHeight, maxOf(scope.height * 0.85f, 300.dp))
    val topHeightPx = with(LocalDensity.current) { topHeight.toPx() }

    RequestRowsNear(service, listState, rowIds, scope.opening)
    val settled = titles?.getOrNull(pager.settledPage)
    // The next one too, so that its logo is there when it slides in.
    LaunchedEffect(titles, pager.settledPage, scope.opening) {
        if (titles == null) return@LaunchedEffect
        delay(TOP_STILL_MILLIS)
        listOfNotNull(titles.getOrNull(pager.settledPage), titles.getOrNull(pager.settledPage + 1))
            .forEach(ServiceCardRepository::request)
    }
    val isTopInView by remember(listState, topHeightPx) {
        derivedStateOf { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset < topHeightPx / 2 }
    }
    val preview = rememberServicePreview(
        listState = listState,
        allowed = scope.mayPreview && isTopInView,
        details = scope.details,
        isRowMoving = { visit.isPlainRowMoving || pager.isScrollInProgress },
        titleOf = { itemKey -> settled.takeIf { itemKey == APPLE_TV_TOP } },
    )
    val ranks = remember(scope.page) { scope.page.topTenRanks() }
    val today = CurrentDateProvider.todayIsoDate()

    Box(Modifier.fillMaxSize().background(style.pageMiddle).onGloballyPositioned { places.page = it }) {
        if (rows.all { it.state == ServiceRowState.Hidden }) {
            ServiceNothingToShow(style, scope.onRetry)
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = nuvioSafeBottomPadding(50.dp)),
            ) {
                item(key = APPLE_TV_TOP, contentType = APPLE_TV_TOP) {
                    if (titles != null && titles.isEmpty()) {
                        // Only Continue watching has something: it begins below the name.
                        Spacer(
                            Modifier
                                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                                .height(BAR_HEIGHT),
                        )
                        return@item
                    }
                    // The first row begins over the lower edge.
                    Box(
                        Modifier.fillMaxWidth().layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints)
                            layout(placeable.width, (placeable.height - ROW_OVERLAP.roundToPx()).coerceAtLeast(0)) {
                                placeable.place(0, 0)
                            }
                        },
                    ) {
                        if (titles == null) {
                            Box(Modifier.fillMaxWidth().height(topHeight).background(topPlaceholder(style)))
                        } else {
                            AppleTvTop(
                                scope = scope,
                                titles = titles,
                                pager = pager,
                                height = topHeight,
                                style = style,
                                trailerOf = { page -> preview.of(APPLE_TV_TOP).takeIf { page == pager.settledPage } },
                                label = { serviceLabelText(it, serviceLabels(it, ranks, today)) },
                            )
                        }
                    }
                }
                items(rows, key = { it.row.id }, contentType = { it.row.kind.appleTvCards }) { pageRow ->
                    AppleTvRow(scope, pageRow, rowStates.getValue(pageRow.row.id), style)
                }
            }
        }
        AppleTvBar(style, listState, topHeightPx, service.title, scope.onBack)
    }
}

/** The way back and the name. A dark ground comes in behind them when the rows get there. */
@Composable
private fun AppleTvBar(
    style: ServicePageStyle,
    listState: LazyListState,
    topHeightPx: Float,
    name: String,
    onBack: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                val scrolled = if (listState.firstVisibleItemIndex > 0) topHeightPx else listState.firstVisibleItemScrollOffset.toFloat()
                val ground = ((scrolled / topHeightPx - 0.6f) / 0.3f).coerceIn(0f, 1f)
                if (ground > 0f) drawRect(style.bar, alpha = 0.92f * ground)
            }
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .height(BAR_HEIGHT)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NuvioBackButton(
            onClick = onBack,
            containerColor = Color.Transparent,
            contentColor = style.text,
            buttonSize = 44.dp,
        )
        Text(
            text = name,
            modifier = Modifier.semantics { heading() },
            style = serviceTextStyle(20, FontWeight.Bold).onPicture(),
            color = style.text,
            maxLines = 1,
        )
    }
}

/** The large pictures. The whole picture slides; its text comes once it stands. */
@Composable
private fun AppleTvTop(
    scope: ServicePageScope,
    titles: List<MetaPreview>,
    pager: PagerState,
    height: Dp,
    style: ServicePageStyle,
    trailerOf: (page: Int) -> AutoTrailer?,
    label: @Composable (MetaPreview) -> String?,
) {
    Box(Modifier.fillMaxWidth().height(height)) {
        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxSize(),
            beyondViewportPageCount = 1,
            key = { titles.getOrNull(it)?.stableKey() ?: it },
        ) { page ->
            val title = titles.getOrNull(page) ?: return@HorizontalPager
            val isStanding by remember(pager, page) {
                derivedStateOf {
                    val distance = pager.currentPage - page + pager.currentPageOffsetFraction
                    abs(distance) < if (pager.isScrollInProgress) 0.08f else 0.5f
                }
            }
            AppleTvTopPicture(
                title = title,
                details = title.serviceTitleKey()?.let { scope.details[it] },
                label = label(title),
                trailer = trailerOf(page),
                showsText = isStanding,
                calm = scope.calm,
                style = style,
                onOpen = { scope.onOpenFrom(APPLE_TV_TOP, title.stableKey(), title, false) },
                onPlay = { scope.onOpenFrom(APPLE_TV_TOP, title.stableKey(), title, true) },
                onLongClick = { scope.onLongClick(title) },
                modifier = Modifier.reportPlace(scope.places, APPLE_TV_TOP, title.stableKey()),
            )
        }
        if (titles.size > 1) {
            Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 37.dp).clearAndSetSemantics { },
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                titles.indices.forEach { page ->
                    val isCurrent = page == pager.currentPage
                    val width = animateFloatAsState(
                        targetValue = if (isCurrent) 18f else 7f,
                        animationSpec = tween(if (scope.calm) 0 else DOT_MILLIS),
                        label = "service_top_dot",
                    )
                    Box(
                        Modifier.width(width.value.dp).height(7.dp).clip(CircleShape)
                            .background(if (isCurrent) style.text else style.text.copy(alpha = 0.4f)),
                    )
                }
            }
        }
    }
}

@Composable
private fun AppleTvTopPicture(
    title: MetaPreview,
    details: ServiceCardDetails?,
    label: String?,
    trailer: AutoTrailer?,
    showsText: Boolean,
    calm: Boolean,
    style: ServicePageStyle,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val still = stillAlpha(trailer)
    val picture = title.banner ?: title.poster
    val textAlpha = animateFloatAsState(
        targetValue = if (showsText) 1f else 0f,
        animationSpec = tween(if (calm) CALM_FADE_MILLIS else TOP_TEXT_MILLIS),
        label = "service_top_text",
    )
    val shade = remember(style) {
        Brush.verticalGradient(
            0f to Color.Black.copy(alpha = 0.27f),
            0.25f to style.pageMiddle.copy(alpha = 0f),
            0.45f to style.pageMiddle.copy(alpha = 0f),
            0.85f to style.pageMiddle.copy(alpha = 0.85f),
            1f to style.pageMiddle,
        )
    }
    Box(modifier.fillMaxSize().background(style.card)) {
        PreviewSurface(trailer, Modifier.fillMaxSize())
        Box(
            Modifier
                .matchParentSize()
                .posterCardClickable(onClick = onOpen, onLongClick = onLongClick, zoomImageUrl = picture, zoomCornerRadius = 0.dp)
                .semantics { contentDescription = listOfNotNull(title.name, label).joinToString(", ") },
        ) {
            AsyncImage(
                model = picture,
                contentDescription = null,
                modifier = Modifier.matchParentSize().graphicsLayer { alpha = still() },
                contentScale = ContentScale.Crop,
            )
            Box(Modifier.matchParentSize().background(shade))
        }
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .fillMaxWidth()
                .padding(start = 18.dp, end = 18.dp, bottom = 62.dp)
                .graphicsLayer { alpha = textAlpha.value },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (label != null) {
                Text(
                    text = label,
                    modifier = Modifier.padding(bottom = 6.dp).clearAndSetSemantics { },
                    style = serviceTextStyle(13).onPicture(),
                    color = style.softText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ServiceTitleLogo(
                logo = details?.logo ?: title.logo,
                name = title.name,
                width = 260.dp,
                height = 88.dp,
                style = serviceTextStyle(36, FontWeight.Black, lineHeight = 1.05f),
                modifier = Modifier.clearAndSetSemantics { },
                centered = true,
            )
            Text(
                text = serviceInfo(title, details),
                modifier = Modifier.padding(top = 8.dp),
                style = serviceTextStyle(13),
                color = style.softText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            ServiceButton(
                text = stringResource(Res.string.action_play),
                icon = Icons.Rounded.PlayArrow,
                color = style.button,
                onColor = style.onButton,
                style = style,
                onClick = onPlay,
                modifier = Modifier.padding(top = 12.dp).widthIn(min = 132.dp),
            )
        }
        PreviewSoundButton(
            trailer,
            Modifier
                .align(Alignment.TopEnd)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(top = 2.dp, end = 14.dp),
        )
    }
}

@Composable
private fun topPlaceholder(style: ServicePageStyle): Brush =
    remember(style) { Brush.verticalGradient(0f to style.card, 1f to style.pageMiddle) }

@Composable
private fun AppleTvRow(scope: ServicePageScope, pageRow: ServicePageRow, listState: LazyListState, style: ServicePageStyle) {
    val row = pageRow.row
    val cards = row.kind.appleTvCards
    ServiceRowSlot(
        state = pageRow.state,
        height = SERVICE_ROW_TITLE_HEIGHT + cards.cardHeight + ROW_END,
        calm = scope.calm,
        placeholder = { ServiceRowPlaceholder(style, cards.cardHeight, List(4) { cards.cardWidth }, CARD_GAP.dp) },
    ) { ready ->
        Column {
            ServiceRowTitle(pageRow.title(scope.page.service), style)
            ServiceSideRow(
                items = ready.items,
                gap = CARD_GAP,
                onScrolling = { scope.visit.setMoving(row.id, it) },
                listState = listState,
            ) { item ->
                val onOpen = { scope.onOpenFrom(row.id, item.key, item.title, false) }
                val onLongClick = { scope.onLongClick(item.title) }
                val place = Modifier.reportPlace(scope.places, row.id, item.key).growWhilePressed(scope.calm)
                if (cards == AppleTvCards.CONTINUE) {
                    ServiceContinueCard(
                        item = item,
                        style = style,
                        onClick = onOpen,
                        onLongClick = onLongClick,
                        modifier = place,
                        width = cards.cardWidth,
                        height = cards.cardHeight,
                        lineOnCard = true,
                    )
                } else {
                    AppleTvPosterCard(
                        item = item,
                        genre = (item.title.serviceTitleKey()?.let { scope.details[it] }?.genres.orEmpty() + item.title.genres)
                            .firstOrNull(),
                        style = style,
                        onClick = onOpen,
                        onLongClick = onLongClick,
                        modifier = place.size(cards.cardWidth, cards.cardHeight),
                    )
                }
            }
        }
    }
}

/**
 * A poster with its place in the Top 10 and its genre on it. The name is on the poster itself, so it is written only
 * where a picture without letters stands in for the poster.
 */
@Composable
private fun AppleTvPosterCard(
    item: ServiceRowItem,
    genre: String?,
    style: ServicePageStyle,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val title = item.title
    val shade = remember { Brush.verticalGradient(0.6f to Color.Transparent, 1f to Color(0xBB000000)) }
    ServicePosterCard(
        title = title,
        style = style,
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier,
        description = listOfNotNull(item.rank?.toString(), title.name, genre).joinToString(", "),
    ) {
        val name = title.name.takeIf { title.banner != null && (title.poster == null || title.poster == title.banner) }
        if (genre != null || name != null) Box(Modifier.matchParentSize().background(shade))
        item.rank?.let { rank ->
            Text(
                text = rank.toString(),
                modifier = Modifier.align(Alignment.TopStart).padding(start = 9.dp, top = 4.dp),
                style = serviceTextStyle(38, FontWeight.Black, lineHeight = 1.1f).onPicture(),
                color = style.text,
                maxLines = 1,
            )
        }
        Column(Modifier.align(Alignment.BottomStart).padding(start = 10.dp, end = 8.dp, bottom = 9.dp)) {
            if (name != null) {
                Text(
                    text = name,
                    style = serviceTextStyle(17, FontWeight.Bold, lineHeight = 1.1f).onPicture(),
                    color = style.text,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (genre != null) {
                Text(
                    text = genre,
                    modifier = Modifier.padding(top = 2.dp),
                    style = serviceTextStyle(13),
                    color = style.softText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** A little larger under the finger; the cards beside it stay where they are. No trailer runs in these cards. */
@Composable
private fun Modifier.growWhilePressed(calm: Boolean): Modifier {
    if (calm) return this
    var isPressed by remember { mutableStateOf(false) }
    val scale = animateFloatAsState(if (isPressed) 1.05f else 1f, tween(PRESS_MILLIS), label = "service_card_press")
    return graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            isPressed = true
            try {
                waitForUpOrCancellation()
            } finally {
                isPressed = false
            }
        }
    }
}

private enum class AppleTvCards(val cardWidth: Dp, val cardHeight: Dp) {
    CONTINUE(240.dp, 135.dp),
    POSTER(146.dp, 219.dp),
}

private val ServiceRowKind.appleTvCards: AppleTvCards
    get() = if (this == ServiceRowKind.CONTINUE_WATCHING) AppleTvCards.CONTINUE else AppleTvCards.POSTER

private val BAR_HEIGHT = 48.dp
private val ROW_OVERLAP = 26.dp

/** Room for a pressed card. */
private val ROW_END = 8.dp
private const val CARD_GAP = 10
private const val TOP_TEXT_MILLIS = 350
private const val TOP_STILL_MILLIS = 250L
private const val DOT_MILLIS = 300
private const val PRESS_MILLIS = 200
