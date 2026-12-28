package com.nuvio.app.features.livetv.data

import com.nuvio.app.features.livetv.model.LiveChannel

/**
 * The dates providers write in their event channels' names ("NBA 01: Trail Blazers vs. Wizards
 * (12.26 1:00 PM ET)"). Such channels are renamed every day, so a playlist with a series of channels
 * whose names carry dates but none for today is read again before its normal update time. Judged per
 * series ("NBA 01", "NBA 02"… is one): today's NFL names say nothing about yesterday's NBA names.
 * Names also carry dates weeks ahead and left-over old ones, so the newest date says nothing. A name
 * without a date is no reason for anything. A league without a game today can't be told from names that
 * are late: the waits below keep that from being a download at every check.
 */
internal object PlaylistNameDates {
    private const val HOUR = 60L * 60L * 1000L
    /** Downloaded on an earlier day: read again once it's this old. */
    const val EARLY_AFTER_MS = 3 * HOUR
    /** Downloaded today and still without a name for today: the provider isn't ready, wait longer. */
    const val EARLY_AGAIN_AFTER_MS = 6 * HOUR
    /** A try that failed: again after this. The phone is often away from the server for a while, and back a moment later. */
    const val EARLY_AFTER_FAILURE_MS = HOUR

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

    // The channel number of a series: with a separator or the end after it ("NBA 04:", "NBA 01 (") or one before it
    // ("NFL | 05 Bears"). Not a time, and not the number in a team's name ("Philadelphia 76ers").
    private val NUMBERED = Regex(
        """^(.{1,40}?)(?:[\s|#:\-(\[]+\d{1,3}(?=\s*(?:$|[|)\](]|:(?!\d)|\s[-–]))|\s*(?:[|#]\s*|:\s+)\d{1,3}(?![\w:.]))""",
    )
    private val VERSUS = Regex("""\s(?:vs?\.?|at|@)\s""", RegexOption.IGNORE_CASE)

    /** What [name] has before its channel number: "NBA" of "NBA 04: Nets vs. Knicks (12.27 6:00 PM ET)". Null without one. */
    fun prefixOf(name: String): String? {
        // Only what comes before the date: its numbers aren't the channel's.
        val end = listOf(YEAR_FIRST, DAY_FIRST, DOTTED, NAMED).mapNotNull { it.find(name)?.range?.first }.minOrNull() ?: name.length
        val prefix = NUMBERED.find(name.substring(0, end))?.groupValues?.get(1)
            ?.trim { !it.isLetterOrDigit() && it != '+' } ?: return null
        // "Bayern vs Mainz 05" is a game, not a series.
        return prefix.takeIf { p -> p.any { it.isLetter() } && !VERSUS.containsMatchIn(p) }
    }

    /**
     * The series of [channels] with dates in their names but none for [today] (which has its year), as they are called.
     * A series is a prefix within a group, or the whole group for names without a channel number.
     */
    fun seriesWithoutToday(channels: Sequence<LiveChannel>, today: NameDate): List<String> {
        val without = LinkedHashMap<String, String>()
        val withToday = HashSet<String>()
        for (ch in channels) {
            val dates = datesIn(ch.name)
            if (dates.isEmpty()) continue
            val prefix = prefixOf(ch.name)
            val series = ch.groupId + "\n" + prefix.orEmpty().lowercase()
            if (series in withToday) continue
            if (dates.any { it.month == today.month && it.day == today.day && (it.year == null || it.year == today.year) }) {
                withToday += series
                without.remove(series)
            } else if (series !in without) {
                without[series] = prefix ?: ch.group
            }
        }
        return without.values.distinct()
    }

    /**
     * The series for which a playlist file from [fileMs] should be read again now, before its normal update time; empty: not due.
     * The 3 and 6 hours go by the file. [triedMs]: when it was last tried, early or for a game. A try that worked made the
     * file new, so this only holds back after one that failed: a server that is down isn't asked at every check.
     */
    fun dueEarly(channels: Sequence<LiveChannel>, fileMs: Long, triedMs: Long?, now: Long, todayStartMs: Long, today: NameDate): List<String> {
        val wait = if (fileMs >= todayStartMs) EARLY_AGAIN_AFTER_MS else EARLY_AFTER_MS
        if (now - fileMs < wait || (triedMs != null && now - triedMs < EARLY_AFTER_FAILURE_MS)) return emptyList()
        return seriesWithoutToday(channels, today)
    }
}
