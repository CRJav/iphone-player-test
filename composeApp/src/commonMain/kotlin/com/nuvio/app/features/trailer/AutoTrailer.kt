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
import androidx.compose.runtime.DisposableEffect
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
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.trailer_sound_off
import nuvio.composeapp.generated.resources.trailer_sound_on
import org.jetbrains.compose.resources.stringResource

private const val SETTLE_MS = 1_000L

/** Why nothing came before a first picture. */
internal enum class TrailerMiss {
    /** There is nothing to play, or it can't be played. */
    CERTAIN,

    /** It took too long, or an answer is missing: another time it may come. */
    UNCERTAIN,
}

/**
 * One title's trailer that plays by itself. While [source] is there, show `HeroTrailerPlayerSurface` with it and hand its
 * callbacks to [ready], [stop] when it ended, [failed] for an error and [timedOut]; the still picture stays on top until [showing].
 * [dropAddress] forgets an address that could not be played; `isCertain`: not only for want of time.
 */
@Stable
internal class AutoTrailer(
    played: MutableState<Boolean>,
    page: String,
    private val dropAddress: (address: String, isCertain: Boolean) -> Unit = { address, isCertain ->
        AutoTrailers.addresses.drop(address, isCertain)
    },
) {
    internal val watch = TrailerWatch(page)

    var source by mutableStateOf<TrailerPlaybackSource?>(null)
        private set

    /** The first picture is there. */
    var showing by mutableStateOf(false)
        private set

    /** Being looked for: [source] may still come. */
    var searching by mutableStateOf(false)
        internal set

    /** Seen, ended, failed or not there: nothing more comes for this title. One that was stopped before its picture may come. */
    var over by played
        private set

    /** Nothing came before a first picture. Null also for one that was only stopped. */
    var miss by mutableStateOf<TrailerMiss?>(null)
        private set

    fun ready() {
        if (source == null) return
        watch.shows()
        // Also when the page is left halfway: it does not start again on the way back.
        over = true
        showing = true
    }

    /** The player could not play it. Without a picture its address may be why, so that isn't used again. */
    fun failed() = notPlayed(TrailerMiss.CERTAIN)

    /** Like [failed], but the player only got no picture in time: the connection may be why. */
    fun timedOut() = notPlayed(TrailerMiss.UNCERTAIN)

    private fun notPlayed(why: TrailerMiss) {
        val address = source?.takeIf { !showing }?.videoUrl
        endWithout(why)
        address?.let { dropAddress(it, why == TrailerMiss.CERTAIN) }
    }

    /** It took too long: the page goes on without it. That says nothing against its address. */
    fun giveUp() = endWithout(TrailerMiss.UNCERTAIN)

    internal fun foundNothing(isCertain: Boolean) =
        endWithout(if (isCertain) TrailerMiss.CERTAIN else TrailerMiss.UNCERTAIN)

    private fun endWithout(why: TrailerMiss) {
        if (source != null && !showing) watch.gaveNoPicture()
        close()
        if (!over) miss = why
        over = true
    }

    /**
     * It ended, or something no longer allows it: another trailer, a player, the page. Before its first picture it has not
     * had its turn: [start] works again.
     */
    internal fun stop() {
        watch.left()
        if (showing) over = true
        close()
    }

    private fun close() {
        source = null
        showing = false
    }

    internal fun start(found: TrailerPlaybackSource) {
        // Given up while it was looked for: the page did not want to wait any longer.
        if (!over) source = found
    }
}

/**
 * What [mayPlayTrailer] says now; [onScreen] is the page's own part of it. The answer reads state, but the VPN is no
 * Compose state, so it is to be asked again before and after everything that takes a while. A switch of the user's profile,
 * which may switch the VPN on, is state.
 */
@Composable
internal fun rememberMayPlayTrailer(onScreen: () -> Boolean): () -> Boolean {
    remember { AutoTrailerSettings.load() }
    val choices by AutoTrailerSettings.choices.collectAsState()
    val network by AutoTrailers.network.collectAsState()
    val playerActive by AutoTrailers.stage.playerActive.collectAsState()
    val profiles by ProfileRepository.state.collectAsState()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val latestOnScreen by rememberUpdatedState(onScreen)
    return {
        mayPlayTrailer(
            TrailerConditions(
                switchedOn = choices.enabled,
                alsoOnMobileData = choices.onMobileData,
                network = network,
                playerActive = playerActive || AutoTrailerPlatform.playerExpected(),
                // The profile is read only so that a switch asks everything again: each may have its own VPN.
                vpnProtected = profiles.activeProfile.let { AutoTrailerPlatform.vpnProtected() },
                // Not merely started: a page that is being left or covered drops below this first.
                inFront = lifecycle.isAtLeast(Lifecycle.State.RESUMED),
                onScreen = latestOnScreen(),
            ),
        )
    }
}

/**
 * Finds and starts what [request] offers a moment after everything allows it, and ends it as soon as something no longer does. Nothing
 * is asked of the network before that. [key]: the title; [page]: its name in the report; [played]: remembers that its
 * trailer had its turn; [stillMs]: the moment, counted from when everything else allowed it, or null for [SETTLE_MS] from
 * when the trailer is known too; [onScreen] is read continuously, so it may read state.
 */
@Composable
internal fun rememberAutoTrailer(
    key: String,
    page: String,
    request: TrailerRequest?,
    played: MutableState<Boolean> = rememberSaveable(key) { mutableStateOf(false) },
    stillMs: Long? = null,
    onScreen: () -> Boolean,
): AutoTrailer {
    val state = remember(key, played) { AutoTrailer(played, page) }
    if (!AutoTrailers.available) return state

    val mayPlay by rememberUpdatedState(rememberMayPlayTrailer(onScreen))

    val latestRequest by rememberUpdatedState(request)
    val best = request?.trailers?.firstOrNull()
    val hasSomething = best != null || request?.title != null

    LaunchedEffect(state, best?.key, best?.url, hasSomething) {
        snapshotFlow { mayPlay() }.collectLatest { may ->
            state.watch.stands(may)
            if (!may) {
                if (state.source != null) state.stop()
                return@collectLatest
            }
            if (!hasSomething || state.over || state.source != null) return@collectLatest
            state.watch.known()
            state.searching = true
            try {
                delay(if (stillMs == null) SETTLE_MS else stillMs - state.watch.stillMs)
                if (!mayPlay()) return@collectLatest
                state.watch.asks()
                val found = AutoTrailers.finder.find(latestRequest?.trailers.orEmpty(), mayGoOn = { mayPlay() }) {
                    snapshotFlow { latestRequest }.first { it?.isLoading != true }?.title
                }
                if (!mayPlay()) return@collectLatest
                state.watch.answered(found)
                if (found.source == null) state.foundNothing(found.isCertain) else state.start(found.source)
            } finally {
                state.searching = false
            }
        }
    }
    DisposableEffect(state) { onDispose { state.watch.left() } }
    return state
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
