package com.nuvio.app.features.seerr

import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.player.PlayerLaunch
import com.nuvio.app.features.player.SubtitleRequestExtras
import com.nuvio.app.features.player.resolveContentLanguage
import com.nuvio.app.features.player.sanitizePlaybackHeaders
import com.nuvio.app.features.player.sanitizePlaybackResponseHeaders
import com.nuvio.app.features.servers.ServerException
import com.nuvio.app.features.servers.ServerFailure
import com.nuvio.app.features.servers.ServerItemRef
import com.nuvio.app.features.servers.ServerMatcher
import com.nuvio.app.features.servers.ServerPlayback
import com.nuvio.app.features.servers.ServerRepository
import com.nuvio.app.features.servers.ServerStreams
import com.nuvio.app.features.servers.message
import com.nuvio.app.features.servers.serverFailure
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.seerr_jellyfin_none
import nuvio.composeapp.generated.resources.seerr_jellyfin_not_found
import nuvio.composeapp.generated.resources.seerr_jellyfin_unreachable
import nuvio.composeapp.generated.resources.servers_playback_failed
import org.jetbrains.compose.resources.StringResource

internal sealed interface SeerrJellyfinResult {
    class Film(val launch: PlayerLaunch) : SeerrJellyfinResult
    class Series(val ref: ServerItemRef) : SeerrJellyfinResult
    class Problem(val line: StringResource) : SeerrJellyfinResult
}

/** Finds the title on the profile's own Jellyfin media servers. Only a press on the page calls this. */
internal object SeerrJellyfin {
    private const val PROVIDER_ID = "jellyfin"

    /** Whether [pageId] is an item of a Jellyfin media server. Asks no server. */
    fun isOnJellyfin(pageId: String): Boolean =
        ServerItemRef.parse(pageId)?.let { ServerRepository.connection(it.connectionId)?.providerId } == PROVIDER_ID

    suspend fun open(meta: MetaDetails, key: SeerrKey): SeerrJellyfinResult {
        val connections = ServerRepository.enabledConnections().filter { it.providerId == PROVIDER_ID }
        if (connections.isEmpty()) return SeerrJellyfinResult.Problem(Res.string.seerr_jellyfin_none)
        val type = if (key.isSeries) "series" else "movie"
        // The season and episode only make the request valid for a series: the series itself is looked for.
        val request = (
            ServerMatcher.shared.request(type, meta.id, season = 1, episode = 1)
                ?: ServerMatcher.shared.request(type, "tmdb:${key.tmdbId}", season = 1, episode = 1)
            )?.let { it.copy(ids = it.ids.copy(tmdb = it.ids.tmdb ?: key.tmdbId.toLong())) }
            ?: return SeerrJellyfinResult.Problem(Res.string.seerr_jellyfin_not_found)
        var failure = ServerFailure.NOT_FOUND
        for (connection in connections.filter { ServerMatcher.shared.supports(it, request.kind) }) {
            try {
                // A kept "not there" can be older than the download, so that one is asked again.
                val ref = ServerMatcher.shared.matchTitle(connection, request, forceRefresh = false).firstOrNull()
                    ?: ServerMatcher.shared.matchTitle(connection, request, forceRefresh = true).firstOrNull()
                    ?: continue
                return if (key.isSeries) SeerrJellyfinResult.Series(ref) else SeerrJellyfinResult.Film(film(meta, ref, key))
            } catch (error: Exception) {
                // The server list can change under a lookup, which ends it too: only the press's own end goes on.
                if (error is CancellationException) currentCoroutineContext().ensureActive()
                failure = error.serverFailure()
            }
        }
        return SeerrJellyfinResult.Problem(failure.line())
    }

    /** The first version the server names, from where it was left. */
    private suspend fun film(meta: MetaDetails, ref: ServerItemRef, key: SeerrKey): PlayerLaunch {
        val candidate = ServerStreams.candidates(ref).firstOrNull() ?: throw ServerException(ServerFailure.NOT_FOUND)
        val stream = ServerPlayback.prepare(candidate)
        val sourceUrl = stream.playableDirectUrl ?: throw ServerException(ServerFailure.FAILED)
        val saved = WatchProgressRepository.progressForVideo(videoId = meta.id, parentMetaId = meta.id)
        val position = ServerPlayback.newerResumePositionMs(sourceUrl, saved?.lastUpdatedEpochMs)
            ?: saved?.takeUnless { it.isCompleted }?.lastPositionMs
        // The page's own ids, so the progress counts for this page and no server id reaches the account.
        return PlayerLaunch(
            profileId = key.profileId,
            title = meta.name,
            sourceUrl = sourceUrl,
            sourceHeaders = sanitizePlaybackHeaders(stream.behaviorHints.proxyHeaders?.request),
            sourceResponseHeaders = sanitizePlaybackResponseHeaders(stream.behaviorHints.proxyHeaders?.response),
            externalSubtitles = stream.externalSubtitles,
            streamType = stream.streamType,
            logo = meta.logo,
            poster = meta.poster,
            background = meta.background,
            streamTitle = stream.streamLabel,
            streamSubtitle = stream.streamSubtitle,
            pauseDescription = meta.description,
            providerName = stream.addonName,
            providerAddonId = stream.addonId,
            contentType = meta.type,
            videoId = meta.id,
            parentMetaId = meta.id,
            parentMetaType = meta.type,
            initialPositionMs = position ?: 0L,
            subtitleExtras = SubtitleRequestExtras.from(stream.behaviorHints, sourceUrl),
            contentLanguage = resolveContentLanguage(language = meta.language, country = meta.country),
            sourceFilename = stream.behaviorHints.filename,
            stream = stream,
        )
    }

    private fun ServerFailure.line(): StringResource = when (this) {
        ServerFailure.NOT_FOUND -> Res.string.seerr_jellyfin_not_found
        ServerFailure.UNREACHABLE -> Res.string.seerr_jellyfin_unreachable
        ServerFailure.FAILED -> Res.string.servers_playback_failed
        else -> message()
    }
}
