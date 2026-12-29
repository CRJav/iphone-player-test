package com.nuvio.app.features.details.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.staticCompositionLocalOf
import com.nuvio.app.features.livetv.calendar.CalendarBellHost
import com.nuvio.app.features.livetv.calendar.CalendarRepository
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CheckCircleOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.AppIconResource
import com.nuvio.app.core.ui.appIconPainter
import com.nuvio.app.core.ui.backdropControlColor
import com.nuvio.app.features.seerr.LocalSeerrPage
import com.nuvio.app.features.seerr.SeerrRequestArea
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_play
import nuvio.composeapp.generated.resources.cw_action_start_from_beginning
import nuvio.composeapp.generated.resources.hero_add_to_library
import nuvio.composeapp.generated.resources.home_download_episodes
import nuvio.composeapp.generated.resources.home_download_movie
import nuvio.composeapp.generated.resources.hero_mark_unwatched
import nuvio.composeapp.generated.resources.hero_mark_watched
import nuvio.composeapp.generated.resources.hero_remove_from_library
import nuvio.composeapp.generated.resources.playback_unavailable
import nuvio.composeapp.generated.resources.random_episode_title
import nuvio.composeapp.generated.resources.shuffle_stop
import org.jetbrains.compose.resources.stringResource

/** Download for the open title (a movie's sources, or a series' episode picker); null hides it. */
class DetailDownloadAction(val isSeries: Boolean, val onClick: () -> Unit)

val LocalDetailDownloadAction = staticCompositionLocalOf<DetailDownloadAction?> { null }

data class DetailSecondaryAction(
    val label: String,
    val icon: ImageVector,
    val isActive: Boolean = false,
    val onClick: () -> Unit = {},
    val onLongClick: (() -> Unit)? = null,
)

/** The small buttons under Play, in the order they are shown. */
internal enum class DetailSmallButton { START_OVER, WATCHED, SAVE, DOWNLOAD, SHUFFLE, CALENDAR_BELL }

internal fun detailSmallButtons(
    canStartOver: Boolean,
    canDownload: Boolean,
    canShuffle: Boolean,
    hasCalendarBell: Boolean,
): List<DetailSmallButton> = DetailSmallButton.entries.filter { button ->
    when (button) {
        DetailSmallButton.START_OVER -> canStartOver
        DetailSmallButton.WATCHED, DetailSmallButton.SAVE -> true
        DetailSmallButton.DOWNLOAD -> canDownload
        DetailSmallButton.SHUFFLE -> canShuffle
        DetailSmallButton.CALENDAR_BELL -> hasCalendarBell
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DetailActionButtons(
    modifier: Modifier = Modifier,
    playLabel: String = stringResource(Res.string.action_play),
    playEnabled: Boolean = true,
    showPlay: Boolean = true,
    secondaryActions: List<DetailSecondaryAction> = emptyList(),
    isTablet: Boolean = false,
    onPlayClick: () -> Unit = {},
    onPlayLongClick: (() -> Unit)? = null,
    below: @Composable () -> Unit = {},
) {
    val playPainter = appIconPainter(AppIconResource.PlayerPlay)
    val buttonHeight = if (isTablet) 56.dp else 52.dp
    val iconButtonSize = if (isTablet) 52.dp else 46.dp
    val playShape = RoundedCornerShape(14.dp) // was 40.dp; the approved drawing has 14
    val hapticFeedback = LocalHapticFeedback.current

    Column(
        modifier = modifier
            .widthIn(max = if (isTablet) 520.dp else 420.dp)
            .fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (showPlay) Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(buttonHeight),
            shape = playShape,
            color = if (playEnabled) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.surfaceVariant,
            contentColor = if (playEnabled) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        enabled = playEnabled,
                        onClick = {
                            onPlayClick()
                        },
                        onLongClick = onPlayLongClick,
                        role = Role.Button,
                    )
                    .height(buttonHeight),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = playPainter,
                    contentDescription = null,
                    modifier = Modifier.size(if (isTablet) 20.dp else 18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = playLabel,
                    style = if (isTablet) {
                        MaterialTheme.typography.titleMedium
                    } else {
                        MaterialTheme.typography.titleSmall
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (secondaryActions.isNotEmpty()) {
            // Wraps on a narrow phone, so no button is cut off.
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                secondaryActions.forEach { action ->
                    DetailIconAction(
                        label = action.label,
                        icon = action.icon,
                        active = action.isActive,
                        size = iconButtonSize,
                        onClick = {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                            action.onClick()
                        },
                        onLongClick = action.onLongClick?.let { longClick ->
                            {
                                hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                longClick()
                            }
                        },
                    )
                }
            }
        }
        below()
    }
}

/** [showPlay] and [shownAbove]: a page opening of its own already has Play and these small buttons, see DetailTop. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DetailActions(
    playLabel: String,
    playEnabled: Boolean,
    isSaved: Boolean,
    isWatched: Boolean,
    isTablet: Boolean,
    shuffleEnabled: Boolean,
    onPlayClick: () -> Unit,
    onPlayLongClick: (() -> Unit)?,
    onStartOverClick: (() -> Unit)?,
    onShuffleClick: (() -> Unit)?,
    onWatchedClick: () -> Unit,
    onSaveClick: () -> Unit,
    onSaveLongClick: (() -> Unit)?,
    showPlay: Boolean = true,
    shownAbove: Set<DetailSmallButton> = emptySet(),
) {
    // The Calendar bell (Live TV): on = the show's new episodes are on your Calendar.
    val bellTarget by CalendarBellHost.target.collectAsState()
    val bellFollows by CalendarRepository.follows.collectAsState()
    val downloadAction = LocalDetailDownloadAction.current
    val seerrPage = LocalSeerrPage.current
    val bellOn = bellTarget?.let { t -> bellFollows.any { it.id == t.id || it.imdbId == t.id || (t.imdb != null && (it.id == t.imdb || it.imdbId == t.imdb)) } } == true
    DetailActionButtons(
        playLabel = if (playEnabled) playLabel else stringResource(Res.string.playback_unavailable),
        playEnabled = playEnabled,
        showPlay = showPlay,
        secondaryActions = detailSmallButtons(
            canStartOver = playEnabled && onStartOverClick != null,
            canDownload = downloadAction != null,
            canShuffle = onShuffleClick != null,
            hasCalendarBell = bellTarget != null,
        ).filterNot { it in shownAbove }.mapNotNull { button ->
            when (button) {
                DetailSmallButton.START_OVER -> onStartOverClick?.let { onClick ->
                    DetailSecondaryAction(
                        label = stringResource(Res.string.cw_action_start_from_beginning),
                        icon = Icons.Default.Replay,
                        onClick = onClick,
                    )
                }
                DetailSmallButton.WATCHED -> DetailSecondaryAction(
                    label = stringResource(if (isWatched) Res.string.hero_mark_unwatched else Res.string.hero_mark_watched),
                    icon = if (isWatched) Icons.Default.CheckCircle else Icons.Default.CheckCircleOutline,
                    isActive = isWatched,
                    onClick = onWatchedClick,
                )
                DetailSmallButton.SAVE -> DetailSecondaryAction(
                    label = stringResource(if (isSaved) Res.string.hero_remove_from_library else Res.string.hero_add_to_library),
                    icon = if (isSaved) Icons.Default.Bookmark else Icons.Default.Add,
                    isActive = isSaved,
                    onClick = onSaveClick,
                    onLongClick = onSaveLongClick,
                )
                DetailSmallButton.DOWNLOAD -> downloadAction?.let { download ->
                    DetailSecondaryAction(
                        label = stringResource(
                            if (download.isSeries) Res.string.home_download_episodes else Res.string.home_download_movie,
                        ),
                        icon = Icons.Default.Download,
                        onClick = download.onClick,
                    )
                }
                DetailSmallButton.SHUFFLE -> onShuffleClick?.let { onClick ->
                    DetailSecondaryAction(
                        label = stringResource(if (shuffleEnabled) Res.string.shuffle_stop else Res.string.random_episode_title),
                        icon = Icons.Default.Shuffle,
                        isActive = shuffleEnabled,
                        onClick = onClick,
                    )
                }
                DetailSmallButton.CALENDAR_BELL -> bellTarget?.let { t ->
                    DetailSecondaryAction(
                        label = if (bellOn) "Stop following on Calendar" else "Follow on Calendar",
                        icon = Icons.Default.Notifications,
                        isActive = bellOn,
                        onClick = { CalendarRepository.toggleBell(t.id, t.type, t.name, t.poster, t.background, t.imdb) },
                    )
                }
            }
        },
        isTablet = isTablet,
        onPlayClick = onPlayClick,
        onPlayLongClick = onPlayLongClick,
        below = { seerrPage?.let { SeerrRequestArea(it) } },
    )
}

@Composable
private fun DetailIconAction(
    label: String,
    icon: ImageVector,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp,
    onLongClick: (() -> Unit)? = null,
) {
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = if (active) {
            MaterialTheme.colorScheme.onBackground
        } else {
            backdropControlColor(MaterialTheme.colorScheme.surfaceVariant)
        },
        contentColor = if (active) {
            MaterialTheme.colorScheme.background
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        tonalElevation = 6.dp,
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = onLongClick,
                    role = Role.Button,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                modifier = Modifier.size(21.dp),
            )
        }
    }
}
