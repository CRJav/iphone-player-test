package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.player_loading_buffering
import nuvio.composeapp.generated.resources.player_loading_building
import nuvio.composeapp.generated.resources.player_loading_starting
import nuvio.composeapp.generated.resources.player_loading_subtitles
import nuvio.composeapp.generated.resources.player_loading_subtitles_from
import nuvio.composeapp.generated.resources.player_loading_subtitles_progress
import nuvio.composeapp.generated.resources.player_loading_subtitles_addon
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The player start-up steps, as NuvioTV shows them: the engine is created, then it opens the
 * source and reads its tracks, then it buffers until it can play.
 */
internal fun playerLoadingStatusResource(
    showStatus: Boolean,
    controllerReady: Boolean,
    snapshot: PlayerPlaybackSnapshot,
): StringResource? = when {
    !showStatus -> null
    !controllerReady -> Res.string.player_loading_building
    snapshot.isLoading && snapshot.isOpening -> Res.string.player_loading_starting
    else -> Res.string.player_loading_buffering
}

/**
 * The steps of a start in the order they happen, with the part of the loading bar each one stands for.
 * The search screen before the player knows the first two. The player starts at [SourceFound], so the
 * bar cannot go back between the two screens and nothing has to be handed over.
 */
internal enum class PlayerLoadingStep(val progress: Float) {
    Searching(0.05f),
    SourceFound(0.25f),
    PlayerCreated(0.45f),
    SourceOpened(0.70f),
    Picture(1f),
}

/** The player's own step, or null when there is nothing new to show: it failed, or it loads again after it has played. */
internal fun playerLoadingStep(
    controllerReady: Boolean,
    loadCompleted: Boolean,
    snapshot: PlayerPlaybackSnapshot,
): PlayerLoadingStep? = when {
    loadCompleted -> PlayerLoadingStep.Picture.takeIf { !snapshot.isLoading && !snapshot.isOpening }
    !controllerReady -> PlayerLoadingStep.SourceFound
    snapshot.isOpening -> PlayerLoadingStep.PlayerCreated
    else -> PlayerLoadingStep.SourceOpened
}

/**
 * How far the loading bar is after [step], when it had [reached] this far. It never goes back, so with another
 * source it stays where it was. Only the picture fills it, and the load after that one starts over.
 * [torrent] is [p2pInitialLoadingProgress], which runs between the source and the picture.
 */
internal fun nextLoadingProgress(reached: Float, step: PlayerLoadingStep, torrent: Float? = null): Float {
    if (step == PlayerLoadingStep.Picture) return step.progress
    val found = PlayerLoadingStep.SourceFound.progress
    val torrentPart = torrent?.let { found + it.coerceIn(0f, P2pInitialLoadingMaximum) * (1f - found) } ?: 0f
    val now = maxOf(step.progress, torrentPart)
    return if (reached >= PlayerLoadingStep.Picture.progress) now else maxOf(reached, now)
}

/** [nextLoadingProgress] over the steps this screen goes through. */
@Composable
internal fun rememberLoadingProgress(step: PlayerLoadingStep?, torrent: Float? = null): Float {
    val reached = remember { floatArrayOf(0f) }
    val progress = if (step == null) reached[0] else nextLoadingProgress(reached[0], step, torrent)
    SideEffect { reached[0] = progress }
    return progress
}

@Composable
internal fun playerLoadingStatusMessage(
    showStatus: Boolean,
    controllerReady: Boolean,
    snapshot: PlayerPlaybackSnapshot,
): String? = playerLoadingStatusResource(showStatus, controllerReady, snapshot)
    ?.let { stringResource(it) }

@Composable
internal fun subtitleLoadingStatusMessage(): String {
    val progress by SubtitleRepository.loadingProgress.collectAsStateWithLifecycle()
    return subtitleLoadingStatusMessage(progress)
}

@Composable
internal fun subtitleLoadingStatusMessage(progress: SubtitleLoadingProgress?): String = when {
    progress == null -> stringResource(Res.string.player_loading_subtitles)
    progress.completed == 0 -> stringResource(Res.string.player_loading_subtitles_from, progress.total)
    !progress.addonName.isNullOrBlank() -> stringResource(
        Res.string.player_loading_subtitles_addon,
        progress.addonName,
        progress.completed,
        progress.total,
    )
    else -> stringResource(Res.string.player_loading_subtitles_progress, progress.completed, progress.total)
}
