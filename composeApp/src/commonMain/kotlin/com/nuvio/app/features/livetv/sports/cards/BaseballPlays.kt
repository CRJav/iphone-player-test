package com.nuvio.app.features.livetv.sports.cards

/*
 * Big plays of MLB: a double or a triple that scored nobody (a hit that drives in a run is the score card's). "Every play"
 * adds every other ball put in play; a strikeout, a walk and a hit by pitch have none.
 *
 * One plate appearance is a run of plays that share an at-bat id: the pitches, the last of which carries the result as its
 * type ("Double", "Fly Out") and "Ball In Play" in its text, and then one "Play Result" with the sentence ("Contreras
 * doubled to left, Yelich scored."), which also says whether a run scored. Only that result is judged.
 */

private const val PLAY_RESULT = "Play Result"

/** Carries "Ball In Play" in its text like a ball that was hit, but is not one. */
private const val HIT_BY_PITCH = "Hit By Pitch"

private fun isBallInPlayPitch(play: CorePlay): Boolean =
    play.text.contains("Ball In Play", true) && !play.typeText.equals(HIT_BY_PITCH, true)

private fun ballInPlayPitch(result: CorePlay, page: List<CorePlay>): CorePlay? {
    val atBat = result.atBatId ?: return null
    return page.filter { it.atBatId == atBat && it.sequence < result.sequence && isBallInPlayPitch(it) }.maxByOrNull { it.sequence }
}

/** The ball-in-play pitches on a page by at-bat, to remember: a pitch and its result can be on different pages. */
internal fun ballInPlayPitches(page: List<CorePlay>): Map<String, CorePlay> {
    val out = HashMap<String, CorePlay>()
    for (play in page) {
        val atBat = play.atBatId ?: continue
        if (isBallInPlayPitch(play)) out[atBat] = play
    }
    return out
}

private enum class BaseHit { SINGLE, DOUBLE, TRIPLE }

/** The hit the pitch's own type names. This is the feed's word for the result, so "doubled off" can't be taken for a double here. */
private fun hitOfPitch(pitch: CorePlay?): BaseHit? = when (pitch?.typeText?.trim()?.lowercase()) {
    "single", "bunt single", "infield single" -> BaseHit.SINGLE
    "double" -> BaseHit.DOUBLE
    "triple" -> BaseHit.TRIPLE
    else -> null
}

private val SINGLE_WORD = Regex("""\bsingled?\b""")
private val DOUBLED_WORD = Regex("""\bdoubled\b(?!\s+off)""")
private val BALL_IN_PLAY_WORDS =
    Regex("""\b(flied|grounded|lined|popped|fouled|bunted|bunt|reached|forced|sacrifice|sacrificed|fielder's choice|hit into|safe at)\b""")

/** The batter's part of the sentence: what follows the first comma is about the runners ("Smith lined out to first, Jones doubled off first."). */
private fun batterClause(text: String): String = text.substringBefore(',').lowercase()

private fun hitOfClause(clause: String): BaseHit? = when {
    clause.contains("tripled") -> BaseHit.TRIPLE
    DOUBLED_WORD.containsMatchIn(clause) || clause.contains("ground rule double") || clause.contains("ground-rule double") -> BaseHit.DOUBLE
    SINGLE_WORD.containsMatchIn(clause) -> BaseHit.SINGLE
    else -> null
}

/** The card of a baseball [play], or null. [page] is the page it came from, [remembered] the pitches of earlier pages ([ballInPlayPitches]). */
internal fun classifyBaseballPlay(
    play: CorePlay,
    page: List<CorePlay>,
    everyPlay: Boolean,
    remembered: Map<String, CorePlay> = emptyMap()
): BigPlay? {
    if (play.scoringPlay || !play.typeText.equals(PLAY_RESULT, true)) return null
    val pitch = ballInPlayPitch(play, page) ?: play.atBatId?.let { remembered[it] }
    val clause = batterClause(play.text)
    val word = when (hitOfPitch(pitch) ?: hitOfClause(clause)) {
        BaseHit.TRIPLE -> CardWord.TRIPLE
        BaseHit.DOUBLE -> CardWord.DOUBLE
        BaseHit.SINGLE -> if (everyPlay) CardWord.SINGLE else null
        null -> if (everyPlay && (play.hitSpot || pitch != null || BALL_IN_PLAY_WORDS.containsMatchIn(clause))) CardWord.BALL_IN_PLAY else null
    } ?: return null
    return BigPlay(word, 0, play)
}
