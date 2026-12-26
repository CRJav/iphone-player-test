package com.nuvio.app.features.livetv.sports.replays

import com.nuvio.app.features.livetv.data.CivilTime

/** A day a file's name may mean, in days since 1970. */
internal data class ReplayDay(
    val day: Long,
    /** The day could be read two ways (05/06), so one day off says nothing. */
    val ambiguous: Boolean = false,
    /** The year was worked out, not written with the day: never enough for a sure match. */
    val guessed: Boolean = false,
)

/** What a file's name says about when: the days it may mean, the years in it, and the name without them. */
internal class ReplayDates private constructor(val days: List<ReplayDay>, val years: Set<Int>, val rest: String) {

    companion object {
        private const val MONTHS = "jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sept?(?:ember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?"
        private const val BEFORE = """(?<![\da-z])"""
        private const val AFTER = """(?![\da-z])"""

        private val WEEK = Regex("""$BEFORE(?:week|wk|w|round|matchday|md|game|day)[ ._#-]*\d{1,2}$AFTER""")
        // The same sign has to stand between all parts: "3-1 2026" is a score and a year.
        private val YEAR_FIRST = Regex("""$BEFORE(20\d{2})([-./_])(\d{1,2})\2(\d{1,2})$AFTER""")
        private val YEAR_FIRST_SPACED = Regex("""$BEFORE(20\d{2}) (\d{2}) (\d{2})$AFTER""")
        private val RUN_TOGETHER = Regex("""$BEFORE(20\d{2})([01]\d)([0-3]\d)$AFTER""")
        private val YEAR_LAST = Regex("""$BEFORE(\d{1,2})([-./_])(\d{1,2})\2(20\d{2})$AFTER""")
        private val YEAR_LAST_SPACED = Regex("""$BEFORE(\d{2}) (\d{2}) (20\d{2})$AFTER""")
        private val SHORT_YEAR = Regex("""$BEFORE(\d{2})([-./])(\d{2})\2(\d{2})$AFTER""")
        private val DAY_MONTH_NAME = Regex("""$BEFORE(\d{1,2})(?:st|nd|rd|th)?[ ._-]*(?:of )?($MONTHS)$AFTER""")
        private val MONTH_NAME_DAY = Regex("""$BEFORE($MONTHS)[ ._-]*(\d{1,2})(?:st|nd|rd|th)?$AFTER""")
        private val DAY_MONTH_NAME_YEAR = Regex(DAY_MONTH_NAME.pattern + """[ .,_-]*(20\d{2})$AFTER""")
        private val MONTH_NAME_DAY_YEAR = Regex(MONTH_NAME_DAY.pattern + """[ .,_-]*(20\d{2})$AFTER""")
        // "29 11 1080p - 2026": no dash, that is how scores are written.
        private val DAY_ONLY = Regex("""$BEFORE(\d{2})[ ./_](\d{2})$AFTER""")
        private val SEASON = Regex("""$BEFORE(20\d{2})[-/](\d{2}|20\d{2})$AFTER""")
        private val YEAR = Regex("""$BEFORE(20\d{2})$AFTER""")
        private val MONTH_KEYS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

        /** [eventYear]: for a day with no year at all. */
        fun of(name: String, eventYear: Int): ReplayDates {
            val days = LinkedHashSet<ReplayDay>()
            val years = LinkedHashSet<Int>()
            var text = name.lowercase()

            fun add(y: Int, m: Int, d: Int, ambiguous: Boolean = false, guessed: Boolean = false) {
                if (valid(y, m, d)) days += ReplayDay(CivilTime.daysFromCivil(y, m, d), ambiguous, guessed)
            }
            fun addEitherWay(y: Int, a: Int, b: Int, guessed: Boolean = false) {
                val both = a != b && valid(y, a, b) && valid(y, b, a)
                add(y, b, a, both, guessed)
                add(y, a, b, both, guessed)
            }
            /** Reads every place [pattern] fits and takes it out, so that no part of it is read twice. */
            fun take(pattern: Regex, read: (List<String>) -> Unit) {
                text = pattern.replace(text) { found ->
                    val before = days.size
                    read(found.groupValues)
                    if (days.size > before) " | " else found.value
                }
            }

            text = WEEK.replace(text, " | ")
            take(YEAR_FIRST) { g -> add(g[1].toInt(), g[3].toInt(), g[4].toInt()) }
            take(YEAR_FIRST_SPACED) { g -> add(g[1].toInt(), g[2].toInt(), g[3].toInt()) }
            take(RUN_TOGETHER) { g -> add(g[1].toInt(), g[2].toInt(), g[3].toInt()) }
            take(YEAR_LAST) { g -> addEitherWay(g[4].toInt(), g[1].toInt(), g[3].toInt()) }
            take(YEAR_LAST_SPACED) { g -> addEitherWay(g[3].toInt(), g[1].toInt(), g[2].toInt()) }
            take(SHORT_YEAR) { g ->
                val near = eventYear - 1..eventYear + 1
                val first = 2000 + g[1].toInt()
                val last = 2000 + g[4].toInt()
                // The year is last, unless only the first number can be one near the game's.
                if (first in near && last !in near) add(first, g[3].toInt(), g[4].toInt()) else addEitherWay(last, g[1].toInt(), g[3].toInt())
            }
            take(MONTH_NAME_DAY_YEAR) { g -> add(g[3].toInt(), monthOf(g[1]), g[2].toInt()) }
            take(DAY_MONTH_NAME_YEAR) { g -> add(g[3].toInt(), monthOf(g[2]), g[1].toInt()) }
            // The years, also for days written apart from them.
            SEASON.findAll(text).forEach { m ->
                val first = m.groupValues[1].toInt()
                val second = m.groupValues[2].let { if (it.length == 2) 2000 + it.toInt() else it.toInt() }
                if (second == first + 1) { years += first; years += second }
            }
            YEAR.findAll(text).forEach { years += it.groupValues[1].toInt() }

            /** A day written apart from its year. A season's year stands for its games after New Year too: that is a guess. */
            fun addApart(a: Int, b: Int, eitherWay: Boolean) = years.toList().forEach { y ->
                fun put(year: Int, guessed: Boolean) = if (eitherWay) addEitherWay(year, a, b, guessed) else add(year, a, b, guessed = guessed)
                put(y, false)
                if (y + 1 !in years) put(y + 1, true)
            }
            fun named(month: Int, day: Int) =
                if (years.isEmpty()) add(eventYear, month, day, guessed = true) else addApart(month, day, eitherWay = false)
            take(DAY_MONTH_NAME) { g -> named(monthOf(g[2]), g[1].toInt()) }
            take(MONTH_NAME_DAY) { g -> named(monthOf(g[1]), g[2].toInt()) }
            if (days.isEmpty() && years.isNotEmpty()) take(DAY_ONLY) { g -> addApart(g[1].toInt(), g[2].toInt(), eitherWay = true) }
            return ReplayDates(days.toList(), years, text)
        }

        private fun monthOf(name: String): Int = MONTH_KEYS.indexOf(name.take(3)) + 1

        private fun valid(y: Int, m: Int, d: Int): Boolean {
            if (m !in 1..12 || d !in 1..31) return false
            val back = CivilTime.atUtc(CivilTime.daysFromCivil(y, m, d) * 86_400_000L)
            return back.month == m && back.day == d
        }
    }
}
