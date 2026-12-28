package com.nuvio.app.features.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeContent
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Toc
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.AppIconResource
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.core.ui.appIconPainter
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.party.PartyRepository
import com.nuvio.app.features.watchprogress.WatchProgressClock
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

internal enum class PlayerMenuPage { MAIN, SPEED, SLEEP_TIMER, MORE }

internal enum class PlayerMenuRow { AUDIO, SUBTITLES, SOURCE, SPEED, SLEEP_TIMER, WATCH_PARTY, MORE }

internal enum class PlayerMoreRow { CHAPTERS, VIDEO_SETTINGS, EXTERNAL_PLAYER, SUBMIT_INTRO, SWITCH_ENGINE }

/** The first page's rows; one that does not apply is left out. */
internal fun playerMenuRows(
    hasSources: Boolean,
    offersParty: Boolean,
    /** A pause by the timer would stop everyone. */
    inParty: Boolean,
    more: List<PlayerMoreRow>,
): List<PlayerMenuRow> = PlayerMenuRow.entries.filter { row ->
    when (row) {
        PlayerMenuRow.SOURCE -> hasSources
        PlayerMenuRow.SLEEP_TIMER -> !inParty
        PlayerMenuRow.WATCH_PARTY -> offersParty
        PlayerMenuRow.MORE -> more.isNotEmpty()
        PlayerMenuRow.AUDIO, PlayerMenuRow.SUBTITLES, PlayerMenuRow.SPEED -> true
    }
}

internal fun playerMoreRows(
    hasChapters: Boolean,
    hasVideoSettings: Boolean,
    hasExternalPlayer: Boolean,
    canSubmitIntro: Boolean,
    canSwitchEngine: Boolean,
): List<PlayerMoreRow> = PlayerMoreRow.entries.filter { row ->
    when (row) {
        PlayerMoreRow.CHAPTERS -> hasChapters
        PlayerMoreRow.VIDEO_SETTINGS -> hasVideoSettings
        PlayerMoreRow.EXTERNAL_PLAYER -> hasExternalPlayer
        PlayerMoreRow.SUBMIT_INTRO -> canSubmitIntro
        PlayerMoreRow.SWITCH_ENGINE -> canSwitchEngine
    }
}

internal fun PlayerScreenRuntime.openSettingsMenu() {
    refreshTracks()
    settingsMenu = PlayerMenuPage.MAIN
}

/** The menu behind the gear. It lies over everything the player draws, under the panels its rows open. */
@Composable
internal fun PlayerScreenRuntime.RenderSettingsMenu(
    /** False while the buttons are away, and the menu with them. */
    allowed: Boolean,
    modifier: Modifier = Modifier,
) {
    val open = settingsMenu
    val visible = allowed && open != null
    LaunchedEffect(visible, open) {
        if (!visible) settingsMenu = null
    }
    PlatformBackHandler(
        enabled = visible,
        onBack = { settingsMenu = if (open == PlayerMenuPage.MAIN) null else PlayerMenuPage.MAIN },
    )
    // The page stays while the menu fades away.
    var page by remember { mutableStateOf(PlayerMenuPage.MAIN) }
    if (open != null) page = open

    AnimatedVisibility(visible = visible, enter = fadeIn(), exit = fadeOut(), modifier = modifier) {
        val inParty = PartyRepository.state.collectAsStateWithLifecycle().value.party != null
        val shown = if (inParty && page == PlayerMenuPage.SLEEP_TIMER) PlayerMenuPage.MAIN else page
        val closeLabel = stringResource(Res.string.action_close)
        Box(Modifier.fillMaxSize()) {
            // Beside the menu, not around it: VoiceOver has it as a button of its own.
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .semantics { contentDescription = closeLabel }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = { settingsMenu = null },
                    ),
            )
            val scroll = key(shown) { rememberScrollState() }
            val shape = RoundedCornerShape(22.dp)
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .windowInsetsPadding(playerTopBarInsets())
                    .windowInsetsPadding(
                        WindowInsets.safeContent.only(WindowInsetsSides.Bottom).union(WindowInsets(bottom = 12.dp)),
                    )
                    .padding(start = 16.dp, end = sliderEdgePadding)
                    .widthIn(max = 330.dp)
                    .fillMaxWidth()
                    .clip(shape)
                    .background(MaterialTheme.nuvio.colors.surfaceElevated)
                    .border(1.dp, Color.White.copy(alpha = 0.16f), shape)
                    // Taps between the rows must not close it.
                    .pointerInput(Unit) { detectTapGestures { } }
                    .verticalScroll(scroll)
                    .padding(horizontal = 16.dp, vertical = 2.dp),
            ) {
                when (shown) {
                    PlayerMenuPage.MAIN -> MainPage(inParty)
                    PlayerMenuPage.SPEED -> SpeedPage()
                    PlayerMenuPage.SLEEP_TIMER -> SleepTimerPage()
                    PlayerMenuPage.MORE -> MorePage()
                }
            }
        }
    }
}

/** Under the camera cutout, and a little below the edge where there is none. */
@Composable
internal fun playerTopBarInsets(): WindowInsets =
    WindowInsets.safeContent.only(WindowInsetsSides.Top).union(WindowInsets(top = 12.dp))

/** Leaves the menu for what [action] opens. */
private fun PlayerScreenRuntime.leaveMenu(action: () -> Unit) {
    settingsMenu = null
    action()
}

@Composable
private fun PlayerScreenRuntime.moreRows(): List<PlayerMoreRow> = playerMoreRows(
    hasChapters = chaptersAction != null,
    hasVideoSettings = videoSettingsAction != null,
    hasExternalPlayer = externalPlayerAction != null,
    canSubmitIntro = submitIntroAction != null,
    canSwitchEngine = switchEngineAction != null,
)

@Composable
private fun PlayerScreenRuntime.MainPage(inParty: Boolean) {
    val openParty = partyAction()
    val rows = playerMenuRows(
        hasSources = sourcesAction != null,
        offersParty = openParty != null,
        inParty = inParty,
        more = moreRows(),
    )
    rows.forEachIndexed { index, row ->
        if (index > 0) MenuDivider()
        when (row) {
            PlayerMenuRow.AUDIO -> MenuRow(
                label = stringResource(Res.string.compose_player_audio),
                value = audioValue(),
                painter = appIconPainter(AppIconResource.PlayerAudioFilled),
                onClick = { leaveMenu { openAudioPanel() } },
            )
            PlayerMenuRow.SUBTITLES -> MenuRow(
                label = stringResource(Res.string.compose_player_subtitles),
                value = subtitleValue(),
                painter = appIconPainter(AppIconResource.PlayerSubtitles),
                onClick = { leaveMenu { openSubtitlePanel() } },
                onLongClick = { toggleSubtitlesFromControls() },
                onLongClickLabel = stringResource(Res.string.player_menu_toggle_subtitles),
            )
            PlayerMenuRow.SOURCE -> MenuRow(
                label = stringResource(Res.string.stream_info_source),
                value = activeProviderName.takeIf { it.isNotBlank() },
                painter = appIconPainter(AppIconResource.PlayerSource),
                onClick = { leaveMenu { sourcesAction?.invoke() } },
            )
            PlayerMenuRow.SPEED -> MenuRow(
                label = stringResource(Res.string.player_menu_speed),
                value = speedLabel(viewerPlaybackSpeed),
                painter = rememberVectorPainter(Icons.Rounded.Speed),
                onClick = { settingsMenu = PlayerMenuPage.SPEED },
            )
            PlayerMenuRow.SLEEP_TIMER -> MenuRow(
                label = stringResource(Res.string.player_menu_sleep_timer),
                value = sleepTimerValue(),
                painter = rememberVectorPainter(Icons.Filled.Schedule),
                onClick = { settingsMenu = PlayerMenuPage.SLEEP_TIMER },
            )
            PlayerMenuRow.WATCH_PARTY -> MenuRow(
                label = stringResource(Res.string.party_title),
                value = stringResource(if (inParty) Res.string.compose_action_on else Res.string.compose_action_off),
                painter = rememberVectorPainter(Icons.Rounded.Groups),
                onClick = { leaveMenu { openParty?.invoke() } },
            )
            PlayerMenuRow.MORE -> MenuRow(
                label = stringResource(Res.string.player_menu_more),
                painter = rememberVectorPainter(Icons.Rounded.Tune),
                onClick = { settingsMenu = PlayerMenuPage.MORE },
            )
        }
    }
}

@Composable
private fun PlayerScreenRuntime.SpeedPage() {
    PageTitle(stringResource(Res.string.player_menu_speed))
    val current = viewerPlaybackSpeed
    PlayerPlaybackSpeeds.forEach { speed ->
        MenuDivider()
        MenuChoice(label = speedLabel(speed), selected = kotlin.math.abs(speed - current) < 0.01f) {
            choosePlaybackSpeed(speed)
            settingsMenu = PlayerMenuPage.MAIN
        }
    }
}

@Composable
private fun PlayerScreenRuntime.SleepTimerPage() {
    PageTitle(stringResource(Res.string.player_menu_sleep_timer))
    MenuDivider()
    MenuChoice(label = stringResource(Res.string.compose_action_off), selected = !sleepTimer.isOn) {
        sleepTimer.turnOff()
        settingsMenu = PlayerMenuPage.MAIN
    }
    PlayerSleepTimerMinutes.forEach { minutes ->
        MenuDivider()
        MenuChoice(
            label = stringResource(Res.string.player_menu_minutes, minutes),
            selected = sleepTimer.minutes == minutes,
        ) {
            sleepTimer.start(minutes, WatchProgressClock.nowEpochMs())
            settingsMenu = PlayerMenuPage.MAIN
        }
    }
    MenuDivider()
    MenuChoice(label = itemEndLabel(), selected = sleepTimer.atItemEnd) {
        sleepAtItemEnd()
        settingsMenu = PlayerMenuPage.MAIN
    }
}

@Composable
private fun PlayerScreenRuntime.MorePage() {
    PageTitle(stringResource(Res.string.player_menu_more))
    moreRows().forEach { row ->
        MenuDivider()
        when (row) {
            PlayerMoreRow.CHAPTERS -> MenuRow(
                label = stringResource(Res.string.compose_player_chapters),
                painter = rememberVectorPainter(Icons.AutoMirrored.Rounded.Toc),
                onClick = { leaveMenu { chaptersAction?.invoke() } },
            )
            PlayerMoreRow.VIDEO_SETTINGS -> MenuRow(
                label = stringResource(Res.string.player_action_video_settings),
                painter = rememberVectorPainter(Icons.Rounded.Build),
                onClick = { leaveMenu { videoSettingsAction?.invoke() } },
            )
            PlayerMoreRow.EXTERNAL_PLAYER -> MenuRow(
                label = stringResource(Res.string.streams_open_external_player),
                painter = rememberVectorPainter(Icons.AutoMirrored.Rounded.OpenInNew),
                onClick = { leaveMenu { externalPlayerAction?.invoke() } },
            )
            PlayerMoreRow.SUBMIT_INTRO -> MenuRow(
                label = stringResource(Res.string.submit_intro_action),
                painter = rememberVectorPainter(Icons.Rounded.Flag),
                onClick = { leaveMenu { submitIntroAction?.invoke() } },
            )
            PlayerMoreRow.SWITCH_ENGINE -> MenuRow(
                label = stringResource(Res.string.cd_switch_player_engine),
                painter = rememberVectorPainter(Icons.Rounded.SwapHoriz),
                onClick = { leaveMenu { switchEngineAction?.invoke() } },
            )
        }
    }
}

/** The names the audio panel shows. */
@Composable
private fun PlayerScreenRuntime.audioValue(): String? {
    val track = serverAudioTracks.firstOrNull { it.isSelected }
        ?: audioTracks.takeIf { serverAudioTracks.isEmpty() }?.firstOrNull { it.index == selectedAudioIndex }
        ?: return null
    return localizedTrackDisplayName(track.label, track.language, track.index)
}

/** The names the subtitle panel shows. */
@Composable
private fun PlayerScreenRuntime.subtitleValue(): String {
    val addon = selectedAddonSubtitle.takeIf { useCustomSubtitles }
    if (addon != null) return addon.title ?: languageLabelForCode(addon.language)
    val track = if (serverSubtitleTracks.isNotEmpty()) {
        serverSubtitleTracks.firstOrNull { it.isSelected }
    } else {
        subtitleTracks.firstOrNull { it.index == selectedSubtitleIndex }
    } ?: return stringResource(Res.string.compose_action_off)
    return localizedTrackDisplayName(track.label, track.language, track.index)
}

@Composable
private fun speedLabel(speed: Float): String =
    if (kotlin.math.abs(speed - 1f) < 0.01f) stringResource(Res.string.player_menu_speed_normal) else formatPlaybackSpeedLabel(speed)

@Composable
private fun PlayerScreenRuntime.sleepTimerValue(): String {
    val left = sleepTimer.minutesLeft
    return when {
        left != null -> stringResource(Res.string.player_menu_minutes, left)
        sleepTimer.atItemEnd -> itemEndLabel()
        else -> stringResource(Res.string.compose_action_off)
    }
}

@Composable
private fun PlayerScreenRuntime.itemEndLabel(): String =
    stringResource(if (isSeries) Res.string.player_menu_end_of_episode else Res.string.player_menu_end_of_film)

/** Leads back to the first page. */
@Composable
private fun PlayerScreenRuntime.PageTitle(title: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                role = Role.Button,
                onClick = { settingsMenu = PlayerMenuPage.MAIN },
            )
            .heightIn(min = MenuRowHeight)
            .padding(horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.AutoMirrored.Rounded.ArrowBack,
            contentDescription = stringResource(Res.string.action_back),
            tint = MaterialTheme.nuvio.colors.textPrimary,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.nuvio.colors.textPrimary,
        )
    }
}

@Composable
private fun MenuRow(
    label: String,
    painter: Painter,
    onClick: () -> Unit,
    value: String? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
) {
    val colors = MaterialTheme.nuvio.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                role = Role.Button,
                onLongClickLabel = onLongClickLabel,
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .heightIn(min = MenuRowHeight)
            .padding(horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painter, contentDescription = null, tint = colors.textPrimary, modifier = Modifier.size(20.dp))
        Text(
            text = buildAnnotatedString {
                append(label)
                if (value != null) {
                    withStyle(SpanStyle(color = colors.textSecondary, fontWeight = FontWeight.Medium)) { append(" · $value") }
                }
            },
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        MenuIcon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, colors.textSecondary)
    }
}

@Composable
private fun MenuChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.nuvio.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = MenuRowHeight)
            .padding(horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = colors.textPrimary,
            modifier = Modifier.weight(1f),
        )
        if (selected) MenuIcon(Icons.Rounded.Check, colors.accent)
    }
}

@Composable
private fun MenuIcon(icon: ImageVector, tint: Color) {
    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
}

@Composable
private fun MenuDivider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.13f)))
}

private val MenuRowHeight = 47.dp
