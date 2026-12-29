package com.nuvio.app.features.servicepages

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/**
 * Ends every swipe where [distance] says, in px from here: it gets the finger's velocity and how far the swipe would
 * go by itself. Both are positive towards the end.
 */
internal class RestingFling(
    private val animation: AnimationSpec<Float>,
    private val onRest: () -> Unit = { },
    private val distance: (velocity: Float, travel: Float) -> Float,
) : FlingBehavior {
    private val decay = exponentialDecay<Float>()

    override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
        val goal = distance(initialVelocity, decay.calculateTargetValue(0f, initialVelocity))
        if (goal != 0f) {
            var moved = 0f
            AnimationState(initialValue = 0f, initialVelocity = initialVelocity).animateTo(goal, animation) {
                scrollBy(value - moved)
                moved = value
            }
        }
        onRest()
        return 0f
    }
}

internal fun restAnimation(calm: Boolean): AnimationSpec<Float> = if (calm) {
    tween(CALM_FADE_MILLIS)
} else {
    spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)
}

/**
 * Brings [state] back to a resting place whenever it stands elsewhere without a finger having left it there: after a
 * step of VoiceOver, a turned phone, or a row that has closed. [distance] is how far it is from here, in px.
 */
@Composable
internal fun KeepAtRest(state: LazyListState, calm: Boolean, distance: () -> Float) {
    val latestDistance by rememberUpdatedState(distance)
    LaunchedEffect(state, calm) {
        snapshotFlow { if (state.isScrollInProgress) 0f else latestDistance() }.collect { away ->
            if (abs(away) < NEAR_ENOUGH_PX) return@collect
            delay(REST_DELAY_MILLIS)
            if (!state.isScrollInProgress) untilTouched { state.animateScrollBy(latestDistance(), restAnimation(calm)) }
        }
    }
}

/** A finger that stops [move] ends only that, not the coroutine around it. */
internal suspend fun untilTouched(move: suspend () -> Unit) {
    try {
        move()
    } catch (stopped: CancellationException) {
        currentCoroutineContext().ensureActive()
    }
}

/** Positions in lists are whole pixels, the sizes they are reckoned from aren't always. */
private const val NEAR_ENOUGH_PX = 3f
private const val REST_DELAY_MILLIS = 120L
