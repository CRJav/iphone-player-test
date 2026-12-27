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
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString

/** What [AwayFollow] tells the viewer; a test counts them. */
internal interface AwayNotifier {
    suspend fun score(word: AwayWord, names: String, gameId: String, league: String, atMs: Long, inWindow: Boolean)
    suspend fun stayed(why: CardsNotice, gameId: String)
    suspend fun stopped(following: Boolean, gameId: String)
    suspend fun tooMany(gameId: String)
    suspend fun open(names: String, gameId: String)
}

/** The notifications while the viewer is in another app. None of them has a score, and none says who scored. */
internal object AwayNotices : AwayNotifier {
    /** One per game: its next score takes the place of the last. */
    private const val SCORE_ID = "away-score:"
    private const val NOTE_ID = "away-note"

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

    /** Switch was pressed too late for the window: this one opens the app on the game. */
    override suspend fun open(names: String, gameId: String) =
        post(SCORE_ID + gameId, getString(Res.string.sports_away_open, names).trim(), "", gameId, LiveTvClock.nowMs(), null, inWindow = false)

    private suspend fun note(text: StringResource, gameId: String) =
        post(NOTE_ID, getString(Res.string.sports_cards_follow), getString(text), gameId, LiveTvClock.nowMs(), null, inWindow = false)

    private fun post(id: String, title: String, text: String, gameId: String, atMs: Long, switchLabel: String?, inWindow: Boolean) =
        SportsLivePlatform.post(AwayNotice(id, title, text, LiveTvDeepLinks.sportsGameUrl(gameId), gameId, atMs, switchLabel, inWindow))
}
