package com.nuvio.app.features.livetv.sports.replays

import com.nuvio.app.features.livetv.data.LiveTvPreferences
import com.nuvio.app.features.livetv.model.LiveTvClock
import com.nuvio.app.features.livetv.model.LiveTvSettings
import com.nuvio.app.features.livetv.model.LiveUserState
import com.nuvio.app.features.livetv.model.PlaylistSource
import com.nuvio.app.features.livetv.ondemand.OnDemandRepository
import com.nuvio.app.features.livetv.ondemand.OnDemandStore
import com.nuvio.app.features.livetv.ondemand.VodCategory
import com.nuvio.app.features.livetv.ondemand.VodItem
import com.nuvio.app.features.livetv.ondemand.VodKind
import com.nuvio.app.features.livetv.ondemand.VodSort
import com.nuvio.app.features.livetv.ondemand.vodHidden
import com.nuvio.app.features.livetv.parental.ParentalControls
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile

/** One film that is ([sure]) or may be the replay. */
internal data class ReplayFind(val item: VodItem, val sure: Boolean)

/** What decides which films may show: with any change a search's results are no longer good. */
internal data class ReplayPolicy(
    val profile: Int,
    /** On Demand itself, which a profile can switch off. */
    val onDemand: Boolean,
    val catalogVersion: Int,
    val providers: Set<String>,
    val hiddenCategories: Set<String>,
    val hiddenPlaylists: Set<String>,
    val lockedGroups: Set<String>,
    val unlocked: Set<String>,
    val pinOn: Boolean,
    val lockAdult: Boolean,
) {
    /** False: there is no film list to look in. */
    val hasProviders: Boolean get() = onDemand && (providers - hiddenPlaylists).isNotEmpty()

    companion object {
        fun of(profile: Int, catalogVersion: Int, playlists: List<PlaylistSource>, user: LiveUserState, settings: LiveTvSettings, unlocked: Set<String>) = ReplayPolicy(
            profile, settings.onDemandEnabled, catalogVersion, OnDemandRepository.importing(playlists).mapTo(HashSet()) { it.id }, user.vodHiddenCategories, user.hiddenPlaylists,
            user.lockedGroups, unlocked, ParentalControls.enabled(settings), settings.lockAdultContent,
        )
    }
}

/** What is looked for, and how a title is judged. [query]: tells one search from another. */
internal class ReplaySearch(val query: Any, val texts: List<String>, val nearCanBeSure: Boolean, val grade: (ReplayTitle) -> ReplayGrade?) {
    companion object {
        fun of(query: GameReplayQuery) =
            ReplaySearch(query, ReplayMatching.searches(query), ReplayMatching.nearCanBeSure(query)) { ReplayMatching.grade(query, it) }

        fun of(query: FightReplayQuery) =
            ReplaySearch(query, ReplayMatching.searches(query), nearCanBeSure = true) { ReplayMatching.grade(query, it) }
    }
}

/** Replays come within hours or days: until then a page that is open looks again this often. */
private const val LOOK_AGAIN_MS = 15 * 60_000L

/** How long to wait before the next look, null for none: one is found ([sure]), or [untilMs] has passed. */
internal fun nextReplayLook(searchedAt: Long, untilMs: Long, now: Long, sure: Boolean): Long? = when {
    sure || now >= untilMs -> null
    // A clock that was set back.
    now < searchedAt -> 0L
    else -> (searchedAt + LOOK_AGAIN_MS - now).coerceAtLeast(0L)
}

/** Looks for replays in the film lists the phone keeps for its providers. No provider is asked anything. */
internal object VodReplays {
    private const val PER_SEARCH = 200
    private const val MAX_SHOWN = 12
    private val QUALITY = Regex("""\b(2160p|4k|uhd|1080p|fhd|720p|576p|480p)\b""", RegexOption.IGNORE_CASE)
    private val PART = Regex("""\b(early )?prelims?\b""", RegexOption.IGNORE_CASE)

    private const val MAX_KEPT = 8

    private class Kept(val query: Any, val policy: ReplayPolicy, val list: List<ReplayFind>, val at: Long)

    /** The last searches' results, newest first: scrolling the section away and back doesn't search again. */
    @Volatile private var last: List<Kept> = emptyList()

    private fun keptOf(query: Any, policy: ReplayPolicy): Kept? = last.firstOrNull { it.query == query && it.policy == policy }

    fun kept(search: ReplaySearch, policy: ReplayPolicy): List<ReplayFind>? = keptOf(search.query, policy)?.list

    /** When it was last looked for, null for never. */
    fun searchedAt(search: ReplaySearch, policy: ReplayPolicy): Long? = keptOf(search.query, policy)?.at

    /** Sure ones first, the best picture first. Stops between two looks when the caller is cancelled. */
    suspend fun find(search: ReplaySearch, policy: ReplayPolicy): List<ReplayFind> = withContext(Dispatchers.Default) {
        // Without the categories the locks can't be told: then nothing shows.
        val categories = runCatching { OnDemandStore.categories(VodKind.MOVIE) }.getOrNull() ?: return@withContext emptyList()
        val gate = Gate(categories)
        val folders = categories.associate { it.uid to it.name }
        val items = LinkedHashMap<String, VodItem>()
        for (text in search.texts) {
            ensureActive()
            runCatching { OnDemandStore.search(VodKind.MOVIE, text, gate.closed, PER_SEARCH, VodSort.RECENTLY_ADDED, merge = false) }
                .getOrDefault(emptyList())
                .forEach { if (it.uid !in items && gate.isOpen(it)) items[it.uid] = it }
        }
        val titles = items.values.toList()
        val grades = titles.map { item ->
            ensureActive()
            search.grade(ReplayTitle(item.name, folders[item.categoryUid()].orEmpty(), item.addedSec.takeIf { it > 0L }?.let { it * 1_000L }))
        }
        val found = titles.zip(ReplayMatching.decide(grades, search.nearCanBeSure))
            .mapNotNull { (item, sure) -> sure?.let { ReplayFind(item, it) } }
            .sortedWith(
                compareByDescending<ReplayFind> { it.sure }
                    // The main card before the fights ahead of it.
                    .thenBy { PART.containsMatchIn(it.item.name) }
                    .thenByDescending { qualityRank(it.item) }
                    .thenByDescending { it.item.addedSec }
                    .thenBy { it.item.uid }
            )
            .take(MAX_SHOWN)
        ensureActive()
        last = (listOf(Kept(search.query, policy, found, LiveTvClock.nowMs())) + last.filter { it.query != search.query }).take(MAX_KEPT)
        found
    }

    /** Whether [item] may still be played: a lock or a hidden group can have come since the search. */
    suspend fun isAllowed(item: VodItem): Boolean = withContext(Dispatchers.Default) {
        val categories = runCatching { OnDemandStore.categories(VodKind.MOVIE) }.getOrNull() ?: return@withContext false
        Gate(categories).isOpen(item)
    }

    /** "1080p", as the name says it. */
    fun quality(item: VodItem): String? = QUALITY.find(item.name)?.value?.let { q ->
        when (q.lowercase()) {
            "2160p", "4k", "uhd" -> "4K"
            "fhd" -> "1080p"
            else -> q.lowercase()
        }
    }

    private fun qualityRank(item: VodItem): Int = when (quality(item)) {
        "4K" -> 4
        "1080p" -> 3
        "720p" -> 2
        null -> 1
        else -> 0
    }

    private fun VodItem.categoryUid(): String = "${kind.key}:$playlistId:$categoryId"

    /** What may show now, read once: hidden groups, groups behind the PIN and playlists that are off stay out. */
    private class Gate(categories: List<VodCategory>) {
        private val user = LiveTvPreferences.currentUserState()
        private val settings = LiveTvPreferences.currentSettings()
        private val providers = OnDemandRepository.importing(LiveTvPreferences.currentPlaylists()).filter { settings.onDemandEnabled }.mapTo(HashSet()) { it.id }

        val closed: Set<String> = user.vodHidden(categories) + categories
            .filter { it.playlistId !in providers || ParentalControls.isLocked("vod:${it.uid}", it.name, settings, user.lockedGroups) }
            .map { it.uid }

        fun isOpen(item: VodItem): Boolean {
            val uid = item.categoryUid()
            return item.playlistId in providers && uid !in closed && !user.hidesVodCategory(uid)
        }
    }
}
