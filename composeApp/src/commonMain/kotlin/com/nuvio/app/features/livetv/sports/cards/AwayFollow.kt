package com.nuvio.app.features.livetv.sports.cards

import com.nuvio.app.features.livetv.LiveTvDeepLinks
import com.nuvio.app.features.livetv.data.StreamProvider
import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.livetv.model.LiveTvClock
import com.nuvio.app.features.livetv.sports.GameAlerts
import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.SportsCatalog
import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.SportsLive
import com.nuvio.app.features.livetv.sports.SportsRepository
import com.nuvio.app.features.party.PartyRepository
import com.nuvio.app.features.player.AwayLog
import com.nuvio.app.features.player.PlayerKind
import com.nuvio.app.features.player.PlayerSeam
import com.nuvio.app.features.player.PlayerWindow
import com.nuvio.app.features.player.WindowKind
import com.nuvio.app.features.player.WindowStopReason
import com.nuvio.app.features.player.WindowSwitchResult
import kotlinx.coroutines.CancellationException
import kotlin.concurrent.Volatile

/**
 * What happens on another game's start or score while the viewer is in another app and the small window plays: the window
 * goes there, or a notification tells of it. Each event is looked at once: nothing waits for later, as it does in front.
 * The rules are in AwayRules.kt; the checks before a switch are those of [FollowRunner]'s own.
 *
 * Use from the engine's thread. A switch takes seconds, so everything is looked at again right before the window is touched.
 */
internal class AwayFollow(
    private val picker: CardChannelPicker,
    private val streams: CardStreams,
    private val failed: FailedPicks<String>,
    private val follow: FollowRunner,
    /** The channel in the window, also when the player's own state doesn't know of the last switch yet. */
    private val playingKey: () -> String?,
    private val isWatched: (gameId: String) -> Boolean,
    private val arrived: (channelKey: String, gameId: String) -> Unit
) {
    private val limits = AwayLimits()
    private var startedAt = 0L
    private var moving = false

    /** The game the window is on its way to: watched already, or its next score would be told before the video shows it. */
    var movingTo: String? = null
        private set

    /** The window was given up and nothing plays, so no game is watched, until the return. */
    @Volatile var gaveUp = false
        private set

    private enum class Move { MOVED, STAYED, STOPPED }

    /** [channel] null: none may be opened now, because of [why]. */
    private class Pick(val channel: LiveChannel?, val why: CardsNotice? = null)

    private val isAway: Boolean get() = PlayerWindow.kind.value == WindowKind.AWAY
    private val awaySince: Long get() = PlayerWindow.awaySinceMs ?: startedAt

    /** Nothing can make the window switch by itself any more while the viewer stays away. */
    val isOver: Boolean get() = limits.isOver(LiveTvClock.nowMs(), awaySince)

    fun left() {
        startedAt = LiveTvClock.nowMs()
        // iOS answers a moment later and the answer is kept: [giveUp] needs it.
        if (SportsRepository.settings.value.switchInWindow) GameAlerts.notificationsAllowed()
    }

    fun back() {
        limits.back()
        gaveUp = false
    }

    // ---- A start or a score ----

    /** True: the viewer knows, by the window or a notification. */
    suspend fun onNews(event: CardEvent, followed: Boolean): Boolean {
        val game = eventOf(event.gameId) ?: return false
        val wants = follow.wouldGoTo(event) && picker.search(game)
        if (!isAway || isWatched(event.gameId)) return false
        if (wants && SportsRepository.settings.value.switchInWindow) {
            val why = inTheWay()
            if (why != null) {
                AwayLog.add("News in ${nameOf(event.game)}: no switch ($why)")
            } else if (move(event.gameId, asked = false) != Move.STAYED) {
                return true
            }
        }
        // Again after a switch that wasn't made: it took a while.
        if (!isAway || !awayNotifies(event.kind, notificationsOn, isWatched(event.gameId), followed, wants)) return false
        val now = LiveTvClock.nowMs()
        AwayNotices.score(
            awayWord(event, SportsRepository.settings.value.hideScores), nameOf(event.game), event.gameId,
            SportsCatalog.league(event.leagueId)?.name.orEmpty(), now,
            inWindow = switchesWindow(event.gameId, now) && picker.hasSure(event.gameId)
        )
        return true
    }

    /** What keeps the window from switching by itself, for the log; null: nothing. */
    private suspend fun inTheWay(): String? {
        // Asked first: nothing may suspend between the checks and the switch, or two scores of one read both pass.
        val plays = PlayerWindow.playsNow()
        val inCall = PlayerWindow.inCall()
        return when {
            moving -> "another switch is on its way"
            !follow.mayLeave || !liveWindow || PlayerSeam.state.value.viewerPaused -> "the player is not free"
            else -> limits.block(
                LiveTvClock.nowMs(), awaySince, PlayerWindow.locked.value, PlayerWindow.lowPower, follow.arrivedAtMs,
                plays = plays, inCall = inCall
            )?.name?.lowercase()?.replace('_', ' ')
        }
    }

    /** A Watch Party keeps its player as it is, whoever asks. */
    private val liveWindow: Boolean
        get() = isAway && PlayerSeam.state.value.let { it.open && it.kind == PlayerKind.LIVE } && PartyRepository.state.value.party == null

    private fun switchesWindow(gameId: String, noticeAtMs: Long): Boolean = awayNoticeSwitchesWindow(
        LiveTvClock.nowMs(), noticeAtMs, isLive(gameId), liveWindow, SportsRepository.settings.value.switchInWindow, limits.windowUsable
    )

    // ---- Switch on a notification ----

    /** The viewer pressed Switch: the time and hour limits don't count, the provider's streams do. */
    suspend fun onSwitchPressed(gameId: String, noticeAtMs: Long, inFront: Boolean) {
        if (inFront) {
            LiveTvDeepLinks.handle(LiveTvDeepLinks.sportsGameUrl(gameId))
            return
        }
        val inCall = PlayerWindow.inCall()
        if (moving || inCall || PlayerSeam.state.value.viewerPaused || !switchesWindow(gameId, noticeAtMs)) {
            openInstead(gameId)
            return
        }
        AwayLog.add("Switch pressed for ${nameOf(gameId)}")
        move(gameId, asked = true)
    }

    /** An app in the background can't bring itself to the front: a notification does it with one tap. */
    private suspend fun openInstead(gameId: String) = AwayNotices.open(nameOf(gameId), gameId)

    // ---- The switch ----

    private suspend fun move(gameId: String, asked: Boolean): Move {
        moving = true
        movingTo = gameId
        try {
            return tryMove(gameId, asked)
        } finally {
            moving = false
            movingTo = null
        }
    }

    private suspend fun tryMove(gameId: String, asked: Boolean): Move {
        val name = nameOf(gameId)
        val channels = channelsOf(gameId)
        val here = playingKey()
        if (here != null && channels.any { it.key == here }) {
            AwayLog.add("$name is on the channel that plays")
            arrive(here, gameId)
            return Move.MOVED
        }
        val holds = holding()
        val choice = pick(channels, holds)
        val first = choice.channel
        if (first == null) {
            AwayLog.add("$name: no switch (${choice.why?.name?.lowercase()?.replace('_', ' ')})")
            if (asked) choice.why?.let { AwayNotices.stayed(it, gameId) }
            return Move.STAYED
        }
        when (open(gameId, first, asked, counted = holds)) {
            WindowSwitchResult.OK -> return moved(first, gameId, asked)
            WindowSwitchResult.TOO_MANY -> return tooMany(first, gameId)
            WindowSwitchResult.REFUSED -> {
                if (asked) openInstead(gameId)
                return Move.STAYED
            }
            WindowSwitchResult.FAILED -> Unit
        }
        // One other channel of the game, no more. The phone holds no stream now: someone else may have taken its place.
        val second = try {
            if (isAway) pick(channelsOf(gameId), holds = null).channel else null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The stream of the first one still has to be given back below.
            null
        }
        if (second != null) {
            when (open(gameId, second, asked, counted = null)) {
                WindowSwitchResult.OK -> return moved(second, gameId, asked)
                WindowSwitchResult.TOO_MANY -> return tooMany(second, gameId)
                WindowSwitchResult.REFUSED, WindowSwitchResult.FAILED -> Unit
            }
        }
        // Back in the app meanwhile: the player there shows the error and goes on from it.
        if (!isAway) {
            listOfNotNull(second, first).firstOrNull { standsOn(it.key) }?.let { arrive(it.key, gameId) }
            return Move.STOPPED
        }
        limits.failed()
        val following = follow.isOn
        follow.end(null)
        AwayLog.add("$name did not play: notifications only from now on")
        giveUp(WindowStopReason.DID_NOT_PLAY) { AwayNotices.stopped(following, gameId) }
        return Move.STOPPED
    }

    private fun moved(channel: LiveChannel, gameId: String, asked: Boolean): Move {
        limits.switched(LiveTvClock.nowMs(), asked)
        // Back in the app meanwhile, the viewer may have chosen another channel already.
        if (isAway || standsOn(channel.key)) arrive(channel.key, gameId)
        return Move.MOVED
    }

    /** Whether the player itself is on that channel, playing or not. */
    private fun standsOn(channelKey: String): Boolean = PlayerSeam.state.value.let { it.open && it.channelKey == channelKey }

    /**
     * The viewer is told first: iOS may stop the app once nothing plays. The stream is given back whatever happens.
     * Without notifications nobody can be told: then the window goes too, and the player says [why] on the return.
     */
    private suspend fun giveUp(why: WindowStopReason, tell: suspend () -> Unit) {
        try {
            tell()
        } finally {
            if (isAway) {
                gaveUp = true
                PlayerWindow.stop(why, closeWindow = !GameAlerts.notificationsAllowed())
            }
        }
    }

    private fun arrive(channelKey: String, gameId: String) {
        SportsLive.picked.value = channelKey to gameId
        follow.expect(channelKey)
        follow.arrivedAway(gameId)
        arrived(channelKey, gameId)
    }

    private suspend fun tooMany(channel: LiveChannel, gameId: String): Move {
        // Back in the app meanwhile, the player stays on the refused channel: Follow the action names that game too.
        // Away, it goes back to the last channel that played, and Follow stays with that one's game.
        if (!isAway && standsOn(channel.key)) arrive(channel.key, gameId)
        // Back in the app already: this is not for the next time it is left, and the player there shows the error.
        if (PlayerWindow.awaySinceMs == null) return Move.STOPPED
        limits.tooMany()
        AwayLog.add("Too many connections: no more switches until the app is open again")
        // The old channel is gone, and a late start of the new one could cost another device its stream.
        giveUp(WindowStopReason.TOO_MANY) { AwayNotices.tooMany(gameId) }
        return Move.STOPPED
    }

    private suspend fun channelsOf(gameId: String): List<LiveChannel> =
        picker.channels(gameId, failed.failed(gameId, LiveTvClock.nowMs()))

    /** Whose stream the window holds; null when nothing plays: then every stream in use there is someone else's. */
    private suspend fun holding(): StreamProvider? =
        awayHolds(PlayerWindow.playsNow(), playingKey()?.let(picker::channel)?.let(streams::providerOf) ?: streams.playing())

    /**
     * As before every automatic switch: at most two providers asked, never into or out of a recording's, and never one
     * where it could cost another device its stream.
     */
    private suspend fun pick(channels: List<LiveChannel>, holds: StreamProvider?): Pick {
        if (channels.isEmpty()) return Pick(null, CardsNotice.NO_CHANNEL_FOR_GAME)
        val now = LiveTvClock.nowMs()
        val open = channels.filter { !follow.isLimited(streams.providerOf(it), now) }
        if (open.isEmpty()) return Pick(null, CardsNotice.STAYED_STREAMS_IN_USE)
        val recording = streams.recording()
        val free = open.filter { streams.providerOf(it) !in recording }
        if (free.isEmpty() || (holds != null && holds in recording)) return Pick(null, CardsNotice.RECORDING_RUNNING)
        val first = streams.providerOf(free.first())
        val others = free.map(streams::providerOf).filter { it != first }
        // The provider that plays already before another: a switch inside it takes nobody's place.
        val second = others.firstOrNull { it == holds } ?: others.firstOrNull()
        val look = streams.look(holds, PROVIDERS_ASKED)
        var full = false
        for (provider in listOfNotNull(first, second)) {
            val decision = look.decide(provider)
            if (decision.verdict != StreamVerdict.BLOCKED) return Pick(free.first { streams.providerOf(it) == provider })
            if (decision.reason == StreamBlock.PROVIDER_FULL) full = true
        }
        return Pick(null, if (full) CardsNotice.STAYED_STREAMS_IN_USE else CardsNotice.STAYED_STREAMS_UNKNOWN)
    }

    /** REFUSED also when something came in the way since the provider was asked. [counted]: whose stream was ours then. */
    private suspend fun open(gameId: String, channel: LiveChannel, asked: Boolean, counted: StreamProvider?): WindowSwitchResult {
        val old = holding()
        if (!awayStillHeld(counted, old)) {
            AwayLog.add("The stream was lost: no switch")
            return WindowSwitchResult.REFUSED
        }
        if (!liveWindow || !isLive(gameId)) return WindowSwitchResult.REFUSED
        if (!asked && (!follow.mayLeave || PlayerWindow.locked.value || PlayerWindow.lowPower)) return WindowSwitchResult.REFUSED
        val pickedBefore = SportsLive.picked.value
        val picked = channel.key to gameId
        AwayLog.add("${nameOf(gameId)}: going to ${channel.name}")
        follow.expect(channel.key)
        SportsLive.picked.value = picked
        var result = WindowSwitchResult.FAILED
        try {
            result = PlayerWindow.switchTo(channel.key, eventOf(gameId)?.title)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Counts as a channel that didn't play.
        } finally {
            if (result != WindowSwitchResult.OK) {
                follow.notMoved()
                if (SportsLive.picked.value == picked) SportsLive.picked.value = pickedBefore
            }
        }
        if (result == WindowSwitchResult.REFUSED) return result
        // Its stream has just gone, and the provider may count it a little longer.
        old?.let(streams::left)
        val provider = streams.providerOf(channel)
        if (result != WindowSwitchResult.OK) streams.left(provider)
        if (result == WindowSwitchResult.FAILED) failed.mark(gameId, channel.key, LiveTvClock.nowMs())
        if (result == WindowSwitchResult.TOO_MANY) follow.limit(provider, LiveTvClock.nowMs())
        return result
    }

    // ---- Games ----

    private fun eventOf(gameId: String): SportsEvent? = SportsRepository.undelayedEvents.value.firstOrNull { it.id == gameId }

    private fun isLive(gameId: String): Boolean = eventOf(gameId)?.state == GameState.LIVE

    private fun nameOf(game: CardGame): String = awayNames(game, SportsCatalog.league(game.leagueId)?.sport?.homeFirst == true)

    private fun nameOf(gameId: String): String {
        val event = eventOf(gameId) ?: return ""
        val game = event.toCardGame() ?: return event.title
        return nameOf(game)
    }

    companion object {
        private const val PROVIDERS_ASKED = 2

        /** Switched on, and iOS allows it. */
        val notificationsOn: Boolean
            get() = SportsRepository.settings.value.goalNotificationsAway && GameAlerts.notificationsAllowed()
    }
}
