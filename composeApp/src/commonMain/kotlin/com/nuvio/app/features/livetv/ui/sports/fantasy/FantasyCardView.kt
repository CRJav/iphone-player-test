package com.nuvio.app.features.livetv.ui.sports.fantasy

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.features.livetv.sports.SportsRepository
import com.nuvio.app.features.livetv.sports.fantasy.FantasyAction
import com.nuvio.app.features.livetv.sports.fantasy.FantasyPlayLine
import com.nuvio.app.features.livetv.sports.fantasy.FantasyPopup
import com.nuvio.app.features.livetv.sports.fantasy.fantasyPointsText
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_close
import nuvio.composeapp.generated.resources.fantasy_act_defense_td
import nuvio.composeapp.generated.resources.fantasy_act_extra_point
import nuvio.composeapp.generated.resources.fantasy_act_field_goal
import nuvio.composeapp.generated.resources.fantasy_act_fumble
import nuvio.composeapp.generated.resources.fantasy_act_pass
import nuvio.composeapp.generated.resources.fantasy_act_return_td
import nuvio.composeapp.generated.resources.fantasy_act_td_catch
import nuvio.composeapp.generated.resources.fantasy_act_td_pass
import nuvio.composeapp.generated.resources.fantasy_act_td_run
import nuvio.composeapp.generated.resources.fantasy_points
import nuvio.composeapp.generated.resources.fantasy_title
import nuvio.composeapp.generated.resources.sports_cards_word_field_goal_missed
import nuvio.composeapp.generated.resources.sports_cards_word_interception
import nuvio.composeapp.generated.resources.sports_cards_yards_catch
import nuvio.composeapp.generated.resources.sports_cards_yards_run
import org.jetbrains.compose.resources.stringResource

// As ScoreCardView's.
private val CardShape = RoundedCornerShape(16.dp)
private val CardBase = Color(0xFF14151B)
private val CardSoftText = Color(0xFFE2E8F0)

/**
 * A fantasy pop-up over the video, in the look of the score card: the player with the points, then what he did, then the
 * game's score after a touchdown (never with Hide scores on). [number]: another one for every card. [gestures]: the
 * score card's own tap and swipes, given how far the card was dragged.
 */
@Composable
internal fun FantasyCardView(
    popup: FantasyPopup,
    number: Long,
    onTap: () -> Unit,
    onClose: () -> Unit,
    gestures: @Composable Modifier.(onDrag: (Offset) -> Unit) -> Modifier,
) {
    val settings by SportsRepository.settings.collectAsStateWithLifecycle()
    val line = popup.line
    val head = stringResource(Res.string.fantasy_title)
    val title = line.playerName + " " + stringResource(Res.string.fantasy_points, fantasyPointsText(line.points))
    val action = actionText(line)
    val score = line.score?.takeIf { !settings.hideScores }?.let { "${it.awayAbbr} ${it.awayScore} - ${it.homeScore} ${it.homeAbbr}" }
    val spoken = listOfNotNull(head, title, action, score).joinToString(". ")

    var offset by remember(number) { mutableStateOf(Offset.Zero) }
    val appear = remember(number) { MutableTransitionState(false).apply { targetState = true } }
    BoxWithConstraints {
        val width = if (maxWidth > maxHeight) minOf(300.dp, maxWidth / 2) else minOf(280.dp, maxWidth)
        AnimatedVisibility(visibleState = appear, enter = fadeIn() + slideInHorizontally { it / 3 }) {
            Box(Modifier.width(width).gestures { offset = it }) {
                Box(
                    Modifier.fillMaxWidth().graphicsLayer {
                        translationX = offset.x
                        translationY = offset.y
                    },
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(CardShape)
                            .background(CardBase)
                            .border(1.dp, Color.White.copy(alpha = 0.14f), CardShape)
                            .clearAndSetSemantics {
                                contentDescription = spoken
                                liveRegion = LiveRegionMode.Polite
                                role = Role.Button
                                onClick { onTap(); true }
                            }
                            .padding(horizontal = NuvioTokens.Space.s10, vertical = NuvioTokens.Space.s8),
                        verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s2),
                    ) {
                        // Leaves room for the close button.
                        Text(head, style = cardStyle(11, FontWeight.SemiBold).copy(color = CardSoftText), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = 26.dp))
                        Text(title, style = cardStyle(14, FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = 26.dp))
                        Text(action, style = cardStyle(12, FontWeight.Medium), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        score?.let { Text(it, style = cardStyle(11, FontWeight.Medium).copy(color = CardSoftText), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                    Box(
                        modifier = Modifier.align(Alignment.TopEnd).size(36.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClose),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = stringResource(Res.string.action_close), tint = Color.White, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun cardStyle(size: Int, weight: FontWeight): TextStyle =
    MaterialTheme.typography.labelLarge.copy(fontSize = size.sp, lineHeight = (size + 3).sp, fontWeight = weight, color = Color.White)

@Composable
private fun actionText(line: FantasyPlayLine): String = when (line.action) {
    FantasyAction.CATCH -> stringResource(Res.string.sports_cards_yards_catch, line.yards)
    FantasyAction.PASS -> stringResource(Res.string.fantasy_act_pass, line.yards)
    FantasyAction.RUN -> stringResource(Res.string.sports_cards_yards_run, line.yards)
    FantasyAction.TD_CATCH -> stringResource(Res.string.fantasy_act_td_catch, line.yards)
    FantasyAction.TD_PASS -> stringResource(Res.string.fantasy_act_td_pass, line.yards)
    FantasyAction.TD_RUN -> stringResource(Res.string.fantasy_act_td_run, line.yards)
    FantasyAction.FIELD_GOAL -> stringResource(Res.string.fantasy_act_field_goal, line.yards)
    FantasyAction.MISSED_FIELD_GOAL -> stringResource(Res.string.sports_cards_word_field_goal_missed)
    FantasyAction.INTERCEPTION_THROWN -> stringResource(Res.string.sports_cards_word_interception)
    FantasyAction.FUMBLE_LOST -> stringResource(Res.string.fantasy_act_fumble)
    FantasyAction.EXTRA_POINT -> stringResource(Res.string.fantasy_act_extra_point)
    FantasyAction.TD_RETURN -> stringResource(Res.string.fantasy_act_return_td)
    FantasyAction.DEF_TD -> stringResource(Res.string.fantasy_act_defense_td)
}
