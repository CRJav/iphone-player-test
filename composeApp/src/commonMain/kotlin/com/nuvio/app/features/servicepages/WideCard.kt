package com.nuvio.app.features.servicepages

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.posterCardClickable
import com.nuvio.app.features.trailer.AutoTrailer
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A row whose first card is wide, with the text of that card under it. [trailer] is the preview of the selected card and
 * null for every row that has none now. [label] is what stands on a wide card at the right.
 */
@Composable
internal fun ServiceWideRow(
    items: List<ServiceRowItem>,
    state: WideRowState,
    screenWidth: Dp,
    style: ServicePageStyle,
    calm: Boolean,
    details: Map<ServiceTitleKey, ServiceCardDetails>,
    trailer: AutoTrailer?,
    label: @Composable (ServiceRowItem) -> String?,
    onOpen: (ServiceRowItem) -> Unit,
    onLongClick: (ServiceRowItem) -> Unit,
    /** Else only the line of facts stands under the row. */
    showsText: Boolean = true,
) {
    val row = remember(screenWidth, items.size) {
        WideFirstRow(minOf(screenWidth, WIDE_ROW_MAX_WIDTH).value, items.size)
    }
    val selected by remember(state, items.size) { derivedStateOf { state.selected(items.size) } }
    Column {
        WideFirstRowView(
            state = state,
            row = row,
            cardCount = items.size,
            cardKey = { items[it].key },
            calm = calm,
            modifier = Modifier.padding(vertical = 4.dp),
        ) { index, isWide ->
            val item = items[index]
            WideCard(
                item = item,
                details = item.title.serviceTitleKey()?.let { details[it] },
                isWide = isWide,
                wideWidth = row.wideWidth.dp,
                wideness = { state.wideness(index) },
                style = style,
                label = if (isWide) label(item) else null,
                trailer = trailer.takeIf { index == selected },
                onClick = { onOpen(item) },
                onLongClick = { onLongClick(item) },
            )
        }
        WideCardText(items[selected], details, state, style, showsText)
    }
}

@Composable
private fun WideCardText(
    item: ServiceRowItem,
    details: Map<ServiceTitleKey, ServiceCardDetails>,
    state: WideRowState,
    style: ServicePageStyle,
    showsText: Boolean,
) {
    val known = item.title.serviceTitleKey()?.let { details[it] }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (showsText) WIDE_CARD_TEXT_HEIGHT else WIDE_CARD_INFO_HEIGHT)
            .graphicsLayer {
                val position = state.position
                alpha = (1f - abs(position - position.roundToInt()) * 3f).coerceIn(0f, 1f)
            }
            .padding(start = 16.dp, end = 16.dp, top = 8.dp),
    ) {
        Text(
            text = serviceInfo(item.title, known),
            style = serviceTextStyle(13),
            color = style.softText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (showsText) {
            Text(
                text = known?.overview ?: item.title.description.orEmpty(),
                modifier = Modifier.padding(top = 4.dp),
                style = serviceTextStyle(14, lineHeight = 1.4f),
                color = style.text,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** From the bottom: trailer, poster, wide picture, shade, logo and label, frame, speaker. The first alone never fades. */
@Composable
private fun WideCard(
    item: ServiceRowItem,
    details: ServiceCardDetails?,
    isWide: Boolean,
    wideWidth: Dp,
    wideness: () -> Float,
    style: ServicePageStyle,
    label: String?,
    trailer: AutoTrailer?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val title = item.title
    val widePicture = title.banner ?: title.poster
    var hasWidePicture by remember(widePicture) { mutableStateOf(false) }
    val still = stillAlpha(trailer)
    val shade = remember { Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color(0xBB000000)) }
    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(style.cardRadius)).background(style.card)) {
        // Always as wide as the wide card, so that neither the picture nor the video is scaled while the card grows.
        PreviewSurface(trailer, Modifier.align(Alignment.Center).requiredWidth(wideWidth).fillMaxHeight())
        Box(
            Modifier
                .matchParentSize()
                .posterCardClickable(
                    onClick = onClick,
                    onLongClick = onLongClick,
                    zoomImageUrl = if (isWide) widePicture else title.poster ?: title.banner,
                    zoomCornerRadius = style.cardRadius,
                )
                .semantics { contentDescription = listOfNotNull(title.name, label).joinToString(", ") },
        ) {
            Box(Modifier.matchParentSize().clearAndSetSemantics { }) {
                ServicePosterPicture(
                    title = title,
                    style = style,
                    modifier = Modifier.matchParentSize(),
                    // Under a finished wide picture it is only in the way of the trailer.
                    alpha = { if (isWide && hasWidePicture && wideness() > 0.99f) 0f else still() },
                )
                if (isWide) {
                    AsyncImage(
                        model = widePicture,
                        contentDescription = null,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .requiredWidth(wideWidth)
                            .fillMaxHeight()
                            .graphicsLayer { alpha = wideness() * still() },
                        contentScale = ContentScale.Crop,
                        onSuccess = { hasWidePicture = true },
                    )
                    Box(Modifier.matchParentSize().graphicsLayer { alpha = wideness() }.background(shade))
                    Box(
                        Modifier
                            .matchParentSize()
                            .wrapContentWidth(Alignment.Start, unbounded = true)
                            .width(wideWidth)
                            .graphicsLayer { alpha = wideness() }
                            .padding(start = 10.dp, bottom = 11.dp),
                        contentAlignment = Alignment.BottomStart,
                    ) {
                        ServiceTitleLogo(
                            logo = details?.logo ?: title.logo,
                            name = title.name,
                            width = wideWidth * 0.52f,
                            height = 56.dp,
                            style = serviceTextStyle(20, FontWeight.Bold, lineHeight = 1.1f),
                        )
                    }
                    if (label != null) {
                        Text(
                            text = label,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .graphicsLayer { alpha = (wideness() * 2f - 1f).coerceIn(0f, 1f) }
                                .padding(end = 8.dp, bottom = 10.dp)
                                .background(Color(0x99000000), RoundedCornerShape(4.dp))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                            style = serviceTextStyle(13),
                            color = Color.White,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
        if (isWide) {
            Box(
                Modifier.matchParentSize().drawWithCache {
                    val line = 1.5.dp.toPx()
                    val stroke = Stroke(line)
                    val radius = CornerRadius(style.cardRadius.toPx() - line / 2)
                    val inside = Size(size.width - line, size.height - line)
                    onDrawBehind {
                        drawRoundRect(
                            color = style.frame,
                            topLeft = Offset(line / 2, line / 2),
                            size = inside,
                            cornerRadius = radius,
                            style = stroke,
                            alpha = wideness(),
                        )
                    }
                },
            )
        }
        PreviewSoundButton(trailer, Modifier.align(Alignment.TopEnd).padding(4.dp))
    }
}

/** An info line and three lines of text. */
internal val WIDE_CARD_TEXT_HEIGHT = 92.dp

/** The info line alone. */
internal val WIDE_CARD_INFO_HEIGHT = 40.dp
