package com.nuvio.app.features.livetv.ui.sports

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.livetv.sports.League
import com.nuvio.app.features.livetv.sports.Sport
import com.nuvio.app.features.livetv.sports.SportsEvent
import org.jetbrains.compose.resources.stringResource

private val PosterWidth = 88.dp
private val PosterHeight = 112.dp

/**
 * The sports with a poster: the ones with a game among the page's [events], in a league showing that is
 * built in, in the page's order.
 * Leagues that come from the nuvio-data index ("tsdb/") don't count: that file may not be there.
 */
internal fun posterSports(activeLeagues: List<League>, events: List<SportsEvent>): List<Sport> {
    val withGames = events.mapTo(HashSet()) { it.leagueId }
    return activeLeagues.filter { it.id in withGames && !it.id.startsWith("tsdb/") }.map { it.sport }.distinct()
}

/** One poster per sport; a tap picks the sport, a tap on the [selected] one calls [onPick] with it again. */
@Composable
internal fun SportsPosterRow(sports: List<Sport>, selected: String?, onPick: (Sport) -> Unit) {
    if (sports.isEmpty()) return
    LazyRow(
        contentPadding = PaddingValues(horizontal = NuvioTokens.Space.s12, vertical = NuvioTokens.Space.s4),
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
    ) {
        items(sports, key = { it.name }) { sport ->
            SportPoster(sport, selected = sport.name == selected, onClick = { onPick(sport) })
        }
    }
}

/** Drawn here, no picture files: the sport's colour with a soft glow, its symbol and its name. */
@Composable
private fun SportPoster(sport: Sport, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(NuvioTokens.Radius.card)
    val accent = MaterialTheme.nuvio.colors.accent
    Column(
        modifier = Modifier
            .size(PosterWidth, PosterHeight)
            .clip(shape)
            .posterBackdrop(sport)
            .then(if (selected) Modifier.border(3.dp, accent, shape) else Modifier)
            .selectable(selected = selected, role = Role.Button, onClick = onClick),
    ) {
        Box(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(top = NuvioTokens.Space.s8).clearAndSetSemantics {},
            contentAlignment = Alignment.Center,
        ) {
            Text(sport.icon, fontSize = 40.sp)
        }
        Text(
            text = stringResource(sport.labelRes),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(horizontal = NuvioTokens.Space.s8, vertical = NuvioTokens.Space.s8),
        )
    }
}

private fun posterColor(sport: Sport): Color = when (sport) {
    Sport.FOOTBALL -> Color(0xFF14532D)
    Sport.AMERICAN_FOOTBALL -> Color(0xFF1E3A8A)
    Sport.BASEBALL -> Color(0xFF1F2937)
    Sport.HOCKEY -> Color(0xFF0F766E)
    Sport.RACING -> Color(0xFF991B1B)
    Sport.FIGHTING -> Color(0xFF581C87)
    else -> Color(0xFF292524)
}

/** The colour (basketball: blue to red at 135 degrees) and a white glow a little above the middle. */
private fun Modifier.posterBackdrop(sport: Sport): Modifier = drawWithCache {
    val center = Offset(size.width / 2f, size.height * 0.44f)
    val radius = size.height * 0.6f
    val reach = (size.width + size.height) / 4f
    val gradient = if (sport != Sport.BASKETBALL) null else Brush.linearGradient(
        colorStops = arrayOf(0f to Color(0xFF1D428A), 0.45f to Color(0xFF1D428A), 1f to Color(0xFFC8102E)),
        start = Offset(size.width / 2f - reach, size.height / 2f - reach),
        end = Offset(size.width / 2f + reach, size.height / 2f + reach),
    )
    val glow = Brush.radialGradient(
        colorStops = arrayOf(0f to Color.White.copy(alpha = 0.16f), 0.68f to Color.White.copy(alpha = 0f), 1f to Color.White.copy(alpha = 0f)),
        center = center,
        radius = radius,
    )
    onDrawBehind {
        if (gradient != null) drawRect(gradient) else drawRect(posterColor(sport))
        drawCircle(brush = glow, radius = radius, center = center)
    }
}
