package com.nuvio.app.features.livetv.ui.sports.clips

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import com.nuvio.app.core.ui.LocalScreenActive
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.NuvioPrimaryButton
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.features.livetv.data.VideoPlaying
import com.nuvio.app.features.livetv.sports.SportsRepository
import com.nuvio.app.features.livetv.sports.clips.BigPlays
import com.nuvio.app.features.livetv.sports.clips.Clip
import com.nuvio.app.features.livetv.sports.clips.ClipEnd
import com.nuvio.app.features.livetv.sports.clips.ClipRun
import com.nuvio.app.features.livetv.sports.clips.ClipSignal
import com.nuvio.app.features.livetv.sports.clips.ClipState
import com.nuvio.app.features.livetv.sports.clips.ClipWatch
import com.nuvio.app.features.player.EnterImmersivePlayerMode
import com.nuvio.app.features.player.HidePlayerSystemBars
import com.nuvio.app.features.player.LockPlayerToLandscape
import com.nuvio.app.features.player.PlatformPlayerSurface
import com.nuvio.app.features.player.PlayerEngineController
import com.nuvio.app.features.player.PlayerWindow
import com.nuvio.app.features.player.WindowKind
import com.nuvio.app.features.player.rememberIsInPictureInPicture
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_close
import nuvio.composeapp.generated.resources.action_next
import nuvio.composeapp.generated.resources.action_play
import nuvio.composeapp.generated.resources.action_previous
import nuvio.composeapp.generated.resources.action_retry
import nuvio.composeapp.generated.resources.clips_again
import nuvio.composeapp.generated.resources.clips_done
import nuvio.composeapp.generated.resources.clips_none
import nuvio.composeapp.generated.resources.clips_not_playing
import nuvio.composeapp.generated.resources.clips_other_video
import nuvio.composeapp.generated.resources.clips_position
import nuvio.composeapp.generated.resources.clips_unreadable
import nuvio.composeapp.generated.resources.compose_action_pause
import org.jetbrains.compose.resources.stringResource

private const val CONTROLS_SHOWN_MS = 4_000L

/** Time for the other player to close before the page says it is still there. */
private const val OTHER_VIDEO_WAIT_MS = 1_500L

/**
 * Big plays: this week's short NFL clips one after the other in one player, full screen. Public clips
 * only, so no provider's stream is used. [closeOtherPlayback] closes a player left in the small
 * window; while one is there nothing starts here, so two videos never sound together. [active]: this
 * page is the current one and no player page is still leaving.
 */
@Composable
internal fun BigPlaysScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = true,
    closeOtherPlayback: () -> Unit = {},
) {
    LockPlayerToLandscape()
    HidePlayerSystemBars()
    var attempt by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    /** Null: nothing could be read. */
    var clips by remember { mutableStateOf<List<Clip>?>(null) }
    var run by remember { mutableStateOf(ClipRun(0)) }
    LaunchedEffect(attempt) {
        loading = true
        val read = BigPlays.load()
        clips = read
        run = ClipRun(read?.size ?: 0)
        loading = false
    }

    val windowKind by PlayerWindow.kind.collectAsStateWithLifecycle()
    val otherVideo = rememberIsInPictureInPicture() || windowKind == WindowKind.IN_APP
    var otherStays by remember { mutableStateOf(false) }
    LaunchedEffect(otherVideo) {
        otherStays = false
        if (otherVideo) {
            closeOtherPlayback()
            delay(OTHER_VIDEO_WAIT_MS)
            otherStays = true
        }
    }

    Box(modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        val list = clips
        val clip = list?.getOrNull(run.index)
        val again = { attempt += 1 }
        when {
            !active -> Unit
            otherVideo -> if (otherStays) PlainMessage(stringResource(Res.string.clips_other_video)) else NuvioLoadingIndicator()
            loading -> NuvioLoadingIndicator()
            list == null -> PlainMessage(stringResource(Res.string.clips_unreadable), stringResource(Res.string.action_retry), again)
            clip == null -> PlainMessage(stringResource(Res.string.clips_none), stringResource(Res.string.action_retry), again)
            run.end == ClipEnd.NOT_PLAYING -> PlainMessage(stringResource(Res.string.clips_not_playing), stringResource(Res.string.action_retry), again)
            run.end == ClipEnd.DONE -> PlainMessage(stringResource(Res.string.clips_done), stringResource(Res.string.clips_again), again)
            else -> ClipPlayer(clip, run, onRun = { change -> run = change(run) })
        }
        ControlButton(
            Icons.Filled.Close,
            stringResource(Res.string.action_close),
            Modifier.align(Alignment.TopStart).windowInsetsPadding(WindowInsets.safeDrawing).padding(NuvioTokens.Space.s12),
            onClick = onBack,
        )
    }
}

/** What the player last said, kept from one clip to the next. */
private class PlayerMemory {
    var state: ClipState? = null
    var at: TimeMark? = null
    /** The clip that already moved the list on: a second signal of it must not skip the next one. */
    var finished: ClipWatch? = null
}

@Composable
private fun ClipPlayer(clip: Clip, run: ClipRun, onRun: ((ClipRun) -> ClipRun) -> Unit) {
    val sports by SportsRepository.settings.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateAsState()
    val screenActive = LocalScreenActive.current
    val inFront = screenActive && lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    var paused by remember { mutableStateOf(false) }
    var controls by remember { mutableStateOf(true) }
    var waiting by remember { mutableStateOf(true) }
    var controller by remember { mutableStateOf<PlayerEngineController?>(null) }
    val memory = remember { PlayerMemory() }
    val watch = remember(run.load) { ClipWatch(memory.state) }

    fun act(signal: ClipSignal) {
        if (signal == ClipSignal.NONE || memory.finished === watch) return
        memory.finished = watch
        onRun { if (signal == ClipSignal.ENDED) it.ended() else it.failed() }
    }

    EnterImmersivePlayerMode(keepScreenAwake = inFront && !paused)
    if (inFront) {
        DisposableEffect(Unit) {
            VideoPlaying.opened()
            onDispose { VideoPlaying.closed() }
        }
    }
    // At once, not with the next drawing: iOS opens its small window by itself only over a video that
    // still plays when the app leaves. On the return the iPhone player starts by itself, also a clip
    // the viewer had paused.
    DisposableEffect(lifecycle, controller, screenActive) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> controller?.pause()
                Lifecycle.Event.ON_RESUME -> if (screenActive && !paused) controller?.play() else controller?.pause()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(controls, paused, run.load) {
        if (controls && !paused) {
            delay(CONTROLS_SHOWN_MS)
            controls = false
        }
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        PlatformPlayerSurface(
            sourceUrl = clip.url,
            modifier = Modifier.fillMaxSize(),
            playWhenReady = inFront && !paused,
            onControllerReady = { controller = it },
            onSnapshot = { now ->
                val state = ClipState(now.isOpening, now.isPlaying, now.isEnded, now.positionMs, now.durationMs, now.isLoading)
                val sinceMs = memory.at?.elapsedNow()?.inWholeMilliseconds ?: 0L
                memory.at = TimeSource.Monotonic.markNow()
                memory.state = state
                val signal = watch.onState(state, sinceMs, counting = inFront && !paused)
                waiting = !paused && (!watch.shown || now.isLoading)
                act(signal)
            },
            onError = { if (it != null) act(watch.onError()) },
        )
        // Above the native video, so that a tap reaches the page.
        Box(
            Modifier.fillMaxSize().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                controls = !controls
            },
        )
        when {
            controls -> Row(horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s24), verticalAlignment = Alignment.CenterVertically) {
                ControlButton(Icons.Filled.SkipPrevious, stringResource(Res.string.action_previous)) {
                    paused = false
                    if (run.hasPrevious) onRun { it.previous() } else controller?.seekTo(0L)
                }
                ControlButton(
                    if (paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                    stringResource(if (paused) Res.string.action_play else Res.string.compose_action_pause),
                ) { paused = !paused }
                ControlButton(Icons.Filled.SkipNext, stringResource(Res.string.action_next)) {
                    paused = false
                    val shown = watch.shown
                    onRun { it.next(shown) }
                }
            }
            waiting -> NuvioLoadingIndicator()
        }
        ClipCaption(
            clip, run, sports.hideScores,
            Modifier.align(Alignment.BottomStart).windowInsetsPadding(WindowInsets.safeDrawing).padding(NuvioTokens.Space.s12),
        )
    }
}

/** The game and "3 of 24"; the headline only without Hide scores, as it often names the score. */
@Composable
private fun ClipCaption(clip: Clip, run: ClipRun, hideScores: Boolean, modifier: Modifier) {
    val position = stringResource(Res.string.clips_position, run.index + 1, run.total)
    Column(
        modifier.widthIn(max = 520.dp)
            .background(Color.Black.copy(alpha = 0.55f), MaterialTheme.shapes.small)
            .padding(horizontal = NuvioTokens.Space.s10, vertical = NuvioTokens.Space.s6),
    ) {
        Text(
            listOfNotNull(clip.gameLabel, position).joinToString(" · "),
            style = MaterialTheme.typography.labelMedium,
            color = Color.White.copy(alpha = 0.8f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!hideScores && clip.headline.isNotBlank()) {
            Text(clip.headline, style = MaterialTheme.typography.bodyMedium, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ControlButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = modifier.background(Color.Black.copy(alpha = 0.55f), CircleShape)) {
        Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(NuvioTokens.Space.s28))
    }
}

@Composable
private fun PlainMessage(text: String, button: String? = null, onClick: () -> Unit = {}) {
    Column(
        Modifier.widthIn(max = 420.dp).fillMaxWidth().padding(NuvioTokens.Space.s24),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s16),
    ) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = Color.White, textAlign = TextAlign.Center)
        if (button != null) NuvioPrimaryButton(text = button, onClick = onClick)
    }
}
