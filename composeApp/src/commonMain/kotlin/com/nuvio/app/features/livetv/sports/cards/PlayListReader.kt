package com.nuvio.app.features.livetv.sports.cards

import com.nuvio.app.features.livetv.model.LiveTvClock
import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.SportsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Reads the play lists behind the big-play cards: one round after a round of scores, never two at once. [onPlays] gets
 * the new plays worth a card, [onScore] a score card that waited for the text of its play. Runs on [scope]'s one thread,
 * and so do both answers.
 */
internal class PlayListReader(
    private val scope: CoroutineScope,
    private val onPlays: (List<CardEvent>) -> Unit,
    private val onScore: (CardEvent) -> Unit
) {
    private val tracker = PlayTracker()
    private val budget = PlayListBudget()
    private val readIds = HashSet<String>()
    /** Live games whose scores were read since their play list was. */
    private val due = HashSet<String>()
    /** The page a game's reading was cut off at: a first reading takes two requests, and must not begin again each time. */
    private val resumeAt = HashMap<String, Int>()
    private val backoffUntil = HashMap<String, Long>()
    private val gate = Semaphore(PARALLEL)
    private var job: Job? = null

    /** Whether [gameId]'s play list makes its cards now (see [playListIsRead]). */
    fun isRead(gameId: String, followRunsLeague: Boolean, bigPlaysWhileFollowing: Boolean, nowMs: Long): Boolean =
        playListIsRead(followRunsLeague, bigPlaysWhileFollowing, tracker.knows(gameId) && budget.readLately(gameId, nowMs), (backoffUntil[gameId] ?: 0L) > nowMs)

    /** One game's turn. [last]: it has ended, this is its last one. */
    private class Turn(val game: CardGame, val mode: CardMode, val event: SportsEvent, val last: Boolean)

    /**
     * [games]: those of the leagues whose scores were just read; [allGames]: every game known. [modesOf] is
     * [playListModes]. [scores] are this round's score cards. Answers the ones this round doesn't read a play for: they
     * go up at once. A game that [budget] has no request for stays due and comes up in a later round.
     */
    fun round(
        games: List<CardGame>,
        allGames: List<CardGame>,
        modesOf: (List<CardGame>) -> Map<String, CardMode>,
        eventOf: (String) -> SportsEvent?,
        isFollowed: (CardGame) -> Boolean,
        scores: List<CardEvent>,
        nowMs: Long
    ): List<CardEvent> {
        val states = allGames.associate { it.id to it.state }
        val liveModes = modesOf(allGames)
        val keep = playListIdsToKeep(readIds, { states[it] }, liveModes.keys)
        readIds.retainAll(keep)
        val known = liveModes.keys + readIds
        tracker.forgetExcept(known)
        budget.forgetExcept(known)
        resumeAt.keys.retainAll(known)
        due.retainAll(liveModes.keys)
        for (game in games) if (game.id in liveModes) due.add(game.id)
        if (job?.isActive == true) return scores
        val last = playListLastRound(allGames, readIds)
        val modes = liveModes + modesOf(last)
        val candidates = (allGames.filter { it.id in due } + last)
            .filter { it.id in modes && it.espnId != null && (backoffUntil[it.id] ?: 0L) <= nowMs }
        // A game that ended and can't be read now isn't waited for.
        for (game in last) if (candidates.none { it.id == game.id }) readIds.remove(game.id)
        if (candidates.isEmpty()) return scores
        val turns = budget.pick(candidates, isFollowed, nowMs).mapNotNull { game ->
            val mode = modes[game.id] ?: return@mapNotNull null
            val event = eventOf(game.id) ?: return@mapNotNull null
            Turn(game, mode, event, last = states[game.id] != CardGameState.LIVE)
        }
        if (turns.isEmpty()) return scores
        for (turn in turns) readIds.add(turn.game.id)
        val waiting = scores.filter { s -> turns.any { it.game.id == s.gameId } }.associateBy { it.gameId }
        job = scope.launchSafely {
            coroutineScope {
                turns.forEach { turn -> launch { read(turn, waiting[turn.game.id]) } }
            }
        }
        return scores.filter { it.gameId !in waiting }
    }

    private suspend fun read(turn: Turn, score: CardEvent?) {
        val plays = ArrayList<CorePlay>()
        if (score == null) {
            readPages(turn, plays)
        } else {
            // A slow feed holds a score back for a moment only; the pages left are read next round.
            withTimeoutOrNull(SCORE_WAIT_MS) { readPages(turn, plays) }
            onScore(score.copy(play = scoringCardPlay(plays, score.game)))
        }
    }

    private suspend fun readPages(turn: Turn, into: MutableList<CorePlay>) {
        val game = turn.game
        var page = resumeAt[game.id] ?: tracker.firstPage(game.id)
        repeat(PLAYS_MAX_REQUESTS_PER_ROUND) {
            // Cut off here (no request left, the wait is over), the game goes on from this page.
            resumeAt[game.id] = page
            var refused = false
            val body = gate.withPermit {
                if (budget.take(LiveTvClock.nowMs())) {
                    SportsRepository.playsPageRaw(turn.event, page, PLAYS_PAGE_SIZE)
                } else {
                    refused = true
                    null
                }
            }
            if (refused) return
            val answer = body?.let(::parseCorePlaysPage)
            val now = LiveTvClock.nowMs()
            if (answer == null) {
                backoffUntil[game.id] = now + BACKOFF_MS
                resumeAt.remove(game.id)
                turnDone(turn, now)
                return
            }
            into.addAll(answer.plays)
            val step = tracker.accept(game, page, answer, now, everyPlay = turn.mode == CardMode.EVERY_PLAY)
            if (step.events.isNotEmpty()) onPlays(step.events)
            val next = step.nextPage
            if (next == null) {
                resumeAt.remove(game.id)
                turnDone(turn, now)
                return
            }
            page = next
        }
        resumeAt[game.id] = page
        turnDone(turn, LiveTvClock.nowMs())
    }

    private fun turnDone(turn: Turn, nowMs: Long) {
        due.remove(turn.game.id)
        if (turn.last) readIds.remove(turn.game.id)
        budget.read(turn.game.id, nowMs)
    }

    fun clear() {
        job?.cancel()
        job = null
        tracker.clear()
        readIds.clear()
        due.clear()
        resumeAt.clear()
        budget.forgetExcept(emptySet())
        backoffUntil.clear()
    }

    private companion object {
        const val BACKOFF_MS = 60_000L
        const val SCORE_WAIT_MS = 5_000L
        /** Requests at once: a Saturday can have forty college games on. */
        const val PARALLEL = 4
    }
}
