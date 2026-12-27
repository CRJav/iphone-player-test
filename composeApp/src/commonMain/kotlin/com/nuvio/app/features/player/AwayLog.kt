package com.nuvio.app.features.player

import com.nuvio.app.features.livetv.data.CivilTime
import com.nuvio.app.features.livetv.data.LiveTvDirs
import com.nuvio.app.features.livetv.data.LiveTvFiles
import com.nuvio.app.features.livetv.data.LiveTvTimeZones
import com.nuvio.app.features.livetv.model.LiveTvClock
import com.nuvio.app.features.livetv.sports.SportsPlatform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What happened around channel changes away from the app. Never an address, login or token; channel names are allowed. */
object AwayLog {
    private const val MAX_LINES = 400
    private const val FILE = "away_log.txt"
    private const val SAVE_EVERY_MS = 5_000L // was 1_000: the heartbeat adds a line a second during a switch

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _lines = MutableStateFlow(
        runCatching { LiveTvFiles.readSmall(LiveTvDirs.STATE, FILE) }.getOrNull()
            ?.lines()?.filter { it.isNotBlank() }?.takeLast(MAX_LINES).orEmpty(),
    )

    /** Newest last, at most 400, kept over a restart. */
    val lines: StateFlow<List<String>> = _lines.asStateFlow()

    init {
        val loaded = _lines.value
        scope.launch {
            _lines.collect { lines ->
                if (lines === loaded) return@collect
                runCatching { LiveTvFiles.writeSmall(LiveTvDirs.STATE, FILE, lines.joinToString("\n")) }
                delay(SAVE_EVERY_MS)
            }
        }
    }

    fun add(text: String) {
        val line = "${time()}  ${awayLogText(text)}"
        _lines.update { (it + line).takeLast(MAX_LINES) }
    }

    fun clear() {
        _lines.value = emptyList()
    }

    private fun time(): String = runCatching {
        awayLogTime(CivilTime.at(LiveTvClock.nowMs(), LiveTvTimeZones.SYSTEM), SportsPlatform.countryCode())
    }.getOrDefault("--")
}

/** "02/11 20:15:00"; the month first in the US, by the phone's region like the app's other dates (SportsDates). */
internal fun awayLogTime(t: CivilTime, country: String): String {
    fun two(value: Int) = value.toString().padStart(2, '0')
    val date = if (country == "US") "${two(t.month)}/${two(t.day)}" else "${two(t.day)}/${two(t.month)}"
    return "$date ${two(t.hour)}:${two(t.minute)}:${two(t.second)}"
}

private val ADDRESS = Regex("""\w+://\S+|\S+@\S+|(?:[\w-]+\.)+[a-z]{2,}[:/]\S+""", RegexOption.IGNORE_CASE)
private val LOGIN = Regex("""\b(?:user(?:name)?|pass(?:word)?|token)=\S+""", RegexOption.IGNORE_CASE)

/** One line, without addresses, also those without "http://", and logins. */
internal fun awayLogText(text: String): String = text.replace(ADDRESS, "<link>").replace(LOGIN, "<login>").replace('\n', ' ').replace('\r', ' ')
