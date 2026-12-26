package com.nuvio.app.features.livetv.sports.cards

import com.nuvio.app.core.sync.AppForegroundMonitor
import com.nuvio.app.core.sync.AppVisibility
import com.nuvio.app.features.livetv.model.LiveTvClock
import com.nuvio.app.features.livetv.sports.ChannelMatch
import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.SportsCatalog
import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.SportsLive
import com.nuvio.app.features.livetv.sports.SportsRepository
import com.nuvio.app.features.livetv.sports.SportsSettings
import com.nuvio.app.features.player.PlayerFailure
import com.nuvio.app.features.player.PlayerKind
import com.nuvio.app.features.player.PlayerSeam
import com.nuvio.app.features.player.PlayerSeamState
import com.nuvio.app.features.player.PlayerSwitchResult
import com.nuvio.app.features.player.PlayingBefore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile

/**
 * The engine of the score cards and Follow the action. It works only while the app is in front, and only with a player
 * open and cards switched on, or with Follow the action on or being started; otherwise it asks for nothing and forgets
 * what it knew. It makes no score requests of its own: it names the leagues it needs and [SportsRepository]'s one loop
 * reads them.
 *
 * All its state is confined to [lane], one thread at a time; the player is reached through [PlayerSeam], which moves to
 * the main thread itself. The public functions may be called from anywhere.
 */
internal object ScoreCards {
    private val lane = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + lane)

    private val _state = MutableStateFlow(ScoreCardsState())
    val state: StateFlow<ScoreCardsState> = _state.asStateFlow()

    @Volatile private var started = false

    private val picker = CardChannelPicker()
    private val streams = CardStreams()
    private val failed = FailedPicks<String>()
    private val tracker = CardTracker()
    private val freshness = LeagueFreshness()
    private val queue = CardQueue()
    private val screen = CardScreen(queue)
    private val plays = PlayListReader(scope, onPlays = ::onPlays, onScore = ::offer)
    private val follow = FollowRunner(scope, picker, streams, failed, { tracker.lastEventAt() }, { freshness.isReady(it) }, ::notice, ::onFollowChanged)

    private var player = PlayerSeamState()
    private var foreground = false
    private var settings = SportsSettings()
    private var choices: Map<String, LeagueCardChoice> = emptyMap()

    /** What runs while there is something to do; null: idle. */
    private var work: Job? = null
    private var viewerJob: Job? = null
    private var noticeJob: Job? = null
    private var shownNotice: CardsNotice? = null

    private var lastEvents: List<SportsEvent>? = null
    private var readAt: Map<String, Long> = emptyMap()

    private var numbered: CardEvent? = null
    private var cardNumber = 0L

    /** The game on the channel that plays; and every game that channel may be showing. */
    private var watchedId: String? = null
    private var maybeWatched: Set<String> = emptySet()
    private var watchedFor: WatchedFor? = null

    private class WatchedFor(val key: String, val events: List<SportsEvent>, val matches: Map<String, List<ChannelMatch>>, val picked: Pair<String, String>?, val at: Long)

    /** The cards made, or about to be, for a game's score or end, for [coversAlert]. */
    private val alertCover = AlertCover()

    /** What to put back besides the channel when the viewer goes back from a card's game. */
    private class Return(val follow: FollowBefore<String>?, val picked: Pair<String, String>?)
    private var returnTo: Return? = null

    fun start() {
        if (started) return
        started = true
        scope.launchSafely { AppForegroundMonitor.events().flowOn(Dispatchers.Main).collect { safely { onForeground(it == AppVisibility.Foreground) } } }
        scope.launchSafely { PlayerSeam.state.collect { safely { onPlayer(it) } } }
        scope.launchSafely { PlayerSeam.failures.collect { safely { onFailure(it) } } }
        scope.launchSafely { PlayerSeam.playingBefore.collect { safely { onPlayingBefore(it) } } }
        scope.launchSafely { combine(SportsRepository.settings, SportsRepository.follows) { s, _ -> s }.collect { safely { onSettings(it) } } }
    }

    private inline fun safely(block: () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // One bad game or answer doesn't stop the next.
        }
    }

    // ---- When it works ----

    private val cardsOn: Boolean get() = settings.scoreCards && settings.showInSidebar

    /** A card can be shown over what is open now (a player between two streams counts). */
    private val cardsRun: Boolean get() = cardsOn && player.open && player.kind != PlayerKind.OTHER

    private fun refreshWork() {
        val wanted = foreground && settings.showInSidebar && (cardsRun || follow.isWanted)
        if (!wanted) {
            if (work == null) return
            work?.cancel()
            work = null
            SportsRepository.setCardLeagues(emptySet(), playerOpen = false)
            tracker.clear()
            freshness.clear()
            plays.clear()
            queue.clear()
            alertCover.clear()
            readAt = emptyMap()
            lastEvents = null
            watchedFor = null
            publish()
            return
        }
        if (work?.isActive == true) return
        SportsRepository.wantAllSavedScores()
        work = scope.launchSafely {
            launchSafely { SportsRepository.undelayedEvents.collect { safely { round() } } }
            var ticks = 0
            while (isActive) {
                safely { tick(++ticks) }
                delay(TICK_MS)
            }
        }
    }

    private fun onForeground(on: Boolean) {
        foreground = on
        refreshWork()
    }

    private fun onSettings(next: SportsSettings) {
        settings = next
        choices = next.cardChoices.mapValues { decodeCardChoice(it.value) }
        queue.showMs = next.cardSeconds * 1_000L
        if (!next.showInSidebar) follow.stop()
        queue.removeWaiting { !mayShow(it) }
        refreshWork()
        refreshCard()
        publish()
    }

    private fun onPlayer(next: PlayerSeamState) {
        val now = LiveTvClock.nowMs()
        // The time until now counts as it was: seen or hidden.
        if (work != null) screen.advance(now, player.cardVisible, watchedId, ::skipNow)
        player = next
        follow.onPlayer(next, now)
        if (!next.open) {
            queue.clear()
            returnTo = null
        }
        refreshWork()
        lookAtWatched(now)
        refreshCard()
        publish()
    }

    private fun onFailure(failure: PlayerFailure) {
        val now = LiveTvClock.nowMs()
        // Which channel is to blame only when the provider didn't say that it is full.
        if (failure.connectionLimit != true) {
            val game = SportsLive.picked.value?.takeIf { it.first == failure.channelKey }?.second ?: watchedId
            if (game != null) failed.mark(game, failure.channelKey, now)
        }
        follow.onFailure(failure, now)
        publish()
    }

    private fun onPlayingBefore(before: PlayingBefore?) {
        if (before == null) returnTo = null
        publish()
    }

    private fun onFollowChanged() {
        refreshWork()
        publish()
    }

    // ---- Rounds ----

    private fun tick(ticks: Int) {
        val now = LiveTvClock.nowMs()
        player = PlayerSeam.state.value
        lookAtWatched(now)
        // A read becomes usable a moment after it arrived, and a league joins when its game comes near.
        if (ticks % ROUND_TICKS == 0) round()
        follow.tick(player, now)
        refreshCard()
        publish()
    }

    /** The scores changed, or may have become usable. */
    private fun round() {
        if (work == null) return
        val now = LiveTvClock.nowMs()
        val events = SportsRepository.undelayedEvents.value
        val follows = SportsRepository.follows.value
        val hidden = settings.hiddenLeagues
        val wanted = cardLeaguesToRead(events, now, cardsRun, choices, hidden, follows, follow.leagues(), readAt.keys).toMutableSet()
        // One round more for a league whose last game has just ended, or its final would be missed.
        wanted += tracker.liveGames(readAt.keys).map { it.leagueId }.filter { it !in hidden }
        SportsRepository.setCardLeagues(wanted, playerOpen = player.open)

        val step = freshness.update(wanted, now, SportsRepository::scoresReadAt)
        val nowReadAt = step.ready.associateWith(SportsRepository::scoresReadAt)
        val justRead = nowReadAt.filter { (league, at) -> readAt[league] != at }.keys
        if (events === lastEvents && justRead.isEmpty() && nowReadAt.keys == readAt.keys) return
        lastEvents = events
        readAt = nowReadAt

        tracker.forgetExcept(step.ready - step.restarted)
        val source = events.filter { it.leagueId in step.ready }
        val games = source.mapNotNull { it.toCardGame() }
        val news = tracker.update(games, now, step.ready)
        lookAtWatched(now)
        val scores = ArrayList<CardEvent>()
        for (event in news) {
            if (event.kind == CardKind.FINAL) failed.clear(event.gameId)
            follow.onEvent(event)
            if (event.kind == CardKind.SCORE && mayCard(event)) {
                scores += event
                // Now, not when its card is offered: the reader may hold that back longer than an alert waits.
                alertCover.detected(event.gameId, now)
            } else if (event.kind != CardKind.SCORE) offer(event)
        }
        if (!cardsRun) return
        val byId = source.associateBy { it.id }
        val read = games.filter { it.leagueId in justRead }
        plays.round(read, games, ::playModes, { byId[it] }, { cardGameIsFollowed(it, follows) }, scores, now).forEach(::offer)
    }

    private fun playModes(games: List<CardGame>): Map<String, CardMode> = playListModes(
        games.filter { it.leagueId !in settings.hiddenLeagues }, settings.scoreCards, SportsRepository.follows.value::followsTeam,
        choices, follow.leaguesRun(), watchedId, settings.bigPlaysWhileFollowing
    )

    private fun onPlays(events: List<CardEvent>) {
        events.forEach(::offer)
        publish()
    }

    /** The game on screen, by the same rule as the player's own goal pop-up: one of the two shows a goal, never both. */
    private fun lookAtWatched(now: Long) {
        val key = player.channelKey?.takeIf { player.open && player.kind == PlayerKind.LIVE }
        if (key == null || work == null) {
            watchedId = null
            maybeWatched = emptySet()
            watchedFor = null
            return
        }
        val events = SportsRepository.events.value
        val matches = SportsRepository.matches.value
        val picked = SportsLive.picked.value
        val last = watchedFor
        val before = watchedId.takeIf { last?.key == key }
        if (last != null && last.key == key && last.events === events && last.matches === matches && last.picked == picked && now - last.at < WATCHED_KEEP_MS) return
        watchedFor = WatchedFor(key, events, matches, picked, now)
        // A game that has just ended stays the watched one on its channel: its final is no news there, and may be ahead of the video.
        watchedId = SportsRepository.liveGameOn(key)?.event?.id
            ?: before?.takeIf { id -> events.none { it.id == id && it.state == GameState.LIVE } }
        // By the newest data and the delayed: a game over in the feed may still be on in the video.
        val on = HashSet<String>()
        for (list in listOf(events, SportsRepository.undelayedEvents.value)) {
            for (event in list) {
                if (event.state == GameState.LIVE || (event.state == GameState.PRE && event.startMs - now < GAME_PLAY_LEAD_MS)) on += event.id
            }
        }
        maybeWatched = gamesOnChannel(key, matches) { it in on }
    }

    // ---- Cards ----

    private fun modeOf(event: CardEvent): CardMode =
        cardModeFor(event.leagueId, cardsOn, cardGameIsFollowed(event.game, SportsRepository.follows.value), choices)

    /** What the settings allow now: asked when a card is made and again when it would show. */
    private fun mayShow(event: CardEvent): Boolean =
        event.leagueId !in settings.hiddenLeagues && cardModeAllows(modeOf(event), event) &&
            !(settings.hideScores && spoilerFree(event) == null)

    private fun skip(event: CardEvent): Boolean = !mayShow(event) ||
        followHoldsBackCard(follow.isOn, event.leagueId in follow.leaguesRun(), event.kind, settings.bigPlaysWhileFollowing)

    /** [skip] when a card would show: also one made before the channel changed to one that may be showing its game, until the video is there too. */
    private fun skipNow(event: CardEvent): Boolean = skip(event) ||
        (event.gameId in maybeWatched && LiveTvClock.nowMs() < event.atMs + settings.scoreDelaySeconds * 1_000L)

    private fun mayCard(event: CardEvent): Boolean {
        if (!cardsRun || skip(event) || event.gameId == watchedId) return false
        val now = LiveTvClock.nowMs()
        val listRead = plays.isRead(event.gameId, event.leagueId in follow.leaguesRun(), settings.bigPlaysWhileFollowing, now)
        if (scoreCardCoveredByPlays(modeOf(event), event, listRead)) return false
        // "Only games on my channels" leaves out the same games here, except those of your teams.
        return !settings.onlyOnMyChannels || cardGameIsFollowed(event.game, SportsRepository.follows.value) ||
            SportsRepository.matches.value.let { it.isEmpty() || !it[event.gameId].isNullOrEmpty() }
    }

    private fun offer(event: CardEvent) {
        if (!mayCard(event)) {
            if (event.kind == CardKind.SCORE) alertCover.dropped(event.gameId)
            return
        }
        val now = LiveTvClock.nowMs()
        val live = player.kind != PlayerKind.FILM_OR_EPISODE
        val delayMs = cardDelayOnChannel(settings.scoreDelaySeconds * 1_000L, live, watchedId, maybeWatched, event.gameId)
        queue.offer(event, now, watchedId, delayMs, ::skipNow)
        if (event.kind == CardKind.SCORE || event.kind == CardKind.FINAL) alertCover.offered(event.gameId, now)
        if (cardOffersSwitch(event) && !picker.hasSure(event.gameId)) {
            SportsRepository.undelayedEvents.value.firstOrNull { it.id == event.gameId }?.let { game ->
                scope.launchSafely { if (picker.search(game)) publish() }
            }
        }
        publish()
    }

    /** Moves the queue on; [player]'s last known visibility is what counted since the last call. */
    private fun refreshCard() {
        if (work == null) return
        screen.advance(LiveTvClock.nowMs(), player.cardVisible, watchedId, ::skipNow)
    }

    /**
     * Whether a scoring alert would repeat a card: then the card alone tells of the goal. The alert comes with the score
     * delay, or up to a moment before the card.
     */
    suspend fun coversAlert(gameId: String): Boolean {
        if (!SportsRepository.settings.value.scoreCards || !PlayerSeam.state.value.cardVisible) return false
        delay(ALERT_WAIT_MS)
        return withContext(lane) {
            player.cardVisible && alertCover.covers(gameId, LiveTvClock.nowMs(), settings.scoreDelaySeconds * 1_000L + ALERT_WINDOW_MS)
        }
    }

    // ---- What is shown ----

    private fun publish() {
        val event = queue.current
        if (event !== numbered) {
            numbered = event
            if (event != null) cardNumber++
        }
        _state.value = ScoreCardsState(
            card = event?.let(::shownCard),
            follow = follow.shown(),
            canGoBack = PlayerSeam.playingBefore.value != null,
            notice = shownNotice
        )
    }

    private fun shownCard(event: CardEvent): ShownCard? {
        val hasChannel = cardOffersSwitch(event) && picker.hasSure(event.gameId)
        if (!settings.hideScores) return ShownCard.Full(event, cardNumber, hasChannel)
        return spoilerFree(event)?.let { ShownCard.SpoilerFree(it, cardNumber, hasChannel) }
    }

    private fun notice(what: CardsNotice) {
        shownNotice = what
        publish()
        noticeJob?.cancel()
        noticeJob = scope.launchSafely {
            delay(NOTICE_MS)
            shownNotice = null
            publish()
        }
    }

    // ---- What the viewer does ----

    /** One press at a time: a second one while the player is on its way does nothing. */
    private fun viewer(action: suspend () -> Unit) {
        scope.launchSafely {
            if (viewerJob?.isActive == true) return@launchSafely
            viewerJob = scope.launchSafely { action() }
        }
    }

    fun tapCard() = viewer {
        val event = queue.current ?: return@viewer
        if (!cardOffersSwitch(event)) {
            close(event)
            return@viewer
        }
        follow.whileViewerMoves { goTo(event) }
    }

    /** [playingId]: the game on screen, which the next card must not be about. */
    private fun close(event: CardEvent, playingId: String? = watchedId) {
        if (queue.current === event) queue.dismiss(LiveTvClock.nowMs(), playingId, ::skipNow)
        refreshCard()
        publish()
    }

    private suspend fun goTo(event: CardEvent) {
        val gameId = event.gameId
        val now = LiveTvClock.nowMs()
        // The card may have been up for a while: a game that is over has nothing to go to.
        val game = SportsRepository.undelayedEvents.value.firstOrNull { it.id == gameId }
        val on = game?.state == GameState.LIVE || game?.state == GameState.PRE
        val channel = if (on) picker.channels(gameId, failed.failed(gameId, now)).firstOrNull() ?: picker.channels(gameId).firstOrNull() else null
        if (channel == null) {
            notice(CardsNotice.NO_CHANNEL_FOR_GAME)
            return
        }
        val warn = streams.usedByOthers(channel)
        val before = follow.snapshot(player.channelKey)
        val pickedBefore = SportsLive.picked.value
        val picked = channel.key to gameId
        val keepsFollow = cardTapKeepsFollow(follow.isOn, event.kind)
        follow.expect(channel.key)
        SportsLive.picked.value = picked
        val result = PlayerSeam.openChannel(channel.key, game?.title)
        if (result != PlayerSwitchResult.OK) {
            follow.notMoved()
            if (SportsLive.picked.value == picked) SportsLive.picked.value = pickedBefore
            // NOT_POSSIBLE: a Watch Party or picture in picture keeps the player as it is; no channel was tried.
            if (result == PlayerSwitchResult.FAILED) notice(CardsNotice.CHANNEL_FAILED)
            return
        }
        returnTo = Return(before, pickedBefore)
        if (keepsFollow) follow.movedTo(gameId)
        if (warn) notice(CardsNotice.WARN_STREAMS_IN_USE)
        close(event, playingId = gameId)
    }

    fun closeCard() {
        scope.launchSafely { queue.current?.let { close(it) } }
    }

    fun goBack() = viewer {
        follow.whileViewerMoves {
            val before = PlayerSeam.playingBefore.value
            val back = returnTo
            val key = (before as? PlayingBefore.Channel)?.channelKey
            if (key != null) follow.expect(key)
            if (before == null || PlayerSeam.goBack() != PlayerSwitchResult.OK) {
                follow.notMoved()
                notice(CardsNotice.COULD_NOT_GO_BACK)
            } else if (key != null) {
                back?.picked?.takeIf { it.first == key }?.let { SportsLive.picked.value = it }
                if (follow.isOn) {
                    follow.movedTo(followAfterReturn(back?.follow, true, key)?.gameId ?: SportsRepository.liveGameOn(key)?.event?.id)
                }
            }
            publish()
        }
    }

    /**
     * Picks a game and a channel to start Follow the action with. The caller opens the channel as the pages do; if the
     * player hasn't shown it within about 15 seconds, the start is forgotten. [force]: the viewer said yes although the
     * provider's streams may be in use.
     */
    suspend fun prepareFollow(leagueIds: Set<String>, force: Boolean = false): FollowStart {
        start()
        return withContext(lane) {
            try {
                follow.prepare(leagueIds, force) { freshen() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                FollowStart.NoChannel
            }
        }
    }

    /** Waits a few seconds at most until the leagues Follow the action wants were read. */
    private suspend fun freshen() {
        // The page can be open before the first collected values are here.
        foreground = true
        settings = SportsRepository.settings.value
        refreshWork()
        withTimeoutOrNull(FRESHEN_MS) {
            SportsRepository.undelayedEvents.first { it.isNotEmpty() }
            while (true) {
                round()
                val near = cardLeaguesToRead(SportsRepository.undelayedEvents.value, LiveTvClock.nowMs(), false, emptyMap(),
                    settings.hiddenLeagues, SportsRepository.follows.value, follow.leagues(), readAt.keys)
                    .filter { SportsCatalog.league(it)?.espnPath != null } // the others have no scores to read
                if (near.all(freshness::isReady)) break
                delay(300L)
            }
        }
    }

    fun cancelFollowStart() {
        scope.launchSafely { follow.cancelStart() }
    }

    fun stay() {
        scope.launchSafely { follow.stay() }
    }

    fun nextGame() = viewer { follow.next() }

    fun stopFollow() {
        scope.launchSafely { follow.stop() }
    }

    /** For Watch pressed by the viewer: a warning when the provider says its streams are in use, never a refusal. */
    suspend fun watchWarning(channelKey: String): CardsNotice? = withContext(lane) {
        try {
            picker.channel(channelKey)?.takeIf { streams.usedByOthers(it) }?.let { CardsNotice.WARN_STREAMS_IN_USE }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private const val TICK_MS = 1_000L
    private const val ROUND_TICKS = 3
    private const val WATCHED_KEEP_MS = 15_000L
    private const val NOTICE_MS = 5_000L
    private const val FRESHEN_MS = 8_000L
    private const val ALERT_WAIT_MS = 1_500L
    private const val ALERT_WINDOW_MS = 60_000L
}
