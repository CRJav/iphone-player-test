package com.nuvio.app.features.player

import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.data.ProviderStreams
import com.nuvio.app.features.livetv.data.StreamProvider
import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.livetv.model.LiveTvClock
import com.nuvio.app.features.livetv.player.LivePlayRequest
import com.nuvio.app.features.livetv.player.LiveTvPlayback
import com.nuvio.app.features.livetv.sports.cards.ScoreCards
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.sports_cards_notice_warn
import org.jetbrains.compose.resources.getString

/** How long a portal or an add-on may take to give the new channel's link; what plays goes on meanwhile. */
private const val LINK_WAIT_MS = 8_000L

/** mpv opens its audio output with the first sound; a moment later its name is certain. */
private const val SOUND_SETTLE_MS = 500L

/** What one video surface was composed for: another one means another engine. */
internal data class SurfaceKey(val playback: PlaybackKey, val generation: Int)

/** After a switch in the window: the surface made for [composedAs] now plays [plays], with the same engine. */
internal class WindowSurface(val composedAs: SurfaceKey, val plays: SurfaceKey)

/** The key the surface for [plays] is composed with: the old one while its engine already plays it. */
internal fun surfaceKeyFor(plays: SurfaceKey, window: WindowSurface?): SurfaceKey =
    window?.takeIf { it.plays == plays }?.composedAs ?: plays

/** What played before the switches in the window. A channel that doesn't play never takes the place of the last one that did. */
internal class LastPlayed<C : Any> {
    private var kept: C? = null

    /** A switch leaves [current]. */
    fun leaving(current: C) {
        if (kept == null) kept = current
    }

    /** The channel now on plays, or the viewer looks after it. */
    fun forget() {
        kept = null
    }

    fun take(): C? = kept.also { kept = null }
}

/** One channel as the player had it. */
internal class WindowPlayed(
    val channel: LiveChannel,
    val request: LivePlayRequest,
    val nowTitle: String?,
    val nowPlaying: Pair<String, PlayerNowPlayingInfo>?,
)

/** Whether the switched channel can be heard. [output]: mpv's audio output; "null" is its silent stand-in. */
internal fun windowHasSound(output: String, hasAudioTrack: Boolean): Boolean =
    output != "null" && (output.isNotBlank() || !hasAudioTrack)

/** For the log: the first picture, or none, and the sound. Never the engine's own words, which can hold an address. */
internal fun windowSwitchSeen(load: WindowLoad?, waitedMs: Long, output: String): String {
    val time = "${waitedMs / 1_000}.${waitedMs % 1_000 / 100} s"
    return when {
        load == null -> "no picture in $time"
        load.error != null -> "no picture (the channel gave an error after $time)"
        else -> "picture after $time, audio output ${output.ifBlank { "none" }}"
    }
}

/** The account a stream of this player is counted on; null when its link doesn't tell. */
internal fun providerPlaying(url: String): StreamProvider? =
    LiveTvPlayback.bufferChannel(url)?.let(ProviderStreams::providerOf)
        ?: StreamProvider.ofLink(url, LiveTvPreferences.playlists.value)

/** Why the window keeps its channel; null: it may change to [channel]. */
private fun PlayerScreenRuntime.windowRefusal(channel: LiveChannel): String? {
    val recording = ProviderStreams.recording().keys
    return when {
        PlayerWindow.kind.value != WindowKind.AWAY -> "no window outside the app"
        windowStopped != null -> "given up until the return"
        surfaceEngine == null || surfaceComposedAs == null || surfaceHold != null -> "the player is not ready"
        !isContinuousLivePlayback -> "no live channel is playing"
        seamInParty -> "in a Watch Party"
        // Not [PlayerScreenRuntime.shouldPlay]: a live stream that ended clears it too, and then another channel is the cure.
        viewerPaused -> "paused"
        PlayerWindow.platform?.inCall == true -> "a call"
        ProviderStreams.providerOf(channel) in recording || providerPlaying(activeSourceUrl)?.let { it in recording } == true ->
            "a recording is running there"
        else -> null
    }
}

/**
 * Another channel on the running engine while nothing is drawn: this player's state changes at once, the engine is
 * called directly, and the surface keeps its engine when Compose draws again ([surfaceKeyFor]). Main thread only.
 */
internal suspend fun PlayerScreenRuntime.switchLiveChannelInWindow(channel: LiveChannel, nowTitle: String?): WindowSwitchResult {
    val startedAt = LiveTvClock.nowMs()
    // Read before the switch: afterwards the player's link is the new channel's.
    val from = LiveTvPlayback.continuousChannel(activeSourceUrl)?.name ?: "no live channel"
    AwayLog.add("Switch from $from to ${channel.name}: ${PlayerWindow.describe()}")
    fun refused(why: String): WindowSwitchResult {
        AwayLog.add("Result: refused ($why), still on $from, ${PlayerWindow.describe()}")
        return WindowSwitchResult.REFUSED
    }
    windowRefusal(channel)?.let { return refused(it) }
    val onAlready = surfaceEngine?.takeIf { channel.key == activeVideoId && it.playsNow() }
    if (onAlready != null && windowHasSound(onAlready.audioOutputName(), onAlready.hasAudioTrack())) {
        AwayLog.add("Result: ${channel.name} is on already, ${PlayerWindow.describe()}")
        return WindowSwitchResult.OK
    }
    val played = surfaceEngine?.playsNow() == true
    val giveTimeBack = PlayerWindow.platform?.extraTime("Live TV window") { AwayLog.add("iOS took the extra time back") } ?: {}
    var failed = false
    try {
        val request = linkFor(channel) ?: return refused("no link for the channel")
        // The link can take a while.
        windowRefusal(channel)?.let { return refused(it) }
        val engine = surfaceEngine ?: return refused("the player is not ready")
        // The provider was asked while our own stream still played; without it another device may have the place now.
        if (played && !engine.playsNow()) return refused("the stream was lost")
        takeWindowChannel(channel, request, nowTitle)
        val mine = SurfaceKey(activePlaybackKey, livePlaybackGeneration)
        var done = false
        PlayerWindow.startHeartbeat(engine) { done }
        try {
            // Nothing suspends between the new state and this call: Compose can't draw one without the other.
            val load = engine.switchInWindow(request.url, activeSourceHeaders)
            val waitedMs = LiveTvClock.nowMs() - startedAt
            val result = windowResult(engine, load, mine)
            failed = result != WindowSwitchResult.OK
            if (!failed || PlayerWindow.awaySinceMs == null) lastPlayed.forget()
            // Not a channel that never played, nor one the viewer has left again meanwhile.
            if (!failed && mine == SurfaceKey(activePlaybackKey, livePlaybackGeneration)) LiveTvPlayback.noteWatched(channel)
            val seen = windowSwitchSeen(load, waitedMs, engine.audioOutputName())
            AwayLog.add("Result: $result, from $from to ${channel.name}, $seen, ${PlayerWindow.describe()}")
            return result
        } finally {
            done = true
        }
    } finally {
        // Nothing plays any more, so iOS may stop the app at once, a load still pending: the caller tries another or stops.
        if (failed) PlayerWindow.giveBackLater(giveTimeBack) else giveTimeBack()
    }
}

/** See [PlayerWindow.stop]. A switch still waiting for its picture ends as failed. */
internal suspend fun PlayerScreenRuntime.stopLiveInWindow(why: WindowStopReason, closeWindow: Boolean) {
    val engine = surfaceEngine
    if (PlayerWindow.kind.value != WindowKind.AWAY || engine == null || windowStopped != null || !isContinuousLivePlayback) return
    val giveTimeBack = PlayerWindow.platform?.extraTime("Live TV window stop") {} ?: {}
    try {
        windowStopped = why
        cancelLiveEndReconnect(resetAttempts = true)
        adaptiveBackupJob?.cancel()
        credentialRefreshJob?.cancel()
        val provider = providerPlaying(activeSourceUrl)
        // Another generation: the old engine's late reports count for nothing, and Play makes a new one.
        reopenLiveSource()
        lastPlayed.take()?.let {
            LiveTvPlayback.handedOver(it.channel, it.request)
            takeLiveRequest(it.channel, it.request, it.nowTitle)
            windowNowPlaying = it.nowPlaying
        }
        // Standing still, not loading: no spinner, and the screen may go dark.
        playbackSnapshot = PlayerPlaybackSnapshot(isLoading = false)
        shouldPlay = true
        controlsVisible = true
        // Its provider is told below.
        leftInWindowUrl = drawnSourceUrl
        (engine as? PlayerEngineController)?.updateNowPlayingMetadata(buildNowPlayingInfo())
        PlayerSeam.switchedInWindow(this)
        val closed = engine.stopInWindow()
        provider?.let(ProviderStreams::left)
        if (closeWindow) engine.closeWindow()
        AwayLog.add("Given up: stream ${if (closed) "closed" else "not seen closing"}, ${PlayerWindow.describe()}")
    } finally {
        giveTimeBack()
    }
}

/**
 * Play on the stopped player: its channel again, with the warning of a pressed Watch when the provider's streams are in
 * use. The question comes before the stream, which would count as our own.
 */
internal fun PlayerScreenRuntime.playAfterWindowStop() {
    fun choosing() = surfaceHold != null || credentialRefreshJob?.isActive == true
    if (windowPlayJob?.isActive == true || choosing()) return
    val channel = LiveTvPlayback.continuousChannel(activeSourceUrl) ?: return
    val changes = PlayerSeam.viewerChanges
    windowPlayJob = scope.launch {
        val warning = ScoreCards.watchWarning(channel.key)
        // Another channel was chosen meanwhile.
        if (windowStopped == null || PlayerSeam.viewerChanges != changes || choosing()) return@launch
        shouldPlay = true
        switchLiveChannel(channel, activePauseDescription)
        if (warning != null) NuvioToastController.show(getString(Res.string.sports_cards_notice_warn))
    }
}

private suspend fun linkFor(channel: LiveChannel): LivePlayRequest? = try {
    withTimeoutOrNull(LINK_WAIT_MS) { LiveTvPlayback.requestFor(channel, refreshAddon = LiveTvPlayback.currentKey == channel.key) }
} catch (_: CancellationException) {
    // A time limit inside the request looks like a cancellation too.
    currentCoroutineContext().ensureActive()
    null
} catch (_: Exception) {
    // Its message can hold the address.
    null
}

/** From here on the new channel is this player's: name, recent channel, Now Playing and seam state. */
private fun PlayerScreenRuntime.takeWindowChannel(channel: LiveChannel, request: LivePlayRequest, nowTitle: String?) {
    // Whatever was about to reopen or replace the old stream.
    cancelLiveEndReconnect(resetAttempts = true)
    adaptiveBackupJob?.cancel()
    credentialRefreshJob?.cancel()
    providerPlaying(activeSourceUrl)?.let(ProviderStreams::left)
    if (activeSourceUrl == drawnSourceUrl) leftInWindowUrl = drawnSourceUrl
    // Before [LiveTvPlayback.handedOver], which forgets the channel of the old link.
    LiveTvPlayback.continuousChannel(activeSourceUrl)?.let {
        val old = LivePlayRequest(activeSourceUrl, activeSourceHeaders, activeStreamType, activeStalkerMediaPolicy)
        lastPlayed.leaving(WindowPlayed(it, old, activePauseDescription, windowNowPlaying))
    }
    LiveTvPlayback.handedOver(channel, request)
    takeLiveRequest(channel, request, nowTitle)
    // The end of the old stream cleared it, and Compose would pause the new one by it. Never after the viewer's own pause: that
    // is refused before this.
    shouldPlay = true
    pauseWhenStarted = false
    // Going back to the first channel later must not look like the surface that is already there.
    livePlaybackGeneration++
    windowSurface = surfaceComposedAs?.let { WindowSurface(it, SurfaceKey(activePlaybackKey, livePlaybackGeneration)) }
    if (activeSourceUrl == drawnSourceUrl) leftInWindowUrl = null
    // A failed switch before this one, or a reload that was never drawn, let go of it.
    playerController = surfaceEngine as? PlayerEngineController
    playerControllerSourceUrl = activeSourceUrl
    initialLoadCompleted = false
    playbackSnapshot = PlayerPlaybackSnapshot()
    playbackSnapshotKey = null
    val info = PlayerNowPlayingInfo(title = channel.name, subtitle = nowTitle, artworkUrl = channel.logo?.takeIf { it.isNotBlank() })
    windowNowPlaying = channel.key to info
    playerController?.updateNowPlayingMetadata(info)
    PlayerSeam.switchedInWindow(this)
}

private suspend fun PlayerScreenRuntime.windowResult(
    engine: PlayerWindowEngine,
    load: WindowLoad?,
    mine: SurfaceKey,
): WindowSwitchResult {
    if (windowStopped != null) return WindowSwitchResult.FAILED
    fun stillMine() = mine == SurfaceKey(activePlaybackKey, livePlaybackGeneration)
    if (load == null) {
        // Back in the app the freeze watcher looks after it; away, the return starts it afresh.
        if (stillMine() && surfaceDrawnFor != mine) reopenLiveSource()
        return WindowSwitchResult.FAILED
    }
    if (load.error != null) {
        // The engine keeps the error, and the return handles it like any other: retry, backup, message.
        return if (LiveTvPlayback.connectionLimit(load.error) == true) WindowSwitchResult.TOO_MANY else WindowSwitchResult.FAILED
    }
    delay(SOUND_SETTLE_MS)
    if (windowStopped != null) return WindowSwitchResult.FAILED
    // The viewer is back and chose something else, or closed the player: this channel did play.
    if (!stillMine() || surfaceEngine == null) return WindowSwitchResult.OK
    val output = engine.audioOutputName()
    if (windowHasSound(output, engine.hasAudioTrack())) return WindowSwitchResult.OK
    // Only a new engine gets its sound back.
    reopenLiveSource()
    return WindowSwitchResult.FAILED
}
