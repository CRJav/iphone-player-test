package com.nuvio.app.features.servicepages

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.heroStretchHeight
import com.nuvio.app.core.ui.heroStretchZoom
import com.nuvio.app.features.details.DetailTopState
import com.nuvio.app.features.home.MetaPreview
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.cw_action_start_from_beginning
import nuvio.composeapp.generated.resources.hero_add_to_library
import nuvio.composeapp.generated.resources.hero_remove_from_library
import nuvio.composeapp.generated.resources.service_row_my_list
import org.jetbrains.compose.resources.stringResource

/**
 * The opening of a title page over a [StagePage]: a large picture that gets dark while it scrolls away, and over its lower
 * half the logo and the service's parts in its own order. Without [page] the title is still loading: the same picture,
 * logo and text stand in the same places.
 *
 * [pictureGrowth] is how far the picture has grown from [pictureFrom] to its own height, [textAlpha] that of all text.
 * Where the style says so, everything but the logo and the buttons goes away some seconds after the trailer has begun.
 */
@Composable
internal fun StageTitleTop(
    title: MetaPreview,
    details: ServiceCardDetails?,
    page: DetailTopState?,
    playIsPending: Boolean,
    settings: StagePageSettings,
    news: String?,
    calm: Boolean,
    pageHeight: Dp,
    isPortrait: Boolean,
    pictureFrom: Dp,
    pictureGrowth: () -> Float,
    textAlpha: () -> Float,
) {
    val style = settings.style
    val density = LocalDensity.current
    val height = minOf(style.titlePictureHeight, maxOf(pageHeight, 240.dp))
    val logoTop = height * (if (isPortrait) 0.53f else 0.3f)
    val stretchPx = page?.stretchPx ?: { 0f }
    val picture = title.banner ?: page?.meta?.background ?: title.poster ?: page?.meta?.poster
    val still = stillAlpha(page?.trailer)
    val shade = remember(style) {
        Brush.verticalGradient(
            0f to Color.Black.copy(alpha = 0.27f),
            0.3f to style.titlePage.copy(alpha = 0f),
            0.75f to style.titlePage.copy(alpha = 0.78f),
            1f to style.titlePage,
        )
    }
    var topPx by remember { mutableFloatStateOf(0f) }
    val scrolledPx = with(density) { 10.dp.toPx() }
    val isAtTop by remember(scrolledPx) { derivedStateOf { topPx > -scrolledPx } }
    val isShowing = page?.trailer?.let { it.source != null && it.showing } == true
    var isLong by remember { mutableStateOf(false) }
    LaunchedEffect(isShowing) {
        isLong = false
        if (isShowing && style.quietAfterMillis > 0L) {
            delay(style.quietAfterMillis)
            isLong = true
        }
    }
    val isQuiet = isLong && isAtTop
    val foldMillis = if (calm) CALM_FADE_MILLIS else style.foldMillis
    val quietAlpha = animateFloatAsState(if (isQuiet) 0f else 1f, tween(foldMillis), label = "service_title_text")
    val logoScale = animateFloatAsState(
        targetValue = if (isQuiet && !calm) 0.75f else 1f,
        animationSpec = tween(foldMillis),
        label = "service_title_logo",
    )
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    if (page != null) {
        // The page's header with the title comes in once the logo has gone.
        val logoEndPx = with(density) { (logoTop + LOGO_HEIGHT).roundToPx() }
        LaunchedEffect(logoEndPx) { page.onPictureHeight(logoEndPx) }
    }
    Box(Modifier.fillMaxWidth().onGloballyPositioned { topPx = it.positionInRoot().y }) {
        Box(Modifier.fillMaxWidth().heroStretchHeight(height, stretchPx).clipToBounds()) {
            PreviewSurface(page?.trailer, Modifier.fillMaxWidth().heroStretchHeight(height, stretchPx))
            AsyncImage(
                model = picture,
                contentDescription = null,
                modifier = Modifier
                    .fillMaxWidth()
                    .layout { measurable, constraints ->
                        val from = pictureFrom.toPx()
                        val now = (from + (height.toPx() - from) * pictureGrowth()).roundToInt()
                        val placeable = measurable.measure(constraints.copy(minHeight = now, maxHeight = now))
                        layout(placeable.width, now) { placeable.place(0, 0) }
                    }
                    .heroStretchZoom(stretchPx)
                    .graphicsLayer { alpha = still() },
                contentScale = ContentScale.Crop,
            )
            Box(
                Modifier.matchParentSize().background(shade).drawBehind {
                    val dark = (-topPx / DARK_AFTER.toPx()).coerceIn(0f, 1f)
                    drawRect(style.titlePage, alpha = 0.86f * dark)
                },
            )
            PreviewSoundButton(
                page?.trailer,
                Modifier.align(Alignment.TopStart).padding(
                    start = 14.dp,
                    top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 6.dp,
                ),
            )
        }
        Column(
            Modifier
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .padding(start = 18.dp, end = 18.dp, bottom = 18.dp)
                .graphicsLayer { alpha = textAlpha() },
        ) {
            Spacer(Modifier.fillMaxWidth().heroStretchHeight(logoTop, stretchPx))
            Box(Modifier.fillMaxWidth().height(LOGO_HEIGHT), contentAlignment = Alignment.BottomStart) {
                ServiceTitleLogo(
                    logo = details?.logo ?: title.logo ?: page?.meta?.logo,
                    name = title.name,
                    width = 260.dp,
                    height = LOGO_HEIGHT,
                    style = serviceTextStyle(36, FontWeight.Black, lineHeight = 1.05f),
                    modifier = Modifier.graphicsLayer {
                        transformOrigin = TransformOrigin(if (isRtl) 1f else 0f, 1f)
                        scaleX = logoScale.value
                        scaleY = logoScale.value
                    },
                )
            }
            val showsOverview = page == null || page.showOverview
            val canGo = Modifier.graphicsLayer { alpha = quietAlpha.value }
            settings.titleParts.forEach { part ->
                when (part) {
                    StageTitlePart.NEWS -> StageNews(news, settings, canGo.padding(top = 10.dp))
                    StageTitlePart.INFO -> if (showsOverview) {
                        Text(
                            text = serviceInfo(title, details, page?.meta),
                            modifier = canGo.padding(top = 10.dp),
                            style = serviceTextStyle(13),
                            color = style.softText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    StageTitlePart.TEXT -> {
                        val text = details?.overview ?: title.description ?: page?.meta?.description
                        if (showsOverview && !text.isNullOrBlank()) {
                            Text(
                                text = text,
                                modifier = canGo.padding(top = 5.dp),
                                style = serviceTextStyle(14, lineHeight = 1.4f),
                                color = style.text,
                            )
                        }
                    }
                    StageTitlePart.BUTTONS -> if (settings.stacksTitleButtons) {
                        StackedTitleButtons(page, playIsPending, settings)
                    } else {
                        TitleButtonsInOneRow(page, playIsPending, settings)
                    }
                }
            }
        }
    }
}

/** Play and the round ones beside it. */
@Composable
private fun TitleButtonsInOneRow(page: DetailTopState?, playIsPending: Boolean, settings: StagePageSettings) {
    val style = settings.style
    if (page != null && !page.showActions) return
    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (page == null && !playIsPending) {
            EmptyButton(style, Modifier.size(132.dp, 44.dp))
        } else {
            ServicePlayButton(
                page = page,
                isStarting = playIsPending,
                style = remember(settings) { settings.playStyle() },
                // The round ones keep their place beside a long label.
                modifier = Modifier.weight(1f, fill = false).widthIn(min = 132.dp),
            )
        }
        page?.onStartOverClick?.let { onStartOver ->
            RoundButton(
                icon = Icons.Rounded.Replay,
                description = stringResource(Res.string.cw_action_start_from_beginning),
                style = style,
                onClick = onStartOver,
            )
        }
        if (page != null) {
            RoundButton(
                icon = if (page.isSaved) Icons.Rounded.Check else Icons.Rounded.Add,
                description = stringResource(Res.string.service_row_my_list),
                style = style,
                onClick = page.onSaveClick,
                onLongClick = page.onSaveLongClick,
                modifier = Modifier.savedState(page.isSaved),
            )
        }
    }
}

@Composable
private fun StackedTitleButtons(page: DetailTopState?, playIsPending: Boolean, settings: StagePageSettings) {
    val style = settings.style
    if (page != null && !page.showActions) return
    Column(Modifier.fillMaxWidth().padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        if (page == null && !playIsPending) {
            EmptyButton(style, Modifier.fillMaxWidth().height(44.dp))
        } else {
            ServicePlayButton(
                page = page,
                isStarting = playIsPending,
                style = remember(settings) { settings.playStyle() },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        page?.onStartOverClick?.let { onStartOver ->
            ServiceButton(
                text = stringResource(Res.string.cw_action_start_from_beginning),
                icon = Icons.Rounded.Replay,
                color = style.quietButton,
                onColor = style.text,
                style = style,
                onClick = onStartOver,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (page == null) {
            EmptyButton(style, Modifier.fillMaxWidth().height(44.dp))
        } else {
            ServiceButton(
                text = stringResource(Res.string.service_row_my_list),
                icon = if (page.isSaved) Icons.Rounded.Check else Icons.Rounded.Add,
                color = style.quietButton,
                onColor = style.text,
                style = style,
                onClick = page.onSaveClick,
                modifier = Modifier.fillMaxWidth().savedState(page.isSaved),
                onLongClick = page.onSaveLongClick,
            )
        }
    }
}

private fun StagePageSettings.playStyle(): ServicePageStyle = style.copy(progress = playProgress)

/** Says what a press on "My list" would do. */
@Composable
private fun Modifier.savedState(isSaved: Boolean): Modifier {
    val action = stringResource(if (isSaved) Res.string.hero_remove_from_library else Res.string.hero_add_to_library)
    return semantics { stateDescription = action }
}

@Composable
private fun EmptyButton(style: ServicePageStyle, modifier: Modifier) {
    Box(modifier.clip(RoundedCornerShape(style.buttonRadius)).background(style.quietButton))
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RoundButton(
    icon: ImageVector,
    description: String,
    style: ServicePageStyle,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
) {
    Box(
        modifier = modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(style.quietButton)
            .combinedClickable(role = Role.Button, onLongClick = onLongClick, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = style.text, modifier = Modifier.size(22.dp))
    }
}

private val LOGO_HEIGHT = 88.dp

/** The picture is dark when this much has scrolled away. */
private val DARK_AFTER = 330.dp
