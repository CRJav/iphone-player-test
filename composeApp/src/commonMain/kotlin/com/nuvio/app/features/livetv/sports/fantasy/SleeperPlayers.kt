package com.nuvio.app.features.livetv.sports.fantasy

import com.nuvio.app.features.livetv.data.FlatJsonScanner
import com.nuvio.app.features.livetv.data.LiveTvFiles
import com.nuvio.app.features.livetv.model.LiveTvClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlin.coroutines.CoroutineContext

/** One entry of the players' list from its simple fields; null without an id. */
internal fun sleeperPlayerOf(fields: Map<String, String>): SleeperPlayer? {
    fun text(key: String): String? = fields[key]?.trim()?.ifEmpty { null }
    return SleeperPlayer(
        playerId = text("player_id") ?: return null,
        fullName = text("full_name"),
        firstName = text("first_name"),
        lastName = text("last_name"),
        position = text("position"),
        team = text("team"),
        espnId = text("espn_id")
    )
}

/**
 * Sleeper's list of all players: many megabytes, asked at most once a day as Sleeper wants it. It goes to a file and is
 * read from there a piece at a time; only the players asked for are kept in memory. Use from one thread.
 */
internal class SleeperPlayers {
    private val known = HashMap<String, SleeperPlayer>()
    /** Those looked for in the file, found or not. */
    private val asked = HashSet<String>()
    private var failedAt = 0L
    /** When a download was last stopped half-way: the page closed, the app left the front. */
    private var stoppedAt = 0L

    /** Whether waiting for the names makes sense: no list yet, and the last try didn't fail. */
    fun isMissing(): Boolean = failedAt == 0L && !LiveTvFiles.exists(FantasyStore.DIR, FILE)

    /** The players of [ids] the list has; an old list is good enough. */
    suspend fun get(ids: Set<String>): Map<String, SleeperPlayer> {
        if (!asked.containsAll(ids) && LiveTvFiles.exists(FantasyStore.DIR, FILE)) {
            val wanted = asked + ids
            val found = HashMap<String, SleeperPlayer>()
            if (scan(FILE, wanted, found) >= MIN_PLAYERS) {
                known.clear()
                known.putAll(found)
                asked.addAll(wanted)
            } else {
                // Not whole: a new one is due at once.
                LiveTvFiles.delete(FantasyStore.DIR, FILE)
            }
        }
        return known.filterKeys { it in ids }
    }

    fun isDue(nowMs: Long): Boolean =
        nowMs - LiveTvFiles.lastModified(FantasyStore.DIR, FILE) >= KEEP_MS && nowMs - failedAt >= RETRY_MS &&
            nowMs - stoppedAt >= STOPPED_MS

    /** Gets a new list; the old one stays when that fails or the new one is not whole. True when there is a new one. */
    suspend fun refresh(): Boolean {
        try {
            LiveTvFiles.download(SleeperSource.PLAYERS_URL, FantasyStore.DIR, NEW_FILE, userAgent = "Nuvio")
            if (scan(NEW_FILE, emptySet(), HashMap()) >= MIN_PLAYERS && LiveTvFiles.replace(FantasyStore.DIR, NEW_FILE, FILE)) {
                asked.clear()
                failedAt = 0L
                return true
            }
        } catch (e: CancellationException) {
            if (!currentCoroutineContext().isActive) {
                stoppedAt = LiveTvClock.nowMs()
                LiveTvFiles.delete(FantasyStore.DIR, NEW_FILE)
                throw e
            }
        } catch (_: Exception) {
            // Tried again later.
        }
        failedAt = LiveTvClock.nowMs()
        LiveTvFiles.delete(FantasyStore.DIR, NEW_FILE)
        return false
    }

    /** Puts the players of [wanted] in [into]; how many the file has in all, 0 when it is cut off or can't be read. */
    private suspend fun scan(file: String, wanted: Set<String>, into: MutableMap<String, SleeperPlayer>): Int {
        val context: CoroutineContext = currentCoroutineContext()
        return try {
            LiveTvFiles.readChunks(FantasyStore.DIR, file) { chunks ->
                val scanner = FlatJsonScanner { fields ->
                    if (fields["player_id"] in wanted) sleeperPlayerOf(fields)?.let { into[it.playerId] = it }
                }
                for (chunk in chunks) {
                    context.ensureActive()
                    scanner.feedText(chunk)
                }
                scanner.finish()
                scanner.count
            } ?: 0
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            0
        }
    }

    fun clear() {
        known.clear()
        asked.clear()
        failedAt = 0L
        stoppedAt = 0L
    }

    private companion object {
        const val FILE = "players.json"
        const val NEW_FILE = "players_new.json"
        /** Fewer is not the whole list. */
        const val MIN_PLAYERS = 1_000
        const val KEEP_MS = 24 * 60 * 60_000L
        const val RETRY_MS = 30 * 60_000L
        /** Opening and closing the page again and again must not start the big list each time. */
        const val STOPPED_MS = 60_000L
    }
}
