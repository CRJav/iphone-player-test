package com.nuvio.app.features.livetv.sports.cards

import com.nuvio.app.features.livetv.LiveTvDeepLinks
import com.nuvio.app.features.livetv.data.StreamProvider
import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.livetv.sports.GameAlerts
import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.SportsCatalog
import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.SportsRepository
import com.nuvio.app.features.player.PlayerKind
import com.nuvio.app.features.player.WindowKind
import com.nuvio.app.features.player.WindowStopReason
import com.nuvio.app.features.player.WindowSwitchResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlin.concurrent.Volatile

/**
 * What happens on another game's start or score while the viewer is in another app and the small window plays: the window
 * goes there, or a notification tells of it. News that can't be gone to yet waits as it does in front, and in the same place
 * ([FollowRunner.keptNews]); [tick] goes there later, or to the next game after a quiet time or the end of the followed one.
 * The rules are in AwayRules.kt; the checks before a switch are those of [FollowRunner]'s own.
 *
 * Use from the engine's thread. A switch takes seconds, so everything is looked at again right before the window is touched.
 */
internal class AwayFollow(
    private val scope: CoroutineScope,
    private val picker: CardChannelPicker,
    private val streams: CardStreams,
    private val failed: FailedPicks<String>,
    private val follow: FollowRunner,
    /** The channel in the window, also when the player's own state doesn't know of the last switch yet. */
    private val playingKey: () -> String?,
    private val isWatched: (gameId: String) -> Boolean,
    private val arrived: (channelKey: String, gameId: String) -> Unit,
    private val world: FollowWorld = AppWorld,
    private val notices: AwayNotifier = AwayNotices
) {
    private val limits = AwayLimits()
    private var startedAt = 0L
    private var moving = false
    /** A skip button was pressed and its game is being looked for: nothing else may go anywhere meanwhile. */
    private var skipping = false
    /** Why the last [move] stayed; null: something came in the way. */
    private var refusedFor: CardsNotice? = null
    private var tickJob: Job? = null
    /** What the log said last of news that waits, and when it last told the state. */
    private var toldKept: Pair<CardEvent, String>? = null
    private var toldStateAt = 0L
    private var lookedAtStateAt = 0L
    private var toldState = ""

    /** The game the window is on its way to: watched already, or its next score would be told before the video shows it. */
    var movingTo: String? = null
        private set

    /** The window was given up and nothing plays, so no game is watched, until the return. */
    @Volatile var gaveUp = false
        private set

    private enum class Move { MOVED, STAYED, STOPPED }

    /** [channel] null: none may be opened now, because of [why]. [counted]: whose stream was taken for ours in that. */
    private class Pick(val channel: LiveChannel?, val why: CardsNotice? = null, val counted: StreamProvider? = null)

    private val isAway: Boolean get() = world.windowKind == WindowKind.AWAY
    private val awaySince: Long get() = world.awaySinceMs ?: startedAt

    /** Nothing can make the window switch by itself any more while the viewer stays away. */
    val isOver: Boolean get() = limits.isOver(world.nowMs(), awaySince)

    fun left() {
        startedAt = world.nowMs()
        lookedAtStateAt = 0L
        toldState = ""
        // iOS answers a moment later and the answer is kept: [giveUp] needs it.
        if (world.settings.switchInWindow) world.notificationsAllowed()
    }

    fun back() {
        limits.back()
        gaveUp = false
    }

    // ---- A start or a score ----

    /** [passes]: it ends by itself soon, so news waits for it. */
    private class Block(val why: String, val passes: Boolean)

    /**
     * True: the viewer knows, by the window or a notification. [tells]: false for a basket that only Follow the action goes to
     * ([CardTracker.followOnly]); it is never told, and in the log only when something comes of it.
     */
    suspend fun onNews(event: CardEvent, followed: Boolean, tells: Boolean = true): Boolean {
        val name = nameOf(event.game)
        fun log(why: String) {
            if (tells) world.log("News in $name: $why")
        }
        val game = eventOf(event.gameId)
        if (game == null) {
            log("no switch (gone from the list of games)")
            return false
        }
        val whyNot = follow.whyNotTo(event)
        val wants = whyNot == null && picker.search(game)
        if (!isAway) {
            // Its place is the same in front, and there it is looked at again.
            if (wants) follow.keep(event)
            log("the window is gone or the app is open again")
            return false
        }
        if (isWatched(event.gameId)) {
            log("it is the game in the window")
            return false
        }
        if (!wants) {
            log("no switch (${whyNot ?: "no channel found"})")
        } else if (!world.settings.switchInWindow) {
            log("no switch (switched off)")
        } else {
            val block = inTheWay()
            // Nothing suspends from here to the switch.
            if (block == null) {
                // This is the newer one.
                follow.keptNews?.let(follow::dropKept)
                if (move(event.gameId, asked = false) != Move.STAYED) return true
            } else if (block.passes) {
                follow.keep(event)
                log("waits (${block.why})")
                toldKept = event to block.why
            } else {
                log("no switch (${block.why})")
            }
        }
        // Again after a switch that wasn't made: it took a while.
        if (!tells || !isAway || !awayNotifies(event.kind, tellsGoals, isWatched(event.gameId), followed, wants)) return false
        val now = world.nowMs()
        notices.score(
            awayWord(event, world.settings.hideScores), nameOf(event.game), event.gameId,
            SportsCatalog.league(event.leagueId)?.name.orEmpty(), now,
            inWindow = switchesWindow(event.gameId, now) && picker.hasSure(event.gameId)
        )
        return true
    }

    private val tellsGoals: Boolean get() = world.settings.goalNotificationsAway && world.notificationsAllowed()

    /** What keeps the window from switching by itself; null: nothing. */
    private suspend fun inTheWay(): Block? {
        // Asked first: nothing may suspend between the checks and the switch, or two scores of one read both pass.
        val plays = world.windowPlays()
        val inCall = world.inCall()
        return when {
            moving || skipping -> Block("another switch is on its way", passes = true)
            world.player.viewerPaused -> Block("paused", passes = false)
            !follow.mayLeave || !liveWindow -> Block("the player is not free", passes = false)
            else -> blockNow(plays, inCall)?.let { Block(it.name.lowercase().replace('_', ' '), it.passes) }
        }
    }

    private fun blockNow(plays: Boolean, inCall: Boolean): AwayBlock? =
        limits.block(world.nowMs(), awaySince, world.locked, world.lowPower, follow.arrivedAtMs, plays = plays, inCall = inCall)

    // ---- Later: news that waits, a quiet time, the end of the game ----

    /** Every second while the window plays. */
    fun tick() {
        val now = world.nowMs()
        // What is known without asking the player every second.
        val block = blockNow(plays = true, inCall = false)
        logState(now, block)
        // The quiet time stands still then.
        if (!world.settings.switchInWindow) return
        val paused = world.player.viewerPaused
        val due = follow.tickAway(now, paused)
        if (due == FollowRunner.AwayDue.NOTHING || tickJob?.isActive == true) return
        // News goes on: behind any other block, or a pause, it is dropped.
        if (block != null && (due != FollowRunner.AwayDue.NEWS || (block == AwayBlock.TOO_SOON && !paused))) return
        tickJob = scope.launchSafely { if (due == FollowRunner.AwayDue.NEWS) goToKept() else goOn(due) }
    }

    /** Looked at once a minute; in the log only when it changed, else now and then. A running time is no change. */
    private fun logState(now: Long, block: AwayBlock?) {
        if (lookedAtStateAt == 0L) lookedAtStateAt = now
        if (now - lookedAtStateAt < STATE_EVERY_MS) return
        lookedAtStateAt = now
        val held = block?.let { ", held by ${it.name.lowercase().replace('_', ' ')}" }.orEmpty()
        val state = follow.awayState(withTime = false) + held
        if (state == toldState && now - toldStateAt < STATE_AGAIN_MS) return
        toldState = state
        toldStateAt = now
        world.log("Away: " + follow.awayState(withTime = true) + held)
    }

    private suspend fun goToKept() {
        val event = follow.keptNews ?: return
        val block = inTheWay()
        // Nothing suspends from here to the switch.
        if (follow.keptNews !== event) return
        // Back in the app meanwhile: it goes on waiting there.
        if (!isAway) return
        if (block != null) {
            if (toldKept != event to block.why) {
                toldKept = event to block.why
                world.log("News in ${nameOf(event.game)}: ${if (block.passes) "still waits" else "no switch any more"} (${block.why})")
            }
            if (!block.passes) follow.dropKept(event)
            return
        }
        if (!isLive(event.gameId) || isWatched(event.gameId)) {
            world.log("News in ${nameOf(event.game)}: no switch any more (over, or in the window already)")
            follow.dropKept(event)
            return
        }
        world.log("News in ${nameOf(event.game)}: going there now")
        // Not tried twice: whatever comes of it, it is no news any more.
        follow.dropKept(event)
        move(event.gameId, asked = false)
    }

    /** One try: up to three games, when the provider of the first has no stream free. */
    private suspend fun goOn(due: FollowRunner.AwayDue) {
        follow.searchForAway()
        val order = follow.awayOrder()
        if (order.isEmpty()) {
            world.log("Away: no other live game with a channel")
            follow.awayFoundNone(world.nowMs())
            return
        }
        for (gameId in order) {
            val block = inTheWay()
            // Nothing suspends from here to the switch. News that came meanwhile goes first.
            if (follow.keptNews != null) return
            if (block != null) {
                // The time stays over: it goes once nothing is in the way.
                if (gameId == order.first()) return
                break
            }
            if (!isLive(gameId) || isWatched(gameId)) continue
            world.log(if (due == FollowRunner.AwayDue.GAME_OVER) "Away: the game is over, going on" else "Away: the quiet time is over")
            if (move(gameId, asked = false) != Move.STAYED) return
        }
        follow.awayStayed(world.nowMs())
    }

    /** A Watch Party keeps its player as it is, whoever asks. */
    private val liveWindow: Boolean
        get() = isAway && world.player.let { it.open && it.kind == PlayerKind.LIVE } && !world.inParty

    private fun switchesWindow(gameId: String, noticeAtMs: Long): Boolean = awayNoticeSwitchesWindow(
        world.nowMs(), noticeAtMs, isLive(gameId), liveWindow, world.settings.switchInWindow, limits.windowUsable
    )

    // ---- What the viewer presses: Switch on a notification, the window's skip buttons ----

    /** The viewer pressed Switch: the time and hour limits don't count, the provider's streams do. */
    suspend fun onSwitchPressed(gameId: String, noticeAtMs: Long, inFront: Boolean) {
        if (inFront) {
            LiveTvDeepLinks.handle(LiveTvDeepLinks.sportsGameUrl(gameId))
            return
        }
        val inCall = world.inCall()
        if (moving || skipping || inCall || world.player.viewerPaused || !switchesWindow(gameId, noticeAtMs)) {
            openInstead(gameId)
            return
        }
        world.log("Switch pressed for ${nameOf(gameId)}")
        if (move(gameId, asked = true) == Move.STAYED) tellStayed(gameId)
    }

    /**
     * A skip button of the window: [forward] to the next game, which also ends a Stay, else back to the game before. The
     * time and hour limits don't count, as with Switch. Nothing while a switch or another press is on its way.
     */
    suspend fun onSkip(forward: Boolean) {
        if (!follow.isOn || moving || skipping) return
        if (!isAway) {
            world.log("Skip pressed with the app in front: no switch")
            return
        }
        skipping = true
        try {
            skip(forward)
        } finally {
            skipping = false
        }
    }

    private suspend fun skip(forward: Boolean) {
        world.log("Skip pressed: " + if (forward) "the next game" else "the game before")
        if (forward) {
            follow.stayNoLonger()
            follow.searchForPress()
        }
        val order = if (forward) follow.awayOrder() else listOfNotNull(follow.gameBefore())
        var refused: String? = null
        for (gameId in order) {
            val inCall = world.inCall()
            // Nothing suspends from here to the switch.
            if (!isAway) break
            val why = when {
                inCall -> "in a call"
                world.player.viewerPaused -> "paused"
                !liveWindow -> "the player is not free"
                !limits.windowUsable -> "no more switches in the window"
                else -> null
            }
            if (why != null) {
                world.log("Skip: no switch ($why)")
                openInstead(gameId)
                return
            }
            if (!isLive(gameId) || isWatched(gameId)) continue
            if (move(gameId, asked = true) != Move.STAYED) return
            refused = gameId
        }
        when {
            !isAway -> world.log("Skip: no switch (the window is gone or the app is open again)")
            refused != null -> tellStayed(refused)
            else -> {
                world.log("Skip: no such game that is live and has a channel")
                follow.gameId?.let { notices.stayed(CardsNotice.NO_OTHER_LIVE_GAME, it) }
            }
        }
    }

    /** The viewer pressed, and the last [move] stayed: told once, by its reason. */
    private suspend fun tellStayed(gameId: String) {
        world.log("${nameOf(gameId)}: the window stays where it is")
        val why = refusedFor
        if (why != null) notices.stayed(why, gameId) else openInstead(gameId)
    }

    /** An app in the background can't bring itself to the front: a notification does it with one tap. */
    private suspend fun openInstead(gameId: String) = notices.open(nameOf(gameId), gameId)

    // ---- The switch ----

    private suspend fun move(gameId: String, asked: Boolean): Move {
        moving = true
        movingTo = gameId
        refusedFor = null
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
            world.log("$name is on the channel that plays")
            arrive(here, gameId)
            return Move.MOVED
        }
        val holds = holding()
        val choice = pick(name, channels, holds, asked)
        val first = choice.channel
        if (first == null) {
            world.log("$name: no switch (${choice.why?.name?.lowercase()?.replace('_', ' ')})")
            refusedFor = choice.why
            return Move.STAYED
        }
        when (open(gameId, first, asked, counted = choice.counted)) {
            WindowSwitchResult.OK -> return moved(first, gameId, asked)
            WindowSwitchResult.TOO_MANY -> return tooMany(first, gameId)
            WindowSwitchResult.REFUSED -> return Move.STAYED
            WindowSwitchResult.FAILED -> Unit
        }
        // One other channel of the game, no more. The phone holds no stream now: someone else may have taken its place.
        val second = try {
            if (isAway) pick(name, channelsOf(gameId), holds = null, asked = asked).channel else null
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
        world.log("$name did not play: notifications only from now on")
        giveUp(WindowStopReason.DID_NOT_PLAY) { notices.stopped(following, gameId) }
        return Move.STOPPED
    }

    private fun moved(channel: LiveChannel, gameId: String, asked: Boolean): Move {
        limits.switched(world.nowMs(), asked)
        // Back in the app meanwhile, the viewer may have chosen another channel already.
        if (isAway || standsOn(channel.key)) arrive(channel.key, gameId)
        return Move.MOVED
    }

    /** Whether the player itself is on that channel, playing or not. */
    private fun standsOn(channelKey: String): Boolean = world.player.let { it.open && it.channelKey == channelKey }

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
                world.stopInWindow(why, closeWindow = !world.notificationsAllowed())
            }
        }
    }

    private fun arrive(channelKey: String, gameId: String) {
        world.picked = channelKey to gameId
        follow.expect(channelKey)
        follow.arrivedAway(gameId)
        arrived(channelKey, gameId)
    }

    private suspend fun tooMany(channel: LiveChannel, gameId: String): Move {
        // Back in the app meanwhile, the player stays on the refused channel: Follow the action names that game too.
        // Away, it goes back to the last channel that played, and Follow stays with that one's game.
        if (!isAway && standsOn(channel.key)) arrive(channel.key, gameId)
        // Back in the app already: this is not for the next time it is left, and the player there shows the error.
        if (world.awaySinceMs == null) return Move.STOPPED
        limits.tooMany()
        world.log("Too many connections: no more switches until the app is open again")
        // The old channel is gone, and a late start of the new one could cost another device its stream.
        giveUp(WindowStopReason.TOO_MANY) { notices.tooMany(gameId) }
        return Move.STOPPED
    }

    private suspend fun channelsOf(gameId: String): List<LiveChannel> =
        picker.channels(gameId, failed.failed(gameId, world.nowMs()))

    /** Whose stream the window holds; null when nothing plays: then every stream in use there is someone else's. */
    private suspend fun holding(): StreamProvider? =
        awayHolds(world.windowPlays(), playingKey()?.let(picker::channel)?.let(streams::providerOf) ?: streams.playing())

    /**
     * As before every automatic switch: at most two providers asked, never into or out of a recording's, and never one
     * where it could cost another device its stream. [asked]: the viewer pressed, see [pickAsked].
     */
    private suspend fun pick(name: String, channels: List<LiveChannel>, holds: StreamProvider?, asked: Boolean): Pick {
        if (channels.isEmpty()) return Pick(null, CardsNotice.NO_CHANNEL_FOR_GAME)
        val now = world.nowMs()
        val open = channels.filter { !follow.isLimited(streams.providerOf(it), now) }
        if (open.isEmpty()) return Pick(null, CardsNotice.STAYED_STREAMS_IN_USE)
        val recording = streams.recording()
        val free = open.filter { streams.providerOf(it) !in recording }
        if (free.isEmpty() || (holds != null && holds in recording)) return Pick(null, CardsNotice.RECORDING_RUNNING)
        if (asked) return pickAsked(free, holds)
        val first = streams.providerOf(free.first())
        val others = free.map(streams::providerOf).filter { it != first }
        // The provider that plays already before another: a switch inside it takes nobody's place.
        val second = others.firstOrNull { it == holds } ?: others.firstOrNull()
        val look = streams.look(holds, PROVIDERS_ASKED)
        var full = false
        val untold = ArrayList<LiveChannel>()
        for (provider in listOfNotNull(first, second)) {
            val decision = look.decide(provider)
            val channel = free.first { streams.providerOf(it) == provider }
            if (decision.verdict != StreamVerdict.BLOCKED) return Pick(channel, counted = holds)
            if (decision.reason == StreamBlock.PROVIDER_FULL) full = true else untold += channel
        }
        untold.forEach { world.log(streamsUntoldLine(streams.position(it), name)) }
        return Pick(null, if (full) CardsNotice.STAYED_STREAMS_IN_USE else CardsNotice.STAYED_STREAMS_UNKNOWN)
    }

    /**
     * The viewer's own press: a provider with room, the one held already first; else one that doesn't tell its count; never
     * one known to be full by other devices. "Full" by the stream this phone has just closed there says nothing of others.
     */
    private suspend fun pickAsked(free: List<LiveChannel>, holds: StreamProvider?): Pick {
        val providers = free.map(streams::providerOf).distinct().sortedByDescending { it == holds }
        // Each one once: one that wasn't asked would pass for one that doesn't tell.
        val look = streams.look(holds, providers.size)
        var untold: LiveChannel? = null
        for (provider in providers) {
            val decision = look.decide(provider)
            val channel = free.first { streams.providerOf(it) == provider }
            // Only a count that was read with our own stream in it is wrong once that stream is lost.
            if (decision.verdict != StreamVerdict.BLOCKED) {
                return Pick(channel, counted = holds.takeIf { provider == holds && look.isCounted(provider) })
            }
            if (untold == null && (decision.reason == StreamBlock.COUNT_UNKNOWN || streams.lookAgainAt(provider) != null)) untold = channel
        }
        return untold?.let { Pick(it) } ?: Pick(null, CardsNotice.STAYED_STREAMS_IN_USE)
    }

    /** REFUSED also when something came in the way since the provider was asked. [counted]: whose stream was ours then. */
    private suspend fun open(gameId: String, channel: LiveChannel, asked: Boolean, counted: StreamProvider?): WindowSwitchResult {
        val old = holding()
        if (!awayStillHeld(counted, old)) {
            world.log("The stream was lost: no switch")
            return WindowSwitchResult.REFUSED
        }
        if (!liveWindow || !isLive(gameId)) return WindowSwitchResult.REFUSED
        if (!asked && (!follow.mayLeave || world.locked || world.lowPower)) return WindowSwitchResult.REFUSED
        val pickedBefore = world.picked
        val picked = channel.key to gameId
        world.log("Going from ${follow.gameId?.let(::nameOf).orEmpty()} to ${nameOf(gameId)} on ${channel.name}")
        follow.expect(channel.key)
        world.picked = picked
        var result = WindowSwitchResult.FAILED
        try {
            result = world.switchInWindow(channel.key, eventOf(gameId)?.title)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Counts as a channel that didn't play.
        } finally {
            if (result != WindowSwitchResult.OK) {
                follow.notMoved()
                if (world.picked == picked) world.picked = pickedBefore
            }
        }
        if (result == WindowSwitchResult.REFUSED) return result
        // Its stream has just gone, and the provider may count it a little longer.
        old?.let(streams::left)
        val provider = streams.providerOf(channel)
        if (result != WindowSwitchResult.OK) streams.left(provider)
        if (result == WindowSwitchResult.FAILED) failed.mark(gameId, channel.key, world.nowMs())
        if (result == WindowSwitchResult.TOO_MANY) follow.limit(provider, world.nowMs())
        return result
    }

    // ---- Games ----

    private fun eventOf(gameId: String): SportsEvent? = world.events.firstOrNull { it.id == gameId }

    private fun isLive(gameId: String): Boolean = eventOf(gameId)?.state == GameState.LIVE

    private fun nameOf(game: CardGame): String = awayNames(game, SportsCatalog.league(game.leagueId)?.sport?.homeFirst == true)

    private fun nameOf(gameId: String): String {
        val event = eventOf(gameId) ?: return ""
        val game = event.toCardGame() ?: return event.title
        return nameOf(game)
    }

    companion object {
        private const val PROVIDERS_ASKED = 2
        private const val STATE_EVERY_MS = 60_000L
        private const val STATE_AGAIN_MS = 10 * 60_000L

        /** Switched on, and iOS allows it. */
        val notificationsOn: Boolean
            get() = SportsRepository.settings.value.goalNotificationsAway && GameAlerts.notificationsAllowed()
    }
}
