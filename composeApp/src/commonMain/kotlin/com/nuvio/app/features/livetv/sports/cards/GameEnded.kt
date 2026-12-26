package com.nuvio.app.features.livetv.sports.cards

/** A game starting within this time may be picked to watch already: its channel is showing the build-up. */
internal const val GAME_PLAY_LEAD_MS: Long = 15 * 60_000L

/** What a card's channel list shows. For a game that is over: no channels, and the final score when both sides have one. */
internal data class CardChannels<T>(
    val options: List<T>,
    val ended: Boolean,
    val finalAway: Int? = null,
    val finalHome: Int? = null
)

/**
 * A finished game never lists live channels: an event channel closes with its game, and any other is showing something else
 * by then. The list says that the game is over instead. The final score is left out with [hideScores].
 */
internal fun <T> cardChannels(game: CardGame, options: List<T>, hideScores: Boolean): CardChannels<T> {
    if (game.state != CardGameState.FINISHED) return CardChannels(options, ended = false)
    val away = game.away?.score
    val home = game.home?.score
    if (hideScores || away == null || home == null) return CardChannels(emptyList(), ended = true)
    return CardChannels(emptyList(), ended = true, finalAway = away, finalHome = home)
}

/**
 * Whether to read a game's status afresh before switching to it. A card can be up for a while and the last read can be a
 * minute old, so a game that is on, or about to start, may have ended or been put off since.
 */
internal fun needsFreshStatus(game: CardGame, nowMs: Long): Boolean = when (game.state) {
    CardGameState.LIVE -> true
    CardGameState.SCHEDULED -> game.startMs - nowMs <= GAME_PLAY_LEAD_MS
    CardGameState.FINISHED, CardGameState.NONE -> false
}
