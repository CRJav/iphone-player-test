package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.interop.UIKitViewController
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import co.touchlab.kermit.Logger
import com.nuvio.app.features.autosync.AutoSyncMpvCoordinator
import com.nuvio.app.features.autosync.AutoSyncMpvEngineController
import com.nuvio.app.features.audiosync.AudioSyncNativeRegistry
import com.nuvio.app.features.audiosync.createIosAudioSyncFallback
import com.nuvio.app.features.autosync.IosAutoSyncMpvPlatform
import com.nuvio.app.features.settings.IosPlaybackRoute
import com.nuvio.app.features.settings.currentIosPlaybackRoute
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_play
import nuvio.composeapp.generated.resources.player_error_mpv_unavailable
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

private const val TAG = "NuvioiOSPlayer"

/** How long a channel opened in the window may take to show its first picture. */
private const val WINDOW_GAP_MS = 15_000L
private const val WINDOW_STOP_MS = 3_000L

/** mpv's own number for the file it has; every load gives a new one. */
private const val FILE_ID = "playlist/0/id"

private class IosWindowLoad(val url: String, val route: IosPlaybackRoute)

/** What [PlayerWindow] opened on an engine while Compose drew nothing. */
private class IosWindowLoads {
    var loaded: IosWindowLoad? = null
    /** Restarts the load effect after the return, also when the address is the one it knew. */
    var count by mutableStateOf(0)
    var tellErrorAgain = false
}

@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun PlatformPlayerSurface(
    sourceUrl: String,
    sourceAudioUrl: String?,
    sourceHeaders: Map<String, String>,
    sourceResponseHeaders: Map<String, String>,
    stalkerMediaPolicy: com.nuvio.app.features.livetv.stalker.StalkerMediaPolicy?,
    clearKeys: String?,
    externalSubtitles: List<com.nuvio.app.features.streams.StreamSubtitle>,
    streamType: String?,
    continuousLive: Boolean,
    movieOrEpisode: Boolean,
    correctIptvPixelAspect: Boolean,
    useYoutubeChunkedPlayback: Boolean,
    modifier: Modifier,
    playWhenReady: Boolean,
    initialPositionMs: Long?,
    initialProgressFraction: Float?,
    initialPositionRequestKey: String?,
    resizeMode: PlayerResizeMode,
    playbackEngine: AndroidPlaybackEngine?,
    useNativeController: Boolean,
    onInitialPositionHandled: (key: String, handled: Boolean) -> Unit,
    onControllerReady: (PlayerEngineController) -> Unit,
    onSnapshot: (PlayerPlaybackSnapshot) -> Unit,
    onError: (String?) -> Unit,
) {
    sanitizePlaybackResponseHeaders(sourceResponseHeaders)
    val latestOnControllerReady = rememberUpdatedState(onControllerReady)
    val latestOnSnapshot = rememberUpdatedState(onSnapshot)
    val latestOnError = rememberUpdatedState(onError)
    val density = LocalDensity.current
    PlayerSettingsRepository.ensureLoaded()
    val playerSettings by PlayerSettingsRepository.uiState.collectAsStateWithLifecycle()
    val latestPlayerSettings = rememberUpdatedState(playerSettings)
    var playbackRoute by remember { mutableStateOf(currentIosPlaybackRoute()) }
    var subtitleStyle by remember { mutableStateOf(SubtitleStyleState.DEFAULT) }

    val bridge = remember {
        NuvioPlayerBridgeFactory.create()
    }

    if (bridge == null) {
        LaunchedEffect(Unit) {
            latestOnError.value(getString(Res.string.player_error_mpv_unavailable))
        }
        return
    }

    // The bridge keeps its text handler over a new address, so the text belongs to the bridge; every load clears it.
    var subtitleText by remember(bridge) { mutableStateOf("") }

    LaunchedEffect(bridge) {
        while (isActive) {
            val current = currentIosPlaybackRoute()
            if (playbackRoute != current) playbackRoute = current
            delay(1_000)
        }
    }

    val windowLoads = remember(bridge) { IosWindowLoads() }
    val place = remember(bridge) { PlayerReloadPlace() }
    // Restarts the load effect for the load that a film at its end was spared.
    var owedLoads by remember(bridge) { mutableStateOf(0) }
    val controller = remember(bridge) {
        object : PlayerEngineController, PlayerSystemControlSource, PlayerWindowEngine {
            override suspend fun switchInWindow(url: String, headers: Map<String, String>, logEvents: Boolean): WindowLoad? {
                val route = currentIosPlaybackRoute()
                windowLoads.loaded = IosWindowLoad(url, route)
                windowLoads.count++
                subtitleText = ""
                val finished = CompletableDeferred<WindowLoad>()
                bridge.setPlaybackProxy(route.proxyUrl, route.protectionRequired)
                bridge.switchInWindow(
                    videoUrl = url,
                    headersJson = encodePlaybackHeadersForBridge(headers),
                    listener = object : WindowSwitchListener {
                        override fun onEvent(text: String) {
                            if (logEvents) AwayLog.add(text)
                        }

                        override fun onFinished(error: String?) {
                            finished.complete(WindowLoad(error))
                        }
                    },
                )
                return try {
                    withTimeoutOrNull(WINDOW_GAP_MS) { finished.await() }
                } finally {
                    bridge.endWindowGap()
                }
            }

            override fun stateNow(): WindowEngineState {
                val loading = bridge.getIsLoading() // reads the state afresh
                val ended = bridge.getIsEnded()
                return WindowEngineState(
                    snapshot = PlayerPlaybackSnapshot(
                        isLoading = loading,
                        isOpening = bridge.getIsOpening(),
                        isPlaying = bridge.getIsPlaying(),
                        isEnded = ended,
                        durationMs = bridge.getDurationMs(),
                        positionMs = bridge.getPositionMs(),
                    ),
                    // mpv pauses by itself at the end of a file (keep-open).
                    paused = !ended && bridge.getProperty("pause") == "yes",
                    failed = bridge.getErrorMessage().isNotBlank(),
                )
            }

            override suspend fun stopInWindow(): Boolean {
                bridge.stopInWindow()
                // mpv forgets the path only after it has closed the stream.
                return withTimeoutOrNull(WINDOW_STOP_MS) {
                    while (bridge.getProperty("path").isNotEmpty()) delay(100)
                    true
                } ?: false
            }

            override fun closeWindow() = bridge.closeWindow()

            override fun playsNow(): Boolean {
                bridge.getIsLoading() // reads the state afresh
                return bridge.getIsPlaying() && !bridge.isStreamOver()
            }

            override fun audioOutputName(): String = bridge.getProperty("current-ao")

            override fun hasAudioTrack(): Boolean = bridge.getAudioTrackCount() > 0

            override fun windowStatus(): String {
                val loading = bridge.getIsLoading()
                val state = when {
                    bridge.getIsPlaying() -> "playing"
                    loading -> "loading"
                    else -> "not playing"
                }
                return "$state at ${bridge.getPositionMs() / 1_000} s, sound ${audioOutputName().ifBlank { "none" }}"
            }

            override val supportsManualPictureInPicture: Boolean
                get() = bridge.supportsManualPictureInPicture()

            override fun startManualPictureInPicture(): Boolean = bridge.startManualPictureInPicture()

            override fun restoreManualPictureInPicture() = bridge.restoreManualPictureInPicture()

            override val keepsPlaybackInBackground: Boolean
                get() = bridge.getKeepsPlaybackInBackground()

            override fun setSystemControlHandler(handler: PlayerSystemControlHandler?) {
                // What the handler leaves to the engine doesn't come through seekTo below. The answer stays the handler's.
                bridge.setSystemControlHandler(
                    handler?.let {
                        object : PlayerSystemControlHandler by it {
                            override fun handleSeekTo(positionMs: Long): Boolean {
                                val handled = it.handleSeekTo(positionMs)
                                if (!handled && place.seeksTo(positionMs)) owedLoads++
                                return handled
                            }

                            override fun handleSeekBy(offsetMs: Long): Boolean {
                                val handled = it.handleSeekBy(offsetMs)
                                if (!handled && place.seeksBy(offsetMs)) owedLoads++
                                return handled
                            }
                        }
                    },
                )
            }

            override fun play() {
                bridge.play()
            }

            override fun pause() {
                bridge.pause()
            }

            override fun stayPausedOnReturn() {
                bridge.stayPausedOnReturn()
            }

            override fun keepViewerPause(keep: Boolean) {
                bridge.keepViewerPause(keep)
            }

            override fun keepPlaceOnReload(keep: Boolean) {
                place.keep(keep)
            }

            override fun seekTo(positionMs: Long) {
                if (place.seeksTo(positionMs)) owedLoads++
                bridge.seekTo(positionMs)
            }

            override fun seekBy(offsetMs: Long) {
                if (place.seeksBy(offsetMs)) owedLoads++
                bridge.seekBy(offsetMs)
            }

            override fun retry() {
                bridge.retry()
            }

            override fun updateNowPlayingMetadata(info: PlayerNowPlayingInfo) {
                runCatching {
                    bridge.updateNowPlayingMetadata(
                        title = info.title,
                        subtitle = info.subtitle,
                        artworkUrl = info.artworkUrl,
                    )
                }.onFailure { error ->
                    Logger.w(TAG, error) { "Failed to update iOS Now Playing metadata" }
                }
            }

            override fun clearNowPlayingInfo() {
                runCatching {
                    bridge.clearNowPlayingInfo()
                }.onFailure { error ->
                    Logger.w(TAG, error) { "Failed to clear iOS Now Playing metadata" }
                }
            }

            override fun configureIosVideoOutput(settings: PlayerSettingsUiState) {
                bridge.applyIosVideoOutputSettings(settings)
            }

            override fun setPlaybackSpeed(speed: Float) {
                bridge.setPlaybackSpeed(speed)
            }

            override fun setOutputVolumeMultiplier(multiplier: Float) {
                bridge.setOutputVolumeMultiplier(multiplier.coerceIn(0f, 2f))
            }

            override fun configureMusicAudioEffects(skipSilence: Boolean, equalizerPreset: String) {
                bridge.configureMusicAudioEffects(skipSilence, equalizerPreset)
            }

            override fun setMusicFadeVolume(multiplier: Float) {
                bridge.setMusicFadeVolume(multiplier.coerceIn(0f, 1f))
            }

            override fun setMuted(muted: Boolean) {
                bridge.setMuted(muted)
            }

            override fun getAudioTracks(): List<AudioTrack> {
                val count = bridge.getAudioTrackCount()
                return (0 until count).map { i ->
                    AudioTrack(
                        index = bridge.getAudioTrackIndex(i),
                        id = bridge.getAudioTrackId(i),
                        label = bridge.getAudioTrackLabel(i),
                        language = bridge.getAudioTrackLang(i),
                        isSelected = bridge.isAudioTrackSelected(i),
                    )
                }
            }

            override fun getSubtitleTracks(): List<SubtitleTrack> {
                val count = bridge.getSubtitleTrackCount()
                val tracks = (0 until count).map { i ->
                    val trackId = bridge.getSubtitleTrackId(i)
                    val trackLabel = bridge.getSubtitleTrackLabel(i)
                    val trackLanguage = bridge.getSubtitleTrackLang(i)
                    SubtitleTrack(
                        index = bridge.getSubtitleTrackIndex(i),
                        id = trackId,
                        label = trackLabel,
                        language = trackLanguage,
                        isSelected = bridge.isSubtitleTrackSelected(i),
                        isForced = inferForcedSubtitleTrack(
                            label = trackLabel,
                            language = trackLanguage,
                            trackId = trackId,
                        ),
                        formatBadge = subtitleFormatBadgeForCodec(bridge.getSubtitleTrackCodec(i)),
                    )
                }
                Logger.d(TAG) { "getSubtitleTracks: found ${tracks.size} tracks" }
                return tracks
            }

            override fun selectAudioTrack(index: Int) {
                // Convert from logical track index to mpv track id
                val count = bridge.getAudioTrackCount()
                if (count <= 0) return

                val trackId = (0 until count)
                    .firstNotNullOfOrNull { at ->
                        if (bridge.getAudioTrackIndex(at) == index) {
                            bridge.getAudioTrackId(at).toIntOrNull()
                        } else {
                            null
                        }
                    }
                    ?: if (index in 0 until count) {
                        bridge.getAudioTrackId(index).toIntOrNull() ?: (index + 1)
                    } else {
                        null
                    }

                if (trackId != null) {
                    bridge.selectAudioTrack(trackId)
                }
            }

            override fun applyAudioLanguagePreferences(languages: List<String>) {
                bridge.applyAudioLanguagePreferences(languages)
            }

            override suspend fun getMediaInfo(): PlayerMediaInfo =
                mpvMediaInfo { name -> bridge.getProperty(name).ifBlank { null } }

            override suspend fun getChapters(): List<PlayerChapter> =
                mpvChapters { name -> bridge.getProperty(name).ifBlank { null } }

            override fun selectSubtitleTrack(index: Int) {
                if (index < 0) {
                    bridge.selectSubtitleTrack(-1) // disable
                } else {
                    val count = bridge.getSubtitleTrackCount()
                    if (count <= 0) return

                    val trackId = (0 until count)
                        .firstNotNullOfOrNull { at ->
                            if (bridge.getSubtitleTrackIndex(at) == index) {
                                bridge.getSubtitleTrackId(at).toIntOrNull()
                            } else {
                                null
                            }
                        }
                        ?: if (index in 0 until count) {
                            bridge.getSubtitleTrackId(index).toIntOrNull() ?: (index + 1)
                        } else {
                            null
                        }

                    if (trackId != null) {
                        bridge.selectSubtitleTrack(trackId)
                    }
                }
            }

            override fun setSubtitleUri(url: String) {
                Logger.d(TAG) { "setSubtitleUri: $url" }
                bridge.setSubtitleUrl(url)
            }

            override fun clearExternalSubtitle() {
                bridge.clearExternalSubtitle()
            }

            override fun clearExternalSubtitleAndSelect(trackIndex: Int) {
                val trackId = if (trackIndex < 0) {
                    -1
                } else {
                    val count = bridge.getSubtitleTrackCount()
                    if (count <= 0) {
                        trackIndex + 1
                    } else {
                        (0 until count)
                            .firstNotNullOfOrNull { at ->
                                if (bridge.getSubtitleTrackIndex(at) == trackIndex) {
                                    bridge.getSubtitleTrackId(at).toIntOrNull()
                                } else {
                                    null
                                }
                            }
                            ?: if (trackIndex in 0 until count) {
                                bridge.getSubtitleTrackId(trackIndex).toIntOrNull() ?: (trackIndex + 1)
                            } else {
                                trackIndex + 1
                            }
                    }
                }
                bridge.clearExternalSubtitleAndSelect(trackId)
            }

            override fun setSubtitleDelayMs(delayMs: Int) {
                bridge.setSubtitleDelayMs(delayMs.coerceIn(SUBTITLE_DELAY_MIN_MS, SUBTITLE_DELAY_MAX_MS))
            }

            override val supportsAssStyleCustomization = true

            override val rendersAssNatively = true

            override fun applySubtitleStyle(style: SubtitleStyleState) {
                subtitleStyle = style
                bridge.applySubtitleStyle(
                    textColor = style.textColor.toMpvColorString(),
                    backgroundColor = style.backgroundColor.toMpvColorString(),
                    outlineColor = style.outlineColor.toMpvColorString(),
                    outlineSize = if (style.outlineEnabled) style.outlineWidth.toFloat() else 0f,
                    bold = style.bold,
                    fontSize = style.toMpvSubtitleFontSize(),
                    subPos = style.toMpvSubtitlePosition(),
                    stripSdh = style.stripSdh,
                    styledOverlay = style.usesStyledOverlay,
                    customizeAss = style.appearance.customizeAss,
                    assScale = style.assScale,
                )
            }
        }
    }

    // AutoSync: the original subtitle shows right away and a confident result replaces it.
    val coroutineScope = rememberCoroutineScope()
    val latestExternalSubtitles = rememberUpdatedState(externalSubtitles)
    val sanitizedSourceHeaders = remember(sourceHeaders) { sanitizePlaybackHeaders(sourceHeaders) }
    val autoSyncCoordinator = remember(sourceUrl, sanitizedSourceHeaders, coroutineScope) {
        val subtitleHeaders: (String) -> Map<String, String> = { subtitleUrl ->
            latestExternalSubtitles.value
                .firstOrNull { it.url == subtitleUrl }
                ?.headers
                .orEmpty()
        }
        AutoSyncMpvCoordinator(
            scope = coroutineScope,
            sourceUrl = sourceUrl,
            sourceHeaders = sanitizedSourceHeaders,
            getSubtitleHeaders = subtitleHeaders,
            getPreferredLanguage = { latestPlayerSettings.value.preferredSubtitleLanguage },
            platform = IosAutoSyncMpvPlatform,
            audioFallbackFactory = {
                createIosAudioSyncFallback(
                    scope = coroutineScope,
                    bridge = bridge,
                    sourceUrl = sourceUrl,
                    sourceHeaders = sanitizedSourceHeaders,
                    getSubtitleHeaders = subtitleHeaders,
                )
            },
            canUseAudioFallback = { AudioSyncNativeRegistry.bridge != null },
        )
    }
    DisposableEffect(autoSyncCoordinator) {
        onDispose { autoSyncCoordinator.dispose() }
    }
    val autoSyncController = remember(controller, autoSyncCoordinator) {
        object :
            AutoSyncMpvEngineController(controller, autoSyncCoordinator, bridge::replaceExternalSubtitle),
            PlayerSystemControlSource by controller,
            PlayerWindowEngine by controller {}
    }

    LaunchedEffect(autoSyncController, sourceUrl, sourceAudioUrl, sourceHeaders, sourceResponseHeaders) {
        latestOnControllerReady.value(autoSyncController)
    }

    // Load file and set initial state
    LaunchedEffect(bridge, sourceUrl, sourceAudioUrl, sourceHeaders, clearKeys, externalSubtitles, playbackRoute, windowLoads.count, owedLoads) {
        val inWindow = windowLoads.loaded
        windowLoads.loaded = null
        if (inWindow != null && inWindow.url == sourceUrl && inWindow.route == playbackRoute) {
            // Back from the window: the engine has this stream already. An error since then was told to nobody.
            windowLoads.tellErrorAgain = true
            return@LaunchedEffect
        }
        bridge.setPlaybackProxy(playbackRoute.proxyUrl, playbackRoute.protectionRequired)
        // An error from a load before this one is not told either then: the film has ended (place.error).
        if (!place.loads("$sourceUrl\n${sourceAudioUrl.orEmpty()}", bridge.getProperty(FILE_ID))) return@LaunchedEffect
        bridge.applyIosVideoOutputSettings(latestPlayerSettings.value)
        subtitleText = ""
        bridge.loadFileWithAudio(
            videoUrl = sourceUrl,
            audioUrl = sourceAudioUrl,
            headersJson = encodePlaybackHeadersForBridge(sourceHeaders),
            subtitlesJson = encodeExternalSubtitlesForBridge(externalSubtitles),
            lavfOptions = clearKeys?.let(::clearKeyLavfOptions).orEmpty(),
        )
        if (playWhenReady) {
            bridge.play()
        } else {
            bridge.pause()
        }
    }

    // Update playWhenReady
    LaunchedEffect(bridge, playWhenReady) {
        if (playWhenReady) bridge.play() else bridge.pause()
    }

    // Update resize mode
    LaunchedEffect(bridge, resizeMode) {
        bridge.setResizeMode(
            when (resizeMode) {
                PlayerResizeMode.Fit -> 0
                PlayerResizeMode.Fill -> 1
                PlayerResizeMode.Zoom -> 2
            }
        )
    }

    LaunchedEffect(bridge, playerSettings) {
        bridge.applyIosVideoOutputSettings(playerSettings)
    }

    // Polling for snapshots
    LaunchedEffect(bridge) {
        var lastReportedError: String? = null
        while (isActive) {
            val snapshot = PlayerPlaybackSnapshot(
                isLoading = bridge.getIsLoading(),
                isOpening = bridge.getIsOpening(),
                isPlaying = bridge.getIsPlaying(),
                isEnded = bridge.getIsEnded(),
                durationMs = bridge.getDurationMs(),
                positionMs = bridge.getPositionMs(),
                bufferedPositionMs = bridge.getBufferedMs(),
                playbackSpeed = bridge.getPlaybackSpeed(),
            )
            val answer = place.answer(snapshot) { bridge.getProperty(FILE_ID) }
            answer.seekToMs?.let { bridge.seekTo(it) }
            latestOnSnapshot.value(answer.snapshot)
            if (windowLoads.tellErrorAgain) {
                windowLoads.tellErrorAgain = false
                lastReportedError = null
            }
            val errorMessage = place.error(bridge.getErrorMessage().ifBlank { null })
            if (errorMessage != lastReportedError) {
                lastReportedError = errorMessage
                latestOnError.value(errorMessage)
            }
            delay(250L)
        }
    }

    // Cleanup
    DisposableEffect(bridge) {
        bridge.setSubtitleTextHandler { subtitleText = it }
        onDispose {
            bridge.setSubtitleTextHandler(null)
            bridge.destroy()
        }
    }

    // Render the player view
    Box(modifier = modifier) {
        UIKitViewController(
            factory = { bridge.createPlayerViewController() },
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { size ->
                    if (size.width > 1 && size.height > 1) {
                        bridge.syncVideoSurfaceLayout(
                            width = with(density) { size.width.toDp().value.toDouble() },
                            height = with(density) { size.height.toDp().value.toDouble() },
                        )
                    }
                },
            onResize = { viewController, rect ->
                viewController.view.setFrame(rect)
                rect.useContents {
                    bridge.syncVideoSurfaceLayout(
                        width = size.width,
                        height = size.height,
                    )
                }
            },
            interactive = false,
        )
        val subtitleCues = remember(subtitleText) { parseMpvSubtitleText(subtitleText) }
        StyledSubtitleOverlay(subtitleCues, subtitleStyle)
        
        if (useNativeController) {
            var isPlayingLocal by remember { mutableStateOf(playWhenReady) }
            
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(if (!isPlayingLocal) Color.Black.copy(alpha = 0.4f) else Color.Transparent)
                    .clickable {
                        if (isPlayingLocal) {
                            bridge.pause()
                            isPlayingLocal = false
                        } else {
                            bridge.play()
                            isPlayingLocal = true
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                if (!isPlayingLocal) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = stringResource(Res.string.action_play),
                        tint = Color.White,
                        modifier = Modifier.size(64.dp)
                    )
                }
            }
        }
    }
}

private fun NuvioPlayerBridge.applyIosVideoOutputSettings(settings: PlayerSettingsUiState) {
    configureAudioOutput(audioOutput = settings.iosAudioOutputMode.mpvValue)
    configureVideoOutput(
        hardwareDecoder = settings.iosHardwareDecoderMode.mpvValue,
        targetColorspaceHint = settings.iosTargetColorspaceHintEnabled,
        toneMapping = settings.iosToneMappingMode.mpvValue,
        hdrComputePeak = settings.iosHdrComputePeakEnabled,
        targetPrimaries = settings.iosTargetPrimaries.mpvValue,
        targetTransfer = settings.iosTargetTransfer.mpvValue,
        extendedDynamicRange = settings.iosExtendedDynamicRangeEnabled,
        deband = settings.iosDebandEnabled,
        interpolation = settings.iosInterpolationEnabled,
        brightness = settings.iosBrightness,
        contrast = settings.iosContrast,
        saturation = settings.iosSaturation,
        gamma = settings.iosGamma,
    )
}

private fun Color.toMpvColorString(): String {
    val alphaInt = (alpha * 255f).toInt().coerceIn(0, 255)
    val redInt = (red * 255f).toInt().coerceIn(0, 255)
    val greenInt = (green * 255f).toInt().coerceIn(0, 255)
    val blueInt = (blue * 255f).toInt().coerceIn(0, 255)
    return buildString {
        append('#')
        append(alphaInt.toHexByte())
        append(redInt.toHexByte())
        append(greenInt.toHexByte())
        append(blueInt.toHexByte())
    }
}

private fun SubtitleStyleState.toMpvSubtitlePosition(): Int =
    (100 - (bottomOffset / 2) - liveVerticalOffsetPercent).coerceIn(0, 150)

private fun SubtitleStyleState.toMpvSubtitleFontSize(): Float =
    (fontSizeSp * 3f).coerceIn(18f, 96f)

private fun Int.toHexByte(): String {
    val digits = "0123456789ABCDEF"
    val value = coerceIn(0, 255)
    return buildString {
        append(digits[value / 16])
        append(digits[value % 16])
    }
}

private fun encodeExternalSubtitlesForBridge(subtitles: List<com.nuvio.app.features.streams.StreamSubtitle>): String? {
    if (subtitles.isEmpty()) return null
    return runCatching {
        Json.encodeToString(subtitles)
    }.getOrNull()
}

private fun encodePlaybackHeadersForBridge(headers: Map<String, String>): String? {
    val sanitized = sanitizePlaybackHeaders(headers)
    if (sanitized.isEmpty()) {
        return null
    }
    return runCatching {
        Json.encodeToString(sanitized)
    }.getOrNull()
}
