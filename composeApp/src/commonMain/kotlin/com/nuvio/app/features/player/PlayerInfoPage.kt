package com.nuvio.app.features.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeContent
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.core.i18n.localizedEpisodeTitle
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.details.components.formatOneDecimal
import com.nuvio.app.features.details.formatRuntimeForDisplay
import com.nuvio.app.features.details.formatRuntimeFromMinutes
import com.nuvio.app.features.downloads.formatBytes
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_done
import nuvio.composeapp.generated.resources.compose_player_episode_code_full
import nuvio.composeapp.generated.resources.compose_player_episode_title_format
import nuvio.composeapp.generated.resources.player_info_title
import nuvio.composeapp.generated.resources.stream_info_source
import org.jetbrains.compose.resources.stringResource

/** What the Info page says about the film or episode. What the app does not know is null or left out. */
internal class PlayerInfo(
    val title: String,
    val episodeLine: String?,
    val poster: String?,
    /** Year, length and rating. */
    val facts: List<String>,
    val genres: String?,
    /** [playerInfoLabels]. */
    val labels: List<String>,
    val description: String?,
    /** The source's name and the file size, never an address. */
    val source: String,
)

/** Resolution, HDR, picture format, sound format and channels, only as the player reports them for what it plays. */
internal fun playerInfoLabels(info: PlayerMediaInfo): List<String> = buildList {
    if (info.videoWidth != null && info.videoHeight != null) add(resolutionLabel(info.videoWidth, info.videoHeight))
    // The curve the player reports for Dolby Vision is its own output, so it says nothing about HDR10.
    if ("DV" in info.hdr) add("Dolby Vision") else addAll(info.hdr)
    info.videoCodec?.let(::add)
    info.audioCodec?.let { add(soundLabel(it, info.audioProfiles)) }
    if (info.audioProfiles.any { it.contains("atmos", ignoreCase = true) }) add("Atmos")
    info.audioChannels?.let { add(formatChannelLayout(it)) }
}

private fun soundLabel(codec: String, profiles: List<String>): String = when (codec) {
    "AC-3" -> "DD"
    "E-AC-3" -> "DD+"
    "DTS" -> if (profiles.any { it.contains("DTS-HD MA") }) "DTS-HD MA" else codec
    else -> codec
}

/** The first year in a release line such as "2019-2024". */
internal fun playerInfoYear(releaseInfo: String?): String? =
    releaseInfo?.let { Regex("""\b(18|19|20)\d{2}\b""").find(it)?.value }

/** The page's contents from what the player already has: it asks no server for anything. */
@Composable
internal fun PlayerScreenRuntime.playerInfo(): PlayerInfo {
    val meta = playerMeta
    val season = activeSeasonNumber
    val number = activeEpisodeNumber
    val isEpisode = season != null && number != null
    val episode = playerMetaVideos.firstOrNull { isEpisode && it.season == season && it.episode == number }
    val episodeTitle = (localizedEpisodeTitle(activeEpisodeTitle, number) ?: activeEpisodeTitle)?.takeIf { it.isNotBlank() }
    // The snapshot changes four times a second, its length does not.
    val fileMinutes by remember(this) { derivedStateOf { (playbackSnapshot.durationMs / 60_000L).toInt() } }
    val length = episode?.runtime?.takeIf { it > 0 }?.let(::formatRuntimeFromMinutes)
        // A series' own length is that of an average episode, so the player's is better.
        ?: meta?.runtime?.takeIf { !isEpisode }?.let(::formatRuntimeForDisplay)
        ?: fileMinutes.takeIf { it > 0 }?.let(::formatRuntimeFromMinutes)
    val rating = meta?.imdbRating
        ?.takeIf { metaScreenSettingsUiState.showOverallRatings }
        ?.toDoubleOrNull()
        ?.takeIf { it > 0.0 }
        ?.let { "★ ${formatOneDecimal(it)}" }
    return PlayerInfo(
        title = title,
        episodeLine = when {
            season == null || number == null -> null
            episodeTitle == null -> stringResource(Res.string.compose_player_episode_code_full, season, number)
            else -> stringResource(Res.string.compose_player_episode_title_format, season, number, episodeTitle)
        },
        poster = (poster ?: meta?.poster)?.takeIf { it.isNotBlank() },
        facts = listOfNotNull(playerInfoYear(meta?.releaseInfo), length?.takeIf { it.isNotBlank() }, rating),
        genres = meta?.genres?.filter { it.isNotBlank() }?.take(3)?.joinToString(", ")?.takeIf { it.isNotEmpty() },
        labels = playerInfoLabels(streamMediaInfo),
        description = listOf(episode?.overview, meta?.description, activePauseDescription).firstOrNull { !it.isNullOrBlank() },
        source = listOfNotNull(
            activeProviderName.takeIf { it.isNotBlank() },
            activeStream?.behaviorHints?.videoSize?.takeIf { it > 0L }?.let(::formatBytes),
        ).joinToString(" · "),
    )
}

/** The Info page of the player's new design. Playback goes on behind it, and only Done or going back closes it. */
@Composable
internal fun PlayerInfoPage(
    visible: Boolean,
    info: @Composable () -> PlayerInfo,
    details: @Composable () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PlatformBackHandler(enabled = visible, onBack = onDismiss)

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(250)),
        exit = fadeOut(tween(200)),
        modifier = modifier,
    ) {
        val shown = info()
        val colors = MaterialTheme.nuvio.colors
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.background)
                // Taps beside the texts must not reach the player behind the page.
                .pointerInput(Unit) { detectTapGestures { } }
                .windowInsetsPadding(WindowInsets.safeContent.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            ) {
                Text(
                    text = stringResource(Res.string.player_info_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                    modifier = Modifier.align(Alignment.Center).semantics { heading() },
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .clip(RoundedCornerShape(22.dp))
                        .background(colors.surfaceCard)
                        .clickable(role = Role.Button, onClick = onDismiss)
                        .heightIn(min = 44.dp)
                        .padding(horizontal = 20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(Res.string.action_done),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                    )
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .windowInsetsPadding(WindowInsets.safeContent.only(WindowInsetsSides.Bottom))
                    .padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                PlayerInfoHeader(shown)
                shown.description?.let { description ->
                    Text(text = description, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                }
                if (shown.source.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(Res.string.stream_info_source),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary,
                        )
                        Text(text = shown.source, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                    }
                }
                details()
            }
        }
    }
}

@Composable
private fun PlayerInfoHeader(info: PlayerInfo) {
    val colors = MaterialTheme.nuvio.colors
    Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        if (info.poster != null) {
            AsyncImage(
                model = info.poster,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(width = 104.dp, height = 154.dp).clip(RoundedCornerShape(12.dp)),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = info.title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary,
            )
            info.episodeLine?.let {
                Text(text = it, style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary)
            }
            PlayerInfoLabels(info.facts)
            info.genres?.let {
                Text(text = it, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
            }
            PlayerInfoLabels(info.labels)
        }
    }
}

@Composable
private fun PlayerInfoLabels(labels: List<String>) {
    if (labels.isEmpty()) return
    val colors = MaterialTheme.nuvio.colors
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        labels.forEach { label ->
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.surfaceCard)
                    .padding(horizontal = 11.dp, vertical = 5.dp),
            )
        }
    }
}
