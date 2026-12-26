package com.nuvio.app.features.livetv.sports.cards

/*
 * What a card says, in typed pieces: the screen turns them into sentences in the phone's language. Not for Hide scores,
 * see [spoilerFree].
 */

internal enum class PlayTitleKind { TOUCHDOWN, FIELD_GOAL, GOAL, THREE, TWO, FREE_THROW, SCORE }

/** "Touchdown 49ers", "Goal Liverpool"; [teamName] is null when the play names no team of the game. */
internal data class PlayTitle(val kind: PlayTitleKind, val teamName: String?)

/** The line over the text of a scoring play; null without a play (the card then shows [CardEvent.word]) and for a big play, whose word is its title. */
internal fun cardPlayTitle(event: CardEvent): PlayTitle? {
    if (event.kind == CardKind.BIG_PLAY) return null
    val play = event.play ?: return null
    val kind = when (event.game.sportKey) {
        "football" -> when (event.word) {
            CardWord.TOUCHDOWN -> PlayTitleKind.TOUCHDOWN
            CardWord.FIELD_GOAL -> PlayTitleKind.FIELD_GOAL
            else -> PlayTitleKind.SCORE
        }
        "basketball" -> when (play.points) {
            3 -> PlayTitleKind.THREE
            2 -> PlayTitleKind.TWO
            1 -> PlayTitleKind.FREE_THROW
            else -> PlayTitleKind.SCORE
        }
        "soccer", "hockey" -> PlayTitleKind.GOAL
        else -> PlayTitleKind.SCORE
    }
    return PlayTitle(kind, event.game.team(play.teamId)?.name)
}

/**
 * The team that made the play, whose logo and colour the card uses. For a sack that is the other team than the one with
 * the ball, since the feed credits a sack to the team that was sacked. Null when the feed names no team of the game.
 */
internal fun cardPlayTeam(event: CardEvent): CardTeam? {
    val play = event.play ?: return null
    if (event.word == CardWord.SACK) {
        val offense = event.game.team(play.ballTeamId ?: play.teamId) ?: return null
        return event.game.teams.firstOrNull { it.id != offense.id }
    }
    return event.game.team(play.teamId)
}

internal enum class CardLeadKind { LEAD, TIED, FINAL_WIN, FINAL_TIED }

/** "Jazz lead 98 to 97", "Tied 100 to 100", "Final: Jazz win 112 to 108"; [teamName] is null when tied. */
internal data class CardLead(val kind: CardLeadKind, val teamName: String?, val high: Int, val low: Int)

/** Who leads, or won; null without two scores. */
internal fun cardLead(game: CardGame): CardLead? {
    val away = game.away ?: return null
    val home = game.home ?: return null
    val a = away.score ?: return null
    val h = home.score ?: return null
    val finished = game.state == CardGameState.FINISHED
    if (a == h) return CardLead(if (finished) CardLeadKind.FINAL_TIED else CardLeadKind.TIED, null, a, h)
    val kind = if (finished) CardLeadKind.FINAL_WIN else CardLeadKind.LEAD
    return if (a > h) CardLead(kind, away.name, a, h) else CardLead(kind, home.name, h, a)
}

/** [CLOCK]: only a running minute ("52'"), as in soccer. */
internal enum class PeriodKind { QUARTER, HALF, PERIOD, OVERTIME, INNING, CLOCK, FINAL }

/**
 * Where the game is: "Q4 3:48", "2nd overtime 1:12", "Top 5th", "52'". [number] is the period of its kind (the 2nd
 * overtime is 2), null for [PeriodKind.CLOCK] and [PeriodKind.FINAL]; [clock] is the feed's own clock text. [phase] says
 * whether the period is over, it is halftime, a shootout is on, or which half of the inning it is.
 */
internal data class PeriodLine(
    val kind: PeriodKind,
    val number: Int? = null,
    val clock: String? = null,
    val phase: CardPhase = CardPhase.IN_PLAY
)

/** The period line of a game that is on or over; null when there is nothing to say (the screen can then use the event's own status). */
internal fun cardPeriodLine(game: CardGame): PeriodLine? {
    if (game.state == CardGameState.FINISHED) return PeriodLine(PeriodKind.FINAL)
    if (game.state != CardGameState.LIVE) return null
    val kind = when (game.sportKey) {
        "football" -> PeriodKind.QUARTER
        "basketball" -> if (cardRegulationPeriods(game.leagueId) == 2) PeriodKind.HALF else PeriodKind.QUARTER
        "hockey" -> PeriodKind.PERIOD
        "baseball" -> PeriodKind.INNING
        else -> null
    }
    val period = game.period
    if (kind == null || period == null) {
        if (game.phase == CardPhase.HALFTIME) return PeriodLine(PeriodKind.HALF, 1, null, CardPhase.HALFTIME)
        return game.clock?.let { PeriodLine(PeriodKind.CLOCK, null, it) }
    }
    val extra = period - cardRegulationPeriods(game.leagueId)
    if (kind != PeriodKind.INNING && extra > 0) return PeriodLine(PeriodKind.OVERTIME, extra, game.clock, game.phase)
    return PeriodLine(kind, period, game.clock, game.phase)
}

/** The team with the ball, for "DET ball" next to [CardGame.down]; null when unknown. */
internal fun cardBallTeam(game: CardGame): CardTeam? = game.team(game.ballTeamId)
