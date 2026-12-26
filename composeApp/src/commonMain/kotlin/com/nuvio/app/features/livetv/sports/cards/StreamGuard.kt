package com.nuvio.app.features.livetv.sports.cards

/**
 * What is known of a provider's connections. The provider counts every device on the account, this phone too.
 *  - [max]: how many streams it allows at once. Null or 0 is unknown (a plain playlist, no answer, a server that says 0).
 *  - [active]: how many it says are on now; null when it doesn't say.
 *  - [own]: how many of its streams this phone has open: the player's, a recording's, Multiview's.
 */
internal data class ProviderStreams(val max: Int?, val active: Int?, val own: Int = 0)

internal enum class StreamVerdict {
    /** Open the channel. */
    ALLOW,
    /** Close the player's stream first, wait until it is closed, then open the channel. */
    ALLOW_AFTER_CLOSING_OWN,
    /** Don't: stay, or try a channel of another provider. */
    BLOCKED
}

internal enum class StreamBlock {
    /** The provider's streams are all in use. */
    PROVIDER_FULL,
    /** The provider doesn't say how many are in use, and the player is not on it, so it has no stream to give up. */
    COUNT_UNKNOWN
}

/** [reason] is set only for [StreamVerdict.BLOCKED], for the one line that says why. */
internal data class StreamDecision(val verdict: StreamVerdict, val reason: StreamBlock? = null)

/**
 * Whether the app may open a channel by itself without throwing another device off the provider. Many providers allow one
 * stream and drop the running one when a second opens, so the cost is not even: a switch that is skipped is a small loss,
 * a switch that stops the TV in the other room is not. Every doubt is therefore answered with no.
 *
 * Only for what the app does by itself (Follow the action, an automatic start). When the viewer presses Watch, a
 * [StreamVerdict.BLOCKED] is a warning and never stops it.
 */
internal object StreamGuard {

    /**
     * @param wantedProvider the provider of the channel to open.
     * @param playingProvider the provider of what the player shows now; null when nothing plays, or a film from elsewhere.
     * @param providers what is known, by provider; one that is missing is unknown.
     *
     * The rules:
     *  1. **The player is on this provider already.** Its stream closes first, always, even with room for two: the two would
     *     overlap for a moment, and the room may have gone since the count was read. The app's own streams are not another's,
     *     so others = active - own, never below 0: the count lags and may not have ours in it yet.
     *     What stays open after closing (a recording) still counts against the limit.
     *  2. **The player is on this provider and the count is unknown.** Treated as one connection, and this phone holds it:
     *     closing it and opening the next takes nobody's place.
     *  3. **Another provider.** At least one stream must be free by its own count. Streams this phone has there (a
     *     recording) are not closed for a switch, so they take their place: the larger of the two counts is used, for when
     *     the provider's doesn't have them yet. The other way round, a stream this phone has just closed there can still be
     *     in the provider's count: it reads as another's until the provider catches up, so the answer is no a little longer.
     *  4. **Another provider and the count is unknown.** One connection, and it may be in use: no.
     */
    fun decide(wantedProvider: String, playingProvider: String?, providers: Map<String, ProviderStreams>): StreamDecision {
        val known = providers[wantedProvider]
        val playerHoldsIt = playingProvider == wantedProvider
        // What plays is a stream of ours, also when the caller's own count was made a moment too early.
        val own = maxOf(known?.own ?: 0, if (playerHoldsIt) 1 else 0)
        val max = known?.max?.takeIf { it > 0 }
        val active = known?.active?.takeIf { it >= 0 }
        if (max == null || active == null) {
            return if (playerHoldsIt) StreamDecision(StreamVerdict.ALLOW_AFTER_CLOSING_OWN)
            else StreamDecision(StreamVerdict.BLOCKED, StreamBlock.COUNT_UNKNOWN)
        }
        val others = maxOf(0, active - own)
        val ownAfterwards = if (playerHoldsIt) own - 1 else own
        val room = max - others - ownAfterwards >= 1
        return when {
            !room -> StreamDecision(StreamVerdict.BLOCKED, StreamBlock.PROVIDER_FULL)
            playerHoldsIt -> StreamDecision(StreamVerdict.ALLOW_AFTER_CLOSING_OWN)
            else -> StreamDecision(StreamVerdict.ALLOW)
        }
    }
}
