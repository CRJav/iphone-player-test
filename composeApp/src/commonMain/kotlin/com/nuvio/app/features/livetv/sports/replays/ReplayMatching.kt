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
            val day = dayOf(event.startMs, event.hasTime)
            return GameReplayQuery(league, bare(sides[0].team), bare(sides[1].team), day, event.startMs, event.week)
        }

        /** Only the names: a new record or logo from the scoreboard is no reason to search again. */
        private fun bare(team: TeamInfo) = team.copy(record = null, logo = null, color = null, altColor = null)
    }
}

/** The day in days since 1970: the US Eastern one. A date without a time is midnight on the phone: then that day itself. */
private fun dayOf(ms: Long, hasTime: Boolean): Long =
    CivilTime.at(ms, if (hasTime) SportsDates.EASTERN else LiveTvTimeZones.SYSTEM).let { CivilTime.daysFromCivil(it.year, it.month, it.day) }

/**
 * Which films in a provider's list are the replay of a game or a fight evening. Pure rules: names in, grades out.
 * Uploaders name files in many ways, so a title counts as sure only when who, what and when all fit.
 */
internal object ReplayMatching {
    private const val DAY_MS = 86_400_000L
    /** Replays are put in the lists within days. */
    private const val ADDED_WITHIN_MS = 14 * DAY_MS
    private const val MAX_SEARCHES = 9
    private const val MAX_FIGHT_SEARCHES = 11
    /** Without a day: the first evening of its name after the start is taken for it this long. */
    private const val NAMELESS_WITHIN_MS = 4 * DAY_MS

    /**
     * What each title is, in the titles' order: true sure, false maybe, null not it. A title that is a day off is sure
     * only when no other has the day itself, and never where the same teams play days in a row ([nearCanBeSure]).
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

    fun nearCanBeSure(query: GameReplayQuery): Boolean = query.league.sport !in DAYS_IN_A_ROW && query.league.id != "basketball/nba-development"

    /** Series, and weekends of two games against the same team (minor league and college hockey, volleyball). */
    private val DAYS_IN_A_ROW = setOf(Sport.BASEBALL, Sport.HOCKEY, Sport.VOLLEYBALL, Sport.CRICKET)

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
        val saysWomen = WOMENS_WORDS.any { has(name, it) || has(folder, it) } || WOMENS_LETTER.containsMatchIn(name)
        if (saysWomen && !womens) return null
        if (!YOUTH_LEAGUE.containsMatchIn(query.league.id) && (YOUTH.containsMatchIn(name) || YOUTH.containsMatchIn(folder))) return null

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
        if (week != null && query.week != null && !weekFits && fit != DayFit.EXACT && fit != DayFit.EITHER) return null
        if (fit == DayFit.NONE && isTooEarly(title.addedMs, query.startMs)) return null

        val dayKnown = fit != DayFit.NONE
        // "03/04" is also their game a month away, unless the week or the list's own date says which.
        val daySure = fit == DayFit.EXACT || (fit == DayFit.EITHER && (weekFits || addedSoonAfter(title.addedMs, query.startMs)))
        // Two games on one day are told apart by nothing the scoreboard gives. In the play-offs it is the series' game.
        val oneOfTwo = query.league.sport == Sport.BASEBALL && DOUBLE_HEADER.containsMatchIn(name) && SERIES_WORDS.none { has(name, it) }
        return when {
            // A city plays in many leagues: nothing without the league and a time.
            !strong -> if (league && (dayKnown || weekFits)) ReplayGrade.UNSURE else null
            !league -> if (dayKnown) ReplayGrade.UNSURE else null
            oneOfTwo || PART.containsMatchIn(name) -> ReplayGrade.UNSURE
            daySure -> ReplayGrade.EXACT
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
        "chicago", "chattanooga", "edwardsville", "city", "commonwealth", "military", "eastern", "rio", "las", "lowell", "baltimore",
    )
    private val SCHOOL_BEFORE = setOf("western", "eastern", "central", "northern", "southern", "north", "south", "east", "west", "middle", "northwestern", "southeastern", "northwest", "northeast", "southwest", "southeast", "sam", "george")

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
        league.women || Regex("women|wchampions|softball|nwsl|wnba|pwhl|lpga|wta|\\.w\\.|\\.ncaa\\.w").containsMatchIn(league.id)

    private val WOMENS_WORDS = listOf("women", "womens", "women s", "ladies", "female", "wnba", "nwsl", "wsl", "pwhl", "ncaaw", "softball",
        "uwcl", "uswnt", "wnt", "feminine", "feminines", "feminin", "femenino", "femenina", "femenil", "feminina", "femminile", "frauen", "vrouwen")
    /** "Arsenal W vs Chelsea W". */
    private val WOMENS_LETTER = Regex(" w (?:vs? |at |$)")
    /** "U21", "U-21" and "Under 21". */
    private val YOUTH = Regex(" (?:u ?(?:1[5-9]|2[0-3])|under ?(?:1[5-9]|2[0-3])|youth|reserves) ")
    private val YOUTH_LEAGUE = Regex("u\\d{2}")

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
        "promo", "pre show", "preshow", "kickoff show", "post show", "weigh in", "weigh ins", "face off", "faceoff", "documentary",
    )
    /** A piece of a game. */
    private val PART = Regex(" (?:(?:1st|2nd|first|second) half|part (?:\\d|one|two)) ")
    private val DOUBLE_HEADER = Regex(" (?:game|gm) ?[12] ")
    private val SERIES_WORDS = listOf("series", "alcs", "nlcs", "alds", "nlds", "wild card", "playoff", "playoffs", "postseason")
    private val WHOLE_WORDS = listOf("full", "replay", "replays")

    private fun isShort(name: String, folder: String): Boolean =
        SHORT_WORDS.any { has(name, it) } ||
            // A folder "Replays and highlights" says nothing about one title.
            (SHORT_WORDS.any { has(folder, it) } && WHOLE_WORDS.none { has(folder, it) || has(name, it) })

    // ------------------------------------------------------------------ when

    private val WEEK = Regex(""" (?:w|wk|week) ?(\d{1,2}) """)

    /** EITHER: the day fits, but it can be read as another one too. */
    private enum class DayFit { EXACT, EITHER, NEAR, UNSURE, NONE, OTHER }

    private fun dayFit(dates: ReplayDates, day: Long): DayFit {
        val sure = dates.days.filter { !it.guessed }
        return when {
            sure.any { it.day == day && !it.ambiguous } -> DayFit.EXACT
            sure.any { it.day == day } -> DayFit.EITHER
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

    private val NIGHT = Regex(" night (\\d) ")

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
        val night = nightNumber(SportsCatalog.norm(query.eventName))
        if (night != null) out += "fight night $night"
        // The search looks for each word anywhere in the name: one order of the names finds both, with any "vs" between.
        mainNames(query)?.let { (a, b) ->
            out += "$a $b"
            // The store drops a tag in front ("UFC - "): then the number stands alone.
            query.number?.let { n -> out += "$n $a" }
        }
        val keys = eventKeys(query)
        if (keys.isNotEmpty()) {
            val words = keys.joinToString(" ")
            // The store drops a tag in front ("WWE - "), so the name also goes without it.
            if (query.promotion != "boxing") out += "${query.promotion} $words"
            out += words
        }
        if (query.promotion != "boxing") {
            // A name that has only the day: written with the year first, the day first and the month first.
            val at = CivilTime.atUtc(dayOf(query.startMs, query.hasTime) * DAY_MS)
            fun two(n: Int) = n.toString().padStart(2, '0')
            out += "${query.promotion} ${at.year}${two(at.month)}${two(at.day)}"
            out += "${query.promotion} ${two(at.day)}${two(at.month)}${at.year}"
            out += "${query.promotion} ${two(at.month)}${two(at.day)}${at.year}"
            // The newest of the promotion, with the day in any other form or none.
            out += query.promotion
        }
        return out.take(MAX_FIGHT_SEARCHES)
    }

    private fun mainNames(query: FightReplayQuery): Pair<String, String>? = query.mainEvent
        ?.let { (a, b) -> SportsCatalog.norm(a).trim() to SportsCatalog.norm(b).trim() }
        ?.takeIf { it.first.isNotEmpty() && it.second.isNotEmpty() }

    /** "UFC335", "RAW1753": the number is a word of its own. */
    private val GLUED = Regex("""(?i)\b(ufc|pfl|raw|smackdown|nxt|wrestlemania|fight ?night)(\d)""")

    /** "UFC Fight Night 250" has its own count: it isn't UFC 250. The next number would make it a day. */
    private val FIGHT_NIGHT = Regex(" (?:fight ?night|ufn) (\\d{1,3}) (?!\\d{1,2} )")
    private fun nightNumber(name: String): Int? = FIGHT_NIGHT.find(name)?.groupValues?.get(1)?.toIntOrNull()

    /** Around an evening, never the evening itself. */
    private val AROUND_WORDS = listOf(
        "weighin", "weighins", "presser", "press conf", "media day", "open workout", "open workouts", "fight week", "face offs", "faceoffs",
        "staredown", "stare down", "staredowns", "all access", "free fight", "free fights", "pre fight", "prefight", "post fight", "postfight",
        "after show", "aftershow", "contender series", "ultimate fighter", "road to ufc", "count down",
    )
    /** One fight out of the evening. */
    private val ONE_BOUT = Regex(" (?:full fight|main event only|co main|co main event|main event|single fight|bout) ")
    private val VERSUS = Regex(" (?:vs?|versus) ")

    /** Which of their meetings a name tells of: 2 of "Example vs Sample 2" and "Example vs Sample II". */
    private fun meeting(name: String, names: Pair<String, String>): Int? = listOf(names.first, names.second).firstNotNullOfOrNull { n ->
        Regex(" ${Regex.escape(n)} ([1-5]|ii|iii|iv) ").find(name)?.groupValues?.get(1)
            ?.let { when (it) { "ii" -> 2; "iii" -> 3; "iv" -> 4; else -> it.toInt() } }
    }

    /** The fights ahead of the main card, in a file of their own. */
    private val PRELIMS = Regex(" (?:prelims?|preliminary|preliminaries) ")

    fun grade(query: FightReplayQuery, written: ReplayTitle): ReplayGrade? {
        val title = written.copy(name = written.name.replace(GLUED, "$1 $2"))
        val grade = gradeEvening(query, title) ?: return null
        val name = SportsCatalog.norm(title.name)
        val event = SportsCatalog.norm(query.eventName)
        if (AROUND_WORDS.any { has(name, it) && !has(event, it) }) return null
        val whole = has(name, "main card") || has(name, "full card") || has(name, "full event") || has(name, "full show")
        val piece = PART.containsMatchIn(name) || (PRELIMS.containsMatchIn(name) && !whole) ||
            // "Saturday Night's Main Event" is a whole evening.
            (ONE_BOUT.containsMatchIn(name) && !whole && !ONE_BOUT.containsMatchIn(event))
        return if (piece || speaksOfAnother(query, title.name)) ReplayGrade.UNSURE else grade
    }

    /** Two others are named in it, or another meeting of the same two. */
    private fun speaksOfAnother(query: FightReplayQuery, title: String): Boolean {
        val names = mainNames(query)
        // A show's whole evening isn't called after two of its wrestlers.
        if (names == null) return query.promotion == "wwe" && VERSUS.containsMatchIn(SportsCatalog.norm(title)) && !VERSUS.containsMatchIn(SportsCatalog.norm(query.eventName))
        // Without the days: "Example vs Sample 4 Dec" isn't their fourth meeting.
        val name = SportsCatalog.norm(ReplayDates.of(title, CivilTime.atUtc(query.startMs).year).rest)
        if (VERSUS.containsMatchIn(name) && !(has(name, names.first) && has(name, names.second))) return true
        val said = meeting(name, names) ?: return false
        return said != (meeting(SportsCatalog.norm(query.eventName), names) ?: 1)
    }

    private fun gradeEvening(query: FightReplayQuery, title: ReplayTitle): ReplayGrade? {
        val name = SportsCatalog.norm(title.name)
        val folder = SportsCatalog.norm(title.folder)
        if (isShort(name, folder)) return null
        val said = PROMOTIONS.filter { has(name, it) }.ifEmpty { PROMOTIONS.filter { has(folder, it) } }
        if (said.isNotEmpty() && query.promotion !in said) return null
        val promotion = said.isNotEmpty() || (query.promotion == "boxing" && (has(name, "boxing") || has(folder, "boxing")))

        val day = dayOf(query.startMs, query.hasTime)
        val dates = ReplayDates.of(title.name, CivilTime.atUtc(day * DAY_MS).year)
        val anchors = numberAnchors(query)
        // Read without the days, or "UFC 26 12 2026" would be number 26.
        val undated = SportsCatalog.norm(dates.rest)
        val numbers = anchors.flatMap { anchor ->
            Regex(" ${Regex.escape(anchor)} (?:ppv |episode |ep )?(\\d{1,4})(?= )").findAll(undated).map { it.groupValues[1].toInt() }.toList()
                // "RAW 12 21 26" is a day: the weekly shows are far past a hundred.
                .filter { anchor !in WEEKLY || it >= 100 }
        }.filter { it !in 1990..2099 || it == query.number }
        val numberFits = query.number != null && query.number in numbers
        if (query.number != null && numbers.isNotEmpty() && !numberFits) return null
        val event = SportsCatalog.norm(query.eventName)
        val wantedCount = nightNumber(event)
        val writtenCount = nightNumber(undated)
        if (writtenCount != null && (query.number != null || (wantedCount != null && wantedCount != writtenCount))) return null

        val fit = dayFit(dates, day)
        // Two evenings' numbers in one name.
        val alsoAnother = numberFits && numbers.any { it != query.number }
        // The PFL counts from 1 again every season: there the number needs a when too.
        if ((numberFits && query.promotion != "pfl") || (writtenCount != null && writtenCount == wantedCount)) {
            // The day can be the one it was uploaded on. Another year, or in the list before the evening: not surely this one.
            val against = alsoAnother || isTooEarly(title.addedMs, query.startMs) || (fit == DayFit.OTHER && dates.days.none { it.day in day..day + 7 })
            return if (against) ReplayGrade.UNSURE else ReplayGrade.EXACT
        }
        val fighters = mainNames(query)?.let { (a, b) -> has(name, a) && has(name, b) } == true
        // The same here: a day of that week with both names.
        if (fit == DayFit.OTHER) return if (fighters && dates.days.any { it.day in day..day + 7 }) ReplayGrade.UNSURE else null
        if (fit == DayFit.NONE && isTooEarly(title.addedMs, query.startMs)) return null

        // Both names under the number of an evening that has none here.
        if (alsoAnother || (fighters && !numberFits && numbers.isNotEmpty())) return ReplayGrade.UNSURE
        if (fighters || numberFits) return when {
            fit == DayFit.EXACT || fit == DayFit.EITHER -> ReplayGrade.EXACT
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
            if (!promotion || query.promotion == "boxing" || WEEKLY.any { has(name, it) }) return null
            val nameless = fit == DayFit.NONE && has(event, "fight night") && has(name, "fight night") &&
                addedSoonAfter(title.addedMs, query.startMs, NAMELESS_WITHIN_MS)
            return if (fit == DayFit.EXACT || fit == DayFit.EITHER || nameless) ReplayGrade.UNSURE else null
        }
        if (!weekly) keys.forEach { key ->
            // "WrestleMania 41" isn't 42.
            val edition = Regex(" ${Regex.escape(key)} (\\d{1,2}) ")
            val wanted = edition.find(event)?.groupValues?.get(1)
            val written = edition.find(undated)?.groupValues?.get(1)
            if (wanted != null && written != null && wanted != written) return null
        }
        // An event of two nights: only the day itself tells an unnamed one.
        val wantedNight = NIGHT.find(event)?.groupValues?.get(1)
        val writtenNight = NIGHT.find(undated)?.groupValues?.get(1)
        if (wantedNight != null && writtenNight != null && wantedNight != writtenNight) return null
        val nightOpen = wantedNight != writtenNight
        return when {
            !promotion && !weekly -> if (fit != DayFit.NONE) ReplayGrade.UNSURE else null
            fit == DayFit.EXACT -> ReplayGrade.EXACT
            nightOpen -> ReplayGrade.UNSURE
            // A weekly show can have been on both days.
            fit == DayFit.EITHER -> if (!weekly || addedSoonAfter(title.addedMs, query.startMs, 6 * DAY_MS)) ReplayGrade.EXACT else ReplayGrade.UNSURE
            fit == DayFit.NEAR -> ReplayGrade.NEAR
            fit == DayFit.UNSURE -> ReplayGrade.UNSURE
            weekly -> if (addedSoonAfter(title.addedMs, query.startMs, 6 * DAY_MS)) ReplayGrade.UNSURE else null
            addedSoonAfter(title.addedMs, query.startMs) -> ReplayGrade.EXACT
            else -> ReplayGrade.UNSURE
        }
    }
}
