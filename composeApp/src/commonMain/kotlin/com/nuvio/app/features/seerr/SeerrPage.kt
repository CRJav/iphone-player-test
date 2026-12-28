package com.nuvio.app.features.seerr

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import com.nuvio.app.core.ui.LocalScreenActive
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.player.PlayerLaunch
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.tmdb.TmdbService
import com.nuvio.app.features.tmdb.TmdbSettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource

/** The request area of the open page; null where there is none. The page holds it, since its buttons can scroll away. */
internal val LocalSeerrPage = staticCompositionLocalOf<SeerrPage?> { null }

/** One opened page of a film or series. A press belongs to the page: leaving it ends what isn't sent yet. */
@Stable
internal class SeerrPage(
    val isSeries: Boolean,
    /** The page of a series that was itself opened from Jellyfin. */
    val isJellyfinSeries: Boolean,
    private val scope: CoroutineScope,
    private val lookInJellyfin: suspend (SeerrKey) -> StringResource?,
) {
    /** Null until the title's TMDB id is known. */
    var key by mutableStateOf<SeerrKey?>(null)
    var wasSignedIn by mutableStateOf(false)

    /** From the press until the player or the series is in front. */
    var opening by mutableStateOf(false)
        private set
    var jellyfinLine by mutableStateOf<StringResource?>(null)
        private set
    private var requestJob: Job? = null
    private var openJob: Job? = null

    fun request(rest: Boolean) {
        val key = key ?: return
        if (requestJob?.isActive == true) return
        requestJob = scope.launch { SeerrRepository.titles.request(key, rest) }
    }

    /** Only asks. */
    fun tryAgain() {
        key?.let(SeerrRepository.titles::refresh)
    }

    fun openInJellyfin() {
        val key = key ?: return
        if (opening) return
        opening = true
        jellyfinLine = null
        openJob = scope.launch {
            try {
                jellyfinLine = lookInJellyfin(key)
                // The page still takes presses while the next one slides in: a second one must not open it twice.
                if (jellyfinLine == null) delay(OPENED_SETTLE_MS)
            } finally {
                opening = false
            }
        }
    }

    fun leave() {
        requestJob?.cancel()
        openJob?.cancel()
    }

    private companion object {
        const val OPENED_SETTLE_MS = 2_000L
    }
}

/**
 * The request area for the title page [type]/[id], or null for what Seerr doesn't know. Asks Seerr once per opened page
 * and sign-in (not at all while an answer from the last 10 minutes is kept), and again only while the title downloads.
 */
@Composable
internal fun rememberSeerrPage(
    type: String,
    id: String,
    onOpenMeta: (MetaPreview) -> Unit,
    onPlay: (PlayerLaunch) -> Unit,
): SeerrPage? {
    val mediaType = TmdbService.normalizeMediaType(type)
    if (mediaType != "movie" && mediaType != "tv") return null
    val scope = rememberCoroutineScope()
    val currentOnOpenMeta by rememberUpdatedState(onOpenMeta)
    val currentOnPlay by rememberUpdatedState(onPlay)
    val profileId = ProfileRepository.activeProfileId
    val page = remember(type, id, profileId) {
        SeerrPage(
            isSeries = mediaType == "tv",
            isJellyfinSeries = mediaType == "tv" && SeerrJellyfin.isOnJellyfin(id),
            scope = scope,
        ) { key ->
            val meta = MetaDetailsRepository.peek(type, id) ?: return@SeerrPage null
            when (val result = SeerrJellyfin.open(meta, key)) {
                is SeerrJellyfinResult.Problem -> return@SeerrPage result.line
                is SeerrJellyfinResult.Film -> currentOnPlay(result.launch)
                is SeerrJellyfinResult.Series ->
                    currentOnOpenMeta(MetaPreview(id = result.ref.encode(), type = "series", name = meta.name))
            }
            null
        }
    }
    val login by remember(profileId) {
        SeerrRepository.ensureLoaded()
        SeerrRepository.login
    }.collectAsStateWithLifecycle()
    val session = login?.takeIf { it.cookie != null }
    // On the iPhone a page stays there under the one opened from it: only its lifecycle tells.
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val active = LocalScreenActive.current && lifecycleState.isAtLeast(Lifecycle.State.STARTED)

    LaunchedEffect(page, active) {
        if (!active) page.leave()
    }

    LaunchedEffect(page, session) {
        if (session == null) return@LaunchedEffect
        page.wasSignedIn = true
        page.key?.let {
            SeerrRepository.titles.open(it)
            return@LaunchedEffect
        }
        MetaDetailsRepository.uiState
            .map { MetaDetailsRepository.peek(type, id)?.let { meta -> meta.id to meta.imdbId } }
            .filterNotNull()
            .distinctUntilChanged()
            .collectLatest { (metaId, imdbId) ->
                if (page.key != null) return@collectLatest
                val tmdbId = findTmdbId(mediaType, listOf(metaId, id), imdbId) ?: return@collectLatest
                val key = SeerrKey(profileId, tmdbId, page.isSeries)
                page.key = key
                SeerrRepository.titles.open(key)
            }
    }

    val key = page.key
    LaunchedEffect(page, key, active) {
        if (key == null || !active) return@LaunchedEffect
        SeerrRepository.titles.states
            .map { states -> states[key]?.title?.let { seerrMayPoll(it, key.isSeries) } == true }
            .distinctUntilChanged()
            .collectLatest { downloading ->
                var failures = 0
                while (downloading) {
                    delay(seerrPollDelayMs(failures))
                    failures = if (SeerrRepository.titles.poll(key)) 0 else failures + 1
                }
            }
    }
    return page
}

/** The id in the page's own ids first; otherwise TMDB is asked for the IMDb id, as for the page's other sections. */
private suspend fun findTmdbId(mediaType: String, pageIds: List<String>, imdbId: String?): Int? {
    pageIds.firstNotNullOfOrNull(::seerrTmdbId)?.let { return it }
    val imdb = (pageIds + imdbId).firstNotNullOfOrNull(::seerrImdbId) ?: return null
    // Checked first: ensureTmdbId sends its request even with an empty key.
    if (TmdbSettingsRepository.effectiveApiKey().isBlank()) return null
    return TmdbService.ensureTmdbId(imdb, mediaType)?.toIntOrNull()
}
