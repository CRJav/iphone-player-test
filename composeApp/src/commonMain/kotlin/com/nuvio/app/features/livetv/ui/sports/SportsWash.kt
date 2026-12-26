package com.nuvio.app.features.livetv.ui.sports

import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import com.nuvio.app.features.livetv.sports.League
import com.nuvio.app.features.livetv.sports.Side
import com.nuvio.app.features.livetv.sports.TeamColors
import com.nuvio.app.features.livetv.sports.TeamInfo
import kotlin.math.pow
import kotlin.math.sqrt

// The one look of every game card: each side's colour strongest at its own top corner, gone by
// the middle, over a near-black card that is darker at the bottom.

private val WashTop = Color(0xFF191A21)
private val WashBottom = Color(0xFF0C0D12)
/** White and very light teams. */
private val WashGrey = Color(0xFF757B83)
/** Black teams: light enough to show on the near-black card. */
private val WashBlack = Color(0xFF52525B)

/** Below this a colour is lost on the near-black card. */
private const val TOO_DARK = 0.05f
/** Above this white text on the colour is hard to read. */
private const val TOO_LIGHT = 0.2f
private const val TOO_CLOSE = 0.4f

/**
 * The two colours of a game's card, first side first; null unless there are two sides. Each team's
 * own main colour, made fit for the card by [washColor] (white gives grey, not the other colour).
 * When the two look alike, the second team's other colour is used if that one is different enough.
 */
internal fun sportsWashColors(sides: List<Side>): Pair<Color, Color>? {
    if (sides.size != 2) return null
    val first = washColor(mainColor(sides[0].team))
    val second = washColor(mainColor(sides[1].team))
    if (!tooClose(first, second)) return first to second
    val other = otherColor(sides[1].team)?.let { washColor(it) }
    return first to (if (other != null && !tooClose(first, other)) other else second)
}

/**
 * Black and navy lightened, white and very light made grey, other bright colours toned down for
 * white text, and glaring ones (Everton's pure blue) calmed by [calmer].
 */
private fun washColor(c: Color): Color {
    val high = maxOf(c.red, c.green, c.blue)
    val low = minOf(c.red, c.green, c.blue)
    val saturation = if (high > 0f) (high - low) / high else 0f
    var out = c
    if (c.luminance() < TOO_DARK) {
        if (high < 0.12f || saturation < 0.25f) return WashBlack
        out = c.times((0.62f / high).coerceAtLeast(1f))
    }
    out = out.calmer()
    val light = out.luminance()
    return when {
        light <= TOO_LIGHT -> out
        saturation < 0.25f -> WashGrey
        else -> out.times((TOO_LIGHT / light).pow(1f / 2.2f))
    }
}

/**
 * The same hue with a limit on brightness and saturation. Lower limits the closer it is to pure
 * blue: that has almost no luminance, so [TOO_LIGHT] never catches it.
 */
private fun Color.calmer(): Color {
    val high = maxOf(red, green, blue)
    if (high <= 0f) return this
    val pureBlue = (((blue - maxOf(red, green)) / high - 0.5f) / 0.5f).coerceIn(0f, 1f)
    val brightness = minOf(high, 0.86f - 0.2f * pureBlue)
    val saturation = (high - minOf(red, green, blue)) / high
    val keep = if (saturation > 0f) minOf(1f, (0.95f - 0.15f * pureBlue) / saturation) else 1f
    fun part(v: Float) = (brightness * (1f - (high - v) / high * keep)).coerceIn(0f, 1f)
    return Color(red = part(red), green = part(green), blue = part(blue))
}

/** The same hue, lighter or darker. */
private fun Color.times(k: Float): Color =
    Color(red = (red * k).coerceIn(0f, 1f), green = (green * k).coerceIn(0f, 1f), blue = (blue * k).coerceIn(0f, 1f))

/** The team's own main colour, white included ([teamColor] swaps a white one for the other colour). */
private fun mainColor(t: TeamInfo): Color {
    val known = TeamColors.paint(t)
    return (known.color ?: known.altColor)?.let { Color(it) } ?: teamColor(t)
}

/** The team's second colour, when it has one besides [mainColor]. */
private fun otherColor(t: TeamInfo): Color? =
    TeamColors.paint(t).altColor?.let { Color(it) }?.takeIf { it != mainColor(t) }

/** Whether two colours look alike (weighted RGB distance, 0 to 3). */
private fun tooClose(a: Color, b: Color): Boolean {
    val dr = a.red - b.red
    val dg = a.green - b.green
    val db = a.blue - b.blue
    val r = (a.red + b.red) / 2f
    return sqrt((2f + r) * dr * dr + 4f * dg * dg + (3f - r) * db * db) < TOO_CLOSE
}

/**
 * Draws the wash behind the content, [a] from the top left and [b] from the top right. It fills the
 * whole box: clip to the card's shape first. For two colours that don't come from teams (a sport's
 * own), use it directly; for a game use [sportsCardBackground].
 */
internal fun Modifier.sportsWash(a: Color, b: Color): Modifier = drawWithCache {
    val base = Brush.verticalGradient(listOf(WashTop, WashBottom))
    val radiusX = (size.width * 1.05f).coerceAtLeast(1f)
    // A gradient is always a circle: it's drawn with the ellipse's width and stretched to its height.
    val stretch = (size.height * 1.5f).coerceAtLeast(1f) / radiusX
    val centerY = size.height * 0.1f
    val left = Offset(0f, centerY)
    val right = Offset(size.width, centerY)
    val leftGlow = washGlow(a, left, radiusX)
    val rightGlow = washGlow(b, right, radiusX)
    onDrawBehind {
        drawRect(base)
        drawGlow(rightGlow, right, stretch)
        drawGlow(leftGlow, left, stretch)
    }
}

private fun washGlow(c: Color, center: Offset, radius: Float): Brush {
    val gone = c.copy(alpha = 0f)
    return Brush.radialGradient(0f to c, 0.68f to gone, 1f to gone, center = center, radius = radius)
}

/** [glow] stretched up and down around its centre; the rectangle is the one that lands exactly on the card. */
private fun DrawScope.drawGlow(glow: Brush, center: Offset, stretch: Float) {
    scale(scaleX = 1f, scaleY = stretch, pivot = center) {
        drawRect(glow, topLeft = Offset(0f, center.y - center.y / stretch), size = Size(size.width, size.height / stretch))
    }
}

/**
 * A game card's background in the "Game card style" setting ([design], SportsSettings.cardDesign):
 * "gradient" (and anything unknown) is the wash, "split" and "ghost" tint the card, "studio" adds
 * nothing. The last three need the card's own surface colour under them. In the two teams' colours,
 * or the league's when there aren't two sides (a race, a fight card).
 */
internal fun Modifier.sportsCardBackground(sides: List<Side>, league: League?, design: String): Modifier {
    if (design == "studio") return this
    if (design == "split" || design == "ghost") {
        val a = bandColor(if (sides.size == 2) bandBase(sides[0].team) else leagueColor(league))
        val b = if (sides.size == 2) bandColor(bandBase(sides[1].team)) else lerp(a, WashBottom, 0.55f)
        return background(
            if (design == "split") Brush.horizontalGradient(
                0f to a.copy(alpha = 0.52f), 0.499f to a.copy(alpha = 0.34f),
                0.501f to b.copy(alpha = 0.34f), 1f to b.copy(alpha = 0.52f),
            ) else Brush.horizontalGradient(
                0f to a.copy(alpha = 0.22f), 0.5f to Color.Transparent,
                1f to b.copy(alpha = 0.22f),
            )
        )
    }
    val (a, b) = sportsWashColors(sides) ?: washColor(leagueColor(league)).let { it to lerp(it, WashBottom, 0.55f) }
    return sportsWash(a, b)
}
