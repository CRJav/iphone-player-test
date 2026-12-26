package com.nuvio.app.features.livetv.sports.cards

/*
 * Big plays of the NFL and college football. A play that scores is never one: the score card shows it.
 */

/** A catch or run of this many yards or more is a big play. */
internal const val FOOTBALL_BIG_PLAY_YARDS: Int = 25

/**
 * The big play in [play], or null:
 *  - an interception, also one the feed labelled as an own fumble recovery (then its text says INTERCEPTED);
 *  - a lost fumble: not one the team recovered itself;
 *  - a sack on 3rd or 4th down, where it ends the drive; on 1st and 2nd down it is a plain play;
 *  - a 4th-down try, made or stopped (see [isFourthDownTry]);
 *  - a catch or run of [FOOTBALL_BIG_PLAY_YARDS] yards or more.
 * A punt or a turnover on downs changes the team with the ball too, so the kind of play decides, not the change.
 */
internal fun classifyFootballPlay(play: CorePlay): BigPlay? {
    if (play.scoringPlay) return null
    val type = play.typeText?.trim().orEmpty()
    if (type.isEmpty()) return null
    val teamChanged = play.startTeamId != null && play.endTeamId != null && play.startTeamId != play.endTeamId
    val lost = play.isTurnover || teamChanged
    val word = when {
        type.contains("Interception", true) -> CardWord.INTERCEPTION
        type.contains("Fumble", true) && type.contains("(Own)", true) ->
            if (lost && fullText(play).contains("INTERCEPTED")) CardWord.INTERCEPTION else null
        type.contains("Fumble", true) && (type.contains("Opp", true) || lost) -> CardWord.FUMBLE
        type.equals("Sack", true) && (play.startDown == 3 || play.startDown == 4) -> CardWord.SACK
        isFourthDownTry(play) -> if (fourthDownMade(play)) CardWord.FOURTH_CONVERTED else CardWord.FOURTH_STOPPED
        type.equals("Pass Reception", true) && play.yards >= FOOTBALL_BIG_PLAY_YARDS -> CardWord.LONG_CATCH
        type.equals("Rush", true) && play.yards >= FOOTBALL_BIG_PLAY_YARDS -> CardWord.LONG_RUN
        else -> null
    } ?: return null
    return BigPlay(word, play.yards, play)
}

private fun fullText(play: CorePlay): String = play.longText.ifEmpty { play.text }

/** The short text never says "kneels" or "spiked", so the long one is read. */
private fun isKneelOrSpike(play: CorePlay): Boolean {
    val t = fullText(play).lowercase()
    return t.contains("kneel") || t.contains("spike")
}

/** A catch, an incomplete pass or a rush on 4th down that didn't score. Punts, field goal tries, penalties, kneels and spikes are no try. */
internal fun isFourthDownTry(play: CorePlay): Boolean {
    if (play.scoringPlay || play.startDown != 4) return false
    val type = play.typeText?.trim().orEmpty()
    val scrimmage = type.equals("Pass Reception", true) || type.equals("Pass Incompletion", true) || type.equals("Rush", true)
    return scrimmage && !isKneelOrSpike(play)
}

/**
 * Whether a 4th-down try got the first down: the feed's own end of the play says 1st down for the same team. Without that,
 * the yards gained against the yards to go. The next play is not used: it is usually not out yet when this one is read.
 */
internal fun fourthDownMade(play: CorePlay): Boolean {
    if (play.endDown != null && play.startTeamId != null && play.endTeamId != null) {
        return play.startTeamId == play.endTeamId && play.endDown == 1
    }
    val distance = play.startDistance ?: return false
    return play.yards >= distance
}

/** Rows of the play list that are no play. */
private val NOT_A_PLAY = listOf("timeout", "end period", "end of", "two-minute", "two minute", "coin toss", "end game", "end quarter")

/** The word of a plain play for an "every play" card, or null for what is no real play: timeouts, ends of periods, kneels, spikes, and a play that scores. */
internal fun footballEveryPlayWord(play: CorePlay): CardWord? {
    if (play.scoringPlay || isKneelOrSpike(play)) return null
    val type = play.typeText?.trim().orEmpty()
    if (type.isEmpty() || NOT_A_PLAY.any { type.contains(it, true) }) return null
    return when {
        type.equals("Pass Reception", true) -> CardWord.PASS_COMPLETE
        type.equals("Pass Incompletion", true) -> CardWord.PASS_INCOMPLETE
        type.equals("Rush", true) -> CardWord.RUN
        type.contains("Field Goal", true) -> CardWord.FIELD_GOAL_MISSED
        type.contains("Punt", true) -> CardWord.PUNT
        type.contains("Kickoff", true) -> CardWord.KICKOFF
        type.contains("Penalty", true) -> CardWord.PENALTY
        else -> CardWord.OTHER_PLAY
    }
}

/**
 * The team a play is credited to. On a punt, a kickoff and a missed field goal the feed names the receiving team; the card
 * names the one that kicked. A return, a score and every play of another sport keep the feed's team.
 */
internal fun footballCreditedTeamId(play: CorePlay): String? {
    val type = play.typeText.orEmpty()
    val kick = type.contains("Field Goal", true) ||
        ((type.contains("Punt", true) || type.contains("Kickoff", true)) && !type.contains("Return", true))
    return if (kick && !play.scoringPlay) play.startTeamId ?: play.teamId else play.teamId
}

/** The play texts write some teams differently from the scoreboard. */
private val PLAY_TEXT_ABBREVIATIONS = mapOf("LA" to "LAR", "WAS" to "WSH", "ARZ" to "ARI", "BLT" to "BAL", "CLV" to "CLE", "HST" to "HOU")
private val PENALTY_ON = Regex("""PENALTY on ([A-Za-z]{2,5})\b""")

/** The penalized team, from the text ("PENALTY on WAS-..."): the feed's own team on a penalty can be the other one. Null when the text names no team of [game]. */
internal fun footballPenaltyTeamId(game: CardGame, play: CorePlay): String? {
    val abbr = PENALTY_ON.find(fullText(play))?.groupValues?.get(1)?.uppercase() ?: return null
    val wanted = setOfNotNull(abbr, PLAY_TEXT_ABBREVIATIONS[abbr])
    return game.teams.firstOrNull { it.abbr.uppercase() in wanted }?.id
}
