@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nuvio.app.features.details.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import com.nuvio.app.features.details.HeroTrailerAudioState
import com.nuvio.app.features.trailer.AutoTrailers
import com.nuvio.app.features.trailer.IosTrailerAudio
import com.nuvio.app.features.trailer.TrailerSession
import com.nuvio.app.features.trailer.TrailerSound
import com.nuvio.app.features.trailer.TrailerStage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.AVAudioSessionSilenceSecondaryAudioHintNotification
import platform.AVFoundation.*
import platform.CoreGraphics.CGRectMake
import platform.CoreMedia.CMTimeMake
import platform.CoreMedia.CMTimeRangeMake
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSURL
import platform.QuartzCore.CATransaction
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIView
import platform.darwin.NSObjectProtocol
import kotlin.coroutines.resume

private const val POLL_MS = 100L
private const val FIRST_PICTURE_LIMIT_MS = 15_000L

/** YouTube breaks separate files off, and then the item only waits. Once for opening them and once for the picture. */
private const val JOINED_LIMIT_MS = 4_000L
private const val STALL_LIMIT_MS = 10_000L

/**
 * A trailer in AVPlayer. The native view lies behind Compose's canvas and shows through a hole, so [modifier] must not fade
 * or scale it: the caller draws the still picture over it and fades that out.
 *
 * [muted] is not used: the sound rules in [HeroTrailerAudioState.sound] also decide about the audio session.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
actual fun HeroTrailerPlayerSurface(
    sourceUrl: String,
    sourceAudioUrl: String?,
    playWhenReady: Boolean,
    muted: Boolean,
    modifier: Modifier,
    onReady: () -> Unit,
    onEnded: () -> Unit,
    onError: () -> Unit,
    onTimeout: (() -> Unit)?,
) {
    val latestOnReady by rememberUpdatedState(onReady)
    val latestOnEnded by rememberUpdatedState(onEnded)
    val latestOnError by rememberUpdatedState(onError)
    val latestOnTimeout by rememberUpdatedState(onTimeout ?: onError)
    val density = LocalDensity.current
    val trailer = remember(sourceUrl, sourceAudioUrl) {
        IosTrailerPlayer(
            sourceUrl = sourceUrl,
            sourceAudioUrl = sourceAudioUrl,
            onReady = { latestOnReady() },
            onEnded = { latestOnEnded() },
            onError = { latestOnError() },
            onTimeout = { latestOnTimeout() },
        )
    }
    DisposableEffect(trailer) {
        trailer.start()
        onDispose { trailer.stop(byPlayer = false) }
    }
    // A trailer that is told to wait is over: it never pauses and comes back.
    LaunchedEffect(trailer, playWhenReady) {
        if (!playWhenReady) trailer.end()
    }
    key(trailer) {
        UIKitView(
            factory = { trailer.view },
            modifier = modifier.onSizeChanged { size ->
                with(density) {
                    trailer.resize(size.width.toDp().value.toDouble(), size.height.toDp().value.toDouble())
                }
            },
            properties = UIKitInteropProperties(interactionMode = null, isNativeAccessibilityEnabled = false),
        )
    }
}

/** One run of one trailer. Main thread only. */
private class IosTrailerPlayer(
    private val sourceUrl: String,
    private val sourceAudioUrl: String?,
    private val onReady: () -> Unit,
    private val onEnded: () -> Unit,
    private val onError: () -> Unit,
    private val onTimeout: () -> Unit,
) {
    private val player = AVPlayer()
    private val layer: AVPlayerLayer = AVPlayerLayer.playerLayerWithPlayer(player)
    val view = UIView()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val observers = mutableListOf<NSObjectProtocol>()
    private var turn: TrailerStage.Turn? = null
    private var stopped = false

    init {
        player.muted = true
        player.allowsExternalPlayback = false
        layer.videoGravity = AVLayerVideoGravityResizeAspectFill
        view.clipsToBounds = true
        view.userInteractionEnabled = false
        view.layer.addSublayer(layer)
    }

    fun resize(width: Double, height: Double) {
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        layer.frame = CGRectMake(0.0, 0.0, width, height)
        CATransaction.commit()
    }

    fun start() {
        turn = AutoTrailers.stage.claim { byPlayer ->
            stop(byPlayer)
            onEnded()
        }
        // Neither a player that is open nor a refused audio session says anything against the address: no error.
        if (turn == null) {
            stopped = true
            onEnded()
            return
        }
        if (!IosTrailerAudio.quiet()) return end()
        HeroTrailerAudioState.sound.trailerStarts(IosTrailerAudio.otherAudioPlaying())
        // A call, or music that takes the sound: never fight for it.
        observe(AVAudioSessionInterruptionNotification) { end() }
        observe(AVAudioSessionSilenceSecondaryAudioHintNotification) {
            if (IosTrailerAudio.otherAudioComesFirst()) HeroTrailerAudioState.sound.otherAudioStarted()
        }
        observe(UIApplicationDidEnterBackgroundNotification) { end() }
        scope.launch { play() }
    }

    /** Silent and without the audio session when it returns. [byPlayer]: a player of the app takes the session next. */
    fun stop(byPlayer: Boolean) {
        if (stopped) return
        stopped = true
        scope.cancel()
        observers.forEach { NSNotificationCenter.defaultCenter.removeObserver(it) }
        observers.clear()
        player.pause()
        player.replaceCurrentItemWithPlayerItem(null)
        layer.player = null
        IosTrailerAudio.letGo(notifyOthers = !byPlayer)
        turn?.end()
        turn = null
    }

    fun end() {
        if (stopped) return
        stop(byPlayer = false)
        onEnded()
    }

    /** The address can't be played. */
    private fun fail() {
        if (stopped) return
        stop(byPlayer = false)
        onError()
    }

    /** No picture in time. */
    private fun timeOut() {
        if (stopped) return
        stop(byPlayer = false)
        onTimeout()
    }

    private suspend fun play() {
        val item = makeItem() ?: return fail()
        observe(AVPlayerItemDidPlayToEndTimeNotification, item) {
            // At its end without ever a picture: the address is no good.
            if (layer.readyForDisplay) end() else fail()
        }
        player.replaceCurrentItemWithPlayerItem(item)
        val sound = HeroTrailerAudioState.sound.sound
        applySound(sound.value)
        scope.launch { sound.collect(::applySound) }
        player.play()
        watch(item)
    }

    private fun applySound(sound: TrailerSound) {
        if (stopped) return
        val running = player.timeControlStatus != AVPlayerTimeControlStatusPaused
        val takesOver = sound.session == TrailerSession.TakesOver
        // The session changes hands only while the player is silent and still.
        if (takesOver != IosTrailerAudio.takesOver) {
            player.muted = true
            player.pause()
        }
        val granted = when (sound.session) {
            TrailerSession.Quiet -> {
                IosTrailerAudio.quiet()
                true
            }
            TrailerSession.Mixes -> IosTrailerAudio.mix()
            TrailerSession.TakesOver -> IosTrailerAudio.takeOver()
        }
        player.muted = sound.muted || !granted
        if (running) player.play()
        // Refused, for example in a call: muted like next to any other audio, and the button shows it.
        if (!granted) HeroTrailerAudioState.sound.otherAudioStarted()
    }

    private suspend fun watch(item: AVPlayerItem) {
        val firstPictureLimitMs = if (sourceAudioUrl == null) FIRST_PICTURE_LIMIT_MS else JOINED_LIMIT_MS
        var ready = false
        var waitedMs = 0L
        while (!stopped) {
            if (item.status == AVPlayerItemStatusFailed) return fail()
            if (!ready && layer.readyForDisplay) {
                ready = true
                waitedMs = 0L
                onReady()
            }
            val status = player.timeControlStatus
            when {
                ready && status == AVPlayerTimeControlStatusPlaying -> waitedMs = 0L
                // Nobody here pauses it for longer than an instant: iOS or a player that closed late took the sound.
                ready && status == AVPlayerTimeControlStatusPaused -> return end()
                else -> waitedMs += POLL_MS
            }
            if (ready && waitedMs >= STALL_LIMIT_MS) return end()
            if (!ready && waitedMs >= firstPictureLimitMs) return timeOut()
            delay(POLL_MS)
        }
    }

    private suspend fun makeItem(): AVPlayerItem? {
        val pictureUrl = NSURL.URLWithString(sourceUrl) ?: return null
        if (sourceAudioUrl == null) return AVPlayerItem.playerItemWithURL(pictureUrl)
        val soundUrl = NSURL.URLWithString(sourceAudioUrl) ?: return null
        var isAnswered = false
        val item = withTimeoutOrNull(JOINED_LIMIT_MS) {
            joinedItem(AVURLAsset.URLAssetWithURL(pictureUrl, null), AVURLAsset.URLAssetWithURL(soundUrl, null))
                .also { isAnswered = true }
        }
        // Null can also mean that a track is missing: that is an error.
        if (!isAnswered) timeOut()
        return item
    }

    /** Picture and sound that come as two files, as one item. */
    private suspend fun joinedItem(picture: AVURLAsset, sound: AVURLAsset): AVPlayerItem? {
        picture.awaitTracks()
        sound.awaitTracks()
        val joined = AVMutableComposition.composition()
        for ((asset, type) in listOf(picture to AVMediaTypeVideo, sound to AVMediaTypeAudio)) {
            val track = asset.tracksWithMediaType(type).firstOrNull() as? AVAssetTrack ?: return null
            val start = CMTimeMake(0, 1)
            val added = joined.addMutableTrackWithMediaType(type, 0)
                ?.insertTimeRange(CMTimeRangeMake(start, asset.duration), track, start, null)
            if (added != true) return null
        }
        return AVPlayerItem.playerItemWithAsset(joined)
    }

    private suspend fun AVURLAsset.awaitTracks() = suspendCancellableCoroutine<Unit> { continuation ->
        continuation.invokeOnCancellation { cancelLoading() }
        loadValuesAsynchronouslyForKeys(listOf("tracks", "duration")) { continuation.resume(Unit) }
    }

    /** [action] runs on the main thread, at once when the notification came there, and never after [stop]. */
    private fun observe(name: String?, from: Any? = null, action: () -> Unit) {
        observers += NSNotificationCenter.defaultCenter.addObserverForName(
            name = name,
            `object` = from,
            queue = null,
        ) { _ -> scope.launch { action() } }
    }
}
