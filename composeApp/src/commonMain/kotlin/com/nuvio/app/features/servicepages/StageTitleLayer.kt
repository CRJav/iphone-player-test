package com.nuvio.app.features.servicepages

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import com.nuvio.app.core.ui.InPageBackGesture
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.features.details.DetailTop
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.watchprogress.CurrentDateProvider
import com.nuvio.app.navigation.DetailRoute
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Shows [state]'s title over a [StagePage] and brings it in as [StageOpening] says. The ground and the title fade apart
 * from each other. A trailer waits until the title is completely there: then nothing around it has an alpha.
 */
@Composable
internal fun StageTitleLayer(
    state: ServiceTitleLayerState,
    settings: StagePageSettings,
    page: ServicePageState,
    details: Map<ServiceTitleKey, ServiceCardDetails>,
    calm: Boolean,
    titlePage: @Composable (route: DetailRoute, onBack: () -> Unit, top: DetailTop) -> Unit,
) {
    InPageBackGesture(enabled = state.isOpen, onBack = state::close)
    val title = state.title ?: return
    val style = settings.style
    val ranks = remember(page) { page.topTenRanks() }
    key(title.stableKey()) {
        // A title that is there from the start has come back from another page or was restored: it simply stands there.
        val motion = remember { StageTitleMotion(isThere = state.alpha.value == 1f) }
        LaunchedEffect(Unit) { motion.enter(state, settings.opening, calm) }
        LaunchedEffect(state.isLeaving) {
            if (!state.isLeaving) return@LaunchedEffect
            // The trailer is taken away in the frame that begins now; only then may its surroundings fade.
            withFrameNanos { }
            state.alpha.animateTo(0f, tween(if (calm) CALM_FADE_MILLIS else style.openMillis))
            state.onClosed()
        }

        val colors = MaterialTheme.colorScheme
        MaterialTheme(colorScheme = remember(colors, style) { colors.copy(background = style.titlePage) }) {
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .drawBehind { drawRect(style.titlePage, alpha = motion.ground.value * state.alpha.value) }
                    // Keeps touches from the page below.
                    .pointerInput(Unit) { },
            ) {
                val sizes = stageSizes(maxHeight, nuvioSafeBottomPadding(), settings.rowHeight, style.topCardHeight)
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
                                settings = settings,
                                news = serviceLabelText(shown, serviceLabels(shown, ranks, CurrentDateProvider.todayIsoDate())),
                                calm = calm,
                                pageHeight = pageHeight,
                                isPortrait = isPortrait,
                                pictureFrom = if (state.rowId == STAGE_TOP) sizes.top else sizes.upperHalf,
                                pictureGrowth = { motion.growth.value },
                                textAlpha = { motion.text.value },
                            )
                        },
                        titlePage = titlePage,
                    )
                    ServiceTitleCloseButton(onClick = state::close, modifier = Modifier.align(Alignment.TopEnd))
                }
            }
        }
    }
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

    suspend fun enter(layer: ServiceTitleLayerState, opening: StageOpening, calm: Boolean) {
        if (hasEntered) return
        layer.alpha.snapTo(1f)
        when {
            calm -> coroutineScope {
                growth.snapTo(1f)
                text.snapTo(1f)
                launch { ground.animateTo(1f, tween(CALM_FADE_MILLIS)) }
                title.animateTo(1f, tween(CALM_FADE_MILLIS))
            }
            opening is StageOpening.ThroughBlack -> {
                growth.snapTo(1f)
                text.snapTo(1f)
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
        if (opening is StageOpening.PictureGrows && !calm) {
            delay(opening.textAfterMillis)
            text.animateTo(1f, tween(TEXT_FADE_MILLIS))
        }
    }
}

private const val PICTURE_FADE_MILLIS = 150
private const val TEXT_FADE_MILLIS = 400
