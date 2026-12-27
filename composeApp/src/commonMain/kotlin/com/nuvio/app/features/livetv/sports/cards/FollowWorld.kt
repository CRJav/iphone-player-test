package com.nuvio.app.features.livetv.sports.cards

import com.nuvio.app.features.livetv.model.LiveTvClock
import com.nuvio.app.features.livetv.sports.GameAlerts
import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.SportsFollows
import com.nuvio.app.features.livetv.sports.SportsLive
import com.nuvio.app.features.livetv.sports.SportsRepository
import com.nuvio.app.features.livetv.sports.SportsSettings
import com.nuvio.app.features.party.PartyRepository
import com.nuvio.app.features.player.AwayLog
import com.nuvio.app.features.player.PlayerSeam
import com.nuvio.app.features.player.PlayerSeamState
import com.nuvio.app.features.player.PlayerSwitchResult
import com.nuvio.app.features.player.PlayerWindow
import com.nuvio.app.features.player.WindowKind
import com.nuvio.app.features.player.WindowStopReason
import com.nuvio.app.features.player.WindowSwitchResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What [FollowRunner] and [AwayFollow] read and drive outside this package. A test puts its own clock, games and player here. */
internal interface FollowWorld {
    fun nowMs(): Long

    /** The newest data, without Score Delay. */
    val events: List<SportsEvent>
    val settings: SportsSettings
    val follows: SportsFollows
    fun followedLeagueIds(): Set<String>

    /** The game [channelKey] shows now. */
    fun gameOn(channelKey: String): String?

    /** Channel key to game id: the game a channel was opened for. */
    var picked: Pair<String, String>?

    val player: PlayerSeamState
    val viewerChanges: Int
    suspend fun switchTo(channelKey: String, automatic: Boolean, nowTitle: String?): PlayerSwitchResult

    val windowKind: WindowKind
    val awaySinceMs: Long?
    val locked: Boolean
    val lowPower: Boolean
    val inParty: Boolean
    suspend fun windowPlays(): Boolean
    suspend fun inCall(): Boolean
    suspend fun switchInWindow(channelKey: String, nowTitle: String?): WindowSwitchResult
    suspend fun stopInWindow(why: WindowStopReason, closeWindow: Boolean)

    /** Asks for time in the background, for when nothing plays. The function returned gives it back. */
    suspend fun extraTime(name: String): () -> Unit

    fun notificationsAllowed(): Boolean

    /** Never an address, a login, or a score. */
    fun log(text: String)
}

/** The app itself. */
internal object AppWorld : FollowWorld {
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun nowMs(): Long = LiveTvClock.nowMs()
    override val events: List<SportsEvent> get() = SportsRepository.undelayedEvents.value
    override val settings: SportsSettings get() = SportsRepository.settings.value
    override val follows: SportsFollows get() = SportsRepository.follows.value
    override fun followedLeagueIds(): Set<String> = SportsRepository.followedLeagueIds()
    override fun gameOn(channelKey: String): String? = SportsRepository.liveGameOn(channelKey)?.event?.id
    override var picked: Pair<String, String>?
        get() = SportsLive.picked.value
        set(value) {
            SportsLive.picked.value = value
        }

    override val player: PlayerSeamState get() = PlayerSeam.state.value
    override val viewerChanges: Int get() = PlayerSeam.viewerChanges
    override suspend fun switchTo(channelKey: String, automatic: Boolean, nowTitle: String?): PlayerSwitchResult =
        PlayerSeam.switchTo(channelKey, closeFirst = true, automatic = automatic, nowTitle = nowTitle)

    override val windowKind: WindowKind get() = PlayerWindow.kind.value
    override val awaySinceMs: Long? get() = PlayerWindow.awaySinceMs
    override val locked: Boolean get() = PlayerWindow.locked.value
    override val lowPower: Boolean get() = PlayerWindow.lowPower
    override val inParty: Boolean get() = PartyRepository.state.value.party != null
    override suspend fun windowPlays(): Boolean = PlayerWindow.playsNow()
    override suspend fun inCall(): Boolean = PlayerWindow.inCall()
    override suspend fun switchInWindow(channelKey: String, nowTitle: String?): WindowSwitchResult = PlayerWindow.switchTo(channelKey, nowTitle)
    override suspend fun stopInWindow(why: WindowStopReason, closeWindow: Boolean) = PlayerWindow.stop(why, closeWindow)
    override suspend fun extraTime(name: String): () -> Unit {
        val giveBack = withContext(Dispatchers.Main) {
            PlayerWindow.platform?.extraTime(name) { AwayLog.add("iOS took the extra time back") }
        }
        return { if (giveBack != null) main.launch { giveBack() } }
    }

    override fun notificationsAllowed(): Boolean = GameAlerts.notificationsAllowed()
    override fun log(text: String) = AwayLog.add(text)
}
