package com.nuvio.app.features.livetv.data

/**
 * The dates providers write in their event channels' names ("NBA 01: Trail Blazers vs. Wizards
 * (12.26 1:00 PM ET)"). Such channels are renamed every day, so a playlist whose names carry dates
 * but none for today is read again before its normal update time. Names also carry dates weeks ahead
 * and left-over old ones, so the newest date says nothing. A name without a date is no reason for anything.
 */
internal object PlaylistNameDates {
    private const val HOUR = 60L * 60L * 1000L
    /** Downloaded on an earlier day: read again once it's this old. */
    const val EARLY_AFTER_MS = 3 * HOUR
    /** Downloaded today and still without a name for today: the provider isn't ready, wait longer. */
    const val EARLY_AGAIN_AFTER_MS = 6 * HOUR

    /** A date in a name; [year] is null when the name doesn't give one ("12.26"). */
    data class NameDate(val year: Int?, val month: Int, val day: Int)

    private val YEAR_FIRST = Regex("""\b(20\d{2})-(\d{1,2})-(\d{1,2})\b""")
    private val DAY_FIRST = Regex("""\b(\d{1,2})-(\d{1,2})-(20\d{2})\b""")
    // Without a year only with a time after it: "5.1" and "H.264" aren't dates.
    private val DOTTED = Regex("""(?:^|[^\d.])(\d{1,2})\.(\d{1,2})\s+\d{1,2}:\d{2}""")
    private val NAMED = Regex(
        """\b(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sept?(?:ember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\.?\s+(\d{1,2}),?\s+\d{1,2}:\d{2}""",
        RegexOption.IGNORE_CASE,
    )
    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    /** The dates in [name]: "(12.26 1:00 PM ET)", "(2026-12-26 21:00:00)", "Dec 26 3:30 PM", "26-12-2026". */
    fun datesIn(name: String): List<NameDate> {
        // Most names of a big playlist have neither: no need to search those.
        val dashed = betweenDigits(name, '-')
        val timed = betweenDigits(name, ':')
        if (!dashed && !timed) return emptyList()
        val out = ArrayList<NameDate>()
        fun add(year: String?, month: Int, day: String) {
            val d = day.toInt()
            if (month in 1..12 && d in 1..31) out += NameDate(year?.toInt(), month, d)
        }
        if (dashed) {
            YEAR_FIRST.findAll(name).forEach { m -> add(m.groupValues[1], m.groupValues[2].toInt(), m.groupValues[3]) }
            DAY_FIRST.findAll(name).forEach { m -> add(m.groupValues[3], m.groupValues[2].toInt(), m.groupValues[1]) }
        }
        if (timed) {
            DOTTED.findAll(name).forEach { m -> add(null, m.groupValues[1].toInt(), m.groupValues[2]) }
            NAMED.findAll(name).forEach { m -> add(null, MONTHS.indexOf(m.groupValues[1].take(3).lowercase()) + 1, m.groupValues[2]) }
        }
        return out
    }

    private fun betweenDigits(name: String, mark: Char): Boolean {
        for (i in 1 until name.length - 1) if (name[i] == mark && name[i - 1].isDigit() && name[i + 1].isDigit()) return true
        return false
    }

    /** Some of [names] carry a date and none of them is [today] (which has its year). */
    fun noneForToday(names: Sequence<String>, today: NameDate): Boolean {
        var dated = false
        for (name in names) for (d in datesIn(name)) {
            if (d.month == today.month && d.day == today.day && (d.year == null || d.year == today.year)) return false
            dated = true
        }
        return dated
    }

    /** Whether a playlist file from [fileMs] should be read again now, before its normal update time. */
    fun dueEarly(names: Sequence<String>, fileMs: Long, now: Long, todayStartMs: Long, today: NameDate): Boolean {
        val wait = if (fileMs >= todayStartMs) EARLY_AGAIN_AFTER_MS else EARLY_AFTER_MS
        return now - fileMs >= wait && noneForToday(names, today)
    }
}
