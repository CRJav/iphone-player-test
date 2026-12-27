package com.nuvio.app.features.livetv.sports.cards

import com.nuvio.app.core.sync.AppForegroundMonitor
import com.nuvio.app.core.sync.AppVisibility
import com.nuvio.app.features.livetv.model.LiveTvClock
import com.nuvio.app.features.livetv.sports.ChannelMatch
import com.nuvio.app.features.livetv.sports.GameAlerts
import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.SportsCatalog
import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.SportsLive
import com.nuvio.app.features.livetv.sports.SportsRepository
import com.nuvio.app.features.livetv.sports.SportsSettings
import com.nuvio.app.features.livetv.sports.fantasy.FantasyLive
import com.nuvio.app.features.livetv.sports.fantasy.FantasyPopup
import com.nuvio.app.features.livetv.sports.fantasy.fantasyCardEvent
import com.nuvio.app.features.player.AwayLog
import com.nuvio.app.features.player.PlayerBusy
import com.nuvio.app.features.player.PlayerFailure
import com.nuvio.app.features.player.PlayerKind
import com.nuvio.app.features.player.PlayerSeam
import com.nuvio.app.features.player.PlayerSeamState
import com.nuvio.app.features.player.PlayerSwitchResult
import com.nuvio.app.features.player.PlayerWindow
import com.nuvio.app.features.player.PlayingBefore
import com.nuvio.app.features.player.WindowKind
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
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile

/**
 * The engine of the score cards and Follow the action. It works only while the app is in front, and only with a player
 * open and cards or fantasy pop-ups switched on, or with Follow the action on or being started; otherwise it asks for nothing and forgets
 * what it knew. One exception: the app was left and its small window plays on ([awayRuns]). Then no card is made, and
 * [AwayFollow] goes to another game or sends a notification, as far as the settings allow. It makes no score requests of
 * its own: it names the leagues it needs and [SportsRepository]'s one loop reads them.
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
    private val awayFollow = AwayFollow(scope, picker, streams, failed, follow, { player.channelKey }, { it in watchedNow() }, ::onWindowArrived)

    private var foreground = false
    private var windowKind = WindowKind.NONE
    private var settings = SportsSettings()
    private var choices: Map<String, LeagueCardChoice> = emptyMap()

    /** What runs while there is something to do; null: idle. */
    private var work: Job? = null
    /** [work] runs for the small window, with the viewer in another app. */
    @Volatile private var awayRuns = false
    /** The games in that window, for [isWatchedAway]. After a switch in it also once [work] has ended, until the return. */
    @Volatile private var awayWatched: Set<String> = emptySet()
    private var inWindow: InWindow? = null
    private var startedWorkAt = 0L
    private var stoppedWorkAt = 0L
    private var firstReadLogged = false
    private var loggedAway: String? = null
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

    /** Where the small window went: the player's own state may go on saying [stale] until the app is in front again. */
    private class InWindow(val stale: String?, val key: String, val gameId: String)

    /** The cards made, or about to be, for a game's score or end, for [coversAlert]. */
    private val alertCover = AlertCover()

    /** What to put back besides the channel when the viewer goes back from a card's game. */
    private class Return(val follow: FollowBefore<String>?, val picked: Pair<String, String>?)
    private var returnTo: Return? = null

    fun start() {
        if (started) return
        started = true
        scope.launchSafely { AppForegroundMonitor.events().flowOn(Dispatchers.Main).collect { safely { onForeground(it == AppVisibility.Foreground) } } }
        scope.launchSafely { PlayerWindow.kind.collect { safely { onWindow(it) } } }
        scope.launchSafely { PlayerSeam.state.collect { safely { onPlayer(it) } } }
        scope.launchSafely { PlayerSeam.failures.collect { safely { onFailure(it) } } }
        scope.launchSafely { PlayerSeam.playingBefore.collect { safely { onPlayingBefore(it) } } }
        scope.launchSafely { combine(SportsRepository.settings, SportsRepository.follows) { s, _ -> s }.collect { safely { onSettings(it) } } }
        FantasyLive.start()
        scope.launchSafely { FantasyLive.popupsOn.collect { safely { onPopupsOn() } } }
        scope.launchSafely { FantasyLive.popups.collect { safely { onPopup(it) } } }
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
    private val cardsWanted: Boolean get() = cardsOn && player.open && player.kind != PlayerKind.OTHER
    private val cardsRun: Boolean get() = cardsWanted && !awayRuns

    /** Fantasy pop-ups over the same players, whether score cards are on or not; never while the viewer is in another app. */
    private val popupsWanted: Boolean
        get() = FantasyLive.popupsOn.value && !settings.hideScores && settings.showInSidebar && player.open && player.kind != PlayerKind.OTHER && windowKind != WindowKind.AWAY

    /** The small window plays with the viewer in another app, and one of the two switches for that has something to do. */
    private val awayWanted: Boolean
        get() = !foreground && windowKind == WindowKind.AWAY && player.open &&
            (AwayFollow.notificationsOn || (settings.switchInWindow && follow.isOn && !follow.isStaying && (!awayFollow.isOver || awayFollow.stillTells)))

    private fun refreshWork() {
        val where = cardWork(foreground, windowKind, player.open, settings.showInSidebar && (cardsWanted || popupsWanted || follow.isWanted),
            settings.showInSidebar && awayWanted)
        val inFront = where == CardWork.FRONT
        val away = where == CardWork.AWAY
        logAway(away)
        if (work != null && ((!inFront && !away) || away != awayRuns)) stopWork()
        if ((!inFront && !away) || work?.isActive == true) return
        awayRuns = away
        firstReadLogged = false
        startedWorkAt = LiveTvClock.nowMs()
        // What was known a moment ago goes along from the app to the window and back; older news would come as if it were new.
        if (startedWorkAt - stoppedWorkAt !in 0L..CARD_MEMORY_KEEP_MS) forgetScores()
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

    /** Whether it works for the small window, on change only, with what decided it. */
    private fun logAway(on: Boolean) {
        val text = if (windowKind != WindowKind.AWAY || foreground) null
        else "Away: ${if (on) "watching the scores" else "not watching the scores"} (Follow ${if (!follow.isOn) "off" else if (follow.isStaying) "staying" else "on"}, " +
            "switching ${if (settings.switchInWindow) "on" else "off"}, notifications ${if (AwayFollow.notificationsOn) "on" else "off"}, " +
            "player ${if (player.open) "open" else "closed"}${if (awayFollow.isOver) ", no more switches until the return" else ""})"
        if (text == loggedAway) return
        loggedAway = text
        if (text != null) AwayLog.add(text)
    }

    private fun forgetScores() {
        tracker.clear()
        freshness.clear()
        readAt = emptyMap()
    }

    private fun stopWork() {
        if (work != null) stoppedWorkAt = LiveTvClock.nowMs()
        work?.cancel()
        work = null
        awayRuns = false
        awayFollow.workStopped()
        awayWatched = setOfNotNull(inWindow?.gameId)
        SportsRepository.setCardLeagues(emptySet(), playerOpen = false)
        plays.clear()
        queue.clear()
        alertCover.clear()
        lastEvents = null
        watchedFor = null
        publish()
    }

    private fun onForeground(on: Boolean) {
        foreground = on
        if (on) {
            awayFollow.back()
            // From here on the player's own state is right.
            inWindow = null
            awayWatched = emptySet()
        }
        // iOS answers a moment later and the answer is kept: it has to be there once the app is left.
        if (settings.goalNotificationsAway || settings.gameNotificationsAway) GameAlerts.notificationsAllowed()
        refreshWork()
    }

    private fun onWindow(kind: WindowKind) {
        if (kind == WindowKind.AWAY && windowKind != WindowKind.AWAY) awayFollow.left()
        windowKind = kind
        refreshWork()
        // Closed: nothing is watched any more.
        if (kind == WindowKind.NONE) awayWatched = emptySet()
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

    /** Pop-ups were switched on or off, or the team was disconnected: then none waits or stays. */
    private fun onPopupsOn() {
        queue.removeWaiting { !mayShow(it) }
        refreshWork()
        refreshCard()
        publish()
    }

    /** [state] with the channel the small window really plays. */
    private fun seen(state: PlayerSeamState): PlayerSeamState {
        val window = inWindow ?: return state
        if (state.open && state.kind == PlayerKind.LIVE && state.channelKey == window.stale) return state.copy(channelKey = window.key)
        inWindow = null
        return state
    }

    private fun onWindowArrived(channelKey: String, gameId: String) {
        val reported = PlayerSeam.state.value
        // Back in the app meanwhile: the player's own state is right.
        inWindow = if (foreground) null else InWindow(reported.channelKey, channelKey, gameId)
        player = seen(reported)
        watchedFor = null
        lookAtWatched(LiveTvClock.nowMs())
    }

    private fun onPlayer(reported: PlayerSeamState) {
        val next = seen(reported)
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
        if (!awayRuns && inWindow == null) awayWatched = emptySet()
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
        player = seen(PlayerSeam.state.value)
        lookAtWatched(now)
        // A read becomes usable a moment after it arrived, and a league joins when its game comes near.
        if (ticks % ROUND_TICKS == 0) round()
        if (awayRuns) {
            awayFollow.tick()
            // The time away may be over by now, or a switch failed.
            refreshWork()
            return
        }
        follow.tick(player, now)
        refreshCard()
        publish()
    }

    private fun leaguesToRead(events: List<SportsEvent>, now: Long, cards: Boolean): Set<String> {
        val order = FollowRank(followOrder(settings.followOrder))
        return cardLeaguesToRead(events, now, cards, choices, settings.hiddenLeagues, SportsRepository.follows.value,
            if (awayRuns && follow.isStaying) emptySet() else follow.leagues(), readAt.keys, follow.leagueOnScreen(), order::place)
    }

    /** The scores changed, or may have become usable. */
    private fun round() {
        if (work == null) return
        val now = LiveTvClock.nowMs()
        val events = SportsRepository.undelayedEvents.value
        val follows = SportsRepository.follows.value
        val hidden = settings.hiddenLeagues
        val wanted = leaguesToRead(events, now, cardsRun).toMutableSet()
        if (awayRuns && AwayFollow.notificationsOn) wanted += awayTeamLeagues(events, now, hidden, follows)
        // One round more for a league whose last game has just ended, or its final would be missed. Not one with a game still
        // on: it was left out for another, and the leagues would only add up.
        val liveNow = events.filter { it.state == GameState.LIVE }.mapTo(HashSet()) { it.id }
        wanted += tracker.liveGames(readAt.keys).filter { it.id !in liveNow }.map { it.leagueId }.filter { it !in hidden }
        SportsRepository.setCardLeagues(wanted, playerOpen = player.open, away = awayRuns)

        val step = freshness.update(wanted, now, SportsRepository::scoresReadAt)
        val nowReadAt = step.ready.associateWith(SportsRepository::scoresReadAt)
        val justRead = nowReadAt.filter { (league, at) -> readAt[league] != at }.keys
        if (events === lastEvents && justRead.isEmpty() && nowReadAt.keys == readAt.keys) return
        lastEvents = events
        readAt = nowReadAt
        if (awayRuns && !firstReadLogged && nowReadAt.values.any { it >= startedWorkAt }) {
            firstReadLogged = true
            AwayLog.add("Away: first scores read ${(now - startedWorkAt) / 1000} s after leaving, ${nowReadAt.size} of ${wanted.size} leagues")
        }

        tracker.forgetExcept(step.ready - step.restarted)
        val source = events.filter { it.leagueId in step.ready }
        val games = source.mapNotNull { it.toCardGame() }
        val news = tracker.update(games, now, step.ready)
        lookAtWatched(now)
        val scores = ArrayList<CardEvent>()
        for (event in news) {
            if (event.kind == CardKind.FINAL) failed.clear(event.gameId)
            if (awayRuns) {
                onAwayNews(event)
                continue
            }
            follow.onEvent(event)
            if (event.kind == CardKind.SCORE && mayCard(event)) {
                scores += event
                // Now, not when its card is offered: the reader may hold that back longer than an alert waits.
                alertCover.detected(event.gameId, now)
            } else if (event.kind != CardKind.SCORE) offer(event)
        }
        // Baskets of a close NBA game: no card, alert or notification comes of them.
        for (event in tracker.followOnly) if (awayRuns) onAwayNews(event, tells = false) else follow.onEvent(event)
        if (!cardsRun) return
        val byId = source.associateBy { it.id }
        val read = games.filter { it.leagueId in justRead }
        plays.round(read, games, ::playModes, { byId[it] }, { cardGameIsFollowed(it, follows) }, scores, now).forEach(::offer)
    }

    /** Nothing after the small window was given up: the player only stands on its channel then. */
    private fun watchedNow(): Set<String> =
        if (!foreground && awayFollow.gaveUp) emptySet() else setOfNotNull(watchedId, follow.gameId, inWindow?.gameId, awayFollow.movingTo)

    /** [tells]: false for a basket only Follow the action goes to. */
    private fun onAwayNews(event: CardEvent, tells: Boolean = true) {
        if (event.kind != CardKind.START && event.kind != CardKind.SCORE) return
        if (event.gameId in watchedNow()) {
            if (tells) AwayLog.add("News in ${event.game.title}: it is the game in the window")
            return
        }
        val score = tells && event.kind == CardKind.SCORE
        if (score) alertCover.detected(event.gameId, LiveTvClock.nowMs())
        val followed = cardGameIsFollowed(event.game, SportsRepository.follows.value)
        // The channel in the window may be showing it: not before the video does.
        val waitMs = if (event.gameId in maybeWatched) settings.scoreDelaySeconds * 1_000L else 0L
        scope.launchSafely {
            if (waitMs > 0L) {
                delay(waitMs)
                // The app's own alert comes about now too, and [AlertCover] has forgotten the score by then.
                if (score) alertCover.detected(event.gameId, LiveTvClock.nowMs())
            }
            val told = awayFollow.onNews(event, followed, tells)
            if (score && told) alertCover.offered(event.gameId, LiveTvClock.nowMs())
            if (score && !told) alertCover.dropped(event.gameId)
        }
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
        if (awayRuns) awayWatched = watchedNow()
    }

    // ---- Cards ----

    private fun modeOf(event: CardEvent): CardMode =
        cardModeFor(event.leagueId, cardsOn, cardGameIsFollowed(event.game, SportsRepository.follows.value), choices)

    /** What the settings allow now: asked when a card is made and again when it would show. */
    private fun mayShow(event: CardEvent): Boolean {
        if (event.fantasy != null) return popupsWanted
        return event.leagueId !in settings.hiddenLeagues && cardModeAllows(modeOf(event), event) &&
            !(settings.hideScores && spoilerFree(event) == null)
    }

    private fun skip(event: CardEvent): Boolean = !mayShow(event) ||
        event.fantasy == null && followHoldsBackCard(follow.isOn, event.leagueId in follow.leaguesRun(), event.kind, settings.bigPlaysWhileFollowing)

    /** [skip] when a card would show: also one made before the channel changed to one that may be showing its game, until the video is there too. */
    private fun skipNow(event: CardEvent): Boolean {
        if (skip(event)) return true
        // A pop-up's own game can be the one watched too: a card of that one never gets here.
        val gameId = event.fantasy?.gameId ?: event.gameId
        val onScreen = gameId in maybeWatched || (event.fantasy != null && gameId == watchedId)
        return onScreen && LiveTvClock.nowMs() < event.atMs + settings.scoreDelaySeconds * 1_000L
    }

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
        queue.offer(event, now, watchedId, delayOf(event.gameId), ::skipNow)
        if (event.kind == CardKind.SCORE || event.kind == CardKind.FINAL) alertCover.offered(event.gameId, now)
        if (cardOffersSwitch(event) && !picker.hasSure(event.gameId)) {
            SportsRepository.undelayedEvents.value.firstOrNull { it.id == event.gameId }?.let { game ->
                scope.launchSafely { if (picker.search(game)) publish() }
            }
        }
        publish()
    }

    /** A fantasy pop-up, as a card of its own. It covers no alert: it doesn't tell the game's score the way a card does. */
    private fun onPopup(popup: FantasyPopup) {
        if (work == null || awayRuns || !popupsWanted) return
        queue.offer(fantasyCardEvent(popup), LiveTvClock.nowMs(), watchedId, delayOf(popup.gameId), ::skipNow)
        publish()
    }

    /** How long news of [gameId] waits for the video. */
    private fun delayOf(gameId: String): Long =
        cardDelayOnChannel(settings.scoreDelaySeconds * 1_000L, player.kind != PlayerKind.FILM_OR_EPISODE, watchedId, maybeWatched, gameId)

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
        if (isWatchedAway(gameId)) return true
        if (awayRuns) {
            delay(AWAY_ALERT_WAIT_MS)
            return withContext(lane) {
                gameId in watchedNow() || alertCover.covers(gameId, LiveTvClock.nowMs(), settings.scoreDelaySeconds * 1_000L + ALERT_WINDOW_MS)
            }
        }
        if (!SportsRepository.settings.value.scoreCards || !PlayerSeam.state.value.cardVisible) return false
        delay(ALERT_WAIT_MS)
        return withContext(lane) {
            player.cardVisible && alertCover.covers(gameId, LiveTvClock.nowMs(), settings.scoreDelaySeconds * 1_000L + ALERT_WINDOW_MS)
        }
    }

    /** The game in the small window while the viewer is in another app: no notification may give its score away. */
    fun isWatchedAway(gameId: String): Boolean = !awayFollow.gaveUp && gameId in awayWatched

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
        event.fantasy?.let { return ShownCard.Fantasy(it, cardNumber) }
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
        if (goTo(event.gameId, event.kind) == PlayerSwitchResult.OK) close(event, playingId = event.gameId)
    }

    /** Null: the game has no channel, or is over. What the viewer has to know is said here, except of NOT_POSSIBLE. */
    private suspend fun goTo(gameId: String, kind: CardKind): PlayerSwitchResult? {
        val now = LiveTvClock.nowMs()
        // The card may have been up for a while: a game that is over has nothing to go to.
        val game = SportsRepository.undelayedEvents.value.firstOrNull { it.id == gameId }
        val on = game?.state == GameState.LIVE || game?.state == GameState.PRE
        val channel = if (on) picker.channels(gameId, failed.failed(gameId, now)).firstOrNull() ?: picker.channels(gameId).firstOrNull() else null
        if (channel == null) {
            notice(CardsNotice.NO_CHANNEL_FOR_GAME)
            return null
        }
        val warn = streams.usedByOthers(channel)
        val before = follow.snapshot(player.channelKey)
        val pickedBefore = SportsLive.picked.value
        val picked = channel.key to gameId
        val keepsFollow = cardTapKeepsFollow(follow.isOn, kind)
        follow.expect(channel.key)
        SportsLive.picked.value = picked
        val result = PlayerSeam.openChannel(channel.key, game?.title)
        if (result != PlayerSwitchResult.OK) {
            follow.notMoved()
            if (SportsLive.picked.value == picked) SportsLive.picked.value = pickedBefore
            // NOT_POSSIBLE: a Watch Party or picture in picture keeps the player as it is; no channel was tried.
            if (result == PlayerSwitchResult.FAILED) notice(CardsNotice.CHANNEL_FAILED)
            return result
        }
        returnTo = Return(before, pickedBefore)
        if (keepsFollow) follow.movedTo(gameId)
        if (warn) notice(CardsNotice.WARN_STREAMS_IN_USE)
        return result
    }

    /** Whether a tapped notification of [gameId] is for the open player ([openFromLink]); if not, the game's page opens. */
    fun linkGoesToChannel(gameId: String): Boolean {
        val game = SportsRepository.undelayedEvents.value.firstOrNull { it.id == gameId }
        return gameLinkGoesToChannel(PlayerSeam.state.value, game?.state, game?.startMs ?: 0L, LiveTvClock.nowMs())
    }

    /**
     * A notification of [gameId] was tapped: to its channel as with a tapped card, whether cards and Follow the action are
     * on or not. Call it with the app in front. False: the game's page has to open.
     */
    suspend fun openFromLink(gameId: String): Boolean {
        start()
        return withContext(lane) {
            while (viewerJob?.isActive == true) viewerJob?.join()
            var inPlayer = false
            val job = scope.launchSafely { inPlayer = follow.whileViewerMoves { goFromLink(gameId) } }
            viewerJob = job
            job.join()
            inPlayer
        }
    }

    private suspend fun goFromLink(gameId: String): Boolean {
        // The player hears a moment later that the app is in front, and refuses until then.
        withTimeoutOrNull(LINK_FRONT_MS) { PlayerSeam.state.first { !it.open || it.busy != PlayerBusy.APP_IN_BACKGROUND } }
        if (!linkGoesToChannel(gameId)) return false
        player = seen(PlayerSeam.state.value)
        // A card has looked for its channels by the time it is tapped.
        if (!picker.hasSure(gameId)) {
            SportsRepository.undelayedEvents.value.firstOrNull { it.id == gameId }?.let { game ->
                withTimeoutOrNull(LINK_SEARCH_MS) { picker.search(game) }
            }
        }
        // On screen already, maybe on another of its channels than the first one: nothing changes.
        val now = PlayerSeam.state.value
        val plays = PlayerSeam.playingLink() != null && now.busy != PlayerBusy.ERROR && now.busy != PlayerBusy.ENDED
        if (plays && picker.channels(gameId).any { it.key == now.channelKey }) return true
        val result = goTo(gameId, CardKind.SCORE)
        if (result == PlayerSwitchResult.OK) return true
        val stays = withTimeoutOrNull(LINK_SETTLE_MS) { PlayerSeam.state.mapNotNull { gameLinkPlayerStays(it) }.first() }
            // Still opening its stream: the player shows that itself.
            ?: (PlayerSeam.state.value.busy == PlayerBusy.LOADING)
        if (stays && result == PlayerSwitchResult.NOT_POSSIBLE) notice(CardsNotice.CHANNEL_FAILED)
        return stays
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
        awayFollow.back()
        settings = SportsRepository.settings.value
        refreshWork()
        withTimeoutOrNull(FRESHEN_MS) {
            SportsRepository.undelayedEvents.first { it.isNotEmpty() }
            while (true) {
                round()
                val near = leaguesToRead(SportsRepository.undelayedEvents.value, LiveTvClock.nowMs(), cards = false)
                    .filter { SportsCatalog.league(it)?.espnPath != null } // the others have no scores to read
                if (near.all(freshness::isReady)) break
                delay(300L)
            }
        }
    }

    /** Switch was pressed on a goal notification; [done] is called once. */
    fun switchFromNotice(gameId: String, atMs: Long, done: () -> Unit) {
        start()
        val job = scope.launchSafely { awayFollow.onSwitchPressed(gameId, atMs, inFront = foreground) }
        scope.launchSafely {
            try {
                // iOS gives a pressed button about half a minute.
                withTimeoutOrNull(NOTICE_SWITCH_MS) { job.join() }
            } finally {
                done()
            }
        }
    }

    /**
     * A skip button of the small window: [forward] to the next game, else back to the game before. From any thread, and it
     * returns at once. True: Follow the action runs on a live channel and takes the press; false: the button does what it did.
     */
    fun skipInWindow(forward: Boolean): Boolean {
        val open = PlayerSeam.state.value
        if (_state.value.follow == null || !open.open || open.kind != PlayerKind.LIVE || !SportsRepository.settings.value.switchInWindow) return false
        scope.launchSafely { awayFollow.onSkip(forward) }
        return true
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
    /** Longer than a read takes to become usable ([LeagueFreshness], [ROUND_TICKS]). */
    private const val AWAY_ALERT_WAIT_MS = 5_000L
    private const val NOTICE_SWITCH_MS = 20_000L
    private const val LINK_FRONT_MS = 5_000L
    private const val LINK_SEARCH_MS = 8_000L
    private const val LINK_SETTLE_MS = 3_000L
    private const val ALERT_WINDOW_MS = 60_000L
}
