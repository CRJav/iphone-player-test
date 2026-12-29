package com.nuvio.app.features.servicepages

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.heroStretchHeight
import com.nuvio.app.core.ui.heroStretchZoom
import com.nuvio.app.features.details.DetailTopState
import com.nuvio.app.features.home.MetaPreview
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.cw_action_start_from_beginning
import nuvio.composeapp.generated.resources.hero_add_to_library
import nuvio.composeapp.generated.resources.hero_remove_from_library
import nuvio.composeapp.generated.resources.service_row_my_list
import org.jetbrains.compose.resources.stringResource

/**
 * The opening of a title page in the Apple TV app's style: a picture almost as high as the page, the text centered over
 * its lower half. Without [page] the title is still loading, or it stands beside the open one: the same picture, logo
 * and text stand in the same places. The picture gets dark while it scrolls away.
 */
@Composable
internal fun AppleTvTitleTop(
    title: MetaPreview,
    details: ServiceCardDetails?,
    page: DetailTopState?,
    playIsPending: Boolean,
    pageHeight: Dp,
    isPortrait: Boolean,
    logoAlpha: () -> Float,
    textAlpha: () -> Float,
    onPlaced: (LayoutCoordinates) -> Unit,
) {
    val style = AppleTvStyle
    val density = LocalDensity.current
    val height = minOf(style.titlePictureHeight, maxOf(pageHeight, 240.dp))
    val logoTop = height * (if (isPortrait) 0.55f else 0.3f)
    val stretchPx = page?.stretchPx ?: { 0f }
    val picture = title.banner ?: page?.meta?.background ?: title.poster ?: page?.meta?.poster
    val still = stillAlpha(page?.trailer)
    val shade = remember(style) {
        Brush.verticalGradient(
            0.38f to style.titlePage.copy(alpha = 0f),
            0.6f to style.titlePage.copy(alpha = 0.77f),
            0.8f to style.titlePage.copy(alpha = 0.95f),
            1f to style.titlePage,
        )
    }
    var topPx by remember { mutableFloatStateOf(0f) }
    if (page != null) {
        // The page's header with the title comes in once the logo has gone.
        val logoEndPx = with(density) { (logoTop + LOGO_HEIGHT).roundToPx() }
        LaunchedEffect(logoEndPx) { page.onPictureHeight(logoEndPx) }
    }
    Box(
        Modifier.fillMaxWidth().onGloballyPositioned {
            topPx = it.positionInRoot().y
            onPlaced(it)
        },
    ) {
        Box(Modifier.fillMaxWidth().heroStretchHeight(height, stretchPx).clipToBounds()) {
            PreviewSurface(page?.trailer, Modifier.fillMaxWidth().heroStretchHeight(height, stretchPx))
            AsyncImage(
                model = picture,
                contentDescription = null,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(height)
                    .heroStretchZoom(stretchPx)
                    .graphicsLayer { alpha = still() },
                contentScale = ContentScale.Crop,
            )
            Box(
                Modifier.matchParentSize().background(shade).drawBehind {
                    val dark = (-topPx / DARK_AFTER.toPx()).coerceIn(0f, 1f)
                    drawRect(style.titlePage, alpha = 0.9f * dark)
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
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.fillMaxWidth().heroStretchHeight(logoTop, stretchPx))
            Box(
                Modifier.fillMaxWidth().height(LOGO_HEIGHT).graphicsLayer { alpha = logoAlpha() },
                contentAlignment = Alignment.BottomCenter,
            ) {
                ServiceTitleLogo(
                    logo = details?.logo ?: title.logo ?: page?.meta?.logo,
                    name = title.name,
                    width = 270.dp,
                    height = LOGO_HEIGHT,
                    style = serviceTextStyle(36, FontWeight.Black, lineHeight = 1.05f),
                    centered = true,
                )
            }
            Column(
                Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .padding(top = 10.dp)
                    .graphicsLayer { alpha = textAlpha() },
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val showsOverview = page == null || page.showOverview
                if (showsOverview) {
                    Text(
                        text = serviceInfo(title, details, page?.meta),
                        style = serviceTextStyle(13),
                        color = style.softText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val text = details?.overview ?: title.description ?: page?.meta?.description
                    if (!text.isNullOrBlank()) {
                        Text(
                            text = text,
                            style = serviceTextStyle(14, lineHeight = 1.4f),
                            color = style.text,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                if (page == null && playIsPending) {
                    ServicePlayButton(null, isStarting = true, style = style, modifier = Modifier.widthIn(min = BUTTON_WIDTH))
                } else if (page == null) {
                    Box(
                        Modifier.width(BUTTON_WIDTH).height(44.dp).clip(RoundedCornerShape(style.buttonRadius))
                            .background(style.quietButton),
                    )
                } else if (page.showActions) {
                    AppleTvTitleButtons(page, playIsPending, style)
                }
            }
        }
    }
}

@Composable
private fun AppleTvTitleButtons(page: DetailTopState, playIsPending: Boolean, style: ServicePageStyle) {
    ServicePlayButton(page, isStarting = playIsPending, style = style, modifier = Modifier.widthIn(min = BUTTON_WIDTH))
    page.onStartOverClick?.let { onStartOver ->
        ServiceButton(
            text = stringResource(Res.string.cw_action_start_from_beginning),
            icon = Icons.Rounded.Replay,
            color = style.quietButton,
            onColor = style.text,
            style = style,
            onClick = onStartOver,
            modifier = Modifier.widthIn(min = BUTTON_WIDTH),
        )
    }
    val saveAction = stringResource(
        if (page.isSaved) Res.string.hero_remove_from_library else Res.string.hero_add_to_library,
    )
    ServiceButton(
        text = stringResource(Res.string.service_row_my_list),
        icon = if (page.isSaved) Icons.Rounded.Check else Icons.Rounded.Add,
        color = style.quietButton,
        onColor = style.text,
        style = style,
        onClick = page.onSaveClick,
        modifier = Modifier.widthIn(min = BUTTON_WIDTH).semantics { stateDescription = saveAction },
        onLongClick = page.onSaveLongClick,
    )
}

private val LOGO_HEIGHT = 92.dp
private val BUTTON_WIDTH = 220.dp

/** The picture is dark when this much has scrolled away. */
private val DARK_AFTER = 300.dp
