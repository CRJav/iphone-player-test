package com.nuvio.app.features.trailer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.nuvio.app.core.build.AppFeaturePolicy
import com.nuvio.app.features.details.MetaTrailer
import com.nuvio.app.features.details.youtubePlaybackUrl
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.trailer_sound_off
import nuvio.composeapp.generated.resources.trailer_sound_on
import org.jetbrains.compose.resources.stringResource

private const val SETTLE_MS = 1_000L

/**
 * One title's trailer that plays by itself. While [source] is there, show `HeroTrailerPlayerSurface` with it and hand its
 * three callbacks to [ready] and [end]; the still picture stays on top until [showing].
 */
@Stable
internal class AutoTrailer(played: MutableState<Boolean>) {
    var source by mutableStateOf<TrailerPlaybackSource?>(null)
        private set

    /** The first picture is there. */
    var showing by mutableStateOf(false)
        private set

    /** Being looked for: [source] may still come. */
    var searching by mutableStateOf(false)
        internal set

    /** Played, ended, failed or not there: nothing more comes for this title. */
    var over by played
        private set

    fun ready() {
        if (source == null) return
        // Also when the page is left halfway: it does not start again on the way back.
        over = true
        showing = true
    }

    fun end() {
        source = null
        showing = false
        over = true
    }

    internal fun start(found: TrailerPlaybackSource) {
        // Ended while it was looked for: the page did not want to wait any longer.
        if (!over) source = found
    }
}

/**
 * Finds and starts [trailer] a moment after everything allows it, and ends it as soon as something no longer does. Nothing
 * is asked of the network before that. [key]: the title; [played]: remembers that its trailer had its turn; [onScreen] is
 * read continuously, so it may read state.
 */
@Composable
internal fun rememberAutoTrailer(
    key: String,
    trailer: MetaTrailer?,
    played: MutableState<Boolean> = rememberSaveable(key) { mutableStateOf(false) },
    onScreen: () -> Boolean,
): AutoTrailer {
    val state = remember(key, played) { AutoTrailer(played) }
    if (!AutoTrailers.available) return state

    remember { AutoTrailerSettings.load() }
    val choices by AutoTrailerSettings.choices.collectAsState()
    val network by AutoTrailers.network.collectAsState()
    val playerActive by AutoTrailers.stage.playerActive.collectAsState()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val latestOnScreen by rememberUpdatedState(onScreen)

    LaunchedEffect(state, trailer?.key, trailer?.url) {
        fun mayPlay() = trailer != null && mayPlayTrailer(
            TrailerConditions(
                switchedOn = choices.enabled,
                alsoOnMobileData = choices.onMobileData,
                network = network,
                playerActive = playerActive || AutoTrailerPlatform.playerExpected(),
                vpnProtected = AutoTrailerPlatform.vpnProtected(),
                // Not merely started: a page that is being left or covered drops below this first.
                inFront = lifecycle.isAtLeast(Lifecycle.State.RESUMED),
                onScreen = latestOnScreen(),
            ),
        )
        snapshotFlow { mayPlay() }.collectLatest { may ->
            if (!may) {
                if (state.source != null) state.end()
                return@collectLatest
            }
            if (trailer == null || state.over || state.source != null) return@collectLatest
            state.searching = true
            try {
                delay(SETTLE_MS)
                // The VPN is no Compose state, so it is asked again before and after the lookup.
                if (!mayPlay()) return@collectLatest
                val found = findTrailer(trailer)
                if (found == null) state.end() else if (mayPlay()) state.start(found)
            } finally {
                state.searching = false
            }
        }
    }
    return state
}

private suspend fun findTrailer(trailer: MetaTrailer): TrailerPlaybackSource? {
    trailer.url?.takeIf { it.isNotBlank() }?.let { url ->
        return if (avPlayerMayOpen(url)) TrailerPlaybackSource(videoUrl = url) else null
    }
    if (!AppFeaturePolicy.youTubeTrailerPlaybackEnabled) return null
    return TrailerPlaybackResolver.resolveForAvPlayer(trailer.youtubePlaybackUrl())
}

/** The speaker on a trailer, 44 dp. */
@Composable
internal fun TrailerSoundButton(muted: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(Color(0xFF0A191E).copy(alpha = 0.6f))
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (muted) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
            contentDescription = stringResource(if (muted) Res.string.trailer_sound_on else Res.string.trailer_sound_off),
            tint = Color(0xFFF4F1EA),
            modifier = Modifier.size(22.dp),
        )
    }
}
