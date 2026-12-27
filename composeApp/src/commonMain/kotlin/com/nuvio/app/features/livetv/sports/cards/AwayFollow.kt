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
import kotlinx.coroutines.delay
import kotlin.concurrent.Volatile

/**
 * What happens on another game's start or score while the viewer is in another app and the small window plays: the window
 * goes there, or a notification tells of it. News that can't be gone to yet waits as it does in front, and in the same place
 * ([FollowRunner.keptNews]); [tick] goes there later, or to the next game after a quiet time or the end of the followed one.
 * The rules are in AwayRules.kt; the checks before a switch are those of [FollowRunner]'s own.
 *
 * When nothing plays any more, because the channels of a game failed or the window's own stream died, it goes on to a game
 * whose provider says that a stream is free ([goOnFrom]), and gives up when that comes to nothing.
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
    /** The [move] or [rescue] on its way began with a press of the viewer. */
    private var pressed = false
    /** Why the last [move] stayed; null: something came in the way. */
    private var refusedFor: CardsNotice? = null
    /** News whose provider was full: it waits, and isn't tried again before [refusedUntil]. */
    private var refusedNews: CardEvent? = null
    private var refusedUntil = 0L
    private var tickJob: Job? = null
    private var listenJob: Job? = null
    /** When something played last, or began to be in the way of it; and when [listen] looked last. */
    private var soundAt = 0L
    private var listenedAt = 0L
    /** Nothing plays, and that is in the log. */
    private var silent = false
    /** The provider of the stream that died was told. */
    private var diedTold = false
    /** Gives back the time that iOS was asked for when the silence began. */
    private var giveTimeBack: (() -> Unit)? = null
    /** The channels that didn't play in this [move], or died: a game shown on one of them too is no way out. */
    private val dead = HashSet<String>()
    /** A stream of this phone was closed for a channel that didn't play: a provider's answer of before may still count it. */
    private var countsAreOld = false
    /** Since the last start of a switch or a rescue a channel was opened that did not play. */
    private var openedInVain = false
    /** What the log said last of news that waits, and when it last told the state. */
    private var toldKept: Pair<CardEvent, String>? = null
    private var toldStateAt = 0L
    private var lookedAtStateAt = 0L
    private var toldState = ""
    /** What has held it since [heldSince], see [noteHold]; [heldByTry]: a try was refused for it. */
    private var held: FollowHold? = null
    private var heldSince = 0L
    private var heldByTry = false
    private var holdLookedAt = 0L
    /** News was dropped behind this block: it wanted to go, as long as the block lasts. */
    private var droppedFor: AwayBlock? = null
    /**
     * The viewer was told of a hold, or will be on the return ([heldForReturn]). Not yet with the phone locked or for the end of a
     * game, which are only noted: another hold after that may still have its notification.
     */
    private var heldTold = false
    private var heldForReturn: FollowHold? = null
    /** Tells which game the window went to, see [tellGame]. */
    private var gameJob: Job? = null
    /** As [listen] last saw it. */
    private var calling = false

    /** The game the window is on its way to: watched already, or its next score would be told before the video shows it. */
    var movingTo: String? = null
        private set

    /** The window was given up and nothing plays, so no game is watched, until the return. */
    @Volatile var gaveUp = false
        private set

    /**
     * ELSEWHERE: the game's channels failed, and the window went on to another game. DEAD: they failed, and nothing plays now
     * ([tryGame] only). STOPPED: given up, or the app is open again.
     */
    private enum class Move { MOVED, ELSEWHERE, DEAD, STAYED, STOPPED }

    /** Who wants a switch. RESCUE: nothing plays, so the phone holds no stream, and only one known to be free may be taken. */
    private enum class By { ITSELF, VIEWER, RESCUE }

    /** [channel] null: none may be opened now, because of [why]. [counted]: whose stream was taken for ours in that. */
    private class Pick(val channel: LiveChannel?, val why: CardsNotice? = null, val counted: StreamProvider? = null)

    private val isAway: Boolean get() = world.windowKind == WindowKind.AWAY
    private val awaySince: Long get() = world.awaySinceMs ?: startedAt

    /** Nothing can make the window switch by itself any more while the viewer stays away. */
    val isOver: Boolean get() = limits.isOver(world.nowMs(), awaySince)

    /** [isOver] by the time away alone, and the viewer may still have to be told of that. */
    val stillTells: Boolean
        get() = limits.windowUsable && !heldTold && world.nowMs() - awaySince <= AWAY_MAX_MS + AWAY_TELLS_LATE_MS

    fun left() {
        startedAt = world.nowMs()
        lookedAtStateAt = 0L
        toldState = ""
        soundAt = startedAt
        listenedAt = startedAt
        holdLookedAt = startedAt
        calling = false
        forgetHold()
        // iOS answers a moment later and the answer is kept: [giveUp] needs it.
        if (world.settings.switchInWindow) world.notificationsAllowed()
    }

    /** The viewer is back, or starts Follow the action. */
    fun back() {
        limits.back()
        forgetGame()
        gaveUp = false
        forgetSilence()
        forgetHold()
        heldTold = false
        heldForReturn?.let(follow::heldAway)
        heldForReturn = null
    }

    /** No [tick] comes any more: the window was closed, or there is nothing left to do. A switch on its way sees to it itself. */
    fun workStopped() {
        if (!moving) forgetSilence()
    }

    // ---- A start or a score ----

    /** [passes]: it ends by itself soon, so news waits for it. [by]: null when it is none of the limits. */
    private class Block(val why: String, val passes: Boolean, val by: AwayBlock? = null)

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
            val older = follow.keptNews
            // A basket for Follow alone goes nowhere while other news waits.
            if (event.followOnly && older?.followOnly == false) return false
            if (block == null) {
                // This is the newer one.
                if (older != null) follow.dropKept(older)
                when (move(event.gameId, asked = false)) {
                    Move.STAYED -> {
                        noteRefused(refusedFor)
                        if (refusedFor == CardsNotice.STAYED_STREAMS_IN_USE) keepRefused(event) else if (older != null) follow.keep(older)
                    }
                    // The window shows another game: this one's score is still to be told.
                    Move.ELSEWHERE -> Unit
                    else -> return true
                }
            } else if (block.passes) {
                follow.keep(event)
                log("waits (${block.why})")
                toldKept = event to block.why
            } else {
                droppedFor = block.by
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

    /** Its provider has no stream free now: it waits, and is tried again a little later. */
    private fun keepRefused(event: CardEvent) {
        follow.keep(event)
        if (follow.keptNews !== event) return
        refusedNews = event
        refusedUntil = world.nowMs() + REFUSED_AGAIN_MS
        world.log("News in ${nameOf(event.game)}: waits (the provider's streams are in use), tried again in ${REFUSED_AGAIN_MS / 1_000} s")
    }

    private val tellsGoals: Boolean get() = world.settings.goalNotificationsAway && world.notificationsAllowed()

    /** What keeps the window from switching by itself; null: nothing. */
    private suspend fun inTheWay(): Block? {
        // Asked first: nothing may suspend between the checks and the switch, or two scores of one read both pass.
        val plays = hears() && !follow.channelFailed
        val inCall = world.inCall()
        return when {
            moving || skipping -> Block("another switch is on its way", passes = true)
            world.player.viewerPaused -> Block("paused", passes = false)
            !follow.mayRecover || !liveWindow -> Block("the player is not free", passes = false)
            else -> blockNow(plays, inCall)?.let { Block(it.name.lowercase().replace('_', ' '), it.passes, it) }
        }
    }

    private fun blockNow(plays: Boolean, inCall: Boolean): AwayBlock? =
        limits.block(world.nowMs(), awaySince, world.locked, follow.arrivedAtMs, plays = plays, inCall = inCall)

    // ---- Later: news that waits, a quiet time, the end of the game ----

    /** Every second while the window plays. */
    fun tick() {
        val now = world.nowMs()
        if (listenJob?.isActive != true) listenJob = scope.launchSafely { listen() }
        // What is known without waiting for the player's answer.
        val block = blockNow(plays = !silent, inCall = false)
        logState(now, block)
        // The quiet time stands still then.
        if (!world.settings.switchInWindow) return forgetHold()
        val paused = world.player.viewerPaused
        val due = follow.tickAway(now, paused)
        val waits = due == FollowRunner.AwayDue.NOTHING || tickJob?.isActive == true ||
            (due == FollowRunner.AwayDue.NEWS && follow.keptNews === refusedNews && now < refusedUntil) ||
            // News goes on: behind any other block, or a pause, it is dropped.
            (block != null && (due != FollowRunner.AwayDue.NEWS || (block == AwayBlock.TOO_SOON && !paused)))
        // Else a try begins, and says itself what it was refused for; behind a block it comes to nothing at once.
        if (waits || block != null) noteHold(now, block)
        if (waits) return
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
            if (!block.passes) {
                droppedFor = block.by
                follow.dropKept(event)
            }
            return
        }
        if (!isLive(event.gameId) || isWatched(event.gameId)) {
            world.log("News in ${nameOf(event.game)}: no switch any more (over, or in the window already)")
            follow.dropKept(event)
            return
        }
        // The followed game may have become close itself since this basket.
        val whyNot = if (event.followOnly) follow.whyNotTo(event) else null
        if (whyNot != null) {
            world.log("News in ${nameOf(event.game)}: no switch any more ($whyNot)")
            follow.dropKept(event)
            return
        }
        world.log("News in ${nameOf(event.game)}: going there now")
        // Not tried twice, except when its provider was full: whatever else comes of it, it is no news any more.
        follow.dropKept(event)
        if (move(event.gameId, asked = false) != Move.STAYED) return
        noteRefused(refusedFor)
        if (refusedFor == CardsNotice.STAYED_STREAMS_IN_USE) keepRefused(event)
    }

    /** One try: up to three games, when the provider of the first has no stream free. */
    private suspend fun goOn(due: FollowRunner.AwayDue) {
        follow.searchForAway()
        val order = follow.awayOrder()
        if (order.isEmpty()) {
            world.log("Away: no other live game with a channel")
            follow.awayFoundNone(world.nowMs())
            noteRefused(CardsNotice.NO_OTHER_LIVE_GAME)
            return
        }
        // Of the best game that was refused: the reasons of the others may change from try to try.
        var refused: CardsNotice? = null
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
            if (refused == null) refused = refusedFor
        }
        follow.awayStayed(world.nowMs())
        noteRefused(refused)
    }

    // ---- What holds it for long ----

    /**
     * Every second in which no try begins that could succeed. Only what holds it while it wants to move counts, or while its quiet time stands
     * still: never a countdown, and never what the viewer knows (a pause, a call, a Watch Party) or was told ([giveUp]).
     */
    private fun noteHold(now: Long, block: AwayBlock?) {
        // After a stretch in which the app didn't run the time counts afresh.
        val ranOn = now - holdLookedAt <= LISTEN_GAP_MS
        holdLookedAt = now
        if (moving || skipping || tickJob?.isActive == true) return
        if (!ranOn || !follow.isOn || follow.isStaying || silent || calling || world.player.viewerPaused || world.inParty) return forgetHold()
        if (droppedFor != block) droppedFor = null
        val wants = follow.wantsAway(now)
        val blocked = block?.hold
        when {
            blocked != null && (wants || droppedFor == block) -> hold(blocked, now, byTry = false)
            block != null && blocked == null -> forgetHold()
            follow.staysForTheEnd -> hold(FollowHold.CLOSE_FINISH, now, byTry = false)
            blocked != null || !heldByTry -> forgetHold()
            // Without quiet moves no next try is counted down to.
            wants || !world.settings.followQuietMoves -> held?.let { hold(it, now, byTry = true) }
            // It counts down to the next try. Refused for the same again, that is still the same hold.
            else -> Unit
        }
    }

    /** A try by itself came to nothing, because of [why]; null: something came in the way, which [noteHold] sees. */
    private fun noteRefused(why: CardsNotice?) {
        val what = when (why) {
            CardsNotice.STAYED_STREAMS_IN_USE -> FollowHold.STREAMS_IN_USE
            CardsNotice.STAYED_STREAMS_UNKNOWN -> FollowHold.STREAMS_UNKNOWN
            CardsNotice.RECORDING_RUNNING -> FollowHold.RECORDING
            CardsNotice.NO_OTHER_LIVE_GAME -> FollowHold.NO_OTHER_GAME
            else -> return
        }
        if (isAway) hold(what, world.nowMs(), byTry = true)
    }

    private fun hold(what: FollowHold, now: Long, byTry: Boolean) {
        if (held != what) {
            held = what
            heldSince = now
            // It no longer stays for the end alone.
            if (heldForReturn == FollowHold.CLOSE_FINISH && what != FollowHold.CLOSE_FINISH) heldForReturn = null
        }
        heldByTry = byTry
        if (heldTold || now - heldSince < AWAY_HELD_MS) return
        // Staying for the end of the game is what the viewer wants: no notification for that.
        val onlyNoted = world.locked || what == FollowHold.CLOSE_FINISH
        if (onlyNoted && heldForReturn == what) return
        heldTold = !onlyNoted
        val said = follow.told(what)
        val gameId = follow.gameId
        val notifies = gameId != null && !onlyNoted && world.notificationsAllowed()
        world.log("Away: held for ${AWAY_HELD_MS / 60_000} min (${said.name.lowercase().replace('_', ' ')}), ${if (notifies) "told by a notification" else "told on the return"}")
        // A notification takes the place of what was only noted.
        heldForReturn = if (notifies) null else what
        if (notifies && gameId != null) scope.launchSafely { notices.held(said, gameId) }
    }

    private fun forgetHold() {
        held = null
        heldByTry = false
        droppedFor = null
    }

    /** It moved: what waits to be told on the return isn't true any more. */
    private fun holdIsOver() {
        forgetHold()
        if (heldForReturn == null) return
        heldForReturn = null
        heldTold = false
    }

    // ---- Nothing plays ----

    /** Whether the window plays now. */
    private suspend fun hears(): Boolean = world.windowPlays().also { if (it) soundAt = world.nowMs() }

    private val isLate: Boolean get() = world.nowMs() - soundAt >= AWAY_NO_MORE_TRIES_MS

    /** Follow the action would go to another game by itself now, if nothing plays any more. */
    private val mayGoOn: Boolean get() = follow.mayRecover && !world.locked && !isOver

    /**
     * Every second: a line in the log when the window's stream dies, and one when it plays again. After [AWAY_SILENCE_MS]
     * [rescue]. A pause, a call and a Watch Party are no silence, and neither is a switch on its way.
     */
    private suspend fun listen() {
        val plays = world.windowPlays()
        calling = world.inCall()
        val excused = calling || world.player.viewerPaused || world.inParty
        val now = world.nowMs()
        val ranOn = now - listenedAt <= LISTEN_GAP_MS
        listenedAt = now
        if (!isAway || gaveUp || moving) return
        // After a stretch in which the app didn't run the time counts afresh.
        if (plays || excused || !ranOn) soundAt = now
        if (plays) {
            follow.playsAway(now)
            soundIsBack()
            return
        }
        if (excused || !follow.isOn) {
            forgetSilence()
            return
        }
        // While it stays on its game, or may not switch, the window is left as it is.
        val rescues = world.settings.switchInWindow && !follow.isStaying
        if (!silent) {
            silent = true
            world.log("Away: the stream of ${follow.gameId?.let(::nameOf).orEmpty()} doesn't play any more")
            if (rescues) {
                val giveBack = world.extraTime("Live TV without sound")
                if (silent && isAway) giveTimeBack = giveBack else giveBack()
            }
            return
        }
        if (!rescues || skipping || now - soundAt < AWAY_SILENCE_MS) return
        moving = true
        scope.launchSafely { rescue() }
    }

    private fun soundIsBack() {
        if (silent) world.log("Away: the window plays again")
        forgetSilence()
    }

    private fun forgetSilence() {
        silent = false
        diedTold = false
        giveTimeBack?.invoke()
        giveTimeBack = null
    }

    /** The window's own stream died ([moving] is set already): its game on another channel, then the next games. */
    private suspend fun rescue() {
        try {
            val gameId = follow.gameId ?: return
            world.log("Away: nothing has played for ${(world.nowMs() - soundAt) / 1_000} s, looking for another channel")
            pressed = false
            refusedFor = null
            dead.clear()
            openedInVain = false
            playingKey()?.let {
                dead += it
                failed.mark(gameId, it, world.nowMs())
            }
            goOnFrom(gameId, listOf(gameId) + follow.awayOrder(), opened = 0)
        } finally {
            moving = false
            movingTo = null
            if (!isAway) forgetSilence()
        }
    }

    /**
     * Nothing plays since [gameId]'s channels failed: the first of [games] whose provider says that a stream is free, until the
     * channels of [GAMES_IN_A_ROW] games were opened in vain ([opened]: so many were already) or it is late. Else the window is
     * given up, once.
     */
    private suspend fun goOnFrom(gameId: String, games: List<String>, opened: Int): Move {
        var inVain = opened
        for (next in games) {
            if (!isAway || !mayGoOn || isLate || inVain >= GAMES_IN_A_ROW) break
            if (!isLive(next)) continue
            when (tryGame(next, By.RESCUE, oneOnly = next == gameId)) {
                Move.MOVED -> return Move.ELSEWHERE
                Move.STOPPED -> return Move.STOPPED
                Move.DEAD -> inVain++
                else -> Unit
            }
        }
        // While the providers were asked the stream came back, or the silence got a reason: see [listen].
        if (inVain == 0 && (hears() || world.inCall() || world.player.viewerPaused || world.inParty)) return Move.MOVED
        if (!isAway) return Move.STOPPED
        limits.failed()
        val following = follow.isOn
        follow.end(null)
        world.log("${nameOf(gameId)} did not play, nor did anything else: no more switches until the return")
        giveUp(WindowStopReason.DID_NOT_PLAY) { notices.stopped(following, gameId) }
        return Move.STOPPED
    }

    /** The provider of the stream that died may count it a little longer. */
    private fun tellDied(channelKey: String?) {
        if (diedTold) return
        diedTold = true
        channelKey?.let(picker::channel)?.let(streams::providerOf)?.let(streams::left)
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
        pressed = asked
        refusedFor = null
        dead.clear()
        openedInVain = false
        try {
            val result = tryGame(gameId, if (asked) By.VIEWER else By.ITSELF)
            if (result != Move.DEAD) return result
            // The game it came from is not in the order; it is the way out when no other can be opened.
            val others = follow.awayOrder().filter { it != gameId }
            return goOnFrom(gameId, others + listOfNotNull(follow.gameId?.takeIf { it != gameId }), opened = 1)
        } finally {
            moving = false
            movingTo = null
            if (!isAway) forgetSilence()
        }
    }

    /** One game, on its first channel that may be opened or one other. [oneOnly]: another channel of it was the first. */
    private suspend fun tryGame(gameId: String, by: By, oneOnly: Boolean = false): Move {
        movingTo = gameId
        val asked = by == By.VIEWER
        val name = nameOf(gameId)
        val channels = channelsOf(gameId)
        val here = playingKey()
        if (silent) {
            tellDied(here)
        } else if (by != By.RESCUE && here != null && channels.any { it.key == here }) {
            world.log("$name is on the channel that plays")
            arrive(here, gameId)
            return Move.MOVED
        }
        val holds = if (by == By.RESCUE) null else holding()
        val choice = pick(name, channels, holds, asked)
        val first = choice.channel
        if (first == null) {
            world.log("$name: no switch (${choice.why?.name?.lowercase()?.replace('_', ' ')})")
            refusedFor = choice.why
            return Move.STAYED
        }
        // The provider's answer took a while.
        if (by == By.RESCUE && isLate) return Move.STAYED
        when (open(gameId, first, by, counted = choice.counted)) {
            WindowSwitchResult.OK -> return moved(first, gameId, asked)
            WindowSwitchResult.TOO_MANY -> return tooMany(first, gameId)
            WindowSwitchResult.REFUSED -> return Move.STAYED
            WindowSwitchResult.FAILED -> Unit
        }
        // One other channel of the game, no more. The phone holds no stream now: someone else may have taken its place.
        val second = try {
            if (isAway && !oneOnly && !isLate) pick(name, channelsOf(gameId), holds = null, asked = asked).channel else null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The stream of the first one still has to be given back below.
            null
        }
        if (second != null && !isLate) {
            when (open(gameId, second, by, counted = null)) {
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
        world.log("$name did not play")
        return Move.DEAD
    }

    private fun moved(channel: LiveChannel, gameId: String, asked: Boolean): Move {
        limits.switched(world.nowMs(), asked)
        soundAt = world.nowMs()
        soundIsBack()
        val from = follow.gameId
        // Back in the app meanwhile, the viewer may have chosen another channel already.
        if (isAway || standsOn(channel.key)) arrive(channel.key, gameId)
        if (isAway && !pressed && gameId != from) tellGame(gameId)
        return Move.MOVED
    }

    /** By itself, so nothing waits for it and nothing depends on it. */
    private fun tellGame(gameId: String) {
        // Back in the app already, although the window may still be there: see [back].
        if (world.awaySinceMs == null) return
        if (!world.settings.gameNotificationsAway || !world.notificationsAllowed()) return
        val league = eventOf(gameId)?.leagueId?.let { SportsCatalog.league(it)?.name }.orEmpty()
        val names = nameOf(gameId)
        if (names.isNotEmpty()) gameJob = scope.launchSafely { notices.wentTo(names, league, gameId) }
    }

    /** The viewer sees or chose the game: the notification of [tellGame] goes, also one still on its way. */
    private fun forgetGame() {
        gameJob?.cancel()
        gameJob = null
        notices.forgetGame()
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
            try {
                if (isAway) {
                    gaveUp = true
                    world.stopInWindow(why, closeWindow = !world.notificationsAllowed())
                }
            } finally {
                forgetSilence()
            }
        }
    }

    private fun arrive(channelKey: String, gameId: String) {
        if (pressed && gameId != follow.gameId) forgetGame()
        world.picked = channelKey to gameId
        follow.expect(channelKey)
        follow.arrivedAway(gameId)
        holdIsOver()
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
        picker.channels(gameId, failed.failed(gameId, world.nowMs())).filter { it.key !in dead }

    /** Whose stream the window holds; null when nothing plays: then every stream in use there is someone else's. */
    private suspend fun holding(): StreamProvider? =
        awayHolds(hears(), playingKey()?.let(picker::channel)?.let(streams::providerOf) ?: streams.playing())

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
        val look = streams.look(holds, PROVIDERS_ASKED, again = countsAreOld)
        countsAreOld = false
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
     * one known to be full by other devices. Full by exactly one stream, soon after this phone left the provider, may be by its
     * own old one. Where only one is allowed that can as well be another device's: there [lookOnceMore].
     */
    private suspend fun pickAsked(free: List<LiveChannel>, holds: StreamProvider?): Pick {
        val providers = free.map(streams::providerOf).distinct().sortedByDescending { it == holds }
        // Each one once: one that wasn't asked would pass for one that doesn't tell.
        val look = streams.look(holds, providers.size)
        var untold: Pick? = null
        var maybeOurs: LiveChannel? = null
        for (provider in providers) {
            val decision = look.decide(provider)
            val channel = free.first { streams.providerOf(it) == provider }
            // Only a count that was read with our own stream in it is wrong once that stream is lost.
            val counted = holds.takeIf { provider == holds && look.isCounted(provider) }
            if (decision.verdict != StreamVerdict.BLOCKED) return Pick(channel, counted = counted)
            if (decision.reason == StreamBlock.COUNT_UNKNOWN) {
                if (untold == null) untold = Pick(channel)
            } else if (streams.lookAgainAt(provider) != null && look.isFullByOne(provider)) {
                if (look.allowed(provider) == 1) {
                    if (maybeOurs == null) maybeOurs = channel
                } else if (untold == null) {
                    untold = Pick(channel, counted = counted)
                }
            }
        }
        return untold ?: maybeOurs?.let { lookOnceMore(it, holds) } ?: Pick(null, CardsNotice.STAYED_STREAMS_IN_USE)
    }

    /** A moment later the provider has let go of this phone's old stream; when it is still full, it is another device's: null. */
    private suspend fun lookOnceMore(channel: LiveChannel, holds: StreamProvider?): Pick? {
        val provider = streams.providerOf(channel)
        world.log("The provider is full, maybe by the stream just closed: asked again in ${OLD_STREAM_MS / 1_000} s")
        delay(OLD_STREAM_MS)
        val look = streams.look(holds, asks = 1, again = true)
        if (look.decide(provider).verdict == StreamVerdict.BLOCKED) return null
        return Pick(channel, counted = holds.takeIf { provider == holds && look.isCounted(provider) })
    }

    /** REFUSED also when something came in the way since the provider was asked. [counted]: whose stream was ours then. */
    private suspend fun open(gameId: String, channel: LiveChannel, by: By, counted: StreamProvider?): WindowSwitchResult {
        val old = holding()
        if (!awayStillHeld(counted, old)) {
            world.log("The stream was lost: no switch")
            return WindowSwitchResult.REFUSED
        }
        if (!liveWindow || !isLive(gameId)) return WindowSwitchResult.REFUSED
        if (by == By.ITSELF && (!follow.mayLeave || world.locked)) return WindowSwitchResult.REFUSED
        if (by == By.RESCUE && !mayGoOn) return WindowSwitchResult.REFUSED
        // The silent stream came back while the provider was asked. After a channel opened in vain it isn't that one.
        if (by == By.RESCUE && old != null && !openedInVain) {
            world.log("The window plays again: no switch")
            return WindowSwitchResult.REFUSED
        }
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
        if (result == WindowSwitchResult.FAILED) {
            dead += channel.key
            openedInVain = true
            countsAreOld = true
            failed.mark(gameId, channel.key, world.nowMs())
        }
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
        /** The channels of so many games failed one after the other: given up. */
        private const val GAMES_IN_A_ROW = 2
        private const val REFUSED_AGAIN_MS = 60_000L
        /** How long a provider goes on counting a stream that was closed, mostly. */
        private const val OLD_STREAM_MS = 3_000L
        /** No look for longer than this: the app didn't run. */
        private const val LISTEN_GAP_MS = 5_000L
        private const val STATE_EVERY_MS = 60_000L
        private const val STATE_AGAIN_MS = 10 * 60_000L

        /** Switched on, and iOS allows it. */
        val notificationsOn: Boolean
            get() = SportsRepository.settings.value.goalNotificationsAway && GameAlerts.notificationsAllowed()
    }
}
