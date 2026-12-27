package com.nuvio.app.features.livetv.sports.fantasy

import com.nuvio.app.core.sync.AppForegroundMonitor
import com.nuvio.app.core.sync.AppVisibility
import com.nuvio.app.features.livetv.model.LiveTvClock
import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.SportsRepository
import com.nuvio.app.features.livetv.sports.cards.PLAYS_MAX_REQUESTS_PER_ROUND
import com.nuvio.app.features.livetv.sports.cards.PLAYS_PAGE_SIZE
import com.nuvio.app.features.livetv.sports.cards.PLAYS_PROBE_PAGE
import com.nuvio.app.features.livetv.sports.cards.launchSafely
import com.nuvio.app.features.livetv.sports.cards.nextPlaysPage
import com.nuvio.app.features.player.PlayerKind
import com.nuvio.app.features.player.PlayerSeam
import com.nuvio.app.features.player.PlayerSeamState
import kotlinx.atomicfu.atomic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile

/** [NO_WEEK]: outside the regular season, or the team has no part in that week. */
internal enum class FantasyPanelStatus { LOADING, READY, FAILED, NO_WEEK }

/** [panel] is set when [status] is READY. [offset]: the week shown, -1 the one before, 1 the next. */
internal data class FantasyPanelState(
    val status: FantasyPanelStatus = FantasyPanelStatus.LOADING,
    val panel: FantasyPanel? = null,
    val offset: Int = 0,
    val hasWeekBefore: Boolean = false,
    val hasWeekAfter: Boolean = false
)

private const val SLEEPER_EVERY_MS = 60_000L
private const val PLAYS_EVERY_MS = 10_000L
private const val PLAYS_PER_GAME_MS = 2_500L

/** One of Sleeper's answers: when it was last asked, how that went, and whether a starter was playing then. */
internal class FantasyReadMark {
    var at = 0L
    var failed = false
    var live = false

    /**
     * Once when a page or a player opens ([openedAt]), every minute while a starter plays, and once more after the last
     * whistle. A failed one is tried again after a minute; never twice within one.
     */
    fun isDue(live: Boolean, openedAt: Long, nowMs: Long): Boolean = when {
        at == 0L -> true
        nowMs - at < SLEEPER_EVERY_MS -> false
        else -> failed || live || this.live || at < openedAt
    }

    fun done(live: Boolean, failed: Boolean, nowMs: Long) {
        at = nowMs
        this.live = live
        this.failed = failed
    }
}

/** Every 10 seconds, less often with more than four games on: at most about 24 requests a minute. */
internal fun fantasyPlaysEveryMs(games: Int): Long = maxOf(PLAYS_EVERY_MS, games * PLAYS_PER_GAME_MS)

/**
 * The engine of fantasy. It works only while the app is in front, a team is connected, and either its page or card is on
 * screen ([view]) or pop-ups are on with a video open; otherwise it asks for nothing. Pop-ups are sent out as they are
 * found: the score delay and the place on screen are the score cards' work. None are made while Hide scores is on.
 *
 * All its state is confined to [lane], one thread at a time. The public functions may be called from anywhere.
 */
internal object FantasyLive {
    private val lane = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + lane)

    private val _connection = MutableStateFlow<FantasyConnection?>(null)
    /** The connected team; null: none. */
    val connection: StateFlow<FantasyConnection?> = _connection.asStateFlow()

    private val _offersConnect = MutableStateFlow(false)
    /** The "Connect Sleeper" card may be shown while no team is connected. False until the phone's own files were read. */
    val offersConnect: StateFlow<Boolean> = _offersConnect.asStateFlow()

    private val _popupsOn = MutableStateFlow(false)
    /** Whether a team is connected and its pop-ups are switched on. */
    val popupsOn: StateFlow<Boolean> = _popupsOn.asStateFlow()

    private val _panel = MutableStateFlow(FantasyPanelState())
    val panel: StateFlow<FantasyPanelState> = _panel.asStateFlow()

    private val _popups = MutableSharedFlow<FantasyPopup>(extraBufferCapacity = 32)
    val popups: SharedFlow<FantasyPopup> = _popups.asSharedFlow()

    @Volatile private var started = false

    private val repository = FantasyRepository()
    private val players = SleeperPlayers()
    private val tracker = FantasyPlayTracker()

    /** Connecting and disconnecting, one after the other. */
    private val changes = Mutex()
    private val kick = Channel<Unit>(Channel.CONFLATED)

    private var foreground = false
    private var sportsShown = true
    private var hideScores = false
    private var player = PlayerSeamState()
    /** What is open: the page and the cards; and of those the page alone, which shows the stats. */
    private var views = 0
    private var pageViews = 0
    private var retriedAt = 0L
    private var openedAt = 0L

    private var work: Job? = null
    private var playersJob: Job? = null
    private var scoresHold: AutoCloseable? = null

    private class Week {
        val matchupsMark = FantasyReadMark()
        val statsMark = FantasyReadMark()
        var matchups: List<SleeperMatchup>? = null
        var stats: Map<String, Map<String, Double>> = emptyMap()
    }

    private val weeks = HashMap<Int, Week>()
    private var offset = 0
    private var state: SleeperState? = null
    private var stateFailed = false
    private var rosters: List<SleeperRoster> = emptyList()
    private var users: List<SleeperLeagueUser> = emptyList()
    private var knownPlayers: Map<String, SleeperPlayer> = emptyMap()

    /** The page of each game's play list to go on from. */
    private val pages = HashMap<String, Int>()
    private val playsBackoff = HashMap<String, Long>()
    private var playsAt = 0L

    fun start() {
        if (started) return
        started = true
        scope.launchSafely {
            changes.withLock {
                FantasyStore.read()?.let {
                    _connection.value = it.connection
                    _popupsOn.value = it.popupsOn
                }
                _offersConnect.value = !FantasyStore.offerHidden()
            }
            refreshWork()
        }
        scope.launchSafely {
            AppForegroundMonitor.events().flowOn(Dispatchers.Main).collect {
                foreground = it == AppVisibility.Foreground
                refreshWork()
            }
        }
        scope.launchSafely {
            PlayerSeam.state.collect {
                val wanted = popupsWanted
                player = it
                if (popupsWanted && !wanted) opened()
                refreshWork()
            }
        }
        scope.launchSafely {
            SportsRepository.settings.map { it.showInSidebar to it.hideScores }.distinctUntilChanged().collect { (shown, hide) ->
                sportsShown = shown
                if (hide != hideScores) {
                    hideScores = hide
                    // What happens while scores are hidden is never told later: the next read is a first one again.
                    clearPlays()
                }
                refreshWork()
            }
        }
    }

    // ---- What the viewer does ----

    /**
     * The page or the card is on screen until the answer is closed. The card needs no [details]: its totals come with the
     * matchups, without the large list of stats. Closing the page goes back to this week.
     */
    fun view(details: Boolean = true): AutoCloseable {
        start()
        scope.launchSafely {
            views++
            if (details) pageViews++
            opened()
            refreshWork()
        }
        val closed = atomic(false)
        return AutoCloseable {
            if (closed.compareAndSet(expect = false, update = true)) scope.launchSafely {
                views--
                if (details) {
                    pageViews--
                    offset = 0
                }
                publish()
                refreshWork()
            }
        }
    }

    /** Shows this week (0), the one before (-1) or the next (1). */
    fun showWeek(offset: Int) {
        scope.launchSafely {
            this@FantasyLive.offset = offset.coerceIn(-1, 1)
            publish()
            kick.trySend(Unit)
        }
    }

    /** "Try again" on a page that has nothing to show. A second press within 5 seconds does nothing. */
    fun retry() {
        scope.launchSafely {
            val now = LiveTvClock.nowMs()
            if (now - retriedAt < RETRY_PRESS_MS) return@launchSafely
            retriedAt = now
            for (week in weeks.values) if (week.matchupsMark.failed) {
                week.matchupsMark.at = 0L
                week.matchupsMark.failed = false
            }
            repository.retryNow()
            stateFailed = false
            publish()
            opened()
        }
    }

    /** The "Connect Sleeper" card goes for good; the row in Sports settings stays. */
    fun hideConnectOffer() {
        start()
        scope.launchSafely {
            changes.withLock {
                _offersConnect.value = false
                FantasyStore.hideOffer()
            }
        }
    }

    fun setPopupsOn(on: Boolean) {
        scope.launchSafely {
            changes.withLock {
                val connection = _connection.value ?: return@withLock
                _popupsOn.value = on
                FantasyStore.write(FantasySaved(connection, on))
            }
            opened()
            refreshWork()
        }
    }

    /** Takes [connection] in the place of the one there is. Pop-ups start switched on. */
    suspend fun connect(connection: FantasyConnection) {
        start()
        // In the engine's own scope: a dialog that closes meanwhile doesn't stop it half-way.
        scope.launchSafely {
            changes.withLock {
                val popups = _connection.value == null || _popupsOn.value
                forgetTeam()
                _connection.value = connection
                _popupsOn.value = popups
                FantasyStore.write(FantasySaved(connection, popups))
            }
            opened()
            refreshWork()
        }.join()
    }

    /** Ends all work, then deletes everything fantasy kept on the phone. */
    fun disconnect() {
        start()
        scope.launchSafely {
            changes.withLock {
                forgetTeam()
                players.clear()
                FantasyStore.deleteAll()
            }
        }
    }

    // ---- When it works ----

    /** The same players a score card shows over: a live channel, a film or an episode. */
    private val popupsWanted: Boolean get() = _popupsOn.value && !hideScores && player.open && player.kind != PlayerKind.OTHER

    private fun opened() {
        openedAt = LiveTvClock.nowMs()
        kick.trySend(Unit)
    }

    private fun refreshWork() {
        val wanted = foreground && sportsShown && _connection.value != null && (views > 0 || popupsWanted)
        if (!wanted) {
            stopWork()
            return
        }
        if (work?.isActive == true) return
        SportsRepository.start()
        SportsRepository.wantAllSavedScores()
        openedAt = LiveTvClock.nowMs()
        work = scope.launchSafely {
            while (isActive) {
                try {
                    round(this)
                } catch (_: CancellationException) {
                    // A request can end in one of its own: only this work's own end stops the rounds.
                    ensureActive()
                } catch (_: Exception) {
                    // One bad answer doesn't stop the next. Not logged: a text could name the league.
                }
                withTimeoutOrNull(TICK_MS) { kick.receive() }
            }
        }
    }

    private fun stopWork(): Job? {
        val old = work
        work = null
        old?.cancel()
        holdScores(false)
        clearPlays()
        return old
    }

    private fun clearPlays() {
        tracker.clear()
        pages.clear()
        playsBackoff.clear()
        playsAt = 0L
    }

    /** No connection and nothing known of it; whatever was still being asked has ended. */
    private suspend fun forgetTeam() {
        _connection.value = null
        _popupsOn.value = false
        stopWork()?.join()
        repository.clear()
        weeks.clear()
        offset = 0
        state = null
        stateFailed = false
        rosters = emptyList()
        users = emptyList()
        knownPlayers = emptyMap()
        _panel.value = FantasyPanelState()
    }

    private fun holdScores(on: Boolean) {
        if (!on) {
            scoresHold?.close()
            scoresHold = null
        } else if (scoresHold == null) {
            scoresHold = SportsRepository.acquireMatchCenter(FANTASY_LEAGUE_ID)
        }
    }

    // ---- Rounds ----

    private suspend fun round(work: CoroutineScope) {
        val team = _connection.value ?: return
        val season = repository.state()
        state = season
        stateFailed = season == null
        val current = season?.let(::fantasyCurrentWeek)
        if (season == null || current == null) {
            holdScores(false)
            publish()
            return
        }
        // A first look at this week's games, before their states count below.
        if (SportsRepository.scoresReadAt(FANTASY_LEAGUE_ID) == 0L) holdScores(true)
        rosters = repository.rosters(team.leagueId)
        users = repository.users(team.leagueId)

        val live = gamesOfStarters(season, current).any { it.state == GameState.LIVE } ||
            // The page and the card show the opponent's points too.
            (views > 0 && gamesOf(playersOf(opponentLineupOf(weeks[current], team)), season, current).any { it.state == GameState.LIVE })
        val shown = (current + offset).coerceIn(FANTASY_FIRST_WEEK, FANTASY_LAST_WEEK)
        read(team, season, current, live, withStats = pageViews > 0 && shown == current)
        if (pageViews > 0 && shown != current) {
            if (shown < current) SportsRepository.wantPast()
            read(team, season, shown, live = false, withStats = true)
        }

        val ids = HashSet<String>()
        for (week in weeks.values) {
            lineupOf(week, team)?.let { ids += it }
            opponentLineupOf(week, team)?.let { ids += it }
        }
        rosters.firstOrNull { it.rosterId == team.rosterId }?.let { ids += it.players }
        if (ids.isNotEmpty()) knownPlayers = players.get(ids)
        publish()
        // Completed, not only cancelled: a stopped download still tidies up the files a new one would write.
        if (playersJob?.isCompleted != false && players.isDue(LiveTvClock.nowMs())) {
            playersJob = work.launchSafely {
                players.refresh()
                kick.trySend(Unit)
            }
        }

        val games = gamesOfStarters(season, current)
        val soon = LiveTvClock.nowMs() + KICKOFF_LEAD_MS
        holdScores(
            SportsRepository.scoresReadAt(FANTASY_LEAGUE_ID) == 0L ||
                games.any { it.state == GameState.LIVE || (it.state == GameState.PRE && it.startMs <= soon) }
        )
        readPlays(team, starters(current, team), games.filter { it.state == GameState.LIVE })
    }

    /** Matchups and, for the page, stats of [week] when they are due; the old ones stay when new ones can't be had. */
    private suspend fun read(team: FantasyConnection, season: SleeperState, week: Int, live: Boolean, withStats: Boolean) {
        val data = weeks.getOrPut(week) { Week() }
        if (data.matchupsMark.isDue(live, openedAt, LiveTvClock.nowMs())) {
            val answer = repository.matchups(team.leagueId, week)
            if (answer != null) data.matchups = answer
            data.matchupsMark.done(live, answer == null, LiveTvClock.nowMs())
        }
        val lineup = lineupOf(data, team)
        if (withStats && !lineup.isNullOrEmpty() && data.statsMark.isDue(live, openedAt, LiveTvClock.nowMs())) {
            // The points don't wait for the big list of stats.
            publish()
            val answer = repository.stats(season.season, week, lineup.toSet() + opponentLineupOf(data, team).orEmpty())
            if (answer != null) data.stats = answer
            data.statsMark.done(live, answer == null, LiveTvClock.nowMs())
        }
    }

    private fun lineupOf(week: Week?, team: FantasyConnection): List<String>? =
        week?.matchups?.firstOrNull { it.rosterId == team.rosterId }?.lineup()

    private fun opponentLineupOf(week: Week?, team: FantasyConnection): List<String>? {
        val matchups = week?.matchups ?: return null
        return matchups.firstOrNull { it.rosterId == team.rosterId }?.let { opponentOf(it, matchups) }?.lineup()
    }

    private fun playersOf(lineup: List<String>?): List<SleeperPlayer> = lineup.orEmpty().mapNotNull { knownPlayers[it] }

    /** My own only: the pop-ups are made from these. */
    private fun starters(week: Int, team: FantasyConnection): List<SleeperPlayer> = playersOf(lineupOf(weeks[week], team))

    /** This week's games with a starter in them, by the newest scores. */
    private fun gamesOfStarters(season: SleeperState, week: Int): List<SportsEvent> {
        val team = _connection.value ?: return emptyList()
        return gamesOf(starters(week, team), season, week)
    }

    private fun gamesOf(players: List<SleeperPlayer>, season: SleeperState, week: Int): List<SportsEvent> {
        val window = fantasyWeekWindow(season, week, LiveTvClock.nowMs())
        return fantasyStarterGames(SportsRepository.undelayedEvents.value.filter { it.startMs in window }, players)
    }

    // ---- Plays ----

    private suspend fun readPlays(team: FantasyConnection, starters: List<SleeperPlayer>, live: List<SportsEvent>) {
        if (!popupsWanted) {
            clearPlays()
            return
        }
        val now = LiveTvClock.nowMs()
        val liveIds = live.mapTo(HashSet()) { it.id }
        // A game that has just ended is read one last time.
        val ended = SportsRepository.undelayedEvents.value.filter { it.id in pages && it.id !in liveIds }
        val games = live + ended
        if (games.isEmpty() || now - playsAt < fantasyPlaysEveryMs(games.size) - TIMER_SLACK_MS) return
        playsAt = now
        val scoring = repository.league(team.leagueId)?.scoring ?: return
        val athletes = fantasyRostersNeeded(starters, games).flatMap { repository.teamAthletes(it) }
        val refs = fantasyStarterRefs(starters, games, athletes)
        if (refs.isNotEmpty()) for (game in games) readPlays(game, refs, scoring)
        tracker.retainOnly(liveIds)
        pages.keys.retainAll(liveIds)
        playsBackoff.keys.retainAll(liveIds)
    }

    private suspend fun readPlays(game: SportsEvent, refs: List<FantasyStarterRef>, scoring: Map<String, Long>) {
        if ((playsBackoff[game.id] ?: 0L) > LiveTvClock.nowMs()) return
        var page = pages[game.id] ?: PLAYS_PROBE_PAGE
        repeat(PLAYS_MAX_REQUESTS_PER_ROUND) {
            val answer = SportsRepository.playsPageRaw(game, page, PLAYS_PAGE_SIZE)?.let(::parseFantasyPlaysPage)
            val now = LiveTvClock.nowMs()
            if (answer == null) {
                playsBackoff[game.id] = now + PLAYS_BACKOFF_MS
                return
            }
            // Past the end the page is empty: only a page there is, or a game without any play yet, makes the first read.
            if (page <= answer.pageCount || answer.pageCount <= 0) {
                val new = tracker.update(game.id, answer.plays.flatMap { fantasyPlayLines(it, refs, scoring, game) })
                if (popupsWanted) for (popup in fantasyPopups(new, game.id, now)) _popups.tryEmit(popup)
            }
            val next = nextPlaysPage(page, answer.pageCount)
            // Only a game not read yet starts at page 1: one empty answer mid-game must not bring all its plays back as new.
            page = next ?: if (answer.pageCount <= 0 && page == PLAYS_PROBE_PAGE) 1 else page
            pages[game.id] = page
            if (next == null) return
        }
    }

    // ---- What is shown ----

    private fun publish() {
        val team = _connection.value ?: return
        val season = state
        val current = season?.let(::fantasyCurrentWeek)
        if (season == null || current == null) {
            val status = when {
                season != null -> FantasyPanelStatus.NO_WEEK
                stateFailed -> FantasyPanelStatus.FAILED
                else -> FantasyPanelStatus.LOADING
            }
            _panel.value = FantasyPanelState(status, offset = offset)
            return
        }
        val week = (current + offset).coerceIn(FANTASY_FIRST_WEEK, FANTASY_LAST_WEEK)
        val data = weeks[week]
        val matchups = data?.matchups
        val panel = if (data == null || matchups == null) null else buildFantasyPanel(
            leagueName = team.leagueName, week = week, rosterId = team.rosterId, matchups = matchups, rosters = rosters, users = users,
            players = knownPlayers, stats = data.stats, games = SportsRepository.known.value,
            window = fantasyWeekWindow(season, week, LiveTvClock.nowMs())
        )
        val status = when {
            matchups == null -> if (data?.matchupsMark?.failed == true) FantasyPanelStatus.FAILED else FantasyPanelStatus.LOADING
            panel == null -> FantasyPanelStatus.NO_WEEK
            knownPlayers.isEmpty() && players.isMissing() -> FantasyPanelStatus.LOADING
            else -> FantasyPanelStatus.READY
        }
        _panel.value = FantasyPanelState(
            status = status,
            panel = panel.takeIf { status == FantasyPanelStatus.READY },
            offset = offset,
            hasWeekBefore = offset > -1 && week > FANTASY_FIRST_WEEK,
            hasWeekAfter = offset < 1 && week < FANTASY_LAST_WEEK
        )
    }

    private const val TICK_MS = 10_000L
    private const val RETRY_PRESS_MS = 5_000L
    private const val TIMER_SLACK_MS = 500L
    private const val KICKOFF_LEAD_MS = 10 * 60_000L
    private const val PLAYS_BACKOFF_MS = 60_000L
}
