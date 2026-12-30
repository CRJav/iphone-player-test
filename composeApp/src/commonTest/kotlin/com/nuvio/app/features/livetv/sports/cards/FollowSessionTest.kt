package com.nuvio.app.features.livetv.sports.cards

import com.nuvio.app.features.livetv.data.StreamProvider
import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.Side
import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.SportsFollows
import com.nuvio.app.features.livetv.sports.SportsSettings
import com.nuvio.app.features.livetv.sports.TeamInfo
import com.nuvio.app.features.player.PlayerBusy
import com.nuvio.app.features.player.PlayerFailure
import com.nuvio.app.features.player.PlayerKind
import com.nuvio.app.features.player.PlayerSeamState
import com.nuvio.app.features.player.PlayerSwitchResult
import com.nuvio.app.features.player.WindowKind
import com.nuvio.app.features.player.WindowStopReason
import com.nuvio.app.features.player.WindowSwitchResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Whole runs of Follow the action, in front and in the small window, with a clock, games, channels and a player of their own. */
@OptIn(ExperimentalCoroutinesApi::class)
class FollowSessionTest {
    private val nfl = "football/nfl"
    private val nba = "basketball/nba"

    private class World(startMs: Long) : FollowWorld {
        var now = startMs
        override var events: List<SportsEvent> = emptyList()
        /** A quiet time of 5 minutes, unless a test says otherwise. */
        override var settings = SportsSettings(scoreDelaySeconds = 0, followQuietMinutes = 5, switchInWindow = true, goalNotificationsAway = true)
        override var player = PlayerSeamState()
        override var picked: Pair<String, String>? = null
        override var windowKind = WindowKind.NONE
        override var awaySinceMs: Long? = null
        override var locked = false
        override var inParty = false
        var calling = false
        /** The games gone to, by the player in front and in the window. */
        val inFront = ArrayList<String>()
        val inWindow = ArrayList<String>()
        val lines = ArrayList<String>()
        var windowResult = WindowSwitchResult.OK
        /** The channels that don't play in the window. */
        val deadChannels = HashSet<String>()
        /** Whether the window plays now. */
        var plays = true
        /** How often the window was given up, and extra time was asked for and given back. */
        var stops = 0
        var timeAsked = 0
        var timeGivenBack = 0
        /** Set: a switch in the window takes until it is completed. */
        var gate: CompletableDeferred<Unit>? = null

        override fun nowMs() = now
        override val follows = SportsFollows()
        override fun followedLeagueIds(): Set<String> = emptySet()
        override fun gameOn(channelKey: String): String? = null
        override val viewerChanges = 0

        override suspend fun switchTo(channelKey: String, automatic: Boolean, nowTitle: String?): PlayerSwitchResult {
            if (automatic && player.busy != null) return PlayerSwitchResult.NOT_POSSIBLE
            player = player.copy(channelKey = channelKey)
            inFront += channelKey.substringAfter(':')
            return PlayerSwitchResult.OK
        }

        override suspend fun windowPlays() = plays
        override suspend fun inCall() = calling

        override suspend fun switchInWindow(channelKey: String, nowTitle: String?): WindowSwitchResult {
            gate?.await()
            val result = if (channelKey in deadChannels) WindowSwitchResult.FAILED else windowResult
            plays = result == WindowSwitchResult.OK
            if (result == WindowSwitchResult.OK) {
                player = player.copy(channelKey = channelKey)
                inWindow += channelKey.substringAfter(':')
            }
            return result
        }

        override suspend fun stopInWindow(why: WindowStopReason, closeWindow: Boolean) {
            stops++
        }

        override suspend fun extraTime(name: String): () -> Unit {
            timeAsked++
            return { timeGivenBack++ }
        }

        var allowed = true
        override fun notificationsAllowed() = allowed
        override fun log(text: String) {
            lines += text
        }
    }

    /** Every game has the channels in [byGame], or one on the provider that plays. */
    private class Picker : CardChannelPicker() {
        val byGame = HashMap<String, List<LiveChannel>>()

        private fun of(gameId: String) = byGame[gameId] ?: listOf(testChannel("one", gameId))
        override fun hasSure(gameId: String, skip: Set<String>) = of(gameId).any { it.key !in skip }
        override suspend fun channels(gameId: String, skip: Set<String>) = of(gameId).filter { it.key !in skip }
        override suspend fun search(event: SportsEvent) = hasSure(event.id, emptySet())
        override fun maySearch(gameId: String) = false
        override fun channel(key: String): LiveChannel? = testChannel(key.substringBefore(':'), key.substringAfter(':'))
    }

    private class Streams(private val world: World) : CardStreams() {
        /** Allowed and in use, by playlist; one that isn't here doesn't tell. */
        val counts = hashMapOf<String, Pair<Int?, Int?>>("one" to Pair(1, 0))
        /** Answers of a moment ago, for whoever doesn't ask past them. */
        val kept = HashMap<String, Pair<Int?, Int?>>()
        private val leftAt = HashMap<StreamProvider, Long>()
        /** Called when a provider is asked. */
        var onAsk: () -> Unit = {}
        private val byProvider get() = counts.mapKeys { providerOf(testChannel(it.key, "")) }

        override suspend fun playing(): StreamProvider? = world.player.channelKey?.let { providerOf(testChannel(it.substringBefore(':'), "")) }
        override fun providerOf(channel: LiveChannel): StreamProvider = StreamProvider.of(channel.sourceId, "", emptyList())
        override fun position(channel: LiveChannel): Int? = listOf("one", "two", "three").indexOf(channel.sourceId) + 1
        override fun recording(): Set<StreamProvider> = emptySet()
        override fun left(provider: StreamProvider) {
            leftAt[provider] = world.now
        }

        fun left(playlist: String) = left(providerOf(testChannel(playlist, "")))
        fun wasLeft(playlist: String) = providerOf(testChannel(playlist, "")) in leftAt
        override fun lookAgainAt(provider: StreamProvider): Long? = leftAt[provider]?.plus(JustClosed.LAG_MS)?.takeIf { world.now < it }
        override fun look(playing: StreamProvider?, asks: Int, again: Boolean): StreamLook<StreamProvider> =
            StreamLook(playing, emptyMap(), asks, { true }) { provider ->
                onAsk()
                val old = if (again) null else kept.entries.firstOrNull { (playlist, _) -> providerOf(testChannel(playlist, "")) == provider }?.value
                old ?: byProvider[provider] ?: Pair(null, null)
            }
        override suspend fun usedByOthers(channel: LiveChannel) = false
    }

    private class Told : AwayNotifier {
        val scores = ArrayList<String>()
        val stayed = ArrayList<CardsNotice>()
        val held = ArrayList<FollowHold>()
        val games = ArrayList<String>()
        /** The game of the notification that is there now. */
        var gameThere: String? = null
        /** Set: [wentTo] takes until it is completed. */
        var gate: CompletableDeferred<Unit>? = null
        var others = 0

        override suspend fun score(word: AwayWord, names: String, gameId: String, league: String, atMs: Long, inWindow: Boolean) {
            scores += gameId
        }

        override suspend fun stayed(why: CardsNotice, gameId: String) {
            stayed += why
        }

        override suspend fun stopped(following: Boolean, gameId: String) {
            others++
        }

        override suspend fun tooMany(gameId: String) {
            others++
        }

        override suspend fun held(why: FollowHold, gameId: String) {
            held += why
        }

        override suspend fun open(names: String, gameId: String) {
            others++
        }

        override suspend fun wentTo(names: String, league: String, gameId: String) {
            gate?.await()
            games += gameId
            gameThere = gameId
        }

        override fun forgetGame() {
            gameThere = null
        }
    }

    private inner class Session(private val test: TestScope) {
        val world = World(1_798_308_000_000L)
        val picker = Picker()
        val streams = Streams(world)
        val told = Told()
        /** Leagues whose scores aren't read. */
        val unread = HashSet<String>()
        private val failed = FailedPicks<String>()
        val follow = FollowRunner(test.backgroundScope, picker, streams, failed, { emptyMap() }, { it !in unread }, {}, {}, world)
        val away: AwayFollow = AwayFollow(test.backgroundScope, picker, streams, failed, follow, { world.player.channelKey },
            { it == follow.gameId || it == movingTo() }, { _, _ -> }, world, told)

        private fun movingTo(): String? = away.movingTo

        fun games(vararg ids: String) {
            world.events = ids.map { game(it) }
        }

        fun set(id: String, state: GameState) {
            world.events = world.events.map { if (it.id == id) it.copy(state = state) else it }
        }

        /** Follow the action plays game a. */
        suspend fun start() {
            assertEquals(FollowStart.Play("one:a", "a"), assertIs<FollowStart.Play>(follow.prepare(setOf(nfl, nba), force = false) {}))
            world.plays = true
            world.player = PlayerSeamState(open = true, kind = PlayerKind.LIVE, channelKey = "one:a")
            follow.tick(world.player, world.now)
            assertEquals("a", follow.gameId)
        }

        fun seconds(count: Int) = repeat(count) {
            world.now += 1_000L
            if (world.windowKind == WindowKind.AWAY) away.tick() else follow.tick(world.player, world.now)
            test.runCurrent()
        }

        fun leave() {
            world.windowKind = WindowKind.AWAY
            world.awaySinceMs = world.now
            world.player = world.player.copy(busy = PlayerBusy.APP_IN_BACKGROUND)
            away.left()
        }

        fun comeBack() {
            world.windowKind = WindowKind.NONE
            world.awaySinceMs = null
            world.player = world.player.copy(busy = null)
            away.back()
        }

        fun news(id: String, kind: CardKind = CardKind.SCORE, atMs: Long = world.now, followOnly: Boolean = false) {
            val word = if (kind == CardKind.START) CardWord.START else CardWord.SCORE
            val event = CardEvent(kind, word, world.events.first { it.id == id }.toCardGame()!!, atMs, followOnly = followOnly)
            if (world.windowKind == WindowKind.AWAY) test.backgroundScope.launch { away.onNews(event, followed = false, tells = !followOnly) } else follow.onEvent(event)
            test.runCurrent()
        }

        fun skipsDone() = test.runCurrent()

        /** Time in which something waits inside a switch. */
        fun waitFor(ms: Long) {
            world.now += ms
            test.advanceTimeBy(ms)
            test.runCurrent()
        }

        fun logged(text: String) = world.lines.count { text in it }

        fun skip(forward: Boolean) {
            test.backgroundScope.launch { away.onSkip(forward) }
            test.runCurrent()
        }
    }

    private fun side(id: String, home: Boolean, league: String) = Side(TeamInfo(league, id, id, id, id, null, null, null, null), "0", null, false, home)

    private fun game(id: String, league: String = nfl) =
        SportsEvent(id, league, 0L, true, GameState.LIVE, "Game $id", null, null, side("$id-1", false, league), side("$id-2", true, league))

    private fun session(vararg games: String, block: suspend Session.() -> Unit) = runTest {
        val session = Session(this)
        session.games(*games)
        session.start()
        session.block()
    }

    // ---- In front ----

    @Test
    fun afterFiveQuietMinutesItMovesAlsoWhenTheControlsWereOpenAndThenToAScore() = session("a", "b", "c") {
        seconds(280)
        world.player = world.player.copy(busy = PlayerBusy.CONTROLS_VISIBLE)
        seconds(60)
        assertEquals(emptyList(), world.inFront)
        world.player = world.player.copy(busy = null)
        seconds(20)
        assertEquals(listOf("b"), world.inFront)
        // A score within the first minute there waits for the rest of it.
        seconds(10)
        news("c")
        seconds(30)
        assertEquals(listOf("b"), world.inFront)
        seconds(30)
        assertEquals(listOf("b", "c"), world.inFront)
    }

    @Test
    fun itMovesAfterTheChosenQuietTime() = session("a", "b") {
        world.settings = world.settings.copy(followQuietMinutes = SportsSettings.DEFAULT_FOLLOW_QUIET_MINUTES)
        seconds(177)
        assertEquals(emptyList(), world.inFront)
        seconds(5)
        assertEquals(listOf("b"), world.inFront)
    }

    @Test
    fun aShorterQuietTimeChosenMeanwhileIsAnnouncedFirst() = session("a", "b") {
        seconds(100)
        world.settings = world.settings.copy(followQuietMinutes = 1)
        // The time is nearly over at once, so the channels of the other games are looked for first; then all 15 seconds follow.
        seconds(1)
        assertNull(follow.shown()?.switchAtMs)
        seconds(1)
        assertEquals(world.now + 15_000L, follow.shown()?.switchAtMs)
        seconds(13)
        assertEquals(emptyList(), world.inFront)
        seconds(4)
        assertEquals(listOf("b"), world.inFront)
        world.settings = world.settings.copy(followQuietMinutes = 0)
        seconds(400)
        assertEquals(listOf("b"), world.inFront)
    }

    @Test
    fun controlsOpenedDuringTheProvidersAnswerDoNotRestartTheFiveMinutes() = session("a", "b") {
        streams.onAsk = {
            streams.onAsk = {}
            world.player = world.player.copy(busy = PlayerBusy.CONTROLS_VISIBLE)
        }
        seconds(305)
        assertEquals(PlayerBusy.CONTROLS_VISIBLE, world.player.busy)
        assertEquals(emptyList(), world.inFront)
        world.player = world.player.copy(busy = null)
        seconds(30)
        assertEquals(listOf("b"), world.inFront)
    }

    @Test
    fun aGameThatEndedBeforeTheLeaguesWereReadLeadsOnSoonAfter() = session("a", "b") {
        seconds(62)
        unread += nfl
        set("a", GameState.POST)
        seconds(5)
        assertEquals(emptyList(), world.inFront)
        unread.clear()
        seconds(10)
        assertEquals(listOf("b"), world.inFront)
    }

    // ---- In the small window ----

    @Test
    fun aGameThatStartsSoonAfterLeavingIsGoneToSixtySecondsAfterTheStart() = session("a", "b", "d") {
        seconds(30)
        leave()
        seconds(20)
        news("d", CardKind.START)
        seconds(8)
        assertEquals(emptyList(), world.inWindow)
        seconds(4)
        assertEquals(listOf("d"), world.inWindow)
        assertEquals("d", follow.gameId)
        assertNull(follow.keptNews)
    }

    @Test
    fun theQuietTimeGoesOnInTheWindowAndMovesIt() = session("a", "b", "c") {
        seconds(100)
        leave()
        seconds(190)
        assertEquals(emptyList(), world.inWindow)
        seconds(15)
        assertEquals(listOf("b"), world.inWindow)
        seconds(310)
        assertEquals(listOf("b", "c"), world.inWindow)
    }

    @Test
    fun theWindowMovesAfterTheChosenQuietTime() = session("a", "b") {
        world.settings = world.settings.copy(followQuietMinutes = SportsSettings.DEFAULT_FOLLOW_QUIET_MINUTES)
        leave()
        seconds(177)
        assertEquals(emptyList(), world.inWindow)
        seconds(5)
        assertEquals(listOf("b"), world.inWindow)
    }

    @Test
    fun aGameThatEndedLeadsToTheNext() = session("a", "b") {
        leave()
        seconds(70)
        set("a", GameState.POST)
        seconds(2)
        assertEquals(listOf("b"), world.inWindow)
    }

    @Test
    fun aLockedPhoneHoldsTheQuietMoveUntilItIsUnlocked() = session("a", "b") {
        leave()
        world.locked = true
        seconds(320)
        assertEquals(emptyList(), world.inWindow)
        world.locked = false
        seconds(2)
        assertEquals(listOf("b"), world.inWindow)
    }

    @Test
    fun keptNewsIsDroppedAfterFiveMinutes() = session("a", "b", "d") {
        seconds(70)
        leave()
        world.calling = true
        news("d")
        assertEquals("d", follow.keptNews?.gameId)
        seconds(299)
        assertEquals("d", follow.keptNews?.gameId)
        seconds(3)
        assertNull(follow.keptNews)
        assertEquals(emptyList(), world.inWindow)
    }

    @Test
    fun keptNewsOfAGameThatIsOverIsDropped() = session("a", "b", "d") {
        leave()
        seconds(10)
        news("d")
        set("d", GameState.POST)
        seconds(100)
        assertEquals(emptyList(), world.inWindow)
        assertNull(follow.keptNews)
    }

    @Test
    fun theNewestNewsIsKeptAndNoneIsToldTwice() = session("a", "b", "d", "e") {
        leave()
        seconds(10)
        news("d")
        seconds(5)
        news("e")
        // Held back for the video: older than what waits.
        news("d", atMs = world.now - 3_000L)
        assertEquals("e", follow.keptNews?.gameId)
        val scores = told.scores.size
        seconds(60)
        assertEquals(listOf("e"), world.inWindow)
        assertEquals(scores, told.scores.size)
    }

    @Test
    fun newsWhileLockedOrPausedIsNotKept() = session("a", "d") {
        seconds(70)
        leave()
        world.locked = true
        news("d")
        assertNull(follow.keptNews)
        world.locked = false
        world.player = world.player.copy(viewerPaused = true)
        news("d")
        assertNull(follow.keptNews)
        assertEquals(emptyList(), world.inWindow)
    }

    @Test
    fun aPauseDropsNewsThatWaits() = session("a", "d") {
        leave()
        seconds(10)
        news("d")
        world.player = world.player.copy(viewerPaused = true)
        seconds(2)
        assertNull(follow.keptNews)
    }

    @Test
    fun keptNewsIsGoneToAfterTheReturn() = session("a", "b", "d") {
        seconds(20)
        leave()
        seconds(5)
        news("d")
        val scores = told.scores.size
        seconds(5)
        comeBack()
        seconds(20)
        assertEquals("d", follow.keptNews?.gameId)
        assertEquals(emptyList(), world.inFront)
        seconds(15)
        assertEquals(listOf("d"), world.inFront)
        assertEquals(emptyList(), world.inWindow)
        assertEquals(scores, told.scores.size)
    }

    @Test
    fun twoScoresOfOneReadMakeOneSwitch() = session("a", "d", "e") {
        seconds(70)
        leave()
        val gate = CompletableDeferred<Unit>()
        world.gate = gate
        news("d")
        news("e")
        gate.complete(Unit)
        seconds(1)
        assertEquals(listOf("d"), world.inWindow)
        assertEquals("e", follow.keptNews?.gameId)
        // A minute on every game, also after a move by itself.
        seconds(50)
        assertEquals(listOf("d"), world.inWindow)
        seconds(12)
        assertEquals(listOf("d", "e"), world.inWindow)
    }

    @Test
    fun newsAMinuteAfterAMoveByItselfGoesAtOnce() = session("a", "b", "d") {
        leave()
        seconds(62)
        news("b")
        seconds(60)
        news("d")
        assertEquals(listOf("b", "d"), world.inWindow)
    }

    @Test
    fun afterASkipTheSameTimesCount() = session("a", "b", "c") {
        world.settings = world.settings.copy(followQuietMinutes = 1)
        leave()
        seconds(30)
        skip(forward = true)
        assertEquals(listOf("b"), world.inWindow)
        seconds(58)
        assertEquals(listOf("b"), world.inWindow)
        seconds(4)
        assertEquals(listOf("b", "c"), world.inWindow)
        skip(forward = false)
        seconds(60)
        news("c")
        assertEquals(listOf("b", "c", "b", "c"), world.inWindow)
    }

    @Test
    fun aMoveEveryMinuteNeverRunsIntoTheHourlyLimit() = session("a", "b", "c") {
        world.settings = world.settings.copy(followQuietMinutes = 1)
        leave()
        seconds(6_600)
        assertTrue(world.inWindow.size > 100)
        assertEquals(0, logged("hourly limit"))
        assertEquals(emptyList(), told.held)
    }

    @Test
    fun switchedOffNothingMoves() = session("a", "b", "d") {
        world.settings = world.settings.copy(switchInWindow = false)
        leave()
        seconds(70)
        news("d")
        seconds(400)
        assertEquals(emptyList(), world.inWindow)
        assertNull(follow.keptNews)
    }

    @Test
    fun aBasketNeitherReplacesATouchdownNorGoesBeforeIt() = session("a", "b", "d") {
        leave()
        seconds(10)
        news("b", followOnly = true)
        assertEquals("b", follow.keptNews?.gameId)
        news("d")
        assertEquals("d", follow.keptNews?.gameId)
        seconds(5)
        news("b", followOnly = true)
        assertEquals("d", follow.keptNews?.gameId)
        seconds(50)
        assertEquals(listOf("d"), world.inWindow)
    }

    @Test
    fun aGameOfALeagueThatIsNotReadIsNeverChosen() = session("a") {
        world.events = world.events + game("b", nba)
        unread += nba
        leave()
        skip(forward = true)
        assertEquals(listOf(CardsNotice.NO_OTHER_LIVE_GAME), told.stayed)
        seconds(320)
        set("a", GameState.POST)
        seconds(70)
        assertEquals(emptyList(), world.inWindow)
        unread.clear()
        seconds(70)
        assertEquals(listOf("b"), world.inWindow)
    }

    // ---- A basket for Follow alone ----

    /** Makes [id] an NBA game in its 4th quarter. */
    private fun Session.fourthQuarter(id: String, away: Int, home: Int, clock: String) {
        world.events = world.events.map {
            if (it.id != id) it
            else it.copy(leagueId = nba, status = "4th · $clock", away = it.away?.copy(score = "$away"), home = it.home?.copy(score = "$home"))
        }
    }

    @Test
    fun aBasketLeavesACloseFinishAloneAndAScoreDoesNot() = session("a", "b") {
        fourthQuarter("a", 88, 90, "8:00")
        fourthQuarter("b", 88, 90, "8:00")
        seconds(62)
        news("b", followOnly = true)
        seconds(2)
        assertNull(follow.keptNews)
        assertEquals(emptyList(), world.inFront)
        news("b")
        assertEquals(listOf("b"), world.inFront)
        leave()
        seconds(62)
        news("a", followOnly = true)
        seconds(2)
        assertNull(follow.keptNews)
        assertEquals(emptyList(), world.inWindow)
        news("a")
        assertEquals(listOf("a"), world.inWindow)
    }

    @Test
    fun aBasketTakesItFromALopsidedGameInItsLastFiveMinutes() = session("a", "b") {
        fourthQuarter("a", 70, 90, "4:00")
        fourthQuarter("b", 88, 90, "8:00")
        seconds(62)
        news("b", followOnly = true)
        assertEquals(listOf("b"), world.inFront)
        fourthQuarter("b", 88, 110, "4:00")
        leave()
        seconds(62)
        news("a", followOnly = true)
        assertEquals(listOf("a"), world.inWindow)
    }

    @Test
    fun aBasketThatWaitsIsDroppedWhenTheFollowedGameIsCloseByThen() = session("a", "b") {
        fourthQuarter("a", 70, 90, "9:00")
        seconds(10)
        news("b", followOnly = true)
        fourthQuarter("a", 88, 90, "8:00")
        seconds(40)
        assertEquals("b", follow.keptNews?.gameId)
        seconds(15)
        assertNull(follow.keptNews)
        assertEquals(emptyList(), world.inFront)
        // The same in the window, a minute after it came to b.
        news("b")
        assertEquals(listOf("b"), world.inFront)
        leave()
        seconds(10)
        news("a", followOnly = true)
        assertEquals("a", follow.keptNews?.gameId)
        fourthQuarter("b", 88, 90, "8:00")
        seconds(55)
        assertNull(follow.keptNews)
        assertEquals(emptyList(), world.inWindow)
    }

    // ---- Which game it went to ----

    @Test
    fun aMoveByItselfNamesTheGameWhenSwitchedOn() = session("a", "b", "c", "d") {
        world.settings = world.settings.copy(gameNotificationsAway = true)
        leave()
        seconds(62)
        news("b")
        assertEquals(listOf("b"), told.games)
        // The quiet time, the end of the game, a stream that died.
        seconds(305)
        assertEquals(listOf("b", "c"), told.games)
        set("c", GameState.POST)
        seconds(62)
        assertEquals(listOf("b", "c", "d"), told.games)
        world.plays = false
        seconds(22)
        assertEquals(4, told.games.size)
        assertEquals(world.inWindow, told.games)
    }

    @Test
    fun aPressOrARefusedSwitchNamesNoGame() = session("a", "b", "c") {
        world.settings = world.settings.copy(gameNotificationsAway = true)
        leave()
        skip(forward = true)
        away.onSwitchPressed("c", world.now, inFront = false)
        assertEquals(listOf("b", "c"), world.inWindow)
        // Also when the game asked for is dead and another one takes its place.
        world.deadChannels += "one:b"
        away.onSwitchPressed("b", world.now, inFront = false)
        assertEquals(listOf("b", "c", "a"), world.inWindow)
        world.windowResult = WindowSwitchResult.REFUSED
        seconds(62)
        news("c")
        assertEquals(emptyList(), told.games)
    }

    @Test
    fun theNamedGameGoesWithAPressThatMovesItAndWithTheReturn() = session("a", "b", "c") {
        world.settings = world.settings.copy(gameNotificationsAway = true)
        leave()
        seconds(62)
        news("b")
        assertEquals("b", told.gameThere)
        // Refused, so it is still true.
        world.windowResult = WindowSwitchResult.REFUSED
        away.onSwitchPressed("c", world.now, inFront = false)
        assertEquals("b", told.gameThere)
        world.windowResult = WindowSwitchResult.OK
        skip(forward = true)
        assertEquals(listOf("b", "c"), world.inWindow)
        assertNull(told.gameThere)
        seconds(62)
        news("a")
        assertEquals("a", told.gameThere)
        away.onSwitchPressed("b", world.now, inFront = false)
        assertNull(told.gameThere)
        seconds(62)
        news("c")
        assertEquals("c", told.gameThere)
        comeBack()
        assertNull(told.gameThere)
    }

    @Test
    fun aNamedGameStillOnItsWayNeverComesAfterASkipOrTheReturn() = session("a", "b", "c") {
        world.settings = world.settings.copy(gameNotificationsAway = true)
        leave()
        seconds(62)
        val first = CompletableDeferred<Unit>()
        told.gate = first
        news("b")
        skip(forward = true)
        first.complete(Unit)
        seconds(1)
        assertEquals(listOf("b", "c"), world.inWindow)
        val second = CompletableDeferred<Unit>()
        told.gate = second
        seconds(61)
        news("a")
        assertEquals(listOf("b", "c", "a"), world.inWindow)
        comeBack()
        second.complete(Unit)
        skipsDone()
        assertEquals(emptyList(), told.games)
    }

    @Test
    fun aMoveThatEndsAfterTheReturnNamesNoGame() = session("a", "b") {
        world.settings = world.settings.copy(gameNotificationsAway = true)
        leave()
        seconds(62)
        val gate = CompletableDeferred<Unit>()
        world.gate = gate
        news("b")
        // The app is open again, and the window is still closing.
        world.awaySinceMs = null
        away.back()
        gate.complete(Unit)
        skipsDone()
        assertEquals("b", follow.gameId)
        assertEquals(emptyList(), told.games)
    }

    @Test
    fun switchedOffOrNotAllowedNoGameIsNamed() = session("a", "b", "c") {
        leave()
        seconds(62)
        news("b")
        world.settings = world.settings.copy(gameNotificationsAway = true)
        world.allowed = false
        seconds(62)
        news("c")
        assertEquals(listOf("b", "c"), world.inWindow)
        assertEquals(emptyList(), told.games)
    }

    // ---- What holds it for long ----

    /** News waits for a provider whose only stream another device has, since a minute after leaving. */
    private fun Session.newsOfAFullProvider() {
        streams.counts["two"] = Pair(1, 1)
        picker.byGame["b"] = listOf(testChannel("two", "b"))
        leave()
        seconds(62)
        news("b")
        assertEquals("b", follow.keptNews?.gameId)
    }

    @Test
    fun aHoldOfThreeMinutesIsToldOnceUntilTheReturn() = session("a", "b") {
        newsOfAFullProvider()
        seconds(170)
        assertEquals(emptyList(), told.held)
        seconds(15)
        assertEquals(listOf(FollowHold.STREAMS_IN_USE), told.held)
        // Neither again nor for another reason.
        seconds(400)
        set("b", GameState.POST)
        seconds(400)
        assertEquals(listOf(FollowHold.STREAMS_IN_USE), told.held)
        assertEquals(emptyList(), world.inWindow)
    }

    @Test
    fun aPauseACallAndAWatchPartyAreNotTold() = session("a", "b") {
        newsOfAFullProvider()
        world.player = world.player.copy(viewerPaused = true)
        seconds(400)
        world.player = world.player.copy(viewerPaused = false)
        world.calling = true
        seconds(400)
        world.calling = false
        world.inParty = true
        seconds(400)
        assertEquals(emptyList(), told.held)
        comeBack()
        assertNull(follow.shown()?.why)
    }

    @Test
    fun withoutNotificationsTheLineSaysItOnTheReturn() = session("a", "b") {
        world.allowed = false
        newsOfAFullProvider()
        seconds(185)
        assertEquals(emptyList(), told.held)
        comeBack()
        assertEquals(FollowHold.STREAMS_IN_USE, follow.shown()?.why)
    }

    @Test
    fun aLockedPhoneIsSaidOnTheReturnOnlyWhileItIsTrue() = session("a", "b") {
        leave()
        world.locked = true
        seconds(490)
        assertEquals(emptyList(), told.held)
        comeBack()
        assertEquals(FollowHold.PHONE_LOCKED, follow.shown()?.why)
        world.locked = false
        leave()
        world.locked = true
        seconds(490)
        world.locked = false
        // It moves, so there is nothing left to say.
        seconds(2)
        assertEquals(listOf("b"), world.inWindow)
        comeBack()
        assertNull(follow.shown()?.why)
    }

    @Test
    fun aLockedPhoneDoesNotUseUpTheNotification() = session("a", "b") {
        streams.counts["two"] = Pair(1, 1)
        picker.byGame["b"] = listOf(testChannel("two", "b"))
        leave()
        world.locked = true
        seconds(490)
        assertEquals(emptyList(), told.held)
        assertEquals(1, logged("told on the return"))
        // Unlocked, its provider is full, twice in a row.
        world.locked = false
        seconds(330)
        assertEquals(listOf(FollowHold.STREAMS_IN_USE), told.held)
        comeBack()
        assertEquals(false, follow.shown()?.why == FollowHold.PHONE_LOCKED)
    }

    @Test
    fun aCountdownIsNoHoldButTheSameRefusalAfterItIs() = session("a", "b") {
        streams.counts["two"] = Pair(1, 1)
        picker.byGame["b"] = listOf(testChannel("two", "b"))
        leave()
        seconds(310)
        assertEquals(1, logged("the quiet time is over"))
        seconds(200)
        assertEquals(emptyList(), told.held)
        seconds(120)
        assertEquals(listOf(FollowHold.STREAMS_IN_USE), told.held)
    }

    /** Game a is in its last two minutes, and that was noted for the return. */
    private fun Session.staysForTheEndOfA() {
        world.events = world.events.map { if (it.id == "a") it.copy(status = "4th · 1:30") else it }
        leave()
        seconds(245)
        assertEquals(emptyList(), told.held)
        assertEquals(1, logged("told on the return"))
    }

    @Test
    fun theEndOfAGameIsToldNeutrallyWithHideScoresOn() = session("a", "b") {
        world.settings = world.settings.copy(hideScores = true)
        staysForTheEndOfA()
        comeBack()
        assertEquals(FollowHold.WAITING, follow.shown()?.why)
        assertEquals(0, logged("close finish"))
    }

    @Test
    fun theEndOfAGameIsSaidOnTheReturnOnlyWhileItIsTrue() = session("a") {
        staysForTheEndOfA()
        // Noted once, not every second.
        seconds(200)
        assertEquals(1, logged("told on the return"))
        comeBack()
        assertEquals(FollowHold.CLOSE_FINISH, follow.shown()?.why)
        set("a", GameState.POST)
        assertNull(follow.shown()?.why)
    }

    @Test
    fun theEndOfAGameDoesNotUseUpTheNotification() = session("a", "b") {
        streams.counts["two"] = Pair(1, 1)
        picker.byGame["b"] = listOf(testChannel("two", "b"))
        staysForTheEndOfA()
        news("b")
        seconds(185)
        assertEquals(listOf(FollowHold.STREAMS_IN_USE), told.held)
        // One for each absence, and it took the place of the note.
        set("b", GameState.POST)
        seconds(400)
        assertEquals(1, told.held.size)
        assertEquals(1, logged("told on the return"))
        comeBack()
        assertNull(follow.shown()?.why)
    }

    @Test
    fun anotherHoldSinceTakesTheEndOfTheGameBack() = session("a", "b") {
        streams.counts["two"] = Pair(1, 1)
        picker.byGame["b"] = listOf(testChannel("two", "b"))
        staysForTheEndOfA()
        news("b")
        seconds(10)
        set("b", GameState.POST)
        seconds(2)
        comeBack()
        assertNull(follow.shown()?.why)
        assertEquals(emptyList(), told.held)
    }

    @Test
    fun afterTwoHoursAwayThatIsToldToo() = session("a", "b") {
        leave()
        world.awaySinceMs = world.now - AWAY_MAX_MS - 1_000L
        assertTrue(away.isOver && away.stillTells)
        news("b")
        seconds(185)
        assertEquals(listOf(FollowHold.LONG_AWAY), told.held)
        assertEquals(false, away.stillTells)
    }

    // ---- Channels that don't play ----

    @Test
    fun afterAFailedSwitchTheReturnAndANewStartItMovesAgain() = session("a", "b", "c", "d") {
        world.deadChannels += listOf("one:b", "one:c")
        leave()
        skip(forward = true)
        assertEquals(1, world.stops)
        assertTrue(away.isOver)
        comeBack()
        start()
        leave()
        seconds(62)
        news("d")
        assertEquals(listOf("d"), world.inWindow)
    }

    @Test
    fun afterADeadGameTheNextOnePlays() = session("a", "b", "c") {
        world.deadChannels += "one:b"
        leave()
        seconds(62)
        news("b")
        assertEquals(listOf("c"), world.inWindow)
        assertEquals("c", follow.gameId)
        assertEquals(0, world.stops)
        assertEquals(0, told.others)
        // It isn't in the window, so its score is told.
        assertEquals(listOf("b"), told.scores)
    }

    @Test
    fun afterTwoDeadGamesItGivesUpOnce() = session("a", "b", "c", "d") {
        world.deadChannels += listOf("one:b", "one:c")
        leave()
        skip(forward = true)
        seconds(60)
        assertEquals(emptyList(), world.inWindow)
        assertEquals(1, world.stops)
        assertEquals(1, told.others)
        assertEquals(false, follow.isOn)
    }

    @Test
    fun afterADeadGameNoProviderThatDoesNotTellIsTaken() = session("a", "b", "c") {
        world.deadChannels += "one:b"
        picker.byGame["c"] = listOf(testChannel("two", "c"))
        leave()
        // Another device took the stream of the game it came from.
        streams.counts["one"] = Pair(1, 1)
        skip(forward = true)
        assertEquals(emptyList(), world.inWindow)
        assertEquals(1, world.stops)
    }

    @Test
    fun withTwoGamesADeadOneLeadsBackToTheOther() = session("a", "b") {
        world.deadChannels += "one:b"
        leave()
        seconds(62)
        news("b")
        assertEquals(listOf("a"), world.inWindow)
        assertEquals("a", follow.gameId)
        assertEquals(0, world.stops)
        assertEquals(0, told.others)
        assertEquals(listOf("b"), told.scores)
        // Not to and fro: the dead channel is left alone.
        seconds(400)
        assertEquals(listOf("a"), world.inWindow)
    }

    @Test
    fun withTwoGamesAndNoFreeStreamADeadOneGivesUp() = session("a", "b") {
        world.deadChannels += "one:b"
        leave()
        streams.counts["one"] = Pair(1, 1)
        skip(forward = true)
        assertEquals(emptyList(), world.inWindow)
        assertEquals(1, world.stops)
        assertEquals(1, told.others)
    }

    @Test
    fun afterADeadGameTheProviderIsAskedPastItsLastAnswer() = session("a", "b", "c") {
        world.deadChannels += "one:b"
        leave()
        // Read while the stream of game a was still open.
        streams.kept["one"] = Pair(1, 1)
        skip(forward = true)
        assertEquals(listOf("c"), world.inWindow)
        assertEquals(0, world.stops)
    }

    @Test
    fun theExtraTimeIsGivenBackWhenTheWindowIsClosedInTheSilence() = session("a", "b") {
        leave()
        world.plays = false
        seconds(5)
        assertEquals(1, world.timeAsked)
        assertEquals(0, world.timeGivenBack)
        world.windowKind = WindowKind.NONE
        away.workStopped()
        assertEquals(1, world.timeGivenBack)
    }

    @Test
    fun whenTheStreamDiesTheNextGamePlaysAfterTwentySeconds() = session("a", "b") {
        leave()
        seconds(5)
        world.plays = false
        seconds(19)
        assertEquals(emptyList(), world.inWindow)
        assertEquals(1, world.timeAsked)
        seconds(1)
        assertEquals(listOf("b"), world.inWindow)
        assertTrue(streams.wasLeft("one"))
        seconds(5)
        assertEquals(1, logged("doesn't play any more"))
        assertEquals(1, logged("plays again"))
        assertEquals(1, world.timeGivenBack)
        assertEquals(0, told.others)
    }

    @Test
    fun whenTheStreamDiesAnotherChannelOfItsGameComesFirst() = session("a", "b") {
        streams.counts["two"] = Pair(1, 0)
        picker.byGame["a"] = listOf(testChannel("one", "a"), testChannel("two", "a"))
        leave()
        world.plays = false
        seconds(21)
        assertEquals("two:a", world.player.channelKey)
        assertEquals("a", follow.gameId)
    }

    @Test
    fun whenTheStreamDiesAndNoneIsFreeItGivesUpOnce() = session("a", "b") {
        streams.counts["one"] = Pair(1, 1)
        leave()
        world.plays = false
        seconds(80)
        assertEquals(emptyList(), world.inWindow)
        assertEquals(1, world.stops)
        assertEquals(1, told.others)
        assertEquals(1, world.timeGivenBack)
        assertTrue(away.gaveUp)
    }

    @Test
    fun aPauseWhileTheProvidersAreAskedIsNoReasonToGiveUp() = session("a", "b") {
        streams.counts["one"] = Pair(1, 1)
        leave()
        world.plays = false
        streams.onAsk = { world.player = world.player.copy(viewerPaused = true) }
        seconds(60)
        assertEquals(emptyList(), world.inWindow)
        assertEquals(0, world.stops)
        assertTrue(follow.isOn)
        assertEquals(1, world.timeGivenBack)
    }

    @Test
    fun aPauseACallAndAWatchPartyAreNoSilence() = session("a", "b") {
        leave()
        world.plays = false
        world.calling = true
        seconds(30)
        world.calling = false
        world.inParty = true
        seconds(30)
        world.inParty = false
        world.player = world.player.copy(viewerPaused = true)
        seconds(30)
        assertEquals(emptyList(), world.inWindow)
        assertEquals(0, world.stops)
        assertEquals(0, logged("doesn't play any more"))
    }

    @Test
    fun aChannelThatFailedBeforeLeavingDoesNotHoldItForGood() = session("a", "b") {
        follow.onFailure(PlayerFailure("one:a", null), world.now)
        world.plays = false
        leave()
        seconds(21)
        assertEquals(listOf("b"), world.inWindow)
    }

    @Test
    fun aStallOfASecondKeepsTheNews() = session("a", "b", "d") {
        leave()
        seconds(62)
        world.plays = false
        news("d")
        assertEquals("d", follow.keptNews?.gameId)
        seconds(1)
        world.plays = true
        seconds(2)
        assertEquals(listOf("d"), world.inWindow)
    }

    // ---- The skip buttons ----

    @Test
    fun forwardGoesToTheNextGameAtOnceAndBackToTheOneBefore() = session("a", "b", "c") {
        follow.stay()
        leave()
        skip(forward = true)
        assertEquals(listOf("b"), world.inWindow)
        assertEquals(false, follow.isStaying)
        skip(forward = false)
        assertEquals(listOf("b", "a"), world.inWindow)
        set("b", GameState.POST)
        skip(forward = false)
        assertEquals(listOf("b", "a"), world.inWindow)
        assertEquals(listOf(CardsNotice.NO_OTHER_LIVE_GAME), told.stayed)
    }

    @Test
    fun aPressWhileOneIsOnItsWayDoesNothing() = session("a", "b", "c") {
        leave()
        val gate = CompletableDeferred<Unit>()
        world.gate = gate
        skip(forward = true)
        skip(forward = true)
        gate.complete(Unit)
        skipsDone()
        assertEquals(listOf("b"), world.inWindow)
        assertEquals("b", follow.gameId)
    }

    @Test
    fun withTheAppInFrontOrInACallNoSkipSwitches() = session("a", "b") {
        world.windowKind = WindowKind.IN_APP
        skip(forward = true)
        assertEquals(emptyList(), world.inFront + world.inWindow)
        leave()
        world.calling = true
        skip(forward = true)
        assertEquals(emptyList(), world.inWindow)
        assertEquals(1, told.others)
    }

    // ---- The provider's streams ----

    @Test
    fun aProviderThatDoesNotTellStopsOnlyWhatItDoesByItself() = session("a", "b") {
        picker.byGame["b"] = listOf(testChannel("two", "b"))
        seconds(70)
        leave()
        news("b")
        assertEquals(emptyList(), world.inWindow)
        assertTrue(world.lines.any { it.startsWith("second playlist doesn't say how many streams are in use: no switch to ") })
        skip(forward = true)
        assertEquals(listOf("b"), world.inWindow)
        assertEquals(emptyList(), told.stayed)
    }

    @Test
    fun aFullProviderStopsAPressTooAndItIsToldOnce() = session("a", "b", "c") {
        streams.counts["two"] = Pair(1, 1)
        for (id in listOf("b", "c")) picker.byGame[id] = listOf(testChannel("two", id))
        seconds(70)
        leave()
        news("b")
        skip(forward = true)
        assertEquals(emptyList(), world.inWindow)
        assertEquals(listOf(CardsNotice.STAYED_STREAMS_IN_USE), told.stayed)
    }

    @Test
    fun newsOfAFullProviderIsTriedAgainAfterAMinute() = session("a", "b") {
        streams.counts["two"] = Pair(1, 1)
        picker.byGame["b"] = listOf(testChannel("two", "b"))
        leave()
        seconds(62)
        news("b")
        assertEquals("b", follow.keptNews?.gameId)
        streams.counts["two"] = Pair(1, 0)
        seconds(59)
        assertEquals(emptyList(), world.inWindow)
        seconds(2)
        assertEquals(listOf("b"), world.inWindow)
        assertEquals(listOf("b"), told.scores)
    }

    @Test
    fun aProviderJustLeftWithOneStreamIsAskedAgainBeforeAPressTakesIt() = session("a", "b") {
        streams.counts["two"] = Pair(1, 1)
        picker.byGame["b"] = listOf(testChannel("two", "b"))
        leave()
        streams.left("two")
        // Another device has it.
        skip(forward = true)
        waitFor(3_000L)
        assertEquals(emptyList(), world.inWindow)
        assertEquals(listOf(CardsNotice.STAYED_STREAMS_IN_USE), told.stayed)
        // It was this phone's own old stream. A second press meanwhile does nothing.
        skip(forward = true)
        skip(forward = true)
        assertEquals(emptyList(), world.inWindow)
        streams.counts["two"] = Pair(1, 0)
        waitFor(3_000L)
        assertEquals(listOf("b"), world.inWindow)
        assertEquals(1, told.stayed.size)
    }

    @Test
    fun aProviderJustLeftWithMoreStreamsIsTakenOnlyWhenItIsFullByOne() = session("a", "b") {
        streams.counts["two"] = Pair(2, 3)
        picker.byGame["b"] = listOf(testChannel("two", "b"))
        leave()
        streams.left("two")
        skip(forward = true)
        assertEquals(emptyList(), world.inWindow)
        streams.counts["two"] = Pair(2, 2)
        skip(forward = true)
        assertEquals(listOf("b"), world.inWindow)
    }

    @Test
    fun aPressTakesAProviderWithRoomBeforeOneThatDoesNotTell() = session("a", "b") {
        streams.counts["three"] = Pair(2, 0)
        picker.byGame["b"] = listOf(testChannel("two", "b"), testChannel("three", "b"))
        leave()
        skip(forward = true)
        assertEquals("three:b", world.player.channelKey)
    }

    @Test
    fun afterTooManyConnectionsNothingSwitchesUntilTheReturn() = session("a", "b", "c") {
        leave()
        world.windowResult = WindowSwitchResult.TOO_MANY
        skip(forward = true)
        world.windowResult = WindowSwitchResult.OK
        skip(forward = true)
        assertEquals(emptyList(), world.inWindow)
        comeBack()
        leave()
        // The provider that refused is left alone for a while; the others are not.
        picker.byGame["b"] = listOf(testChannel("two", "b"))
        skip(forward = true)
        assertEquals(listOf("b"), world.inWindow)
    }
}

private fun testChannel(playlist: String, gameId: String) =
    LiveChannel("$playlist:$gameId", playlist, playlist, gameId, null, null, null, "g", "g", 1, "http://example.invalid/$gameId")
