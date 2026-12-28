package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.snapshotFlow
import com.nuvio.app.core.sync.AppForegroundMonitor
import com.nuvio.app.core.sync.AppVisibility
import com.nuvio.app.features.livetv.data.ProviderStreams
import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.livetv.player.LiveTvPlayback
import com.nuvio.app.features.party.PartyRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** How long a switch waits for the old stream to be closed. */
private const val SURFACE_CLOSE_WAIT_MS = 2_000L

/**
 * The video surface taken away on purpose, so its stream is closed before the next one is asked
 * for; with what is needed to open the same source again when the next one can't be had.
 */
internal class SurfaceHold(
    val sourceUrl: String,
    val positionMs: Long,
    val progressFraction: Float?,
    val paused: Boolean,
) {
    /** Another player takes over: this one never opens its source again. */
    var leaving = false
}

internal fun PlayerScreenRuntime.newSurfaceHold(): SurfaceHold {
    val position = if (isLiveTv) 0L else knownPositionMs()
    return SurfaceHold(
        sourceUrl = activeSourceUrl,
        positionMs = position ?: activeInitialPositionMs,
        progressFraction = activeInitialProgressFraction.takeIf { position == null },
        paused = !shouldPlay,
    )
}

/**
 * Waits until the surface held back is gone. Its disposal returns only once the engine has shut
 * down (on iPhone mpv_terminate_destroy), so the connection is closed by then. False: it is still
 * there (nothing is drawn while the app is in the background).
 */
private suspend fun PlayerScreenRuntime.awaitSurfaceClosed(): Boolean {
    withTimeoutOrNull(SURFACE_CLOSE_WAIT_MS) { openSurfaces.first { it == 0 } }
    return openSurfaces.value == 0
}

/** Ends [hold]; when nothing new was opened, the same source is opened again where it was. */
internal fun PlayerScreenRuntime.releaseSurface(hold: SurfaceHold) {
    if (surfaceHold !== hold || hold.leaving) return
    if (openSurfaces.value == 0 && activeSourceUrl == hold.sourceUrl) {
        val error = errorMessage
        reopenLiveSource()
        errorMessage = error
        // Stopped in the window, and the chosen channel could not be had: still nothing loads.
        if (windowStopped != null) playbackSnapshot = PlayerPlaybackSnapshot(isLoading = false)
        activeInitialPositionMs = hold.positionMs
        activeInitialProgressFraction = hold.progressFraction
        initialSeekApplied = hold.positionMs <= 0L && (hold.progressFraction ?: 0f) <= 0f
        shouldPlay = true
        pauseWhenStarted = hold.paused
    }
    surfaceHold = null
}

/** [switchLiveChannel] for the seam: tells how it went, and can close the old stream first. */
internal suspend fun PlayerScreenRuntime.switchLiveChannelForSeam(
    channel: LiveChannel,
    nowTitle: String?,
    closeFirst: Boolean,
): PlayerSwitchResult {
    if (surfaceHold != null) return PlayerSwitchResult.NOT_POSSIBLE
    if (channel.key == activeVideoId && errorMessage == null && windowStopped == null) return PlayerSwitchResult.OK
    cancelLiveEndReconnect(resetAttempts = true)
    adaptiveBackupJob?.cancel()
    credentialRefreshJob?.cancel()
    val hold = if (closeFirst) newSurfaceHold().also { surfaceHold = it } else null
    var result = PlayerSwitchResult.FAILED
    val job = scope.launch {
        if (hold != null && !awaitSurfaceClosed()) {
            result = PlayerSwitchResult.NOT_POSSIBLE
            return@launch
        }
        try {
            applyLiveChannel(channel, nowTitle)
            result = PlayerSwitchResult.OK
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { }
    }
    credentialRefreshJob = job
    // Also when the job is cancelled before it began: the surface is never left away.
    if (hold != null) job.invokeOnCompletion { releaseSurface(hold) }
    job.join()
    return result
}

/**
 * Stops this player's stream, prepares another launch and puts its player in this one's place.
 * The progress is saved when this screen goes, as on a normal leave. [beforeOpen] runs with the
 * new launch id just before the new player is opened.
 */
internal suspend fun PlayerScreenRuntime.replacePlayerForSeam(
    prepare: suspend () -> Pair<Long, String>,
    beforeOpen: (launchId: Long) -> Unit,
): PlayerSwitchResult {
    val replacePlayer = args.onReplacePlayer ?: return PlayerSwitchResult.NOT_POSSIBLE
    if (surfaceHold != null) return PlayerSwitchResult.NOT_POSSIBLE
    cancelLiveEndReconnect(resetAttempts = true)
    adaptiveBackupJob?.cancel()
    credentialRefreshJob?.cancel()
    val hold = newSurfaceHold().also { surfaceHold = it }
    var result = PlayerSwitchResult.FAILED
    val job = scope.launch {
        if (!awaitSurfaceClosed()) {
            result = PlayerSwitchResult.NOT_POSSIBLE
            return@launch
        }
        try {
            val (launchId, title) = prepare()
            hold.leaving = true
            beforeOpen(launchId)
            replacePlayer(launchId, title)
            result = PlayerSwitchResult.OK
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { }
    }
    credentialRefreshJob = job
    job.invokeOnCompletion { releaseSurface(hold) }
    job.join()
    return result
}

/** The film or episode on screen as it can be opened again, at the place it has reached. */
internal fun PlayerScreenRuntime.seamFilm(): PlayingBefore.Film? {
    val launch = args.launchId?.let(PlayerLaunchStore::get) ?: return null
    return PlayingBefore.Film(currentLaunch(launch), paused = !shouldPlay)
}

/** The live error the player reported, for the source it belongs to (the text on screen is translated). */
internal fun PlayerScreenRuntime.noteLiveError(message: String?) {
    lastLiveError = "$activeSourceUrl|$livePlaybackGeneration" to message
}

internal fun PlayerScreenRuntime.seamState(): PlayerSeamState {
    val live = isContinuousLivePlayback
    val snapshot = playbackSnapshot
    val loading = surfaceHold != null || !initialLoadCompleted || snapshot.isLoading || pauseWhenStarted ||
        playbackSnapshotKey != activePlaybackKey || credentialRefreshJob?.isActive == true ||
        adaptiveBackupJob?.isActive == true || liveEndReconnectJob?.isActive == true
    val kind = playerKindOf(live, isLiveTv, args.contentType, parentMetaType)
    val controls = controlsVisible || showParentalGuide
    val panel = isPanelOpen || livePanelOpen || showChaptersPanel || showPartyChat || showSwitchEngineConfirm ||
        pendingP2pSwitch != null || stillWatchingCountdown != null
    return PlayerSeamState(
        open = true,
        kind = kind,
        channelKey = activeVideoId.takeIf { live },
        busy = firstBusy(
            mapOf(
                PlayerBusy.APP_IN_BACKGROUND to seamInBackground,
                PlayerBusy.PICTURE_IN_PICTURE to seamInPip,
                PlayerBusy.WATCH_PARTY to seamInParty,
                PlayerBusy.LOCKED to playerControlsLocked,
                PlayerBusy.PANEL_OPEN to panel,
                PlayerBusy.ERROR to (errorMessage != null || windowStopped != null),
                PlayerBusy.ENDED to snapshot.isEnded,
                PlayerBusy.PAUSED to (!shouldPlay || (!loading && !snapshot.isPlaying)),
                PlayerBusy.LOADING to loading,
                PlayerBusy.CONTROLS_VISIBLE to controls,
            ),
        ),
        cardVisible = kind != PlayerKind.OTHER && !controls && !panel && !playerControlsLocked && !seamInPip &&
            !seamInBackground && !goalPopupShown,
        // Stopped in the window it waits for the viewer, as after a pause.
        viewerPaused = viewerPaused || windowStopped != null,
    )
}

@Composable
internal fun PlayerScreenRuntime.BindPlayerSeam() {
    val inPip = rememberIsInPictureInPicture()
    SideEffect { seamInPip = inPip }
    DisposableEffect(Unit) {
        PlayerSeam.attach(this@BindPlayerSeam)
        onDispose { PlayerSeam.detach(this@BindPlayerSeam) }
    }
    // Every stream this player lets go of (another channel, a backup, closing): its provider may count it a little longer.
    DisposableEffect(activeSourceUrl) {
        val url = activeSourceUrl
        val provider = providerPlaying(url)
        drawnSourceUrl = url
        // Stopped in the window: this one isn't opened, so it can't be left either.
        if (windowStopped != null) leftInWindowUrl = url
        onDispose {
            // Left in the window already, and said so then.
            if (leftInWindowUrl == url) leftInWindowUrl = null
            else if (provider != null) ProviderStreams.left(provider)
        }
    }
    LaunchedEffect(Unit) { PartyRepository.state.collect { seamInParty = it.party != null } }
    LaunchedEffect(Unit) {
        AppForegroundMonitor.events().collect {
            seamInBackground = it == AppVisibility.Background
            if (!seamInBackground) lastPlayed.forget()
        }
    }
    LaunchedEffect(Unit) { snapshotFlow { seamState() }.collect { PlayerSeam.publish(this@BindPlayerSeam, it) } }
    LaunchedEffect(Unit) {
        snapshotFlow { errorMessage }.collect { error ->
            val key = activeVideoId
            // Still playing: a channel picked by hand could not be opened, the old one goes on.
            if (error == null || key == null || !isContinuousLivePlayback || playbackSnapshot.isPlaying) return@collect
            val raw = lastLiveError?.takeIf { it.first == "$activeSourceUrl|$livePlaybackGeneration" }?.second
            PlayerSeam.failed(this@BindPlayerSeam, PlayerFailure(key, LiveTvPlayback.connectionLimit(raw)))
        }
    }
    // The viewer's pause also ends when the video plays again without a press (the app opened a fresh link).
    LaunchedEffect(viewerPaused) {
        if (!viewerPaused) return@LaunchedEffect
        // The pause itself takes a moment to show.
        snapshotFlow { playbackSnapshot.isPlaying }.first { !it }
        snapshotFlow {
            shouldPlay && !pauseWhenStarted && playbackSnapshotKey == activePlaybackKey &&
                playbackSnapshot.isPlaying && !playbackSnapshot.isLoading
        }.first { it }
        viewerPaused = false
    }
    // A film left paused comes back paused. It has to start first: mpv drops a seek sent before the file is open.
    LaunchedEffect(pauseWhenStarted) {
        if (!pauseWhenStarted) return@LaunchedEffect
        snapshotFlow {
            !shouldPlay || errorMessage != null || (initialSeekApplied && playbackSnapshotKey == activePlaybackKey &&
                playbackSnapshot.isPlaying && !playbackSnapshot.isLoading)
        }.first { it }
        if (shouldPlay && errorMessage == null) {
            shouldPlay = false
            playerController?.pause()
            // It was the viewer who left it paused.
            if (keepsPause) viewerPaused = true
        }
        pauseWhenStarted = false
    }
}
