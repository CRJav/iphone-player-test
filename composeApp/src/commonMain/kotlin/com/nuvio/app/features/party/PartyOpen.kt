package com.nuvio.app.features.party

import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.party.net.PartyStore
import com.nuvio.app.features.servers.ServerRepository
import kotlinx.coroutines.withTimeoutOrNull

/** The room's title as this phone opens it: its own media server's id, and its own pictures. */
internal suspend fun ownPartyMedia(media: PartyMedia): PartyMedia {
    val connections = ServerRepository.enabledConnections()
    val ownId = ownServerId(
        roomId = media.metaId,
        connectionIds = connections.map { it.id },
        jellyfinConnectionIds = connections.filter { it.providerId == "jellyfin" }.map { it.id },
        phoneId = PartyStore.deviceId(),
    )
    val meta = withTimeoutOrNull(OWN_META_WAIT_MS) { MetaDetailsRepository.fetch(media.metaType, ownId) }
    val video = meta?.videos?.firstOrNull { media.season != null && it.season == media.season && it.episode == media.episode }
    return media.copy(
        metaId = ownId,
        videoId = if (ownId == media.metaId) media.videoId ?: video?.id else video?.id,
        title = media.title.ifBlank { meta?.name.orEmpty() },
        poster = meta?.poster,
        background = meta?.background,
        logo = meta?.logo,
    )
}

private const val OWN_META_WAIT_MS = 5_000L
