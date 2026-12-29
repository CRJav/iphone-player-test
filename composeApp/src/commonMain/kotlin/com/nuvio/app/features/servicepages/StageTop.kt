package com.nuvio.app.features.servicepages

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.horizontalScrollAxisRange
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.posterCardClickable
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.trailer.AutoTrailer
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_play
import nuvio.composeapp.generated.resources.service_row_my_list
import org.jetbrains.compose.resources.stringResource

/**
 * The large pictures on top of a page. One position moves everything: the pictures fade or slide, the text changes, the
 * small posters move up. It is read while drawing, so a swipe composes only the next title. The trailer is the lowest
 * thing and belongs to the title that stands. [saving] is for the button that saves, where the service has one.
 */
@Composable
internal fun StageTop(
    scope: ServicePageScope,
    style: ServicePageStyle,
    settings: StageTopSettings,
    titles: List<MetaPreview>,
    state: WideRowState,
    height: Dp,
    trailer: AutoTrailer?,
    label: @Composable (MetaPreview) -> String?,
    saving: ServiceSaving? = null,
) {
    val last = titles.lastIndex
    val widthPx = with(LocalDensity.current) { scope.width.toPx() }.coerceAtLeast(1f)
    SideEffect { state.fit(last.toFloat(), widthPx) }
    val current by remember(state, titles.size) { derivedStateOf { state.selected(titles.size) } }
    val title = titles[current]
    val details = title.serviceTitleKey()?.let { scope.details[it] }
    val news = label(title)
    val still = stillAlpha(trailer)
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val towardsEnd = if (isRtl) -1f else 1f
    val coroutines = rememberCoroutineScope()
    val fling = remember(state, scope.calm, last, widthPx) {
        RestingFling(restAnimation(scope.calm), onRest = state::rest) { velocity, _ ->
            topStep(state.position, velocity / widthPx, last) * widthPx
        }
    }
    val shade = remember(style) {
        Brush.verticalGradient(
            0f to Color.Black.copy(alpha = 0.33f),
            0.26f to style.pageMiddle.copy(alpha = 0f),
            0.4f to style.pageMiddle.copy(alpha = 0f),
            0.97f to style.pageMiddle,
        )
    }
    Box(
        Modifier
            .fillMaxWidth()
            .height(height)
            .clipToBounds()
            .background(style.card)
            .semantics {
                horizontalScrollAxisRange = ScrollAxisRange(value = { state.position }, maxValue = { last.toFloat() })
                scrollBy { x, _ ->
                    if (x == 0f) return@scrollBy false
                    // One title for each step of VoiceOver, whatever distance it asks for.
                    coroutines.launch {
                        val step = topStep(state.position, if (x > 0f) Float.MAX_VALUE else -Float.MAX_VALUE, last)
                        state.scrollable.animateScrollBy(step * widthPx, restAnimation(scope.calm))
                        state.rest()
                    }
                    true
                }
            }
            .scrollable(
                state = state.scrollable,
                orientation = Orientation.Horizontal,
                reverseDirection = !isRtl,
                flingBehavior = fling,
            ),
    ) {
        PreviewSurface(trailer, Modifier.fillMaxSize())
        Box(
            Modifier
                .matchParentSize()
                .posterCardClickable(
                    onClick = { scope.onOpenFrom(STAGE_TOP, title.stableKey(), title, false) },
                    onLongClick = { scope.onLongClick(title) },
                    zoomImageUrl = title.banner ?: title.poster,
                    zoomCornerRadius = 0.dp,
                )
                .semantics { contentDescription = listOfNotNull(title.name, news).joinToString(", ") },
        ) {
            for (index in (current - 1).coerceAtLeast(0)..(current + 1).coerceAtMost(last)) {
                val picture = titles[index].banner ?: titles[index].poster
                key(titles[index].stableKey()) {
                    AsyncImage(
                        model = picture,
                        contentDescription = null,
                        modifier = Modifier.matchParentSize().graphicsLayer {
                            val distance = index - state.position
                            alpha = topPictureAlpha(distance, settings.movement) * (if (index == current) still() else 1f)
                            if (settings.movement == StageTopMovement.SLIDE) {
                                translationX = distance * size.width * towardsEnd
                            }
                        },
                        contentScale = ContentScale.Crop,
                    )
                }
            }
            Box(Modifier.matchParentSize().background(shade))
        }
        if (settings.showsNextPosters) {
            // Lying on its side the phone has no room for them.
            if (height >= HEIGHT_FOR_POSTERS) {
                for (index in current..(current + 4).coerceAtMost(last)) {
                    key(titles[index].stableKey()) {
                        AsyncImage(
                            model = titles[index].poster ?: titles[index].banner,
                            contentDescription = null,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(bottom = 212.dp)
                                .size(66.dp, 99.dp)
                                .graphicsLayer {
                                    val distance = index - state.position
                                    alpha = distance.coerceIn(0f, 1f)
                                    translationX = nextPosterShift(distance).dp.toPx() * towardsEnd
                                    // The first one disappears into the page.
                                    val grown = if (distance > 0f && distance < 1f) 2f - distance else 1f
                                    scaleX = grown
                                    scaleY = grown
                                }
                                .clip(RoundedCornerShape(7.dp))
                                .background(style.card),
                            contentScale = ContentScale.Crop,
                        )
                    }
                }
            }
        } else if (titles.size > 1) {
            ServiceTopDots(
                count = titles.size,
                current = current,
                calm = scope.calm,
                style = style,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
            )
        }
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .widthIn(max = 520.dp)
                .padding(start = 18.dp, end = 18.dp, bottom = 44.dp)
                .graphicsLayer { alpha = topTextAlpha(current - state.position) },
        ) {
            StageNews(news, style, Modifier.padding(bottom = 6.dp).clearAndSetSemantics { })
            ServiceTitleLogo(
                logo = details?.logo ?: title.logo,
                name = title.name,
                width = 250.dp,
                height = 72.dp,
                style = serviceTextStyle(36, FontWeight.Black, lineHeight = 1.05f),
                modifier = Modifier.clearAndSetSemantics { },
            )
            Text(
                text = serviceInfo(title, details),
                modifier = Modifier.padding(top = 8.dp),
                style = serviceTextStyle(13),
                color = style.softText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val text = details?.overview ?: title.description
            if (settings.showsText && !text.isNullOrBlank()) {
                Text(
                    text = text,
                    modifier = Modifier.padding(top = 5.dp),
                    style = serviceTextStyle(14, lineHeight = 1.4f),
                    color = style.text,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                ServiceButton(
                    text = stringResource(Res.string.action_play),
                    icon = Icons.Rounded.PlayArrow,
                    color = style.button,
                    onColor = style.onButton,
                    style = style,
                    onClick = { scope.onOpenFrom(STAGE_TOP, title.stableKey(), title, true) },
                    modifier = Modifier.widthIn(min = 120.dp),
                )
                when (settings.moreInfo) {
                    StageMoreInfo.NONE -> Unit
                    StageMoreInfo.WITH_TEXT -> ServiceButton(
                        text = stringResource(settings.moreInfoText),
                        icon = Icons.Rounded.Info,
                        color = style.quietButton,
                        onColor = style.text,
                        style = style,
                        onClick = { scope.onOpenFrom(STAGE_TOP, title.stableKey(), title, false) },
                    )
                    StageMoreInfo.ROUND -> StageRoundButton(
                        icon = Icons.Rounded.Info,
                        description = stringResource(settings.moreInfoText),
                        style = style,
                        onClick = { scope.onOpenFrom(STAGE_TOP, title.stableKey(), title, false) },
                    )
                }
                if (saving != null) {
                    val isSaved = isServiceTitleSaved(title)
                    StageRoundButton(
                        icon = if (isSaved) Icons.Rounded.Check else Icons.Rounded.Add,
                        description = stringResource(Res.string.service_row_my_list),
                        style = style,
                        onClick = { saving.toggle(title) },
                        modifier = Modifier.savedState(isSaved),
                    )
                }
            }
        }
        PreviewSoundButton(trailer, Modifier.align(Alignment.TopEnd).belowStageBar())
    }
}

/** The line of news; nothing when there is none, or when the service has no such line. */
@Composable
internal fun StageNews(text: String?, style: ServicePageStyle, modifier: Modifier = Modifier) {
    val color = style.news ?: return
    if (text == null) return
    Text(
        text = text,
        modifier = modifier,
        style = serviceTextStyle(14, FontWeight.SemiBold),
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** The place of the speaker: the menu needs the whole line above it. */
@Composable
internal fun Modifier.belowStageBar(): Modifier = this
    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
    .padding(top = STAGE_BAR_HEIGHT + 2.dp, end = 14.dp)

/** The row id of the large pictures, which are no row of the page. */
internal const val STAGE_TOP = "top"
internal val STAGE_BAR_HEIGHT = 48.dp
private val HEIGHT_FOR_POSTERS = 420.dp
