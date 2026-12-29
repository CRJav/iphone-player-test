package com.nuvio.app.features.servicepages

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.trailer.AutoTrailer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** The selected card of the row at rest. */
internal data class StageSelected(val rowId: String, val item: ServiceRowItem)

/** One picture on its way in; the ones before it lie below until it is completely there. */
@Stable
private class StagePicture(val url: String?) {
    val alpha = Animatable(0f)

    /** Loaded, or it never will be. */
    var isReady by mutableStateOf(url == null)
}

/**
 * Shows the selected title over the rows. Swiping through a row changes it as it goes, but not for a card that is passed
 * in a moment. From the bottom: ground, trailer, pictures, shade, text. While a trailer runs only the pictures fade; the
 * whole has an [alpha] only without one, because the trailer shows through a hole.
 */
@Composable
internal fun StageUpperHalf(
    settings: StagePageSettings,
    selected: () -> StageSelected?,
    details: Map<ServiceTitleKey, ServiceCardDetails>,
    trailer: AutoTrailer?,
    height: Dp,
    calm: Boolean,
    alpha: () -> Float,
    label: @Composable (MetaPreview) -> String?,
    modifier: Modifier = Modifier,
) {
    val style = settings.style
    val now = selected()
    var shown by remember { mutableStateOf(now) }
    LaunchedEffect(now) {
        // A row that is still loading leaves the title before it.
        if (now == null) return@LaunchedEffect
        if (shown != null) delay(FOLLOW_MILLIS)
        shown = now
    }
    val item = shown?.item
    val url = item?.title?.let { it.banner ?: it.poster }
    val pictures = remember { mutableStateListOf<StagePicture>() }
    LaunchedEffect(item?.title?.stableKey(), url) {
        if (item == null) return@LaunchedEffect
        val next = pictures.lastOrNull()?.takeIf { it.url == url } ?: StagePicture(url).also { pictures.add(it) }
        if (pictures.size == 1) {
            next.alpha.snapTo(1f)
            return@LaunchedEffect
        }
        while (pictures.size > MOST_PICTURES) pictures.removeAt(0)
        withTimeoutOrNull(PICTURE_WAIT_MILLIS) { snapshotFlow { next.isReady }.first { it } }
        next.alpha.animateTo(1f, tween(if (calm) CALM_FADE_MILLIS else PICTURE_MILLIS))
        pictures.removeAll { it !== next }
    }
    val still = stillAlpha(trailer)
    val shade = remember(style) {
        Brush.verticalGradient(
            0f to Color.Black.copy(alpha = 0.33f),
            0.25f to Color.Transparent,
            0.38f to Color.Transparent,
            0.62f to Color.Black.copy(alpha = 0.6f),
            0.98f to style.pageMiddle,
        )
    }
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .graphicsLayer { this.alpha = if (trailer?.source != null) 1f else alpha() }
            .clipToBounds()
            .background(style.pageMiddle),
    ) {
        PreviewSurface(trailer, Modifier.fillMaxSize())
        pictures.forEach { picture ->
            key(picture) {
                AsyncImage(
                    model = picture.url,
                    contentDescription = null,
                    modifier = Modifier.matchParentSize().graphicsLayer { this.alpha = picture.alpha.value * still() },
                    contentScale = ContentScale.Crop,
                    onSuccess = { picture.isReady = true },
                    onError = { picture.isReady = true },
                )
            }
        }
        Box(Modifier.matchParentSize().background(shade))
        if (item != null) {
            key(item.title.stableKey()) {
                StageText(
                    item = item,
                    details = item.title.serviceTitleKey()?.let { details[it] },
                    news = label(item.title),
                    settings = settings,
                    isLow = height < LOW,
                    calm = calm,
                    modifier = Modifier.align(Alignment.BottomStart),
                )
            }
        }
        PreviewSoundButton(trailer, Modifier.align(Alignment.TopEnd).belowStageBar())
    }
}

@Composable
private fun StageText(
    item: ServiceRowItem,
    details: ServiceCardDetails?,
    news: String?,
    settings: StagePageSettings,
    isLow: Boolean,
    calm: Boolean,
    modifier: Modifier,
) {
    val style = settings.style
    val title = item.title
    val fade = remember { Animatable(0f) }
    LaunchedEffect(Unit) { fade.animateTo(1f, tween(if (calm) CALM_FADE_MILLIS else TEXT_MILLIS)) }
    Column(
        modifier
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .widthIn(max = 520.dp)
            .padding(start = 16.dp, end = 16.dp, bottom = 8.dp)
            .graphicsLayer { alpha = fade.value },
    ) {
        ServiceTitleLogo(
            logo = details?.logo ?: title.logo,
            name = title.name,
            width = 220.dp,
            height = if (isLow) 34.dp else 58.dp,
            style = serviceTextStyle(if (isLow) 22 else 30, FontWeight.Black, lineHeight = 1.05f),
        )
        StageNews(news, settings, Modifier.padding(top = 6.dp))
        Text(
            text = continueLine(item).ifEmpty { serviceInfo(title, details) },
            modifier = Modifier.padding(top = 6.dp),
            style = serviceTextStyle(13),
            color = style.softText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val text = details?.overview ?: title.description
        if (!isLow && !text.isNullOrBlank()) {
            Text(
                text = text,
                modifier = Modifier.padding(top = 5.dp),
                style = serviceTextStyle(14, lineHeight = 1.4f),
                color = style.text,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Less than this has room only for the name and the facts. */
private val LOW = 240.dp
private const val MOST_PICTURES = 4
private const val FOLLOW_MILLIS = 80L
private const val PICTURE_WAIT_MILLIS = 700L
private const val PICTURE_MILLIS = 400
private const val TEXT_MILLIS = 300
