package com.nuvio.app.features.player

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** What lies over the picture in the new design, as measured; 0 while it is away. What only gives way keeps its height. */
internal class PlayerOverlayHeights {
    /** From the bottom edge to the top of the lower buttons. Keeps its value while they are hidden. */
    var controls by mutableStateOf(0.dp)
    var skipButton by mutableStateOf(0.dp)
    var nextCard by mutableStateOf(0.dp)
    /** The status line the card leaves out to give way; it is not in [nextCard] then. */
    var nextCardHiddenLine by mutableStateOf(0.dp)
    var torrentStatus by mutableStateOf(0.dp)
    /** From the top edge to the lower edge of the bar of buttons, and of the party's pill. */
    var topBar by mutableStateOf(0.dp)
    var partyPill by mutableStateOf(0.dp)

    fun room(height: Dp, narrow: Boolean): PlayerOverlayRoom = playerOverlayRoom(
        height = height,
        topBar = topBar,
        partyPill = partyPill,
        controls = controls,
        skipButton = skipButton,
        nextCard = nextCard + nextCardHiddenLine,
        torrentStatus = torrentStatus,
        narrow = narrow,
    )
}

/** What there is room for while the buttons show. The rest gives way, in this order. */
internal data class PlayerOverlayRoom(
    val torrentStatus: Boolean = true,
    val partyPill: Boolean = true,
    val nextCardLine: Boolean = true,
)

/** Distances from the bottom edge while the buttons show, so that nothing lies over anything else. */
internal data class PlayerOverlayPlaces(
    val nextCard: Dp,
    val skipButton: Dp,
    val torrentStatus: Dp,
    /** The room the buttons in the middle leave free below them. */
    val belowCenter: Dp,
)

internal val PlayerCenterHeight = 72.dp
private val OverlayGap = 8.dp

/** Upright, or a small phone: the lower buttons lose their words, and two overlays no longer fit side by side. */
internal fun isNarrowPlayer(width: Dp): Boolean = width < 560.dp

internal fun playerOverlayPlaces(
    controls: Dp,
    skipButton: Dp,
    nextCard: Dp,
    torrentStatus: Dp,
    narrow: Boolean,
): PlayerOverlayPlaces {
    val first = controls + OverlayGap
    val aboveCard = if (nextCard > 0.dp) first + nextCard + OverlayGap else first
    val skipBottom = if (narrow) aboveCard else first
    val aboveSkip = if (skipButton > 0.dp) skipBottom + skipButton + OverlayGap else first
    val statusBottom = maxOf(aboveCard, aboveSkip)
    return PlayerOverlayPlaces(
        nextCard = first,
        skipButton = skipBottom,
        torrentStatus = statusBottom,
        belowCenter = when {
            torrentStatus > 0.dp -> statusBottom + torrentStatus + OverlayGap
            // Sideways the skip button is left of the middle.
            narrow -> statusBottom
            else -> aboveCard
        },
    )
}

/**
 * What gives way so that the buttons in the middle fit between the bar and what lies at the bottom. [nextCard] is its
 * height with its status line, so that nothing changes back and forth.
 */
internal fun playerOverlayRoom(
    height: Dp,
    topBar: Dp,
    partyPill: Dp,
    controls: Dp,
    skipButton: Dp,
    nextCard: Dp,
    torrentStatus: Dp,
    narrow: Boolean,
): PlayerOverlayRoom {
    fun fits(status: Dp, pill: Dp): Boolean {
        val below = playerOverlayPlaces(controls, skipButton, nextCard, status, narrow).belowCenter
        return maxOf(topBar, pill) + OverlayGap + PlayerCenterHeight + below <= height
    }
    return when {
        fits(torrentStatus, partyPill) -> PlayerOverlayRoom()
        fits(0.dp, partyPill) -> PlayerOverlayRoom(torrentStatus = false)
        fits(0.dp, 0.dp) -> PlayerOverlayRoom(torrentStatus = false, partyPill = false)
        else -> PlayerOverlayRoom(torrentStatus = false, partyPill = false, nextCardLine = false)
    }
}

/**
 * Bottom padding of the centred buttons: they move up only as far as they have to, and never over what ends
 * [aboveCenter] from the top edge. So there is always room for their full size.
 */
internal fun playerCenterBottomPadding(belowCenter: Dp, aboveCenter: Dp, height: Dp): Dp {
    val needed = belowCenter * 2 + PlayerCenterHeight - height
    val most = height - PlayerCenterHeight - aboveCenter * 2
    return minOf(needed, most).coerceAtLeast(0.dp)
}

/** Measured as ever, but not there to see or to tap unless [shown]: hiding it cannot change what it was hidden for. */
internal fun Modifier.placedWhen(shown: Boolean): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout(placeable.width, placeable.height) { if (shown) placeable.place(0, 0) }
}

/** Tells [onHeight] how high [content] is, also when it goes away. Without it [content] is placed as it always was. */
@Composable
internal fun MeasuredOverlay(
    modifier: Modifier,
    onHeight: ((Dp) -> Unit)?,
    content: @Composable (Modifier) -> Unit,
) {
    if (onHeight == null) {
        content(modifier)
        return
    }
    DisposableEffect(Unit) { onDispose { onHeight(0.dp) } }
    val density = LocalDensity.current
    Box(modifier.onSizeChanged { size -> onHeight(with(density) { size.height.toDp() }) }) { content(Modifier) }
}
