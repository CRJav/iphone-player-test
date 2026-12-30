package com.nuvio.app.features.livetv.ui.sports.clips

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalWindowInfo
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
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.features.livetv.data.VideoPlaying
import com.nuvio.app.features.livetv.sports.SportsRepository
import com.nuvio.app.features.livetv.sports.clips.BigPlays
import com.nuvio.app.features.livetv.sports.clips.BigPlaysRun
import com.nuvio.app.features.livetv.sports.clips.Clip
import com.nuvio.app.features.livetv.sports.clips.ClipEnd
import com.nuvio.app.features.livetv.sports.clips.ClipRun
import com.nuvio.app.features.player.EnterImmersivePlayerMode
import com.nuvio.app.features.player.KeepSystemBarsOverPlayer
import com.nuvio.app.features.player.PlatformPlayerSurface
import com.nuvio.app.features.player.PlayerSeam
import com.nuvio.app.features.player.rememberIsInPictureInPicture
import com.nuvio.app.isIos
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
import nuvio.composeapp.generated.resources.home_continue_watching_up_next
import nuvio.composeapp.generated.resources.trailer_enter_fullscreen
import nuvio.composeapp.generated.resources.trailer_exit_fullscreen
import org.jetbrains.compose.resources.stringResource

private const val CONTROLS_SHOWN_MS = 4_000L

/** Time for the other player to close before the page says it is still there. */
private const val OTHER_VIDEO_WAIT_MS = 1_500L

private const val VIDEO_SHAPE = 16f / 9f

/** The video fills the page: the window is wider than high, or the page's button asked for it ([sideways]). */
@Composable
internal fun bigPlaysFillsScreen(sideways: Boolean): Boolean {
    val window = LocalWindowInfo.current.containerSize
    return sideways || window.width > window.height
}

/**
 * Big plays: this week's short NFL clips one after the other in one player. Upright the video is on top with the
 * clips to come below it, sideways it fills the screen; on iPhone they go on in the small window. Public clips
 * only, so no provider's stream is used. [closeOtherPlayback] closes a player left in the small
 * window; while one is there nothing starts here, so two videos never sound together. [active]: this
 * page is the current one and no player page is still leaving. [onSideways] holds the page [sideways] however the
 * phone is held; that lock and the hidden system bars come from MainAppContent, for as long as this is the current page.
 */
@Composable
internal fun BigPlaysScreen(
    onBack: () -> Unit,
    sideways: Boolean,
    onSideways: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = true,
    closeOtherPlayback: () -> Unit = {},
) {
    var attempt by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    /** Null: nothing could be read. */
    var clips by remember { mutableStateOf<List<Clip>?>(null) }
    val big = remember { BigPlaysRun() }
    val run = big.run
    DisposableEffect(big) {
        big.open()
        onDispose { big.close() }
    }
    LaunchedEffect(attempt) {
        loading = true
        val read = BigPlays.load()
        clips = read
        big.show(read.orEmpty())
        loading = false
    }

    // Not the page's own window, which is still there for a moment on the return.
    // Nor that of a player open over this page, unless the viewer made it small: it comes back by itself.
    val player by PlayerSeam.state.collectAsStateWithLifecycle()
    val otherVideo = rememberIsInPictureInPicture() || (big.otherWindow && !player.open)
    var otherStays by remember { mutableStateOf(false) }
    LaunchedEffect(otherVideo) {
        otherStays = false
        if (otherVideo) {
            closeOtherPlayback()
            delay(OTHER_VIDEO_WAIT_MS)
            otherStays = true
        }
    }

    val full = bigPlaysFillsScreen(sideways)
    // Not under another page or player: there the bars are not this page's.
    val pageState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    if (!full && pageState.isAtLeast(Lifecycle.State.STARTED)) KeepSystemBarsOverPlayer()
    val background = if (full) Color.Black else MaterialTheme.nuvio.colors.background
    Box(modifier.fillMaxSize().background(background), contentAlignment = Alignment.Center) {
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
            else -> ClipPlayer(list, clip, big, full, sideways, onSideways)
        }
        ControlButton(
            Icons.Filled.Close,
            stringResource(Res.string.action_close),
            Modifier.align(Alignment.TopStart).windowInsetsPadding(WindowInsets.safeDrawing).padding(NuvioTokens.Space.s12),
            onClick = onBack,
        )
    }
}

@Composable
private fun ClipPlayer(
    list: List<Clip>,
    clip: Clip,
    big: BigPlaysRun,
    full: Boolean,
    sideways: Boolean,
    onSideways: (Boolean) -> Unit,
) {
    val run = big.run
    val paused = big.paused
    val sports by SportsRepository.settings.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateAsState()
    // iPhone lays its player over this page without covering it for Compose.
    val player by PlayerSeam.state.collectAsStateWithLifecycle()
    val here = LocalScreenActive.current && !(isIos && player.open)
    val inFront = here && lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    var controls by remember { mutableStateOf(true) }
    DisposableEffect(big) {
        big.playerOpened()
        onDispose { big.controller = null }
    }

    EnterImmersivePlayerMode(keepScreenAwake = inFront && !paused)
    if (inFront) {
        DisposableEffect(Unit) {
            VideoPlaying.opened(isLive = false)
            onDispose { VideoPlaying.closed(isLive = false) }
        }
    }
    // iPhone: a clip that plays goes on in the small window, which iOS opens by itself when the app leaves; without a
    // window the player pauses by itself. On the return it starts by itself, also a clip the viewer had paused.
    // Elsewhere: paused at once, not with the next drawing.
    DisposableEffect(lifecycle, big.controller, here) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> if (!isIos) big.controller?.pause()
                Lifecycle.Event.ON_STOP -> if (isIos) big.pauseWhenCovered { lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
                Lifecycle.Event.ON_RESUME -> {
                    big.returned()
                    if (here && !big.paused) big.controller?.play() else big.controller?.pause()
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(full) { controls = true }
    LaunchedEffect(controls, paused, run.load, full) {
        if (controls && !paused) {
            delay(CONTROLS_SHOWN_MS)
            controls = false
        }
    }

    val buttons: @Composable () -> Unit = {
        Row(horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s24), verticalAlignment = Alignment.CenterVertically) {
            ControlButton(Icons.Filled.SkipPrevious, stringResource(Res.string.action_previous)) { big.previous() }
            ControlButton(
                if (paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                stringResource(if (paused) Res.string.action_play else Res.string.compose_action_pause),
            ) { big.paused = !paused }
            ControlButton(Icons.Filled.SkipNext, stringResource(Res.string.action_next)) { big.next() }
        }
    }
    // One place for the player, upright and sideways: only the size of its box changes, so turning the phone never
    // makes a new player.
    Column(Modifier.fillMaxSize()) {
        Box(
            if (full) {
                Modifier.fillMaxWidth().weight(1f)
            } else {
                Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .fillMaxWidth().aspectRatio(VIDEO_SHAPE)
            },
            contentAlignment = Alignment.Center,
        ) {
            PlatformPlayerSurface(
                sourceUrl = clip.url,
                modifier = Modifier.fillMaxSize(),
                playWhenReady = (if (isIos) here else inFront) && !paused,
                onControllerReady = { big.controller = it },
                onSnapshot = { big.onSnapshot(it, counting = inFront) },
                onError = { if (it != null) big.onError() },
            )
            // Above the native video, so that a tap reaches the page.
            Box(
                Modifier.fillMaxSize().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                    controls = !controls
                },
            )
            when {
                full && controls -> buttons()
                big.waiting -> NuvioLoadingIndicator()
            }
            if (full) {
                ClipCaption(
                    clip, run, sports.hideScores,
                    Modifier.align(Alignment.BottomStart).windowInsetsPadding(WindowInsets.safeDrawing).padding(NuvioTokens.Space.s12),
                )
            }
            // A phone that is only held sideways goes back by turning it.
            if (!full || (sideways && controls)) {
                val inset = if (full) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier
                ControlButton(
                    if (full) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                    stringResource(if (full) Res.string.trailer_exit_fullscreen else Res.string.trailer_enter_fullscreen),
                    Modifier.align(Alignment.BottomEnd).then(inset).padding(if (full) NuvioTokens.Space.s12 else NuvioTokens.Space.s8),
                ) { onSideways(!full) }
            }
        }
        if (!full) {
            ClipText(
                clip, run.index, run.total, sports.hideScores,
                Modifier.fillMaxWidth().padding(horizontal = NuvioTokens.Space.s16, vertical = NuvioTokens.Space.s12),
            )
            Box(Modifier.fillMaxWidth().padding(bottom = NuvioTokens.Space.s12), contentAlignment = Alignment.Center) { buttons() }
            ComingClips(
                list, run, sports.hideScores,
                onPick = big::goTo,
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        }
    }
}

/** The clips after the one that plays; a tap plays that one. */
@Composable
private fun ComingClips(list: List<Clip>, run: ClipRun, hideScores: Boolean, onPick: (Int) -> Unit, modifier: Modifier) {
    val tokens = MaterialTheme.nuvio
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(
            start = NuvioTokens.Space.s16,
            end = NuvioTokens.Space.s16,
            bottom = nuvioSafeBottomPadding(NuvioTokens.Space.s16),
        ),
        verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
    ) {
        if (run.index + 1 >= list.size) return@LazyColumn
        item(key = "title") {
            Text(
                stringResource(Res.string.home_continue_watching_up_next),
                style = MaterialTheme.typography.titleMedium,
                color = tokens.colors.textPrimary,
            )
        }
        items((run.index + 1 until list.size).toList(), key = { it }) { index ->
            ClipText(
                list[index], index, run.total, hideScores,
                Modifier.fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .background(tokens.colors.surface)
                    .clickable { onPick(index) }
                    .padding(horizontal = NuvioTokens.Space.s14, vertical = NuvioTokens.Space.s12),
            )
        }
    }
}

/** The caption over the full-screen video. */
@Composable
private fun ClipCaption(clip: Clip, run: ClipRun, hideScores: Boolean, modifier: Modifier) {
    ClipText(
        clip, run.index, run.total, hideScores,
        modifier.widthIn(max = 520.dp)
            .background(Color.Black.copy(alpha = 0.55f), MaterialTheme.shapes.small)
            .padding(horizontal = NuvioTokens.Space.s10, vertical = NuvioTokens.Space.s6),
        color = Color.White,
        muted = Color.White.copy(alpha = 0.8f),
    )
}

/** The game and "3 of 24"; the headline only without Hide scores, as it often names the score. */
@Composable
private fun ClipText(
    clip: Clip,
    index: Int,
    total: Int,
    hideScores: Boolean,
    modifier: Modifier,
    color: Color = MaterialTheme.nuvio.colors.textPrimary,
    muted: Color = MaterialTheme.nuvio.colors.textMuted,
) {
    val position = stringResource(Res.string.clips_position, index + 1, total)
    Column(modifier) {
        Text(
            listOfNotNull(clip.gameLabel, position).joinToString(" · "),
            style = MaterialTheme.typography.labelMedium,
            color = muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!hideScores && clip.headline.isNotBlank()) {
            Text(clip.headline, style = MaterialTheme.typography.bodyMedium, color = color, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.nuvio.colors.textPrimary, textAlign = TextAlign.Center)
        if (button != null) NuvioPrimaryButton(text = button, onClick = onClick)
    }
}
