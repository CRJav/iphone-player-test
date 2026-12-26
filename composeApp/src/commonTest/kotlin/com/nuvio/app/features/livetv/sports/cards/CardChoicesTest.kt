package com.nuvio.app.features.livetv.sports.cards

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CardChoicesTest {

    private val nfl = "football/nfl"
    private val nba = "basketball/nba"

    private fun game(id: String = "g", league: String = nfl, state: CardGameState = CardGameState.LIVE, away: String = "1", home: String = "2") =
        CardGame(
            id = id, leagueId = league, state = state, startMs = 0L,
            away = CardTeam(away, "Away", "AWY", 0), home = CardTeam(home, "Home", "HOM", 0)
        )

    private fun event(kind: CardKind, word: CardWord, game: CardGame = game(), at: Long = 0L) = CardEvent(kind, word, game, at)

    // ---- The choice of a league ----

    @Test
    fun withNothingChosenOnlyFollowedTeamsMakeCards() {
        assertEquals(LeagueCardChoice(FollowedCards.BIG, OtherCards.NONE), LeagueCardChoice())
        assertEquals(CardMode.BIG_PLAYS, cardModeFor(nfl, true, followedGame = true, choices = emptyMap()))
        assertEquals(CardMode.NONE, cardModeFor(nfl, true, followedGame = false, choices = emptyMap()))
    }

    @Test
    fun withTheMasterSwitchOffNothingMakesACard() {
        val all = mapOf(nfl to LeagueCardChoice(FollowedCards.ALL, OtherCards.BIG))
        assertEquals(CardMode.NONE, cardModeFor(nfl, false, followedGame = true, choices = all))
        assertEquals(CardMode.NONE, cardModeFor(nfl, false, followedGame = false, choices = all))
    }

    @Test
    fun everyLevelHasItsMode() {
        fun followed(level: FollowedCards) = cardModeFor(nfl, true, true, mapOf(nfl to LeagueCardChoice(followed = level)))
        fun other(level: OtherCards) = cardModeFor(nfl, true, false, mapOf(nfl to LeagueCardChoice(other = level)))
        assertEquals(CardMode.EVERY_PLAY, followed(FollowedCards.ALL))
        assertEquals(CardMode.BIG_PLAYS, followed(FollowedCards.BIG))
        assertEquals(CardMode.SCORES_ONLY, followed(FollowedCards.SCORES))
        assertEquals(CardMode.NONE, followed(FollowedCards.NONE))
        assertEquals(CardMode.BIG_PLAYS, other(OtherCards.BIG))
        assertEquals(CardMode.SCORES_ONLY, other(OtherCards.SCORES))
        assertEquals(CardMode.NONE, other(OtherCards.NONE))
    }

    @Test
    fun aLeagueWithoutBigPlaysMakesScoresOnly() {
        assertEquals(CardMode.SCORES_ONLY, cardModeFor("racing/f1", true, true, emptyMap()))
        assertEquals(CardMode.SCORES_ONLY, cardModeFor("racing/f1", true, false, mapOf("racing/f1" to LeagueCardChoice(other = OtherCards.BIG))))
        assertEquals(CardMode.NONE, cardModeFor("racing/f1", true, false, emptyMap()))
    }

    @Test
    fun oneChoiceCoversEverySoccerLeague() {
        assertEquals(SOCCER_CHOICE_KEY, cardChoiceKey("soccer/eng.1"))
        assertEquals(nfl, cardChoiceKey(nfl))
        val choices = mapOf(SOCCER_CHOICE_KEY to LeagueCardChoice(other = OtherCards.SCORES))
        assertEquals(CardMode.SCORES_ONLY, cardModeFor("soccer/eng.1", true, false, choices))
        assertEquals(CardMode.SCORES_ONLY, cardModeFor("soccer/esp.1", true, false, choices))
    }

    @Test
    fun theWordingFollowsTheSport() {
        assertEquals(CardChoiceWording.FOOTBALL, cardChoiceWording("football/college-football"))
        assertEquals(CardChoiceWording.BASKETBALL, cardChoiceWording(nba))
        assertEquals(CardChoiceWording.BASEBALL, cardChoiceWording("baseball/mlb"))
        assertEquals(CardChoiceWording.HOCKEY, cardChoiceWording("hockey/nhl"))
        assertEquals(CardChoiceWording.SOCCER, cardChoiceWording(SOCCER_CHOICE_KEY))
        assertNull(cardChoiceWording("racing/f1"))
    }

    // ---- Kept as text ----

    @Test
    fun everyChoiceComesBackFromItsText() {
        for (followed in FollowedCards.entries) for (other in OtherCards.entries) {
            val choice = LeagueCardChoice(followed, other)
            assertEquals(choice, decodeCardChoice(encodeCardChoice(choice)))
        }
        assertEquals("ALL|SCORES", encodeCardChoice(LeagueCardChoice(FollowedCards.ALL, OtherCards.SCORES)))
    }

    @Test
    fun aMissingOrUnknownPartIsItsDefault() {
        assertEquals(LeagueCardChoice(), decodeCardChoice(null))
        assertEquals(LeagueCardChoice(), decodeCardChoice(""))
        assertEquals(LeagueCardChoice(followed = FollowedCards.NONE), decodeCardChoice("NONE"))
        assertEquals(LeagueCardChoice(other = OtherCards.SCORES), decodeCardChoice("WHAT|SCORES"))
    }

    // ---- What a mode allows ----

    @Test
    fun modesAndTheirCards() {
        val scores = listOf(event(CardKind.START, CardWord.START), event(CardKind.SCORE, CardWord.TOUCHDOWN), event(CardKind.FINAL, CardWord.FINAL))
        val big = listOf(event(CardKind.BIG_PLAY, CardWord.SACK), event(CardKind.BIG_PLAY, CardWord.FOURTH_STOPPED))
        val plain = listOf(event(CardKind.BIG_PLAY, CardWord.PASS_COMPLETE))
        val all = scores + big + plain
        fun allowed(mode: CardMode) = all.filter { cardModeAllows(mode, it) }
        assertEquals(emptyList(), allowed(CardMode.NONE))
        assertEquals(scores, allowed(CardMode.SCORES_ONLY))
        assertEquals(scores + big, allowed(CardMode.BIG_PLAYS))
        assertEquals(all, allowed(CardMode.EVERY_PLAY))
    }

    // ---- Which games cost a request ----

    private val bigForAll = mapOf(nfl to LeagueCardChoice(other = OtherCards.BIG))

    private fun modes(
        games: List<CardGame> = listOf(game("a")), master: Boolean = true, followedTeam: String? = null,
        choices: Map<String, LeagueCardChoice> = bigForAll, followLeagues: Set<String> = emptySet(), playing: String? = null, bigWhileFollowing: Boolean = false
    ) = playListModes(games, master, { league, team -> league == nfl && team == followedTeam }, choices, followLeagues, playing, bigWhileFollowing)

    @Test
    fun aLiveGameWithBigPlaysIsRead() {
        assertEquals(mapOf("a" to CardMode.BIG_PLAYS), modes())
        assertEquals(emptyMap(), modes(choices = emptyMap())) // another game, nothing chosen
        assertEquals(mapOf("a" to CardMode.BIG_PLAYS), modes(choices = emptyMap(), followedTeam = "2"))
        val every = mapOf(nfl to LeagueCardChoice(FollowedCards.ALL, OtherCards.SCORES))
        val games = listOf(game("a"), game("b", away = "3", home = "4"))
        assertEquals(mapOf("a" to CardMode.EVERY_PLAY), modes(games, followedTeam = "1", choices = every))
    }

    @Test
    fun noRequestForAGameThatWouldMakeNoPlayCard() {
        assertEquals(emptyMap(), modes(master = false))
        assertEquals(emptyMap(), modes(playing = "a"))
        assertEquals(emptyMap(), modes(listOf(game("a", state = CardGameState.FINISHED))))
        assertEquals(emptyMap(), modes(listOf(game("a", state = CardGameState.SCHEDULED))))
        assertEquals(emptyMap(), modes(listOf(game("r", league = "rugby/1")), choices = mapOf("rugby/1" to LeagueCardChoice(other = OtherCards.BIG))))
    }

    @Test
    fun aLeagueFollowRunsIsReadOnlyWithBigPlaysWhileFollowing() {
        assertEquals(emptyMap(), modes(followLeagues = setOf(nfl)))
        assertEquals(mapOf("a" to CardMode.BIG_PLAYS), modes(followLeagues = setOf(nfl), bigWhileFollowing = true))
        assertEquals(emptyMap(), modes(followLeagues = setOf(nfl), bigWhileFollowing = true, playing = "a"))
    }

    // ---- One card for one basket ----

    @Test
    fun thePlayListReplacesTheScoreCardOfTheNbaOnly() {
        val basket = event(CardKind.SCORE, CardWord.SCORE, game(league = nba))
        assertTrue(scoreCardCoveredByPlays(CardMode.BIG_PLAYS, basket, true))
        assertFalse(scoreCardCoveredByPlays(CardMode.BIG_PLAYS, basket, false))
        assertFalse(scoreCardCoveredByPlays(CardMode.SCORES_ONLY, basket, true))
        assertFalse(scoreCardCoveredByPlays(CardMode.BIG_PLAYS, event(CardKind.FINAL, CardWord.FINAL, game(league = nba)), true))
        assertFalse(scoreCardCoveredByPlays(CardMode.BIG_PLAYS, event(CardKind.SCORE, CardWord.TOUCHDOWN), true))
    }

    @Test
    fun aPlayListCountsAsReadOnceRecordedAndNotHeldBack() {
        assertTrue(playListIsRead(followRunsLeague = false, bigPlaysWhileFollowing = false, gameRecorded = true, inBackoff = false))
        assertTrue(playListIsRead(followRunsLeague = true, bigPlaysWhileFollowing = true, gameRecorded = true, inBackoff = false))
        assertFalse(playListIsRead(followRunsLeague = true, bigPlaysWhileFollowing = false, gameRecorded = true, inBackoff = false))
        assertFalse(playListIsRead(followRunsLeague = false, bigPlaysWhileFollowing = false, gameRecorded = false, inBackoff = false))
        assertFalse(playListIsRead(followRunsLeague = false, bigPlaysWhileFollowing = false, gameRecorded = true, inBackoff = true))
    }

    @Test
    fun aGameThatEndedSinceItsLastReadGetsOneMoreRoundAsLive() {
        val over = CardGameState.FINISHED
        val games = listOf(game("live"), game("read", state = over), game("unread", state = over))
        assertEquals(listOf(game("read")), playListLastRound(games, setOf("live", "read")))
    }

    @Test
    fun aGameLeftAfterWatchingItIsRecordedAfresh() {
        val states = mapOf(
            "watched" to CardGameState.LIVE, "live" to CardGameState.LIVE, "done" to CardGameState.FINISHED, "off" to CardGameState.NONE
        )
        assertEquals(setOf("live", "done"), playListIdsToKeep(states.keys + "gone", { states[it] }, setOf("live")))
    }

    @Test
    fun aHeldScoreCardCoversThePlayCardsOfItsBasket() {
        val held = 1_000_000L
        fun covered(word: CardWord, at: Long = held + 30_000L, id: String = "n") =
            playCardCoveredByHeldScore(event(CardKind.BIG_PLAY, word, game(id, nba), at), "n", held)
        assertTrue(covered(CardWord.NBA_CLUTCH))
        assertTrue(covered(CardWord.NBA_THREE, at = held - HELD_DUPLICATE_WINDOW_MS))
        assertFalse(covered(CardWord.NBA_THREE, at = held + HELD_DUPLICATE_WINDOW_MS + 1))
        assertFalse(covered(CardWord.NBA_BASKET))
        assertFalse(covered(CardWord.NBA_CLUTCH, id = "other"))
        assertFalse(playCardCoveredByHeldScore(event(CardKind.SCORE, CardWord.SCORE, game("n", nba), held), "n", held))
    }
}
