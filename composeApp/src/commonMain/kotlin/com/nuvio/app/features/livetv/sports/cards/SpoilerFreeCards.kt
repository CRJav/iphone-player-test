package com.nuvio.app.features.livetv.sports.cards

/** What a card may say with Hide scores on: a game started, or something happened in it. */
internal enum class SpoilerFreeKind { START, UPDATE }

/** A team without its score. */
internal data class SpoilerFreeTeam(val id: String, val name: String, val abbr: String)

/**
 * A card for Hide scores. It is a type of its own, without a field for a score, a word, a play, a clock or a winner, so the
 * screen can't show one by mistake. Both teams are always given, in the same order: nothing says which one it is about.
 */
internal data class SpoilerFreeCard(
    val kind: SpoilerFreeKind,
    val gameId: String,
    val leagueId: String,
    val title: String,
    val away: SpoilerFreeTeam?,
    val home: SpoilerFreeTeam?
)

private fun CardTeam.spoilerFree() = SpoilerFreeTeam(id, name, abbr)

/**
 * [event] with nothing that gives the game away.
 *  - A start stays a start.
 *  - A score and a big play become the same neutral update: "something happened in A - B".
 *  - A final makes no card (null). Its only news is the result, and as the one card without a channel to switch to it would
 *    still say that the game is over.
 */
internal fun spoilerFree(event: CardEvent): SpoilerFreeCard? {
    val kind = when (event.kind) {
        CardKind.START -> SpoilerFreeKind.START
        CardKind.SCORE, CardKind.BIG_PLAY -> SpoilerFreeKind.UPDATE
        CardKind.FINAL -> return null
    }
    val game = event.game
    return SpoilerFreeCard(kind, game.id, game.leagueId, game.title, game.away?.spoilerFree(), game.home?.spoilerFree())
}
