package com.nuvio.app.features.servicepages

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.horizontalScrollAxisRange
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** Where a [WideFirstRowView] stands. It lives with the page, which needs it to choose the preview. */
@Stable
internal class WideRowState(card: Int = 0) {
    /** In cards, see [WideFirstRow]. Changes with every frame of a swipe: read it in layout or drawing. */
    var position by mutableFloatStateOf(card.toFloat())
        private set

    private var lastPosition = Float.MAX_VALUE
    private var stepPx = 1f

    val scrollable = ScrollableState { delta ->
        val before = position
        position = (before + delta / stepPx).coerceIn(0f, lastPosition)
        (position - before) * stepPx
    }

    val isScrollInProgress: Boolean get() = scrollable.isScrollInProgress

    /** The card that is the wide one, or nearest to it. */
    fun selected(cardCount: Int): Int = position.roundToInt().coerceIn(0, (cardCount - 1).coerceAtLeast(0))

    fun fit(lastPosition: Float, stepPx: Float) {
        this.lastPosition = lastPosition
        this.stepPx = stepPx
        if (position > lastPosition) position = lastPosition
    }

    fun distanceToRest(flingPx: Float): Float =
        (settledCard(position, flingPx / stepPx, lastPosition) - position) * stepPx

    /** Takes away what the rounding of many small steps has left. */
    fun rest() {
        val card = position.roundToInt().toFloat()
        if (abs(position - card) < 0.02f) position = card
    }
}

/** Always ends at a card; how far it goes depends on the swipe. */
private class RestAtCard(
    private val state: WideRowState,
    private val decay: DecayAnimationSpec<Float>,
    private val animation: AnimationSpec<Float>,
) : FlingBehavior {
    override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
        val distance = state.distanceToRest(decay.calculateTargetValue(0f, initialVelocity))
        if (distance != 0f) {
            var moved = 0f
            AnimationState(initialValue = 0f, initialVelocity = initialVelocity).animateTo(distance, animation) {
                scrollBy(value - moved)
                moved = value
            }
        }
        state.rest()
        return 0f
    }
}

/**
 * The row whose first card is wide: swiping makes the next one wide while the one before gets narrow. [card] draws the
 * card number `index` into the space it gets; `isWide` is true for the two cards that can be wider than the others just
 * now. The position is read in layout only, so a swipe composes nothing but the cards that come in.
 */
@Composable
internal fun WideFirstRowView(
    state: WideRowState,
    row: WideFirstRow,
    cardCount: Int,
    cardKey: (index: Int) -> Any,
    calm: Boolean,
    modifier: Modifier = Modifier,
    card: @Composable (index: Int, isWide: Boolean) -> Unit,
) {
    val stepPx = with(LocalDensity.current) { WIDE_ROW_STEP.dp.toPx() }
    SideEffect { state.fit(row.lastPosition, stepPx) }
    val fling = remember(state, calm) {
        RestAtCard(
            state = state,
            decay = exponentialDecay(),
            animation = if (calm) {
                tween(CALM_FADE_MILLIS)
            } else {
                spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)
            },
        )
    }
    val first by remember(state, row) {
        derivedStateOf { floor(state.position.coerceIn(0f, row.lastPosition)).toInt() }
    }
    val shown = row.cardsNear(first.toFloat())
    val scope = rememberCoroutineScope()
    Layout(
        content = {
            for (index in shown) {
                key(cardKey(index)) {
                    Box { card(index, index == first || index == first + 1) }
                }
            }
        },
        modifier = modifier
            .fillMaxWidth()
            .clipToBounds()
            .semantics {
                horizontalScrollAxisRange = ScrollAxisRange(value = { state.position }, maxValue = { row.lastPosition })
                scrollBy { x, _ ->
                    if (x == 0f) return@scrollBy false
                    // One card for each step of VoiceOver, whatever distance it asks for.
                    scope.launch {
                        state.scrollable.animateScrollBy(state.distanceToRest(if (x > 0f) stepPx else -stepPx))
                        state.rest()
                    }
                    true
                }
            }
            .scrollable(
                state = state.scrollable,
                orientation = Orientation.Horizontal,
                reverseDirection = LocalLayoutDirection.current == LayoutDirection.Ltr,
                flingBehavior = fling,
            ),
    ) { measurables, constraints ->
        val position = state.position
        val height = WIDE_ROW_CARD_HEIGHT.dp.roundToPx()
        val cards = measurables.mapIndexed { i, measurable ->
            measurable.measure(Constraints.fixed(row.place(shown.first + i, position).width.dp.roundToPx(), height))
        }
        layout(constraints.maxWidth, height) {
            cards.forEachIndexed { i, placeable ->
                placeable.placeRelative(row.place(shown.first + i, position).x.dp.roundToPx(), 0)
            }
        }
    }
}

/** How wide a card is between narrow (0) and wide (1). */
internal fun WideRowState.wideness(index: Int): Float = (1f - abs(index - position)).coerceIn(0f, 1f)

/** Beyond this width more narrow cards come into view instead of an ever wider first one (landscape). */
internal val WIDE_ROW_MAX_WIDTH: Dp = 620.dp
