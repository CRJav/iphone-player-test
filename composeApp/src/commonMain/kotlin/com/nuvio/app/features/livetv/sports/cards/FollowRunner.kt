package com.nuvio.app.features.livetv.sports.cards

import com.nuvio.app.features.livetv.data.StreamProvider
import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.SportsCatalog
import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.SportsSettings
import com.nuvio.app.features.player.PlayerFailure
import com.nuvio.app.features.player.PlayerKind
import com.nuvio.app.features.player.PlayerSeamState
import com.nuvio.app.features.player.PlayerSwitchResult
import com.nuvio.app.features.player.WindowKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.withTimeoutOrNull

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
    private val changed: () -> Unit,
    private val world: FollowWorld = AppWorld
) {
    /** One run, from the first channel until it ends. */
    private class Session(val leagues: Set<String>, var gameId: String, val channel: FollowChannel, var playerSession: Int) {
        val state = FollowState()
        val streak = FailureStreak<String>()
        /** The time chosen in the settings comes with every tick, see [useQuietTime]. */
        val quiet = FollowQuiet(SportsSettings.DEFAULT_FOLLOW_QUIET_MINUTES * 60_000L)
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
        /** Why the last try to move was refused; until the next game, or another answer. */
        var refused: FollowHold? = null
        /** No other live game with a channel was found when the quiet time was over. */
        var noOther = false
        var lookAgainAt = 0L
        /** Looks for the channels of other games before they are needed; not again before [searchAt]. */
        var searchJob: Job? = null
        var searchAt = 0L
        /** Why it isn't moving, null while the quiet time counts; since when; and what of that is in the log. */
        var why: FollowHold? = null
        var whySince = 0L
        var loggedWhy: FollowHold? = null
        var recordingTold = false
        /** When it came to its game, or began on it. */
        var arrivedAt: Long? = null
        var nothingElseTold = false
        /** Its game is over, and it waited once for the leagues of the other games to be read. */
        var waitedForReads = false
        var stayTold: Pair<CardsNotice, Long>? = null
        /** What held it for long in the small window, and until when the line says so after the return. */
        var heldAway: Pair<FollowHold, Long>? = null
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
    fun leagues(): Set<String> = allowedLeagues(preparing + start?.leagues.orEmpty() + session?.leagues.orEmpty()) + leagueOnScreen()

    /** The league of the game being followed. */
    fun leagueOnScreen(): Set<String> = setOfNotNull(session?.gameId?.let(::eventOf)?.leagueId)

    /** The leagues whose action it goes to itself, so they make no cards. None while it stays where it is. */
    fun leaguesRun(): Set<String> = session?.takeUnless { it.staying }?.leagues?.let(::allowedLeagues).orEmpty()

    fun shown(): FollowShown? {
        val s = session ?: return null
        s.heldAway?.let { (why, until) ->
            // The game may be over by now, or another one's score waits.
            val holds = why != FollowHold.CLOSE_FINISH || staysForTheEnd
            if (!s.staying && holds && world.nowMs() < until) return FollowShown(nameOf(s.gameId), next = null, switchAtMs = null, staying = false, why = told(why))
        }
        val moving = s.movingTo
        val pending = s.state.pending?.takeIf { it.gameId != s.gameId }
        // While the provider has no room the line promises nothing.
        val next = moving?.first
            ?: if (pending != null) pending.gameId.takeIf { world.nowMs() >= s.streamsBlockedUntil } else s.quiet.nextGameId
        val switchAtMs = when {
            s.staying || next == null -> null
            moving != null -> moving.second
            pending == null -> s.quiet.switchAtMs
            else -> maxOf(s.state.allowedAtMs, s.blockedUntil)
        }
        val why = when {
            s.staying || next != null -> null
            pending != null -> s.refused ?: FollowHold.WAITING
            // It counts again, and the line still says why the last try came to nothing.
            else -> s.why ?: s.refused
        }
        return FollowShown(
            game = nameOf(s.gameId),
            next = if (s.staying) null else next?.let(::nameOf),
            switchAtMs = switchAtMs,
            staying = s.staying,
            why = why?.let(::told),
            quietOverAtMs = if (s.staying || next != null || s.why != null || pending != null) null else s.quiet.overAtMs
        )
    }

    /** With Hide scores on nothing may say that a game is close. */
    fun told(why: FollowHold): FollowHold =
        if (why == FollowHold.CLOSE_FINISH && world.settings.hideScores) FollowHold.WAITING else why

    // ---- Games ----

    private fun eventOf(id: String): SportsEvent? = world.events.firstOrNull { it.id == id }

    private fun isLive(id: String): Boolean = eventOf(id)?.state == GameState.LIVE

    /** A game keeps its last known name when the feed drops it. */
    private fun nameOf(id: String): GameName? {
        eventOf(id)?.let { names[id] = GameName(it.id, it.leagueId, it.title, it.away?.team?.abbr, it.home?.team?.abbr) }
        return names[id]
    }

    private fun mayFollow(game: CardGame): Boolean = game.sportKey != "racing" || game.raceSession

    private fun allowedLeagues(leagues: Set<String>): Set<String> {
        val settings = world.settings
        val shown = leagues - settings.hiddenLeagues
        return if (settings.followOnlyMyLeagues) shown intersect world.followedLeagueIds() else shown
    }

    private fun liveGames(leagues: Set<String>): List<CardGame> {
        val allowed = allowedLeagues(leagues)
        return world.events
            .filter { it.state == GameState.LIVE && it.leagueId in allowed }
            .mapNotNull { it.toCardGame() }
            .filter(::mayFollow)
    }

    /**
     * Whether a league's games are really known: only so many leagues are read, and in one that isn't a game stays "live" long
     * after its end. With the app in front a league that has no scores to read counts too: those games come another way.
     */
    private fun isRead(game: CardGame): Boolean =
        isReady(game.leagueId) || (world.windowKind != WindowKind.AWAY && SportsCatalog.league(game.leagueId)?.espnPath == null)

    /** [isRead] only. In front all of [games] when none is, as just after the start: better one of those than none. */
    private fun readOrAll(games: List<CardGame>): List<CardGame> =
        games.filter(::isRead).ifEmpty { if (world.windowKind == WindowKind.AWAY) emptyList() else games }

    private fun withChannel(games: List<CardGame>): List<CardGame> {
        val now = world.nowMs()
        return games.filter { picker.hasSure(it.id, failed.failed(it.id, now)) }
    }

    private fun liveGamesWithChannel(s: Session): List<CardGame> = withChannel(liveGames(s.leagues).filter(::isRead))

    private fun rank(): FollowRank {
        val follows = world.follows
        return FollowRank(followOrder(world.settings.followOrder)) { cardGameIsFollowed(it, follows) }
    }

    /** The live games besides its own, in the order to go to them, whether a channel is known or not. */
    private fun others(s: Session): List<CardGame> = followNextOrder(readOrAll(liveGames(s.leagues)), lastEventAt(), s.gameId, s.left, rank())

    private fun othersWithChannel(s: Session): List<CardGame> =
        followNextOrder(liveGamesWithChannel(s), lastEventAt(), s.gameId, s.left, rank())

    /**
     * Looks for the channels of the games in [order] that come before the first one with a sure channel, [START_SEARCHES] at
     * most: without this a better game that was never searched would lose to any other that was.
     */
    private suspend fun searchAhead(order: List<CardGame>) {
        var searches = 0
        for (game in order) {
            if (searches >= START_SEARCHES || picker.hasSure(game.id)) return
            if (!picker.maySearch(game.id)) continue
            val event = eventOf(game.id) ?: continue
            searches++
            if (picker.search(event)) return
        }
    }

    /** [searchAhead], waited for [ms] at most: one search can't be stopped halfway, so it goes on by itself. */
    private suspend fun searchAtMost(ms: Long, order: List<CardGame>) {
        val job = scope.launchSafely { searchAhead(order) }
        withTimeoutOrNull(ms) { job.join() }
    }

    /**
     * Before the viewer's own press goes to another game. Mostly done by now, see [searchOthers]: it waits only when no
     * other game is known to have a channel.
     */
    suspend fun searchForPress() {
        val s = session ?: return
        if (othersWithChannel(s).isEmpty()) searchAtMost(NEXT_SEARCH_MS, others(s))
    }

    /** Some time before the other games are needed, and soon after it came to a game, for a press on Next game. */
    private fun searchOthers(s: Session, now: Long) {
        val soon = (world.settings.followQuietMoves && s.quiet.leftMs <= SEARCH_LEAD_MS) || s.endedAt != null
        if (s.searchJob?.isActive == true || now < s.searchAt || !(soon || s.searchAt == 0L)) return
        if (s.arrivedAt?.let { now - it < SEARCH_AFTER_MS } == true && s.endedAt == null) return
        s.searchAt = now + RETRY_MS
        s.searchJob = scope.launchSafely { searchAhead(others(s)) }
    }

    // ---- The log ----

    fun titleOf(gameId: String): String = nameOf(gameId)?.title ?: "a game"

    private fun logName(what: Enum<*>): String = what.name.lowercase().replace('_', ' ')

    /** What holds the next move: for the line at once, for the log once it has lasted a moment, on change only. */
    private fun noteWhy(s: Session, why: FollowHold?, now: Long) {
        if (why != s.why) {
            s.why = why
            s.whySince = now
        }
        if (why == s.loggedWhy || why == FollowHold.WAITING || now - s.whySince < LOG_AFTER_MS) return
        s.loggedWhy = why
        world.log(if (why == null) "Follow: the quiet time counts again on ${titleOf(s.gameId)}" else "Follow: no quiet move from ${titleOf(s.gameId)} now (${logName(told(why))})")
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
                val now = world.nowMs()
                start = Start(leagueIds.toSet(), answer.eventId, answer.channelKey, now + OPEN_WAIT_MS)
                openingUntil = now + OPEN_WAIT_MS
                // The player knows which game this is, as when it is opened from the game's page.
                world.picked = answer.channelKey to answer.eventId
                onPlayer(world.player, now)
            }
            return answer
        } finally {
            if (number == prepareNumber) preparing = emptySet()
            changed()
        }
    }

    private suspend fun firstChannel(leagueIds: Set<String>, force: Boolean, stillWanted: () -> Boolean): FollowStart {
        val order = followStartOrder(liveGames(leagueIds), lastEventAt(), rank())
        if (order.isEmpty()) return FollowStart.NoLiveGame
        val player = world.player
        val open = player.channelKey?.takeIf { player.open && player.kind == PlayerKind.LIVE }
        val watched = open?.let(world::gameOn)
        // The game that plays already comes first, on its own channel: nothing has to be opened.
        if (watched != null && open != null && order.any { it.id == watched } && picker.channels(watched).any { it.key == open }) {
            return FollowStart.Play(open, watched)
        }
        // With a channel at hand the start waits only a moment for one of a better game.
        if (order.any { picker.hasSure(it.id) }) searchAtMost(START_SEARCH_MS, order) else searchAhead(order)
        if (order.none { picker.hasSure(it.id) }) return FollowStart.NoChannel
        val look = streams.look(streams.playing(), START_ASKS)
        var found = false
        var full = false
        val justLeft = LinkedHashMap<StreamProvider, Long>()
        for (game in order) {
            val now = world.nowMs()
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
            lookAgainForRoom(justLeft, world::nowMs, stillWanted) { provider ->
                val decision = streams.look(streams.playing(), asks = 1, again = true).decide(provider)
                if (decision.verdict == StreamVerdict.BLOCKED || !stillWanted()) null else playOn(provider, leagueIds)
            }?.let { return it }
            if (liveGames(leagueIds).isEmpty()) return FollowStart.NoLiveGame
        }
        return FollowStart.StreamsTaken(unknown = !full)
    }

    /** The best game that is live now with a channel of [provider] that may be opened now. */
    private suspend fun playOn(provider: StreamProvider, leagueIds: Set<String>): FollowStart.Play? {
        for (game in followStartOrder(liveGames(leagueIds), lastEventAt(), rank())) {
            val channels = picker.channels(game.id, failed.failed(game.id, world.nowMs())).ifEmpty { picker.channels(game.id) }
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
        session = Session(s.leagues, s.gameId, FollowChannel(s.channelKey, world.viewerChanges), player.session)
            .also {
                it.arrivedAt = now
                it.state.start(s.gameId, now)
            }
        world.log("Follow: started on ${titleOf(s.gameId)}, ${allowedLeagues(s.leagues).size} leagues")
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
        if (s.channel.report(key, world.viewerChanges, now) == ChannelReport.VIEWER) {
            end(CardsNotice.FOLLOW_ENDED)
            return
        }
        // The error reaches the player's state a moment after the failure itself.
        if (player.busy == null && s.channelFailedAt?.let { now - it > FAILURE_SETTLE_MS } == true) s.channelFailedAt = null
    }

    fun onFailure(failure: PlayerFailure, now: Long) {
        val s = session ?: return
        if (s.channel.report(failure.channelKey, world.viewerChanges, now) == ChannelReport.VIEWER || failure.channelKey != s.channel.key) return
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
        world.log("Follow: the channel of ${titleOf(s.gameId)} stopped" + if (failure.connectionLimit == true) " (too many connections)" else "")
        s.channelFailedAt = now
        s.blockedUntil = 0L
        s.streamsBlockedUntil = 0L
        notice(CardsNotice.CHANNEL_FAILED)
    }

    fun end(why: CardsNotice?) {
        val s = session ?: return
        world.log("Follow: ended on ${titleOf(s.gameId)}" + if (why == null) "" else " (${logName(why)})")
        s.searchJob?.cancel()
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

    /**
     * A basket for Follow alone ([CardEvent.followOnly]) while the followed game is in such a close finish itself: ignored, or
     * two of those games would swap every minute. A start or any other score still moves it.
     */
    private fun ignores(s: Session, event: CardEvent): Boolean =
        event.followOnly && isLive(s.gameId) && eventOf(s.gameId)?.toCardGame()?.let(::nbaCloseFinish) == true

    private fun take(s: Session, event: CardEvent) {
        if (ignores(s, event)) return
        val now = world.nowMs()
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
        if (s.viewerMoving || s.channel.viewerIsChoosing(world.viewerChanges, now)) FollowMove.NOT_NOW
        else world.player.let { followMoveNow(it.busy, s.channelFailed, s.staying, now, s.blockedUntil, it.viewerPaused) }

    fun tick(player: PlayerSeamState, now: Long) {
        onPlayer(player, now)
        val s = session ?: return
        useQuietTime(s)
        noteEnd(s, now)
        if (s.staying || !world.settings.followQuietMoves) s.quiet.restart()
        if (s.staying) return
        dropStale(s, now)
        searchOthers(s, now)
        if (moveJob?.isActive == true) {
            s.quiet.hold(now)
            return
        }
        val hold = quietHold(s, now)
        // Behind the controls the time counts, so the line has a reason only once the time is over.
        val shown = if (hold != FollowHold.CONTROLS_OPEN || s.quiet.mayAnnounce) hold else null
        noteWhy(s, shown ?: FollowHold.NO_OTHER_GAME.takeIf { s.noOther && s.quiet.mayAnnounce }, now)
        val move = moveNow(s, now)
        if (move == FollowMove.NOT_NOW) {
            if (hold == FollowHold.CONTROLS_OPEN) s.quiet.countHeld(now) else s.quiet.hold(now)
            return
        }
        if (s.channelFailed) {
            s.quiet.hold(now)
            // Without an error on screen the channel may just be playing again (see onPlayer).
            if (move == FollowMove.AFTER_FAILURE) recover(s)
            return
        }
        // The video runs behind the feed: the end of the game on screen shows first.
        val ended = s.endedAt?.let { now >= it + world.settings.scoreDelaySeconds * 1_000L } == true
        if (ended && s.state.pending == null) queueFallback(s, now)
        s.state.pending?.takeIf { s.state.remainingMs(now) == 0L && ignores(s, it) }?.let {
            world.log("Follow: no longer waiting to go to ${titleOf(it.gameId)} (only a basket)")
            s.state.dropPending(it)
            changed()
        }
        val waiting = s.state.tick(now)
        if (waiting != null) move(s, waiting, now) else tickQuiet(s, now)
    }

    /** A change of the setting counts at once, for the countdown too. Switched off, the time stands at its beginning. */
    private fun useQuietTime(s: Session) {
        val minutes = world.settings.followQuietMinutes
        if (minutes > 0) s.quiet.setTime(minutes * 60_000L)
    }

    /**
     * What is in the way of a move after a quiet time; null: nothing. [FollowHold.CONTROLS_OPEN] comes last: then it is the only
     * thing. Whatever [moveNow] refuses is in here too.
     */
    private fun quietHold(s: Session, now: Long): FollowHold? {
        val busy = world.player.busy?.let(::followHoldOf)
        return when {
            busy != null && busy != FollowHold.CONTROLS_OPEN -> busy
            s.staying || s.viewerMoving || s.channel.viewerIsChoosing(world.viewerChanges, now) -> FollowHold.WAITING
            s.channelFailed -> FollowHold.AFTER_FAILURE
            now < s.blockedUntil -> if (s.nothingElseTold) FollowHold.NO_OTHER_GAME else s.refused ?: FollowHold.WAITING
            s.state.pending != null || s.endedAt != null -> if (s.nothingElseTold) FollowHold.NO_OTHER_GAME else FollowHold.WAITING
            !world.settings.followQuietMoves -> FollowHold.QUIET_MOVES_OFF
            keepsGame(s) -> FollowHold.CLOSE_FINISH
            else -> busy
        }
    }

    private fun keepsGame(s: Session): Boolean = eventOf(s.gameId)?.toCardGame()?.let(::followLateWindow) == true

    /** After a quiet time without another game's start or score the next game is announced, and then it goes there. */
    private fun tickQuiet(s: Session, now: Long) {
        if (quietHold(s, now) != null) {
            s.quiet.hold(now)
            return
        }
        s.quiet.count(now)
        if (!s.quiet.mayAnnounce && !s.quiet.isOver) return
        val announced = s.quiet.nextGameId
        // Nothing was found a moment ago, or a better game's channels are still being looked for.
        if (announced == null && (now < s.lookAgainAt || s.searchJob?.isActive == true)) return
        val order = othersWithChannel(s).map { it.id }
        s.noOther = order.isEmpty()
        if (order.isEmpty()) {
            // The time stays where it is: the first game with a channel is announced at once.
            s.lookAgainAt = now + LOOK_AGAIN_MS
            s.quiet.hold(now)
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
        s.refused = null
        world.log("Follow: the quiet time is over on ${titleOf(s.gameId)}")
        changed()
        moveJob = scope.launchSafely {
            // Why a game was refused is said only when the player stays: the next one may work.
            val refusals = ArrayList<() -> Unit>()
            var last = Outcome.NO_CHANNEL
            for (gameId in order) {
                s.movingTo = gameId to now
                changed()
                val outcome = attempt(s, gameId, tell = { refusals.add(it) }) { quietHold(s, world.nowMs()) == null }
                if (session !== s) return@launchSafely
                last = outcome
                if (outcome == Outcome.DONE) s.state.moveTo(gameId, world.nowMs())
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
            if (quietHold(s, world.nowMs()) == null) refusals.firstOrNull()?.invoke()
            // Something came in the way, or the link could not be had: the next game is announced again soon, not after a whole quiet time.
            if (last == Outcome.LATER || last == Outcome.FAILED) s.quiet.hold(world.nowMs()) else s.quiet.restart()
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
        val gone = event == null || (event.state != GameState.LIVE && isReady(event.leagueId)) || event.leagueId in world.settings.hiddenLeagues
        if (!gone && now - pending.atMs <= PENDING_KEEP_MS) return
        world.log("Follow: no longer waiting to go to ${titleOf(pending.gameId)} (${if (gone) "its game is not on" else "too long ago"})")
        s.state.dropPending(pending)
        changed()
    }

    private fun queueFallback(s: Session, now: Long) {
        // A better game's channels are still being looked for.
        if (s.searchJob?.isActive == true) return
        val next = followFallbackEvent(liveGamesWithChannel(s), s.gameId, lastEventAt(), now, rank())
        if (next == null) {
            // As just after the return to the app: their leagues are read in a moment.
            if (!s.waitedForReads && withChannel(liveGames(s.leagues)).any { it.id != s.gameId }) {
                s.waitedForReads = true
                s.blockedUntil = now + LOOK_AGAIN_MS
                return
            }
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
                // A provider that doesn't tell its streams won't later either: waiting for that would only hold up the quiet move.
                val untold = outcome == Outcome.BLOCKED && s.refused == FollowHold.STREAMS_UNKNOWN && s.endedAt == null
                if (untold) {
                    s.blockedUntil = 0L
                    s.streamsBlockedUntil = 0L
                }
                // Without a channel there is nothing to wait for.
                if (outcome != Outcome.NO_CHANNEL && !untold && !s.staying) s.state.queueIfEmpty(event)
                if (outcome == Outcome.NO_CHANNEL && s.endedAt != null) s.blockedUntil = world.nowMs() + RETRY_MS
            }
            changed()
        }
    }

    /** The channel failed: another one of the same game, else another game, the one before first. */
    private fun recover(s: Session) {
        s.movingTo = null
        moveJob = scope.launchSafely {
            val others = followStartOrder(readOrAll(withChannel(liveGames(s.leagues))).filter { it.id != s.gameId }, lastEventAt(), rank()).map { it.id }
            val previous = s.previousGameId?.takeIf { it in others }
            val order = (listOfNotNull(s.gameId.takeIf { s.endedAt == null }, previous) + others).distinct().take(RECOVER_GAMES)
            var outcome = Outcome.NO_CHANNEL
            for (gameId in order) {
                outcome = attempt(s, gameId)
                if (session !== s) return@launchSafely
                if (outcome == Outcome.DONE) {
                    s.state.moveTo(gameId, world.nowMs())
                    changed()
                    return@launchSafely
                }
                // Only a game without a channel left leads to the next one: a full provider stays full.
                if (outcome != Outcome.NO_CHANNEL) break
            }
            if (outcome == Outcome.NO_CHANNEL) s.blockedUntil = world.nowMs() + RETRY_MS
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
        s.blockedUntil = world.nowMs() + RETRY_MS
        Outcome.BLOCKED
    }

    /**
     * One switch by itself to [gameId]: at most two providers asked, never into a recording's provider, and never when it
     * could cost another device its stream. [still] is asked right before the player is touched: false calls it off.
     * [tell] gets the notice of a refusal, to show it now or later.
     */
    private suspend fun automatic(s: Session, gameId: String, tell: (() -> Unit) -> Unit, still: () -> Boolean): Outcome {
        val asked = world.nowMs()
        s.limitedUntil.values.removeAll { it <= asked }
        val all = picker.channels(gameId, failed.failed(gameId, asked))
        val channels = all.filter { streams.providerOf(it) !in s.limitedUntil }
        if (channels.isEmpty()) {
            s.refused = if (all.isEmpty()) FollowHold.NO_OTHER_GAME else FollowHold.AFTER_FAILURE
            world.log("Follow: ${titleOf(gameId)}, " + if (all.isEmpty()) "no channel" else "its provider refused a moment ago")
            return Outcome.NO_CHANNEL
        }
        val playing = streams.playing()
        val recording = streams.recording()
        val free = channels.filter { streams.providerOf(it) !in recording }
        if (free.isEmpty() || (playing != null && playing in recording)) {
            tell {
                if (!s.recordingTold) notice(CardsNotice.RECORDING_RUNNING)
                s.recordingTold = true
            }
            s.refused = FollowHold.RECORDING
            world.log("Follow: ${titleOf(gameId)}, not now (recording)")
            s.blockedUntil = world.nowMs() + RETRY_MS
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
                ?: return blocked(s, gameId, listOf(first to decision), tell)
            val secondProvider = streams.providerOf(second)
            val other = look.decide(secondProvider)
            if (other.verdict == StreamVerdict.BLOCKED) return blocked(s, gameId, listOf(first to decision, second to other), tell)
            chosen = second
        }
        val now = world.nowMs()
        val move = moveNow(s, now)
        if (session !== s || move == FollowMove.NOT_NOW || !still()) return Outcome.LATER
        if (!isLive(gameId)) return Outcome.NO_CHANNEL
        val from = s.gameId
        val outcome = switch(s, gameId, chosen, automatic = move == FollowMove.FREE)
        if (outcome == Outcome.DONE) s.left = followLeftAfter(s.left, from, gameId)
        if (outcome == Outcome.DONE && chosen !== first) notice(CardsNotice.SKIPPED_TO_OTHER_PROVIDER)
        return outcome
    }

    private fun blocked(s: Session, gameId: String, answers: List<Pair<LiveChannel, StreamDecision>>, tell: (() -> Unit) -> Unit): Outcome {
        val now = world.nowMs()
        val full = answers.any { it.second.reason == StreamBlock.PROVIDER_FULL }
        val hold = if (full) FollowHold.STREAMS_IN_USE else FollowHold.STREAMS_UNKNOWN
        s.refused = hold
        world.log("Follow: ${titleOf(gameId)}, no switch (${logName(hold)})")
        for ((channel, answer) in answers) {
            if (answer.reason == StreamBlock.COUNT_UNKNOWN) world.log("Follow: " + streamsUntoldLine(streams.position(channel), titleOf(gameId)))
        }
        // "Full" by our own stream that has just closed, perhaps: one more look a little later, and nothing said yet.
        val again = answers.filter { it.second.reason == StreamBlock.PROVIDER_FULL }.mapNotNull { streams.lookAgainAt(streams.providerOf(it.first)) }.minOrNull()
        if (again != null) {
            s.blockedUntil = again
            s.streamsBlockedUntil = again
            return Outcome.BLOCKED
        }
        s.blockedUntil = now + RETRY_MS
        s.streamsBlockedUntil = s.blockedUntil
        val why = if (full) CardsNotice.STAYED_STREAMS_IN_USE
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
        val pickedBefore = world.picked
        val picked = channel.key to gameId
        val viewerChanges = world.viewerChanges
        s.channel.goTo(channel.key)
        world.picked = picked
        world.log("Follow: going from ${titleOf(s.gameId)} to ${titleOf(gameId)} on ${channel.name}")
        val result = try {
            s.switching = true
            world.switchTo(channel.key, automatic, eventOf(gameId)?.title)
        } catch (e: CancellationException) {
            if (world.picked == picked && world.player.channelKey != channel.key) world.picked = pickedBefore
            throw e
        } catch (_: Exception) {
            PlayerSwitchResult.FAILED
        } finally {
            s.switching = false
        }
        if (session !== s) return Outcome.LATER
        if (result != PlayerSwitchResult.OK) {
            world.log("Follow: that switch was not made (${logName(result)})")
            s.channel.stayed()
            if (world.picked == picked) world.picked = pickedBefore
            // The viewer chose a channel meanwhile: this one isn't to blame.
            if (world.viewerChanges != viewerChanges) return Outcome.LATER
            val now = world.nowMs()
            if (result != PlayerSwitchResult.FAILED) {
                // Refused although nothing seemed in the way: not again every second.
                s.blockedUntil = now + AFTER_FAILED_MS
                return Outcome.LATER
            }
            // Its link could not be had: the next try takes another channel.
            failed.mark(gameId, channel.key, now)
            s.refused = FollowHold.AFTER_FAILURE
            s.blockedUntil = now + AFTER_FAILED_MS
            return Outcome.FAILED
        }
        arrived(s, gameId)
        return Outcome.DONE
    }

    private fun arrived(s: Session, gameId: String) {
        if (s.gameId != gameId) s.previousGameId = s.gameId
        s.gameId = gameId
        s.arrivedAt = world.nowMs()
        s.endedAt = null
        s.channelFailedAt = null
        s.blockedUntil = 0L
        s.streamsBlockedUntil = 0L
        s.stayTold = null
        s.refused = null
        s.noOther = false
        s.nothingElseTold = false
        s.waitedForReads = false
        s.why = null
        s.loggedWhy = null
        s.heldAway = null
        s.lookAgainAt = 0L
        s.searchAt = 0L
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
        searchForPress()
        if (session !== s) return@whileViewerMoves
        val live = liveGames(s.leagues)
        val order = followNextOrder(readOrAll(live.filter { picker.hasSure(it.id) }), lastEventAt(), s.gameId, s.left, rank())
        if (order.isEmpty()) {
            notice(if (live.any { it.id != s.gameId }) CardsNotice.NO_CHANNEL_FOR_GAME else CardsNotice.NO_OTHER_LIVE_GAME)
            changed()
            return@whileViewerMoves
        }
        val from = s.gameId
        for (game in order.take(NEXT_TRIES)) {
            val channel = picker.channels(game.id, failed.failed(game.id, world.nowMs())).firstOrNull() ?: continue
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
        s.state.moveTo(gameId, world.nowMs())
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
    val mayLeave: Boolean get() = mayRecover && !channelFailed

    /** Its channel stopped with an error. */
    val channelFailed: Boolean get() = session?.channelFailed == true

    /** [mayLeave], also with a channel that failed. */
    val mayRecover: Boolean
        get() {
            val s = session ?: return false
            return !s.staying && !s.viewerMoving && !s.channel.viewerIsChoosing(world.viewerChanges, world.nowMs())
        }

    /** The window plays: an error of before, which [onPlayer] clears only in front, is over. */
    fun playsAway(now: Long) {
        val s = session ?: return
        if (s.channelFailedAt?.let { now - it > FAILURE_SETTLE_MS } == true) s.channelFailedAt = null
    }

    /** Why it would not go to a start or a score, for the log; null: it would, as in [onEvent]. */
    fun whyNotTo(event: CardEvent): String? {
        val s = session ?: return "Follow is off"
        return when {
            s.staying -> "Stay was pressed"
            event.gameId == s.gameId -> "it is the game being followed"
            event.kind != CardKind.START && event.kind != CardKind.SCORE -> "no start or score"
            event.leagueId !in allowedLeagues(s.leagues) -> "not one of the leagues Follow covers"
            !mayFollow(event.game) -> "not the race itself"
            ignores(s, event) -> "only a basket"
            else -> null
        }
    }

    /** A start or a score that waits to be gone to. One and the same in front and away, so leaving and returning don't lose it. */
    val keptNews: CardEvent? get() = session?.state?.pending

    /** Can't be gone to yet: it waits, in place of an older one. */
    fun keep(event: CardEvent) {
        val s = session ?: return
        if (s.staying) return
        s.state.keep(event)
        changed()
    }

    fun dropKept(event: CardEvent) {
        val s = session ?: return
        s.state.dropPending(event)
        changed()
    }

    /** What is due while the viewer is in another app; [NEWS]: [keptNews] waits. */
    enum class AwayDue { NOTHING, NEWS, QUIET_OVER, GAME_OVER }

    /**
     * A tick while the small window plays, in place of [tick]: the quiet time goes on counting, and the end of the followed game
     * is noticed. News that waits comes before both. [paused]: the window stands still by the viewer's choice.
     */
    fun tickAway(now: Long, paused: Boolean): AwayDue {
        val s = session ?: return AwayDue.NOTHING
        if (s.staying) return AwayDue.NOTHING
        useQuietTime(s)
        noteEnd(s, now)
        dropStale(s, now)
        searchOthers(s, now)
        val over = isOverAway(s, now)
        when {
            paused || keepsGame(s) -> s.quiet.hold(now)
            over == null && world.settings.followQuietMoves -> s.quiet.countAway(now)
            over == null -> s.quiet.restart()
        }
        return when {
            s.state.pending != null -> AwayDue.NEWS
            paused || now < s.lookAgainAt -> AwayDue.NOTHING
            over != null -> if (over) AwayDue.GAME_OVER else AwayDue.NOTHING
            s.quiet.isDone && !keepsGame(s) -> AwayDue.QUIET_OVER
            else -> AwayDue.NOTHING
        }
    }

    /** Null: its game isn't over. False: the video, which runs behind the feed, may still show the end. */
    private fun isOverAway(s: Session, now: Long): Boolean? = s.endedAt?.let { now >= it + world.settings.scoreDelaySeconds * 1_000L }

    /** It would go somewhere now if nothing held it, also between two tries: news waits, or the quiet time or its game is over. */
    fun wantsAway(now: Long): Boolean {
        val s = session ?: return false
        return !s.staying && (s.state.pending != null || (isOverAway(s, now) ?: s.quiet.isDone))
    }

    /** The quiet time stands still because its game is about to end. */
    val staysForTheEnd: Boolean
        get() {
            val s = session ?: return false
            return !s.staying && s.endedAt == null && s.state.pending == null && world.settings.followQuietMoves && keepsGame(s)
        }

    /** The viewer is back: the line first says what held it. */
    fun heldAway(why: FollowHold) {
        val s = session ?: return
        s.heldAway = why to world.nowMs() + HELD_LINE_MS
        changed()
    }

    /** The games to go to from the window, best first; only of leagues that are really read ([isRead]). */
    fun awayOrder(): List<String> = session?.let { s -> othersWithChannel(s).take(NEXT_TRIES).map { it.id } }.orEmpty()

    suspend fun searchForAway() {
        session?.let { searchAhead(others(it)) }
    }

    /** The one try of this quiet time was made and the window stayed. After the end of the game it is tried again. */
    fun awayStayed(now: Long) {
        val s = session ?: return
        s.lookAgainAt = now + RETRY_MS
        s.quiet.restart()
    }

    /** No other game had a channel: the time stays over, and it looks again a little later. */
    fun awayFoundNone(now: Long) {
        session?.lookAgainAt = now + RETRY_MS
    }

    /** What it waits for, for the log. [withTime]: with what is left of the quiet time. */
    fun awayState(withTime: Boolean): String {
        val s = session ?: return "Follow is off"
        val news = s.state.pending
        return "on ${titleOf(s.gameId)}, " + when {
            s.staying -> "Stay was pressed"
            news != null -> "waiting to go to ${titleOf(news.gameId)}"
            s.endedAt != null -> "its game is over, looking for the next"
            !world.settings.followQuietMoves -> "waiting for a start or a score"
            else -> "next game " + (if (withTime) "in ${followCountdown(s.quiet.leftMs)}" else "after the quiet time") + if (keepsGame(s)) " (${logName(told(FollowHold.CLOSE_FINISH))})" else ""
        }
    }

    /** The game before this one, while it can still be watched. */
    fun gameBefore(): String? = session?.previousGameId?.takeIf { id ->
        isLive(id) && eventOf(id)?.toCardGame()?.let(::isRead) == true && picker.hasSure(id, failed.failed(id, world.nowMs()))
    }

    /** Next game was pressed in the window: like [next] it ends a Stay. */
    fun stayNoLonger() {
        val s = session ?: return
        if (!s.staying) return
        s.staying = false
        changed()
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
        /** The other games' channels are looked for this long before the quiet time is over, or after it came to a game. */
        const val SEARCH_LEAD_MS = 60_000L
        const val SEARCH_AFTER_MS = 10_000L
        /** How long a press on Next game waits for that at most. */
        const val NEXT_SEARCH_MS = 6_000L
        const val LOOK_AGAIN_MS = 10_000L
        /** A reason that is gone again sooner isn't worth a line in the log. */
        const val LOG_AFTER_MS = 3_000L
        /** How long the line says after the return what held it. */
        const val HELD_LINE_MS = 10_000L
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
        const val START_SEARCH_MS = 4_000L
        const val NEXT_TRIES = 3
        const val RECOVER_GAMES = 3
    }
}
