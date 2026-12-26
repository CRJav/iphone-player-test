package com.nuvio.app.features.livetv.sports.cards

/*
 * Big plays of soccer: a penalty taken and not scored, and a shot saved inside the box. "Every play" adds the other shots.
 * A goal is the score card's.
 *
 * There is no card for a penalty that is awarded: the feed has no row for it one can trust. It shows up late, as a foul, a
 * touch or a VAR decision, and is put in behind rows that were read before.
 */

/** The penalty area in the feed's 0..100 units: 16.5 m of 105 m from the goal line, 40.3 m of 68 m across. */
private const val BOX_X_MIN: Double = 84.3
private const val BOX_Y_MIN: Double = 20.4
private const val BOX_Y_MAX: Double = 79.6

internal fun inSoccerBox(x: Double, y: Double): Boolean = x >= BOX_X_MIN && y in BOX_Y_MIN..BOX_Y_MAX

/** The card for a soccer [play], or null. */
internal fun classifySoccerPlay(play: CorePlay, everyPlay: Boolean): BigPlay? {
    val f = play.soccer
    if (play.scoringPlay || f?.shootout == true || f?.ownGoal == true) return null
    val type = play.typeText?.trim().orEmpty()
    val x = f?.x
    val y = f?.y
    val savedInBox = x != null && y != null && inSoccerBox(x, y) && f?.penaltyKick != true
    val word = when {
        // A scored penalty is a goal, whatever the scoring flag says.
        type.startsWith("Penalty - ", true) -> when {
            type.contains("Scored", true) -> null
            type.contains("Saved", true) -> CardWord.PENALTY_SAVED
            else -> CardWord.PENALTY_MISSED
        }
        type.equals("Shot On Target", true) -> when {
            savedInBox -> CardWord.SHOT_SAVED_IN_BOX
            everyPlay -> CardWord.SHOT_ON_TARGET
            else -> null
        }
        everyPlay && type.equals("Shot Off Target", true) -> CardWord.SHOT_OFF_TARGET
        everyPlay && type.equals("Shot Blocked", true) -> CardWord.SHOT_BLOCKED
        else -> null
    } ?: return null
    return BigPlay(word, 0, play)
}
