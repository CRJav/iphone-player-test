package com.nuvio.app.features.livetv.sports.cards

import kotlin.math.abs

/*
 * Big plays of the NBA. Unlike in the other sports a scoring play can be one, since a basket is no event by itself. While
 * a game's play list is read it also makes the cards for late baskets, and the score card is left out
 * ([scoreCardCoveredByPlays]): one basket, one card, by one clock.
 */

/** A made basket with this much or less on the clock beat the buzzer. */
internal const val BASKETBALL_BUZZER_SECONDS: Double = 1.0

/**
 * The score after [play] when it moves [running] forward, else null. When the feed corrects a game it sends old scores
 * again as new plays, and a play that doesn't score can carry an old score; neither may become the score "before" the
 * next basket, or a lead change would be seen that never was. A play that repeats the score is no second basket.
 */
private fun scoreAfter(play: CorePlay, running: Pair<Int, Int>?): Pair<Int, Int>? {
    if (!play.scoringPlay) return null
    val away = play.awayScore ?: return null
    val home = play.homeScore ?: return null
    if (running != null) {
        if (away < running.first || home < running.second) return null
        if (away + home <= running.first + running.second) return null
    }
    return away to home
}

/** The score after [plays] (oldest first), from [prior] on. */
internal fun basketballRunningScore(plays: List<CorePlay>, prior: Pair<Int, Int>?): Pair<Int, Int>? {
    var running = prior
    for (play in plays) running = scoreAfter(play, running) ?: running
    return running
}

/**
 * The cards among [plays] (oldest first, all new), with [prior] the score before the first (null: unknown, that play is
 * then no lead change or tie). The first that fits:
 *  - a made field goal at the buzzer, in any quarter;
 *  - a lead change or a tie in the 2nd half, free throws included. Going ahead from a tie is a lead change;
 *  - a made three or a dunk in the 4th quarter or overtime;
 *  - any other score in the clutch window with the game within [BASKETBALL_CLUTCH_MARGIN] points;
 *  - with [everyPlay], any other made field goal; never a free throw.
 */
internal fun basketballBigPlays(plays: List<CorePlay>, prior: Pair<Int, Int>?, everyPlay: Boolean): List<BigPlay> {
    val out = ArrayList<BigPlay>()
    var before = prior
    for (play in plays) {
        val after = scoreAfter(play, before) ?: continue
        basketballWord(play, before, after, everyPlay)?.let { out += BigPlay(it, 0, play) }
        before = after
    }
    return out
}

private fun basketballWord(play: CorePlay, before: Pair<Int, Int>?, after: Pair<Int, Int>, everyPlay: Boolean): CardWord? {
    val f = play.basketball ?: return null
    val fieldGoal = f.shootingPlay && f.pointsAttempted >= 2
    val clock = f.clockSeconds
    if (fieldGoal && clock != null && clock <= BASKETBALL_BUZZER_SECONDS) return CardWord.NBA_BUZZER_BEATER
    if (f.period >= 3 && before != null) {
        val was = before.first - before.second
        val now = after.first - after.second
        if (now != 0 && (was == 0 || (was > 0) != (now > 0))) return CardWord.NBA_LEAD_CHANGE
        if (was != 0 && now == 0) return CardWord.NBA_TIE
    }
    if (fieldGoal && f.period >= 4) {
        if (play.scoreValue == 3) return CardWord.NBA_THREE
        if (play.typeText?.contains("Dunk", true) == true) return CardWord.NBA_DUNK
    }
    val close = abs(after.first - after.second) <= BASKETBALL_CLUTCH_MARGIN
    if (close && basketballClutchWindow("basketball/nba", f.period, clock)) return CardWord.NBA_CLUTCH
    return if (everyPlay && fieldGoal) CardWord.NBA_BASKET else null
}
