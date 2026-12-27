package com.nuvio.app.features.livetv.sports.cards

import com.nuvio.app.features.livetv.sports.Sport
import com.nuvio.app.features.livetv.sports.SportsCatalog
import kotlin.math.abs

/*
 * The order in which Follow the action takes the leagues. Four leagues and all of soccer have a key of their own; every
 * other league goes under its sport's.
 */

private const val SOCCER_KEY = "soccer"

private val LEAGUE_KEYS: Map<String, String> = mapOf(
    "football/nfl" to "nfl",
    "football/college-football" to "college-football",
    "basketball/nba" to "nba",
    "hockey/nhl" to "nhl"
)

/** The sports after the leagues with a key of their own, by key. Fights, golf, tennis and the like never have a game to follow: they are "other". */
private val SPORT_KEYS: Map<String, Sport> = linkedMapOf(
    "american-football" to Sport.AMERICAN_FOOTBALL,
    "basketball" to Sport.BASKETBALL,
    "hockey" to Sport.HOCKEY,
    "baseball" to Sport.BASEBALL,
    "rugby" to Sport.RUGBY,
    "racing" to Sport.RACING,
    "cricket" to Sport.CRICKET,
    "aussie-rules" to Sport.AUSSIE_RULES,
    "volleyball" to Sport.VOLLEYBALL,
    "lacrosse" to Sport.LACROSSE,
    "gaelic" to Sport.GAELIC,
    "netball" to Sport.NETBALL,
    "handball" to Sport.HANDBALL,
    "other" to Sport.OTHER
)

private val KEY_OF_SPORT: Map<Sport, String> = SPORT_KEYS.entries.associate { (key, sport) -> sport to key } + (Sport.FOOTBALL to SOCCER_KEY)

/** Every key, first first. */
internal val FOLLOW_ORDER_DEFAULT: List<String> = listOf("nfl", "college-football", "nba", "nhl", SOCCER_KEY) + SPORT_KEYS.keys

internal fun followOrderKey(leagueId: String): String =
    LEAGUE_KEYS[leagueId]
        ?: SOCCER_KEY.takeIf { leagueId.startsWith("soccer/") }
        ?: SportsCatalog.league(leagueId)?.sport?.let(KEY_OF_SPORT::get)
        ?: "other"

/** For its name on a page: the league a key stands for alone, else null ([followOrderSport] then says which sport it is). */
internal fun followOrderLeague(key: String): String? = LEAGUE_KEYS.entries.firstOrNull { it.value == key }?.key

internal fun followOrderSport(key: String): Sport? = if (key == SOCCER_KEY) Sport.FOOTBALL else SPORT_KEYS[key]

/** The saved keys that exist, then the missing ones in the default order, none twice. */
internal fun followOrder(saved: List<String>): List<String> = (saved.filter { it in FOLLOW_ORDER_DEFAULT } + FOLLOW_ORDER_DEFAULT).distinct()

// ---- Which game of a league ----

/** Up to this margin a game is close, from [blowout] on it is decided. */
private class Margins(val close: Int, val blowout: Int)

private val FOOTBALL_MARGINS = Margins(close = 8, blowout = 17)
private val BASKETBALL_MARGINS = Margins(close = 5, blowout = 20)
private val HOCKEY_MARGINS = Margins(close = 1, blowout = 4)
private val SOCCER_MARGINS = Margins(close = 1, blowout = 3)
private val BASEBALL_MARGINS = Margins(close = 2, blowout = 6)

private const val SOCCER_LATE_FROM_MINUTE = 70

/** The 7th of 9 innings; as many before the last one in a shorter game. */
private const val BASEBALL_LATE_INNINGS_BEFORE_LAST = 2

/** How much there is to see, best first. */
internal enum class FollowCloseness { CLOSE_AND_LATE, CLOSE, OTHER, BLOWOUT }

/** A game without a score or a period (soccer: a minute) is [FollowCloseness.OTHER], like every sport without margins here. */
internal fun followCloseness(game: CardGame): FollowCloseness {
    val away = game.away?.score ?: return FollowCloseness.OTHER
    val home = game.home?.score ?: return FollowCloseness.OTHER
    val margins = when (game.sportKey) {
        "football" -> FOOTBALL_MARGINS
        "basketball" -> BASKETBALL_MARGINS
        "hockey", "hockeytech" -> HOCKEY_MARGINS
        "soccer" -> SOCCER_MARGINS
        "baseball" -> BASEBALL_MARGINS
        else -> return FollowCloseness.OTHER
    }
    val late = when (game.sportKey) {
        "soccer" -> (game.clockSeconds ?: return FollowCloseness.OTHER) >= SOCCER_LATE_FROM_MINUTE * 60
        "baseball" -> (game.period ?: return FollowCloseness.OTHER) >= regularInnings(game.leagueId) - BASEBALL_LATE_INNINGS_BEFORE_LAST
        "hockeytech" -> (game.period ?: return FollowCloseness.OTHER) >= 3
        else -> (game.period ?: return FollowCloseness.OTHER) >= cardRegulationPeriods(game.leagueId)
    }
    val margin = abs(away - home)
    return when {
        margin >= margins.blowout -> FollowCloseness.BLOWOUT
        margin > margins.close -> FollowCloseness.OTHER
        late -> FollowCloseness.CLOSE_AND_LATE
        else -> FollowCloseness.CLOSE
    }
}

/** The viewer's order of the leagues ([keys], complete, see [followOrder]) and whose games come before all others. */
internal class FollowRank(keys: List<String> = FOLLOW_ORDER_DEFAULT, val isFollowed: (CardGame) -> Boolean = { false }) {
    private val places: Map<String, Int> = keys.withIndex().associate { (place, key) -> key to place }

    fun place(leagueId: String): Int = places[followOrderKey(leagueId)] ?: places.size
}
