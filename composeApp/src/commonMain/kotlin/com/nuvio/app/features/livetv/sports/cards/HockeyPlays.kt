package com.nuvio.app.features.livetv.sports.cards

import kotlin.math.abs

/*
 * Big plays of the NHL: a penalty shot that didn't score, and a shot on goal in the last 2:00 of the 3rd period or an
 * overtime of a tied or one-goal game. "Every play" adds every other shot on goal. A goal is the score card's, and nothing
 * in a shootout makes a card.
 *
 * In the feed "Shot" is a shot on goal ("Missed" and "Blocked" are not), and the clock counts up: seconds played.
 */

private const val PERIOD_SECONDS: Int = 1_200

/** The overtime of the regular season is 5:00. */
private const val SHORT_OVERTIME_SECONDS: Int = 300

/** The "late" window. */
internal const val HOCKEY_LATE_SECONDS: Int = 120

/** Goals between the teams, at most, for a late shot to matter. */
internal const val HOCKEY_LATE_MARGIN: Int = 1

/**
 * How long [period] lasts. The 4th is a 5:00 overtime in the regular season and a full period in the playoffs. When the
 * app doesn't know it is a playoff game ([postseason] false), its first overtime reads as 5:00, and that is wrong in two
 * ways: a shot 3:00 to 5:00 into it makes a late-shot card too early, and one in its real last 2:00 makes none (the time
 * left is below zero by then). Later overtimes are read right.
 */
internal fun hockeyPeriodSeconds(period: Int, postseason: Boolean): Int =
    if (period == 4 && !postseason) SHORT_OVERTIME_SECONDS else PERIOD_SECONDS

/** The shootout is period 5 with the clock at 0, in the regular season only. */
private fun isShootout(play: CorePlay, postseason: Boolean): Boolean =
    !postseason && (play.period ?: 0) >= 5 && (play.clockSeconds ?: 0) == 0

private fun isPenaltyShot(play: CorePlay): Boolean =
    play.strength.equals("penalty-shot", true) || play.shotInfo.equals("penalty-shot", true) || play.text.contains("penalty shot", true)

/** In the last 2:00 of the 3rd or an overtime, tied or one goal apart by the play's own score. */
internal fun isLateHockeyPlay(play: CorePlay, postseason: Boolean): Boolean {
    val period = play.period ?: return false
    val played = play.clockSeconds ?: return false
    if (period < 3 || isShootout(play, postseason)) return false
    if (hockeyPeriodSeconds(period, postseason) - played !in 0..HOCKEY_LATE_SECONDS) return false
    val away = play.awayScore ?: return false
    val home = play.homeScore ?: return false
    return abs(away - home) <= HOCKEY_LATE_MARGIN
}

/** The card for a hockey [play], or null. */
internal fun classifyHockeyPlay(play: CorePlay, everyPlay: Boolean, postseason: Boolean = false): BigPlay? {
    if (play.scoringPlay || isShootout(play, postseason)) return null
    val type = play.typeText?.trim().orEmpty()
    val onGoal = type.equals("Shot", true)
    val attempt = onGoal || type.equals("Missed", true) || type.equals("Blocked", true)
    val word = when {
        attempt && isPenaltyShot(play) -> CardWord.HOCKEY_PENALTY_SHOT
        onGoal && isLateHockeyPlay(play, postseason) -> CardWord.HOCKEY_LATE_SHOT
        onGoal && everyPlay -> CardWord.HOCKEY_SHOT
        else -> return null
    }
    return BigPlay(word, 0, play)
}
