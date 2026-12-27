package com.nuvio.app.features.livetv.sports.cards

import com.nuvio.app.features.livetv.LiveTvDeepLinks
import com.nuvio.app.features.livetv.model.LiveTvClock
import com.nuvio.app.features.livetv.sports.AwayNotice
import com.nuvio.app.features.livetv.sports.SportsLivePlatform
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_switch
import nuvio.composeapp.generated.resources.livetv_sports_alert_run
import nuvio.composeapp.generated.resources.sports_away_open
import nuvio.composeapp.generated.resources.sports_away_something
import nuvio.composeapp.generated.resources.sports_away_stopped
import nuvio.composeapp.generated.resources.sports_away_too_many
import nuvio.composeapp.generated.resources.sports_cards_follow
import nuvio.composeapp.generated.resources.sports_cards_follow_waits
import nuvio.composeapp.generated.resources.sports_cards_notice_channel_failed
import nuvio.composeapp.generated.resources.sports_cards_notice_in_use
import nuvio.composeapp.generated.resources.sports_cards_notice_no_channel
import nuvio.composeapp.generated.resources.sports_cards_notice_no_other
import nuvio.composeapp.generated.resources.sports_cards_notice_recording
import nuvio.composeapp.generated.resources.sports_cards_notice_unknown
import nuvio.composeapp.generated.resources.sports_cards_word_field_goal
import nuvio.composeapp.generated.resources.sports_cards_word_goal
import nuvio.composeapp.generated.resources.sports_cards_word_score
import nuvio.composeapp.generated.resources.sports_cards_word_touchdown
import nuvio.composeapp.generated.resources.sports_follow_controls
import nuvio.composeapp.generated.resources.sports_follow_end
import nuvio.composeapp.generated.resources.sports_follow_hour_limit
import nuvio.composeapp.generated.resources.sports_follow_locked
import nuvio.composeapp.generated.resources.sports_follow_long_away
import nuvio.composeapp.generated.resources.sports_follow_no_other
import nuvio.composeapp.generated.resources.sports_follow_party
import nuvio.composeapp.generated.resources.sports_follow_paused
import nuvio.composeapp.generated.resources.sports_follow_phone_locked
import nuvio.composeapp.generated.resources.sports_follow_waiting
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString

/** What [AwayFollow] tells the viewer; a test counts them. */
internal interface AwayNotifier {
    suspend fun score(word: AwayWord, names: String, gameId: String, league: String, atMs: Long, inWindow: Boolean)
    suspend fun stayed(why: CardsNotice, gameId: String)
    suspend fun stopped(following: Boolean, gameId: String)
    suspend fun tooMany(gameId: String)
    /** Follow the action has been held on [gameId] for a while ([AWAY_HELD_MS]). Never for the end of the game. */
    suspend fun held(why: FollowHold, gameId: String)
    suspend fun open(names: String, gameId: String)
    /** The window went to [gameId] without a press of the viewer. */
    suspend fun wentTo(names: String, league: String, gameId: String)
    /** The one of [wentTo] is not needed any more. */
    fun forgetGame()
}

/**
 * For the player's line and a notification. With Hide scores on [FollowHold.CLOSE_FINISH] comes here as WAITING
 * ([FollowRunner.told]): its text may not say that a game is close.
 */
internal val FollowHold.text: StringResource
    get() = when (this) {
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
        FollowHold.HOUR_LIMIT -> Res.string.sports_follow_hour_limit
        FollowHold.LONG_AWAY -> Res.string.sports_follow_long_away
        FollowHold.PHONE_LOCKED -> Res.string.sports_follow_phone_locked
        FollowHold.WAITING -> Res.string.sports_follow_waiting
    }

/** The notifications while the viewer is in another app. None of them has a score, and none says who scored. */
internal object AwayNotices : AwayNotifier {
    /** One per game: its next score takes the place of the last. */
    private const val SCORE_ID = "away-score:"
    private const val NOTE_ID = "away-note"
    /** One for all games: the newest takes the place of the last. */
    private const val GAME_ID = "away-game"

    /** "Goal: Newcastle - Man City". [inWindow]: Switch changes the small window, else it opens the app. */
    override suspend fun score(word: AwayWord, names: String, gameId: String, league: String, atMs: Long, inWindow: Boolean) {
        val title = when (word) {
            AwayWord.SOMETHING -> getString(Res.string.sports_away_something, names)
            AwayWord.TOUCHDOWN -> getString(Res.string.sports_cards_word_touchdown) + ": " + names
            AwayWord.FIELD_GOAL -> getString(Res.string.sports_cards_word_field_goal) + ": " + names
            AwayWord.GOAL -> getString(Res.string.sports_cards_word_goal) + ": " + names
            // The app has this word in capitals only.
            AwayWord.RUN -> getString(Res.string.livetv_sports_alert_run).lowercase().replaceFirstChar { it.uppercase() } + ": " + names
            AwayWord.SCORE -> getString(Res.string.sports_cards_word_score) + ": " + names
        }
        post(SCORE_ID + gameId, title, league, gameId, atMs, getString(Res.string.action_switch), inWindow)
    }

    /** Switch or a skip button was pressed and the window stays where it is. */
    override suspend fun stayed(why: CardsNotice, gameId: String) {
        val text = when (why) {
            CardsNotice.STAYED_STREAMS_IN_USE -> Res.string.sports_cards_notice_in_use
            CardsNotice.STAYED_STREAMS_UNKNOWN -> Res.string.sports_cards_notice_unknown
            CardsNotice.RECORDING_RUNNING -> Res.string.sports_cards_notice_recording
            CardsNotice.NO_OTHER_LIVE_GAME -> Res.string.sports_cards_notice_no_other
            else -> Res.string.sports_cards_notice_no_channel
        }
        note(text, gameId)
    }

    override suspend fun stopped(following: Boolean, gameId: String) =
        note(if (following) Res.string.sports_away_stopped else Res.string.sports_cards_notice_channel_failed, gameId)

    override suspend fun tooMany(gameId: String) = note(Res.string.sports_away_too_many, gameId)

    override suspend fun held(why: FollowHold, gameId: String) = note(why.text, gameId)

    /** Switch was pressed too late for the window: this one opens the app on the game. */
    override suspend fun open(names: String, gameId: String) =
        post(SCORE_ID + gameId, getString(Res.string.sports_away_open, names).trim(), "", gameId, LiveTvClock.nowMs(), null, inWindow = false)

    /** The teams and the league only: neither why it went there nor anything of a score, whatever Hide scores is. */
    override suspend fun wentTo(names: String, league: String, gameId: String) =
        post(GAME_ID, names, league, gameId, LiveTvClock.nowMs(), null, inWindow = false)

    override fun forgetGame() = SportsLivePlatform.remove(GAME_ID)

    private suspend fun note(text: StringResource, gameId: String) =
        post(NOTE_ID, getString(Res.string.sports_cards_follow), getString(text), gameId, LiveTvClock.nowMs(), null, inWindow = false)

    private fun post(id: String, title: String, text: String, gameId: String, atMs: Long, switchLabel: String?, inWindow: Boolean) =
        SportsLivePlatform.post(AwayNotice(id, title, text, LiveTvDeepLinks.sportsGameUrl(gameId), gameId, atMs, switchLabel, inWindow))
}
