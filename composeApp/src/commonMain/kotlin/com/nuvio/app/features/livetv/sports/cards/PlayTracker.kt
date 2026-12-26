package com.nuvio.app.features.livetv.sports.cards

/** A play that earned a card. [yards] is football's, 0 elsewhere. */
internal data class BigPlay(val word: CardWord, val yards: Int, val play: CorePlay)

/** What one page told the tracker: the cards to offer and the page to ask next (null: done for this round). */
internal data class PlayStep(
    val events: List<CardEvent>,
    val nextPage: Int?,
    /** How old each play was that was dropped as too old ([PLAY_MAX_AGE_MS]), in ms, for a log. */
    val staleAgesMs: List<Long> = emptyList()
)

/** A play that happened longer ago than this when it is read makes no card: the reading had stopped, or the app was away. */
internal const val PLAY_MAX_AGE_MS: Long = 3 * 60_000L

/** Too old for a card. A play without a time is kept. */
internal fun playTooOld(play: CorePlay, nowMs: Long): Boolean {
    val at = play.wallclockMs ?: return false
    return nowMs - at > PLAY_MAX_AGE_MS
}

/**
 * The last play seen of every live game, and the page it was on. The first page read of a game is only recorded, so old
 * plays never make a card; after that each new play is judged once. Use from one thread.
 */
internal class PlayTracker {
    /**
     * [seen]: ids of every play read, so none makes a second card.
     * [score]: the NBA's running score, see [basketballBigPlays].
     * [hitPitches]: baseball's ball-in-play pitch per at-bat, for a result on a later page than its pitch.
     */
    private class Record(
        var lastSequence: Long,
        var page: Int,
        var score: Pair<Int, Int>? = null,
        val seen: HashSet<String> = HashSet(),
        val hitPitches: HashMap<String, CorePlay> = HashMap()
    )

    /** Oldest game first, for [evictFinishedOver]. */
    private val records = LinkedHashMap<String, Record>()

    /** The page to ask first for [gameId]: the one it was last on, or the probe for a game not read yet. */
    fun firstPage(gameId: String): Int = records[gameId]?.page ?: PLAYS_PROBE_PAGE

    /** Whether the first page of [gameId] was recorded, so that its new plays make cards. */
    fun knows(gameId: String): Boolean = gameId in records

    /** Takes the answer to page [askedPage] of [game]'s play list. */
    fun accept(game: CardGame, askedPage: Int, page: CorePlaysPage, nowMs: Long, everyPlay: Boolean = false): PlayStep {
        val next = nextPlaysPage(askedPage, page.pageCount)
        val record = records[game.id]
        // A page past the end has no plays; it only tells the newest page number.
        if (askedPage > page.pageCount || page.pageCount <= 0) {
            record?.page = maxOf(page.pageCount, 1)
            return PlayStep(emptyList(), next)
        }
        if (record == null) {
            remember(game, askedPage, page.plays)
            return PlayStep(emptyList(), next)
        }
        val fresh = page.plays.filter { isNew(game, record, it) }
        val stale = ArrayList<Long>()
        fun recent(play: CorePlay): Boolean {
            if (!playTooOld(play, nowMs)) return true
            stale += nowMs - (play.wallclockMs ?: nowMs)
            return false
        }
        val big = if (isBasketballPlayLeague(game.leagueId)) {
            // Every new play is judged, since a lead change needs the score before it; old ones are dropped after that.
            basketballBigPlays(fresh, record.score, everyPlay).filter { recent(it.play) }
        } else {
            fresh.filter { recent(it) }.mapNotNull { classify(game, it, page.plays, record.hitPitches, everyPlay) }
        }
        if (isBaseballPlayLeague(game.leagueId)) record.hitPitches.putAll(ballInPlayPitches(page.plays))
        if (isBasketballPlayLeague(game.leagueId)) record.score = basketballRunningScore(fresh, record.score)
        page.plays.maxOfOrNull { it.sequence }?.let { if (it > record.lastSequence) record.lastSequence = it }
        page.plays.forEach { record.seen.add(it.id) }
        record.page = askedPage
        return PlayStep(big.map { bigPlayEvent(game, it, nowMs) }, next, stale)
    }

    /** Forgets every game not in [gameIds]: read again later, such a game is recorded afresh first. */
    fun forgetExcept(gameIds: Set<String>) {
        records.keys.retainAll(gameIds)
    }

    fun clear() {
        records.clear()
    }

    /**
     * Keeps the memory small: while more than [maxGames] are recorded, the oldest game that [isFinished] goes. A game still
     * on is never dropped here, since its seen ids are what keeps a play without a time from a second card. The ids dropped.
     */
    fun evictFinishedOver(maxGames: Int, isFinished: (String) -> Boolean): List<String> {
        val over = records.size - maxGames
        if (over <= 0) return emptyList()
        val dropped = records.keys.filter(isFinished).take(over)
        dropped.forEach { records.remove(it) }
        return dropped
    }

    private fun remember(game: CardGame, page: Int, plays: List<CorePlay>) {
        val newest = plays.maxOfOrNull { it.sequence } ?: return
        val record = Record(newest, page)
        plays.forEach { record.seen.add(it.id) }
        if (isBasketballPlayLeague(game.leagueId)) record.score = basketballRunningScore(plays, null)
        if (isBaseballPlayLeague(game.leagueId)) record.hitPitches.putAll(ballInPlayPitches(plays))
        records[game.id] = record
    }

    /**
     * A play not seen yet. In soccer the ids alone decide: the feed inserts and removes rows in the middle of the list, so
     * a row's place says nothing about whether it is new.
     */
    private fun isNew(game: CardGame, record: Record, play: CorePlay): Boolean =
        play.id !in record.seen && (isSoccerLeague(game.leagueId) || play.sequence > record.lastSequence)

    private fun classify(game: CardGame, play: CorePlay, page: List<CorePlay>, hitPitches: Map<String, CorePlay>, everyPlay: Boolean): BigPlay? = when {
        isSoccerLeague(game.leagueId) -> classifySoccerPlay(play, everyPlay)
        isBaseballPlayLeague(game.leagueId) -> classifyBaseballPlay(play, page, everyPlay, hitPitches)
        isHockeyPlayLeague(game.leagueId) -> classifyHockeyPlay(play, everyPlay, game.postseason)
        else -> classifyFootballPlay(play)
            ?: if (everyPlay) footballEveryPlayWord(play)?.let { BigPlay(it, play.yards, play) } else null
    }
}

/**
 * The card event of a big play. Its time is the feed's own time of the play when there is one, so a delay counts from the
 * play and not from when the app read it; a time ahead of this phone's clock counts as now.
 */
internal fun bigPlayEvent(game: CardGame, big: BigPlay, nowMs: Long): CardEvent = CardEvent(
    kind = CardKind.BIG_PLAY,
    word = big.word,
    game = game,
    atMs = big.play.wallclockMs?.let { minOf(it, nowMs) } ?: nowMs,
    play = cardPlayOf(game, big.play, if (big.word == CardWord.PENALTY) footballPenaltyTeamId(game, big.play) else footballCreditedTeamId(big.play)),
    yards = big.yards
)

private fun cardPlayOf(game: CardGame, play: CorePlay, teamId: String?): CardPlay = CardPlay(
    // Soccer's short label is cut off in the middle of a name; its long text is one good sentence.
    text = if (isSoccerLeague(game.leagueId)) play.longText.ifEmpty { play.text } else play.text,
    teamId = teamId,
    ballTeamId = play.startTeamId,
    points = play.scoreValue,
    typeText = play.typeText
)

/**
 * The play behind a score card, from a page of the play list: the newest scoring play that led to [game]'s score. A play
 * of an earlier score is not the one on the card, and one without a score can't be told from it, so null when the right one
 * isn't on the page (yet).
 */
internal fun scoringCardPlay(plays: List<CorePlay>, game: CardGame): CardPlay? {
    val away = game.away?.score ?: return null
    val home = game.home?.score ?: return null
    val play = plays.filter { it.scoringPlay && it.soccer?.shootout != true && it.awayScore == away && it.homeScore == home }
        .maxByOrNull { it.sequence } ?: return null
    return cardPlayOf(game, play, footballCreditedTeamId(play))
}
