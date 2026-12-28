package com.nuvio.app.features.home.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.Painter
import com.kmpalette.extensions.painter.rememberPainterDominantColorState
import com.nuvio.app.core.ui.prefersReducedMotion
import com.nuvio.app.features.details.blendTowards
import com.nuvio.app.features.details.dominantBackdropBlendColor

private const val PAGE_COLOR_CHANGE_MS = 600

/** The app's grey text (#969CA3) keeps a contrast of 4.5 to 1 up to here. */
internal const val PAGE_COLOR_MAX_LUMINANCE = 0.035f

/** The colour of the Home page, from the picture of the film at its top. Kept by the page: the hero is gone while scrolled out. */
@Stable
class HomePageColor {
    /** The dominant colour of each picture that was shown, by its address. */
    private val dominant = mutableStateMapOf<String, Color>()

    /** The picture of the film in front. */
    var picture by mutableStateOf<String?>(null)

    fun isKnown(picture: String): Boolean = picture in dominant

    fun found(picture: String, color: Color) {
        dominant[picture] = color
    }

    /** [background] while the picture's colour is not there. */
    fun over(background: Color): Color =
        picture?.let { dominant[it] }?.let { homePageColor(it, background) } ?: background
}

@Composable
internal fun animateHomePageColor(pageColor: HomePageColor, background: Color, enabled: Boolean): State<Color> =
    animateColorAsState(
        targetValue = if (enabled) pageColor.over(background) else background,
        animationSpec = if (prefersReducedMotion()) snap() else tween(PAGE_COLOR_CHANGE_MS),
        label = "home_page_color",
    )

/** The film page's Dominant Color, taken back towards [background] until text is readable on it. */
internal fun homePageColor(dominant: Color, background: Color): Color {
    val tinted = dominantBackdropBlendColor(dominant, background)
    val limit = maxOf(PAGE_COLOR_MAX_LUMINANCE, background.luminance())
    for (step in 20 downTo 1) {
        val color = background.blendTowards(tinted, step / 20f)
        if (color.luminance() <= limit) return color
    }
    return background
}

/** Reads the colour of [picture] out of [painter], which already holds it. */
@Composable
internal fun HomePageColorEffect(pageColor: HomePageColor, picture: String?, painter: Painter?, background: Color) {
    val state = rememberPainterDominantColorState(defaultColor = background, defaultOnColor = Color.White)
    LaunchedEffect(pageColor, picture, painter) {
        if (picture == null || painter == null || pageColor.isKnown(picture)) return@LaunchedEffect
        runCatching { state.updateFrom(painter) }.onSuccess { pageColor.found(picture, state.color) }
    }
}
