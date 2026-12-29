package com.nuvio.app.features.servicepages

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.InPageBackGesture
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.features.details.DetailTop
import com.nuvio.app.features.home.components.HomePageColor
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.watching.domain.isSeriesLikeWatchingContentType
import com.nuvio.app.features.watchprogress.CurrentDateProvider
import com.nuvio.app.navigation.DetailRoute
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Shows [state]'s title over the page and brings it in as [StageOpening] says. The ground and the title fade apart from
 * each other. A trailer waits until the title is completely there: then nothing around it has an alpha.
 * With the next episode on the page, a show's trailer also waits until it is clear that no episode comes.
 * [rowHeight] is that of a [StagePage], whose picture can grow; other pages have none.
 */
@Composable
internal fun StageTitleLayer(
    state: ServiceTitleLayerState,
    style: ServicePageStyle,
    settings: StageTitleSettings,
    page: ServicePageState,
    details: Map<ServiceTitleKey, ServiceCardDetails>,
    calm: Boolean,
    titlePage: @Composable (route: DetailRoute, onBack: () -> Unit, top: DetailTop) -> Unit,
    rowHeight: Dp = 0.dp,
) {
    InPageBackGesture(enabled = state.isOpen, onBack = state::closeBySwipe)
    val title = state.title ?: return
    val ranks = remember(page) { page.topTenRanks() }
    key(title.stableKey()) {
        // A title that is there from the start has come back from another page or was restored: it simply stands there.
        val motion = remember { StageTitleMotion(isThere = state.alpha.value == 1f) }
        LaunchedEffect(Unit) { motion.enter(state, settings.opening, calm) }
        val episode = if (settings.showsNextEpisode) {
            remember { StageTitleEpisode(isShow = title.type.isSeriesLikeWatchingContentType()) }
        } else {
            null
        }
        LaunchedEffect(episode, motion.hasText) {
            if (episode == null || !motion.hasText) return@LaunchedEffect
            delay(EPISODE_AFTER_MILLIS)
            episode.isDue = true
        }
        val artColor = if (settings.takesColorFromArt) remember { HomePageColor() } else null
        val shownStyle = if (artColor != null) styleOfArt(style, artColor, calm) else style
        LaunchedEffect(state.isLeaving) {
            if (!state.isLeaving) return@LaunchedEffect
            // The trailer is taken away in the frame that begins now; only then may its surroundings fade.
            withFrameNanos { }
            state.alpha.animateTo(0f, tween(if (calm) CALM_FADE_MILLIS else style.openMillis))
            state.onClosed()
        }

        val tabsScroll = rememberScrollState()
        val colors = MaterialTheme.colorScheme
        MaterialTheme(colorScheme = remember(colors, shownStyle) { colors.copy(background = shownStyle.titlePage) }) {
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .drawBehind { drawRect(shownStyle.titlePage, alpha = motion.ground.value * state.alpha.value) }
                    // Keeps touches from the page below.
                    .pointerInput(Unit) { },
            ) {
                val sizes = stageSizes(maxHeight, nuvioSafeBottomPadding(), rowHeight, style.topCardHeight)
                val pageHeight = maxHeight
                val isPortrait = maxHeight > maxWidth
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = motion.title.value * state.alpha.value }) {
                    ServiceTitleContent(
                        state = state,
                        title = title,
                        hasEntered = motion.hasEntered,
                        top = { shown, loaded, playIsPending ->
                            StageTitleTop(
                                title = shown,
                                details = shown.serviceTitleKey()?.let { details[it] },
                                page = loaded,
                                playIsPending = playIsPending,
                                style = shownStyle,
                                settings = settings,
                                news = serviceLabelText(shown, serviceLabels(shown, ranks, CurrentDateProvider.todayIsoDate())),
                                calm = calm,
                                pageHeight = pageHeight,
                                isPortrait = isPortrait,
                                pictureFrom = if (state.rowId == STAGE_TOP) sizes.top else sizes.upperHalf,
                                pictureGrowth = { motion.growth.value },
                                textAlpha = { motion.text.value },
                                tabsScroll = tabsScroll,
                                episode = episode,
                                artColor = artColor,
                            )
                        },
                        titlePage = titlePage,
                        mayPlayTrailer = episode == null || episode.change == TitlePictureChange.TRAILER,
                        pinnedTabs = { loaded ->
                            StageTitleTabs(
                                page = loaded,
                                playIsPending = state.playIsPending,
                                style = shownStyle,
                                settings = settings,
                                scroll = tabsScroll,
                                isPinned = true,
                            )
                        },
                    )
                    ServiceTitleCloseButton(state, modifier = Modifier.align(Alignment.TopEnd))
                }
            }
        }
    }
}

/** [style] with the title page in the color of its picture, once that is known: dark enough for the text on it. */
@Composable
private fun styleOfArt(style: ServicePageStyle, artColor: HomePageColor, calm: Boolean): ServicePageStyle {
    val ground by animateColorAsState(
        targetValue = if (artColor.picture == null) style.titlePage else artColor.over(ART_GROUND),
        animationSpec = tween(if (calm) CALM_FADE_MILLIS else ART_COLOR_MILLIS),
        label = "service_title_ground",
    )
    return remember(style, ground) { style.copy(titlePage = ground) }
}

/** How far each part of the title page has come in, 0 to 1. */
@Stable
private class StageTitleMotion(isThere: Boolean) {
    private val start = if (isThere) 1f else 0f
    val ground = Animatable(start)

    /** Everything on the ground. */
    val title = Animatable(start)

    /** From the picture's size on the page to its own. */
    val growth = Animatable(start)

    /** The logo and all below it. */
    val text = Animatable(start)

    /** The app's title page may be there. */
    var hasEntered by mutableStateOf(isThere)
        private set

    /** The text is there, or begins to show now. */
    var hasText by mutableStateOf(isThere)
        private set

    suspend fun enter(layer: ServiceTitleLayerState, opening: StageOpening, calm: Boolean) {
        if (hasEntered) return
        layer.alpha.snapTo(1f)
        val textWaits = opening.textAfterMillis > 0L && !calm
        if (!textWaits) text.snapTo(1f)
        when {
            calm -> coroutineScope {
                growth.snapTo(1f)
                launch { ground.animateTo(1f, tween(CALM_FADE_MILLIS)) }
                title.animateTo(1f, tween(CALM_FADE_MILLIS))
            }
            opening is StageOpening.Fades -> coroutineScope {
                growth.snapTo(1f)
                launch { ground.animateTo(1f, tween(opening.millis)) }
                title.animateTo(1f, tween(opening.millis))
            }
            opening is StageOpening.ThroughBlack -> {
                growth.snapTo(1f)
                ground.animateTo(1f, tween(opening.groundMillis))
                title.animateTo(1f, tween(opening.titleMillis))
            }
            opening is StageOpening.PictureGrows -> coroutineScope {
                // At first it lies exactly on the same picture of the page.
                launch { title.animateTo(1f, tween(PICTURE_FADE_MILLIS)) }
                launch { ground.animateTo(1f, tween(opening.growMillis)) }
                growth.animateTo(1f, tween(opening.growMillis, easing = LinearOutSlowInEasing))
            }
        }
        hasEntered = true
        if (textWaits) delay(opening.textAfterMillis)
        hasText = true
        if (textWaits) text.animateTo(1f, tween(TEXT_FADE_MILLIS))
    }
}

private const val PICTURE_FADE_MILLIS = 150
private const val TEXT_FADE_MILLIS = 400
private const val EPISODE_AFTER_MILLIS = 2_000L
private const val ART_COLOR_MILLIS = 320

/** What the picture's color is mixed with. */
internal val ART_GROUND = Color(0xFF101010)
