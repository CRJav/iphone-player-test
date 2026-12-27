package com.nuvio.app.features.livetv.ui.sports

import androidx.compose.runtime.Composable
import com.nuvio.app.features.livetv.model.LiveTvClock
import com.nuvio.app.features.livetv.sports.Sport
import com.nuvio.app.features.livetv.sports.SportsCatalog
import com.nuvio.app.features.livetv.sports.SportsRepository
import com.nuvio.app.features.livetv.sports.cards.CardsNotice
import com.nuvio.app.features.livetv.sports.cards.FollowHold
import com.nuvio.app.features.livetv.sports.cards.FollowShown
import com.nuvio.app.features.livetv.sports.cards.GameName
import com.nuvio.app.features.livetv.sports.cards.ScoreCards
import com.nuvio.app.features.livetv.sports.cards.ShownCard
import com.nuvio.app.features.player.PlayerSeam
import com.nuvio.app.features.player.PlayerSeamButton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.livetv_sports_autoplay_off
import nuvio.composeapp.generated.resources.sports_cards_back
import nuvio.composeapp.generated.resources.sports_cards_follow
import nuvio.composeapp.generated.resources.sports_cards_follow_game
import nuvio.composeapp.generated.resources.sports_cards_follow_waits
import nuvio.composeapp.generated.resources.sports_cards_going
import nuvio.composeapp.generated.resources.sports_cards_going_in
import nuvio.composeapp.generated.resources.sports_cards_next
import nuvio.composeapp.generated.resources.sports_cards_notice_back_failed
import nuvio.composeapp.generated.resources.sports_cards_notice_channel_failed
import nuvio.composeapp.generated.resources.sports_cards_notice_follow_off
import nuvio.composeapp.generated.resources.sports_cards_notice_going_next
import nuvio.composeapp.generated.resources.sports_cards_notice_in_use
import nuvio.composeapp.generated.resources.sports_cards_notice_no_channel
import nuvio.composeapp.generated.resources.sports_cards_notice_no_other
import nuvio.composeapp.generated.resources.sports_cards_notice_recording
import nuvio.composeapp.generated.resources.sports_cards_notice_skipped
import nuvio.composeapp.generated.resources.sports_cards_notice_unknown
import nuvio.composeapp.generated.resources.sports_cards_notice_warn
import nuvio.composeapp.generated.resources.sports_cards_stay
import nuvio.composeapp.generated.resources.sports_cards_staying
import nuvio.composeapp.generated.resources.sports_follow_controls
import nuvio.composeapp.generated.resources.sports_follow_end
import nuvio.composeapp.generated.resources.sports_follow_in
import nuvio.composeapp.generated.resources.sports_follow_locked
import nuvio.composeapp.generated.resources.sports_follow_no_other
import nuvio.composeapp.generated.resources.sports_follow_party
import nuvio.composeapp.generated.resources.sports_follow_paused
import nuvio.composeapp.generated.resources.sports_follow_waiting
import nuvio.composeapp.generated.resources.sports_follow_why_in
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString

/**
 * Puts what the card engine shows ([ScoreCards.state]) into the open player ([PlayerSeam]): the
 * card, Follow the action's line and the buttons. No screen of its own: the pages under the player
 * aren't drawn while it's open, so nothing there could keep this going.
 */
internal object ScoreCardsOnPlayer {
    private const val WARNING_MS = 6_000L
    private const val WARNING_WAIT_MS = 20_000L

    private val scope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
    private var started = false

    /** Watch was pressed while others may use the provider's streams: said once the channel is open. */
    private val warning = MutableStateFlow<CardsNotice?>(null)
    private var warningJob: Job? = null

    /** [session]: the open player's, null without one. Another one starts with an empty line and no buttons. */
    private data class Line(val session: Int?, val follow: FollowShown?, val notice: CardsNotice?)
    private data class Buttons(val session: Int?, val following: Boolean, val staying: Boolean, val canGoBack: Boolean)

    /** Main thread. Calling it again does nothing. */
    fun start() {
        if (started) return
        started = true
        val session = PlayerSeam.state.map { if (it.open) it.session else null }.distinctUntilChanged()
        scope.launch {
            ScoreCards.state.map { it.card }.distinctUntilChanged().collect { card ->
                PlayerSeam.card.value = if (card == null) null else cardSlot(card)
            }
        }
        scope.launch {
            combine(session, ScoreCards.state, warning) { open, state, warned -> Line(open, state.follow, state.notice ?: warned) }
                .distinctUntilChanged()
                .collectLatest { line -> if (line.session != null) showLine(line) }
        }
        scope.launch {
            combine(session, ScoreCards.state) { open, state ->
                Buttons(open, state.follow != null, state.follow?.staying == true, state.canGoBack)
            }
                .distinctUntilChanged()
                .collectLatest { if (it.session != null) PlayerSeam.buttons.value = buttons(it) }
        }
    }

    /**
     * The viewer pressed Watch for [channelKey]. Call it at the press: it holds nothing up, and
     * the stream being opened doesn't count yet. With cards and Follow the action off it does nothing.
     */
    fun watchPressed(channelKey: String) {
        warningJob?.cancel()
        warning.value = null
        if (!SportsRepository.settings.value.scoreCards && ScoreCards.state.value.follow == null) return
        warningJob = scope.launch {
            val notice = ScoreCards.watchWarning(channelKey) ?: return@launch
            withTimeoutOrNull(WARNING_WAIT_MS) { PlayerSeam.state.first { it.open && it.channelKey == channelKey } } ?: return@launch
            warning.value = notice
            delay(WARNING_MS)
            warning.value = null
        }
    }

    private fun cardSlot(card: ShownCard): @Composable () -> Unit = {
        ScoreCardView(card, onTap = { ScoreCards.tapCard() }, onClose = { ScoreCards.closeCard() })
    }

    /** The next move's countdown, or why it is held. Keeps counting; the next state ends it. */
    private suspend fun showLine(line: Line) {
        val follow = line.follow
        if (line.notice != null) {
            PlayerSeam.statusLine.value = getString(line.notice.resource())
            return
        }
        if (follow == null) {
            PlayerSeam.statusLine.value = null
            return
        }
        if (follow.staying) {
            PlayerSeam.statusLine.value = getString(Res.string.sports_cards_staying)
            return
        }
        val name = follow.next?.let(::nameOf)
        val overAt = if (name != null) follow.switchAtMs ?: 0L else follow.quietOverAtMs
        val why = follow.why?.let { getString(it.resource()) }
        if (overAt == null) {
            PlayerSeam.statusLine.value = when {
                why != null -> why
                // It has only just come to its game.
                follow.game != null -> getString(Res.string.sports_cards_follow_game, nameOf(follow.game))
                else -> getString(Res.string.sports_cards_follow)
            }
            return
        }
        while (true) {
            val left = overAt - LiveTvClock.nowMs()
            val time = countdown(left)
            PlayerSeam.statusLine.value = when {
                name != null && left > 0 -> getString(Res.string.sports_cards_going_in, name, time)
                // The time is up but the player is busy (paused, a menu open): it goes as soon as it can.
                name != null -> getString(Res.string.sports_cards_going, name)
                left <= 0 -> why ?: getString(Res.string.sports_follow_waiting)
                why != null -> getString(Res.string.sports_follow_why_in, why, time)
                else -> getString(Res.string.sports_follow_in, time)
            }
            if (left <= 0) return
            // Until the shown second changes: one new text a second, for the line alone.
            delay((left - 1) % 1000 + 1)
        }
    }

    /** The player has room for three: with Follow the action on, Back takes the place of Stay. */
    private suspend fun buttons(on: Buttons): List<PlayerSeamButton> = buildList {
        if (on.canGoBack) add(PlayerSeamButton(getString(Res.string.sports_cards_back)) { ScoreCards.goBack() })
        if (on.following) {
            if (!on.canGoBack && !on.staying) add(PlayerSeamButton(getString(Res.string.sports_cards_stay)) { ScoreCards.stay() })
            add(PlayerSeamButton(getString(Res.string.sports_cards_next)) { ScoreCards.nextGame() })
            add(PlayerSeamButton(getString(Res.string.livetv_sports_autoplay_off)) { ScoreCards.stopFollow() })
        }
    }

    /** "Lakers - Celtics", in the order the app writes that sport's games; the title for a race. */
    private fun nameOf(game: GameName): String {
        val sides = SportsRepository.eventById(game.gameId)?.ordered(SportsCatalog.league(game.leagueId)?.sport ?: Sport.OTHER).orEmpty()
        return if (sides.size == 2) sides.joinToString(" - ") { it.team.name } else game.title
    }

    /** "0:48". */
    private fun countdown(ms: Long): String {
        val seconds = (ms + 999) / 1000
        return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
    }

    /** With Hide scores on, [FollowHold.CLOSE_FINISH] comes here as WAITING: its text may not say that a game is close. */
    private fun FollowHold.resource(): StringResource = when (this) {
        FollowHold.PAUSED -> Res.string.sports_follow_paused
        FollowHold.CONTROLS_OPEN -> Res.string.sports_follow_controls
        FollowHold.CONTROLS_LOCKED -> Res.string.sports_follow_locked
        FollowHold.CLOSE_FINISH -> Res.string.sports_follow_end
        FollowHold.STREAMS_IN_USE -> Res.string.sports_cards_notice_in_use
        FollowHold.STREAMS_UNKNOWN -> Res.string.sports_cards_notice_unknown
        FollowHold.RECORDING -> Res.string.sports_cards_notice_recording
        FollowHold.NO_OTHER_GAME -> Res.string.sports_follow_no_other
        // Then only a start or a score moves it.
        FollowHold.QUIET_MOVES_OFF -> Res.string.sports_cards_follow_waits
        FollowHold.AFTER_FAILURE -> Res.string.sports_cards_notice_channel_failed
        FollowHold.WATCH_PARTY -> Res.string.sports_follow_party
        FollowHold.WAITING -> Res.string.sports_follow_waiting
    }

    private fun CardsNotice.resource(): StringResource = when (this) {
        CardsNotice.STAYED_STREAMS_IN_USE -> Res.string.sports_cards_notice_in_use
        CardsNotice.STAYED_STREAMS_UNKNOWN -> Res.string.sports_cards_notice_unknown
        CardsNotice.SKIPPED_TO_OTHER_PROVIDER -> Res.string.sports_cards_notice_skipped
        CardsNotice.RECORDING_RUNNING -> Res.string.sports_cards_notice_recording
        CardsNotice.NO_OTHER_LIVE_GAME -> Res.string.sports_cards_notice_no_other
        CardsNotice.NO_CHANNEL_FOR_GAME -> Res.string.sports_cards_notice_no_channel
        CardsNotice.STAYING -> Res.string.sports_cards_staying
        CardsNotice.GOING_TO_NEXT -> Res.string.sports_cards_notice_going_next
        CardsNotice.CHANNEL_FAILED -> Res.string.sports_cards_notice_channel_failed
        CardsNotice.FOLLOW_ENDED -> Res.string.sports_cards_notice_follow_off
        CardsNotice.WARN_STREAMS_IN_USE -> Res.string.sports_cards_notice_warn
        CardsNotice.COULD_NOT_GO_BACK -> Res.string.sports_cards_notice_back_failed
    }
}
