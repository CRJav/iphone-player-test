package com.nuvio.app.features.servicepages

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
 * The opening of a title page in Netflix's style. Without [page] the title is still loading: the same picture, logo and
 * text stand in the same places, and the buttons are empty shapes. The card's own picture stays when the title has
 * loaded, so that nothing is exchanged before the eye.
 */
@Composable
internal fun NetflixTitleTop(title: MetaPreview, details: ServiceCardDetails?, page: DetailTopState?) {
    val style = NetflixStyle
    val density = LocalDensity.current
    val windowHeight = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }
    val height = minOf(style.titlePictureHeight, maxOf(windowHeight * 0.7f, 240.dp))
    val stretchPx = page?.stretchPx ?: { 0f }
    val picture = title.banner ?: page?.meta?.background ?: title.poster ?: page?.meta?.poster
    val still = stillAlpha(page?.trailer)
    val shade = remember(style) {
        Brush.verticalGradient(
            0f to style.titlePage.copy(alpha = 0.2f),
            0.4f to style.titlePage.copy(alpha = 0.2f),
            1f to style.titlePage,
        )
    }
    if (page != null) {
        val heightPx = with(density) { height.roundToPx() }
        LaunchedEffect(heightPx) { page.onPictureHeight(heightPx) }
    }
    Column(Modifier.fillMaxWidth()) {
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
            Box(Modifier.matchParentSize().background(shade))
            ServiceTitleLogo(
                logo = details?.logo ?: title.logo ?: page?.meta?.logo,
                name = title.name,
                width = 260.dp,
                height = 92.dp,
                style = serviceTextStyle(36, FontWeight.Black, lineHeight = 1.05f),
                modifier = Modifier.align(Alignment.BottomStart).padding(start = 18.dp, end = 18.dp, bottom = 14.dp),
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
            Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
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
            }
            if (page == null) {
                repeat(2) {
                    Box(
                        Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(style.buttonRadius))
                            .background(style.text.copy(alpha = 0.14f)),
                    )
                }
            } else if (page.showActions) {
                NetflixTitleButtons(page, style)
            }
            val text = details?.overview ?: title.description ?: page?.meta?.description
            if (showsOverview && !text.isNullOrBlank()) {
                Text(text = text, style = serviceTextStyle(14, lineHeight = 1.4f), color = style.text)
            }
        }
    }
}

@Composable
private fun NetflixTitleButtons(page: DetailTopState, style: ServicePageStyle) {
    val quiet = style.text.copy(alpha = 0.14f)
    ServiceButton(
        text = page.playLabel,
        icon = Icons.Rounded.PlayArrow.takeIf { page.playEnabled },
        color = style.button,
        onColor = style.onButton,
        style = style,
        onClick = page.onPlayClick,
        modifier = Modifier.fillMaxWidth(),
        enabled = page.playEnabled,
        onLongClick = page.onPlayLongClick,
        progress = page.playProgress,
    )
    page.onStartOverClick?.let { onStartOver ->
        ServiceButton(
            text = stringResource(Res.string.cw_action_start_from_beginning),
            icon = Icons.Rounded.Replay,
            color = quiet,
            onColor = style.text,
            style = style,
            onClick = onStartOver,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    val saveAction = stringResource(
        if (page.isSaved) Res.string.hero_remove_from_library else Res.string.hero_add_to_library,
    )
    ServiceButton(
        text = stringResource(Res.string.service_row_my_list),
        icon = if (page.isSaved) Icons.Rounded.Check else Icons.Rounded.Add,
        color = quiet,
        onColor = style.text,
        style = style,
        onClick = page.onSaveClick,
        modifier = Modifier.fillMaxWidth().semantics { stateDescription = saveAction },
        onLongClick = page.onSaveLongClick,
    )
}
