package com.nuvio.app.features.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.prefersReducedMotion
import com.nuvio.app.features.p2p.P2pLoadingStatus
import com.nuvio.app.features.player.skip.NextEpisodeCard
import com.nuvio.app.features.player.skip.NextEpisodeInfo
import com.nuvio.app.features.player.skip.SkipIntroButton
import com.nuvio.app.features.player.skip.SkipInterval

@Composable
internal fun BoxScope.PlayerPlaybackOverlays(
    playerControlsLocked: Boolean,
    useLegacyLayout: Boolean,
    lockedOverlayVisible: Boolean,
    showRemainingTime: Boolean = false,
    playbackSnapshot: PlayerPlaybackSnapshot,
    displayedPositionMs: Long,
    metrics: PlayerLayoutMetrics,
    horizontalSafePadding: Dp,
    onUnlock: () -> Unit,
    showOpeningOverlay: Boolean,
    backdropArtwork: String?,
    logo: String?,
    title: String,
    onBackWithProgress: () -> Unit,
    openingLoadingMessage: String?,
    p2pInitialLoadingProgress: Float?,
    showP2pRebufferStats: Boolean,
    p2pRebufferMessage: String?,
    p2pRebufferProgress: Float?,
    currentGestureFeedback: GestureFeedbackState?,
    renderedGestureFeedback: GestureFeedbackState?,
    initialLoadCompleted: Boolean,
    pausedOverlayVisible: Boolean,
    activeSkipInterval: SkipInterval?,
    skipsToPostCredits: Boolean,
    skipIntervalDismissed: Boolean,
    controlsVisible: Boolean,
    onSkipInterval: (SkipInterval) -> Unit,
    onDismissSkipInterval: () -> Unit,
    sliderEdgePadding: Dp,
    overlayBottomPadding: Dp,
    isSeries: Boolean,
    nextEpisodeInfo: NextEpisodeInfo?,
    showNextEpisodeCard: Boolean,
    nextEpisodeAutoPlaySearching: Boolean,
    nextEpisodeAutoPlaySourceName: String?,
    nextEpisodeAutoPlayCountdown: Int?,
    blurUnwatchedEpisodes: Boolean,
    onPlayNextEpisode: () -> Unit,
    onDismissNextEpisode: () -> Unit,
    stillWatchingCountdown: Int?,
    onContinueStillWatching: () -> Unit,
    onExitStillWatching: () -> Unit,
    errorMessage: String?,
    onDismissError: () -> Unit,
    /** Set in the player's new design, which draws its own loading screen. */
    loadingProgress: Float? = null,
    /** Set in the new design: what lies at the bottom is measured there, so that nothing covers its buttons. */
    newDesignHeights: PlayerOverlayHeights? = null,
    isNarrow: Boolean = false,
    /** What of it fits while the buttons show. */
    newDesignRoom: PlayerOverlayRoom = PlayerOverlayRoom(),
    gestureTextTop: Dp = 40.dp,
) {
    val places = newDesignHeights?.takeIf { controlsVisible }?.let { heights ->
        playerOverlayPlaces(
            // Not measured yet in the very first picture.
            controls = heights.controls.takeIf { it > 0.dp } ?: overlayBottomPadding,
            skipButton = heights.skipButton,
            nextCard = heights.nextCard,
            torrentStatus = heights.torrentStatus,
            narrow = isNarrow,
        )
    }
    val room = if (places != null) newDesignRoom else PlayerOverlayRoom()
    AnimatedVisibility(
        visible = playerControlsLocked && lockedOverlayVisible,
        enter = fadeIn(),
        exit = fadeOut(),
    ) {
        LockedPlayerOverlay(
            playbackSnapshot = playbackSnapshot,
            displayedPositionMs = displayedPositionMs,
            metrics = metrics,
            horizontalSafePadding = horizontalSafePadding,
            onUnlock = onUnlock,
            useLegacyLayout = useLegacyLayout,
            showRemainingTime = showRemainingTime,
            modifier = Modifier.fillMaxSize(),
        )
    }

    AnimatedVisibility(
        visible = showOpeningOverlay,
        enter = fadeIn(),
        exit = fadeOut(),
    ) {
        if (loadingProgress != null) {
            PlayerLoadingOverlay(
                artwork = backdropArtwork,
                logo = logo,
                title = title,
                onBack = onBackWithProgress,
                progress = loadingProgress,
                message = openingLoadingMessage,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            OpeningOverlay(
                artwork = backdropArtwork,
                logo = logo,
                title = title,
                onBack = onBackWithProgress,
                horizontalSafePadding = horizontalSafePadding,
                modifier = Modifier.fillMaxSize(),
                message = openingLoadingMessage,
                progress = p2pInitialLoadingProgress,
            )
        }
    }

    MeasuredOverlay(
        modifier = if (places != null) {
            Modifier.align(Alignment.BottomCenter).padding(bottom = places.torrentStatus)
        } else {
            Modifier
                .align(Alignment.Center)
                .padding(top = 58.dp)
        },
        onHeight = newDesignHeights?.let { heights -> { height: Dp -> heights.torrentStatus = height } },
    ) { place ->
        P2pLoadingStatus(
            visible = showP2pRebufferStats && errorMessage == null,
            message = p2pRebufferMessage,
            progress = p2pRebufferProgress,
            modifier = if (newDesignHeights != null) place.placedWhen(room.torrentStatus) else place,
        )
    }

    PlayerGestureOverlay(
        currentFeedback = currentGestureFeedback,
        renderedFeedback = renderedGestureFeedback,
        useLegacyLayout = useLegacyLayout,
        horizontalSafePadding = horizontalSafePadding,
        horizontalPadding = metrics.horizontalPadding,
        textTop = gestureTextTop,
    )

    if (!playerControlsLocked) {
        val skipButtonBottomPadding by animateDpAsState(
            targetValue = if (controlsVisible) {
                places?.skipButton ?: (overlayBottomPadding + 16.dp)
            } else {
                playerTimelineBottomInsets(metrics).asPaddingValues().calculateBottomPadding() + 16.dp
            },
            animationSpec = if (newDesignHeights != null && prefersReducedMotion()) snap() else tween(durationMillis = 200),
            label = "skipButtonBottomPadding",
        )
        MeasuredOverlay(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = sliderEdgePadding, bottom = skipButtonBottomPadding),
            onHeight = newDesignHeights?.let { heights -> { height: Dp -> heights.skipButton = height } },
        ) { place ->
            SkipIntroButton(
                interval = if (!initialLoadCompleted || (pausedOverlayVisible && !controlsVisible)) null else activeSkipInterval,
                skipsToPostCredits = skipsToPostCredits,
                dismissed = skipIntervalDismissed,
                controlsVisible = controlsVisible,
                onSkip = {
                    activeSkipInterval?.let(onSkipInterval)
                },
                onDismiss = onDismissSkipInterval,
                modifier = place,
            )
        }
    }

    if (isSeries && (!playerControlsLocked || stillWatchingCountdown != null)) {
        MeasuredOverlay(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = sliderEdgePadding, bottom = places?.nextCard ?: overlayBottomPadding),
            onHeight = newDesignHeights?.let { heights -> { height: Dp -> heights.nextCard = height } },
        ) { place ->
            NextEpisodeCard(
                nextEpisode = nextEpisodeInfo,
                visible = showNextEpisodeCard || nextEpisodeAutoPlaySearching || nextEpisodeAutoPlayCountdown != null ||
                    stillWatchingCountdown != null,
                isAutoPlaySearching = nextEpisodeAutoPlaySearching,
                autoPlaySourceName = nextEpisodeAutoPlaySourceName,
                autoPlayCountdownSec = nextEpisodeAutoPlayCountdown,
                stillWatchingCountdownSec = stillWatchingCountdown,
                blurred = blurUnwatchedEpisodes && nextEpisodeInfo?.isWatched == false,
                onPlayNext = if (stillWatchingCountdown != null) onContinueStillWatching else onPlayNextEpisode,
                onDismiss = if (stillWatchingCountdown != null) onExitStillWatching else onDismissNextEpisode,
                modifier = place,
                showStatusLine = room.nextCardLine,
                onStatusLineHidden = { height -> newDesignHeights?.nextCardHiddenLine = height },
            )
        }
    }

    if (errorMessage != null) {
        ErrorModal(
            message = errorMessage,
            onDismiss = onDismissError,
        )
    }
}
