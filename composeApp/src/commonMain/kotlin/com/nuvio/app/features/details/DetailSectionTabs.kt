package com.nuvio.app.features.details

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import com.nuvio.app.core.ui.prefersReducedMotion
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** One item of the page's list: a section, or several that share it as inner tabs. */
internal data class DetailSectionGroup(val key: String, val sections: List<MetaScreenSectionItem>)

/** Where a section with a tab begins in the page's list. */
internal data class DetailTabStart(val key: MetaScreenSectionKey, val index: Int, val group: DetailSectionGroup)

/**
 * The tabs a [DetailTop] shows: links to those of the page's sections that are there, in the page's order. The row in
 * the page tells its place with [onPlaced]; the pinned copy must be equally high.
 */
@Stable
internal class DetailTabs(
    val keys: List<MetaScreenSectionKey>,
    /** The section in view, see [currentDetailTab]. */
    val current: State<MetaScreenSectionKey?>,
    /** Scrolls to the section, so that it begins right under the pinned row. */
    val onClick: (MetaScreenSectionKey) -> Unit,
    val onPlaced: (LayoutCoordinates) -> Unit,
    /** The page's own: whether the row has gone under its header. */
    val arePinned: State<Boolean>,
    val onTopPlaced: (LayoutCoordinates) -> Unit,
    val choiceIn: (groupKey: String) -> DetailTabChoice,
)

/** The inner tab of a group, when it is kept outside of the group. */
@Stable
internal class DetailTabChoice(val chosen: () -> String?, val choose: (String) -> Unit)

/**
 * The row in the page: its place in the list's first item, null while unknown, and its height. Saved, because the row
 * isn't composed when the page comes back scrolled down.
 */
@Stable
private class DetailTabsPlace(offset: Int? = null, height: Int = 0) {
    var top: LayoutCoordinates? = null
    var offset by mutableStateOf(offset)
        private set
    var height by mutableIntStateOf(height)
        private set

    fun onPlaced(row: LayoutCoordinates) {
        val top = top?.takeIf { it.isAttached } ?: return
        offset = top.localPositionOf(row, Offset.Zero).y.roundToInt()
        height = row.size.height
    }

    companion object {
        val Saver: Saver<DetailTabsPlace, Any> = listSaver<DetailTabsPlace, Int>(
            save = { place -> place.offset?.let { listOf(it, place.height) }.orEmpty() },
            restore = { saved -> DetailTabsPlace(saved.getOrNull(0), saved.getOrNull(1) ?: 0) },
        )
    }
}

/**
 * [episodeListItems] is how many items the episodes take when they are single items of the list, else null.
 * [startsWithEpisodes]: a group with episodes shows them first. [headerPx] is the height of the header that slides in.
 * [onLeave] is called before the page scrolls to a section.
 */
@Composable
internal fun rememberDetailTabs(
    listState: LazyListState,
    titleId: String,
    groups: List<DetailSectionGroup>,
    episodeListItems: Int?,
    startsWithEpisodes: Boolean,
    headerPx: Int,
    onLeave: () -> Unit,
): DetailTabs {
    val scope = rememberCoroutineScope()
    val latestOnLeave by rememberUpdatedState(onLeave)
    val chosen = rememberSaveable(titleId, saver = ChosenTabsSaver) { mutableStateMapOf<String, String>() }
    val place = rememberSaveable(titleId, saver = DetailTabsPlace.Saver) { DetailTabsPlace() }
    return remember(listState, groups, episodeListItems, startsWithEpisodes, headerPx, chosen, place, scope) {
        val starts = detailTabStarts(groups, episodeListItems)
        DetailTabs(
            keys = starts.map { it.key },
            current = derivedStateOf {
                val layout = listState.layoutInfo
                currentDetailTab(
                    starts = starts.filter {
                        it.key == shownDetailSection(it.group, chosen[it.group.key], startsWithEpisodes)
                    },
                    offsets = layout.visibleItemsInfo.associate { it.index to it.offset },
                    line = headerPx + place.height,
                    viewportEnd = layout.viewportEndOffset,
                    // A page that can't be scrolled at all stands at its beginning.
                    isAtEnd = !listState.canScrollForward && listState.canScrollBackward,
                )
            },
            onClick = { key ->
                starts.firstOrNull { it.key == key }?.let { start ->
                    if (start.group.sections.size > 1) chosen[start.group.key] = key.name
                    latestOnLeave()
                    scope.launch {
                        val offset = -(headerPx + place.height)
                        if (prefersReducedMotion()) {
                            listState.scrollToItem(start.index, offset)
                        } else {
                            listState.animateScrollToItem(start.index, offset)
                        }
                    }
                }
            },
            onPlaced = place::onPlaced,
            arePinned = derivedStateOf {
                val offset = place.offset
                offset != null &&
                    (listState.firstVisibleItemIndex > 0 || offset - listState.firstVisibleItemScrollOffset <= headerPx)
            },
            onTopPlaced = { place.top = it },
            choiceIn = { groupKey -> DetailTabChoice({ chosen[groupKey] }, { chosen[groupKey] = it }) },
        )
    }
}

private val ChosenTabsSaver: Saver<SnapshotStateMap<String, String>, Any> =
    listSaver<SnapshotStateMap<String, String>, String>(
        save = { map -> map.entries.flatMap { listOf(it.key, it.value) } },
        restore = { saved ->
            mutableStateMapOf<String, String>().apply {
                saved.chunked(2).forEach { (group, tab) -> put(group, tab) }
            }
        },
    )

private val SectionsWithTab = setOf(
    MetaScreenSectionKey.EPISODES,
    MetaScreenSectionKey.MORE_LIKE_THIS,
    MetaScreenSectionKey.TRAILERS,
    MetaScreenSectionKey.DETAILS,
)

/** The sections with a tab in the page's order. The top is the list's first item, and each group one more. */
internal fun detailTabStarts(groups: List<DetailSectionGroup>, episodeListItems: Int?): List<DetailTabStart> = buildList {
    var index = 1
    groups.forEach { group ->
        val areSingleEpisodes = group.sections.singleOrNull()?.key == MetaScreenSectionKey.EPISODES
        val items = if (areSingleEpisodes) episodeListItems ?: 1 else 1
        if (items > 0) {
            group.sections.filter { it.key in SectionsWithTab }.forEach { add(DetailTabStart(it.key, index, group)) }
        }
        index += items
    }
}

/** The section a group shows, as its inner tabs decide it. */
internal fun shownDetailSection(group: DetailSectionGroup, chosen: String?, startsWithEpisodes: Boolean): MetaScreenSectionKey {
    val wanted = chosen ?: MetaScreenSectionKey.EPISODES.name.takeIf { startsWithEpisodes }
    return (group.sections.firstOrNull { it.key.name == wanted } ?: group.sections.first()).key
}

/**
 * The last of [starts] that begins at or above [line], the lower edge of the pinned row; at the end of the list, where
 * the last ones can't get that far, the last one on the screen. Null before the first one. [offsets] are those of the
 * items on the screen by their number.
 */
internal fun currentDetailTab(
    starts: List<DetailTabStart>,
    offsets: Map<Int, Int>,
    line: Int,
    viewportEnd: Int,
    isAtEnd: Boolean,
): MetaScreenSectionKey? {
    val first = offsets.keys.minOrNull() ?: return null
    return starts.lastOrNull { start ->
        val offset = offsets[start.index]
        when {
            offset == null -> start.index < first
            isAtEnd -> offset < viewportEnd
            else -> offset <= line
        }
    }?.key
}
