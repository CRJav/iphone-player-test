package com.nuvio.app.features.servicepages

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.posterCardClickable

/**
 * A wide picture with the name and one line under it: the facts, or for a title from Continue watching the episode and
 * the time left. On the picture stands only a logo that is already known, because the name is right below.
 */
@Composable
internal fun ShelfTextCard(
    item: ServiceRowItem,
    details: ServiceCardDetails?,
    style: ServicePageStyle,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val title = item.title
    val picture = item.continuePicture
    val logo = details?.logo ?: title.logo
    val line = continueLine(item).ifEmpty { serviceInfo(title, details) }
    val description = listOf(item.rank?.toString().orEmpty(), title.name, line).filter { it.isNotEmpty() }.joinToString(", ")
    val shade = remember { Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color(0xCC000000)) }
    Column(modifier.width(SHELF_CARD_WIDTH)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(SHELF_CARD_HEIGHT)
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
                if (!logo.isNullOrBlank()) {
                    Box(Modifier.fillMaxSize().background(shade))
                    ServiceTitleLogo(
                        logo = logo,
                        name = title.name,
                        width = 130.dp,
                        height = 40.dp,
                        style = serviceTextStyle(17, FontWeight.Bold, lineHeight = 1.1f),
                        modifier = Modifier.align(Alignment.BottomStart).padding(start = 9.dp, bottom = 11.dp),
                    )
                }
                item.progress?.let { progress ->
                    Box(
                        Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth(progress.progressFraction.coerceIn(0f, 1f))
                            .height(4.dp)
                            .background(style.progress),
                    )
                }
            }
        }
        Column(
            Modifier
                .fillMaxWidth()
                .height(SHELF_CARD_TEXT_HEIGHT)
                // The text belongs to the card; VoiceOver has it from the picture.
                .pointerInput(onClick) { detectTapGestures { onClick() } }
                .clearAndSetSemantics { }
                .padding(top = 7.dp),
        ) {
            Text(
                text = title.name,
                style = serviceTextStyle(14, FontWeight.Bold),
                color = style.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = line,
                style = serviceTextStyle(13),
                color = style.softText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** A high picture with the label, the logo or name and the genre at the bottom. */
@Composable
internal fun ShelfLargeCard(
    item: ServiceRowItem,
    details: ServiceCardDetails?,
    label: String?,
    style: ServicePageStyle,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val title = item.title
    // The wide picture has no letters on it, a poster has.
    val picture = title.banner ?: title.poster
    val hasNameOnIt = title.banner == null && title.poster != null
    val genre = (details?.genres.orEmpty() + title.genres).firstOrNull { it.isNotBlank() }
    val description = listOfNotNull(label, title.name, genre).joinToString(", ")
    val shade = remember { Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color(0xCC000000)) }
    Box(
        modifier
            .size(SHELF_CARD_WIDTH, SHELF_LARGE_CARD_HEIGHT)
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
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (label != null) LargeCardLine(label, style)
                if (!hasNameOnIt) {
                    ServiceTitleLogo(
                        logo = details?.logo ?: title.logo,
                        name = title.name,
                        width = 180.dp,
                        height = 56.dp,
                        style = serviceTextStyle(24, FontWeight.Black, lineHeight = 1.05f),
                        centered = true,
                    )
                }
                if (genre != null) LargeCardLine(genre, style)
            }
        }
    }
}

@Composable
private fun LargeCardLine(text: String, style: ServicePageStyle) {
    Text(
        text = text,
        style = serviceTextStyle(13).onPicture(),
        color = style.softText,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

internal val SHELF_CARD_WIDTH = 210.dp
internal val SHELF_LARGE_CARD_HEIGHT = 300.dp
internal val SHELF_CARD_HEIGHT = 118.dp
internal val SHELF_CARD_TEXT_HEIGHT = 44.dp
