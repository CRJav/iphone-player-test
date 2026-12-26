package com.nuvio.app.features.livetv.ui.sports

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.features.livetv.sports.SportsCatalog
import com.nuvio.app.features.livetv.sports.SportsRepository
import com.nuvio.app.features.livetv.sports.TeamInfo
import com.nuvio.app.features.livetv.sports.cards.CardDown
import com.nuvio.app.features.livetv.sports.cards.CardEvent
import com.nuvio.app.features.livetv.sports.cards.CardKind
import com.nuvio.app.features.livetv.sports.cards.CardLead
import com.nuvio.app.features.livetv.sports.cards.CardLeadKind
import com.nuvio.app.features.livetv.sports.cards.CardPhase
import com.nuvio.app.features.livetv.sports.cards.CardWord
import com.nuvio.app.features.livetv.sports.cards.PeriodKind
import com.nuvio.app.features.livetv.sports.cards.PeriodLine
import com.nuvio.app.features.livetv.sports.cards.PlayTitleKind
import com.nuvio.app.features.livetv.sports.cards.ShownCard
import com.nuvio.app.features.livetv.sports.cards.SpoilerFreeCard
import com.nuvio.app.features.livetv.sports.cards.SpoilerFreeKind
import com.nuvio.app.features.livetv.sports.cards.cardBallTeam
import com.nuvio.app.features.livetv.sports.cards.cardLead
import com.nuvio.app.features.livetv.sports.cards.cardOffersSwitch
import com.nuvio.app.features.livetv.sports.cards.cardPeriodLine
import com.nuvio.app.features.livetv.sports.cards.cardPlayTeam
import com.nuvio.app.features.livetv.sports.cards.cardPlayTitle
import com.nuvio.app.features.livetv.sports.cards.spoilerFree
import com.nuvio.app.features.livetv.ui.sports.fantasy.FantasyCardView
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_close
import nuvio.composeapp.generated.resources.iptv_rec_watch
import nuvio.composeapp.generated.resources.livetv_sports_final
import nuvio.composeapp.generated.resources.livetv_sports_half_time
import nuvio.composeapp.generated.resources.livetv_sports_not_on_channels
import nuvio.composeapp.generated.resources.sports_cards_ball
import nuvio.composeapp.generated.resources.sports_cards_inning_bottom
import nuvio.composeapp.generated.resources.sports_cards_inning_middle
import nuvio.composeapp.generated.resources.sports_cards_inning_top
import nuvio.composeapp.generated.resources.sports_cards_lead
import nuvio.composeapp.generated.resources.sports_cards_period_end
import nuvio.composeapp.generated.resources.sports_cards_shootout
import nuvio.composeapp.generated.resources.sports_cards_something_happened
import nuvio.composeapp.generated.resources.sports_cards_tied
import nuvio.composeapp.generated.resources.sports_cards_win
import nuvio.composeapp.generated.resources.sports_cards_word_ball_in_play
import nuvio.composeapp.generated.resources.sports_cards_word_basket
import nuvio.composeapp.generated.resources.sports_cards_word_buzzer_beater
import nuvio.composeapp.generated.resources.sports_cards_word_clutch
import nuvio.composeapp.generated.resources.sports_cards_word_double
import nuvio.composeapp.generated.resources.sports_cards_word_dunk
import nuvio.composeapp.generated.resources.sports_cards_word_field_goal
import nuvio.composeapp.generated.resources.sports_cards_word_field_goal_missed
import nuvio.composeapp.generated.resources.sports_cards_word_fourth_converted
import nuvio.composeapp.generated.resources.sports_cards_word_fourth_stopped
import nuvio.composeapp.generated.resources.sports_cards_word_free_throw
import nuvio.composeapp.generated.resources.sports_cards_word_fumble
import nuvio.composeapp.generated.resources.sports_cards_word_goal
import nuvio.composeapp.generated.resources.sports_cards_word_interception
import nuvio.composeapp.generated.resources.sports_cards_word_kickoff
import nuvio.composeapp.generated.resources.sports_cards_word_late_shot
import nuvio.composeapp.generated.resources.sports_cards_word_lead_change
import nuvio.composeapp.generated.resources.sports_cards_word_long_catch
import nuvio.composeapp.generated.resources.sports_cards_word_long_run
import nuvio.composeapp.generated.resources.sports_cards_word_pass_complete
import nuvio.composeapp.generated.resources.sports_cards_word_pass_incomplete
import nuvio.composeapp.generated.resources.sports_cards_word_penalty
import nuvio.composeapp.generated.resources.sports_cards_word_penalty_missed
import nuvio.composeapp.generated.resources.sports_cards_word_penalty_saved
import nuvio.composeapp.generated.resources.sports_cards_word_penalty_shot
import nuvio.composeapp.generated.resources.sports_cards_word_play
import nuvio.composeapp.generated.resources.sports_cards_word_punt
import nuvio.composeapp.generated.resources.sports_cards_word_run
import nuvio.composeapp.generated.resources.sports_cards_word_sack
import nuvio.composeapp.generated.resources.sports_cards_word_score
import nuvio.composeapp.generated.resources.sports_cards_word_shot_blocked
import nuvio.composeapp.generated.resources.sports_cards_word_shot_off_target
import nuvio.composeapp.generated.resources.sports_cards_word_shot_on_goal
import nuvio.composeapp.generated.resources.sports_cards_word_shot_on_target
import nuvio.composeapp.generated.resources.sports_cards_word_shot_saved
import nuvio.composeapp.generated.resources.sports_cards_word_single
import nuvio.composeapp.generated.resources.sports_cards_word_start
import nuvio.composeapp.generated.resources.sports_cards_word_three
import nuvio.composeapp.generated.resources.sports_cards_word_tie
import nuvio.composeapp.generated.resources.sports_cards_word_touchdown
import nuvio.composeapp.generated.resources.sports_cards_word_triple
import nuvio.composeapp.generated.resources.sports_cards_word_two
import nuvio.composeapp.generated.resources.sports_cards_yards_catch
import nuvio.composeapp.generated.resources.sports_cards_yards_run
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs

private val CardShape = RoundedCornerShape(16.dp)
private val CardBase = Color(0xFF14151B)
private val CardSoftText = Color(0xFFE2E8F0)

/** One side as the card draws it. [score] is null when there is none, and always with Hide scores on. */
private class CardSide(val teamId: String, val label: String, val score: Int?)

/**
 * What a card says. [title]: what happened. [about]: the id of the team that did it. [clock]: where
 * the game is. [names]: the game in full, for a race's card and for VoiceOver.
 */
private class CardText(
    val names: String,
    val sides: List<CardSide>,
    val title: String,
    val about: String? = null,
    val body: String? = null,
    val small: String? = null,
    val clock: String? = null,
)

/**
 * The card over the video: the two teams with the score, what happened, and the play. Tap goes to
 * the game ([onTap]); a swipe sideways or up, or its close button, closes it ([onClose]).
 * With Hide scores on it only ever says that a game started or that something happened in it.
 */
@Composable
internal fun ScoreCardView(card: ShownCard, onTap: () -> Unit, onClose: () -> Unit) {
    val settings by SportsRepository.settings.collectAsStateWithLifecycle()
    val leagueId = when (card) {
        is ShownCard.Full -> card.event.leagueId
        is ShownCard.SpoilerFree -> card.card.leagueId
        is ShownCard.Fantasy -> {
            FantasyCardView(card.popup, card.number, onTap, onClose, gestures = { onDrag -> cardGestures(card.number, onDrag, onTap, onClose) })
            return
        }
    }
    val league = SportsCatalog.league(leagueId)
    val homeFirst = league?.sport?.homeFirst == true
    // Hide scores can be switched on while a card shows; a final has no neutral card.
    val neutral = when (card) {
        is ShownCard.SpoilerFree -> card.card
        is ShownCard.Full -> if (settings.hideScores) spoilerFree(card.event) else null
        is ShownCard.Fantasy -> return
    }
    if (neutral == null && settings.hideScores) return
    val text = when {
        neutral != null -> neutralText(neutral, homeFirst)
        card is ShownCard.Full -> fullText(card.event, homeFirst)
        else -> return
    }
    // Only for the logos and colours. Its score can be another one than the card's (the score delay).
    val event = remember(card.number) { SportsRepository.eventById(card.gameId) }
    val gameSides = league?.let { event?.ordered(it.sport) }.orEmpty()
    fun team(id: String?): TeamInfo? = if (id == null) null else gameSides.firstOrNull { it.team.id == id }?.team
    // A final has nothing to switch to, so it doesn't say that there's no channel.
    val offChannels = !card.hasChannel && (card !is ShownCard.Full || cardOffersSwitch(card.event))
    val offChannelsText = stringResource(Res.string.livetv_sports_not_on_channels)
    val watch = stringResource(Res.string.iptv_rec_watch)
    val spoken = listOfNotNull(
        text.title,
        text.names,
        text.sides.mapNotNull { it.score }.takeIf { it.size == 2 }?.joinToString(" - "),
        text.body?.takeIf { it != text.names },
        text.small,
        text.clock,
        offChannelsText.takeIf { offChannels },
    ).joinToString(". ")

    var offset by remember(card.number) { mutableStateOf(Offset.Zero) }
    val appear = remember(card.number) { MutableTransitionState(false).apply { targetState = true } }
    BoxWithConstraints {
        val width = if (maxWidth > maxHeight) minOf(300.dp, maxWidth / 2) else minOf(280.dp, maxWidth)
        AnimatedVisibility(visibleState = appear, enter = fadeIn() + slideInHorizontally { it / 3 }) {
            Box(
                modifier = Modifier
                    .width(width)
                    .cardGestures(card.number, onDrag = { offset = it }, onTap = onTap, onClose = onClose),
            ) {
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
                            .sportsCardBackground(gameSides, league, settings.cardDesign)
                            .border(1.dp, Color.White.copy(alpha = 0.14f), CardShape)
                            .clearAndSetSemantics {
                                contentDescription = spoken
                                liveRegion = LiveRegionMode.Polite
                                role = Role.Button
                                // Only a card with a channel to go to says Watch.
                                onClick(label = watch.takeIf { card.hasChannel }) { onTap(); true }
                            }
                            .padding(horizontal = NuvioTokens.Space.s10, vertical = NuvioTokens.Space.s8),
                        verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s6),
                    ) {
                        CardHead(text, ::team)
                        Row(horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8), verticalAlignment = Alignment.CenterVertically) {
                            team(text.about)?.let { TeamLogo(it, 28.dp) }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s2)) {
                                Text(text.title, style = cardStyle(14, FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                text.body?.let { Text(it, style = cardStyle(12, FontWeight.Medium), maxLines = 2, overflow = TextOverflow.Ellipsis) }
                                text.small?.let { Text(it, style = cardStyle(11, FontWeight.Medium).copy(color = CardSoftText), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                if (offChannels) {
                                    Text(offChannelsText, style = cardStyle(11, FontWeight.Medium).copy(color = CardSoftText), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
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

/** The teams with their scores and the clock between them; a race's name. Leaves room for the close button. */
@Composable
private fun CardHead(text: CardText, team: (String?) -> TeamInfo?) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(end = 26.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s6),
    ) {
        if (text.sides.size == 2) {
            val (first, second) = text.sides
            TeamLogo(team(first.teamId), 22.dp)
            Text(first.line(scoreFirst = false), style = cardStyle(14, FontWeight.Bold), maxLines = 1)
            Text(
                text.clock ?: "-",
                style = cardStyle(11, FontWeight.SemiBold).copy(color = CardSoftText, textAlign = TextAlign.Center),
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            Text(second.line(scoreFirst = true), style = cardStyle(14, FontWeight.Bold), maxLines = 1)
            TeamLogo(team(second.teamId), 22.dp)
        } else {
            Text(text.names, style = cardStyle(14, FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
    }
}

private fun CardSide.line(scoreFirst: Boolean): String = when {
    score == null -> label
    scoreFirst -> "$score $label"
    else -> "$label $score"
}

@Composable
private fun cardStyle(size: Int, weight: FontWeight): TextStyle =
    MaterialTheme.typography.labelLarge.copy(fontSize = size.sp, lineHeight = (size + 3).sp, fontWeight = weight, color = Color.White)

/**
 * Tap, and a swipe sideways or up to close. Every touch that begins on the card is used up here, so
 * the player under it doesn't also zap, seek or change the brightness.
 */
@Composable
private fun Modifier.cardGestures(key: Any, onDrag: (Offset) -> Unit, onTap: () -> Unit, onClose: () -> Unit): Modifier {
    val drag by rememberUpdatedState(onDrag)
    val tap by rememberUpdatedState(onTap)
    val close by rememberUpdatedState(onClose)
    return pointerInput(key) {
        val sideways = 56.dp.toPx()
        val up = 32.dp.toPx()
        awaitEachGesture {
            // The close button has used up its own touches already.
            val down = awaitFirstDown()
            down.consume()
            var moved = Offset.Zero
            var dragging = false
            var lifted = false
            var closing = false
            try {
                while (!lifted) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    moved = change.position - down.position
                    if (moved.getDistance() > viewConfiguration.touchSlop) dragging = true
                    // Down doesn't close, so the card doesn't follow there.
                    if (dragging) drag(Offset(moved.x, minOf(moved.y, 0f)))
                    lifted = !change.pressed
                    change.consume()
                }
                closing = lifted && dragging && (abs(moved.x) >= sideways || moved.y <= -up)
            } finally {
                if (!closing) drag(Offset.Zero)
            }
            if (closing) close() else if (lifted && !dragging) tap()
        }
    }
}

// ------------------------------------------------------------------ the words

@Composable
private fun neutralText(card: SpoilerFreeCard, homeFirst: Boolean): CardText {
    val teams = listOfNotNull(card.away, card.home).let { if (homeFirst) it.reversed() else it }
    return CardText(
        names = if (teams.size == 2) teams.joinToString(" - ") { it.name } else card.title,
        sides = teams.map { CardSide(it.id, it.abbr.ifBlank { it.name }, null) },
        title = stringResource(if (card.kind == SpoilerFreeKind.START) Res.string.sports_cards_word_start else Res.string.sports_cards_something_happened),
    )
}

@Composable
private fun fullText(event: CardEvent, homeFirst: Boolean): CardText {
    val game = event.game
    val teams = game.teams.let { if (homeFirst) it.reversed() else it }
    val aPlay = event.kind == CardKind.SCORE || event.kind == CardKind.BIG_PLAY
    val about = if (aPlay) cardPlayTeam(event) else null
    val what = cardPlayTitle(event)?.let { stringResource(it.kind.resource()) } ?: wordText(event)
    val lead = cardLead(game)?.let { leadText(it) }
    val names = if (teams.size == 2) teams.joinToString(" - ") { it.name } else game.title
    // Football: whose ball it is and the down, written as the feed writes it everywhere else in the app.
    val ball = cardBallTeam(game)?.let { stringResource(Res.string.sports_cards_ball, it.abbr.ifBlank { it.name }) }
    return CardText(
        names = names,
        sides = teams.map { CardSide(it.id, it.abbr.ifBlank { it.name }, it.score) },
        title = listOfNotNull(what, about?.name).joinToString(" · "),
        about = about?.id,
        // Over: the result is the news. Before that, the feed's own sentence about the play.
        body = if (event.kind == CardKind.FINAL) lead else event.play?.text?.trim()?.ifBlank { null },
        small = if (event.kind == CardKind.FINAL) null else listOfNotNull(ball, game.down?.let(::downText), lead).joinToString(" · ").ifBlank { null },
        // A final card's title says it already.
        clock = if (event.kind == CardKind.FINAL) null else cardPeriodLine(game)?.let { periodText(it) },
    )
}

/** "2nd & 7 at CHI 38". */
private fun downText(down: CardDown): String {
    val count = listOf("1st", "2nd", "3rd", "4th").getOrNull(down.down - 1) ?: return ""
    val spot = down.spotYard?.let { yard -> " at " + listOfNotNull(down.spotAbbr, yard.toString()).joinToString(" ") }.orEmpty()
    return "$count & ${down.distance ?: "Goal"}$spot"
}

@Composable
private fun leadText(lead: CardLead): String = when (lead.kind) {
    CardLeadKind.LEAD -> stringResource(Res.string.sports_cards_lead, lead.teamName.orEmpty(), lead.high, lead.low)
    CardLeadKind.FINAL_WIN -> stringResource(Res.string.sports_cards_win, lead.teamName.orEmpty(), lead.high, lead.low)
    CardLeadKind.TIED, CardLeadKind.FINAL_TIED -> stringResource(Res.string.sports_cards_tied, lead.high, lead.low)
}

/** "Q4 3:48", "2OT 1:12", "Top 5", "52'", "End of Q3". */
@Composable
private fun periodText(line: PeriodLine): String {
    val number = line.number ?: 0
    val period = when (line.kind) {
        PeriodKind.QUARTER -> "Q$number"
        PeriodKind.HALF -> "H$number"
        PeriodKind.PERIOD -> "P$number"
        PeriodKind.OVERTIME -> if (number > 1) "${number}OT" else "OT"
        PeriodKind.INNING -> number.toString()
        PeriodKind.CLOCK -> return line.clock.orEmpty()
        PeriodKind.FINAL -> return stringResource(Res.string.livetv_sports_final)
    }
    return when (line.phase) {
        CardPhase.HALFTIME -> stringResource(Res.string.livetv_sports_half_time)
        CardPhase.SHOOTOUT -> stringResource(Res.string.sports_cards_shootout)
        CardPhase.PERIOD_OVER -> stringResource(Res.string.sports_cards_period_end, period)
        CardPhase.INNING_TOP -> stringResource(Res.string.sports_cards_inning_top, period)
        CardPhase.INNING_MIDDLE -> stringResource(Res.string.sports_cards_inning_middle, period)
        CardPhase.INNING_BOTTOM -> stringResource(Res.string.sports_cards_inning_bottom, period)
        CardPhase.IN_PLAY -> listOfNotNull(period, line.clock).joinToString(" ")
    }
}

private fun PlayTitleKind.resource(): StringResource = when (this) {
    PlayTitleKind.TOUCHDOWN -> Res.string.sports_cards_word_touchdown
    PlayTitleKind.FIELD_GOAL -> Res.string.sports_cards_word_field_goal
    PlayTitleKind.GOAL -> Res.string.sports_cards_word_goal
    PlayTitleKind.THREE -> Res.string.sports_cards_word_three
    PlayTitleKind.TWO -> Res.string.sports_cards_word_two
    PlayTitleKind.FREE_THROW -> Res.string.sports_cards_word_free_throw
    PlayTitleKind.SCORE -> Res.string.sports_cards_word_score
}

/** The event's word; a long catch or run with its yards when they're known. */
@Composable
private fun wordText(event: CardEvent): String {
    val yards = event.yards
    return when {
        yards != null && event.word == CardWord.LONG_CATCH -> stringResource(Res.string.sports_cards_yards_catch, yards)
        yards != null && event.word == CardWord.LONG_RUN -> stringResource(Res.string.sports_cards_yards_run, yards)
        else -> stringResource(event.word.resource())
    }
}

private fun CardWord.resource(): StringResource = when (this) {
    CardWord.START -> Res.string.sports_cards_word_start
    CardWord.FINAL -> Res.string.livetv_sports_final
    CardWord.TOUCHDOWN -> Res.string.sports_cards_word_touchdown
    CardWord.FIELD_GOAL -> Res.string.sports_cards_word_field_goal
    CardWord.GOAL -> Res.string.sports_cards_word_goal
    CardWord.SCORE -> Res.string.sports_cards_word_score
    CardWord.INTERCEPTION -> Res.string.sports_cards_word_interception
    CardWord.FUMBLE -> Res.string.sports_cards_word_fumble
    CardWord.SACK -> Res.string.sports_cards_word_sack
    CardWord.LONG_CATCH -> Res.string.sports_cards_word_long_catch
    CardWord.LONG_RUN -> Res.string.sports_cards_word_long_run
    CardWord.FOURTH_CONVERTED -> Res.string.sports_cards_word_fourth_converted
    CardWord.FOURTH_STOPPED -> Res.string.sports_cards_word_fourth_stopped
    CardWord.PASS_COMPLETE -> Res.string.sports_cards_word_pass_complete
    CardWord.PASS_INCOMPLETE -> Res.string.sports_cards_word_pass_incomplete
    CardWord.RUN -> Res.string.sports_cards_word_run
    CardWord.PUNT -> Res.string.sports_cards_word_punt
    CardWord.KICKOFF -> Res.string.sports_cards_word_kickoff
    CardWord.PENALTY -> Res.string.sports_cards_word_penalty
    CardWord.FIELD_GOAL_MISSED -> Res.string.sports_cards_word_field_goal_missed
    CardWord.OTHER_PLAY -> Res.string.sports_cards_word_play
    CardWord.NBA_THREE -> Res.string.sports_cards_word_three
    CardWord.NBA_DUNK -> Res.string.sports_cards_word_dunk
    CardWord.NBA_LEAD_CHANGE -> Res.string.sports_cards_word_lead_change
    CardWord.NBA_TIE -> Res.string.sports_cards_word_tie
    CardWord.NBA_BUZZER_BEATER -> Res.string.sports_cards_word_buzzer_beater
    CardWord.NBA_BASKET -> Res.string.sports_cards_word_basket
    CardWord.NBA_CLUTCH -> Res.string.sports_cards_word_clutch
    CardWord.DOUBLE -> Res.string.sports_cards_word_double
    CardWord.TRIPLE -> Res.string.sports_cards_word_triple
    CardWord.SINGLE -> Res.string.sports_cards_word_single
    CardWord.BALL_IN_PLAY -> Res.string.sports_cards_word_ball_in_play
    CardWord.HOCKEY_LATE_SHOT -> Res.string.sports_cards_word_late_shot
    CardWord.HOCKEY_PENALTY_SHOT -> Res.string.sports_cards_word_penalty_shot
    CardWord.HOCKEY_SHOT -> Res.string.sports_cards_word_shot_on_goal
    CardWord.PENALTY_SAVED -> Res.string.sports_cards_word_penalty_saved
    CardWord.PENALTY_MISSED -> Res.string.sports_cards_word_penalty_missed
    CardWord.SHOT_SAVED_IN_BOX -> Res.string.sports_cards_word_shot_saved
    CardWord.SHOT_ON_TARGET -> Res.string.sports_cards_word_shot_on_target
    CardWord.SHOT_OFF_TARGET -> Res.string.sports_cards_word_shot_off_target
    CardWord.SHOT_BLOCKED -> Res.string.sports_cards_word_shot_blocked
}
