package com.nuvio.app.features.livetv.sports.replays

import com.nuvio.app.features.livetv.data.CivilTime
import com.nuvio.app.features.livetv.data.LiveTvTimeZones
import com.nuvio.app.features.livetv.sports.GameState
import com.nuvio.app.features.livetv.sports.League
import com.nuvio.app.features.livetv.sports.Sport
import com.nuvio.app.features.livetv.sports.SportsCatalog
import com.nuvio.app.features.livetv.sports.SportsDates
import com.nuvio.app.features.livetv.sports.SportsEvent
import com.nuvio.app.features.livetv.sports.TeamInfo

/** One entry of a film list, as far as matching needs it. */
internal data class ReplayTitle(val name: String, val folder: String = "", val addedMs: Long? = null)

/** How well one title fits, before the others are known. */
internal enum class ReplayGrade {
    /** Everything fits, the day too. */
    EXACT,
    /** As [EXACT], but a day off: file names carry the day of the uploader's zone. */
    NEAR,
    /** It may be this one. */
    UNSURE,
}

/** A finished game, as its replay is looked for. */
internal data class GameReplayQuery(
    val league: League,
    val first: TeamInfo,
    val second: TeamInfo,
    /** The game's day, in days since 1970: the US Eastern one, as file names have it. */
    val day: Long,
    val startMs: Long,
    val week: Int?,
) {
    companion object {
        /** Null for anything but a finished game of two teams. */
        fun of(event: SportsEvent): GameReplayQuery? {
            if (event.state != GameState.POST) return null
            val league = SportsCatalog.league(event.leagueId) ?: return null
            val sides = event.ordered(league.sport)
            if (sides.size != 2) return null
            // A date without a time is midnight on the phone.
            val day = if (event.hasTime) easternDay(event.startMs) else dayIn(event.startMs, LiveTvTimeZones.SYSTEM)
            return GameReplayQuery(league, sides[0].team, sides[1].team, day, event.startMs, event.week)
        }
    }
}

private fun easternDay(ms: Long): Long = dayIn(ms, SportsDates.EASTERN)

private fun dayIn(ms: Long, zone: String): Long = CivilTime.at(ms, zone).let { CivilTime.daysFromCivil(it.year, it.month, it.day) }

/**
 * Which films in a provider's list are the replay of a game or a fight evening. Pure rules: names in, grades out.
 * Uploaders name files in many ways, so a title counts as sure only when who, what and when all fit.
 */
internal object ReplayMatching {
    private const val DAY_MS = 86_400_000L
    /** Replays are put in the lists within days. */
    private const val ADDED_WITHIN_MS = 14 * DAY_MS
    private const val MAX_SEARCHES = 9

    /**
     * What each title is, in the titles' order: true sure, false maybe, null not it. A title that is a day off is sure
     * only when no other has the day itself, and never in baseball, where the same teams play days in a row.
     */
    fun decide(grades: List<ReplayGrade?>, nearCanBeSure: Boolean): List<Boolean?> {
        val exact = grades.any { it == ReplayGrade.EXACT }
        return grades.map { grade ->
            when (grade) {
                ReplayGrade.EXACT -> true
                ReplayGrade.NEAR -> nearCanBeSure && !exact
                ReplayGrade.UNSURE -> false
                null -> null
            }
        }
    }

    // ------------------------------------------------------------------ games

    fun nearCanBeSure(query: GameReplayQuery): Boolean = query.league.sport != Sport.BASEBALL

    /** What to look for in the lists' own search: every pair of the teams' shortest names. */
    fun searches(query: GameReplayQuery): List<String> {
        fun names(team: TeamInfo): List<String> {
            val (strong, weak) = SportsCatalog.teamNames(team, query.league)
            return shortest(strong + weak)
        }
        val second = names(query.second)
        return names(query.first).flatMap { a -> second.map { b -> "$a $b" } }.take(MAX_SEARCHES)
    }

    /** The search wants every word somewhere in the name, so a name that holds another one finds nothing more. */
    private fun shortest(names: List<String>): List<String> {
        fun covers(small: String, big: String) = small != big && big.replace(" ", "").let { joined -> small.split(' ').all { it in joined } }
        return names.filter { n -> names.none { other -> covers(other, n) } }.take(3)
    }

    fun grade(query: GameReplayQuery, title: ReplayTitle): ReplayGrade? {
        val name = SportsCatalog.norm(title.name)
        val folder = SportsCatalog.norm(title.folder)
        if (isShort(name, folder)) return null
        val womens = isWomens(query.league)
        val saysWomen = WOMENS_WORDS.any { has(name, it) || has(folder, it) }
        if (saysWomen && !womens) return null
        if (YOUTH_WORDS.any { has(name, it) }) return null

        val (strongA, weakA) = SportsCatalog.teamNames(query.first, query.league)
        val (strongB, weakB) = SportsCatalog.teamNames(query.second, query.league)
        val schools = query.league.schoolNames
        // The sign between two schools stays a word, or "Miami @ Ohio" would read as one school.
        val teams = if (schools) SportsCatalog.norm(title.name.replace(BETWEEN, " vs ")) else name
        val strong = apart(spans(teams, strongA, schools), spans(teams, strongB, schools))
        if (!strong && !apart(spans(teams, strongA + weakA, schools), spans(teams, strongB + weakB, schools))) return null

        // The men play the same schools: a women's game has to say so.
        val league = (leagueSaid(query.league, name, folder) ?: return null) && (saysWomen || !womens)
        val dates = ReplayDates.of(title.name, CivilTime.atUtc(query.day * DAY_MS).year)
        val fit = dayFit(dates, query.day)
        if (fit == DayFit.OTHER) return null
        // A written day says more than the week: the scoreboard starts counting again in the play-offs.
        val week = WEEK.find(name)?.groupValues?.get(1)?.toIntOrNull()
        val weekFits = week != null && week == query.week
        if (week != null && query.week != null && !weekFits && fit != DayFit.EXACT) return null
        if (fit == DayFit.NONE && isTooEarly(title.addedMs, query.startMs)) return null

        val dayKnown = fit != DayFit.NONE
        return when {
            // A city plays in many leagues: nothing without the league and a time.
            !strong -> if (league && (dayKnown || weekFits)) ReplayGrade.UNSURE else null
            !league -> if (dayKnown) ReplayGrade.UNSURE else null
            fit == DayFit.EXACT -> ReplayGrade.EXACT
            fit == DayFit.NEAR -> ReplayGrade.NEAR
            else -> ReplayGrade.UNSURE
        }
    }

    // ------------------------------------------------------------------ names

    private fun has(normText: String, term: String): Boolean = SportsCatalog.hasWord(normText, term)

    /** Where [names] stand in [text], as whole words. [schools]: "michigan" in "michigan state" is another school. */
    private fun spans(text: String, names: List<String>, schools: Boolean): List<IntRange> = names.flatMap { name ->
        val found = ArrayList<IntRange>()
        var at = text.indexOf(" $name ")
        while (at >= 0) {
            val end = at + 1 + name.length
            if (!schools || !isOtherSchool(text.substring(0, at + 1), text.substring(end))) found += at + 1 until end
            at = text.indexOf(" $name ", at + 1)
        }
        found
    }

    private fun isOtherSchool(before: String, after: String): Boolean {
        val next = after.trim().split(' ')
        val previous = before.trim().substringAfterLast(' ')
        return next[0] in SCHOOL_AFTER || previous in SCHOOL_BEFORE || (next[0] == "a" && next.getOrNull(1) == "and")
    }

    /** Both teams are there, each in its own words. */
    private fun apart(a: List<IntRange>, b: List<IntRange>): Boolean =
        a.any { x -> b.any { y -> x.last < y.first || y.last < x.first } }

    private val BETWEEN = Regex("""[@,:|/\u2013\u2014]|\s-\s""")
    private val SCHOOL_AFTER = setOf(
        "state", "st", "tech", "am", "college", "christian", "southern", "central", "atlantic", "international", "gulf", "coast",
        "valley", "poly", "baptist", "wesleyan", "upstate", "monroe", "wilmington", "greensboro", "asheville", "charlotte",
        "birmingham", "omaha", "milwaukee", "green", "little", "pine", "martin", "fort", "el", "san", "arlington", "oh", "ohio",
        "chicago", "chattanooga", "edwardsville",
    )
    private val SCHOOL_BEFORE = setOf("western", "eastern", "central", "northern", "southern", "north", "south", "east", "west", "middle", "northwestern", "southeastern")

    // ------------------------------------------------------------------ leagues

    /** True: the title or its folder names the league (or its sport). False: neither says. Null: they name another one. */
    private fun leagueSaid(league: League, name: String, folder: String): Boolean? {
        val own = (listOf(league.name, league.short) + league.guideWords)
            .map { SportsCatalog.norm(it).trim() }.filter { it.length >= 3 && it !in SPORT_WORDS.values.flatten() } +
            CODES.filterValues { league.id in it }.keys
        // The title says more than the folder it was put in.
        for (text in listOf(name, folder)) {
            if (own.any { has(text, it) }) return true
            if (CODES.keys.any { has(text, it) }) return null
        }
        if (SPORT_WORDS[league.sport].orEmpty().any { has(name, it) || has(folder, it) }) return true
        // "Basketball" on a school's title is not its football game.
        val other = SPORT_WORDS.filterKeys { it != league.sport }.values.flatten()
        if (other.any { has(name, it) || has(folder, it) }) return null
        return league.schoolNames && COLLEGE_WORDS.any { has(name, it) || has(folder, it) }
    }

    private val COLLEGE_WORDS = listOf("ncaa", "college")

    private fun isWomens(league: League): Boolean =
        league.women || Regex("women|softball|nwsl|wnba|pwhl|lpga|wta|\\.w\\.|\\.ncaa\\.w").containsMatchIn(league.id)

    private val WOMENS_WORDS = listOf("women", "womens", "women s", "ladies", "female", "wnba", "nwsl", "wsl", "pwhl", "ncaaw", "softball")
    private val YOUTH_WORDS = listOf("u17", "u18", "u19", "u20", "u21", "u23", "youth", "reserves")

    /** Words that stand for a sport as a whole. Plain "football" is two sports, so it is in neither. */
    private val SPORT_WORDS: Map<Sport, List<String>> = mapOf(
        Sport.AMERICAN_FOOTBALL to listOf("american football"),
        Sport.BASKETBALL to listOf("basketball"),
        Sport.HOCKEY to listOf("hockey"),
        Sport.BASEBALL to listOf("baseball"),
        Sport.FOOTBALL to listOf("soccer"),
        Sport.RUGBY to listOf("rugby"),
        Sport.CRICKET to listOf("cricket"),
        Sport.LACROSSE to listOf("lacrosse"),
        Sport.VOLLEYBALL to listOf("volleyball"),
        Sport.HANDBALL to listOf("handball"),
    )

    /** What uploaders write for a league, and which leagues here it can be. */
    private val CODES: Map<String, Set<String>> = mapOf(
        "nfl" to setOf("football/nfl"),
        "ncaaf" to setOf("football/college-football"),
        "cfb" to setOf("football/college-football"),
        "ncaa football" to setOf("football/college-football"),
        "college football" to setOf("football/college-football"),
        "cfl" to setOf("football/cfl"),
        "ufl" to setOf("football/ufl"),
        "xfl" to emptySet(),
        "nba" to setOf("basketball/nba"),
        "g league" to setOf("basketball/nba-development"),
        "wnba" to setOf("basketball/wnba"),
        "ncaab" to setOf("basketball/mens-college-basketball", "baseball/college-baseball"),
        "ncaam" to setOf("basketball/mens-college-basketball"),
        "cbb" to setOf("basketball/mens-college-basketball", "basketball/womens-college-basketball"),
        "ncaaw" to setOf("basketball/womens-college-basketball"),
        "euroleague" to emptySet(),
        "nhl" to setOf("hockey/nhl"),
        "ahl" to setOf("hockeytech/ahl"),
        "echl" to setOf("hockeytech/echl"),
        "pwhl" to setOf("hockeytech/pwhl"),
        "mlb" to setOf("baseball/mlb"),
        "milb" to setOf("milb/11", "milb/12", "milb/13", "milb/14"),
        "epl" to setOf("soccer/eng.1"),
        "premier league" to setOf("soccer/eng.1"),
        "fa cup" to setOf("soccer/eng.fa"),
        "efl cup" to setOf("soccer/eng.league_cup"),
        "carabao cup" to setOf("soccer/eng.league_cup"),
        "wsl" to setOf("soccer/eng.w.1"),
        "ucl" to setOf("soccer/uefa.champions"),
        "champions league" to setOf("soccer/uefa.champions"),
        "uel" to setOf("soccer/uefa.europa"),
        "europa league" to setOf("soccer/uefa.europa"),
        "uecl" to setOf("soccer/uefa.europa.conf"),
        "conference league" to setOf("soccer/uefa.europa.conf"),
        "la liga" to setOf("soccer/esp.1"),
        "laliga" to setOf("soccer/esp.1"),
        "copa del rey" to emptySet(),
        "coppa italia" to emptySet(),
        "dfb pokal" to emptySet(),
        "mls" to setOf("soccer/usa.1"),
        "nwsl" to setOf("soccer/usa.nwsl"),
        "afl" to setOf("australian-football/afl"),
        "nrl" to setOf("rugby-league/3"),
        "ufc" to setOf("mma/ufc"),
        "pfl" to setOf("mma/pfl"),
        "wwe" to setOf("guide/wwe"),
        "aew" to setOf("guide/aew"),
    )

    // ------------------------------------------------------------------ not the whole thing

    private val SHORT_WORDS = listOf(
        "highlights", "highlight", "hlts", "condensed", "recap", "preview", "review", "reaction", "mini match", "best of", "goals",
        "in 30", "in 40", "in 60", "in 90", "top plays", "all touchdowns", "magazine", "pregame", "pre game", "postgame", "post game",
        "pre match", "post match", "press conference", "interview", "interviews", "analysis", "countdown", "embedded", "trailer",
        "promo", "weigh in", "weigh ins", "face off", "faceoff", "documentary",
    )
    private val WHOLE_WORDS = listOf("full", "replay", "replays")

    private fun isShort(name: String, folder: String): Boolean =
        SHORT_WORDS.any { has(name, it) } ||
            // A folder "Replays and highlights" says nothing about one title.
            (SHORT_WORDS.any { has(folder, it) } && WHOLE_WORDS.none { has(folder, it) || has(name, it) })

    // ------------------------------------------------------------------ when

    private val WEEK = Regex(""" (?:w|wk|week) ?(\d{1,2}) """)

    private enum class DayFit { EXACT, NEAR, UNSURE, NONE, OTHER }

    private fun dayFit(dates: ReplayDates, day: Long): DayFit {
        val sure = dates.days.filter { !it.guessed }
        return when {
            sure.any { it.day == day } -> DayFit.EXACT
            sure.any { !it.ambiguous && it.day in day - 1..day + 1 } -> DayFit.NEAR
            dates.days.any { it.day in day - 1..day + 1 } -> DayFit.UNSURE
            dates.days.isNotEmpty() -> DayFit.OTHER
            dates.years.isEmpty() -> DayFit.NONE
            else -> {
                // A year alone. Winter seasons carry the year they began in.
                val at = CivilTime.atUtc(day * DAY_MS)
                if (at.year in dates.years || (at.month <= 7 && at.year - 1 in dates.years)) DayFit.NONE else DayFit.OTHER
            }
        }
    }

    /** It was in the list before the game: another one. Half a day of slack for a provider's own clock. */
    private fun isTooEarly(addedMs: Long?, startMs: Long): Boolean = addedMs != null && addedMs < startMs - DAY_MS / 2

    private fun addedSoonAfter(addedMs: Long?, startMs: Long, withinMs: Long = ADDED_WITHIN_MS): Boolean =
        addedMs != null && addedMs in startMs..startMs + withinMs

    // ------------------------------------------------------------------ fights

    private val PROMOTIONS = listOf("ufc", "pfl", "bellator", "wwe", "aew", "tna", "njpw", "bkfc", "one championship", "cage warriors", "oktagon", "ksw")
    /** New ones every week under the same name: only a day tells them apart. */
    private val WEEKLY = setOf("raw", "smackdown", "nxt", "dynamite", "collision", "rampage", "impact")
    private val EVENT_NOISE = setOf(
        "vs", "v", "versus", "the", "and", "at", "in", "on", "of", "live", "event", "fight", "night", "card", "main", "monday", "tuesday",
        "wednesday", "thursday", "friday", "saturday", "sunday", "ppv", "premium", "presents", "boxing", "ufc", "pfl", "wwe",
    )

    /** What the evening itself is called: its show, else the words of its name that say something. */
    private fun eventKeys(query: FightReplayQuery): List<String> {
        val event = SportsCatalog.norm(query.eventName)
        if (query.promotion == "wwe") {
            val known = (SportsCatalog.PREMIUM_EVENTS.map { SportsCatalog.norm(it).trim() } + WEEKLY).firstOrNull { has(event, it) }
            if (known != null) return listOf(known)
        }
        return event.trim().split(' ').filter { w -> w.length >= 2 && w !in EVENT_NOISE && w.any { it.isLetter() } }.distinct()
    }

    /** The name a numbered evening goes by: "ufc", or for a weekly show its own ("raw"). */
    private fun numberAnchors(query: FightReplayQuery): List<String> =
        listOf(query.promotion) + eventKeys(query).filter { it in WEEKLY }

    fun searches(query: FightReplayQuery): List<String> {
        val out = LinkedHashSet<String>()
        query.number?.let { n -> numberAnchors(query).forEach { out += "$it $n" } }
        query.mainEvent?.let { (a, b) ->
            val names = SportsCatalog.norm(a).trim() to SportsCatalog.norm(b).trim()
            if (names.first.isNotBlank() && names.second.isNotBlank()) out += "${names.first} ${names.second}"
        }
        val keys = eventKeys(query)
        if (keys.isNotEmpty()) {
            val words = keys.joinToString(" ")
            // The store drops a tag in front ("WWE - "), so the name also goes without it.
            if (query.promotion != "boxing") out += "${query.promotion} $words"
            out += words
        }
        return out.take(MAX_SEARCHES)
    }

    fun grade(query: FightReplayQuery, title: ReplayTitle): ReplayGrade? {
        val name = SportsCatalog.norm(title.name)
        val folder = SportsCatalog.norm(title.folder)
        if (isShort(name, folder)) return null
        val said = PROMOTIONS.filter { has(name, it) }.ifEmpty { PROMOTIONS.filter { has(folder, it) } }
        if (said.isNotEmpty() && query.promotion !in said) return null
        val promotion = said.isNotEmpty() || (query.promotion == "boxing" && (has(name, "boxing") || has(folder, "boxing")))

        val dates = ReplayDates.of(title.name, CivilTime.at(query.startMs, SportsDates.EASTERN).year)
        val anchors = numberAnchors(query)
        // Read without the days, or "UFC 26 12 2026" would be number 26.
        val undated = SportsCatalog.norm(dates.rest)
        val numbers = anchors.flatMap { anchor ->
            Regex(" ${Regex.escape(anchor)} (?:ppv |episode |ep )?(\\d{1,4}) ").findAll(undated).map { it.groupValues[1].toInt() }.toList()
                // "RAW 12 21 26" is a day: the weekly shows are far past a hundred.
                .filter { anchor !in WEEKLY || it >= 100 }
        }.filter { it !in 1990..2099 || it == query.number }
        if (query.number != null && numbers.isNotEmpty()) return if (query.number in numbers) ReplayGrade.EXACT else null

        val fit = dayFit(dates, easternDay(query.startMs))
        if (fit == DayFit.OTHER) return null
        if (fit == DayFit.NONE && isTooEarly(title.addedMs, query.startMs)) return null

        val fighters = query.mainEvent?.let { (a, b) -> has(name, SportsCatalog.norm(a).trim()) && has(name, SportsCatalog.norm(b).trim()) } == true
        if (fighters) return when {
            fit == DayFit.EXACT -> ReplayGrade.EXACT
            fit == DayFit.NEAR -> ReplayGrade.NEAR
            fit == DayFit.NONE && addedSoonAfter(title.addedMs, query.startMs) -> ReplayGrade.EXACT
            else -> ReplayGrade.UNSURE
        }
        // Another numbered evening, and not these fighters.
        if (numbers.isNotEmpty()) return null

        val keys = eventKeys(query)
        val weekly = keys.any { it in WEEKLY }
        if (keys.isEmpty() || !keys.all { has(name, it) }) {
            // "UFC Fight Night" and the day: the promotion has one evening a day, but the file may be a part of it.
            return if (promotion && query.promotion != "boxing" && fit == DayFit.EXACT && WEEKLY.none { has(name, it) }) ReplayGrade.UNSURE else null
        }
        return when {
            !promotion && !weekly -> if (fit != DayFit.NONE) ReplayGrade.UNSURE else null
            fit == DayFit.EXACT -> ReplayGrade.EXACT
            fit == DayFit.NEAR -> ReplayGrade.NEAR
            fit == DayFit.UNSURE -> ReplayGrade.UNSURE
            weekly -> if (addedSoonAfter(title.addedMs, query.startMs, 6 * DAY_MS)) ReplayGrade.UNSURE else null
            addedSoonAfter(title.addedMs, query.startMs) -> ReplayGrade.EXACT
            else -> ReplayGrade.UNSURE
        }
    }
}
