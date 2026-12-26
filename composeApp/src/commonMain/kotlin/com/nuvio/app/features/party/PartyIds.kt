package com.nuvio.app.features.party

import com.nuvio.app.features.profiles.ProfilePinCrypto
import com.nuvio.app.features.servers.ServerItemRef

/** Watch Party is for films and shows: never a live channel, a recording, a clip or a file. */
internal fun isPartyTitle(type: String?, metaType: String, metaId: String): Boolean =
    metaType.trim().lowercase() in PARTY_TYPES &&
        type?.trim()?.lowercase() !in LIVE_TYPES &&
        metaId.isNotBlank() &&
        !isPhoneOnlyId(metaId) &&
        !holdsAddress(metaId)

internal fun PartyMedia.isPartyTitle(): Boolean = isPartyTitle(type, metaType, metaId)

/** What leaves the phone about a title: ids, title, season and episode. No artwork, description, source or address. */
internal fun PartyMedia.forServer(): PartyMedia = PartyMedia(
    type = type,
    metaId = metaId,
    metaType = metaType,
    videoId = videoId?.takeUnless { holdsAddress(it) || ServerItemRef.isServerId(it) || isPhoneOnlyId(it) },
    season = season,
    episode = episode,
    title = title.takeUnless { holdsAddress(it) || VIDEO_FILE.containsMatchIn(it) }.orEmpty(),
)

/** Pictures come from an address another member chose, so they are never loaded; an address is no episode id either. */
internal fun PartyMedia.fromOthers(): PartyMedia = copy(
    videoId = videoId?.takeUnless(::holdsAddress),
    title = title.take(OTHERS_TITLE_LENGTH),
    episodeTitle = episodeTitle?.take(OTHERS_TITLE_LENGTH),
    poster = null,
    background = null,
    logo = null,
)

/**
 * A media server's id without this phone's connection id. The mark in its place differs per phone and
 * connection, so equal item numbers of two servers never meet, and only this phone can tell what it stands for.
 */
internal fun sharedServerId(ownId: String, phoneId: String): String {
    val ref = ServerItemRef.parse(ownId) ?: return ownId
    return ServerItemRef(connectionId = connectionMark(ref.connectionId, phoneId), itemId = ref.itemId).encode()
}

private fun connectionMark(connectionId: String, phoneId: String): String =
    "p" + ProfilePinCrypto.sha256Hex("$phoneId|$connectionId").take(24)

/**
 * The id this phone's title has in a party. In a room with the same title that is the room's id.
 * Otherwise the IMDb id takes the place of an id only this phone or its media server knows. An
 * add-on's own id stays: anime catalogs number their episodes differently than IMDb.
 */
internal fun partyMetaIdFor(ownId: String, imdbId: String?, roomId: String?, phoneId: String): String {
    val sharedId = sharedServerId(ownId, phoneId)
    val imdb = imdbId?.trim()?.lowercase()?.takeIf(IMDB_ID::matches)?.takeIf { hasReplaceableId(ownId) }
    if (roomId != null && (samePartyTitle(sharedId, roomId) || (imdb != null && samePartyTitle(imdb, roomId)))) return roomId
    return imdb ?: sharedId
}

/** Whether an IMDb id would be sent instead of this one, once it is known. */
internal fun hasReplaceableId(ownId: String): Boolean =
    ServerItemRef.isServerId(ownId) || ownId.startsWith("tmdb:", ignoreCase = true)

internal fun partyVideoId(partyId: String, ownId: String, ownVideoId: String?, season: Int?, episode: Int?): String? = when {
    partyId == ownId -> ownVideoId
    !IMDB_ID.matches(partyId) -> null
    season != null && episode != null -> "$partyId:$season:$episode"
    else -> partyId
}

/** The same id to the letter (add-on ids may differ in case only), or the same item of a Jellyfin server, which every app wraps in an id of its own. */
internal fun samePartyTitle(first: String, second: String): Boolean {
    if (first == second) return true
    if (IMDB_ID.matches(first.lowercase())) return first.equals(second, ignoreCase = true)
    val item = jellyfinItemId(first) ?: return false
    return item == jellyfinItemId(second)
}

/** From "srv1:connection:item" (phone, Android TV) or "jellyfin-server-item" (Apple TV). */
internal fun jellyfinItemId(id: String): String? {
    val item = ServerItemRef.parse(id)?.itemId ?: JELLYFIN_TV_ID.matchEntire(id)?.groupValues?.get(1)
    return item?.lowercase()?.takeIf(JELLYFIN_ITEM::matches)
}

/** An id this phone sent as its own again; another device's when there is exactly one Jellyfin server to look on. */
internal fun ownServerId(roomId: String, connectionIds: List<String>, jellyfinConnectionIds: List<String>, phoneId: String): String {
    ServerItemRef.parse(roomId)?.let { ref ->
        val own = connectionIds.firstOrNull { connectionMark(it, phoneId) == ref.connectionId }
        if (own != null) return ServerItemRef(connectionId = own, itemId = ref.itemId).encode()
    }
    val item = jellyfinItemId(roomId) ?: return roomId
    val connection = jellyfinConnectionIds.singleOrNull() ?: return roomId
    return ServerItemRef(connectionId = connection, itemId = item).encode()
}

/** A channel, a provider's title, a recording or a file: the id means nothing elsewhere and may name the playlist. */
private fun isPhoneOnlyId(id: String): Boolean = PHONE_ONLY_IDS.any { id.startsWith(it, ignoreCase = true) }

internal fun holdsAddress(text: String): Boolean = ADDRESS.containsMatchIn(text)

private val PARTY_TYPES = setOf("movie", "series")
private val LIVE_TYPES = setOf("tv", "channel", "channels", "live", "livetv", "event", "events", "sports")
private val PHONE_ONLY_IDS = listOf("livetv", "recording:", "file:", "cloud:")
private val IMDB_ID = Regex("tt\\d+")
private val JELLYFIN_ITEM = Regex("[0-9a-f]{32}")
private val JELLYFIN_TV_ID = Regex("jellyfin-.+-([0-9a-fA-F]{32})")
private val ADDRESS = Regex("://|%3a%2f%2f|\\b\\d{1,3}(\\.\\d{1,3}){3}\\b", RegexOption.IGNORE_CASE)
private val VIDEO_FILE = Regex("\\.(mkv|mp4|m4v|avi|mov|ts|m2ts|webm|wmv|m3u8|mpd|strm|iso)$|\\b(480|576|720|1080|2160)[pi]\\b", RegexOption.IGNORE_CASE)
private const val OTHERS_TITLE_LENGTH = 200
