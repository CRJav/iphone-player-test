package com.nuvio.app.features.livetv.sports.cards

import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.data.LiveTvRepository
import com.nuvio.app.features.livetv.data.StreamProvider
import com.nuvio.app.features.livetv.data.ProviderStreams as PhoneStreams
import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.livetv.model.LiveTvClock
import com.nuvio.app.features.livetv.player.LiveTvPlayback
import com.nuvio.app.features.livetv.sports.SportsAddonSource
import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.SportsGameChannels
import com.nuvio.app.features.livetv.sports.SportsRepository
import com.nuvio.app.features.livetv.sports.SportsWatchRules
import com.nuvio.app.features.livetv.sports.currentSportsWatchRules
import com.nuvio.app.features.player.PlayerSeam
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** A coroutine of the card engine: what goes wrong in it ends it, never the app. */
internal fun CoroutineScope.launchSafely(block: suspend CoroutineScope.() -> Unit): Job = launch {
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // Not logged: a message can hold an address with a login.
    }
}

/**
 * The channels a card or Follow the action may open for a game: sure matches only, and only what the viewer could open
 * without a PIN ([SportsWatchRules]), in the game page's order. Use from the engine's thread.
 * Open for a test's own channels only.
 */
internal open class CardChannelPicker {
    private val searchAgain = SearchAgain()

    /** Not a sports add-on's stream: the player doesn't treat it as a live channel, so Follow the action would end there and a card's way back be lost. */
    private fun mayPlay(channel: LiveChannel, rules: SportsWatchRules): Boolean =
        channel.sourceId != SportsAddonSource.SOURCE_ID && rules.permits(channel)

    open fun hasSure(gameId: String, skip: Set<String> = emptySet()): Boolean {
        val sure = SportsRepository.matches.value[gameId].orEmpty().filter { it.sure && it.channel.key !in skip }
        if (sure.isEmpty()) return false
        val rules = currentSportsWatchRules()
        return sure.any { mayPlay(it.channel, rules) }
    }

    /** Best first: the channel the viewer last chose for this game, then the page's own order (your corrections, region, best channel). */
    open suspend fun channels(gameId: String, skip: Set<String> = emptySet()): List<LiveChannel> {
        val rules = currentSportsWatchRules()
        val sure = SportsRepository.matches.value[gameId].orEmpty()
            .filter { it.sure && it.channel.key !in skip }.map { it.channel }.distinctBy { it.key }
        if (sure.isEmpty()) return emptyList()
        // The playlist may have been read again since the match: its own copy counts, and one that is gone doesn't.
        val keys = sure.mapTo(HashSet()) { it.key }
        val current = LiveTvRepository.allDisplayChannels.value.filter { it.key in keys }.associateBy { it.key }
        val allowed = sure.mapNotNull { current[it.key] }.filter { mayPlay(it, rules) }
        return SportsGameChannels.first(LiveTvPreferences.activeProfile.value, gameId, allowed)
    }

    /**
     * No sure channel yet: looks for this one game's, on this phone only. The search for all games waits while a video
     * plays, so a game that has just begun may have none. Once per game in half an hour, sooner when it could not be done
     * ([SearchAgain]). True when it has one now.
     */
    open suspend fun search(event: SportsEvent): Boolean {
        if (hasSure(event.id)) return true
        if (!searchAgain.begin(event.id, LiveTvClock.nowMs())) return false
        val found = try {
            SportsRepository.findChannelsForGame(event)
        } catch (e: CancellationException) {
            searchAgain.cancelled(event.id)
            throw e
        } catch (_: Exception) {
            // The channels or the guide are still loading, or changed meanwhile.
            searchAgain.failed(event.id, LiveTvClock.nowMs())
            0
        }
        if (found == 0) return false
        // The list for the screens follows the search a moment later.
        withTimeoutOrNull(2_000L) { SportsRepository.matches.first { event.id in it } }
        return hasSure(event.id)
    }

    /** Whether [search] would really look now. */
    open fun maySearch(gameId: String): Boolean = searchAgain.may(gameId, LiveTvClock.nowMs())

    open fun channel(key: String): LiveChannel? =
        LiveTvRepository.allDisplayChannels.value.firstOrNull { it.key == key }
            ?: SportsRepository.matches.value.values.asSequence().flatten().firstOrNull { it.channel.key == key }?.channel
}

/** Whose streams are in use, for the switches of the card engine. */
internal open class CardStreams {
    /** The account the player holds a stream of: its channel's, or that of a film played from a provider. */
    open suspend fun playing(): StreamProvider? = withContext(Dispatchers.Main) {
        val link = PlayerSeam.playingLink() ?: return@withContext null
        LiveTvPlayback.continuousChannel(link)?.let(PhoneStreams::providerOf)
            ?: StreamProvider.ofLink(link, LiveTvPreferences.playlists.value)
    }

    open fun providerOf(channel: LiveChannel): StreamProvider = PhoneStreams.providerOf(channel)

    /** The place of [channel]'s playlist in the viewer's list, from 1; null: it is from none of them. */
    open fun position(channel: LiveChannel): Int? =
        LiveTvPreferences.playlists.value.indexOfFirst { it.id == channel.sourceId }.takeIf { it >= 0 }?.plus(1)

    open fun recording(): Set<StreamProvider> = PhoneStreams.recording().keys

    /** The phone's stream there has just gone. */
    open fun left(provider: StreamProvider) = PhoneStreams.left(provider)

    /** When to look again at a provider that says it is full; null: the count is not ours. */
    open fun lookAgainAt(provider: StreamProvider): Long? = PhoneStreams.lookAgainAt(provider)

    /** [again]: past the answer that is kept for some seconds. */
    open fun look(playing: StreamProvider?, asks: Int, again: Boolean = false): StreamLook<StreamProvider> =
        StreamLook(playing, PhoneStreams.besidesPlayer(), asks, { it.countable }) { provider ->
            val count = if (again) PhoneStreams.again(provider) else PhoneStreams.fresh(provider)
            Pair(count.max, count.active)
        }

    /**
     * For a channel the viewer chose: whether its provider says all its streams are used by others. It never blocks and
     * never holds a press up for longer than [WARN_WAIT_MS]. A provider that doesn't say gets no warning: with a plain
     * playlist that would be one at every press.
     */
    open suspend fun usedByOthers(channel: LiveChannel): Boolean {
        val wanted = providerOf(channel)
        if (!wanted.countable) return false
        val decision = withTimeoutOrNull(WARN_WAIT_MS) { look(playing(), asks = 1).decide(wanted) } ?: return false
        return decision.reason == StreamBlock.PROVIDER_FULL && lookAgainAt(wanted) == null
    }

    private companion object {
        const val WARN_WAIT_MS = 900L
    }
}
