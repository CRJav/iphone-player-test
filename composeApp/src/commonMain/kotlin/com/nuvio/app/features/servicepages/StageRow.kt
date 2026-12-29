package com.nuvio.app.features.servicepages

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.posterCardClickable
import com.nuvio.app.features.home.MetaPreview

/** The measures all rows of the page share; `cards` is still to be filled in. */
@Composable
internal fun stageRowGeometry(scope: ServicePageScope, settings: StagePageSettings): StageRowGeometry {
    val inset = WindowInsets.safeDrawing.asPaddingValues().calculateStartPadding(LocalLayoutDirection.current)
    return with(LocalDensity.current) {
        StageRowGeometry(
            cards = 0,
            // Whole pixels, as the list places them.
            cardWidth = settings.cardWidth.roundToPx().toFloat(),
            gap = settings.gap.dp.roundToPx().toFloat(),
            start = maxOf(inset, 16.dp).roundToPx().toFloat(),
            screenWidth = scope.width.roundToPx().toFloat(),
            selection = settings.selection,
        )
    }
}

/** How far the row has been moved, in px. */
internal fun LazyListState.scrolledIn(row: StageRowGeometry): Float =
    firstVisibleItemIndex * row.step + firstVisibleItemScrollOffset

/** One row of a [StagePage]. The selected card shows only in the row that is at rest. */
@Composable
internal fun StageRow(
    scope: ServicePageScope,
    settings: StagePageSettings,
    pageRow: ServicePageRow,
    openness: ServiceRowOpenness,
    listState: LazyListState,
    geometry: StageRowGeometry,
    resting: State<String?>,
    selected: State<StageSelected?>,
    label: @Composable (MetaPreview) -> String?,
) {
    val style = settings.style
    val row = pageRow.row
    val isActive by remember(resting, row.id) { derivedStateOf { resting.value == row.id } }
    val rowAlpha = animateFloatAsState(
        targetValue = if (settings.dimsOtherRows && !isActive) DIMMED_ROW else 1f,
        animationSpec = tween(if (scope.calm) CALM_FADE_MILLIS else DIM_MILLIS),
        label = "service_stage_row",
    )
    val density = LocalDensity.current
    val start = with(density) { geometry.start.toDp() }
    ServiceRowSlot(
        pageRow = pageRow,
        height = settings.rowHeight,
        openness = openness,
        placeholder = {
            ServiceRowPlaceholder(
                style = style,
                height = settings.cardHeight,
                widths = List(4) { settings.cardWidth },
                gap = settings.gap.dp,
                titleHeight = STAGE_ROW_TITLE_HEIGHT,
            )
        },
    ) { ready ->
        val own = geometry.copy(cards = ready.items.size)
        val stopsAtCards = settings.selection == StageSelection.LEFT_EDGE
        if (stopsAtCards) KeepAtRest(listState, scope.calm) { own.restDistance(listState.scrolledIn(own), travel = 0f) }
        val fling = if (stopsAtCards) {
            remember(listState, own, scope.calm) {
                RestingFling(restAnimation(scope.calm)) { _, travel -> own.restDistance(listState.scrolledIn(own), travel) }
            }
        } else {
            ScrollableDefaults.flingBehavior()
        }
        Column(Modifier.graphicsLayer { alpha = rowAlpha.value }) {
            Box(Modifier.padding(start = (start - 16.dp).coerceAtLeast(0.dp))) {
                ServiceRowTitle(pageRow.title(scope.page.service), style, height = STAGE_ROW_TITLE_HEIGHT)
            }
            Box {
                ServiceSideRow(
                    items = ready.items,
                    gap = settings.gap,
                    onScrolling = { scope.visit.setMoving(row.id, it) },
                    listState = listState,
                    contentPadding = PaddingValues(start = start, end = with(density) { own.endSpace.toDp() }),
                    flingBehavior = fling,
                ) { item ->
                    val isSelected by remember(selected, row.id, item.key) {
                        derivedStateOf { selected.value?.let { it.rowId == row.id && it.item.key == item.key } == true }
                    }
                    StageCard(
                        item = item,
                        settings = settings,
                        isGrown = isSelected,
                        calm = scope.calm,
                        label = if (settings.labelsCards) label(item.title) else null,
                        onClick = { scope.onOpenFrom(row.id, item.key, item.title, false) },
                        onLongClick = { scope.onLongClick(item.title) },
                    )
                }
                if (settings.hasFrame) StageFrame(settings, geometry, isActive, scope.calm, Modifier.matchParentSize())
            }
        }
    }
}

/** Stands still at the left edge while the cards slide under it. */
@Composable
private fun StageFrame(
    settings: StagePageSettings,
    geometry: StageRowGeometry,
    isActive: Boolean,
    calm: Boolean,
    modifier: Modifier,
) {
    val style = settings.style
    val frameAlpha = animateFloatAsState(
        targetValue = if (isActive) 1f else 0f,
        animationSpec = tween(if (calm) CALM_FADE_MILLIS else FRAME_MILLIS),
        label = "service_stage_frame",
    )
    Box(
        modifier.drawBehind {
            // Around the card, not on it.
            val line = 2.dp.toPx()
            val left = if (layoutDirection == LayoutDirection.Rtl) {
                size.width - geometry.start - geometry.cardWidth
            } else {
                geometry.start
            }
            drawRoundRect(
                color = style.frame,
                topLeft = Offset(left - line / 2, -line / 2),
                size = Size(geometry.cardWidth + line, size.height + line),
                cornerRadius = CornerRadius(style.cardRadius.toPx()),
                style = Stroke(line),
                alpha = frameAlpha.value,
            )
        },
    )
}

@Composable
private fun StageCard(
    item: ServiceRowItem,
    settings: StagePageSettings,
    isGrown: Boolean,
    calm: Boolean,
    label: String?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val style = settings.style
    val title = item.title
    val scale = animateFloatAsState(
        targetValue = if (isGrown) settings.grownCard else 1f,
        animationSpec = tween(if (calm) CALM_FADE_MILLIS else GROW_MILLIS),
        label = "service_stage_card",
    )
    val place = Modifier
        .graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
        }
        .size(settings.cardWidth, settings.cardHeight)
    val description = listOf(label ?: item.rank?.toString().orEmpty(), title.name, continueLine(item))
        .filter { it.isNotEmpty() }
        .joinToString(", ")
    if (settings.hasWideCards) {
        StageWideCard(item, style, label, description, onClick, onLongClick, place)
        return
    }
    ServicePosterCard(
        title = title,
        style = style,
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = place,
        description = description,
    ) {
        // A poster has the name on it; a picture that stands in for one hasn't.
        if (title.banner != null && (title.poster == null || title.poster == title.banner)) {
            Text(
                text = title.name,
                modifier = Modifier.align(Alignment.BottomStart).padding(start = 9.dp, end = 8.dp, bottom = 10.dp),
                style = serviceTextStyle(16, FontWeight.Bold, lineHeight = 1.1f).onPicture(),
                color = style.text,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        StageProgress(item, style, Modifier.align(Alignment.BottomStart))
    }
}

/** A wide picture with the name and, at the right, what is known about the title. */
@Composable
private fun StageWideCard(
    item: ServiceRowItem,
    style: ServicePageStyle,
    label: String?,
    description: String,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier,
) {
    val title = item.title
    val picture = item.continuePicture
    val shade = remember { Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color(0xCC000000)) }
    Box(
        modifier
            .clip(RoundedCornerShape(style.cardRadius))
            .background(style.card)
            .posterCardClickable(
                onClick = onClick,
                onLongClick = onLongClick,
                zoomImageUrl = picture,
                zoomCornerRadius = style.cardRadius,
            )
            .semantics { contentDescription = description },
    ) {
        Box(Modifier.fillMaxSize().clearAndSetSemantics { }) {
            AsyncImage(
                model = picture,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
            Box(Modifier.fillMaxSize().background(shade))
            ServiceTitleLogo(
                logo = title.logo,
                name = title.name,
                width = 120.dp,
                height = 34.dp,
                style = serviceTextStyle(16, FontWeight.Bold, lineHeight = 1.1f),
                modifier = Modifier.align(Alignment.BottomStart).padding(start = 9.dp, end = 8.dp, bottom = 10.dp),
            )
            if (label != null) {
                Text(
                    text = label,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 6.dp, end = 6.dp)
                        .background(Color.White, RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                    style = serviceTextStyle(12, FontWeight.Bold),
                    color = Color(0xFF111111),
                    maxLines = 1,
                    softWrap = false,
                )
            }
            StageProgress(item, style, Modifier.align(Alignment.BottomStart))
        }
    }
}

/** How far a title from Continue watching has been watched. */
@Composable
private fun StageProgress(item: ServiceRowItem, style: ServicePageStyle, modifier: Modifier) {
    val progress = item.progress ?: return
    Box(
        modifier
            .fillMaxWidth(progress.progressFraction.coerceIn(0f, 1f))
            .height(4.dp)
            .background(style.progress),
    )
}

private const val DIMMED_ROW = 0.45f
private const val DIM_MILLIS = 300
private const val FRAME_MILLIS = 200
private const val GROW_MILLIS = 220
