package com.nuvio.app.features.livetv.ui.sports

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.features.livetv.sports.Sport
import com.nuvio.app.features.livetv.sports.SportsCatalog
import com.nuvio.app.features.livetv.sports.SportsRepository
import com.nuvio.app.features.livetv.sports.SportsSettings
import com.nuvio.app.features.livetv.sports.cards.followOrder
import com.nuvio.app.features.livetv.sports.cards.followOrderLeague
import com.nuvio.app.features.livetv.sports.cards.followOrderSport
import com.nuvio.app.features.livetv.ui.OrderRow
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_done
import nuvio.composeapp.generated.resources.sports_card_futbol
import nuvio.composeapp.generated.resources.sports_cards_set_order
import nuvio.composeapp.generated.resources.sports_cards_set_order_hint
import nuvio.composeapp.generated.resources.sports_cards_set_order_reset
import org.jetbrains.compose.resources.stringResource

/** The order Follow the action takes the leagues in. Every tap is saved at once, as in Edit League List. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FollowOrderSheet(sports: SportsSettings, onDismiss: () -> Unit) {
    val tokens = MaterialTheme.nuvio
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val order = followOrder(sports.followOrder)
    NuvioModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, fullHeight = true) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = NuvioTokens.Space.s16, vertical = NuvioTokens.Space.s8),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s12),
        ) {
            Text(stringResource(Res.string.sports_cards_set_order), style = MaterialTheme.typography.titleMedium, color = tokens.colors.textPrimary, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            DialogButton(text = stringResource(Res.string.action_done), style = DialogButtonStyle.Primary, onClick = onDismiss)
        }
        Text(
            stringResource(Res.string.sports_cards_set_order_hint),
            style = MaterialTheme.typography.bodySmall, color = tokens.colors.textMuted,
            modifier = Modifier.padding(horizontal = NuvioTokens.Space.s16),
        )
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(start = NuvioTokens.Space.s16, end = NuvioTokens.Space.s16, top = NuvioTokens.Space.s8, bottom = nuvioSafeBottomPadding(NuvioTokens.Space.s16)),
            verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s6),
        ) {
            // No keys: with keys the list would scroll along with its first row when that one moves down.
            itemsIndexed(order) { i, key ->
                OrderRow(
                    title = followOrderName(key), tag = null,
                    canUp = i > 0, canDown = i < order.lastIndex,
                    onUp = { moveInFollowOrder(key, -1) }, onDown = { moveInFollowOrder(key, 1) },
                )
            }
            if (sports.followOrder.isNotEmpty()) item {
                DialogButton(
                    text = stringResource(Res.string.sports_cards_set_order_reset),
                    onClick = { SportsRepository.updateSettings { it.copy(followOrder = emptyList()) } },
                )
            }
        }
    }
}

/** A league with a place of its own by its name, all of soccer as on its start card, the rest by their sport. */
@Composable
private fun followOrderName(key: String): String {
    val sport = followOrderSport(key)
    return followOrderLeague(key)?.let { SportsCatalog.league(it)?.name }
        ?: stringResource(if (sport == Sport.FOOTBALL) Res.string.sports_card_futbol else (sport ?: Sport.OTHER).labelRes)
}

private fun moveInFollowOrder(key: String, by: Int) = SportsRepository.updateSettings { settings ->
    val keys = followOrder(settings.followOrder).toMutableList()
    val from = keys.indexOf(key)
    val to = from + by
    if (from < 0 || to !in keys.indices) {
        settings
    } else {
        keys.add(to, keys.removeAt(from))
        settings.copy(followOrder = keys)
    }
}
