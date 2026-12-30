package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import com.nuvio.app.features.livetv.data.LiveTvRepository
import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.livetv.player.LiveTvPlayback
import com.nuvio.app.features.livetv.record.LiveTvRecorder
import com.nuvio.app.features.livetv.record.LiveTvRecording
import com.nuvio.app.features.livetv.record.NetworkLibrary
import com.nuvio.app.features.livetv.record.RecordingStatus
import com.nuvio.app.features.livetv.sports.SportsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile

/** What the open player shows. OTHER: catch-up, a recording, a sports clip, an add-on's own TV stream. */
internal enum class PlayerKind { LIVE, FILM_OR_EPISODE, OTHER }

/**
 * Why nothing may switch the player by itself right now. Multiview and an external player have no
 * entry: Multiview takes the player's place (no player is open then), and an external player puts
 * this app in the background.
 */
internal enum class PlayerBusy {
    APP_IN_BACKGROUND, PICTURE_IN_PICTURE, WATCH_PARTY, LOCKED, PANEL_OPEN, ERROR, ENDED, PAUSED, LOADING, CONTROLS_VISIBLE,
}

internal data class PlayerSeamState(
    val open: Boolean = false,
    val kind: PlayerKind? = null,
    /** The live channel on screen, also after the app moved to a backup feed; null for anything else. */
    val channelKey: String? = null,
    /** The first true reason against an automatic switch; null: free. */
    val busy: PlayerBusy? = null,
    /** Whether a registered card can be seen now (a card's time on screen counts only while true). */
    val cardVisible: Boolean = false,
    /** The viewer paused and it hasn't played since, whatever [busy] says: an error that follows is no reason to move on. */
    val viewerPaused: Boolean = false,
    /** Another number: another player was opened, even when [open] was never seen false in between. */
    val session: Int = 0,
)

/**
 * OK: the new stream was handed to the player (whether it plays shows in [PlayerSeam.state] and
 * [PlayerSeam.failures]). FAILED: its link could not be had, or another switch took over; what
 * played before is opened again. NOT_POSSIBLE: nothing was touched.
 */
internal enum class PlayerSwitchResult { OK, FAILED, NOT_POSSIBLE }

/** The live channel on screen stopped with an error, after the app's own retries and backups. */
internal data class PlayerFailure(
    val channelKey: String,
    /** True: the provider said too many connections. False: another reason. Null: the player can't tell. */
    val connectionLimit: Boolean?,
)

/** What a card interrupted, and how to bring it back. */
internal sealed interface PlayingBefore {
    data class Channel(val channel: LiveChannel, val nowTitle: String?) : PlayingBefore {
        val channelKey: String get() = channel.key
    }

    /** [launch] carries the position it was left at. */
    data class Film(val launch: PlayerLaunch, val paused: Boolean) : PlayingBefore
}

/** A small button shown with the player's controls (Stay, Next, Off). */
internal data class PlayerSeamButton(val label: String, val onClick: () -> Unit)

/**
 * The one door through which score cards and Follow the action see and drive the open player.
 * Main thread only. With nothing registered it changes nothing.
 */
internal object PlayerSeam {
    private var host: PlayerScreenRuntime? = null

    /** The launch that takes the open player's place (a film left for a channel, or back). */
    private var expectedLaunchId: Long? = null
    private var startPaused = false
    private var session = 0

    private val _state = MutableStateFlow(PlayerSeamState())
    val state: StateFlow<PlayerSeamState> = _state.asStateFlow()

    private val _failures = MutableSharedFlow<PlayerFailure>(extraBufferCapacity = 8)
    val failures: SharedFlow<PlayerFailure> = _failures.asSharedFlow()

    private val _playingBefore = MutableStateFlow<PlayingBefore?>(null)
    val playingBefore: StateFlow<PlayingBefore?> = _playingBefore.asStateFlow()

    /** The card to draw over the video. Owned by whoever sets it: kept when the player closes. */
    val card = MutableStateFlow<(@Composable () -> Unit)?>(null)

    /** Follow the action's line of text. Cleared when the player closes. */
    val statusLine = MutableStateFlow<String?>(null)

    /** Up to three buttons, shown with the controls. Cleared when the player closes. */
    val buttons = MutableStateFlow<List<PlayerSeamButton>>(emptyList())

    /** Asked with the watched game's id when it scores: true leaves the goal pop-up out, a card shows it. */
    var takesGoal: ((eventId: String) -> Boolean)? = null

    /**
     * Changes the live channel in place. With [closeFirst] the old stream's connection is closed
     * before the new one is asked for. [automatic]: refused while [PlayerSeamState.busy]; a button
     * the viewer pressed passes false (the controls are visible then).
     */
    suspend fun switchTo(
        channelKey: String,
        closeFirst: Boolean = true,
        automatic: Boolean = true,
        nowTitle: String? = null,
    ): PlayerSwitchResult = withContext(Dispatchers.Main) {
        val player = usableHost() ?: return@withContext PlayerSwitchResult.NOT_POSSIBLE
        val now = player.seamState()
        if (now.kind != PlayerKind.LIVE || (automatic && now.busy != null)) return@withContext PlayerSwitchResult.NOT_POSSIBLE
        val channel = channelFor(channelKey) ?: return@withContext PlayerSwitchResult.NOT_POSSIBLE
        player.switchLiveChannelForSeam(channel, nowTitle, closeFirst).also {
            if (it == PlayerSwitchResult.OK) forgetChannelBefore()
        }
    }

    /** A card was tapped: remembers what plays ([playingBefore]) and goes to the channel, the old stream closed first. */
    suspend fun openChannel(channelKey: String, nowTitle: String? = null): PlayerSwitchResult = withContext(Dispatchers.Main) {
        val player = usableHost() ?: return@withContext PlayerSwitchResult.NOT_POSSIBLE
        val channel = channelFor(channelKey) ?: return@withContext PlayerSwitchResult.NOT_POSSIBLE
        when (player.seamState().kind) {
            PlayerKind.LIVE -> {
                val from = LiveTvPlayback.continuousChannel(player.activeSourceUrl)
                    ?.let { PlayingBefore.Channel(it, player.activePauseDescription) }
                val same = from?.channelKey == channel.key
                if (same && player.windowStopped == null) return@withContext PlayerSwitchResult.OK
                player.switchLiveChannelForSeam(channel, nowTitle, closeFirst = true).also {
                    if (it == PlayerSwitchResult.OK) _playingBefore.value = beforeAfterCard(_playingBefore.value, from.takeUnless { same })
                }
            }
            PlayerKind.FILM_OR_EPISODE -> {
                val film = player.seamFilm() ?: return@withContext PlayerSwitchResult.NOT_POSSIBLE
                replacePlayer(player, before = film, paused = false) {
                    LiveTvPlayback.prepare(channel, player.profileId, nowTitle) to channel.name
                }
            }
            PlayerKind.OTHER, null -> PlayerSwitchResult.NOT_POSSIBLE
        }
    }

    /** Back to exactly what [openChannel] left: the channel, or the film where it was. */
    suspend fun goBack(): PlayerSwitchResult = withContext(Dispatchers.Main) {
        val before = _playingBefore.value ?: return@withContext PlayerSwitchResult.NOT_POSSIBLE
        val player = usableHost()?.takeIf { it.seamState().kind == PlayerKind.LIVE }
            ?: return@withContext PlayerSwitchResult.NOT_POSSIBLE
        when (before) {
            is PlayingBefore.Channel ->
                player.switchLiveChannelForSeam(before.channel, before.nowTitle, closeFirst = true).also {
                    if (it == PlayerSwitchResult.OK) _playingBefore.value = null
                }
            is PlayingBefore.Film -> replacePlayer(player, before = null, paused = before.paused) {
                PlayerLaunchStore.put(before.launch) to before.launch.title
            }
        }
    }

    /** For [PlayerWindow]: outside the app, where [usableHost] refuses. */
    internal suspend fun switchInWindow(channelKey: String, nowTitle: String?): WindowSwitchResult {
        val player = host ?: return WindowSwitchResult.REFUSED
        val channel = channelFor(channelKey) ?: return WindowSwitchResult.REFUSED
        return player.switchLiveChannelInWindow(channel, nowTitle)
    }

    /** Whether the open player really plays now, outside the app too. Only the iPhone's engine tells; elsewhere false. */
    internal fun playsNow(): Boolean = host?.let { it.windowStopped == null && it.surfaceEngine?.playsNow() == true } == true

    /** For the log: what the open player does now, read afresh. */
    internal fun doesNow(): String {
        val player = host ?: return "the player was closed already"
        if (player.windowStopped != null) return "nothing played any more"
        return player.surfaceEngine?.stateNow()?.let(::windowPlayerDoes) ?: "the player was not ready"
    }

    /** For [PlayerWindow]. */
    internal suspend fun stopInWindow(why: WindowStopReason, closeWindow: Boolean) {
        host?.stopLiveInWindow(why, closeWindow)
    }

    /** [runtime] took another channel in the window, or stopped there. */
    internal fun switchedInWindow(runtime: PlayerScreenRuntime) {
        if (host !== runtime) return
        forgetChannelBefore()
        publish(runtime, runtime.seamState())
    }

    /** See [delaysScores]; null: no player is open. */
    internal fun delaysScoresNow(): Boolean? = host?.let {
        delaysScores(it.activeProviderAddonId, it.activeSourceUrl, it.args.contentType, it.parentMetaType, it.activeVideoId)
    }

    private suspend fun replacePlayer(
        player: PlayerScreenRuntime,
        before: PlayingBefore?,
        paused: Boolean,
        prepare: suspend () -> Pair<Long, String>,
    ): PlayerSwitchResult = player.replacePlayerForSeam(prepare) { launchId ->
        expectedLaunchId = launchId
        startPaused = paused
        _playingBefore.value = before
    }

    /** A Watch Party, picture in picture and a sleeping app keep the player as it is, whoever asks. */
    private fun usableHost(): PlayerScreenRuntime? =
        host?.takeUnless { it.seamInParty || it.seamInPip || it.seamInBackground }

    private fun channelFor(key: String): LiveChannel? =
        LiveTvRepository.displayChannels.value.firstOrNull { it.key == key }
            // A sports add-on's stream is only known to Sports.
            ?: SportsRepository.matches.value.values.asSequence().flatten().firstOrNull { it.channel.key == key }?.channel

    /** How often the viewer chose another channel in the player: tells a zap from the player's own backup feed. */
    @Volatile
    var viewerChanges = 0
        private set

    /**
     * What the open player reads from, to tell whose stream it holds; null also when it was stopped in the window and
     * holds none. It can hold a login: never log or show it.
     */
    internal fun playingLink(): String? = host?.takeIf { it.windowStopped == null }?.activeSourceUrl

    /** The viewer chose another channel. */
    internal fun channelChosen() {
        viewerChanges++
        forgetChannelBefore()
    }

    /** Another channel plays since the card: only a film is still worth going back to. */
    private fun forgetChannelBefore() {
        if (_playingBefore.value is PlayingBefore.Channel) _playingBefore.value = null
    }

    internal fun attach(runtime: PlayerScreenRuntime) {
        host = runtime
        if (expectedLaunchId != null && runtime.args.launchId == expectedLaunchId) {
            runtime.pauseWhenStarted = startPaused
        } else {
            session++
            clearViewing()
        }
        expectedLaunchId = null
        startPaused = false
        publish(runtime, runtime.seamState())
    }

    internal fun detach(runtime: PlayerScreenRuntime) {
        if (host !== runtime) return // the next player is already here
        host = null
        if (expectedLaunchId != null) {
            // Between a film and the channel opened over it: still one viewing, not a closed player.
            _state.value = PlayerSeamState(open = true, busy = PlayerBusy.LOADING, session = session)
            return
        }
        _state.value = PlayerSeamState(session = session)
        clearViewing()
    }

    /** What belongs to one viewing. */
    private fun clearViewing() {
        _playingBefore.value = null
        statusLine.value = null
        buttons.value = emptyList()
    }

    internal fun publish(runtime: PlayerScreenRuntime, state: PlayerSeamState) {
        if (host === runtime) _state.value = state.copy(session = session)
    }

    internal fun failed(runtime: PlayerScreenRuntime, failure: PlayerFailure) {
        if (host === runtime) _failures.tryEmit(failure)
    }
}

/** Cards tapped one after another: a film is kept as the thing to go back to, a channel gives way to the last one. */
internal fun beforeAfterCard(before: PlayingBefore?, leaving: PlayingBefore.Channel?): PlayingBefore? =
    before as? PlayingBefore.Film ?: leaving

internal fun playerKindOf(continuousLive: Boolean, ownedByLiveTv: Boolean, contentType: String?, parentMetaType: String): PlayerKind = when {
    continuousLive -> PlayerKind.LIVE
    ownedByLiveTv || contentType == LiveTvPlayback.CONTENT_TYPE -> PlayerKind.OTHER
    parentMetaType in setOf(LiveTvPlayback.CONTENT_TYPE, "tv", "channel") -> PlayerKind.OTHER
    else -> PlayerKind.FILM_OR_EPISODE
}

/**
 * Whether Score Delay takes a video for live TV, whose picture can be behind the scores. [finished]: a sports clip or a
 * finished recording. Catch-up, a recording that still runs, an add-on's TV stream and what isn't known count as live.
 */
internal fun delaysScores(kind: PlayerKind?, finished: Boolean): Boolean = when (kind) {
    PlayerKind.LIVE, null -> true
    PlayerKind.FILM_OR_EPISODE -> false
    PlayerKind.OTHER -> !finished
}

/**
 * The same for what a player was opened with. It keeps its kind: a channel only gives way to another, a clip or recording to none.
 * [onNetwork]: the recordings in the network folder, as last read.
 */
internal fun delaysScores(
    providerAddonId: String?, sourceUrl: String, contentType: String?, parentMetaType: String, videoId: String?,
    onNetwork: List<LiveTvRecording> = NetworkLibrary.state.value.recordings,
): Boolean = delaysScores(
    kind = playerKindOf(
        continuousLive = LiveTvPlayback.isContinuousLive(providerAddonId, sourceUrl),
        ownedByLiveTv = LiveTvPlayback.owns(providerAddonId),
        contentType = contentType,
        parentMetaType = parentMetaType,
    ),
    finished = LiveTvPlayback.isSportsClip(sourceUrl) || LiveTvRecorder.openedRecording(videoId, sourceUrl) != null ||
        isFinishedRecording(videoId, onNetwork),
)

/** Whether [videoId] is a finished one of [recordings]. For the network folder's: [LiveTvRecorder.openedRecording] knows only this phone's own. */
internal fun isFinishedRecording(videoId: String?, recordings: List<LiveTvRecording>): Boolean {
    val id = videoId?.takeIf { it.startsWith("recording:") }?.removePrefix("recording:") ?: return false
    return recordings.any { it.id == id && it.status == RecordingStatus.DONE }
}

/** The first true reason, in the order of [PlayerBusy]. */
internal fun firstBusy(reasons: Map<PlayerBusy, Boolean>): PlayerBusy? = PlayerBusy.entries.firstOrNull { reasons[it] == true }
