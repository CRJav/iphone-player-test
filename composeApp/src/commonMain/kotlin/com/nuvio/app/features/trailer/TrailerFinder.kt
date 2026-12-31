package com.nuvio.app.features.trailer

import com.nuvio.app.features.details.MetaTrailer
import com.nuvio.app.features.details.youtubePlaybackUrl
import kotlinx.coroutines.withTimeoutOrNull

/** What a page has to offer for one title. */
internal data class TrailerRequest(
    /** The best one first. */
    val trailers: List<MetaTrailer>,
    /** Whom to search for when none of [trailers] can be played; null: nobody. */
    val title: TrailerTitle? = null,
    /** More of the title is still being loaded, so [title] isn't there yet. */
    val isLoading: Boolean = false,
)

/**
 * Finds what Apple's player can play for a title: HLS of one of its first [MAX_TRAILERS] trailers, else HLS of a trailer
 * found by one search on YouTube, else the separate files of the first trailer that had any. Main thread only.
 */
internal class TrailerFinder(
    private val lookUp: suspend (videoUrl: String) -> TrailerAddress,
    /** Null: no answer. */
    private val search: suspend (query: String) -> List<TrailerVideo>?,
    private val mayUseYouTube: Boolean,
) {
    /** The video the search found for a title, null when it is certain that there is none. Until the app ends. */
    private val searched = linkedMapOf<TrailerTitle, String?>()

    /**
     * [title] is asked for only when it comes to the search, and may wait for it. [mayGoOn] is asked before every request;
     * once it says no, what comes back means nothing.
     */
    suspend fun find(
        trailers: List<MetaTrailer>,
        mayGoOn: () -> Boolean = { true },
        title: suspend () -> TrailerTitle?,
    ): TrailerFound {
        var files: TrailerFound? = null
        val found = withTimeoutOrNull(FIND_LIMIT_MS) {
            var isCertain = true
            for ((i, trailer) in trailers.take(MAX_TRAILERS).withIndex()) {
                val direct = trailer.url?.takeIf { it.isNotBlank() }
                if (direct != null) {
                    if (!avPlayerMayOpen(direct)) continue
                    return@withTimeoutOrNull TrailerFound(TrailerPlaybackSource(videoUrl = direct), note = "direct address")
                }
                if (!mayUseYouTube) continue
                if (!mayGoOn()) return@withTimeoutOrNull null
                val address = lookUp(trailer.youtubePlaybackUrl())
                address.playlistAs("trailer ${i + 1}")?.let { return@withTimeoutOrNull it }
                if (!address.lookup.isCertain) isCertain = false
                if (files == null && address.lookup.files != null) {
                    files = TrailerFound(address.lookup.files, "separate files", address.lookup.client, address.ahead)
                }
            }
            val wanted = if (mayUseYouTube) title() else null
            wanted?.let { searchFor(it, known = trailers.map { trailer -> trailer.youtubePlaybackUrl() }, mayGoOn) }
                ?.let { return@withTimeoutOrNull it }
            TrailerFound(null, note = if (isCertain) "nothing to play" else "no answer")
        }
        return found?.takeIf { it.source != null } ?: files ?: found ?: TrailerFound(null, note = "no answer")
    }

    private suspend fun searchFor(title: TrailerTitle, known: List<String>, mayGoOn: () -> Boolean): TrailerFound? {
        if (!mayGoOn()) return null
        if (title in searched) return searched[title]?.let { lookUp(it).playlistAs(BY_SEARCH) }
        val videos = search(trailerQuery(title)) ?: return null
        val videoUrls = chooseTrailerVideos(videos, title).map { "https://www.youtube.com/watch?v=${it.id}" }.filter { it !in known }
        var isCertain = true
        for (videoUrl in videoUrls.take(MAX_TRAILERS)) {
            if (!mayGoOn()) return null
            val address = lookUp(videoUrl)
            val found = address.playlistAs(BY_SEARCH)
            if (found != null) {
                remember(title, videoUrl)
                return found
            }
            if (!address.lookup.isCertain) isCertain = false
        }
        if (isCertain) remember(title, null)
        return null
    }

    private fun TrailerAddress.playlistAs(note: String): TrailerFound? =
        lookup.playlist?.let { TrailerFound(it, note, lookup.client, ahead) }

    private fun remember(title: TrailerTitle, videoUrl: String?) {
        searched[title] = videoUrl
        if (searched.size > MAX_SEARCHED) searched.remove(searched.keys.first())
    }

    internal companion object {
        /** For everything together; after that only files that were found already are left. */
        const val FIND_LIMIT_MS = 15_000L
        const val MAX_SEARCHED = 200
        private const val BY_SEARCH = "found by search"
    }
}
