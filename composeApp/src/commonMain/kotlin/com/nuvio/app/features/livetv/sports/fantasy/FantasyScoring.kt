package com.nuvio.app.features.livetv.sports.fantasy

import kotlin.math.abs

/*
 * What one play is worth to one player, by the league's own scoring. Sleeper's points stay the totals shown; these are
 * only for the pop-ups. Weights are ten-thousandths of a point, results hundredths, rounded once.
 */

private fun toHundredths(tenThousandths: Long): Int = (tenThousandths + 50).floorDiv(100L).toInt()

/**
 * [athleteId]'s points on [play] in hundredths; 0 when the athlete has no part in it. Sleeper adds up every weight that
 * fits, so the bonuses that show in a single play count too; those for a first down or a game's total don't.
 */
internal fun fantasyPlayPoints(play: FantasyPlay, athleteId: String, scoring: Map<String, Long>, position: String? = null): Int {
    val roles = play.rolesOf(athleteId)
    if (roles.isEmpty()) return 0
    fun s(key: String): Long = scoring[key] ?: 0L
    // A touchdown of the defense or special teams: the scorer gets the league's return touchdown.
    if (play.isDefenseOrSpecialTeamsTd && FantasyRole.SCORER in roles) {
        val key = when {
            play.isKickReturnTd -> "st_td"
            play.typeText.contains("Fumble", ignoreCase = true) && "fum_rec_td" in scoring -> "fum_rec_td"
            // A defensive player of his own has another weight than a team's defense.
            "idp_def_td" in scoring -> "idp_def_td"
            else -> "def_td"
        }
        return toHundredths(s(key))
    }
    val y = play.yards.toLong()
    fun long(key: String): Long = if (y >= 40) s(key) else 0L
    fun longTd(key: String): Long = (if (y >= 40) s("${key}_40p") else 0L) + (if (y >= 50) s("${key}_50p") else 0L)
    fun completion(): Long = s("pass_cmp") + s("pass_yd") * y + long("pass_cmp_40p")
    fun run(): Long = s("rush_att") + s("rush_yd") * y + long("rush_40p")
    fun reception(): Long {
        val byPosition = when (position) {
            "TE" -> s("bonus_rec_te")
            "RB" -> s("bonus_rec_rb")
            "WR" -> s("bonus_rec_wr")
            else -> 0L
        }
        return s("rec") + s("rec_yd") * y + s(receptionLengthKey(play.yards)) + byPosition
    }
    var sum = 0L
    when (play.kind) {
        FantasyPlayKind.PASS_COMPLETE, FantasyPlayKind.FUMBLE_LOST -> {
            if (FantasyRole.PASSER in roles) sum += completion()
            if (FantasyRole.RECEIVER in roles) sum += reception()
            if (FantasyRole.RUSHER in roles) sum += run()
            if (FantasyRole.FUMBLER in roles && play.kind == FantasyPlayKind.FUMBLE_LOST) sum += s("fum_lost")
        }
        FantasyPlayKind.PASS_TOUCHDOWN -> {
            if (FantasyRole.PASSER in roles) sum += completion() + s("pass_td") + longTd("pass_td")
            if (FantasyRole.RECEIVER in roles) sum += reception() + s("rec_td") + longTd("rec_td")
        }
        FantasyPlayKind.RUSH -> if (FantasyRole.RUSHER in roles) sum += run()
        FantasyPlayKind.RUSH_TOUCHDOWN -> if (FantasyRole.RUSHER in roles) sum += run() + s("rush_td") + longTd("rush_td")
        FantasyPlayKind.FIELD_GOAL_GOOD -> if (FantasyRole.KICKER in roles) sum += fieldGoal(play.yards, scoring)
        FantasyPlayKind.FIELD_GOAL_MISSED -> if (FantasyRole.KICKER in roles) sum += s("fgmiss")
        FantasyPlayKind.INTERCEPTION -> if (FantasyRole.PASSER in roles) sum += s("pass_int")
        FantasyPlayKind.SACK, FantasyPlayKind.OTHER -> Unit
    }
    // The feed puts the extra point inside the touchdown play.
    if (FantasyRole.PAT_SCORER in roles) sum += s("xpm")
    return toHundredths(sum)
}

/** A team defense's hundredths for its touchdown: `def_st_td` on a kick (`def_td` when the league has none), else `def_td`. */
internal fun fantasyDefenseTdPoints(play: FantasyPlay, scoring: Map<String, Long>): Int =
    toHundredths((if (play.isKickReturnTd) scoring["def_st_td"] ?: scoring["def_td"] else scoring["def_td"]) ?: 0L)

/** A field goal's ten-thousandths: a league can score it by its length in groups, by its yards, or both. */
private fun fieldGoal(yards: Int, scoring: Map<String, Long>): Long {
    fun s(key: String): Long = scoring[key] ?: 0L
    val fromFifty = when {
        yards >= 60 -> s("fgm_60p")
        yards >= 50 -> s("fgm_50_59")
        else -> 0L
    }
    return s("fgm") + s(fantasyFieldGoalKey(yards)) + fromFifty + s("fgm_yds") * yards + s("fgm_yds_over_30") * maxOf(yards - 30, 0)
}

/** Sleeper's name for a catch of [yards]. */
private fun receptionLengthKey(yards: Int): String = when {
    yards < 5 -> "rec_0_4"
    yards < 10 -> "rec_5_9"
    yards < 20 -> "rec_10_19"
    yards < 30 -> "rec_20_29"
    yards < 40 -> "rec_30_39"
    else -> "rec_40p"
}

/** Sleeper's name for a field goal of [yards]. */
internal fun fantasyFieldGoalKey(yards: Int): String = when {
    yards < 20 -> "fgm_0_19"
    yards < 30 -> "fgm_20_29"
    yards < 40 -> "fgm_30_39"
    yards < 50 -> "fgm_40_49"
    else -> "fgm_50p"
}

internal enum class FantasyStatKind {
    PASS_YARDS, PASS_TD, INTERCEPTIONS_THROWN, QB_RUSH_YARDS,
    RECEPTIONS, RECEIVING_YARDS, CARRIES, RUSHING_YARDS, TOUCHDOWNS,
    FIELD_GOALS, EXTRA_POINTS,
    SACKS, DEF_INTERCEPTIONS, POINTS_ALLOWED
}

internal data class FantasyStat(val kind: FantasyStatKind, val value: Int)

/** A row's short line ("6 rec, 84 yd, 1 TD") from Sleeper's weekly stats; the screen words each part. */
internal fun fantasyStatLine(position: String?, stats: Map<String, Double>): List<FantasyStat> {
    fun v(key: String): Int = (stats[key] ?: 0.0).toInt()
    val out = ArrayList<FantasyStat>()
    fun add(kind: FantasyStatKind, value: Int) { out += FantasyStat(kind, value) }
    when (position) {
        "QB" -> {
            if ("pass_yd" in stats) add(FantasyStatKind.PASS_YARDS, v("pass_yd"))
            if (v("pass_td") > 0) add(FantasyStatKind.PASS_TD, v("pass_td"))
            if (v("pass_int") > 0) add(FantasyStatKind.INTERCEPTIONS_THROWN, v("pass_int"))
            if (v("rush_att") > 0) add(FantasyStatKind.QB_RUSH_YARDS, v("rush_yd"))
            val tds = v("rush_td") + v("rec_td")
            if (tds > 0) add(FantasyStatKind.TOUCHDOWNS, tds)
        }
        "K" -> if ("fgm" in stats || "xpm" in stats) {
            add(FantasyStatKind.FIELD_GOALS, v("fgm"))
            add(FantasyStatKind.EXTRA_POINTS, v("xpm"))
        }
        "DEF" -> if ("sack" in stats || "int" in stats || "pts_allow" in stats) {
            add(FantasyStatKind.SACKS, v("sack"))
            add(FantasyStatKind.DEF_INTERCEPTIONS, v("int"))
            if ("pts_allow" in stats) add(FantasyStatKind.POINTS_ALLOWED, v("pts_allow"))
        }
        else -> {
            if (v("rec") > 0) {
                add(FantasyStatKind.RECEPTIONS, v("rec"))
                add(FantasyStatKind.RECEIVING_YARDS, v("rec_yd"))
            }
            if (v("rush_att") > 0) {
                add(FantasyStatKind.CARRIES, v("rush_att"))
                add(FantasyStatKind.RUSHING_YARDS, v("rush_yd"))
            }
            val tds = v("rec_td") + v("rush_td")
            if (tds > 0) add(FantasyStatKind.TOUCHDOWNS, tds)
        }
    }
    return out
}

/** A pop-up's points from hundredths: "+4.4", "+6", "-2", "0". */
internal fun fantasyPointsText(hundredths: Int): String = if (hundredths > 0) "+" + fantasyTotalText(hundredths) else fantasyTotalText(hundredths)

/** A total from hundredths: "148", "126.36", "9.5". */
internal fun fantasyTotalText(hundredths: Int): String {
    val part = abs(hundredths % 100)
    val fraction = if (part == 0) "" else "." + part.toString().padStart(2, '0').trimEnd('0')
    return (if (hundredths < 0) "-" else "") + abs(hundredths / 100) + fraction
}
