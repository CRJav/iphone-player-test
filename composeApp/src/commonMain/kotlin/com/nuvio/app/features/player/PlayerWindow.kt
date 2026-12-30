package com.nuvio.app.features.player

import com.nuvio.app.features.livetv.data.VideoPlaying
import com.nuvio.app.features.livetv.model.LiveTvClock
import com.nuvio.app.features.livetv.player.LiveTvPlayback
import com.nuvio.app.features.livetv.sports.clips.BigPlaysWindow
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/** AWAY: the app is in the background and the iOS window is active. */
enum class WindowKind { NONE, IN_APP, AWAY }

/**
 * REFUSED: nothing touched. FAILED: did not play, or no sound output.
 * TOO_MANY: the provider's connection limit (429, 456, 458, 509).
 */
enum class WindowSwitchResult { OK, REFUSED, FAILED, TOO_MANY }

/** Why the window was given up ([PlayerWindow.stop]); the player says so when the app is in front again. */
enum class WindowStopReason { DID_NOT_PLAY, TOO_MANY }

/** What only the phone knows or can give. Without one (Android, desktop) there is never a window. */
internal interface PlayerWindowPlatform {
    /** For the log only: it holds no switch. */
    val lowPower: Boolean

    /** A phone or video call, ringing or going on. */
    val inCall: Boolean

    /** For the log: where the app is, and how long iOS still lets it run. */
    fun appState(): String

    /** Asks for time in the background. The function returned gives it back; calling it again does nothing. */
    fun extraTime(name: String, onExpired: () -> Unit): () -> Unit
}

/** [error]: the engine's own words, null when the new channel's picture reached the window. It can hold an address: never log it. */
internal class WindowLoad(val error: String?)

/** [paused]: by the viewer or iOS, not by the end of the file. [failed]: the engine reports an error. */
internal class WindowEngineState(val snapshot: PlayerPlaybackSnapshot, val paused: Boolean, val failed: Boolean)

/** An engine that can open another stream while its window stays (iPhone only). Main thread only. */
internal interface PlayerWindowEngine {
    /** Null: neither a picture nor an error in time. [logEvents]: the engine's steps go into [AwayLog]. */
    suspend fun switchInWindow(url: String, headers: Map<String, String>, logEvents: Boolean = true): WindowLoad?

    /** Read afresh, also while nothing is drawn. */
    fun stateNow(): WindowEngineState

    /** Ends the running or pending load and stands still. True: its connection is closed. */
    suspend fun stopInWindow(): Boolean

    /** Takes the window away while the app stays in the background; the player keeps its place in the app. */
    fun closeWindow()

    /** False also when the stream itself has ended, while the engine still plays what it had loaded. */
    fun playsNow(): Boolean

    /** The name of the audio output in use; blank: none. */
    fun audioOutputName(): String
    fun hasAudioTrack(): Boolean

    /** For the log. */
    fun windowStatus(): String
}

/** The small iOS window over the running live player, and a channel change inside it without Compose. */
object PlayerWindow {
    private val _kind = MutableStateFlow(WindowKind.NONE)
    val kind: StateFlow<WindowKind> = _kind.asStateFlow()

    private val _locked = MutableStateFlow(false)

    /** As far as iOS tells: only on a phone with a passcode, and some seconds late. */
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    suspend fun inCall(): Boolean = withContext(Dispatchers.Main) { platform?.inCall == true }

    /**
     * False: the player stands still, or its stream has ended and only what was loaded still plays. A provider that sends
     * nothing more without ending the stream shows once that has run out.
     */
    suspend fun playsNow(): Boolean = withContext(Dispatchers.Main) { PlayerSeam.playsNow() }

    private val away = MutableStateFlow<Long?>(null)

    /** Since when the app is in the background, with or without a window; null in front. */
    val awaySinceMs: Long? get() = away.value

    internal var platform: PlayerWindowPlatform? = null
    private var windowOpen = false

    /** What the window opened over, see [delaysScores]. */
    @Volatile
    private var isLive = false

    /** The window is open and shows live video. */
    internal val showsLive: Boolean get() = _kind.value != WindowKind.NONE && isLive

    /** When the window opened over a live channel; null: closed, or it shows something else. For the log. */
    private var liveWindowSince: Long? = null

    /** Who closed the window, as far as iOS tells; empty while it is open. For the log. */
    internal var closedBy: String = ""
        private set
    private val switching = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var heartbeat: Job? = null

    /**
     * Opens another live channel in the window while the app is away: one attempt, no question about free streams.
     * Refused unless [kind] is AWAY, and while a recording runs on either provider, in a Watch Party, when the viewer
     * paused, or when another switch is still going on.
     */
    suspend fun switchTo(channelKey: String, nowTitle: String?): WindowSwitchResult {
        if (!switching.tryLock()) return WindowSwitchResult.REFUSED
        try {
            return withContext(Dispatchers.Main) { PlayerSeam.switchInWindow(channelKey, nowTitle) }
        } finally {
            switching.unlock()
        }
    }

    /**
     * Gives up while the app is away: ends the running or pending load and frees its stream. The player goes back to the
     * last channel that played and stands still there, also after the return: it says [why], and only the viewer opens a
     * stream again. [switchTo] is refused until then. [closeWindow]: also takes away the window, which would keep its
     * last picture. Does nothing unless [kind] is AWAY.
     */
    suspend fun stop(why: WindowStopReason, closeWindow: Boolean) =
        withContext(Dispatchers.Main) { PlayerSeam.stopInWindow(why, closeWindow) }

    // ---- From the phone, main thread ----

    /** [why]: what is known of a close; null: only that it happened. */
    internal fun onWindow(open: Boolean, why: String?, interrupted: Boolean) {
        val changed = open != windowOpen
        windowOpen = open
        // Before [update]: Big plays writes its own line when [kind] changes.
        if (changed) closedBy = if (open) "" else windowClosedBy(why, if (why == null) hints(interrupted) else emptyList())
        update()
        if (changed) logWindow(open)
    }

    internal fun onBackground(background: Boolean) {
        if (background != (away.value != null)) away.value = if (background) LiveTvClock.nowMs() else null
        update()
    }

    internal fun onLocked(locked: Boolean) {
        _locked.value = locked
    }

    private fun update() {
        val kind = windowKind(windowOpen, away.value != null)
        val before = _kind.value
        // Without a player it is Big plays', which has one of its own.
        if (kind != WindowKind.NONE && before == WindowKind.NONE) isLive = PlayerSeam.delaysScoresNow() ?: (BigPlaysWindow.current == null)
        if (kind == WindowKind.NONE && before != WindowKind.NONE && isLive) VideoPlaying.live.windowClosed(LiveTvClock.nowMs())
        _kind.value = kind
    }

    // ---- The log ----

    private fun hints(interrupted: Boolean): List<String> = listOfNotNull(
        // Big plays has a player of its own.
        if (liveWindowSince != null) PlayerSeam.doesNow() else null,
        if (platform?.inCall == true) "a call" else null,
        if (interrupted) "an audio interruption was not over" else null,
    )

    /** Live channels only: a line when the window opens and one when it closes. */
    private fun logWindow(open: Boolean) {
        val now = LiveTvClock.nowMs()
        val since = liveWindowSince
        // Gone already when the player itself was closed.
        val channel = PlayerSeam.playingLink()?.let(LiveTvPlayback::continuousChannel)?.name
        val on = if (channel == null) "" else " on $channel"
        liveWindowSince = if (open && channel != null) now else null
        if (open && channel != null) {
            AwayLog.add("Small window opened$on: ${describe()}")
        } else if (!open && since != null) {
            val seconds = (now - since) / 1_000
            AwayLog.add("Small window closed$on after ${seconds / 60} min ${seconds % 60} s, $closedBy: ${describe()}")
        }
    }

    internal fun describe(): String =
        "app ${platform?.appState() ?: "unknown"}, window ${if (windowOpen) "active" else "closed"}" +
            (if (_locked.value) ", phone locked" else "") + if (platform?.lowPower == true) ", Low Power Mode" else ""

    /**
     * A line a second while the switch goes on, after [HEARTBEAT_EACH_S] seconds only every fifth, and one more
     * [HEARTBEAT_LAST_MS] after [done]: the log has to hold a whole night. (Was a line a second for 10 seconds after it.)
     */
    internal fun startHeartbeat(engine: PlayerWindowEngine, done: () -> Boolean) {
        heartbeat?.cancel()
        heartbeat = scope.launch {
            var second = 0
            while (true) {
                delay(1_000)
                if (done()) break
                second++
                if (second <= HEARTBEAT_EACH_S || second % 5 == 0) AwayLog.add("  $second s: ${describe()}, ${engine.windowStatus()}")
            }
            // Whether iOS lets the app run on, and the new channel still plays.
            delay(HEARTBEAT_LAST_MS)
            AwayLog.add("10 s after the switch: ${describe()}, ${engine.windowStatus()}")
        }
    }

    /** Time to choose another channel or to [stop] after a failed switch. iOS can take it back sooner. */
    internal fun giveBackLater(giveTimeBack: () -> Unit) {
        scope.launch {
            delay(AFTER_FAILURE_MS)
            giveTimeBack()
        }
    }

    private const val HEARTBEAT_EACH_S = 5
    private const val HEARTBEAT_LAST_MS = 10_000L
    private const val AFTER_FAILURE_MS = 15_000L
}

/** [why]: the reason, when it is known. Else iOS tells nobody whether the viewer closed the window, so only [hints] are left. */
internal fun windowClosedBy(why: String?, hints: List<String>): String =
    why ?: ("closed by the viewer or by iOS (iOS doesn't say which" + hints.joinToString("") { "; $it" } + ")")

/** For the log, in few words. */
internal fun windowPlayerDoes(state: WindowEngineState): String = "the player " + when {
    state.failed -> "had an error"
    state.snapshot.isEnded -> "had come to the end"
    state.paused -> "was paused"
    state.snapshot.isLoading -> "was loading"
    state.snapshot.isPlaying -> "was playing"
    else -> "stood still"
}

internal fun windowKind(windowOpen: Boolean, background: Boolean): WindowKind = when {
    !windowOpen -> WindowKind.NONE
    background -> WindowKind.AWAY
    else -> WindowKind.IN_APP
}
