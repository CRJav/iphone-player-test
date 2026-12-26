package com.nuvio.app.features.livetv.sports.cards

/**
 * The way back after a card was tapped. The tap moves the player from what was playing to the card's channel; one Back there
 * returns to what was playing before, and the next Back leaves the player as usual, so there is no chain of games to go
 * back through.
 *
 * [K] names what plays (a channel, or a film or episode when the caller gives those a key too); [T] is what the caller needs
 * to open it again.
 *
 * The way back exists only while the player shows the card's game. Anything else that is reported clears it (another channel,
 * Follow the action moving on, a reminder), and so does [clear]. When the app itself moves the card's game to another channel,
 * because one failed, the way back moves along ([retarget]). Between [take] and [finishReturn] the return is being made: a
 * second Back does nothing, and another channel reported in that time cancels it. Use from one thread.
 */
internal class CardReturn<K : Any, T : Any> {
    private sealed interface State<out K, out T>
    private class Point<K, T>(val from: K, val data: T, val to: K, val arrived: Boolean, val old: K?) : State<K, T>
    private class Returning<K>(val to: K, val old: K?) : State<K, Nothing>

    /** What one Back gets. */
    sealed interface Back<out T> {
        /** Return to this now. */
        data class Go<T>(val data: T) : Back<T>
        /** A return is being made already: this Back does nothing. */
        data object InProgress : Back<Nothing>
        /** Nothing to return to: Back does what it always does. */
        data object None : Back<Nothing>
    }

    private var state: State<K, T>? = null

    /** Whether there is a way back, or one is being made. */
    val isSet: Boolean get() = state != null

    /** A tapped card moves the player from [from] to [to]. No way back when nothing was playing, or the same channel was. */
    fun set(from: K?, data: T?, to: K) {
        state = if (from == null || data == null || from == to) null else Point(from, data, to, arrived = false, old = null)
    }

    /** The app moved the card's game from channel [old] to [new]. A late report of [old] doesn't clear the way back until [new] plays. */
    fun retarget(old: K, new: K) {
        if (old == new) return
        when (val s = state) {
            is Point -> if (s.to == old) state = Point(s.from, s.data, new, s.arrived, old)
            is Returning -> if (s.to == old) state = Returning(new, old)
            null -> Unit
        }
    }

    /** The player reports what plays. Until the card's channel does, the player may still report what was playing before. */
    fun onPlaying(key: K?) {
        when (val s = state) {
            is Point -> when {
                key == s.to -> state = Point(s.from, s.data, s.to, arrived = true, old = null)
                key != null && key == s.old -> Unit
                !s.arrived && key == s.from -> Unit
                else -> state = null
            }
            is Returning -> when {
                key == s.to -> state = Returning(s.to, null)
                key != null && key == s.old -> Unit
                else -> state = null
            }
            null -> Unit
        }
    }

    /** The player closed, or Multiview opened. */
    fun clear() {
        state = null
    }

    /** One Back. [Back.Go] once, and only after the card's channel has played. */
    fun take(): Back<T> = when (val s = state) {
        is Point -> if (s.arrived) {
            state = Returning(s.to, s.old)
            Back.Go(s.data)
        } else {
            Back.None
        }
        is Returning -> Back.InProgress
        null -> Back.None
    }

    /** What to return to is ready to play: true when the return is still wanted. The way back is gone either way. */
    fun finishReturn(): Boolean {
        val wanted = state is Returning
        if (wanted) state = null
        return wanted
    }
}

/** Follow the action as it stood just before a card was tapped: the game and the channel it was on. */
internal data class FollowBefore<K>(val gameId: String?, val channel: K?)

/**
 * [before] when it is worth keeping for the way back: Follow the action is on, it is not in the middle of a switch of its own
 * (its game and the channel playing don't match then), and its channel is the one playing.
 */
internal fun <K> followSnapshotForCard(following: Boolean, switchInFlight: Boolean, playing: K?, before: FollowBefore<K>): FollowBefore<K>? =
    before.takeIf { following && !switchInFlight && playing != null && it.channel == playing }

/**
 * What Follow the action goes back to when the way back leads to [returnTo]; null when it stays as it is. The viewer chose
 * that game, so the caller moves there with the full time again ([FollowState.moveTo]): a waiting event must not take the
 * viewer away right after going back. Follow the action that was turned off meanwhile stays off.
 */
internal fun <K> followAfterReturn(before: FollowBefore<K>?, followingNow: Boolean, returnTo: K): FollowBefore<K>? =
    before?.takeIf { followingNow && it.gameId != null && it.channel == returnTo }
