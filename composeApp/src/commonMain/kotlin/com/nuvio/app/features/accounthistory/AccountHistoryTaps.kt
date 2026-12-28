package com.nuvio.app.features.accounthistory

import com.nuvio.app.core.media.isEpisodicType
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watched.isEpisode
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.buildWatchProgressKey
import com.nuvio.app.features.watchprogress.resolvedProgressKey
import kotlin.concurrent.Volatile

/*
 * What one tap may delete in the account, and when a complete series may get a mark of its own there.
 */

/** The marks that go when [items] are set to "not watched": exactly these, and not those of other episodes. */
internal fun marksToDelete(items: Collection<WatchedItem>): List<HistoryKey> =
    items.filterNot { it.staysOnPhone() }.map { it.historyKey() }.distinctBy { it.identity }

/**
 * The places that go when [items] are set to "watched" or "not watched": each one's own key, and the
 * keys of the places in [known] that the phone clears for it, those with one of [videoIds].
 */
internal fun placesToDelete(
    items: Collection<WatchedItem>,
    videoIds: Collection<String>,
    parentMetaId: String,
    known: Collection<WatchProgressEntry>,
): List<HistoryKey> {
    // A series as a whole has no place, only its episodes have one.
    val own = items.filter { !it.staysOnPhone() && (it.isEpisode || !it.type.isEpisodicType()) }
        .map { HistoryKey.progress(buildWatchProgressKey(it.id, it.season, it.episode)) }
    val cleared = known.filter { it.parentMetaId == parentMetaId && it.videoId in videoIds }
    return (own + cleared.flatMap { it.placeKeys() }).distinctBy { it.identity }
}

/**
 * What "remove from Continue Watching" on the card of [contentId] deletes: all places under that id, and those
 * of its [twins] that carry the same IMDb id themselves. The other twins are alike by name only and can be
 * another film.
 */
internal fun placesOfCard(
    contentId: String,
    twins: Collection<String>,
    known: Collection<WatchProgressEntry>,
): List<HistoryKey> {
    val card = known.filter { it.parentMetaId == contentId }
    val imdbIds = card.mapNotNull { it.ownImdbId() }.toSet()
    val copies = known.filter { it.parentMetaId in twins && it.ownImdbId() in imdbIds }
    return (card + copies).flatMap { it.placeKeys() }.distinctBy { it.identity }
}

/** The IMDb id in the entry itself: its title's, or the one its video id starts with. Never one found by a title. */
private fun WatchProgressEntry.ownImdbId(): String? =
    parentMetaId.takeIf(::isImdbId) ?: videoId.substringBefore(':').takeIf(::isImdbId)

/** The keys of this place in the account, by the entry's own id only. None when it stays on the phone. */
internal fun WatchProgressEntry.placeKeys(): List<HistoryKey> {
    if (staysOnPhone()) return emptyList()
    val key = buildWatchProgressKey(parentMetaId, seasonNumber, episodeNumber)
    // An older row of the account may have a key of its own.
    return setOf(key, resolvedProgressKey()).map { HistoryKey.progress(it) }
}

/**
 * What one tap or one playback marked in [phoneProfileId] that wasn't marked before. [playback] is the
 * entry whose end did it, null for a tap.
 */
internal class WatchedNow(
    val phoneProfileId: Int,
    val marked: List<WatchedItem>,
    val playback: WatchProgressEntry? = null,
) {
    /** The mark of the whole series. It stays on the phone when the episode's does. */
    fun seriesMark(series: WatchedItem): WatchedItem {
        val onPhoneOnly = marked.firstOrNull { it.staysOnPhone() } ?: return series
        return series.copy(videoId = onPhoneOnly.videoId)
    }
}

/**
 * Whether a series whose episodes are all watched gets its own mark while the sync is on: only when
 * [now] holds one of its [mainEpisodes], so that this tap or playback completed it. Opening its page
 * ([now] is null) or reading the account never does.
 */
internal fun mayMarkSeries(series: WatchedItem, mainEpisodes: Collection<MetaVideo>, now: WatchedNow?): Boolean =
    series.staysOnPhone() || now != null && mainEpisodes.any { main ->
        now.marked.any { it.season == main.season && it.episode == main.episode }
    }

/**
 * The places saved while the player runs mark an episode before its playback ends. This remembers that
 * it was this playback, until the event at the end asks.
 */
internal class PlaybackMarks {
    @Volatile
    private var waiting: WatchedNow? = null

    /** [isNew]: the episode wasn't marked before this event. [isFinal]: not only a place saved in between. */
    fun marked(
        phoneProfileId: Int,
        item: WatchedItem,
        playback: WatchProgressEntry,
        isNew: Boolean,
        isFinal: Boolean,
    ): WatchedNow {
        val wasNew = waiting?.let { before ->
            before.phoneProfileId == phoneProfileId &&
                before.marked.any { it.historyKey().identity == item.historyKey().identity }
        } == true
        val now = WatchedNow(phoneProfileId, if (isNew || wasNew) listOf(item) else emptyList(), playback)
        waiting = now.takeUnless { isFinal || it.marked.isEmpty() }
        return now
    }
}
