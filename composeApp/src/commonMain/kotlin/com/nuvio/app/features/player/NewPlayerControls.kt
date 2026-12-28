package com.nuvio.app.features.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.i18n.localizedEpisodeTitle
import com.nuvio.app.core.ui.AppIconResource
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.Slider
import com.nuvio.app.core.ui.appIconPainter
import com.nuvio.app.core.ui.nuvioTypeScale
import com.nuvio.app.core.ui.prefersReducedMotion
import com.nuvio.app.features.streams.StreamBadge
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

internal enum class PlayerBarButton { CLOSE, LOCK, FILL_SCREEN, INFO, SMALL_WINDOW }

internal fun playerBarButtons(hasSmallWindow: Boolean): List<PlayerBarButton> =
    PlayerBarButton.entries.filter { it != PlayerBarButton.SMALL_WINDOW || hasSmallWindow }

/** The volume is what goes away when it does not fit beside the bar of [buttons]. [width] is between the side margins. */
internal fun fitsPlayerVolume(width: Dp, buttons: Int): Boolean =
    width >= BarButtonSize * buttons + BarPadding * 2 + 12.dp + VolumeWidth

private val BarHeight = 46.dp
private val BarButtonSize = 44.dp
private val BarPadding = 6.dp
private val VolumeWidth = 190.dp
private val ButtonBackground = Color.Black.copy(alpha = 0.5f)
private val ButtonBorder = Color.White.copy(alpha = 0.2f)

/** The buttons over the picture in the player's new design. The rest is behind the gear ([RenderSettingsMenu]). */
@Composable
internal fun NewPlayerControls(
    title: String,
    seasonNumber: Int?,
    episodeNumber: Int?,
    episodeTitle: String?,
    badges: List<StreamBadge>,
    playbackSnapshot: PlayerPlaybackSnapshot,
    displayedPositionMs: Long,
    chapters: List<PlayerChapter>,
    metrics: PlayerLayoutMetrics,
    resizeMode: PlayerResizeMode,
    heights: PlayerOverlayHeights,
    /** False while only the parental guide shows. */
    showButtons: Boolean,
    onInteraction: () -> Unit,
    onBack: () -> Unit,
    onLockToggle: () -> Unit,
    onResizeModeClick: () -> Unit,
    onStreamInfoClick: () -> Unit,
    onPictureInPictureClick: (() -> Unit)?,
    gestureController: PlayerGestureController?,
    onSeekBack: () -> Unit,
    onTogglePlayback: () -> Unit,
    onSeekForward: () -> Unit,
    onEpisodesClick: (() -> Unit)?,
    onNextEpisodeClick: (() -> Unit)?,
    onSettingsClick: () -> Unit,
    onScrubChange: (Long) -> Unit,
    onScrubFinished: (Long) -> Unit,
    parentalWarnings: List<ParentalWarning>,
    showParentalGuide: Boolean,
    onParentalGuideAnimationComplete: () -> Unit,
    horizontalSafePadding: Dp,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxSize()) {
        val narrow = isNarrowPlayer(maxWidth)
        val edge = horizontalSafePadding + metrics.horizontalPadding
        val barButtons = playerBarButtons(hasSmallWindow = onPictureInPictureClick != null)
        val showVolume = fitsPlayerVolume(maxWidth - edge * 2, barButtons.size)
        val room = heights.room(maxHeight, narrow)
        val centerBottomPadding = playerCenterBottomPadding(
            belowCenter = playerOverlayPlaces(
                controls = heights.controls,
                skipButton = heights.skipButton,
                nextCard = heights.nextCard,
                torrentStatus = if (room.torrentStatus) heights.torrentStatus else 0.dp,
                narrow = narrow,
            ).belowCenter,
            aboveCenter = if (room.partyPill) maxOf(heights.topBar, heights.partyPill) else heights.topBar,
            height = maxHeight,
        )
        Shade(Modifier.align(Alignment.TopCenter).height(160.dp), Color.Black.copy(alpha = 0.7f), Color.Transparent)
        Shade(Modifier.align(Alignment.BottomCenter).height(260.dp), Color.Transparent, Color.Black.copy(alpha = 0.8f))

        Box(Modifier.fillMaxSize().padding(horizontal = edge)) {
            ParentalGuideOverlay(
                warnings = parentalWarnings,
                isVisible = showParentalGuide,
                onAnimationComplete = onParentalGuideAnimationComplete,
                contentPadding = PaddingValues(top = BarHeight + 12.dp),
                modifier = Modifier.align(Alignment.TopStart).windowInsetsPadding(playerTopBarInsets()),
            )
            if (!showButtons) return@Box

            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .onSizeChanged { size -> heights.topBar = with(density) { size.height.toDp() } }
                    .windowInsetsPadding(playerTopBarInsets())
                    .playerButtonLook()
                    .height(BarHeight)
                    .padding(horizontal = BarPadding),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                barButtons.forEach { button ->
                    when (button) {
                        PlayerBarButton.CLOSE -> BarButton(
                            rememberVectorPainter(Icons.Rounded.Close),
                            stringResource(Res.string.compose_player_close),
                            onBack,
                        )
                        PlayerBarButton.LOCK -> BarButton(
                            rememberVectorPainter(Icons.Rounded.Lock),
                            stringResource(Res.string.compose_player_lock_controls),
                            onLockToggle,
                        )
                        PlayerBarButton.FILL_SCREEN -> BarButton(
                            appIconPainter(AppIconResource.PlayerAspectRatio),
                            stringResource(Res.string.player_menu_fill_screen),
                            onClick = {
                                onInteraction()
                                onResizeModeClick()
                            },
                            state = stringResource(resizeMode.labelRes),
                        )
                        PlayerBarButton.INFO -> BarButton(
                            rememberVectorPainter(Icons.Rounded.Info),
                            stringResource(Res.string.player_info_title),
                            onStreamInfoClick,
                        )
                        PlayerBarButton.SMALL_WINDOW -> BarButton(
                            rememberVectorPainter(Icons.Rounded.PictureInPictureAlt),
                            stringResource(Res.string.player_start_picture_in_picture),
                            onClick = { onPictureInPictureClick?.invoke() },
                        )
                    }
                }
            }
            if (showVolume && gestureController != null) {
                PlayerVolume(
                    controller = gestureController,
                    onInteraction = onInteraction,
                    modifier = Modifier.align(Alignment.TopEnd).windowInsetsPadding(playerTopBarInsets()),
                )
            }

            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(
                    modifier = Modifier.align(Alignment.Center).padding(bottom = centerBottomPadding),
                    horizontalArrangement = Arrangement.spacedBy(34.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CenterButton(stringResource(Res.string.compose_player_seek_back_10), 58.dp, onClick = {
                        onInteraction()
                        onSeekBack()
                    }) {
                        Icon(Icons.Rounded.Replay10, contentDescription = null, tint = Color.White, modifier = Modifier.size(34.dp))
                    }
                    val isPlaying = playbackSnapshot.isPlaying
                    CenterButton(
                        stringResource(if (isPlaying) Res.string.compose_action_pause else Res.string.detail_btn_play),
                        PlayerCenterHeight,
                        onClick = {
                            onInteraction()
                            onTogglePlayback()
                        },
                    ) {
                        if (playbackSnapshot.isLoading) {
                            NuvioLoadingIndicator(modifier = Modifier.size(34.dp))
                        } else {
                            Icon(
                                appIconPainter(if (isPlaying) AppIconResource.PlayerPause else AppIconResource.PlayerPlay),
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(34.dp),
                            )
                        }
                    }
                    CenterButton(stringResource(Res.string.compose_player_seek_forward_10), 58.dp, onClick = {
                        onInteraction()
                        onSeekForward()
                    }) {
                        Icon(Icons.Rounded.Forward10, contentDescription = null, tint = Color.White, modifier = Modifier.size(34.dp))
                    }
                }
            }

            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .onSizeChanged { size -> heights.controls = with(density) { size.height.toDp() } }
                    .windowInsetsPadding(playerTimelineBottomInsets(metrics)),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    PlayerTitle(title, seasonNumber, episodeNumber, episodeTitle, badges, metrics, Modifier.weight(1f))
                    if (onEpisodesClick != null) {
                        PillButton(
                            painter = appIconPainter(AppIconResource.PlayerEpisodes),
                            description = stringResource(Res.string.compose_player_episodes),
                            label = if (narrow) null else stringResource(Res.string.compose_player_episodes),
                            onClick = onEpisodesClick,
                        )
                    }
                    if (onNextEpisodeClick != null) {
                        PillButton(
                            painter = rememberVectorPainter(Icons.Rounded.SkipNext),
                            description = stringResource(Res.string.player_next_episode),
                            label = if (narrow) null else stringResource(Res.string.player_menu_next),
                            onClick = {
                                onInteraction()
                                onNextEpisodeClick()
                            },
                        )
                    }
                    PillButton(
                        painter = rememberVectorPainter(Icons.Rounded.Settings),
                        description = stringResource(Res.string.player_menu_settings),
                        label = null,
                        onClick = onSettingsClick,
                    )
                }
                // The timeline takes touches this far above its own box.
                Box(Modifier.heightIn(min = 24.dp), contentAlignment = Alignment.CenterStart) {
                    PlayerChapterTitle(chapters = chapters, positionMs = displayedPositionMs)
                }
                PlayerTimeline(
                    snapshot = playbackSnapshot,
                    displayedPositionMs = displayedPositionMs,
                    onScrubChange = onScrubChange,
                    onScrubFinished = {
                        onInteraction()
                        onScrubFinished(it)
                    },
                    chapters = chapters,
                    reduceMotion = prefersReducedMotion(),
                )
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = PlayerTimelineContentInset),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TimeText(formatPlaybackTime(displayedPositionMs), metrics)
                        if (playbackSnapshot.durationMs > 0L) {
                            TimeText(formatPlaybackRuntime(displayedPositionMs, playbackSnapshot.durationMs, true), metrics)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Shade(modifier: Modifier, top: Color, bottom: Color) {
    Box(modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(top, bottom))))
}

private fun Modifier.playerButtonLook(): Modifier {
    val shape = RoundedCornerShape(BarHeight / 2)
    return clip(shape).background(ButtonBackground).border(1.dp, ButtonBorder, shape)
}

@Composable
private fun BarButton(painter: Painter, description: String, onClick: () -> Unit, state: String? = null) {
    Box(
        modifier = Modifier
            .size(BarButtonSize)
            .clip(CircleShape)
            .semantics { if (state != null) stateDescription = state }
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painter, contentDescription = description, tint = Color.White, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun CenterButton(description: String, size: Dp, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(ButtonBackground)
            .semantics { contentDescription = description }
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun PillButton(painter: Painter, description: String, label: String?, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .playerButtonLook()
            .clickable(role = Role.Button, onClick = onClick)
            .height(44.dp)
            .widthIn(min = 48.dp)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter,
            contentDescription = description.takeIf { label == null },
            tint = Color.White,
            modifier = Modifier.size(22.dp),
        )
        if (label != null) {
            Text(
                text = label,
                style = MaterialTheme.nuvioTypeScale.bodyMd,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun PlayerTitle(
    title: String,
    seasonNumber: Int?,
    episodeNumber: Int?,
    episodeTitle: String?,
    badges: List<StreamBadge>,
    metrics: PlayerLayoutMetrics,
    modifier: Modifier,
) {
    Column(modifier.padding(horizontal = PlayerTimelineContentInset)) {
        Text(
            text = title,
            style = MaterialTheme.nuvioTypeScale.titleLg.copy(
                fontSize = metrics.titleSize,
                lineHeight = metrics.titleSize * 1.16f,
                fontWeight = FontWeight.Bold,
            ),
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (seasonNumber != null && episodeNumber != null) {
            val name = (localizedEpisodeTitle(episodeTitle, episodeNumber) ?: episodeTitle)?.takeIf { it.isNotBlank() }
            Text(
                text = if (name == null) {
                    stringResource(Res.string.compose_player_episode_code_full, seasonNumber, episodeNumber)
                } else {
                    stringResource(Res.string.compose_player_episode_title_format, seasonNumber, episodeNumber, name)
                },
                style = MaterialTheme.nuvioTypeScale.bodyMd.copy(fontSize = metrics.episodeInfoSize),
                color = Color.White.copy(alpha = 0.9f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (badges.isNotEmpty()) PlayerBadges(badges = badges, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun TimeText(text: String, metrics: PlayerLayoutMetrics) {
    Text(
        text = text,
        style = MaterialTheme.nuvioTypeScale.bodyMd.copy(fontSize = (metrics.timeSize.value + 1).sp),
        color = Color.White.copy(alpha = 0.9f),
        maxLines = 1,
    )
}

/** The phone's own volume. Read again and again while it shows, so it follows the side buttons and the swipe. */
@Composable
private fun PlayerVolume(
    controller: PlayerGestureController,
    onInteraction: () -> Unit,
    modifier: Modifier,
) {
    var level by remember(controller) { mutableStateOf(controller.currentVolume()?.fraction) }
    var dragged by remember(controller) { mutableStateOf<Float?>(null) }
    LaunchedEffect(controller) {
        while (true) {
            delay(250)
            level = controller.currentVolume()?.fraction
        }
    }
    val shown = (dragged ?: level ?: return).coerceIn(0f, 1f)
    val description = stringResource(Res.string.compose_player_volume)
    Row(
        modifier = modifier
            .playerButtonLook()
            // Taps on the icon and the percent do nothing: they must not reach the player behind.
            .pointerInput(Unit) { detectTapGestures { } }
            .width(VolumeWidth)
            .height(BarHeight)
            .padding(start = 14.dp, end = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
        Text(
            text = "${(shown * 100).roundToInt()}%",
            style = MaterialTheme.nuvioTypeScale.labelSm,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.widthIn(min = 34.dp).clearAndSetSemantics { },
        )
        Slider(
            value = shown,
            onValueChange = { value ->
                dragged = value
                level = controller.setVolume(value)?.fraction ?: level
                onInteraction()
            },
            onValueChangeFinished = { dragged = null },
            modifier = Modifier.weight(1f).semantics { contentDescription = description },
        )
    }
}
