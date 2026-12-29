package com.nuvio.app.features.servicepages

import co.touchlab.kermit.Logger
import com.nuvio.app.features.addons.messageWithoutAddresses
import com.nuvio.app.features.collection.TmdbCollectionMediaType
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal data class ServiceRowItem(
    val title: MetaPreview,
    /** The place in the Top 10. Netflix's places keep their gaps when a title was left out. */
    val rank: Int? = null,
    /** The season Netflix's list names. One show can be in it with two seasons. */
    val season: Int? = null,
    /** Set in Continue watching. */
    val progress: WatchProgressEntry? = null,
) {
    /** Unique within its row. */
    val key: String
        get() = if (rank == null) title.stableKey() else "$rank:${title.stableKey()}"
}

internal sealed interface ServiceRowState {
    /** Not asked for yet, or on its way. */
    data object Loading : ServiceRowState

    /** Never empty. [seedTitle] is the watched title a "because you watched" row starts from. */
    data class Ready(val items: List<ServiceRowItem>, val seedTitle: String? = null) : ServiceRowState

    /** Empty or failed. */
    data object Hidden : ServiceRowState
}

internal data class ServicePageRow(
    val row: ServiceRow,
    val state: ServiceRowState = ServiceRowState.Loading,
    /** It is hidden because requests failed: it may have something, which can't be told now. */
    val hasFailed: Boolean = false,
)

internal data class ServicePageState(val service: StreamingService, val rows: List<ServicePageRow>)

/** The pages of the active profile. See [ServicePageLoader] for how to use it. */
internal object ServicePageRepository {
    private val loader =
        ServicePageLoader(LiveServicePageSource, CoroutineScope(SupervisorJob() + Dispatchers.Default))
    private val _cleared = MutableStateFlow(0)

    /** Counts the times everything was cleared. A page that is on the screen then has to call [open] again. */
    val cleared: StateFlow<Int> = _cleared.asStateFlow()

    fun open(service: StreamingService): StateFlow<ServicePageState> {
        ServiceCardRepository.open()
        return loader.open(service)
    }

    fun request(service: StreamingService, rowId: String) = loader.request(service, rowId)

    fun onProfileChanged() = clearLocalState()

    fun clearLocalState() {
        loader.clear()
        ServiceCardRepository.clear()
        _cleared.update { it + 1 }
    }
}

/**
 * Loads the rows of the service pages and keeps them while the app runs.
 *
 * The screen calls [open] every time it comes to the front, also when it returns from a title, and [request] for each
 * row that comes near the screen. Calling either again costs nothing. A row that failed is asked for once more after the
 * next [open], never by itself in between. Everything belongs to one profile and one language, and [clear] ends it.
 */
internal class ServicePageLoader(
    private val source: ServicePageSource,
    private val scope: CoroutineScope,
) {
    private val log = Logger.withTag("ServicePages")
    private val lock = SynchronizedObject()
    private val requests = Semaphore(MAX_PARALLEL_REQUESTS)
    private var session: Session? = null

    private inner class Session(val profileId: Int, val language: String) {
        val scope = CoroutineScope(
            this@ServicePageLoader.scope.coroutineContext +
                SupervisorJob(this@ServicePageLoader.scope.coroutineContext[Job]),
        )
        val pages = mutableMapOf<StreamingService, Page>()

        /** Requests under way and answered ones, so that no row sends one a second time. Failed ones are taken out. */
        val answers = mutableMapOf<Any, Deferred<Any?>>()
    }

    private class Page(val service: StreamingService, val rows: List<ServiceRow>) {
        val state = MutableStateFlow(ServicePageState(service, rows.map { ServicePageRow(it) }))
        val loads = mutableMapOf<String, Load>()

        fun show(rowId: String, rowState: ServiceRowState, hasFailed: Boolean = false) = state.update { page ->
            page.copy(
                rows = page.rows.map { if (it.row.id == rowId) it.copy(state = rowState, hasFailed = hasFailed) else it },
            )
        }
    }

    /** One loading of a row; [result] is null while it runs. */
    private class Load(val history: ServiceHistory) {
        var job: Job? = null
        var result: RowResult? = null
    }

    private data class RowResult(
        val items: List<ServiceRowItem>,
        /** False when a request failed. What did load is shown. */
        val isComplete: Boolean = true,
        val seedTitle: String? = null,
        val validUntil: Long? = null,
    ) {
        fun toState(): ServiceRowState =
            if (items.isEmpty()) ServiceRowState.Hidden else ServiceRowState.Ready(items, seedTitle)
    }

    fun open(service: StreamingService): StateFlow<ServicePageState> {
        val history = source.history()
        return synchronized(lock) {
            val current = sessionNow()
            val page = current.pages.getOrPut(service) { Page(service, servicePageRows(service, source.today())) }
            page.rows.forEach { row -> renewIfNeeded(current, page, row, history) }
            page.state.asStateFlow()
        }
    }

    fun request(service: StreamingService, rowId: String) {
        val history = source.history()
        synchronized(lock) {
            // Without a page of this profile the call comes from a screen that is on its way out.
            val current = session?.takeIf { it.profileId == source.profileId } ?: return@synchronized
            val page = current.pages[service] ?: return@synchronized
            val row = page.rows.firstOrNull { it.id == rowId } ?: return@synchronized
            startOnce(current, page, row, history)
        }
    }

    /** Another profile or account: nothing of the present one may show or arrive any more. */
    fun clear() {
        synchronized(lock) {
            val old = session ?: return@synchronized
            session = null
            old.scope.cancel()
            old.pages.values.forEach { page ->
                page.loads.clear()
                page.state.value = ServicePageState(page.service, page.rows.map { ServicePageRow(it) })
            }
        }
    }

    private fun sessionNow(): Session {
        val profileId = source.profileId
        val language = source.language
        session?.takeIf { it.profileId == profileId && it.language == language }?.let { return it }
        clear()
        return Session(profileId, language).also { session = it }
    }

    /** Lets a row load again whose requests failed, whose list is too old or whose history has changed. */
    private fun renewIfNeeded(session: Session, page: Page, row: ServiceRow, history: ServiceHistory) {
        val load = page.loads[row.id] ?: return
        val result = load.result
        val isExpired = result?.validUntil?.let { source.now() >= it } == true
        val isOutdated = when (row.kind) {
            ServiceRowKind.CONTINUE_WATCHING, ServiceRowKind.BECAUSE_YOU_WATCHED -> !load.history.isSameAs(history)
            ServiceRowKind.MY_LIST -> !load.history.hasSameSavedTitlesAs(history)
            else -> false
        }
        if (!isExpired && !isOutdated && result?.isComplete != false) return
        load.job?.cancel()
        page.loads.remove(row.id)
        if (!isExpired && result != null && result.items.isNotEmpty()) {
            // It is on the screen: it stays there until the new one has loaded.
            startOnce(session, page, row, history)
        } else {
            page.show(row.id, ServiceRowState.Loading)
        }
    }

    private fun startOnce(session: Session, page: Page, row: ServiceRow, history: ServiceHistory) {
        if (row.id in page.loads) return
        val load = Load(history)
        page.loads[row.id] = load
        load.job = session.scope.launch {
            val result = orNull { loadRow(session, page.service, row, history) }
                ?: RowResult(emptyList(), isComplete = false)
            synchronized(lock) {
                if (page.loads[row.id] === load) {
                    load.result = result
                    page.show(row.id, result.toState(), hasFailed = result.items.isEmpty() && !result.isComplete)
                }
            }
        }
    }

    private suspend fun loadRow(
        session: Session,
        service: StreamingService,
        row: ServiceRow,
        history: ServiceHistory,
    ): RowResult = when (row.kind) {
        ServiceRowKind.CONTINUE_WATCHING -> continueWatching(session, service, history)
        ServiceRowKind.BECAUSE_YOU_WATCHED -> becauseYouWatched(session, service, row.seedIndex, history)
        ServiceRowKind.MY_LIST -> myList(session, service, history)
        ServiceRowKind.TOP_FILMS -> topTen(session, service, row, TmdbCollectionMediaType.MOVIE)
        ServiceRowKind.TOP_SHOWS -> topTen(session, service, row, TmdbCollectionMediaType.TV)
        ServiceRowKind.POPULAR -> discovered(
            session = session,
            queries = row.queries,
            // Netflix's Top 10 isn't made from this list, so there is nothing to take out.
            skip = if (service == StreamingService.NETFLIX) 0 else TOP_TEN,
        )
        ServiceRowKind.NEW_RELEASES,
        ServiceRowKind.OWN_SERIES,
        ServiceRowKind.GENRE -> discovered(session, row.queries)
    }

    /** The answers to [queries] in turn, each without its first [skip] titles. */
    private suspend fun discovered(session: Session, queries: List<ServiceQuery>, skip: Int = 0): RowResult {
        val lists = queries.map { discover(session, it) }.awaitAll()
        return RowResult(
            items = inTurn(lists.map { it.orEmpty().drop(skip) }).map { ServiceRowItem(it) },
            isComplete = null !in lists,
        )
    }

    private suspend fun topTen(
        session: Session,
        service: StreamingService,
        row: ServiceRow,
        mediaType: TmdbCollectionMediaType,
    ): RowResult {
        if (service == StreamingService.NETFLIX) return netflixTopTen(session, mediaType)
        val loaded = discovered(session, row.queries)
        return loaded.copy(
            items = loaded.items.take(TOP_TEN).mapIndexed { index, item -> item.copy(rank = index + 1) },
        )
    }

    private suspend fun netflixTopTen(session: Session, mediaType: TmdbCollectionMediaType): RowResult {
        val now = source.now()
        source.keptNetflixTopTen(mediaType)?.let { kept ->
            kept.itemsAt(now, session.language)?.let { items ->
                return RowResult(items, validUntil = kept.readAt + NETFLIX_TOP_TEN_AGE_MS)
            }
        }
        val entries = orNull { requests.withPermit { source.netflixTopTenPage(mediaType) } }
            ?.let { parseNetflixTopTen(it, mediaType) }
        if (entries == null) {
            log.w { "Netflix's Top 10 (${mediaType.value}) can't be read" }
            return RowResult(emptyList(), isComplete = false)
        }
        val popular = discover(session, popularOn(StreamingService.NETFLIX, mediaType)).await().orEmpty()
        val matches = coroutineScope {
            entries.map { entry -> async { matchOnNetflix(session, mediaType, entry, popular) } }.awaitAll()
        }
        val items = matches.mapNotNull { it.item }
        val isComplete = matches.none { it.hasFailed }
        if (isComplete && items.isNotEmpty()) {
            source.keepNetflixTopTen(
                mediaType,
                KeptNetflixTopTen(now, session.language, items.mapNotNull { it.toKeptNetflixTitle() }),
            )
        }
        return RowResult(items, isComplete, validUntil = now + NETFLIX_TOP_TEN_AGE_MS)
    }

    private data class NetflixMatch(val item: ServiceRowItem? = null, val hasFailed: Boolean = false)

    /** The one title on Netflix with exactly this name. With none, or more than one, the place stays empty. */
    private suspend fun matchOnNetflix(
        session: Session,
        mediaType: TmdbCollectionMediaType,
        entry: NetflixTopTenEntry,
        popular: List<MetaPreview>,
    ): NetflixMatch {
        fun matched(titles: List<MetaPreview>) =
            NetflixMatch(titles.singleOrNull()?.let { ServiceRowItem(it, rank = entry.rank, season = entry.season) })

        val known = popular.filter { isSameName(entry.name, it.name) }
        if (known.isNotEmpty()) return matched(known)
        val found = shared(session, "search:${mediaType.value}:${comparableName(entry.name)}") {
            source.search(mediaType, entry.name)
        }.await() ?: return NetflixMatch(hasFailed = true)
        val candidates = found.filter { isSameName(entry.name, it.title.name, it.originalName) }
            .map { it.title }
            .distinctBy { it.id }
        val checks = candidates.map { candidate ->
            val id = (TitleId.of(candidate.id) as? TitleId.Tmdb)?.id ?: return NetflixMatch()
            includedOn(session, mediaType, id)
        }.awaitAll()
        // One of them unchecked could be the right one.
        if (null in checks) return NetflixMatch(hasFailed = true)
        return matched(candidates.filterIndexed { index, _ -> checks[index].includes(StreamingService.NETFLIX) })
    }

    private suspend fun continueWatching(session: Session, service: StreamingService, history: ServiceHistory): RowResult {
        val checks = coroutineScope {
            history.inProgress().map { entry ->
                async {
                    val mediaType = historyMediaType(entry.parentMetaType)
                    checked(session, service, entry, mediaType, TitleId.of(entry.parentMetaId))
                }
            }.awaitAll()
        }
        return RowResult(continueWatchingOnService(checks), isComplete = checks.none { it.isOnService == null })
    }

    private suspend fun myList(session: Session, service: StreamingService, history: ServiceHistory): RowResult {
        val checks = coroutineScope {
            history.savedTitles.map { saved ->
                async { checked(session, service, saved, saved.mediaType, saved.id) }
            }.awaitAll()
        }
        return RowResult(savedOnService(checks), isComplete = checks.none { it.isOnService == null })
    }

    private suspend fun <T> checked(
        session: Session,
        service: StreamingService,
        title: T,
        mediaType: TmdbCollectionMediaType?,
        id: TitleId?,
    ): ServiceCheck<T> {
        if (mediaType == null) return ServiceCheck(title, tmdbId = null, isOnService = null)
        val knownId = tmdbId(session, mediaType, id)
        // Answered: a title TMDB doesn't know is on no service.
        if (knownId == NOT_ON_TMDB) return ServiceCheck(title, tmdbId = null, isOnService = false)
        val providers = knownId?.let { includedOn(session, mediaType, it).await() }
        return ServiceCheck(title, knownId, providers?.includes(service))
    }

    /**
     * The row of the watched title number [seedIndex]. The rows before it are worked out as well, from the same answers,
     * because two watched titles of one kind can lead to the same list.
     */
    private suspend fun becauseYouWatched(
        session: Session,
        service: StreamingService,
        seedIndex: Int,
        history: ServiceHistory,
    ): RowResult {
        val watched = history.watchedTitles()
        val newest = watched.filter { it.id != null }.take(MAX_HISTORY_TITLES)
        val ids = coroutineScope { newest.map { async { tmdbId(session, it.mediaType, it.id) } }.awaitAll() }
        val known = newest.zip(ids).mapNotNull { (title, id) -> id?.takeIf { it != NOT_ON_TMDB }?.let { title to it } }
            .distinctBy { (title, id) -> title.mediaType to id }
        val seeds = known.take(seedIndex + 1)
        val (seed, _) = seeds.getOrNull(seedIndex) ?: return RowResult(emptyList(), isComplete = null !in ids)
        val shown = mutableSetOf<String>()
        var items = emptyList<MetaPreview>()
        var isComplete = null !in ids
        for ((title, id) in seeds) {
            val genres = shared(session, "genres:${title.mediaType.value}:$id") { source.genres(title.mediaType, id) }
                .await()
            if (genres == null) isComplete = false
            var found = emptyList<MetaPreview>()
            for (query in queriesLike(service, title.mediaType, genres.orEmpty())) {
                val answer = discover(session, query).await()
                if (answer == null) isComplete = false
                found = answer.orEmpty()
                if (found.isNotEmpty()) break
            }
            items = withoutWatched(
                items = found,
                mediaType = title.mediaType,
                watched = watched,
                watchedTmdbIds = known.filter { it.first.mediaType == title.mediaType }.mapTo(mutableSetOf()) { it.second },
            ).filter { shown.add(it.stableKey()) }
        }
        return RowResult(items.map { ServiceRowItem(it) }, isComplete, seedTitle = seed.name)
    }

    /** As [ServicePageSource.tmdbId]. */
    private suspend fun tmdbId(session: Session, mediaType: TmdbCollectionMediaType, id: TitleId?): Int? = when (id) {
        null -> null
        is TitleId.Tmdb -> id.id
        is TitleId.Imdb -> shared(session, "id:${mediaType.value}:${id.id}") { source.tmdbId(mediaType, id.id) }.await()
    }

    private fun discover(session: Session, query: ServiceQuery): Deferred<List<MetaPreview>?> =
        shared(session, query) { source.discover(query) }

    private fun includedOn(session: Session, mediaType: TmdbCollectionMediaType, tmdbId: Int): Deferred<Set<Int>?> =
        shared(session, "providers:${mediaType.value}:$tmdbId") { source.includedOn(mediaType, tmdbId) }

    private fun Set<Int>?.includes(service: StreamingService): Boolean =
        this != null && service.providerIds.any { it in this }

    /** One request for everyone who asks with the same [key] in this session. [ask] sends exactly one. */
    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> shared(session: Session, key: Any, ask: suspend () -> T?): Deferred<T?> {
        val answer = synchronized(lock) {
            session.answers.getOrPut(key) {
                // Lazy, so that it can't end before it is in the map.
                session.scope.async(start = CoroutineStart.LAZY) {
                    val result = orNull { requests.withPermit { ask() } }
                    if (result == null) synchronized(lock) { session.answers.remove(key) }
                    result
                }
            }
        }
        answer.start()
        return answer as Deferred<T?>
    }

    /** Null for a failure. A cancelled caller stays cancelled; a request that was cancelled by itself has failed. */
    private suspend fun <T : Any> orNull(block: suspend () -> T?): T? = try {
        block()
    } catch (error: CancellationException) {
        currentCoroutineContext().ensureActive()
        null
    } catch (error: Throwable) {
        currentCoroutineContext().ensureActive()
        log.w { "A service page request failed: ${error.messageWithoutAddresses() ?: error::class.simpleName}" }
        null
    }

    private companion object {
        const val MAX_PARALLEL_REQUESTS = 4
        const val TOP_TEN = 10
    }
}

/** The first of each list, then the second of each, and so on; every title once. */
internal fun inTurn(lists: List<List<MetaPreview>>): List<MetaPreview> =
    (0 until (lists.maxOfOrNull { it.size } ?: 0))
        .flatMap { index -> lists.mapNotNull { it.getOrNull(index) } }
        .distinctBy { it.stableKey() }
