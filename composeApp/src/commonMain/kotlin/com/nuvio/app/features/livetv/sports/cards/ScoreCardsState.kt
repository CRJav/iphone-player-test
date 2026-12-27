package com.nuvio.app.features.livetv.sports.cards

import com.nuvio.app.features.livetv.sports.fantasy.FantasyPopup

/*
 * What the card engine (ScoreCards) shows, and nothing about how: the player's card, the line of
 * Follow the action and its buttons are drawn from these types. No text in here.
 */

/** The one card on screen. */
internal sealed interface ShownCard {
    val gameId: String

    /** Another number for every card, so the same game's next card is drawn as a new one. */
    val number: Long

    /** Whether a tap can go to one of your channels. False: the card says that no channel has the game. */
    val hasChannel: Boolean

    data class Full(
        val event: CardEvent,
        override val number: Long,
        override val hasChannel: Boolean,
    ) : ShownCard {
        override val gameId: String get() = event.gameId
    }

    /** Hide scores is on: a type without a score to show. */
    data class SpoilerFree(
        val card: SpoilerFreeCard,
        override val number: Long,
        override val hasChannel: Boolean,
    ) : ShownCard {
        override val gameId: String get() = card.gameId
    }

    /** What a starter of the connected fantasy team just did; a tap closes it. */
    data class Fantasy(
        val popup: FantasyPopup,
        override val number: Long,
    ) : ShownCard {
        override val gameId: String get() = popup.gameId
        override val hasChannel: Boolean get() = false
    }
}

/** Two teams (or a race's title) without any score: all a line of text may say about a game. */
internal data class GameName(val gameId: String, val leagueId: String, val title: String, val awayAbbr: String?, val homeAbbr: String?)

/** Follow the action while it's on. */
internal data class FollowShown(
    val game: GameName?,
    /** The game it goes to next, once [switchAtMs] has come; null: nothing is waiting. */
    val next: GameName?,
    val switchAtMs: Long?,
    /** Stay was pressed: it moves only when Next is pressed. */
    val staying: Boolean,
    /** Why it isn't moving now, or why the last try came to nothing while [quietOverAtMs] counts to the next; null: nothing to say. */
    val why: FollowHold? = null,
    /** When it goes on to a next game if nothing starts or scores before; null while something holds that. */
    val quietOverAtMs: Long? = null,
)

/** One short message at a time, gone after a few seconds. */
internal enum class CardsNotice {
    /** The provider's streams are used by others: it stays, or skipped to another provider. */
    STAYED_STREAMS_IN_USE,
    /** The provider doesn't say how many streams are free: it stays with the stream the phone has. */
    STAYED_STREAMS_UNKNOWN,
    SKIPPED_TO_OTHER_PROVIDER,
    RECORDING_RUNNING,
    NO_OTHER_LIVE_GAME,
    NO_CHANNEL_FOR_GAME,
    STAYING,
    GOING_TO_NEXT,
    CHANNEL_FAILED,
    FOLLOW_ENDED,
    /** A tap goes ahead, but the provider's streams may be used by others. */
    WARN_STREAMS_IN_USE,
    COULD_NOT_GO_BACK,
}

internal data class ScoreCardsState(
    val card: ShownCard? = null,
    val follow: FollowShown? = null,
    /** A card was tapped: what played before can come back. */
    val canGoBack: Boolean = false,
    val notice: CardsNotice? = null,
)

/** The answer to starting Follow the action from a page, with no player open. */
internal sealed interface FollowStart {
    /** Open this channel the way the pages open a game's channel; the engine takes over once it plays. */
    data class Play(val channelKey: String, val eventId: String) : FollowStart
    data object NoLiveGame : FollowStart
    /** Stopped, or asked again meanwhile: nothing to say. */
    data object Cancelled : FollowStart
    data object NoChannel : FollowStart
    /** Every channel found is on a provider whose streams are used by others, or that doesn't say. */
    data class StreamsTaken(val unknown: Boolean) : FollowStart
}
