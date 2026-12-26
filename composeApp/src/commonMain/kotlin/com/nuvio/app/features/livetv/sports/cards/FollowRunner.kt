package com.nuvio.app.features.livetv.sports.cards

import com.nuvio.app.features.livetv.data.StreamProvider
import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.livetv.model.LiveTvClock
import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.SportsLive
import com.nuvio.app.features.livetv.sports.SportsRepository
import com.nuvio.app.features.player.PlayerFailure
import com.nuvio.app.features.player.PlayerKind
import com.nuvio.app.features.player.PlayerSeam
import com.nuvio.app.features.player.PlayerSeamState
import com.nuvio.app.features.player.PlayerSwitchResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job

/**
 * Follow the action: which game plays, when it moves on, and what stops it. The rules are in FollowAction.kt and
 * FollowMoves.kt; this class asks the provider, drives the player and keeps what belongs to one run.
 *
 * Everything runs on [scope]'s one thread. A switch takes seconds and the viewer may act meanwhile, so each one looks
 * again right before it touches the player, and after every wait checks that its run ([session]) is still the one.
 */
internal class FollowRunner(
    private val scope: CoroutineScope,
    private val picker: CardChannelPicker,
    private val streams: CardStreams,
    private val failed: FailedPicks<String>,
    private val lastEventAt: () -> Map<String, Long>,
    /** Whether a league's scores can be trusted now, see [LeagueFreshness]. */
    private val isReady: (leagueId: String) -> Boolean,
    private val notice: (CardsNotice) -> Unit,
    private val changed: () -> Unit
) {
    /** One run, from the first channel until it ends. */
    private class Session(val leagues: Set<String>, var gameId: String, val channel: FollowChannel, var playerSession: Int) {
        val state = FollowState()
        val streak = FailureStreak<String>()
        val quiet = FollowQuiet()
        /** Providers that said "too many connections", until when they are left alone. */
        val limitedUntil = HashMap<StreamProvider, Long>()
        var previousGameId: String? = null
        var left: List<String> = emptyList()
        var staying = false
        var viewerMoving = false
        /** The player is being switched right now. */
        var switching = false
        /** The game an automatic switch is going to, and since when. */
        var movingTo: Pair<String, Long>? = null
        var blockedUntil = 0L
        /** Blocked because of the provider's streams: new events don't end that, or each would ask the provider again. */
        var streamsBlockedUntil = 0L
        /** When the followed game was first seen to be over. */
        var endedAt: Long? = null
        /** The start [followFallbackEvent] made up, waiting because the followed game ended. */
        var fallback: CardEvent? = null
        /** When its channel stopped with an error; null while it plays. */
        var channelFailedAt: Long? = null
        val channelFailed: Boolean get() = channelFailedAt != null
        var recordingTold = false
        /** When it came to its game, or began on it. */
        var arrivedAt: Long? = null
        var nothingElseTold = false
        var stayTold: Pair<CardsNotice, Long>? = null
    }

    /** A channel handed out by [prepare]: Follow the action begins once the player reports it. */
    private class Start(val leagues: Set<String>, val gameId: String, val channelKey: String, val until: Long)

    private enum class Outcome { DONE, NO_CHANNEL, BLOCKED, FAILED, LATER }

    private var session: Session? = null
    private var start: Start? = null
    /** The page may open the player again on the channel that plays already: that isn't another viewing. */
    private var openingUntil = 0L
    private var preparing: Set<String> = emptySet()
    private var prepareNumber = 0
    private var moveJob: Job? = null
    private val names = HashMap<String, GameName>()

    val isOn: Boolean get() = session != null
    val isWanted: Boolean get() = session != null || start != null || preparing.isNotEmpty()
    val isStaying: Boolean get() = session?.staying == true

    /** The leagues to keep fresh: its own, and that of the game a tapped card went to. */
    fun leagues(): Set<String> = preparing + start?.leagues.orEmpty() + session?.leagues.orEmpty() +
        listOfNotNull(session?.gameId?.let(::eventOf)?.leagueId)

    /** The leagues whose action it goes to itself, so they make no cards. None while it stays where it is. */
    fun leaguesRun(): Set<String> = session?.takeUnless { it.staying }?.leagues.orEmpty()

    fun shown(): FollowShown? {
        val s = session ?: return null
        val moving = s.movingTo
        val pending = s.state.pending?.takeIf { it.gameId != s.gameId }
        // While the provider has no room the line promises nothing.
        val next = moving?.first
            ?: if (pending != null) pending.gameId.takeIf { LiveTvClock.nowMs() >= s.streamsBlockedUntil } else s.quiet.nextGameId
        return FollowShown(
            game = nameOf(s.gameId),
            next = if (s.staying) null else next?.let(::nameOf),
            switchAtMs = when {
                s.staying || next == null -> null
                moving != null -> moving.second
                pending == null -> s.quiet.switchAtMs
                else -> maxOf(s.state.allowedAtMs, s.blockedUntil)
            },
            staying = s.staying,
            held = !s.staying && next == null && pending != null
        )
    }

    // ---- Games ----

    private fun eventOf(id: String): SportsEvent? = SportsRepository.undelayedEvents.value.firstOrNull { it.id == id }

    private fun isLive(id: String): Boolean = eventOf(id)?.state == GameState.LIVE

    /** A game keeps its last known name when the feed drops it. */
    private fun nameOf(id: String): GameName? {
        eventOf(id)?.let { names[id] = GameName(it.id, it.leagueId, it.title, it.away?.team?.abbr, it.home?.team?.abbr) }
        return names[id]
    }

    private fun mayFollow(game: CardGame): Boolean = game.sportKey != "racing" || game.raceSession

    private fun allowedLeagues(leagues: Set<String>): Set<String> {
        val settings = SportsRepository.settings.value
        val shown = leagues - settings.hiddenLeagues
        return if (settings.followOnlyMyLeagues) shown intersect SportsRepository.followedLeagueIds() else shown
    }

    private fun liveGames(leagues: Set<String>): List<CardGame> {
        val allowed = allowedLeagues(leagues)
        return SportsRepository.undelayedEvents.value
            .filter { it.state == GameState.LIVE && it.leagueId in allowed }
            .mapNotNull { it.toCardGame() }
            .filter(::mayFollow)
    }

    private fun liveGamesWithChannel(s: Session): List<CardGame> {
        val now = LiveTvClock.nowMs()
        return liveGames(s.leagues).filter { picker.hasSure(it.id, failed.failed(it.id, now)) }
    }

    // ---- Starting ----

    /** [freshen] waits until the scores of the leagues asked for were read. */
    suspend fun prepare(leagueIds: Set<String>, force: Boolean, freshen: suspend () -> Unit): FollowStart {
        val number = ++prepareNumber
        start = null
        preparing = leagueIds.toSet()
        try {
            freshen()
            val answer = firstChannel(leagueIds, force) { number == prepareNumber }
            if (number != prepareNumber) return FollowStart.Cancelled
            if (answer is FollowStart.Play) {
                val now = LiveTvClock.nowMs()
                start = Start(leagueIds.toSet(), answer.eventId, answer.channelKey, now + OPEN_WAIT_MS)
                openingUntil = now + OPEN_WAIT_MS
                // The player knows which game this is, as when it is opened from the game's page.
                SportsLive.picked.value = answer.channelKey to answer.eventId
                onPlayer(PlayerSeam.state.value, now)
            }
            return answer
        } finally {
            if (number == prepareNumber) preparing = emptySet()
            changed()
        }
    }

    private suspend fun firstChannel(leagueIds: Set<String>, force: Boolean, stillWanted: () -> Boolean): FollowStart {
        val order = followStartOrder(liveGames(leagueIds), lastEventAt())
        if (order.isEmpty()) return FollowStart.NoLiveGame
        val player = PlayerSeam.state.value
        val open = player.channelKey?.takeIf { player.open && player.kind == PlayerKind.LIVE }
        val watched = open?.let { SportsRepository.liveGameOn(it)?.event?.id }
        // The game that plays already comes first, on its own channel: nothing has to be opened.
        if (watched != null && open != null && order.any { it.id == watched } && picker.channels(watched).any { it.key == open }) {
            return FollowStart.Play(open, watched)
        }
        if (order.none { picker.hasSure(it.id) }) {
            order.take(START_SEARCHES).firstOrNull { game -> eventOf(game.id)?.let { picker.search(it) } == true }
                ?: return FollowStart.NoChannel
        }
        val look = streams.look(streams.playing(), START_ASKS)
        var found = false
        var full = false
        val justLeft = LinkedHashMap<StreamProvider, Long>()
        for (game in order) {
            val now = LiveTvClock.nowMs()
            val channels = picker.channels(game.id, failed.failed(game.id, now)).ifEmpty { picker.channels(game.id) }
            // One channel per provider: its other channels get the same answer.
            for (channel in channels.distinctBy(streams::providerOf)) {
                found = true
                if (force) return FollowStart.Play(channel.key, game.id)
                val provider = streams.providerOf(channel)
                val decision = look.decide(provider)
                if (decision.verdict != StreamVerdict.BLOCKED) return FollowStart.Play(channel.key, game.id)
                if (decision.reason == StreamBlock.PROVIDER_FULL) {
                    full = true
                    streams.lookAgainAt(provider)?.let { justLeft[provider] = it }
                }
            }
        }
        if (!found) return FollowStart.NoChannel
        if (justLeft.isNotEmpty()) {
            // "Full" by the stream the viewer has just closed, perhaps: the question waits until the count can be trusted.
            lookAgainForRoom(justLeft, LiveTvClock::nowMs, stillWanted) { provider ->
                val decision = streams.look(streams.playing(), asks = 1, again = true).decide(provider)
                if (decision.verdict == StreamVerdict.BLOCKED || !stillWanted()) null else playOn(provider, leagueIds)
            }?.let { return it }
            if (liveGames(leagueIds).isEmpty()) return FollowStart.NoLiveGame
        }
        return FollowStart.StreamsTaken(unknown = !full)
    }

    /** The best game that is live now with a channel of [provider] that may be opened now. */
    private suspend fun playOn(provider: StreamProvider, leagueIds: Set<String>): FollowStart.Play? {
        for (game in followStartOrder(liveGames(leagueIds), lastEventAt())) {
            val channels = picker.channels(game.id, failed.failed(game.id, LiveTvClock.nowMs())).ifEmpty { picker.channels(game.id) }
            val channel = channels.firstOrNull { streams.providerOf(it) == provider } ?: continue
            if (isLive(game.id)) return FollowStart.Play(channel.key, game.id)
        }
        return null
    }

    fun cancelStart() {
        prepareNumber++
        preparing = emptySet()
        start = null
        changed()
    }

    private fun begin(s: Start, player: PlayerSeamState, now: Long) {
        moveJob?.cancel()
        start = null
        session = Session(s.leagues, s.gameId, FollowChannel(s.channelKey, PlayerSeam.viewerChanges), player.session)
            .also {
                it.arrivedAt = now
                it.state.start(s.gameId, now)
            }
        changed()
    }

    // ---- What the player reports ----

    fun onPlayer(player: PlayerSeamState, now: Long) {
        val waiting = start
        if (waiting != null) {
            if (player.open && player.kind == PlayerKind.LIVE && player.channelKey == waiting.channelKey) {
                begin(waiting, player, now)
            } else if (now >= waiting.until) {
                start = null
                changed()
            }
        }
        val s = session ?: return
        val opening = now < openingUntil
        if (!player.open) {
            if (!opening) end(null)
            return
        }
        // Between two players nothing is known yet.
        val kind = player.kind ?: return
        val key = player.channelKey
        if (player.session != s.playerSession) {
            if (!opening || key != s.channel.key) {
                if (!opening || key != null) end(CardsNotice.FOLLOW_ENDED)
                return
            }
            s.playerSession = player.session
        }
        if (kind != PlayerKind.LIVE || key == null) {
            end(CardsNotice.FOLLOW_ENDED)
            return
        }
        if (s.channel.report(key, PlayerSeam.viewerChanges, now) == ChannelReport.VIEWER) {
            end(CardsNotice.FOLLOW_ENDED)
            return
        }
        // The error reaches the player's state a moment after the failure itself.
        if (player.busy == null && s.channelFailedAt?.let { now - it > FAILURE_SETTLE_MS } == true) s.channelFailedAt = null
    }

    fun onFailure(failure: PlayerFailure, now: Long) {
        val s = session ?: return
        if (s.channel.report(failure.channelKey, PlayerSeam.viewerChanges, now) == ChannelReport.VIEWER || failure.channelKey != s.channel.key) return
        val streak = s.streak.record(now, s.gameId, failure.channelKey)
        if (streak != null) {
            // Three in a minute: not these channels are to blame, but the network or the provider.
            streak.forEach { (game, channel) -> failed.forgive(game, channel) }
            end(CardsNotice.FOLLOW_ENDED)
            return
        }
        picker.channel(failure.channelKey)?.let(streams::providerOf)?.let { provider ->
            // Its stream has just gone, and the provider may count it a little longer.
            streams.left(provider)
            if (failure.connectionLimit == true) s.limitedUntil[provider] = now + LIMIT_MS
        }
        s.channelFailedAt = now
        s.blockedUntil = 0L
        s.streamsBlockedUntil = 0L
        notice(CardsNotice.CHANNEL_FAILED)
    }

    fun end(why: CardsNotice?) {
        if (session == null) return
        session = null
        moveJob?.cancel()
        moveJob = null
        names.clear()
        if (why != null) notice(why)
        changed()
    }

    // ---- Moving on by itself ----

    /** A start or a score, of any league: ones outside its own don't count. */
    fun onEvent(event: CardEvent) {
        val s = session ?: return
        if (s.staying || (event.kind != CardKind.START && event.kind != CardKind.SCORE)) return
        if (event.leagueId !in allowedLeagues(s.leagues) || !mayFollow(event.game)) return
        if (picker.hasSure(event.gameId)) {
            take(s, event)
            return
        }
        val game = eventOf(event.gameId) ?: return
        scope.launchSafely { if (picker.search(game) && session === s && !s.staying && isLive(game.id)) take(s, event) }
    }

    private fun take(s: Session, event: CardEvent) {
        val now = LiveTvClock.nowMs()
        if (event.gameId != s.gameId) s.quiet.restart()
        val handed = s.state.onEvent(event, now)
        if (handed != null) {
            if (now >= s.streamsBlockedUntil) s.blockedUntil = 0L
            if (moveJob?.isActive == true || moveNow(s, now) == FollowMove.NOT_NOW) {
                s.state.release()
                s.state.queueIfEmpty(handed)
            } else {
                move(s, handed, now)
            }
        }
        changed()
    }

    private fun moveNow(s: Session, now: Long): FollowMove =
        if (s.viewerMoving || s.channel.viewerIsChoosing(PlayerSeam.viewerChanges, now)) FollowMove.NOT_NOW
        else PlayerSeam.state.value.let { followMoveNow(it.busy, s.channelFailed, s.staying, now, s.blockedUntil, it.viewerPaused) }

    fun tick(player: PlayerSeamState, now: Long) {
        onPlayer(player, now)
        val s = session ?: return
        noteEnd(s, now)
        if (s.staying || !SportsRepository.settings.value.followQuietMoves) s.quiet.restart()
        if (s.staying) return
        dropStale(s, now)
        if (moveJob?.isActive == true) {
            s.quiet.hold(now)
            return
        }
        val move = moveNow(s, now)
        if (move == FollowMove.NOT_NOW) {
            s.quiet.hold(now)
            return
        }
        if (s.channelFailed) {
            s.quiet.hold(now)
            // Without an error on screen the channel may just be playing again (see onPlayer).
            if (move == FollowMove.AFTER_FAILURE) recover(s)
            return
        }
        // The video runs behind the feed: the end of the game on screen shows first.
        val ended = s.endedAt?.let { now >= it + SportsRepository.settings.value.scoreDelaySeconds * 1_000L } == true
        if (ended && s.state.pending == null) queueFallback(s, now)
        val waiting = s.state.tick(now)
        if (waiting != null) move(s, waiting, now) else tickQuiet(s, now)
    }

    /** Nothing is in the way of a move after a quiet time, and nothing that comes before it waits. */
    private fun mayMoveQuietly(s: Session, now: Long): Boolean =
        SportsRepository.settings.value.followQuietMoves && s.endedAt == null && !s.channelFailed && s.state.pending == null &&
            moveNow(s, now) == FollowMove.FREE && eventOf(s.gameId)?.toCardGame()?.let { followLateWindow(it) } != true

    /** After a quiet time without another game's start or score the next game is announced, and then it goes there. */
    private fun tickQuiet(s: Session, now: Long) {
        if (!mayMoveQuietly(s, now)) {
            s.quiet.hold(now)
            return
        }
        s.quiet.count(now)
        if (!s.quiet.mayAnnounce && !s.quiet.isOver) return
        val order = followNextOrder(liveGamesWithChannel(s), lastEventAt(), s.gameId, s.left).map { it.id }
        val announced = s.quiet.nextGameId
        if (order.isEmpty()) {
            s.quiet.restart()
        } else if (announced == null) {
            s.quiet.announce(order.first(), now)
        } else if (announced in order) {
            moveQuietly(s, (listOf(announced) + order).distinct().take(NEXT_TRIES), now)
        } else {
            // Over or without a channel by now: another game is announced first.
            s.quiet.hold(now)
        }
    }

    /** No place is reserved in the state for it: a score that arrives meanwhile waits there and calls this move off. */
    private fun moveQuietly(s: Session, order: List<String>, now: Long) {
        s.movingTo = order.first() to now
        changed()
        moveJob = scope.launchSafely {
            // Why a game was refused is said only when the player stays: the next one may work.
            val refusals = ArrayList<() -> Unit>()
            for (gameId in order) {
                s.movingTo = gameId to now
                changed()
                val outcome = attempt(s, gameId, tell = { refusals.add(it) }) { mayMoveQuietly(s, LiveTvClock.nowMs()) }
                if (session !== s) return@launchSafely
                if (outcome == Outcome.DONE) s.state.moveTo(gameId, LiveTvClock.nowMs())
                if (outcome == Outcome.BLOCKED) {
                    // Nobody waits for this game: the next one may be on another provider, and a score may not be held back by it.
                    s.blockedUntil = 0L
                    s.streamsBlockedUntil = 0L
                } else if (outcome != Outcome.NO_CHANNEL) {
                    refusals.clear()
                    break
                }
            }
            s.movingTo = null
            // Not either when a score came meanwhile, which moves next.
            if (mayMoveQuietly(s, LiveTvClock.nowMs())) refusals.firstOrNull()?.invoke()
            s.quiet.restart()
            changed()
        }
    }

    /** Over, or gone from the list of games and not back within [GONE_MS]. */
    private fun noteEnd(s: Session, now: Long) {
        val state = eventOf(s.gameId)?.state
        s.endedAt = when (state) {
            GameState.LIVE, GameState.PRE -> null
            null -> s.endedAt ?: (now + GONE_MS)
            else -> minOf(s.endedAt ?: now, now)
        }
    }

    /** A waiting switch whose game ended, or whose score is no news any more. */
    private fun dropStale(s: Session, now: Long) {
        val pending = s.state.pending ?: return
        val event = eventOf(pending.gameId)
        val gone = event == null || (event.state != GameState.LIVE && isReady(event.leagueId)) || event.leagueId in SportsRepository.settings.value.hiddenLeagues
        if (!gone && now - pending.atMs <= PENDING_KEEP_MS) return
        s.state.dropPending(pending)
        changed()
    }

    private fun queueFallback(s: Session, now: Long) {
        val next = followFallbackEvent(liveGamesWithChannel(s), s.gameId, lastEventAt(), now)
        if (next == null) {
            if (!s.nothingElseTold) notice(CardsNotice.NO_OTHER_LIVE_GAME)
            s.nothingElseTold = true
            s.blockedUntil = now + RETRY_MS
            return
        }
        s.nothingElseTold = false
        s.state.queueIfEmpty(next)
        s.fallback = next
        changed()
    }

    /** [event] was handed out by the state, its place reserved: make the switch, or give the place back. */
    private fun move(s: Session, event: CardEvent, now: Long) {
        s.movingTo = event.gameId to now
        changed()
        moveJob = scope.launchSafely {
            val outcome = attempt(s, event.gameId)
            if (session !== s) return@launchSafely
            s.movingTo = null
            if (outcome == Outcome.DONE) {
                s.state.switched()
            } else {
                s.state.release()
                // Without a channel there is nothing to wait for.
                if (outcome != Outcome.NO_CHANNEL && !s.staying) s.state.queueIfEmpty(event)
                if (outcome == Outcome.NO_CHANNEL && s.endedAt != null) s.blockedUntil = LiveTvClock.nowMs() + RETRY_MS
            }
            changed()
        }
    }

    /** The channel failed: another one of the same game, else another game, the one before first. */
    private fun recover(s: Session) {
        s.movingTo = null
        moveJob = scope.launchSafely {
            val others = followStartOrder(liveGamesWithChannel(s).filter { it.id != s.gameId }, lastEventAt()).map { it.id }
            val previous = s.previousGameId?.takeIf { it in others }
            val order = (listOfNotNull(s.gameId.takeIf { s.endedAt == null }, previous) + others).distinct().take(RECOVER_GAMES)
            var outcome = Outcome.NO_CHANNEL
            for (gameId in order) {
                outcome = attempt(s, gameId)
                if (session !== s) return@launchSafely
                if (outcome == Outcome.DONE) {
                    s.state.moveTo(gameId, LiveTvClock.nowMs())
                    changed()
                    return@launchSafely
                }
                // Only a game without a channel left leads to the next one: a full provider stays full.
                if (outcome != Outcome.NO_CHANNEL) break
            }
            if (outcome == Outcome.NO_CHANNEL) s.blockedUntil = LiveTvClock.nowMs() + RETRY_MS
            changed()
        }
    }

    /** [automatic], where an unexpected error counts as "not now", so a reserved place is always given back. */
    private suspend fun attempt(
        s: Session,
        gameId: String,
        tell: (() -> Unit) -> Unit = { it() },
        still: () -> Boolean = { true }
    ): Outcome = try {
        automatic(s, gameId, tell, still)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        s.blockedUntil = LiveTvClock.nowMs() + RETRY_MS
        Outcome.BLOCKED
    }

    /**
     * One switch by itself to [gameId]: at most two providers asked, never into a recording's provider, and never when it
     * could cost another device its stream. [still] is asked right before the player is touched: false calls it off.
     * [tell] gets the notice of a refusal, to show it now or later.
     */
    private suspend fun automatic(s: Session, gameId: String, tell: (() -> Unit) -> Unit, still: () -> Boolean): Outcome {
        val asked = LiveTvClock.nowMs()
        s.limitedUntil.values.removeAll { it <= asked }
        val channels = picker.channels(gameId, failed.failed(gameId, asked)).filter { streams.providerOf(it) !in s.limitedUntil }
        if (channels.isEmpty()) return Outcome.NO_CHANNEL
        val playing = streams.playing()
        val recording = streams.recording()
        val free = channels.filter { streams.providerOf(it) !in recording }
        if (free.isEmpty() || (playing != null && playing in recording)) {
            tell {
                if (!s.recordingTold) notice(CardsNotice.RECORDING_RUNNING)
                s.recordingTold = true
            }
            s.blockedUntil = LiveTvClock.nowMs() + RETRY_MS
            return Outcome.BLOCKED
        }
        s.recordingTold = false
        // After a failure the phone holds no stream any more: someone else may have taken its place.
        val holds = playing.takeUnless { s.channelFailed }
        val look = streams.look(holds, SWITCH_ASKS)
        val first = free.first()
        val firstProvider = streams.providerOf(first)
        val decision = look.decide(firstProvider)
        var chosen: LiveChannel = first
        if (decision.verdict == StreamVerdict.BLOCKED) {
            val elsewhere = free.filter { streams.providerOf(it) != firstProvider }
            // The provider that plays already first: a switch inside it takes nobody's place.
            val second = elsewhere.firstOrNull { streams.providerOf(it) == holds } ?: elsewhere.firstOrNull()
                ?: return blocked(s, listOf(firstProvider to decision), tell)
            val secondProvider = streams.providerOf(second)
            val other = look.decide(secondProvider)
            if (other.verdict == StreamVerdict.BLOCKED) return blocked(s, listOf(firstProvider to decision, secondProvider to other), tell)
            chosen = second
        }
        val now = LiveTvClock.nowMs()
        val move = moveNow(s, now)
        if (session !== s || move == FollowMove.NOT_NOW || !still()) return Outcome.LATER
        if (!isLive(gameId)) return Outcome.NO_CHANNEL
        val from = s.gameId
        val outcome = switch(s, gameId, chosen, automatic = move == FollowMove.FREE)
        if (outcome == Outcome.DONE) s.left = followLeftAfter(s.left, from, gameId)
        if (outcome == Outcome.DONE && chosen !== first) notice(CardsNotice.SKIPPED_TO_OTHER_PROVIDER)
        return outcome
    }

    private fun blocked(s: Session, answers: List<Pair<StreamProvider, StreamDecision>>, tell: (() -> Unit) -> Unit): Outcome {
        val now = LiveTvClock.nowMs()
        // "Full" by our own stream that has just closed, perhaps: one more look a little later, and nothing said yet.
        val again = answers.filter { it.second.reason == StreamBlock.PROVIDER_FULL }.mapNotNull { streams.lookAgainAt(it.first) }.minOrNull()
        if (again != null) {
            s.blockedUntil = again
            s.streamsBlockedUntil = again
            return Outcome.BLOCKED
        }
        s.blockedUntil = now + RETRY_MS
        s.streamsBlockedUntil = s.blockedUntil
        val why = if (answers.any { it.second.reason == StreamBlock.PROVIDER_FULL }) CardsNotice.STAYED_STREAMS_IN_USE
        else CardsNotice.STAYED_STREAMS_UNKNOWN
        tell {
            val told = s.stayTold
            if (told == null || told.first != why || now - told.second >= SAY_AGAIN_MS) {
                s.stayTold = why to now
                notice(why)
            }
        }
        return Outcome.BLOCKED
    }

    private suspend fun switch(s: Session, gameId: String, channel: LiveChannel, automatic: Boolean): Outcome {
        val pickedBefore = SportsLive.picked.value
        val picked = channel.key to gameId
        val viewerChanges = PlayerSeam.viewerChanges
        s.channel.goTo(channel.key)
        SportsLive.picked.value = picked
        val result = try {
            s.switching = true
            PlayerSeam.switchTo(channel.key, closeFirst = true, automatic = automatic, nowTitle = eventOf(gameId)?.title)
        } catch (e: CancellationException) {
            if (SportsLive.picked.value == picked && PlayerSeam.state.value.channelKey != channel.key) SportsLive.picked.value = pickedBefore
            throw e
        } catch (_: Exception) {
            PlayerSwitchResult.FAILED
        } finally {
            s.switching = false
        }
        if (session !== s) return Outcome.LATER
        if (result != PlayerSwitchResult.OK) {
            s.channel.stayed()
            if (SportsLive.picked.value == picked) SportsLive.picked.value = pickedBefore
            // The viewer chose a channel meanwhile: this one isn't to blame.
            if (PlayerSeam.viewerChanges != viewerChanges) return Outcome.LATER
            val now = LiveTvClock.nowMs()
            if (result != PlayerSwitchResult.FAILED) {
                // Refused although nothing seemed in the way: not again every second.
                s.blockedUntil = now + AFTER_FAILED_MS
                return Outcome.LATER
            }
            // Its link could not be had: the next try takes another channel.
            failed.mark(gameId, channel.key, now)
            s.blockedUntil = now + AFTER_FAILED_MS
            return Outcome.FAILED
        }
        arrived(s, gameId)
        return Outcome.DONE
    }

    private fun arrived(s: Session, gameId: String) {
        if (s.gameId != gameId) s.previousGameId = s.gameId
        s.gameId = gameId
        s.arrivedAt = LiveTvClock.nowMs()
        s.endedAt = null
        s.channelFailedAt = null
        s.blockedUntil = 0L
        s.streamsBlockedUntil = 0L
        s.stayTold = null
        s.quiet.restart()
    }

    // ---- What the viewer asks for ----

    fun stay() {
        val s = session ?: return
        s.staying = true
        s.quiet.restart()
        s.state.pending?.let(s.state::dropPending)
        notice(CardsNotice.STAYING)
        changed()
    }

    fun stop() {
        cancelStart()
        end(CardsNotice.FOLLOW_ENDED)
    }

    /**
     * Runs [action] with the automatic switches held off. One that is still asking a provider is dropped, so a press never
     * waits for that answer; one that is on its way in the player is let finish.
     */
    suspend fun <T> whileViewerMoves(action: suspend () -> T): T {
        val s = session ?: return action()
        s.viewerMoving = true
        try {
            if (s.switching) {
                moveJob?.join()
            } else {
                moveJob?.cancel()
                if (s.movingTo != null) {
                    s.movingTo = null
                    s.state.release()
                }
            }
            return action()
        } finally {
            s.viewerMoving = false
        }
    }

    /** Next game: the viewer's own press, so the 60 seconds and the provider's count don't stop it. */
    suspend fun next() = whileViewerMoves {
        val s = session ?: return@whileViewerMoves
        s.staying = false
        s.quiet.restart()
        val live = liveGames(s.leagues)
        val order = followNextOrder(live.filter { picker.hasSure(it.id) }, lastEventAt(), s.gameId, s.left)
        if (order.isEmpty()) {
            notice(if (live.any { it.id != s.gameId }) CardsNotice.NO_CHANNEL_FOR_GAME else CardsNotice.NO_OTHER_LIVE_GAME)
            changed()
            return@whileViewerMoves
        }
        val from = s.gameId
        for (game in order.take(NEXT_TRIES)) {
            val channel = picker.channels(game.id, failed.failed(game.id, LiveTvClock.nowMs())).firstOrNull() ?: continue
            val warn = streams.usedByOthers(channel)
            if (session !== s) return@whileViewerMoves
            when (switch(s, game.id, channel, automatic = false)) {
                Outcome.DONE -> {
                    moved(s, game.id)
                    s.left = followLeftAfter(s.left, from, game.id)
                    notice(if (warn) CardsNotice.WARN_STREAMS_IN_USE else CardsNotice.GOING_TO_NEXT)
                    changed()
                    return@whileViewerMoves
                }
                Outcome.FAILED -> continue
                else -> {
                    changed()
                    return@whileViewerMoves
                }
            }
        }
        if (session === s) notice(CardsNotice.CHANNEL_FAILED)
        changed()
    }

    private fun moved(s: Session, gameId: String) {
        s.fallback?.let(s.state::dropPending)
        s.fallback = null
        s.state.moveTo(gameId, LiveTvClock.nowMs())
    }

    // A tapped card moves Follow the action along, and the way back brings it back. Both open the channel themselves.

    fun snapshot(playingKey: String?): FollowBefore<String>? {
        val s = session ?: return null
        return followSnapshotForCard(true, moveJob?.isActive == true, playingKey, FollowBefore(s.gameId, s.channel.key))
    }

    /** Before the player is sent to [channelKey], so its report doesn't end the run. */
    fun expect(channelKey: String) {
        session?.channel?.goTo(channelKey)
    }

    fun notMoved() {
        session?.channel?.stayed()
    }

    /** The player went to [gameId] by the viewer's choice; null: to no game, which ends the run. */
    fun movedTo(gameId: String?) {
        val s = session ?: return
        if (gameId == null) {
            end(CardsNotice.FOLLOW_ENDED)
            return
        }
        arrived(s, gameId)
        moved(s, gameId)
        changed()
    }

    // The viewer is in another app and the small window plays: [AwayFollow] decides and switches, this run only moves along.

    val gameId: String? get() = session?.gameId
    val arrivedAtMs: Long? get() = session?.arrivedAt

    /** Its channel plays, and the viewer isn't changing it. */
    val mayLeave: Boolean
        get() {
            val s = session ?: return false
            return !s.staying && !s.channelFailed && !s.viewerMoving && !s.channel.viewerIsChoosing(PlayerSeam.viewerChanges, LiveTvClock.nowMs())
        }

    /** A start or a score it would go to with the app in front, as in [onEvent]. */
    fun wouldGoTo(event: CardEvent): Boolean {
        val s = session ?: return false
        return !s.staying && event.gameId != s.gameId && (event.kind == CardKind.START || event.kind == CardKind.SCORE) &&
            event.leagueId in allowedLeagues(s.leagues) && mayFollow(event.game)
    }

    /** The window went to [gameId]; counted for the order of Next game like a switch by itself. */
    fun arrivedAway(gameId: String) {
        val s = session ?: return
        val from = s.gameId
        movedTo(gameId)
        s.left = followLeftAfter(s.left, from, gameId)
    }

    fun isLimited(provider: StreamProvider, now: Long): Boolean = session?.limitedUntil?.get(provider)?.let { it > now } == true

    fun limit(provider: StreamProvider, now: Long) {
        session?.limitedUntil?.put(provider, now + LIMIT_MS)
    }

    private companion object {
        /** How long the player may take to show the channel a start handed out. */
        const val OPEN_WAIT_MS = 15_000L
        /** After a block nothing is tried again for this long, unless something new happens. */
        const val RETRY_MS = 60_000L
        const val AFTER_FAILED_MS = 10_000L
        const val FAILURE_SETTLE_MS = 3_000L
        /** The same reason for staying is said again only after this long. */
        const val SAY_AGAIN_MS = 5 * 60_000L
        /** A score this old is no reason to move any more. */
        const val PENDING_KEEP_MS = 5 * 60_000L
        const val LIMIT_MS = 5 * 60_000L
        const val GONE_MS = 60_000L
        const val SWITCH_ASKS = 2
        const val START_ASKS = 3
        const val START_SEARCHES = 3
        const val NEXT_TRIES = 3
        const val RECOVER_GAMES = 3
    }
}
