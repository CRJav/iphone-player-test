package com.nuvio.app.features.livetv.sports.clips

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nuvio.app.features.player.AwayLog
import com.nuvio.app.features.player.PlayerEngineController
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import com.nuvio.app.features.player.PlayerSystemControlSource
import com.nuvio.app.features.player.PlayerWindow
import com.nuvio.app.features.player.PlayerWindowEngine
import com.nuvio.app.features.player.WindowKind
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** How often the player is asked while the page draws nothing; the page itself hears from it as often. */
private const val AWAY_LOOK_MS = 250L

/** iOS says a moment after the page has stopped whether the app went away or another page covers this one. */
private const val COVERED_AFTER_MS = 300L

/** The Big plays page that is open, for the skip buttons of the small window. */
internal object BigPlaysWindow {
    var current: BigPlaysRun? = null

    /** False: the window shows something else. True also when nothing happens, so that the button never seeks in a clip. */
    fun skip(forward: Boolean): Boolean = current?.skipInWindow(forward) == true
}

/**
 * The clips of the Big plays page and the player that shows them. In front the page draws what [run] says, and that
 * loads the next clip. In the small window outside the app nothing is drawn: there this class asks the player itself and
 * opens the next clip on it, and the page finds it playing on the return. Main thread only.
 */
internal class BigPlaysRun {
    var run by mutableStateOf(ClipRun(0))
        private set
    var paused by mutableStateOf(false)
    var waiting by mutableStateOf(true)
        private set
    var controller by mutableStateOf<PlayerEngineController?>(null)

    /** A window in the app that isn't this page's own. */
    var otherWindow by mutableStateOf(isOtherWindow(PlayerWindow.kind.value, own = false))
        private set

    private var clips: List<Clip> = emptyList()
    private var watch = ClipWatch(null)

    /** What the player last said, kept from one clip to the next. */
    private var last: ClipState? = null
    private var lastAt: TimeMark? = null

    private var ownWindow = false
    private var hadWindow = false
    private var pressed: Boolean? = null
    private var giveTimeBack: (() -> Unit)? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    fun open() {
        BigPlaysWindow.current = this
        scope.launch { PlayerWindow.kind.collectLatest { onWindow(it) } }
    }

    fun close() {
        if (BigPlaysWindow.current === this) BigPlaysWindow.current = null
        if (ownWindow) logClosed()
        ownWindow = false
        scope.cancel()
    }

    fun show(clips: List<Clip>) {
        this.clips = clips
        run = ClipRun(clips.size)
    }

    /** A new player begins with the clip of [run]. */
    fun playerOpened() {
        last = null
        lastAt = null
        watch = ClipWatch(null)
        paused = false
        waiting = true
    }

    // ---- In front ----

    fun onSnapshot(now: PlayerPlaybackSnapshot, counting: Boolean) {
        // Away the player is asked below; both at once would count twice.
        if (PlayerWindow.awaySinceMs != null || run.end != null) return
        act(look(now, counting && !paused))
        waiting = !paused && (!watch.shown || now.isLoading)
    }

    fun onError() {
        if (PlayerWindow.awaySinceMs == null && run.end == null) act(watch.onError())
    }

    fun next() {
        paused = false
        take(run.next(watch.shown))
    }

    fun previous() {
        paused = false
        if (run.hasPrevious) take(run.previous()) else controller?.seekTo(0L)
    }

    fun goTo(index: Int) {
        paused = false
        take(run.goTo(index, watch.shown))
    }

    /** The app is in front again: a clip paused in the window, or by closing it, stays paused. */
    fun returned() {
        if (!hadWindow) return
        hadWindow = false
        paused = (controller as? PlayerWindowEngine)?.stateNow()?.paused == true
    }

    /** iPhone: the page has stopped. Under another page of the app it is paused; away the window decides. */
    fun pauseWhenCovered(visible: () -> Boolean) {
        scope.launch {
            delay(COVERED_AFTER_MS)
            if (PlayerWindow.awaySinceMs == null && !visible()) controller?.pause()
        }
    }

    private fun act(signal: ClipSignal) {
        when (signal) {
            ClipSignal.NONE -> Unit
            ClipSignal.ENDED -> take(run.ended())
            ClipSignal.FAILED -> take(run.failed())
        }
    }

    private fun look(now: PlayerPlaybackSnapshot, counting: Boolean): ClipSignal {
        val state = ClipState(now.isOpening, now.isPlaying, now.isEnded, now.positionMs, now.durationMs, now.isLoading)
        val sinceMs = lastAt?.elapsedNow()?.inWholeMilliseconds ?: 0L
        lastAt = TimeSource.Monotonic.markNow()
        last = state
        return watch.onState(state, sinceMs, counting)
    }

    /** A new watch with every clip: a second signal of the one before must not skip the new one. */
    private fun take(next: ClipRun) {
        if (next.load != run.load) {
            watch = ClipWatch(last)
            waiting = true
        }
        run = next
    }

    // ---- In the small window, app in the background ----

    fun skipInWindow(forward: Boolean): Boolean {
        if (!ownWindow) return false
        // One place: a press while a clip still opens waits, a second one takes its place.
        if (PlayerWindow.kind.value == WindowKind.AWAY && run.end == null) pressed = forward
        return true
    }

    /** Called again, and what it did called off, with every change of the window. */
    private suspend fun onWindow(kind: WindowKind) {
        val before = ownWindow
        ownWindow = ownsWindow(kind, before, (controller as? PlayerSystemControlSource)?.keepsPlaybackInBackground == true)
        otherWindow = isOtherWindow(kind, ownWindow)
        if (ownWindow && kind == WindowKind.AWAY) hadWindow = true
        if (ownWindow && !before) {
            AwayLog.add("Small window opened with Big plays: ${PlayerWindow.describe()}")
        } else if (before && !ownWindow) {
            logClosed()
        }
        val engine = controller as? PlayerWindowEngine
        if (kind == WindowKind.AWAY && ownWindow && engine != null) playAway(engine)
    }

    /** The page can close before its window does: then nothing is known of that yet. */
    private fun logClosed() {
        val by = PlayerWindow.closedBy
        AwayLog.add("Small window closed with Big plays${if (by.isEmpty()) "" else ", $by"}: ${PlayerWindow.describe()}")
    }

    private suspend fun playAway(engine: PlayerWindowEngine) {
        pressed = null
        try {
            var move = ClipMove.STAY
            while (run.end == null) {
                if (move == ClipMove.STAY) move = lookAway(engine)
                if (move == ClipMove.STAY) {
                    // A clip plays, or the viewer has paused.
                    returnTime()
                    delay(AWAY_LOOK_MS)
                } else {
                    val opened = change(engine, move)
                    // After a clip that didn't open, a press meanwhile says where to go.
                    move = if (opened || pressed != null) ClipMove.STAY else ClipMove.FAILED
                }
            }
            askForTime()
            val why = if (run.end == ClipEnd.DONE) "that was the last clip" else "the clips don't play"
            AwayLog.add("Big plays over, $why: ${PlayerWindow.describe()}")
            engine.stopInWindow()
            engine.closeWindow()
        } finally {
            returnTime()
        }
    }

    private fun lookAway(engine: PlayerWindowEngine): ClipMove {
        val now = engine.stateNow()
        val held = now.paused || inCall()
        val signal = look(now.snapshot, counting = !held)
        val press = pressed
        pressed = null
        return clipMove(if (signal == ClipSignal.NONE && now.failed) watch.onError() else signal, press, held)
    }

    /** False: the clip didn't open. */
    private suspend fun change(engine: PlayerWindowEngine, move: ClipMove): Boolean {
        val why = when (move) {
            ClipMove.STAY -> return true
            ClipMove.ENDED -> "the clip ended"
            ClipMove.FAILED -> "the clip didn't play"
            ClipMove.NEXT -> "next pressed"
            ClipMove.PREVIOUS -> "back pressed"
        }
        if (move == ClipMove.PREVIOUS && !run.hasPrevious) {
            controller?.seekTo(0L)
            controller?.play()
            AwayLog.add("Big plays, $why: the first clip from its start, ${PlayerWindow.describe()}")
            return true
        }
        val next = run.after(move, watch.shown)
        val clip = clips.getOrNull(next.index)
        if (next.end != null || clip == null) {
            take(next)
            return true
        }
        askForTime()
        var result = "no picture before the return or the window's end"
        val began = TimeSource.Monotonic.markNow()
        try {
            // Nothing suspends between the new state and the call: the page can't draw one without the other.
            take(next)
            val load = withTimeoutOrNull(CLIP_START_LIMIT_MS) { engine.switchInWindow(clip.url, emptyMap(), logEvents = false) }
            val ms = began.elapsedNow().inWholeMilliseconds
            val time = "${ms / 1_000}.${ms % 1_000 / 100} s"
            if (load != null && load.error == null) {
                // The player speaks of the new clip only.
                watch = ClipWatch(null)
                result = "picture after $time"
                return true
            }
            if (engine.stateNow().paused || inCall()) {
                result = "no picture after $time, paused or a call"
                return true
            }
            result = if (load == null) "skipped, no picture in $time" else "skipped, an error after $time"
            return false
        } finally {
            AwayLog.add("Big plays, $why: clip ${next.index + 1} of ${next.total}, $result, ${PlayerWindow.describe()}")
        }
    }

    private fun inCall(): Boolean = PlayerWindow.platform?.inCall == true

    /** Between two clips there is no sound, and iOS may stop the app. */
    private fun askForTime() {
        if (giveTimeBack != null) return
        giveTimeBack = PlayerWindow.platform?.extraTime("Big plays window") {
            giveTimeBack = null
            AwayLog.add("iOS took the extra time back")
        }
    }

    private fun returnTime() {
        giveTimeBack?.invoke()
        giveTimeBack = null
    }
}
