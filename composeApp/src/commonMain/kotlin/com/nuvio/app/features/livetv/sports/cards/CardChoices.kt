package com.nuvio.app.features.livetv.sports.cards

import kotlin.math.abs

/*
 * Which games make cards, and which cards: a choice per league for the games of teams you follow and one for every other
 * game. The caller keeps the choices as text ([encodeCardChoice]); this file only decides.
 */

/** Games of teams you follow: every play, big plays (with scores), scores only, or no cards. */
internal enum class FollowedCards { ALL, BIG, SCORES, NONE }

/** Every other game of the league: big plays (with scores), scores only, or no cards. */
internal enum class OtherCards { BIG, SCORES, NONE }

/**
 * One league's choice. Nothing chosen: scores and big plays for followed teams, nothing for any other game, so turning
 * cards on never floods someone who follows two teams. Both on NONE turns the league off; there is no separate switch.
 */
internal data class LeagueCardChoice(
    val followed: FollowedCards = FollowedCards.BIG,
    val other: OtherCards = OtherCards.NONE
)

/** The cards one game may make: start, score and final for all but [NONE], plus big plays, plus every play. */
internal enum class CardMode { EVERY_PLAY, BIG_PLAYS, SCORES_ONLY, NONE }

/** The key every soccer competition shares: a club plays in several, and one choice covers them all. */
internal const val SOCCER_CHOICE_KEY: String = "soccer"

/** The key a league's choice is stored under. */
internal fun cardChoiceKey(leagueId: String): String = if (isSoccerLeague(leagueId)) SOCCER_CHOICE_KEY else leagueId

/** How the settings word the levels; null for a league without big plays, where only scores and none make sense. */
internal enum class CardChoiceWording { FOOTBALL, BASKETBALL, BASEBALL, HOCKEY, SOCCER }

internal fun cardChoiceWording(choiceKey: String): CardChoiceWording? = when {
    isFootballPlayLeague(choiceKey) -> CardChoiceWording.FOOTBALL
    isBasketballPlayLeague(choiceKey) -> CardChoiceWording.BASKETBALL
    isBaseballPlayLeague(choiceKey) -> CardChoiceWording.BASEBALL
    isHockeyPlayLeague(choiceKey) -> CardChoiceWording.HOCKEY
    choiceKey == SOCCER_CHOICE_KEY -> CardChoiceWording.SOCCER
    else -> null
}

internal fun encodeCardChoice(choice: LeagueCardChoice): String = "${choice.followed.name}|${choice.other.name}"

/** Reads [encodeCardChoice]'s text; a missing or unknown part is its default. */
internal fun decodeCardChoice(stored: String?): LeagueCardChoice {
    val defaults = LeagueCardChoice()
    val parts = stored?.split('|') ?: return defaults
    return LeagueCardChoice(
        followed = FollowedCards.entries.firstOrNull { it.name == parts.getOrNull(0) } ?: defaults.followed,
        other = OtherCards.entries.firstOrNull { it.name == parts.getOrNull(1) } ?: defaults.other
    )
}

/** Whether one of the game's teams is followed. [followsTeam] is the app's own rule (SportsFollows.followsTeam), which knows that a club is the same in every competition. */
internal fun cardGameFollowed(game: CardGame, followsTeam: (leagueId: String, teamId: String) -> Boolean): Boolean =
    game.teams.any { followsTeam(game.leagueId, it.id) }

/**
 * The cards a game of [leagueId] may make. [master] is the switch for all cards; off, nothing makes one. [choices] is
 * keyed by [cardChoiceKey]. In a league without big plays (Formula 1, rugby) those levels mean scores only.
 */
internal fun cardModeFor(leagueId: String, master: Boolean, followedGame: Boolean, choices: Map<String, LeagueCardChoice>): CardMode {
    if (!master) return CardMode.NONE
    val choice = choices[cardChoiceKey(leagueId)] ?: LeagueCardChoice()
    val mode = if (followedGame) {
        when (choice.followed) {
            FollowedCards.ALL -> CardMode.EVERY_PLAY
            FollowedCards.BIG -> CardMode.BIG_PLAYS
            FollowedCards.SCORES -> CardMode.SCORES_ONLY
            FollowedCards.NONE -> CardMode.NONE
        }
    } else {
        when (choice.other) {
            OtherCards.BIG -> CardMode.BIG_PLAYS
            OtherCards.SCORES -> CardMode.SCORES_ONLY
            OtherCards.NONE -> CardMode.NONE
        }
    }
    return if (cardModeNeedsPlays(mode) && !hasPlayList(leagueId)) CardMode.SCORES_ONLY else mode
}

/** Whether a game in [mode] makes this card. */
internal fun cardModeAllows(mode: CardMode, event: CardEvent): Boolean = when (mode) {
    CardMode.NONE -> false
    CardMode.SCORES_ONLY -> event.kind != CardKind.BIG_PLAY
    CardMode.BIG_PLAYS -> event.kind != CardKind.BIG_PLAY || !isEveryPlayWord(event.word)
    CardMode.EVERY_PLAY -> true
}

/** Whether a game in [mode] needs its play list read at all. */
internal fun cardModeNeedsPlays(mode: CardMode): Boolean = mode == CardMode.BIG_PLAYS || mode == CardMode.EVERY_PLAY

/**
 * The live games whose play list is worth a request this round, by id, with their mode. A game that would make no play
 * card costs none: not the one playing, and none in a league Follow the action runs ([followLeagueIds]) unless
 * [bigPlaysWhileFollowing].
 */
internal fun playListModes(
    games: List<CardGame>,
    master: Boolean,
    followsTeam: (leagueId: String, teamId: String) -> Boolean,
    choices: Map<String, LeagueCardChoice>,
    followLeagueIds: Set<String>,
    playingGameId: String?,
    bigPlaysWhileFollowing: Boolean = false
): Map<String, CardMode> {
    val result = LinkedHashMap<String, CardMode>()
    for (game in games) {
        if (game.state != CardGameState.LIVE || !hasPlayList(game.leagueId) || game.id == playingGameId) continue
        if (game.leagueId in followLeagueIds && !bigPlaysWhileFollowing) continue
        val mode = cardModeFor(game.leagueId, master, cardGameFollowed(game, followsTeam), choices)
        if (cardModeNeedsPlays(mode)) result[game.id] = mode
    }
    return result
}

// ---- One card for one basket ----

/**
 * Whether the score card of [event] is left out because the game's play list makes the card instead. NBA only: its play
 * list also carries the late baskets ([CardWord.NBA_CLUTCH]), so both would make two cards for one basket.
 * [playListRead] is [playListIsRead].
 */
internal fun scoreCardCoveredByPlays(mode: CardMode, event: CardEvent, playListRead: Boolean): Boolean =
    playListRead && event.kind == CardKind.SCORE && isBasketballPlayLeague(event.leagueId) && cardModeNeedsPlays(mode)

/**
 * Whether a game's play list really makes cards right now: Follow the action doesn't run its league without big plays, the
 * first page was recorded ([PlayTracker.knows]; that read makes no card), and no failed request holds it back. In any
 * other case the score card must stay, or the basket would make none at all.
 */
internal fun playListIsRead(followRunsLeague: Boolean, bigPlaysWhileFollowing: Boolean, gameRecorded: Boolean, inBackoff: Boolean): Boolean =
    !(followRunsLeague && !bigPlaysWhileFollowing) && gameRecorded && !inBackoff

/**
 * The games that ended since their last play-list read ([readIds]: ids read while live). They get one more round, so a
 * last basket that is only on the play list still makes its card. They come back as live, for that round only.
 */
internal fun playListLastRound(games: List<CardGame>, readIds: Set<String>): List<CardGame> =
    games.filter { it.state == CardGameState.FINISHED && it.id in readIds }.map { it.copy(state = CardGameState.LIVE) }

/**
 * The ids to keep recorded after a round. A live game that makes no play cards now ([modeIds]: the one playing, Follow's
 * own) is dropped, so leaving it later records afresh and doesn't turn the last minutes into cards. A finished one stays
 * until its last round has run. A postponed or unknown one goes.
 */
internal fun playListIdsToKeep(readIds: Set<String>, stateOf: (String) -> CardGameState?, modeIds: Set<String>): Set<String> =
    readIds.filterTo(HashSet()) { id ->
        when (stateOf(id)) {
            CardGameState.LIVE -> id in modeIds
            CardGameState.FINISHED -> true
            CardGameState.SCHEDULED, CardGameState.NONE, null -> false
        }
    }

/** How far apart a held score card and a play card of the same game are taken for one basket. */
internal const val HELD_DUPLICATE_WINDOW_MS: Long = 120_000L

private fun isBasketballBigWord(word: CardWord): Boolean = when (word) {
    CardWord.NBA_THREE, CardWord.NBA_DUNK, CardWord.NBA_LEAD_CHANGE, CardWord.NBA_TIE, CardWord.NBA_BUZZER_BEATER, CardWord.NBA_CLUTCH -> true
    else -> false
}

/**
 * Whether the score card Follow the action holds for a game (see [heldScoreCard]), detected at [heldAtMs], already tells
 * about this NBA play card. Ask it for a new play card, and for the waiting ones when a held card comes.
 */
internal fun playCardCoveredByHeldScore(event: CardEvent, heldGameId: String, heldAtMs: Long): Boolean =
    event.kind == CardKind.BIG_PLAY && isBasketballBigWord(event.word) && event.gameId == heldGameId &&
        abs(event.atMs - heldAtMs) <= HELD_DUPLICATE_WINDOW_MS
