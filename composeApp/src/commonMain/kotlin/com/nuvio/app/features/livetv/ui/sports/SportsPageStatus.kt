package com.nuvio.app.features.livetv.ui.sports

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.LocalScreenActive
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.livetv.sports.SportsCatalog
import com.nuvio.app.features.livetv.sports.SportsPageLine
import com.nuvio.app.features.livetv.sports.SportsRepository
import com.nuvio.app.features.livetv.sports.clockText
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.iptv_sports_scores_some_failed
import nuvio.composeapp.generated.resources.iptv_sports_scores_unreachable
import nuvio.composeapp.generated.resources.iptv_sports_updating
import nuvio.composeapp.generated.resources.livetv_updated_at
import org.jetbrains.compose.resources.stringResource

/** While the page is on screen ([active]) its [leagues] are read before all others (see SportsPageRefresh.kt). */
@Composable
internal fun SportsPageLeaguesEffect(leagues: Set<String>, active: Boolean = LocalScreenActive.current) {
    DisposableEffect(leagues, active) {
        val shown = if (active) SportsRepository.showLeagues(leagues) else null
        onDispose { shown?.close() }
    }
    // A page that another one lies over stays composed; only this ends then, and in the background.
    LifecycleStartEffect(leagues, active) {
        val front = if (active) SportsRepository.pageInFront(leagues) else null
        onStopOrDispose { front?.close() }
    }
}

/** This many leagues are named when some couldn't be read. */
private const val NAMED_LEAGUES = 3

/**
 * One line on how fresh the page's scores are: Updating, "Updated 5:42 AM", or what couldn't be
 * read. Its place has the same height whatever it says (two lines of its text, growing with the
 * phone's text size), so the page never jumps; a long message gets smaller to fit.
 */
@Composable
internal fun SportsPageStatus(leagues: Set<String>, use24h: Boolean, modifier: Modifier = Modifier) {
    val height = with(LocalDensity.current) { 30.sp.toDp() }
    Box(modifier.fillMaxWidth().height(height), contentAlignment = Alignment.Center) {
        // Another page's leagues start from nothing: its time isn't this one's.
        key(leagues) {
            val line by remember { SportsRepository.pageLine(leagues) }.collectAsStateWithLifecycle(SportsPageLine.Nothing)
            StatusLine(line, use24h)
        }
    }
}

@Composable
private fun StatusLine(line: SportsPageLine, use24h: Boolean) {
    val tokens = MaterialTheme.nuvio
    val text = when (line) {
        SportsPageLine.Nothing -> return
        SportsPageLine.Updating -> stringResource(Res.string.iptv_sports_updating)
        is SportsPageLine.Updated -> stringResource(Res.string.livetv_updated_at, clockText(line.atMs, use24h))
        is SportsPageLine.Unreachable -> stringResource(Res.string.iptv_sports_scores_unreachable, line.why)
        is SportsPageLine.SomeFailed -> {
            val names = line.leagueIds.mapNotNull { SportsCatalog.league(it)?.name }
            stringResource(Res.string.iptv_sports_scores_some_failed, names.take(NAMED_LEAGUES).joinToString() + if (names.size > NAMED_LEAGUES) "…" else "")
        }
        is SportsPageLine.Problem -> line.text
    }
    val failed = line is SportsPageLine.Unreachable || line is SportsPageLine.SomeFailed || line is SportsPageLine.Problem
    // VoiceOver says by itself that it's updating or what failed; the time, which moves on all the while, only when asked.
    val spoken = if (line is SportsPageLine.Updated) Modifier else Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s6)) {
        if (line == SportsPageLine.Updating) NuvioLoadingIndicator(size = NuvioTokens.Space.s12)
        BasicText(
            text = text,
            modifier = spoken.weight(1f, fill = false),
            style = MaterialTheme.typography.labelMedium.copy(
                color = if (failed) tokens.colors.danger else tokens.colors.textSecondary,
                fontSize = 12.sp, lineHeight = 1.2.em, textAlign = TextAlign.Center,
            ),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = 12.sp),
        )
    }
}
