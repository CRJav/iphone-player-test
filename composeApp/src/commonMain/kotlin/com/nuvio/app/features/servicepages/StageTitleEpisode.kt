package com.nuvio.app.features.servicepages

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.details.formatRuntimeFromMinutes
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.streams_episode_badge
import org.jetbrains.compose.resources.stringResource

/** What comes some time after a title page has opened. It is only ever one of the two. */
internal enum class TitlePictureChange {
    /** The title is still loading. */
    UNKNOWN,

    /** The picture goes over to that of the next episode, and no trailer plays. */
    TO_EPISODE,
    TRAILER,
}

/**
 * [now] is what was decided before. A trailer stays the choice, and so does the episode unless its picture
 * [hasFailed], which counts only while it hasn't been shown.
 */
internal fun titlePictureChange(
    now: TitlePictureChange,
    isShow: Boolean,
    hasEpisode: Boolean,
    hasFailed: Boolean,
    isLoading: Boolean,
): TitlePictureChange = when {
    !isShow || hasFailed || now == TitlePictureChange.TRAILER -> TitlePictureChange.TRAILER
    hasEpisode || now == TitlePictureChange.TO_EPISODE -> TitlePictureChange.TO_EPISODE
    isLoading -> TitlePictureChange.UNKNOWN
    else -> TitlePictureChange.TRAILER
}

/** The next episode of the title that is open, for a service whose title page shows it. */
@Stable
internal class StageTitleEpisode(val isShow: Boolean) {
    var change by mutableStateOf(if (isShow) TitlePictureChange.UNKNOWN else TitlePictureChange.TRAILER)
        private set

    /** The text has been there long enough. */
    var isDue by mutableStateOf(false)

    private var wasShown = false

    fun update(hasEpisode: Boolean, isLoading: Boolean) = decide(hasEpisode, hasFailed = false, isLoading = isLoading)

    fun shown() {
        wasShown = true
    }

    fun failed() = decide(hasEpisode = false, hasFailed = !wasShown, isLoading = true)

    private fun decide(hasEpisode: Boolean, hasFailed: Boolean, isLoading: Boolean) {
        change = titlePictureChange(change, isShow, hasEpisode, hasFailed, isLoading)
    }
}

/** An episode with a picture and a name, the only kind a title page shows. */
internal data class ShownEpisode(val picture: String, val line: String)

/** Null when the picture or the name of [episode] isn't known. */
@Composable
internal fun shownEpisode(episode: MetaVideo?): ShownEpisode? {
    if (episode == null) return null
    val picture = episode.thumbnail
    val name = episode.title.trim()
    if (picture.isNullOrBlank() || name.isEmpty()) return null
    val season = episode.season
    val number = episode.episode
    val code = if (season != null && number != null) {
        stringResource(Res.string.streams_episode_badge, season, number)
    } else {
        null
    }
    val length = remember(episode.runtime) { episode.runtime?.let(::formatRuntimeFromMinutes) }
    return ShownEpisode(picture, episodeLine(code, name, length))
}

/** "S1 E1 · name (length)", without what isn't known. */
internal fun episodeLine(code: String?, name: String, length: String?): String {
    val named = if (length.isNullOrBlank()) name else "$name ($length)"
    return if (code.isNullOrBlank()) named else "$code · $named"
}
