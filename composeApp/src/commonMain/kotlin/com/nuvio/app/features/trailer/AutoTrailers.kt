package com.nuvio.app.features.trailer

import com.nuvio.app.core.build.AppFeaturePolicy
import com.nuvio.app.core.build.TrailerPlaybackMode
import com.nuvio.app.features.details.MetaTrailer
import com.nuvio.app.features.details.youtubePlaybackUrl
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Hands out the one right to play a trailer, and takes it back. Main thread only: that makes a trailer and a player that
 * start at the same moment come one after the other.
 */
internal class TrailerStage {
    private val _playerActive = MutableStateFlow(false)

    /** Any player of the app is open. */
    val playerActive: StateFlow<Boolean> = _playerActive.asStateFlow()

    private var players = 0
    private var holder: Turn? = null

    inner class Turn internal constructor(internal val onTaken: (byPlayer: Boolean) -> Unit) {
        /** The trailer ended by itself. Nothing happens when the turn is already someone else's. */
        fun end() {
            if (holder === this) holder = null
        }
    }

    /**
     * Ends the trailer that runs, if any, and gives the turn to the caller; null while a player is open. [onTaken] must
     * stop the trailer and let go of the audio session before it returns; `byPlayer`: a player is about to take that session.
     */
    fun claim(onTaken: (byPlayer: Boolean) -> Unit): Turn? {
        if (players > 0) return null
        take(byPlayer = false)
        return Turn(onTaken).also { holder = it }
    }

    /** A player is about to take the audio session. When this returns no trailer has it any more. */
    fun playerStarts() {
        players++
        _playerActive.value = true
        take(byPlayer = true)
    }

    /** A player has given the audio session back. */
    fun playerEnds() {
        if (players > 0) players--
        _playerActive.value = players > 0
    }

    private fun take(byPlayer: Boolean) {
        val old = holder ?: return
        holder = null
        old.onTaken(byPlayer)
    }
}

/** The sound of the running trailer. [load] and [save] keep the user's "off", and only a tap saves. */
internal class TrailerSoundState(
    private val load: () -> Boolean,
    private val save: (Boolean) -> Unit,
) {
    private val _sound = MutableStateFlow(TrailerSound(turnedOff = true))
    val sound: StateFlow<TrailerSound> = _sound.asStateFlow()

    private val _muted = MutableStateFlow(true)
    val muted: StateFlow<Boolean> = _muted.asStateFlow()

    fun trailerStarts(otherAudioPlaying: Boolean) = set(TrailerSound(turnedOff = load(), otherAudio = otherAudioPlaying))

    fun otherAudioStarted() = set(_sound.value.otherAudioStarted())

    fun tap(otherAudioPlaying: Boolean) {
        set(_sound.value.tapped(otherAudioPlaying))
        save(_sound.value.turnedOff)
    }

    private fun set(sound: TrailerSound) {
        _sound.value = sound
        _muted.value = sound.muted
    }
}

/** Trailers that play by themselves under the rules of [mayPlayTrailer]. iOS only; Android keeps its own way. */
internal object AutoTrailers {
    val available: Boolean
        get() = AutoTrailerPlatform.managed &&
            AppFeaturePolicy.heroTrailerPlaybackSupported &&
            AppFeaturePolicy.trailerPlaybackMode == TrailerPlaybackMode.IN_APP

    val stage = TrailerStage()

    /** Null until iOS has told what the connection is. */
    val network = MutableStateFlow<TrailerNetwork?>(null)

    val addresses = TrailerAddresses(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        now = { Clock.System.now().toEpochMilliseconds() },
        network = { network.value },
        lookUp = { TrailerPlaybackResolver.lookUpForAvPlayer(it) },
    )

    val finder = TrailerFinder(
        lookUp = { addresses.find(it) },
        search = { TrailerPlaybackResolver.searchTrailers(it) },
        mayUseYouTube = AppFeaturePolicy.youTubeTrailerPlaybackEnabled,
    )

    /** Whether [finder] would have an address for [trailer] at once. Starts nothing. */
    fun isKnown(trailer: MetaTrailer): Boolean {
        val direct = trailer.url?.takeIf { it.isNotBlank() }
        if (direct != null) return avPlayerMayOpen(direct)
        return AppFeaturePolicy.youTubeTrailerPlaybackEnabled && addresses.isKnown(trailer.youtubePlaybackUrl())
    }
}
