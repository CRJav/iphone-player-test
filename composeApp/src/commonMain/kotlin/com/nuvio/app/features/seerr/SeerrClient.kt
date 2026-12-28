package com.nuvio.app.features.seerr

import co.touchlab.kermit.Logger
import io.ktor.http.HttpMethod
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** An answer to a question about a title. */
internal sealed interface SeerrReply {
    data class Known(val title: SeerrStatus) : SeerrReply
    data object SignedOut : SeerrReply
    data object Failed : SeerrReply
}

/** What became of a request that was sent. */
internal enum class SeerrSent {
    SENT,

    /** Seerr made nothing new, because everything asked for is there or requested already. Not an error. */
    ALREADY,
    SIGNED_OUT,
    REFUSED,

    /** It may have arrived: it is never sent again without a fresh question. */
    UNKNOWN,
}

internal enum class SeerrAccount { JELLYFIN, LOCAL }

internal enum class SeerrSignInProblem { ADDRESS, UNREACHABLE, REDIRECT, NEEDS_EMAIL, WRONG, NO_ACCESS, DISABLED, JELLYFIN_UNREACHABLE, OTHER }

internal sealed interface SeerrSignIn {
    class Done(val cookie: String, val user: String) : SeerrSignIn
    data class Problem(val problem: SeerrSignInProblem) : SeerrSignIn
}

/** Asks one Seerr server. Nothing here logs or hands on an address, a cookie, a name or a password. */
internal object SeerrClient {
    private val log = Logger.withTag("Seerr")

    suspend fun signIn(address: String, account: SeerrAccount, name: String, password: String): SeerrSignIn {
        val (path, body) = when (account) {
            SeerrAccount.JELLYFIN ->
                "auth/jellyfin" to seerrJson.encodeToString(JellyfinSignInDto.serializer(), JellyfinSignInDto(name, password))
            SeerrAccount.LOCAL ->
                "auth/local" to seerrJson.encodeToString(LocalSignInDto.serializer(), LocalSignInDto(name, password))
        }
        val answer = SeerrHttp.send(HttpMethod.Post, api(address, path), cookie = null, json = body)
        return seerrSignIn(account, answer).also {
            if (it is SeerrSignIn.Problem) log.w { "Sign-in failed: ${it.problem} (${answer?.status})" }
        }
    }

    suspend fun signOut(address: String, cookie: String) {
        SeerrHttp.send(HttpMethod.Post, api(address, "auth/logout"), cookie)
    }

    suspend fun title(address: String, cookie: String, tmdbId: Int, isSeries: Boolean): SeerrReply {
        val path = if (isSeries) "tv/$tmdbId" else "movie/$tmdbId"
        val answer = SeerrHttp.send(HttpMethod.Get, api(address, path), cookie) ?: return SeerrReply.Failed
        return seerrReply(answer, tmdbId).also {
            if (it !is SeerrReply.Known) log.w { "Status question failed (${answer.status})" }
        }
    }

    suspend fun request(address: String, cookie: String, tmdbId: Int, send: SeerrSend): SeerrSent {
        val answer = SeerrHttp.send(HttpMethod.Post, api(address, "request"), cookie, seerrRequestBody(tmdbId, send))
        return seerrSent(answer).also { log.i { "Request: $it (${answer?.status})" } }
    }

    private fun api(address: String, path: String) = "$address/api/v1/$path"
}

private val seerrJson = Json { ignoreUnknownKeys = true }

/** Seerr answers 401, or 403 with this sentence, when the session is no longer known. A 403 without it is a refusal. */
private fun SeerrAnswer.signedOut(): Boolean =
    status == 401 || (status == 403 && body.contains("permission to access this endpoint", ignoreCase = true))

/**
 * Only an answer about [tmdbId] itself counts: a proxy's page or another JSON must never read as "not in Seerr",
 * which would allow a request. A 404 doesn't say that either, since a wrong path or a proxy gives it too. Only a 200
 * for this title without mediaInfo does.
 */
internal fun seerrReply(answer: SeerrAnswer, tmdbId: Int): SeerrReply = when {
    answer.signedOut() -> SeerrReply.SignedOut
    answer.status != 200 -> SeerrReply.Failed
    else -> try {
        val title = seerrJson.decodeFromString(TitleDto.serializer(), answer.body)
        if (title.id == tmdbId) SeerrReply.Known(title.toStatus()) else SeerrReply.Failed
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        SeerrReply.Failed
    }
}

internal fun seerrSent(answer: SeerrAnswer?): SeerrSent = when {
    answer == null -> SeerrSent.UNKNOWN
    answer.status == 201 -> SeerrSent.SENT
    // 202: no seasons left to request. 409: the same request exists.
    answer.status == 202 || answer.status == 409 -> SeerrSent.ALREADY
    answer.signedOut() -> SeerrSent.SIGNED_OUT
    answer.status in 400..499 -> SeerrSent.REFUSED
    else -> SeerrSent.UNKNOWN
}

/** Never names a server, a profile or a folder, so Seerr's own defaults hold; "all" leaves the specials to Seerr. */
internal fun seerrRequestBody(tmdbId: Int, send: SeerrSend): String = when (send) {
    SeerrSend.Film -> """{"mediaType":"movie","mediaId":$tmdbId,"is4k":false}"""
    SeerrSend.AllSeasons -> """{"mediaType":"tv","mediaId":$tmdbId,"is4k":false,"seasons":"all"}"""
    is SeerrSend.Seasons -> """{"mediaType":"tv","mediaId":$tmdbId,"is4k":false,"seasons":[${send.numbers.joinToString(",")}]}"""
}

/** Seerr's reason decides first, then the status, so a reworded server still gets the right line. */
internal fun seerrSignIn(account: SeerrAccount, answer: SeerrAnswer?): SeerrSignIn {
    if (answer == null) return SeerrSignIn.Problem(SeerrSignInProblem.UNREACHABLE)
    if (answer.status in 300..399) return SeerrSignIn.Problem(SeerrSignInProblem.REDIRECT)
    if (answer.status !in 200..299) {
        val reason = runCatching { seerrJson.decodeFromString(ErrorDto.serializer(), answer.body) }.getOrNull()
            ?.let { it.message ?: it.error }.orEmpty().trim().lowercase()
        return SeerrSignIn.Problem(
            when {
                "disabled" in reason -> SeerrSignInProblem.DISABLED
                account == SeerrAccount.LOCAL ->
                    if (answer.status == 401 || answer.status == 403) SeerrSignInProblem.WRONG else SeerrSignInProblem.OTHER
                "invalid_credentials" in reason -> SeerrSignInProblem.WRONG
                "connection_error" in reason || "invalid_url" in reason -> SeerrSignInProblem.JELLYFIN_UNREACHABLE
                reason.startsWith("access denied") || answer.status == 403 -> SeerrSignInProblem.NO_ACCESS
                answer.status == 401 -> SeerrSignInProblem.WRONG
                else -> SeerrSignInProblem.OTHER
            },
        )
    }
    val cookie = seerrSessionCookie(answer.setCookies)
    val user = runCatching { seerrJson.decodeFromString(UserDto.serializer(), answer.body) }.getOrNull()
    if (cookie == null || user == null) return SeerrSignIn.Problem(SeerrSignInProblem.OTHER)
    val label = user.displayName?.takeIf { it.isNotBlank() } ?: user.email?.takeIf { it.isNotBlank() } ?: "#${user.id}"
    return SeerrSignIn.Done(cookie, label)
}

private fun TitleDto.toStatus(): SeerrStatus {
    val regular = seasons.orEmpty().map { it.seasonNumber }.filter { it > 0 }
    val media = mediaInfo ?: return SeerrStatus(allSeasons = regular)
    return SeerrStatus(
        status = SeerrAvailability.fromCode(media.status),
        status4k = SeerrAvailability.fromCode(media.status4k),
        download = media.downloadStatus.orEmpty().toDownload() ?: media.downloadStatus4k.orEmpty().toDownload(),
        openRequests = media.requests.orEmpty()
            .filter { it.status != REQUEST_DECLINED && it.status != REQUEST_COMPLETED }
            .map { request -> SeerrOpenRequest(request.seasons.orEmpty().mapTo(mutableSetOf()) { it.seasonNumber }) },
        seasons = media.seasons.orEmpty().map {
            SeerrSeason(it.seasonNumber, SeerrAvailability.fromCode(it.status), SeerrAvailability.fromCode(it.status4k))
        },
        allSeasons = regular,
    )
}

/** One item per file (a series has one per episode). The latest time is when all of it is done; ISO times in UTC sort as text. */
private fun List<DownloadDto>.toDownload(): SeerrDownload? {
    if (isEmpty()) return null
    val size = sumOf { it.size ?: 0.0 }
    val left = sumOf { it.sizeLeft ?: 0.0 }
    val percent = if (size > 0.0) ((size - left) / size * 100).toInt().coerceIn(0, 100) else 0
    return SeerrDownload(percent, mapNotNull { it.estimatedCompletionTime }.maxOrNull())
}

// Seerr's MediaRequestStatus. A failed request (4) stays open: Seerr refuses a second one beside it.
private const val REQUEST_DECLINED = 3
private const val REQUEST_COMPLETED = 5

@Serializable
private class LocalSignInDto(val email: String, val password: String)

@Serializable
private class JellyfinSignInDto(val username: String, val password: String)

@Serializable
private class UserDto(val id: Int, val email: String? = null, val displayName: String? = null)

@Serializable
private class ErrorDto(val message: String? = null, val error: String? = null)

// Seerr can send null for any list, so none of them relies on a default alone.
@Serializable
private class TitleDto(val id: Int, val mediaInfo: MediaDto? = null, val seasons: List<SeasonDto>? = null)

@Serializable
private class MediaDto(
    val status: Int? = null,
    val status4k: Int? = null,
    val downloadStatus: List<DownloadDto>? = null,
    val downloadStatus4k: List<DownloadDto>? = null,
    val requests: List<RequestDto>? = null,
    val seasons: List<SeasonDto>? = null,
)

/** Standard and 4K requests alike: either keeps the title from being requested again. */
@Serializable
private class RequestDto(val status: Int? = null, val seasons: List<SeasonDto>? = null)

@Serializable
private class SeasonDto(val seasonNumber: Int, val status: Int? = null, val status4k: Int? = null)

@Serializable
private class DownloadDto(val size: Double? = null, val sizeLeft: Double? = null, val estimatedCompletionTime: String? = null)
