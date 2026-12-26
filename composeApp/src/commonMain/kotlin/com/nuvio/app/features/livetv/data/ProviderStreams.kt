package com.nuvio.app.features.livetv.data

import com.nuvio.app.features.downloads.DownloadStatus
import com.nuvio.app.features.downloads.DownloadsRepository
import com.nuvio.app.features.livetv.model.LiveChannel
import com.nuvio.app.features.livetv.model.LiveTvClock
import com.nuvio.app.features.livetv.model.PlaylistSource
import com.nuvio.app.features.livetv.record.LiveTvRecorder
import com.nuvio.app.features.livetv.sports.cards.JustClosed
import io.ktor.http.decodeURLQueryComponent
import io.ktor.http.encodeURLParameter
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject

/** How many streams an account allows and how many are open on it, all devices together; null: unknown. */
internal data class ProviderStreamCount(val max: Int?, val active: Int?) {
    val known: Boolean get() = max != null && active != null

    /** Known to have no room for one more stream. [own]: this phone's streams there, for when the count doesn't have them yet. */
    fun isFull(own: Int = 0): Boolean = max != null && active != null && maxOf(active, own) >= max

    companion object {
        val UNKNOWN = ProviderStreamCount(null, null)

        /** From an account reply's user_info. "0" allowed streams means the panel doesn't say. */
        fun of(userInfo: JsonObject?): ProviderStreamCount {
            if (userInfo == null || userInfo.optString("auth") == "0") return UNKNOWN
            return ProviderStreamCount(
                max = userInfo.optString("max_connections").trim().toIntOrNull()?.takeIf { it > 0 },
                active = userInfo.optString("active_cons").trim().toIntOrNull()?.takeIf { it >= 0 },
            )
        }
    }
}

/**
 * The account behind a channel: what a provider counts streams on. Two playlists with the same
 * server and username are the same one. Use it as a key; it holds the login, so it is never saved
 * and never prints it.
 */
internal class StreamProvider private constructor(private val identity: String, internal val login: Login?) {
    /** An Xtream login: the account can be asked how many streams are open. */
    internal class Login(val server: String, val username: String, val password: String, val userAgent: String) {
        fun apiUrl(): String = "$server/player_api.php?username=" + username.encodeURLParameter() +
            "&password=" + password.encodeURLParameter()
        override fun toString(): String = "Login(<redacted>)"
    }

    /** False for portals, plain playlists and add-ons: how many streams are open is never known there. */
    val countable: Boolean get() = login != null

    override fun equals(other: Any?): Boolean = other is StreamProvider && other.identity == identity
    override fun hashCode(): Int = identity.hashCode()
    override fun toString(): String = "StreamProvider(countable=$countable, <redacted>)"

    companion object {
        /** http://host:port/(live|movie|series/)user/pass/123.ts */
        private val ACCOUNT_LINK = Regex(
            """^(https?://[^\s?#]+?)/(?:live/|movie/|series/)?([^/\s?#]+)/([^/\s?#]+)/\d+(?:\.[A-Za-z0-9]+)?(?:\?.*)?$""",
            RegexOption.IGNORE_CASE
        )

        /** The provider of a channel of the playlist [sourceId] that plays from [url]. */
        fun of(sourceId: String, url: String, playlists: List<PlaylistSource>): StreamProvider {
            val pl = playlists.firstOrNull { it.id == sourceId }
            pl?.stalker?.let { return StreamProvider("portal|${hostOf(it.portalUrl)}|${it.mac.trim().uppercase()}", null) }
            if (pl?.isStalker == true) return StreamProvider("portal|$sourceId", null)
            // An add-on says itself where its channels come from: one provider per add-on.
            if (pl?.isAddon == true) return StreamProvider("addon|${pl.url}", null)
            if (pl?.isXtream == true) return ofPlaylist(pl) ?: StreamProvider("list|$sourceId", null)
            // Not from a playlist (a sports add-on's stream): only an account of yours counts, a stranger's server isn't asked.
            if (pl == null) return ofLink(url, playlists)?.takeIf { p -> playlists.any { ofPlaylist(it) == p } }
                ?: StreamProvider("list|$sourceId", null)
            // An M3U's channel links say which account they play on; the playlist's own login is for links that don't.
            return ofLink(url, playlists, pl)
                ?: ofPlaylist(pl)
                ?: StreamProvider("list|" + PlaylistSource.tidyLink(pl.url).ifBlank { sourceId }, null)
        }

        /** The provider a stream or file link with a login in it (…/user/pass/123.ts) belongs to; null for other links. */
        fun ofLink(url: String, playlists: List<PlaylistSource>, own: PlaylistSource? = null): StreamProvider? {
            val m = ACCOUNT_LINK.matchEntire(url.substringBefore('|').trim()) ?: return null
            fun dec(v: String) = runCatching { v.replace("+", "%2B").decodeURLQueryComponent() }.getOrDefault(v)
            val raw = Login(PlaylistSource.cleanXtreamServer(m.groupValues[1]), dec(m.groupValues[2]), dec(m.groupValues[3]),
                own?.effectiveUserAgent.orEmpty())
            val direct = ofLogin(raw)
            // Providers often play from another address than the one in the playlist: the same
            // username and password there is the same account.
            val known = (listOfNotNull(own) + playlists).mapNotNull(::ofPlaylist)
            return known.firstOrNull { it == direct }
                ?: known.firstOrNull { it.login?.username == raw.username && it.login?.password == raw.password }
                ?: direct
        }

        private fun ofPlaylist(pl: PlaylistSource): StreamProvider? = when {
            pl.isXtream -> Login(pl.xtreamBase(), pl.xtreamUsername.trim(), pl.xtreamPassword.trim(), pl.effectiveUserAgent)
            else -> pl.m3uLogin?.let { (server, user, pass) -> Login(server, user, pass, pl.effectiveUserAgent) }
        }?.takeIf { it.server.isNotBlank() && it.username.isNotBlank() && it.password.isNotBlank() }?.let(::ofLogin)

        private fun ofLogin(login: Login) = StreamProvider("login|${hostOf(login.server)}|${login.username}", login)

        /** Host and folder only: the same server is often reached over http and https, on two ports. */
        private fun hostOf(server: String): String {
            val rest = server.trim().substringAfter("://").trimEnd('/')
            val host = rest.substringBefore('/').substringAfterLast('@').substringBefore(':').lowercase()
            return host + rest.substringAfter('/', "").let { if (it.isEmpty()) "" else "/$it" }
        }
    }
}

/** Asks an account for its counts: one request, short, the answer (also "unknown") kept a moment. */
internal class ProviderStreamCounts(
    private val scope: CoroutineScope,
    private val now: () -> Long = LiveTvClock::nowMs,
    private val ask: suspend (StreamProvider.Login) -> ProviderStreamCount,
) {
    private class Answer(val at: Long, val count: ProviderStreamCount)

    private val lock = SynchronizedObject()
    private val answers = HashMap<StreamProvider, Answer>()
    private val asking = HashMap<StreamProvider, Deferred<ProviderStreamCount>>()

    suspend fun fresh(provider: StreamProvider): ProviderStreamCount {
        val login = provider.login ?: return ProviderStreamCount.UNKNOWN
        val job = synchronized(lock) {
            answers[provider]?.takeIf { now() - it.at in 0 until KEEP_MS }?.let { return it.count }
            // In its own scope: a caller that gives up doesn't take the answer from the others.
            asking[provider] ?: scope.async(start = CoroutineStart.LAZY) {
                val answer = try {
                    withTimeoutOrNull(TIMEOUT_MS) { ask(login) }
                } catch (_: Exception) {
                    // Never passed on or logged: the message can hold the address with the login.
                    null
                }
                val count = answer ?: ProviderStreamCount.UNKNOWN
                synchronized(lock) {
                    answers[provider] = Answer(now(), count)
                    asking.remove(provider)
                }
                count
            }.also { asking[provider] = it }
        }
        return job.await()
    }

    /** [fresh] without the answer that was kept. */
    suspend fun again(provider: StreamProvider): ProviderStreamCount {
        synchronized(lock) { answers.remove(provider) }
        return fresh(provider)
    }

    companion object {
        const val TIMEOUT_MS = 4_000L
        const val KEEP_MS = 15_000L
    }
}

/**
 * Which accounts a backup may open on, for one channel that failed: the app must not take someone else's stream by itself.
 *  - The failed channel's own account: yes, its stream is gone; no when the provider said that the connection limit is
 *    reached ([overLimit]), or the backup would push the other device off.
 *  - Another account: no when it is known to have no stream free. Not knowing is no reason to leave a dead channel on.
 *
 * All its questions together wait [BUDGET_MS] at most; an account that hasn't answered by then is unknown. "Full" on an
 * account this phone left a moment ago can be its own old stream: [askAgain], for when nothing else is left.
 */
internal class BackupRoom(
    private val failed: StreamProvider,
    private val overLimit: Boolean,
    /** This phone's own streams there, beyond the player's. */
    private val own: (StreamProvider) -> Int,
    /** For an account this phone has just left: when its count can be trusted again. Null for others. */
    private val lookAgainAt: (StreamProvider) -> Long?,
    private val now: () -> Long = LiveTvClock::nowMs,
    private val ask: suspend (provider: StreamProvider, again: Boolean) -> ProviderStreamCount,
) {
    private var budgetMs = BUDGET_MS
    private val counts = HashMap<StreamProvider, ProviderStreamCount>()
    private val justLeft = HashMap<StreamProvider, Long>()

    /** A backup was left out: there was one, but no stream for it. */
    var leftOut = false
        private set

    suspend fun leavesOut(wanted: StreamProvider): Boolean {
        val out = when {
            wanted == failed -> overLimit
            !wanted.countable -> false
            else -> {
                if (wanted !in counts) look(wanted)
                isFull(wanted)
            }
        }
        if (out) leftOut = true
        return out
    }

    /**
     * Waits until the count of an account left a moment ago can be trusted, and asks it once more. True: one has room now
     * (or doesn't say), search again. False: none is left to ask.
     */
    suspend fun askAgain(): Boolean {
        while (true) {
            val (provider, at) = justLeft.entries.minByOrNull { it.value }?.toPair() ?: return false
            justLeft.remove(provider)
            delay((at - now()).coerceIn(0L, JustClosed.LAG_MS))
            counts[provider] = ask(provider, true)
            if (!isFull(provider)) return true
        }
    }

    private suspend fun look(wanted: StreamProvider) {
        val again = lookAgainAt(wanted)
        val began = now()
        // Also with the time used up: an answer that is there already still counts.
        val count = withTimeoutOrNull(budgetMs.coerceAtLeast(1L)) { ask(wanted, false) }
        budgetMs -= (now() - began).coerceAtLeast(0L)
        counts[wanted] = count ?: ProviderStreamCount.UNKNOWN
        if (again != null && isFull(wanted)) justLeft[wanted] = again
    }

    private fun isFull(provider: StreamProvider): Boolean = counts[provider]?.isFull(own(provider)) == true

    companion object {
        const val BUDGET_MS = 2_000L
    }
}

/**
 * After "too many connections" the channel that failed isn't opened again: the stream in its place is another device's.
 * One exception, or changing channel on an account with one stream would break: the provider may still count the stream
 * this phone closed for this channel. Then the channel gets one more try.
 */
internal object RetryAfterLimit {
    const val WAIT_MS = 3_000L
    const val ASK_MS = 2_000L
    /** The old stream is let go of a moment after the new channel is picked. */
    const val HANDOVER_MS = 5_000L

    /**
     * Until when the error can come from this phone's own old stream; null: it can't. [lookAgainAt]: of the channel's
     * account, at the channel's first failure. Only a stream closed for the viewer's pick at [pickedAt] counts: the app's
     * own reopening of a channel that was cut off marks the account as left too, and that says nothing of the other device.
     */
    fun oldStreamUntil(lookAgainAt: Long?, pickedAt: Long): Long? =
        lookAgainAt?.takeIf { it - JustClosed.LAG_MS <= pickedAt + HANDOVER_MS }

    /**
     * Waits a moment, asks the account past the answer that was kept, and says whether to try the channel once more.
     * [own]: this phone's other streams there. "Full" by one stream more than those can be the old one; by two it can't.
     */
    suspend fun mayRetry(oldStreamUntil: Long?, own: () -> Int, now: () -> Long, ask: suspend () -> ProviderStreamCount): Boolean {
        if (oldStreamUntil == null || now() >= oldStreamUntil) return false
        delay(WAIT_MS)
        val count = withTimeoutOrNull(ASK_MS) { ask() } ?: ProviderStreamCount.UNKNOWN
        return !heldByOthers(count, own())
    }

    private fun heldByOthers(count: ProviderStreamCount, own: Int): Boolean =
        count.max != null && count.active != null && count.active - own - 1 >= count.max
}

/**
 * Which provider account a channel plays on, how many streams are open there, and which of them are
 * this phone's own (beyond the player). For automatic starts and switches, which must not push
 * someone else's stream off an account that allows only one.
 */
internal object ProviderStreams {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val client = XtreamClient()
    private val counts = ProviderStreamCounts(scope) { login -> client.accountInfo(login.apiUrl(), login.userAgent).streams }

    private val lock = SynchronizedObject()
    private val held = HashMap<Any, LiveChannel>()
    private val justClosed = JustClosed<StreamProvider>()

    fun providerOf(channel: LiveChannel): StreamProvider =
        StreamProvider.of(channel.sourceId, channel.url, LiveTvPreferences.playlists.value)

    /** The account's counts now (at most 15 s old). The provider can be some seconds behind after a stream closes. */
    suspend fun fresh(provider: StreamProvider): ProviderStreamCount = counts.fresh(provider)

    /** [fresh] without the answer that was kept: for an account this phone has just left. */
    suspend fun again(provider: StreamProvider): ProviderStreamCount = counts.again(provider)

    /** Which accounts a backup for [failed] may open on. [overLimit]: its provider said that the connection limit is reached. */
    fun roomFor(failed: LiveChannel, overLimit: Boolean = false): BackupRoom = BackupRoom(
        failed = providerOf(failed),
        overLimit = overLimit,
        own = { besidesPlayer()[it] ?: 0 },
        lookAgainAt = ::lookAgainAt,
        ask = { provider, again -> if (again) counts.again(provider) else counts.fresh(provider) },
    )

    /** See [RetryAfterLimit]. */
    suspend fun mayRetryAfterLimit(account: StreamProvider, oldStreamUntil: Long?): Boolean =
        RetryAfterLimit.mayRetry(oldStreamUntil, { besidesPlayer()[account] ?: 0 }, LiveTvClock::nowMs) { counts.again(account) }

    /** This phone has just closed a stream there: the provider may count it some seconds longer. */
    fun left(provider: StreamProvider) = synchronized(lock) { justClosed.left(provider, LiveTvClock.nowMs()) }

    /** Whether this phone closed a stream there in the last 30 s, so that "full" may be its own old stream. */
    fun leftRecently(provider: StreamProvider): Boolean = lookAgainAt(provider) != null

    /** When the count of an account left in the last 30 s can be trusted again (clock time); null for any other. */
    fun lookAgainAt(provider: StreamProvider): Long? = synchronized(lock) { justClosed.lookAgainAt(provider, LiveTvClock.nowMs()) }

    /** A stream opened outside the player and the recorder (a preview, a Multiview pane), until closed. */
    fun hold(channel: LiveChannel): AutoCloseable {
        val token = Any()
        synchronized(lock) { held[token] = channel }
        return AutoCloseable {
            val open = synchronized(lock) { held.remove(token) }
            if (open != null) left(providerOf(open))
        }
    }

    /** Accounts a recording or a catch-up save is reading from now, with how many. */
    fun recording(): Map<StreamProvider, Int> = countOf(LiveTvRecorder.writingChannels().map(::providerOf))

    /**
     * Every stream this phone holds now apart from the player's own: recordings and catch-up saves,
     * previews and Multiview panes, and movies or episodes being downloaded from an account.
     */
    fun besidesPlayer(): Map<StreamProvider, Int> {
        val playlists = LiveTvPreferences.playlists.value
        val live = LiveTvRecorder.writingChannels() + synchronized(lock) { held.values.toList() }
        val files = DownloadsRepository.uiState.value.items.filter { it.status == DownloadStatus.Downloading }
        return countOf(live.map { StreamProvider.of(it.sourceId, it.url, playlists) } +
            files.mapNotNull { StreamProvider.ofLink(it.sourceUrl, playlists) })
    }

    private fun countOf(list: List<StreamProvider>): Map<StreamProvider, Int> = list.groupingBy { it }.eachCount()
}
