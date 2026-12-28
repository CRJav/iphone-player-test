package com.nuvio.app.features.accounthistory

import com.nuvio.app.features.cloud.CloudLibraryContentType
import com.nuvio.app.features.home.PosterShape
import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.livetv.ondemand.OnDemandPlayback
import com.nuvio.app.features.livetv.player.LiveTvPlayback
import com.nuvio.app.features.servers.ServerItemRef
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watched.normalizeWatchedMarkedAtEpochMs
import com.nuvio.app.features.watchprogress.LiveTvWatchProgressType
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.buildWatchProgressKey
import com.nuvio.app.features.watchprogress.isLiveTvEntry
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/*
 * What of the phone's history may go to the account, and how it is written there. The TV app is the
 * model (core/sync and data/remote/supabase there): the same fields under the same keys, or one film
 * shows twice.
 */

private const val ON_DEMAND = OnDemandPlayback.PROVIDER_ID + ":"

private fun isImdbId(id: String): Boolean = id.startsWith("tt")

/** Ids that mean something on this phone only, and ids that mean nothing at all. */
private fun isPhoneOnlyId(id: String): Boolean =
    id.isBlank() || id.any { it.isWhitespace() || it.isISOControl() } ||
        ServerItemRef.isServerId(id) || id.startsWith(ON_DEMAND)

private fun isPhoneOnlyType(type: String): Boolean =
    type.isBlank() || type == LiveTvWatchProgressType || type.equals(CloudLibraryContentType, ignoreCase = true)

/** Live TV, media servers, cloud files and On Demand without an IMDb id: never sent and never set aside. */
internal fun WatchProgressEntry.staysOnPhone(): Boolean {
    if (isLiveTvEntry() || providerAddonId == LiveTvPlayback.PROVIDER_ID) return true
    if (isPhoneOnlyType(contentType) || isPhoneOnlyType(parentMetaType)) return true
    if (isPhoneOnlyId(parentMetaId) || ServerItemRef.isServerId(videoId)) return true
    val onDemand = providerAddonId == OnDemandPlayback.PROVIDER_ID || videoId.startsWith(ON_DEMAND)
    return onDemand && !isImdbId(parentMetaId)
}

internal fun WatchedItem.staysOnPhone(): Boolean {
    if (isPhoneOnlyType(type) || isPhoneOnlyId(id) || ServerItemRef.isServerId(videoId)) return true
    return videoId?.startsWith(ON_DEMAND) == true && !isImdbId(id)
}

internal fun LibraryItem.staysOnPhone(): Boolean = isPhoneOnlyType(type) || isPhoneOnlyId(id)

internal fun HistoryKey.staysOnPhone(): Boolean =
    isPhoneOnlyId(id) || (kind == HistoryKind.LIBRARY && isPhoneOnlyType(type))

/**
 * As the TV app does when it saves: an entry under a tmdb: id takes the IMDb id that an entry in
 * [known] already has for the same title, season and episode.
 */
internal fun WatchProgressEntry.withKnownImdbId(known: Collection<WatchProgressEntry>): WatchProgressEntry {
    if (!parentMetaId.startsWith("tmdb:", ignoreCase = true)) return this
    val name = title.trim().lowercase()
    if (name.isEmpty()) return this
    val match = known.firstOrNull { other ->
        isImdbId(other.parentMetaId) && other.seasonNumber == seasonNumber && other.episodeNumber == episodeNumber &&
            other.isSeriesLike() == isSeriesLike() && other.title.trim().lowercase() == name
    } ?: return this
    return copy(parentMetaId = match.parentMetaId)
}

private fun WatchProgressEntry.isSeriesLike(): Boolean =
    contentType.equals("series", ignoreCase = true) || contentType.equals("tv", ignoreCase = true)

/** One new or changed entry, in the account's own form. Made only by the three functions below. */
internal class HistoryPush private constructor(val key: HistoryKey, val value: JsonObject, val timeMs: Long) {
    companion object {
        /** Null: this entry never goes to the account. */
        fun progress(entry: WatchProgressEntry, known: Collection<WatchProgressEntry>): HistoryPush? {
            val sent = entry.withKnownImdbId(known)
            if (sent.staysOnPhone()) return null
            // The TV app's mark for "watched without playing"; it isn't a place to go on from.
            if (sent.lastPositionMs <= 1L && sent.durationMs == 1L) return null
            // Always the plain key, also where the phone kept another one from an older row.
            val key = buildWatchProgressKey(sent.parentMetaId, sent.seasonNumber, sent.episodeNumber)
            val value = buildJsonObject {
                put("content_id", sent.parentMetaId)
                put("content_type", sent.contentType)
                put("video_id", sent.accountVideoId())
                sent.seasonNumber?.let { put("season", it) }
                sent.episodeNumber?.let { put("episode", it) }
                put("position", sent.lastPositionMs)
                put("duration", sent.durationMs)
                put("last_watched", sent.lastUpdatedEpochMs)
                put("progress_key", key)
            }
            return HistoryPush(HistoryKey.progress(key), value, sent.lastUpdatedEpochMs)
        }

        /**
         * [playback] is the entry whose end made this mark, or null for a mark by hand. It must be given:
         * the mark itself no longer shows that it came from On Demand or Live TV.
         */
        fun watched(
            item: WatchedItem,
            playback: WatchProgressEntry?,
            known: Collection<WatchProgressEntry>,
        ): HistoryPush? {
            val played = playback?.withKnownImdbId(known)
            if (played?.staysOnPhone() == true) return null
            val sent = if (played == null) item else item.copy(id = played.parentMetaId)
            if (sent.staysOnPhone()) return null
            val time = normalizeWatchedMarkedAtEpochMs(sent.markedAtEpochMs)
            val value = buildJsonObject {
                put("content_id", sent.id)
                put("content_type", sent.type)
                put("title", sent.name)
                put("season", sent.season)
                put("episode", sent.episode)
                put("watched_at", time)
            }
            return HistoryPush(HistoryKey.watched(sent.id, sent.season, sent.episode), value, time)
        }

        fun library(item: LibraryItem): HistoryPush? {
            if (item.staysOnPhone()) return null
            val value = buildJsonObject {
                put("content_id", item.id)
                put("content_type", item.type)
                put("name", item.name)
                // A poster service's address can hold the viewer's key; the title's own picture goes up.
                put("poster", item.rawPosterUrl?.takeIf { it.isNotBlank() } ?: item.poster)
                put("poster_shape", item.posterShape.accountName())
                put("background", item.banner)
                put("description", item.description)
                put("release_info", item.releaseInfo)
                put("imdb_rating", item.imdbRating?.toFloatOrNull()?.takeIf { it.isFinite() })
                put("genres", JsonArray(item.genres.map { JsonPrimitive(it) }))
                put("addon_base_url", item.addonBaseUrl)
                put("added_at", item.savedAtEpochMs)
            }
            return HistoryPush(HistoryKey.library(item.id, item.type), value, item.savedAtEpochMs)
        }
    }
}

/** A provider's own video id means nothing on the TV; it gets the one the title has there. */
private fun WatchProgressEntry.accountVideoId(): String = when {
    videoId.isNotBlank() && !videoId.startsWith(ON_DEMAND) -> videoId
    seasonNumber != null && episodeNumber != null -> "$parentMetaId:$seasonNumber:$episodeNumber"
    else -> parentMetaId
}

private fun PosterShape.accountName(): String = when (this) {
    PosterShape.Poster -> "POSTER"
    PosterShape.Square -> "SQUARE"
    PosterShape.Landscape -> "LANDSCAPE"
}

/**
 * The viewer's own tap on "remove" or "not watched", for exactly these keys. Nothing else can delete in
 * the account: no clean-up, no sign-out, no difference between two lists.
 */
internal class DeletePermit private constructor(val keys: List<HistoryKey>, val tappedAtMs: Long) {
    companion object {
        const val ASK_ABOVE = 50

        /**
         * All keys of one tap together, of every kind. Null: more than [ASK_ABOVE], so ask the viewer
         * first and call again with [confirmed].
         */
        fun forTap(keys: Collection<HistoryKey>, tappedAtMs: Long, confirmed: Boolean): DeletePermit? {
            val own = keys.filterNot { it.staysOnPhone() }.distinctBy { it.identity }
            return if (own.size > ASK_ABOVE && !confirmed) null else DeletePermit(own, tappedAtMs)
        }
    }
}

/**
 * The progress keys to remove for a tap on one title, or on one episode of it: the plain key, and the
 * keys of the account's [rows] for exactly that title or episode.
 */
internal fun progressKeysToDelete(
    contentId: String,
    season: Int?,
    episode: Int?,
    rows: Collection<HistoryRow>,
): List<HistoryKey> {
    // With a season alone the plain key would be the whole title's.
    require((season == null) == (episode == null)) { "A whole title or one episode" }
    val own = rows.filter { row ->
        row.key.kind == HistoryKind.PROGRESS && row.contentId == contentId &&
            (season == null || (row.season == season && row.episode == episode))
    }
    return (listOf(HistoryKey.progress(buildWatchProgressKey(contentId, season, episode))) + own.map { it.key })
        .distinctBy { it.identity }
}
