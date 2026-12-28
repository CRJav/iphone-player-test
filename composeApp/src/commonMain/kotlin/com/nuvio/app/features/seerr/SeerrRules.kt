package com.nuvio.app.features.seerr

import kotlin.time.Instant

/** Seerr's MediaStatus numbers, which start at 1. A missing or unknown one reads as [UNKNOWN]. */
internal enum class SeerrAvailability(val code: Int) {
    UNKNOWN(1),
    PENDING(2),
    PROCESSING(3),
    PARTIALLY_AVAILABLE(4),
    AVAILABLE(5),
    BLOCKLISTED(6),
    DELETED(7);

    /** There, wholly or in part: Seerr takes no request for it. */
    val isThere: Boolean get() = this == AVAILABLE || this == PARTIALLY_AVAILABLE
    val isRequested: Boolean get() = this == PENDING || this == PROCESSING

    companion object {
        fun fromCode(code: Int?): SeerrAvailability = entries.firstOrNull { it.code == code } ?: UNKNOWN
    }
}

/** A running download: 0-100 over all its items, and when the last of them is due (ISO 8601), if known. */
internal data class SeerrDownload(val percent: Int, val etaIso: String?)

/** A request that is neither declined nor completed, in either quality. [seasons] is empty for a film. */
internal data class SeerrOpenRequest(val seasons: Set<Int> = emptySet())

internal data class SeerrSeason(
    val number: Int,
    val status: SeerrAvailability,
    val status4k: SeerrAvailability = SeerrAvailability.UNKNOWN,
) {
    val isThere: Boolean get() = status.isThere || status4k.isThere
    val isRequested: Boolean get() = status.isRequested || status4k.isRequested
}

/**
 * What Seerr knows of a title; the defaults are a title it has never seen. Standard and 4K count alike: a 4K file or
 * a 4K request is reason enough not to request the title again. Seerr also files a plain request that was met by a
 * 2160p file under 4K, where the standard status can stay "processing" for good.
 */
internal data class SeerrStatus(
    val status: SeerrAvailability = SeerrAvailability.UNKNOWN,
    val status4k: SeerrAvailability = SeerrAvailability.UNKNOWN,
    val download: SeerrDownload? = null,
    val openRequests: List<SeerrOpenRequest> = emptyList(),
    /** The seasons Seerr has a status for. */
    val seasons: List<SeerrSeason> = emptyList(),
    /** Every season the series has, without the specials (season 0), which "all" leaves out in Seerr too. */
    val allSeasons: List<Int> = emptyList(),
)

/** What a request asks for. Always in standard quality. */
internal sealed interface SeerrSend {
    data object Film : SeerrSend
    data object AllSeasons : SeerrSend
    data class Seasons(val numbers: List<Int>) : SeerrSend
}

internal sealed interface SeerrButton {
    data class Request(val send: SeerrSend) : SeerrButton
    data object Waiting : SeerrButton
    data class Downloading(val download: SeerrDownload) : SeerrButton
    data object InJellyfin : SeerrButton
}

internal sealed interface SeerrView {
    data object Hidden : SeerrView
    data class Single(val button: SeerrButton) : SeerrView

    /** Only [seasons] are there. [rest] is null when nothing is left to request. */
    data class Partial(val seasons: List<Int>, val rest: SeerrButton?) : SeerrView
}

internal fun seerrView(title: SeerrStatus, isSeries: Boolean): SeerrView = when {
    title.status == SeerrAvailability.BLOCKLISTED || title.status4k == SeerrAvailability.BLOCKLISTED -> SeerrView.Hidden
    title.status == SeerrAvailability.AVAILABLE || title.status4k == SeerrAvailability.AVAILABLE ->
        SeerrView.Single(SeerrButton.InJellyfin)
    isSeries -> seriesView(title)
    else -> SeerrView.Single(filmButton(title))
}

private fun filmButton(title: SeerrStatus): SeerrButton = when {
    // "Partly there" says nothing about a film: as in the TV app, it is there.
    title.status.isThere || title.status4k.isThere -> SeerrButton.InJellyfin
    title.download != null -> SeerrButton.Downloading(title.download)
    title.isAskedFor() -> SeerrButton.Waiting
    else -> SeerrButton.Request(SeerrSend.Film)
}

private fun seriesView(title: SeerrStatus): SeerrView {
    val there = title.seasons.filter { it.number > 0 && it.isThere }.map { it.number }.distinct().sorted()
    val missing = title.missingSeasons()
    if (there.isNotEmpty()) {
        val rest = when {
            title.download != null -> SeerrButton.Downloading(title.download)
            missing.isNotEmpty() -> SeerrButton.Request(SeerrSend.Seasons(missing))
            title.allSeasons.any { it !in there } -> SeerrButton.Waiting
            else -> null
        }
        return SeerrView.Partial(there, rest)
    }
    return SeerrView.Single(
        when {
            title.download != null -> SeerrButton.Downloading(title.download)
            title.isAskedFor() || title.seasons.any { it.number > 0 && it.isRequested } -> SeerrButton.Waiting
            // Partly there, but no regular season is: only specials, or Seerr doesn't say which.
            title.status.isThere || title.status4k.isThere ->
                if (title.seasons.isNotEmpty() && missing.isNotEmpty()) {
                    SeerrButton.Request(SeerrSend.Seasons(missing))
                } else {
                    SeerrButton.InJellyfin
                }
            else -> SeerrButton.Request(SeerrSend.AllSeasons)
        },
    )
}

private fun SeerrStatus.isAskedFor(): Boolean =
    status.isRequested || status4k.isRequested || openRequests.isNotEmpty()

/** The regular seasons that are neither there nor requested, in either quality. */
internal fun SeerrStatus.missingSeasons(): List<Int> {
    // A request that doesn't name its seasons can cover any of them.
    if (openRequests.any { it.seasons.isEmpty() }) return emptyList()
    // The title as a whole is being processed and nothing says which season: it can be any of them.
    val unexplained = (status.isRequested || status4k.isRequested) &&
        openRequests.isEmpty() && seasons.none { it.isRequested }
    if (unexplained) return emptyList()
    val taken = seasons.filter { it.isThere || it.isRequested }.mapTo(mutableSetOf()) { it.number }
    openRequests.forEach { taken += it.seasons }
    return allSeasons.filter { it > 0 && it !in taken }.distinct().sorted()
}

/**
 * What a press may send after the fresh answer [title]; null sends nothing. [rest] is the button that was pressed:
 * when the fresh answer no longer shows that button as a request, the page shows the new state instead.
 */
internal fun seerrMaySend(title: SeerrStatus, isSeries: Boolean, rest: Boolean): SeerrSend? {
    val button = when (val view = seerrView(title, isSeries)) {
        SeerrView.Hidden -> null
        is SeerrView.Single -> view.button.takeUnless { rest }
        is SeerrView.Partial -> view.rest.takeIf { rest }
    }
    val send = (button as? SeerrButton.Request)?.send
    return send.takeUnless { it is SeerrSend.Seasons && it.numbers.isEmpty() }
}

/** The kept answer once [send] is accepted: requested, without asking Seerr again. */
internal fun SeerrStatus.afterSending(send: SeerrSend): SeerrStatus = copy(
    openRequests = openRequests + SeerrOpenRequest(
        when (send) {
            SeerrSend.Film -> emptySet()
            SeerrSend.AllSeasons -> allSeasons.toSet()
            is SeerrSend.Seasons -> send.numbers.toSet()
        },
    ),
)

internal const val SEERR_KEEP_MS = 10 * 60_000L

internal fun seerrAnswerIsFresh(askedAtMs: Long, nowMs: Long): Boolean = nowMs - askedAtMs in 0 until SEERR_KEEP_MS

/** Seerr is only asked again and again while the title is downloading. */
internal fun seerrMayPoll(title: SeerrStatus, isSeries: Boolean): Boolean = when (val view = seerrView(title, isSeries)) {
    SeerrView.Hidden -> false
    is SeerrView.Single -> view.button is SeerrButton.Downloading
    is SeerrView.Partial -> view.rest is SeerrButton.Downloading
}

/** Every 20 s; every minute after three failures in a row, so a dead connection isn't asked at full speed for good. */
internal fun seerrPollDelayMs(failures: Int): Long = if (failures >= 3) 60_000L else 20_000L

/** "1–2", "1, 3", "1–3, 5". */
internal fun seerrSeasonNumbers(seasons: List<Int>): String {
    val runs = mutableListOf<IntRange>()
    seasons.distinct().sorted().forEach { season ->
        val last = runs.lastOrNull()
        if (last != null && season == last.last + 1) {
            runs[runs.lastIndex] = last.first..season
        } else {
            runs.add(season..season)
        }
    }
    return runs.joinToString(", ") { if (it.first == it.last) "${it.first}" else "${it.first}–${it.last}" }
}

/** Minutes left, rounded up; 0 for less than one; null when unknown or already past. */
internal fun SeerrDownload.minutesLeft(nowMs: Long): Int? {
    val dueMs = etaIso?.let { iso -> runCatching { Instant.parse(iso).toEpochMilliseconds() }.getOrNull() } ?: return null
    val left = dueMs - nowMs
    return when {
        left <= 0 -> null
        left < 60_000 -> 0
        else -> ((left + 59_999) / 60_000).toInt()
    }
}

private val SEERR_ADDRESS =
    Regex("""(https?)://(\[[0-9a-f:.]+]|[^\s/:?#@\[\]]+)(:\d{1,5})?(/[^\s?#]*)?(?:[?#]\S*)?""", RegexOption.IGNORE_CASE)

/**
 * The address to keep: http or https, with its sub-path and without a slash at the end; https when none is given.
 * Null when it isn't one. A name or password inside the address is refused, since the address is shown in Settings.
 */
internal fun normalizeSeerrAddress(typed: String): String? {
    val trimmed = typed.trim()
    val match = SEERR_ADDRESS.matchEntire(if ("://" in trimmed) trimmed else "https://$trimmed") ?: return null
    val (scheme, host, port, path) = match.destructured
    return "${scheme.lowercase()}://$host$port${path.trimEnd('/')}"
}

private val SESSION_COOKIE = Regex("""(?:^|[,\s])(connect\.sid=[^;,\s]+)""")

/** The session cookie as "name=value". iOS joins several Set-Cookie headers into one, separated by commas. */
internal fun seerrSessionCookie(setCookieHeaders: List<String>): String? =
    setCookieHeaders.firstNotNullOfOrNull { SESSION_COOKIE.find(it)?.groupValues?.get(1) }
