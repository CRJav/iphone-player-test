package com.nuvio.app.features.servicepages

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.posterCardClickable
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.components.continueWatchingTimeLeft
import com.nuvio.app.features.watchprogress.toContinueWatchingItem
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.home_continue_watching_hours_minutes_left
import nuvio.composeapp.generated.resources.home_continue_watching_minutes_left
import nuvio.composeapp.generated.resources.streams_episode_badge
import org.jetbrains.compose.resources.stringResource

/** A plain row that scrolls sideways. [onScrolling] is told when it begins and ends to move. */
@Composable
internal fun <T : ServiceRowEntry> ServiceSideRow(
    items: List<T>,
    gap: Int,
    onScrolling: (Boolean) -> Unit,
    listState: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp),
    flingBehavior: FlingBehavior = ScrollableDefaults.flingBehavior(),
    card: @Composable (T) -> Unit,
) {
    LaunchedEffect(listState) {
        try {
            snapshotFlow { listState.isScrollInProgress }.collect { onScrolling(it) }
        } finally {
            onScrolling(false)
        }
    }
    LazyRow(
        state = listState,
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(gap.dp),
        flingBehavior = flingBehavior,
    ) {
        items(items, key = { it.key }) { card(it) }
    }
}

/** One poster, as in My list. [overlay] is drawn on it; VoiceOver reads only [description]. */
@Composable
internal fun ServicePosterCard(
    title: MetaPreview,
    style: ServicePageStyle,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    description: String = title.name,
    overlay: @Composable BoxScope.() -> Unit = { },
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(style.cardRadius))
            .background(style.card)
            .posterCardClickable(
                onClick = onClick,
                onLongClick = onLongClick,
                zoomImageUrl = title.poster ?: title.banner,
                zoomCornerRadius = style.cardRadius,
            )
            .semantics { contentDescription = description },
    ) {
        ServicePosterPicture(title, style, Modifier.matchParentSize().clearAndSetSemantics { })
        Box(Modifier.matchParentSize().clearAndSetSemantics { }, content = overlay)
    }
}

/** A poster with its place in the Top 10 as a large outlined number behind its left edge. */
@Composable
internal fun ServiceTopTenCard(
    item: ServiceRowItem,
    style: ServicePageStyle,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val number = item.rank?.toString().orEmpty()
    NumberedCard(number, style, onClick) { place ->
        ServicePosterCard(
            title = item.title,
            style = style,
            onClick = onClick,
            onLongClick = onLongClick,
            modifier = place,
            description = if (number.isEmpty()) item.title.name else "$number, ${item.title.name}",
        )
    }
}

/**
 * A place whose title isn't known for certain, with Netflix's own name and picture. Its picture is a wide one, so it is
 * shown whole above the name. It has no menu, because there is no title to save.
 */
@Composable
internal fun ServiceOpenPlaceCard(place: NetflixPlace, style: ServicePageStyle, onClick: () -> Unit) {
    NumberedCard(place.rank.toString(), style, onClick) { modifier ->
        Box(
            modifier = modifier
                .clip(RoundedCornerShape(style.cardRadius))
                .background(style.card)
                .clickable(onClick = onClick)
                .semantics { contentDescription = "${place.rank}, ${place.name}" },
        ) {
            Column(Modifier.fillMaxSize().clearAndSetSemantics { }) {
                if (place.picture != null) {
                    AsyncImage(
                        model = place.picture,
                        contentDescription = null,
                        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                        contentScale = ContentScale.Crop,
                    )
                }
                Box(Modifier.weight(1f).fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = place.name,
                        style = serviceTextStyle(15, FontWeight.Bold),
                        color = style.text,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** The room of a card in the Top 10 with its [number]. [card] is drawn with the modifier it gets: its place and size. */
@Composable
private fun NumberedCard(
    number: String,
    style: ServicePageStyle,
    onClick: () -> Unit,
    card: @Composable (Modifier) -> Unit,
) {
    val measurer = rememberTextMeasurer()
    val textStyle = serviceTextStyle(if (number.length > 1) 118 else 136, FontWeight.Black, lineHeight = 1f)
    Box(
        modifier = Modifier
            // Two digits need more room, or the poster hides the second.
            .size(width = if (number.length > 1) 206.dp else 160.dp, height = TOP_TEN_CARD_HEIGHT)
            .pointerInput(onClick) { detectTapGestures { onClick() } }
            .drawWithCache {
                val text = measurer.measure(number, textStyle, softWrap = false, maxLines = 1)
                val outline = Stroke(width = 3.dp.toPx())
                val place = Offset(
                    x = if (layoutDirection == LayoutDirection.Rtl) size.width - text.size.width else 0f,
                    y = size.height - 6.dp.toPx() - text.firstBaseline,
                )
                onDrawBehind {
                    drawText(text, color = style.pageMiddle, topLeft = place)
                    drawText(text, color = NUMBER_OUTLINE, topLeft = place, drawStyle = outline)
                }
            },
    ) {
        card(Modifier.align(Alignment.TopEnd).width(106.dp).height(166.dp))
    }
}

/** A wide card with how far it has been watched. The episode and the time left stand under it, or with [lineOnCard] on it. */
@Composable
internal fun ServiceContinueCard(
    item: ServiceRowItem,
    style: ServicePageStyle,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = CONTINUE_CARD_WIDTH,
    height: Dp = CONTINUE_CARD_HEIGHT,
    lineOnCard: Boolean = false,
) {
    val title = item.title
    val entry = item.progress
    val picture = item.continuePicture
    val shape = RoundedCornerShape(style.cardRadius)
    val line = continueLine(item)
    val shade = remember { Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color(0xBB000000)) }
    Column(modifier.width(width)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(height)
                .clip(shape)
                .background(style.card)
                .posterCardClickable(
                    onClick = onClick,
                    onLongClick = onLongClick,
                    zoomImageUrl = picture,
                    zoomCornerRadius = style.cardRadius,
                )
                .semantics { contentDescription = listOf(title.name, line).filter { it.isNotEmpty() }.joinToString(", ") },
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
                    width = 130.dp,
                    height = 40.dp,
                    style = serviceTextStyle(17, FontWeight.Bold, lineHeight = 1.1f),
                    modifier = Modifier.align(Alignment.BottomStart).padding(start = 10.dp, bottom = if (lineOnCard) 32.dp else 12.dp),
                )
                if (lineOnCard) {
                    Text(
                        text = line,
                        modifier = Modifier.align(Alignment.BottomStart).padding(start = 10.dp, end = 8.dp, bottom = 9.dp),
                        style = serviceTextStyle(13),
                        color = style.softText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth(entry?.progressFraction?.coerceIn(0f, 1f) ?: 0f)
                        .height(4.dp)
                        .background(style.progress),
                )
            }
        }
        if (!lineOnCard) {
            Text(
                text = line,
                modifier = Modifier.padding(top = 6.dp).clearAndSetSemantics { },
                style = serviceTextStyle(13),
                color = style.softText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The picture of its card in Continue watching. */
internal val ServiceRowItem.continuePicture: String?
    get() = title.banner ?: progress?.episodeThumbnail ?: title.poster

/** The episode and the time left; empty for a title that isn't from Continue watching. */
@Composable
internal fun continueLine(item: ServiceRowItem): String {
    val entry = item.progress ?: return ""
    val season = entry.seasonNumber
    val number = entry.episodeNumber
    val episode = if (season != null && number != null) {
        stringResource(Res.string.streams_episode_badge, season, number)
    } else {
        null
    }
    val left = remember(entry) { continueWatchingTimeLeft(entry.toContinueWatchingItem()) }
    val time = when {
        left == null -> null
        left.hours > 0L -> stringResource(Res.string.home_continue_watching_hours_minutes_left, left.hours, left.minutes)
        else -> stringResource(Res.string.home_continue_watching_minutes_left, left.minutes)
    }
    return listOfNotNull(episode, time).joinToString(" · ")
}

private val NUMBER_OUTLINE = Color(0xFF8D8B90)
internal val TOP_TEN_CARD_HEIGHT = 170.dp
internal val CONTINUE_CARD_WIDTH = 210.dp
internal val CONTINUE_CARD_HEIGHT = 118.dp
