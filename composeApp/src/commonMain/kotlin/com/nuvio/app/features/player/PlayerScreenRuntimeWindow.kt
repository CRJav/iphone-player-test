package com.nuvio.app.features.player

import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.data.ProviderStreams
import com.nuvio.app.features.livetv.data.StreamProvider
import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.livetv.player.LivePlayRequest
import com.nuvio.app.features.livetv.player.LiveTvPlayback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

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

/** Whether the switched channel can be heard. [output]: mpv's audio output; "null" is its silent stand-in. */
internal fun windowHasSound(output: String, hasAudioTrack: Boolean): Boolean =
    output != "null" && (output.isNotBlank() || !hasAudioTrack)

/** The account a stream of this player is counted on; null when its link doesn't tell. */
internal fun providerPlaying(url: String): StreamProvider? =
    LiveTvPlayback.bufferChannel(url)?.let(ProviderStreams::providerOf)
        ?: StreamProvider.ofLink(url, LiveTvPreferences.playlists.value)

/** Why the window keeps its channel; null: it may change to [channel]. */
private fun PlayerScreenRuntime.windowRefusal(channel: LiveChannel): String? {
    val recording = ProviderStreams.recording().keys
    return when {
        PlayerWindow.kind.value != WindowKind.AWAY -> "no window outside the app"
        windowStopped -> "given up until the return"
        surfaceEngine == null || surfaceComposedAs == null || surfaceHold != null -> "the player is not ready"
        !isContinuousLivePlayback -> "no live channel is playing"
        seamInParty -> "in a Watch Party"
        viewerPaused || !shouldPlay -> "paused"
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
    AwayLog.add("Switch to ${channel.name}: ${PlayerWindow.describe()}")
    fun refused(why: String): WindowSwitchResult {
        AwayLog.add("Result: refused, $why")
        return WindowSwitchResult.REFUSED
    }
    windowRefusal(channel)?.let { return refused(it) }
    val onAlready = surfaceEngine?.takeIf { channel.key == activeVideoId && it.playsNow() }
    if (onAlready != null && windowHasSound(onAlready.audioOutputName(), onAlready.hasAudioTrack())) {
        AwayLog.add("Result: that channel is on already")
        return WindowSwitchResult.OK
    }
    val giveTimeBack = PlayerWindow.platform?.extraTime("Live TV window") { AwayLog.add("iOS took the extra time back") } ?: {}
    var failed = false
    try {
        val request = linkFor(channel) ?: return refused("no link for the channel")
        // The link can take a while.
        windowRefusal(channel)?.let { return refused(it) }
        val engine = surfaceEngine ?: return refused("the player is not ready")
        takeWindowChannel(channel, request, nowTitle)
        val mine = SurfaceKey(activePlaybackKey, livePlaybackGeneration)
        var done = false
        PlayerWindow.startHeartbeat(engine) { done }
        try {
            // Nothing suspends between the new state and this call: Compose can't draw one without the other.
            val load = engine.switchInWindow(request.url, activeSourceHeaders)
            val result = windowResult(engine, load, mine)
            failed = result != WindowSwitchResult.OK
            AwayLog.add("Result: $result, ${PlayerWindow.describe()}")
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
internal suspend fun PlayerScreenRuntime.stopLiveInWindow() {
    val engine = surfaceEngine
    if (PlayerWindow.kind.value != WindowKind.AWAY || engine == null || windowStopped || !isContinuousLivePlayback) return
    val giveTimeBack = PlayerWindow.platform?.extraTime("Live TV window stop") {} ?: {}
    try {
        windowStopped = true
        cancelLiveEndReconnect(resetAttempts = true)
        adaptiveBackupJob?.cancel()
        credentialRefreshJob?.cancel()
        // Another generation: the old engine's late reports count for nothing, and the return makes a new one.
        reopenLiveSource()
        val closed = engine.stopInWindow()
        providerPlaying(activeSourceUrl)?.let(ProviderStreams::left)
        AwayLog.add("Given up: stream ${if (closed) "closed" else "not seen closing"}, ${PlayerWindow.describe()}")
    } finally {
        giveTimeBack()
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
    LiveTvPlayback.handedOver(channel, request)
    takeLiveRequest(channel, request, nowTitle)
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
    if (windowStopped) return WindowSwitchResult.FAILED
    fun stillMine() = mine == SurfaceKey(activePlaybackKey, livePlaybackGeneration)
    if (load == null) {
        AwayLog.add("No picture in time")
        // Back in the app the freeze watcher looks after it; away, the return starts it afresh.
        if (stillMine() && surfaceDrawnFor != mine) reopenLiveSource()
        return WindowSwitchResult.FAILED
    }
    if (load.error != null) {
        // The engine keeps the error, and the return handles it like any other: retry, backup, message.
        return if (LiveTvPlayback.connectionLimit(load.error) == true) WindowSwitchResult.TOO_MANY else WindowSwitchResult.FAILED
    }
    delay(SOUND_SETTLE_MS)
    if (windowStopped) return WindowSwitchResult.FAILED
    // The viewer is back and chose something else, or closed the player: this channel did play.
    if (!stillMine() || surfaceEngine == null) return WindowSwitchResult.OK
    val output = engine.audioOutputName()
    AwayLog.add("Audio output: ${output.ifBlank { "none" }}")
    if (windowHasSound(output, engine.hasAudioTrack())) return WindowSwitchResult.OK
    // Only a new engine gets its sound back.
    reopenLiveSource()
    return WindowSwitchResult.FAILED
}
