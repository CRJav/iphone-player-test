package com.nuvio.app.features.livetv.sports.cards

import com.nuvio.app.features.livetv.sports.ChannelMatch
import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.SportsFollows

/* Which leagues the card engine asks to keep fresh, when their scores may be trusted, and which games a channel may carry. */

/** A league is read often from this long before a game of it starts. */
internal const val CARD_LEAGUE_AHEAD_MS: Long = 60 * 60_000L

/** The most leagues read often for Follow the action alone (each is about 3 requests a minute); with nothing followed it could be every league. */
internal const val FOLLOW_LEAGUES_MAX: Int = 10

/** Live, starting within the hour, or due to have started within the last one. */
internal fun cardGameNear(event: SportsEvent, nowMs: Long): Boolean = event.state == GameState.LIVE ||
    (event.state == GameState.PRE && event.hasTime && event.startMs in (nowMs - CARD_LEAGUE_AHEAD_MS)..(nowMs + CARD_LEAGUE_AHEAD_MS))

/** A game of a team you follow. A race has no teams: there it is the league that is followed or has its button in the top bar. */
internal fun cardGameIsFollowed(leagueId: String, teamIds: List<String>, follows: SportsFollows): Boolean =
    if (teamIds.isEmpty()) leagueId in follows.leagues || leagueId in follows.pins
    else teamIds.any { follows.followsTeam(leagueId, it) }

internal fun cardGameIsFollowed(game: CardGame, follows: SportsFollows): Boolean =
    cardGameIsFollowed(game.leagueId, game.teams.map { it.id }, follows)

/**
 * The leagues worth reading often: one with a game near ([cardGameNear]) that would make a card under the choices, or
 * that Follow the action runs. Never a hidden one. Of the ones only Follow wants, at most [FOLLOW_LEAGUES_MAX]: first those of
 * the games on screen ([onScreen]), then those with a followed game. Then those with a game on or about to start, by the
 * viewer's order ([place]), and the ones already read ([readNow]) before others of the same place.
 */
internal fun cardLeaguesToRead(
    events: List<SportsEvent>,
    nowMs: Long,
    master: Boolean,
    choices: Map<String, LeagueCardChoice>,
    hiddenLeagueIds: Set<String>,
    follows: SportsFollows,
    followLeagueIds: Set<String>,
    readNow: Set<String> = emptySet(),
    onScreen: Set<String> = emptySet(),
    place: (leagueId: String) -> Int = { 0 }
): Set<String> {
    val result = LinkedHashSet<String>()
    // Only Follow wants these.
    val followOnly = LinkedHashMap<String, NearGames>()
    if (!master && followLeagueIds.isEmpty()) return result
    for (event in events) {
        val league = event.leagueId
        if (league in result || league in hiddenLeagueIds || !cardGameNear(event, nowMs)) continue
        val racing = league.startsWith("racing/")
        if (!racing && event.sides.size != 2) continue
        val followed = cardGameIsFollowed(league, if (racing) emptyList() else event.sides.map { it.team.id }, follows)
        val makesCards = cardModeFor(league, master, followed, choices) != CardMode.NONE
        if (makesCards) {
            result += league
        } else if (league in followLeagueIds) {
            val games = followOnly.getOrPut(league) { NearGames() }
            if (followed) games.followed = true
            if (event.state == GameState.LIVE) games.live = true
            if (event.state == GameState.LIVE || event.startMs - nowMs <= GAME_PLAY_LEAD_MS) games.soon = true
        }
    }
    result += followOnly.entries.filter { it.key !in result }.sortedWith(
        compareByDescending<Map.Entry<String, NearGames>> { it.key in onScreen }
            .thenByDescending { it.value.followed }
            .thenByDescending { it.value.soon }
            .thenBy { place(it.key) }
            .thenByDescending { (if (it.key in readNow) 2 else 0) + (if (it.value.live) 1 else 0) }
    ).take(FOLLOW_LEAGUES_MAX).map { it.key }
    return result
}

/** What a league's near games are like. [soon]: on, or starting any moment. */
private class NearGames(var followed: Boolean = false, var live: Boolean = false, var soon: Boolean = false)

/**
 * When the scores of a league may be compared. The app keeps every league, but one nobody looks at is up to 45 minutes
 * old: comparing its first real read with that would make cards of goals long past. So a league counts from the first
 * read made after it was asked for, and starts afresh after a long gap. Use from one thread.
 */
internal class LeagueFreshness {
    private class Seen(var since: Long, var lastRead: Long = 0L, var ready: Boolean = false)

    /** [ready]: leagues to compare now; [restarted]: those of them whose recorded games must be forgotten first. */
    data class Step(val ready: Set<String>, val restarted: Set<String>)

    private val seen = HashMap<String, Seen>()

    /** [readAt]: when a league's scores were last read, 0 for never. */
    fun update(leagueIds: Set<String>, nowMs: Long, readAt: (String) -> Long): Step {
        seen.keys.retainAll(leagueIds)
        val ready = HashSet<String>()
        val restarted = HashSet<String>()
        for (id in leagueIds) {
            val at = readAt(id)
            val league = seen.getOrPut(id) { Seen(nowMs - JUST_READ_MS) }
            if (league.ready && at - league.lastRead > MAX_GAP_MS) {
                league.ready = false
                league.since = at
            }
            // The read is stamped a moment before its games reach the list of all games.
            if (!league.ready && at >= league.since && nowMs - at >= SETTLE_MS) {
                league.ready = true
                restarted += id
            }
            if (league.ready) {
                league.lastRead = at
                ready += id
            }
        }
        return Step(ready, restarted)
    }

    fun isReady(leagueId: String): Boolean = seen[leagueId]?.ready == true

    fun clear() = seen.clear()

    companion object {
        /** A read this recent is as good as a new one. */
        const val JUST_READ_MS: Long = 20_000L
        const val SETTLE_MS: Long = 3_000L
        const val MAX_GAP_MS: Long = 10 * 60_000L
    }
}

/** Every game on now ([isOn]) that [channelKey] is sure to be able to show. More than one: which of them is on screen is a guess. */
internal fun gamesOnChannel(channelKey: String, matches: Map<String, List<ChannelMatch>>, isOn: (gameId: String) -> Boolean): Set<String> =
    matches.entries.asSequence()
        .filter { (id, list) -> list.any { it.sure && it.channel.key == channelKey } && isOn(id) }
        .mapTo(HashSet()) { it.key }

/** [cardDelayMs], and the delay too for any other game the watched channel may be showing. */
internal fun cardDelayOnChannel(
    scoreDelayMs: Long,
    liveChannelPlaying: Boolean,
    watchedGameId: String?,
    maybeWatched: Set<String>,
    eventGameId: String
): Long = if (liveChannelPlaying && eventGameId in maybeWatched) scoreDelayMs.coerceAtLeast(0L)
else cardDelayMs(scoreDelayMs, liveChannelPlaying, watchedGameId, eventGameId)
