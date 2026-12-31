package com.nuvio.app.features.details

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import com.nuvio.app.features.details.components.DetailSmallButton
import com.nuvio.app.features.trailer.AutoTrailer

/**
 * Another opening for the title page: it takes the place of the picture, the Play button and the overview. Everything
 * further down stays the page's own. Only the phone layout uses it; an iPad shows its usual page.
 *
 * What the page does with one:
 * - [content] is the first thing in the page's list and scrolls with it. It is as wide as the screen, starts at the very
 *   top (behind the status bar) and has no padding.
 * - Right below come the small buttons that are not in [drawnButtons], Request / In Jellyfin, and the ratings. The other
 *   sections follow as the user has ordered them.
 * - The page draws no back button, not while loading or after a failure either. The caller puts its way out on top. The
 *   header that slides in on scrolling keeps its right 40 dp (16 dp from the edge) free on native navigation.
 * - The background is `MaterialTheme.colorScheme.background`, whatever background the user chose for the usual page. For
 *   another color, put a MaterialTheme around the page.
 *
 * With [pinnedTabs] the page offers tabs for its sections, [DetailTopState.tabs].
 *
 * The page finds and starts the trailer; [content] only shows it, see [DetailTopState.trailer].
 */
internal class DetailTop(
    /** True from the moment the page begins to close: the trailer ends at once, before anything fades. */
    val isLeaving: Boolean = false,
    /**
     * False while the caller still moves the page: no trailer starts, and one that runs ends for good. A trailer that
     * hasn't had its turn waits until it is true.
     */
    val mayPlayTrailer: Boolean = true,
    /** The small buttons [content] draws itself, so that they don't come twice. Play is always its own. */
    val drawnButtons: Set<DetailSmallButton> = emptySet(),
    /**
     * The row of section tabs once more, for the time the one in [content] has gone under the page's header: it stands
     * directly under that header and needs its own ground. Null: no tabs.
     */
    val pinnedTabs: (@Composable (DetailTopState) -> Unit)? = null,
    /**
     * True while the menu of a held episode lies over the page, so that the caller can take away what it has put on top.
     * False again when the menu has closed or the page has gone.
     */
    val onMenuOpenChange: (Boolean) -> Unit = {},
    /** Fills the page until the title has loaded. After a failure the page shows its message and Retry instead. */
    val loading: @Composable () -> Unit,
    val content: @Composable (DetailTopState) -> Unit,
)

/** Belongs into the menu: it is open for as long as this is there. */
@Composable
internal fun DetailTop.ReportOpenMenu() {
    val latestOnChange by rememberUpdatedState(onMenuOpenChange)
    DisposableEffect(Unit) {
        latestOnChange(true)
        onDispose { latestOnChange(false) }
    }
}

/** What a [DetailTop] shows and what its buttons do. */
internal class DetailTopState(
    val meta: MetaDetails,

    /** False when the user has turned the buttons off: no Play and no [DetailTop.drawnButtons] then. */
    val showActions: Boolean,
    /** False when the user has turned the overview off: no description, year, runtime or genres then. */
    val showOverview: Boolean,

    /** Play, Resume, the next episode, Watch again, or that it can't be played. */
    val playLabel: String,
    val playEnabled: Boolean,
    /** 0 to 1 when Play resumes something, else null. */
    val playProgress: Float?,
    val onPlayClick: () -> Unit,
    /** Choosing the source by hand; null when there is nothing to choose. */
    val onPlayLongClick: (() -> Unit)?,
    /** Null when Play starts at the beginning anyway. */
    val onStartOverClick: (() -> Unit)?,

    val isSaved: Boolean,
    val onSaveClick: () -> Unit,
    /** Choosing the lists. */
    val onSaveLongClick: () -> Unit,

    /**
     * Null while leaving. While its `source` is there, put a `HeroTrailerPlayerSurface` with it below the picture, with
     * `playWhenReady = true`, `onReady = trailer::ready`, `onEnded = trailer::stop` and `onError = trailer::failed`. Fade the
     * picture out once `showing`. On iOS the video lies behind the canvas and shows through a hole: no layer around the
     * surface may have an alpha of its own, so the picture has 1 minus the trailer's alpha.
     */
    val trailer: AutoTrailer?,
    /**
     * The episode Play leads to, as the title's own data has it. Null for a film, when it isn't among the episodes, and
     * when the user wants the pictures of unwatched episodes blurred.
     */
    val nextEpisode: MetaVideo?,
    /** How far the list is pulled down at its top, in px, for `heroStretchHeight` and `heroStretchZoom`. */
    val stretchPx: () -> Float,
    /**
     * Must be told the picture's height in px, without the stretch: when that much has scrolled away the trailer ends and
     * the header slides in.
     */
    val onPictureHeight: (Int) -> Unit,
    /** Null without [DetailTop.pinnedTabs]. Its list is empty when the title has none of the sections. */
    val tabs: DetailTabs?,
)
