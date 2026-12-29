package com.nuvio.app.features.servicepages

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.NuvioBackButton
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.features.collection.TmdbCollectionMediaType
import com.nuvio.app.features.details.DetailTopState
import com.nuvio.app.features.details.HeroTrailerAudioState
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.components.HeroTrailerPlayerSurface
import com.nuvio.app.features.details.formatRuntimeForDisplay
import com.nuvio.app.features.details.formatRuntimeFromMinutes
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.trailer.AutoTrailer
import com.nuvio.app.features.trailer.TrailerSoundButton
import kotlin.math.roundToInt
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_play
import nuvio.composeapp.generated.resources.action_retry
import nuvio.composeapp.generated.resources.collections_folder_empty_items
import nuvio.composeapp.generated.resources.details_season_count
import nuvio.composeapp.generated.resources.service_label_new
import nuvio.composeapp.generated.resources.service_label_rank_films
import nuvio.composeapp.generated.resources.service_label_rank_shows
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** The app's font in a size of the drawings, with a line height that fits it. */
@Composable
internal fun serviceTextStyle(size: Int, weight: FontWeight = FontWeight.Normal, lineHeight: Float = 1.3f): TextStyle =
    MaterialTheme.typography.bodyMedium.copy(
        fontSize = size.sp,
        lineHeight = (size * lineHeight).sp,
        fontWeight = weight,
        letterSpacing = 0.sp,
    )

/** For text that stands on a picture. */
internal fun TextStyle.onPicture(): TextStyle =
    copy(shadow = Shadow(color = Color(0x99000000), offset = Offset(0f, 2f), blurRadius = 10f))

/**
 * The trailer inside a card or behind the title page's logo. It has to be the lowest thing there, and nothing around it
 * may fade: the still above it does, see [stillAlpha].
 */
@Composable
internal fun PreviewSurface(trailer: AutoTrailer?, modifier: Modifier) {
    val source = trailer?.source ?: return
    HeroTrailerPlayerSurface(
        sourceUrl = source.videoUrl,
        sourceAudioUrl = source.audioUrl?.takeIf { it.isNotBlank() },
        playWhenReady = true,
        muted = false,
        modifier = modifier,
        onReady = trailer::ready,
        onEnded = trailer::end,
        onError = trailer::end,
    )
}

/** The alpha of everything that hides the trailer. Back at 1 at once when the trailer ends. Read it while drawing. */
@Composable
internal fun stillAlpha(trailer: AutoTrailer?): () -> Float {
    val shown = animateFloatAsState(
        targetValue = if (trailer?.showing == true) 1f else 0f,
        animationSpec = tween(TRAILER_FADE_MILLIS),
        label = "service_page_trailer",
    )
    return { if (trailer?.source != null) 1f - shown.value else 1f }
}

/** The speaker, only while a trailer shows. */
@Composable
internal fun PreviewSoundButton(trailer: AutoTrailer?, modifier: Modifier = Modifier) {
    if (trailer?.source == null || !trailer.showing) return
    val muted by HeroTrailerAudioState.muted.collectAsState()
    TrailerSoundButton(muted = muted, onClick = HeroTrailerAudioState::toggleMuted, modifier = modifier)
}

/** The title's logo in a box of this size, at its lower left or lower center; the name in letters when there is none. */
@Composable
internal fun ServiceTitleLogo(
    logo: String?,
    name: String,
    width: Dp,
    height: Dp,
    style: TextStyle,
    modifier: Modifier = Modifier,
    centered: Boolean = false,
) {
    var hasFailed by remember(logo) { mutableStateOf(false) }
    if (logo.isNullOrBlank() || hasFailed) {
        Text(
            text = name,
            modifier = modifier.widthIn(max = width),
            style = style.onPicture(),
            color = Color.White,
            textAlign = if (centered) TextAlign.Center else null,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    } else {
        AsyncImage(
            model = logo,
            contentDescription = name,
            modifier = modifier.size(width, height),
            alignment = when {
                centered -> Alignment.BottomCenter
                LocalLayoutDirection.current == LayoutDirection.Rtl -> Alignment.BottomEnd
                else -> Alignment.BottomStart
            },
            contentScale = ContentScale.Fit,
            onError = { hasFailed = true },
        )
    }
}

/** What [labels] say in words; null when there is nothing to say. The place in the Top 10 comes first. */
@Composable
internal fun serviceLabelText(title: MetaPreview, labels: ServiceLabels): String? = when {
    labels.rank != null -> stringResource(
        if (historyMediaType(title.type) == TmdbCollectionMediaType.TV) {
            Res.string.service_label_rank_shows
        } else {
            Res.string.service_label_rank_films
        },
        labels.rank,
    )
    labels.isNew -> stringResource(Res.string.service_label_new)
    else -> null
}

/** The line under a card and on the title page. [meta] fills in what the page's own answers don't have. */
@Composable
internal fun serviceInfo(title: MetaPreview, details: ServiceCardDetails?, meta: MetaDetails? = null): String {
    val seasons = details?.seasons ?: remember(meta) { meta?.seasonCount() }
    val minutes = details?.runtimeMinutes
    val length = if (seasons != null) {
        pluralStringResource(Res.plurals.details_season_count, seasons, seasons)
    } else {
        remember(minutes, meta?.runtime) {
            minutes?.let { formatRuntimeFromMinutes(it) } ?: formatRuntimeForDisplay(meta?.runtime)
        }
    }
    return serviceInfoLine(
        genre = (details?.genres.orEmpty() + title.genres + meta?.genres.orEmpty()).firstOrNull(),
        releaseInfo = title.releaseInfo ?: meta?.releaseInfo,
        length = length,
        certification = details?.certification ?: meta?.ageRating,
    )
}

private fun MetaDetails.seasonCount(): Int? =
    videos.mapNotNull { it.season }.filter { it > 0 }.distinct().size.takeIf { it > 0 }

/** A row's name; together with its margins [height] high. */
@Composable
internal fun ServiceRowTitle(text: String, style: ServicePageStyle, height: Dp = SERVICE_ROW_TITLE_HEIGHT) {
    Box(
        modifier = Modifier.fillMaxWidth().height(height).padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
        contentAlignment = Alignment.BottomStart,
    ) {
        Text(
            text = text,
            modifier = Modifier.semantics { heading() },
            style = serviceTextStyle(18, FontWeight.Bold),
            color = style.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The place of a row in the page's list, [height] high from the start, so that nothing moves when the row has loaded. A
 * row with nothing to show closes, and stays closed while it is asked for again.
 */
@Composable
internal fun ServiceRowSlot(
    state: ServiceRowState,
    height: Dp,
    calm: Boolean,
    placeholder: @Composable () -> Unit,
    content: @Composable (ServiceRowState.Ready) -> Unit,
) {
    var wasClosed by rememberSaveable { mutableStateOf(false) }
    val isOpen = when (state) {
        is ServiceRowState.Ready -> true
        ServiceRowState.Hidden -> false
        ServiceRowState.Loading -> !wasClosed
    }
    SideEffect { wasClosed = !isOpen }
    val openness = animateFloatAsState(
        targetValue = if (isOpen) 1f else 0f,
        animationSpec = tween(if (calm) CALM_FADE_MILLIS else SLOT_MILLIS),
        label = "service_page_row",
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clipToBounds()
            .layout { measurable, constraints ->
                val full = height.roundToPx()
                val placeable = measurable.measure(constraints.copy(minHeight = full, maxHeight = full))
                layout(placeable.width, (full * openness.value).roundToInt()) { placeable.place(0, 0) }
            },
    ) {
        when (state) {
            is ServiceRowState.Ready -> content(state)
            ServiceRowState.Loading -> if (isOpen) placeholder()
            ServiceRowState.Hidden -> Unit
        }
    }
}

/** Still, dim cards where a row will be: [widths] from the left. */
@Composable
internal fun ServiceRowPlaceholder(
    style: ServicePageStyle,
    height: Dp,
    widths: List<Dp>,
    gap: Dp,
    titleHeight: Dp = SERVICE_ROW_TITLE_HEIGHT,
) {
    Row(
        modifier = Modifier.fillMaxWidth().clipToBounds().padding(start = 16.dp, top = titleHeight),
        horizontalArrangement = Arrangement.spacedBy(gap),
    ) {
        widths.forEach { width ->
            Box(
                Modifier.width(width).height(height).clip(RoundedCornerShape(style.cardRadius))
                    .background(style.card.copy(alpha = 0.6f)),
            )
        }
    }
}

/** Which of the [count] titles a top shows. */
@Composable
internal fun ServiceTopDots(count: Int, current: Int, calm: Boolean, style: ServicePageStyle, modifier: Modifier = Modifier) {
    Row(modifier.clearAndSetSemantics { }, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        repeat(count) { index ->
            val isCurrent = index == current
            val width = animateFloatAsState(
                targetValue = if (isCurrent) 18f else 7f,
                animationSpec = tween(if (calm) 0 else DOT_MILLIS),
                label = "service_top_dot",
            )
            Box(
                Modifier.width(width.value.dp).height(7.dp).clip(CircleShape)
                    .background(if (isCurrent) style.text else style.text.copy(alpha = 0.4f)),
            )
        }
    }
}

/** In place of the page, or of My list, when there is nothing to show and asking again may help. */
@Composable
internal fun ServiceNothingToShow(
    style: ServicePageStyle,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    text: String = stringResource(Res.string.collections_folder_empty_items),
) {
    Column(
        modifier.fillMaxSize().padding(start = 32.dp, end = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ServiceNotice(text, style)
        ServiceButton(
            text = stringResource(Res.string.action_retry),
            icon = null,
            color = style.button,
            onColor = style.onButton,
            style = style,
            onClick = onRetry,
        )
    }
}

@Composable
internal fun ServiceNotice(text: String, style: ServicePageStyle) {
    Text(text = text, style = serviceTextStyle(16), color = style.softText, textAlign = TextAlign.Center)
}

/**
 * The title page's Play. [isStarting]: it was pressed on the card and waits for the title, which may not have loaded
 * ([page] is null then). It looks as usual, only with a turning ring for its icon, and takes no second press.
 */
@Composable
internal fun ServicePlayButton(page: DetailTopState?, isStarting: Boolean, style: ServicePageStyle, modifier: Modifier) {
    val canPlay = page?.playEnabled == true
    ServiceButton(
        text = page?.playLabel?.takeIf { canPlay || !isStarting } ?: stringResource(Res.string.action_play),
        icon = Icons.Rounded.PlayArrow.takeIf { canPlay || isStarting },
        color = style.button,
        onColor = style.onButton,
        style = style,
        onClick = { if (!isStarting) page?.onPlayClick?.invoke() },
        modifier = modifier,
        enabled = canPlay || isStarting,
        onLongClick = page?.onPlayLongClick.takeUnless { isStarting },
        progress = page?.playProgress,
        isBusy = isStarting,
    )
}

/** At least 44 dp high. [progress], 0 to 1, is a line along the lower edge; [isBusy] shows a turning ring for the icon. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ServiceButton(
    text: String,
    icon: ImageVector?,
    color: Color,
    onColor: Color,
    style: ServicePageStyle,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    progress: Float? = null,
    isBusy: Boolean = false,
) {
    val content = if (enabled) onColor else style.softText
    Row(
        modifier = modifier
            .height(44.dp)
            .clip(RoundedCornerShape(style.buttonRadius))
            .background(if (enabled) color else style.quietButton)
            .drawBehind {
                if (progress == null) return@drawBehind
                val line = 4.dp.toPx()
                val done = size.width * progress.coerceIn(0f, 1f)
                val left = if (layoutDirection == LayoutDirection.Rtl) size.width - done else 0f
                drawRect(style.progress, topLeft = Offset(left, size.height - line), size = Size(done, line))
            }
            .combinedClickable(enabled = enabled, role = Role.Button, onLongClick = onLongClick, onClick = onClick)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isBusy) {
            NuvioLoadingIndicator(color = content, size = 20.dp)
            Spacer(Modifier.width(8.dp))
        } else if (icon != null) {
            Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = text,
            style = serviceTextStyle(16, FontWeight.Bold),
            color = content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A poster that fills [modifier]; the name in letters when the title has none. */
@Composable
internal fun ServicePosterPicture(title: MetaPreview, style: ServicePageStyle, modifier: Modifier, alpha: () -> Float = { 1f }) {
    Box(modifier = modifier.graphicsLayer { this.alpha = alpha() }, contentAlignment = Alignment.Center) {
        val poster = title.poster ?: title.banner
        if (poster == null) {
            Text(
                text = title.name,
                modifier = Modifier.padding(8.dp),
                style = serviceTextStyle(15, FontWeight.Bold),
                color = style.text,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            AsyncImage(
                model = poster,
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

/** The way back and the name. A dark ground comes in behind them when the rows get there. */
@Composable
internal fun ServicePageBar(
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
            .height(SERVICE_BAR_HEIGHT)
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

/** A little larger under the finger; the cards beside it stay where they are. No trailer runs in these cards. */
@Composable
internal fun Modifier.growWhilePressed(calm: Boolean, grown: Float = 1.05f): Modifier {
    if (calm) return this
    var isPressed by remember { mutableStateOf(false) }
    val scale = animateFloatAsState(if (isPressed) grown else 1f, tween(PRESS_MILLIS), label = "service_card_press")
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

internal val SERVICE_ROW_TITLE_HEIGHT = 56.dp
internal val SERVICE_BAR_HEIGHT = 48.dp
private const val TRAILER_FADE_MILLIS = 300
private const val SLOT_MILLIS = 300
private const val DOT_MILLIS = 300
private const val PRESS_MILLIS = 200
