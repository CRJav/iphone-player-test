package com.nuvio.app.features.servicepages

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.NuvioBackButton
import com.nuvio.app.core.ui.WatchScrolls
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.core.ui.posterCardClickable
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.trailer.AutoTrailer
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_play
import nuvio.composeapp.generated.resources.compose_nav_home
import nuvio.composeapp.generated.resources.details_failed_to_load
import nuvio.composeapp.generated.resources.media_movies
import nuvio.composeapp.generated.resources.service_more_info
import nuvio.composeapp.generated.resources.service_my_list_empty
import nuvio.composeapp.generated.resources.service_row_my_list
import nuvio.composeapp.generated.resources.service_tab_shows
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** Netflix's arrangement: four tabs, one large card, rows whose first card is wide. */
@Composable
internal fun NetflixPage(scope: ServicePageScope) {
    val style = NetflixStyle
    val visit = scope.visit
    val barHeight = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + BAR_HEIGHT
    val listStates = ServicePageTab.entries.associateWith { tab -> key(tab) { rememberLazyListState() } }
    val background = remember(style) { listOf(style.pageTop, style.pageMiddle, style.pageBottom) }
    Box(
        Modifier.fillMaxSize().drawWithCache {
            // Measured from the top in dp like the drawing, not in parts of the height.
            val end = 900.dp.toPx()
            val brush = Brush.verticalGradient(
                0f to background[0], 420f / 900f to background[1], 1f to background[2], startY = 0f, endY = end,
            )
            onDrawBehind { drawRect(brush) }
        },
    ) {
        val rows = visit.tab.rows
        if (rows == null) {
            NetflixMyList(scope, style, barHeight)
        } else {
            key(visit.tab) {
                NetflixRows(scope, style, visit.tab, rows, listStates.getValue(visit.tab), barHeight)
            }
        }
        NetflixBar(style, visit.tab, onSelect = { visit.tab = it }, onBack = scope.onBack)
    }
}

@Composable
private fun NetflixBar(
    style: ServicePageStyle,
    selected: ServicePageTab,
    onSelect: (ServicePageTab) -> Unit,
    onBack: () -> Unit,
) {
    val background = remember(style) {
        Brush.verticalGradient(0f to style.bar, 0.88f to style.bar, 1f to style.bar.copy(alpha = 0f))
    }
    Column(
        Modifier
            .fillMaxWidth()
            .background(background)
            // Keeps touches from the cards under it.
            .pointerInput(Unit) { }
            .padding(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding())
            .height(BAR_HEIGHT),
    ) {
        Row(Modifier.height(44.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            NuvioBackButton(
                onClick = onBack,
                containerColor = Color.Transparent,
                contentColor = style.text,
                buttonSize = 44.dp,
            )
            Text(
                text = StreamingService.NETFLIX.title,
                modifier = Modifier.semantics { heading() },
                style = serviceTextStyle(20, FontWeight.Bold),
                color = style.text,
                maxLines = 1,
            )
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ServicePageTab.entries.forEach { tab ->
                val isSelected = tab == selected
                Box(
                    modifier = Modifier
                        .height(44.dp)
                        .selectable(selected = isSelected, role = Role.Tab, onClick = { onSelect(tab) }),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(tab.title),
                        modifier = Modifier
                            .clip(RoundedCornerShape(17.dp))
                            .background(if (isSelected) style.button else Color.Transparent)
                            .padding(horizontal = 13.dp, vertical = 7.dp),
                        style = serviceTextStyle(14, FontWeight.SemiBold),
                        color = if (isSelected) style.onButton else style.text,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

private val ServicePageTab.title: StringResource
    get() = when (this) {
        ServicePageTab.HOME -> Res.string.compose_nav_home
        ServicePageTab.SHOWS -> Res.string.service_tab_shows
        ServicePageTab.MOVIES -> Res.string.media_movies
        ServicePageTab.MY_LIST -> Res.string.service_row_my_list
    }

@Composable
private fun NetflixRows(
    scope: ServicePageScope,
    style: ServicePageStyle,
    tab: ServicePageTab,
    serviceTab: ServiceTab,
    listState: LazyListState,
    barHeight: Dp,
) {
    val visit = scope.visit
    val service = scope.service
    val rows = remember(scope.data, serviceTab) { ServiceTabRows(scope.data, serviceTab) }
    val rowIds = rows.ids
    val wideRows = remember(visit, tab, rowIds) { rowIds.associateWith { visit.wideRow(tab, it) } }
    val openness = rememberRowOpenness(service, rows, scope.calm)
    val chosen by remember(rows, openness) { derivedStateOf { topCardOf(rows.all, openness.closed) } }
    val mayGetTop by remember(rows, openness) { derivedStateOf { mayGetTopCard(rows.all, openness.closed) } }
    val topCard = visit.topCards[tab] ?: chosen
    LaunchedEffect(tab, topCard) {
        if (topCard != null) visit.topCards[tab] = topCard
    }

    val isRowMoving = { visit.isPlainRowMoving || wideRows.values.any { it.isScrollInProgress } }
    val titleOf = { itemKey: Any ->
        if (itemKey == TOP_CARD) {
            topCard
        } else {
            val pageRow = rows.all.firstOrNull { it.row.id == itemKey && it.row.isWide }
            val items = (pageRow?.state as? ServiceRowState.Ready)?.items
            if (pageRow == null || items == null) {
                null
            } else {
                wideRows[pageRow.row.id]?.let { items[it.selected(items.size)].title }
            }
        }
    }
    RequestRowsNear(scope, listState, rowIds)
    RequestCardDetails(scope, listState, isRowMoving, titleOf)
    val preview = remember(listState) { ServicePreview() }
    // In landscape it has to leave room for a row below it.
    val topHeight = minOf(style.topCardHeight, maxOf(scope.height * 0.8f, 300.dp))
    ChooseNetflixPreview(
        preview = preview,
        data = scope.data,
        listState = listState,
        topItem = TOP_CARD,
        topHeight = topHeight,
        wideRows = wideRows,
        allowed = { scope.mayPreview },
        isRowMoving = isRowMoving,
        titleOf = titleOf,
    )
    WatchScrolls("${service.title} ${tab.name.lowercase()}", listState, isRowMoving)

    if (rows.areAllHidden) {
        ServiceNothingToShow(style, scope.onRetry, Modifier.padding(top = barHeight))
        return
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = barHeight, bottom = nuvioSafeBottomPadding(50.dp)),
    ) {
        item(key = TOP_CARD, contentType = TOP_CARD) {
            if (topCard != null) {
                NetflixTopCard(
                    title = topCard,
                    details = scope.data.detailsOf(topCard),
                    trailer = preview.trailerOf(TOP_CARD),
                    height = topHeight,
                    style = style,
                    calm = scope.calm,
                    onOpen = { scope.onOpen(topCard) },
                    onPlay = { scope.onPlay(topCard) },
                    onLongClick = { scope.onLongClick(topCard) },
                )
            } else if (mayGetTop) {
                Box(
                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().height(topHeight)
                        .clip(RoundedCornerShape(style.topCardRadius)).background(style.card.copy(alpha = 0.6f)),
                )
            }
        }
        items(rows.plan, key = { it.id }, contentType = { it.kind.cards }) { row ->
            val pageRow = rows.row(row.id) ?: return@items
            ServiceRowSlot(
                pageRow = pageRow,
                height = row.kind.cards.height,
                openness = openness,
                placeholder = { NetflixPlaceholder(row.kind.cards, scope.width, style) },
            ) { ready ->
                Column {
                    ServiceRowTitle(pageRow.title(service), style)
                    when (row.kind.cards) {
                        NetflixCards.WIDE_FIRST -> ServiceWideRow(
                            items = ready.items,
                            state = wideRows.getValue(row.id),
                            screenWidth = scope.width,
                            style = style,
                            calm = scope.calm,
                            data = scope.data,
                            trailer = preview.trailerOf(row.id),
                            label = { scope.data.labelOf(it.title) },
                            onOpen = { scope.onOpen(it.title) },
                            onLongClick = { scope.onLongClick(it.title) },
                        )
                        NetflixCards.TOP_TEN -> ServiceSideRow(
                            items = remember(ready) { ready.entries },
                            gap = 10,
                            onScrolling = { visit.setMoving(row.id, it) },
                        ) { entry ->
                            when (entry) {
                                is ServiceRowItem -> ServiceTopTenCard(
                                    item = entry,
                                    style = style,
                                    onClick = { scope.onOpen(entry.title) },
                                    onLongClick = { scope.onLongClick(entry.title) },
                                )
                                is NetflixPlace -> ServiceOpenPlaceCard(entry, style, onClick = { scope.onSearch(entry.name) })
                            }
                        }
                        NetflixCards.CONTINUE -> ServiceSideRow(
                            items = ready.items,
                            gap = 10,
                            onScrolling = { visit.setMoving(row.id, it) },
                        ) { item ->
                            ServiceContinueCard(
                                item = item,
                                style = style,
                                onClick = { scope.onOpen(item.title) },
                                onLongClick = { scope.onLongClick(item.title) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** The kinds of rows on this page and how high each is with its name. */
private enum class NetflixCards(val height: Dp) {
    WIDE_FIRST(SERVICE_ROW_TITLE_HEIGHT + (WIDE_ROW_CARD_HEIGHT + 8f).dp + WIDE_CARD_TEXT_HEIGHT),
    TOP_TEN(SERVICE_ROW_TITLE_HEIGHT + TOP_TEN_CARD_HEIGHT),
    CONTINUE(SERVICE_ROW_TITLE_HEIGHT + CONTINUE_CARD_HEIGHT + 28.dp),
}

private val ServiceRowKind.cards: NetflixCards
    get() = when (this) {
        ServiceRowKind.CONTINUE_WATCHING -> NetflixCards.CONTINUE
        ServiceRowKind.TOP_FILMS, ServiceRowKind.TOP_SHOWS -> NetflixCards.TOP_TEN
        else -> NetflixCards.WIDE_FIRST
    }

private val ServiceRow.isWide: Boolean get() = kind.cards == NetflixCards.WIDE_FIRST

@Composable
private fun NetflixPlaceholder(cards: NetflixCards, screenWidth: Dp, style: ServicePageStyle) = when (cards) {
    NetflixCards.WIDE_FIRST -> ServiceRowPlaceholder(
        style = style,
        height = WIDE_ROW_CARD_HEIGHT.dp,
        widths = listOf(WideFirstRow(minOf(screenWidth, WIDE_ROW_MAX_WIDTH).value, 1).wideWidth.dp, 118.dp),
        gap = 8.dp,
    )
    NetflixCards.TOP_TEN -> ServiceRowPlaceholder(style, 166.dp, List(4) { 106.dp }, gap = 64.dp)
    NetflixCards.CONTINUE -> ServiceRowPlaceholder(style, CONTINUE_CARD_HEIGHT, List(4) { CONTINUE_CARD_WIDTH }, gap = 10.dp)
}

/** The large card. A while after its trailer has begun to show, the text folds away and the logo gets smaller. */
@Composable
private fun NetflixTopCard(
    title: MetaPreview,
    details: ServiceCardDetails?,
    trailer: AutoTrailer?,
    height: Dp,
    style: ServicePageStyle,
    calm: Boolean,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    onLongClick: () -> Unit,
) {
    val isShowing = trailer?.source != null && trailer.showing
    var isQuiet by remember { mutableStateOf(false) }
    LaunchedEffect(isShowing) {
        isQuiet = false
        if (isShowing) {
            delay(style.quietAfterMillis)
            isQuiet = true
        }
    }
    val foldMillis = if (calm) CALM_FADE_MILLIS else style.foldMillis
    val logoScale = animateFloatAsState(if (isQuiet) 0.72f else 1f, tween(foldMillis), label = "service_top_logo")
    val still = stillAlpha(trailer)
    val shade = remember { Brush.verticalGradient(0.3f to Color.Transparent, 1f to Color(0xCC000000)) }
    val shape = RoundedCornerShape(style.topCardRadius)
    val picture = title.banner ?: title.poster
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Box(
        Modifier
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .fillMaxWidth()
            .height(height)
            .clip(shape)
            .background(style.card)
            .border(1.dp, Color.White.copy(alpha = 0.2f), shape),
    ) {
        PreviewSurface(trailer, Modifier.fillMaxSize())
        Box(
            Modifier
                .matchParentSize()
                .posterCardClickable(
                    onClick = onOpen,
                    onLongClick = onLongClick,
                    zoomImageUrl = picture,
                    zoomCornerRadius = style.topCardRadius,
                )
                .semantics { contentDescription = title.name },
        ) {
            AsyncImage(
                model = picture,
                contentDescription = null,
                modifier = Modifier.matchParentSize().graphicsLayer { alpha = still() },
                contentScale = ContentScale.Crop,
            )
            Box(Modifier.matchParentSize().background(shade))
        }
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp)) {
            ServiceTitleLogo(
                logo = details?.logo ?: title.logo,
                name = title.name,
                width = 230.dp,
                height = 84.dp,
                style = serviceTextStyle(34, FontWeight.Black, lineHeight = 1.05f),
                modifier = Modifier
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(if (isRtl) 1f else 0f, 1f)
                        scaleX = logoScale.value
                        scaleY = logoScale.value
                    }
                    .clearAndSetSemantics { },
            )
            AnimatedVisibility(
                visible = !isQuiet,
                enter = if (calm) fadeIn(tween(foldMillis)) else fadeIn(tween(foldMillis)) + expandVertically(tween(foldMillis)),
                exit = if (calm) fadeOut(tween(foldMillis)) else fadeOut(tween(foldMillis)) + shrinkVertically(tween(foldMillis)),
            ) {
                Column {
                    Text(
                        text = serviceInfo(title, details),
                        modifier = Modifier.padding(top = 8.dp),
                        style = serviceTextStyle(13),
                        color = style.softText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = details?.overview ?: title.description.orEmpty(),
                        modifier = Modifier.padding(top = 4.dp),
                        style = serviceTextStyle(14, lineHeight = 1.4f),
                        color = style.text,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ServiceButton(
                    text = stringResource(Res.string.action_play),
                    icon = Icons.Rounded.PlayArrow,
                    color = style.button,
                    onColor = style.onButton,
                    style = style,
                    onClick = onPlay,
                    modifier = Modifier.weight(1f),
                )
                ServiceButton(
                    text = stringResource(Res.string.service_more_info),
                    icon = Icons.Rounded.Info,
                    color = style.quietButton,
                    onColor = style.text,
                    style = style,
                    onClick = onOpen,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        PreviewSoundButton(trailer, Modifier.align(Alignment.TopEnd).padding(8.dp))
    }
}

/** The saved titles that are on the service. Asked for when the tab is opened. */
@Composable
private fun NetflixMyList(scope: ServicePageScope, style: ServicePageStyle, barHeight: Dp) {
    val service = scope.service
    val row = remember(scope) {
        derivedStateOf { scope.data.page.rows.firstOrNull { it.row.kind == ServiceRowKind.MY_LIST } }
    }.value ?: return
    LaunchedEffect(service, row.row.id, scope.opening) { ServicePageRepository.request(service, row.row.id) }
    when (val state = row.state) {
        ServiceRowState.Hidden -> if (row.hasFailed) {
            ServiceNothingToShow(
                style = style,
                onRetry = scope.onRetry,
                modifier = Modifier.padding(top = barHeight),
                text = stringResource(Res.string.details_failed_to_load),
            )
        } else Box(
            Modifier.fillMaxSize().padding(top = barHeight, start = 32.dp, end = 32.dp),
            contentAlignment = Alignment.Center,
        ) { ServiceNotice(stringResource(Res.string.service_my_list_empty, service.title), style) }
        else -> LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 104.dp),
            state = rememberLazyGridState().also { WatchScrolls("${service.title} my list", it) },
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp, top = barHeight + 12.dp, bottom = nuvioSafeBottomPadding(24.dp),
            ),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (state is ServiceRowState.Ready) {
                items(state.items, key = { it.key }) { item ->
                    ServicePosterCard(
                        title = item.title,
                        style = style,
                        onClick = { scope.onOpen(item.title) },
                        onLongClick = { scope.onLongClick(item.title) },
                        modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f),
                    )
                }
            } else {
                items(6) {
                    Box(
                        Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(style.cardRadius))
                            .background(style.card.copy(alpha = 0.6f)),
                    )
                }
            }
        }
    }
}

private const val TOP_CARD = "top"

/** The name's line and the tabs, each 44 dp, and a little space. */
private val BAR_HEIGHT = 94.dp
