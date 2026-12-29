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

    /** [isRetry]: the user asks for what has failed. */
    fun open(service: StreamingService, isRetry: Boolean = false): StateFlow<ServicePageState> {
        ServiceCardRepository.open()
        return loader.open(service, isRetry)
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
 * Loads the rows of the service pages and keeps them for a day, or until the app ends.
 *
 * The screen calls [open] every time it comes to the front, also when it returns from a title, and [request] for each
 * row that comes near the screen. Calling either again costs nothing. A row that failed is asked for once more after the
 * next [open], never by itself in between; only Netflix's Top 10 waits [FAILURE_WAIT_MS] first. That a row is too old is
 * noticed by [open] as well. Everything belongs to one profile and one language, and [clear] ends it.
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
        val answers = mutableMapOf<Any, Answer>()

        val isCurrent: Boolean get() = profileId == source.profileId && language == source.language
    }

    /** An answer, or the request for it while that is under way. */
    private class Answer(val askedAt: Long) {
        lateinit var result: Deferred<Any?>

        /** It can't become wrong, so it doesn't end after a day. */
        var lasts = false

        fun isValid(now: Long): Boolean = lasts || now < askedAt + ANSWER_AGE_MS
    }

    private class Page(val service: StreamingService, private var day: String) {
        var rows: List<ServiceRow> = servicePageRows(service, day)
            private set
        val state = MutableStateFlow(ServicePageState(service, rows.map { ServicePageRow(it) }))
        val loads = mutableMapOf<String, Load>()

        /** The same rows, but the newest releases are asked for up to [today]. */
        fun beginDay(today: String) {
            if (day == today) return
            day = today
            rows = servicePageRows(service, today)
            state.update { page -> page.copy(rows = page.rows.zip(rows) { shown, row -> shown.copy(row = row) }) }
        }

        fun show(rowId: String, rowState: ServiceRowState, hasFailed: Boolean = false) = state.update { page ->
            page.copy(
                rows = page.rows.map { if (it.row.id == rowId) it.copy(state = rowState, hasFailed = hasFailed) else it },
            )
        }
    }

    /** One loading of a row; [result] is null while it runs. */
    private class Load(val session: Session, val row: ServiceRow, val history: ServiceHistory) {
        var job: Job? = null
        var result: RowResult? = null
        var endedAt = 0L

        /** What the row was made from. */
        val answers = mutableListOf<Answer>()

        /** When the oldest of them was asked for, without those that last. */
        val oldestAnswerAt: Long? get() = answers.filterNot { it.lasts }.minOfOrNull { it.askedAt }

        /** A row ends with the first of its answers. */
        val validUntil: Long? get() = result?.validUntil ?: oldestAnswerAt?.let { it + ANSWER_AGE_MS }
    }

    private data class RowResult(
        val items: List<ServiceRowItem>,
        /** False when a request failed. What did load is shown. */
        val isComplete: Boolean = true,
        val seedTitle: String? = null,
        /** Only for a list that was kept and so has no answers. */
        val validUntil: Long? = null,
    ) {
        fun toState(): ServiceRowState =
            if (items.isEmpty()) ServiceRowState.Hidden else ServiceRowState.Ready(items, seedTitle)
    }

    /** [isRetry]: the user asks for what has failed, so nothing waits. */
    fun open(service: StreamingService, isRetry: Boolean = false): StateFlow<ServicePageState> {
        source.loadHistory()
        val history = source.history()
        return synchronized(lock) {
            val current = sessionNow()
            val today = source.today()
            val page = current.pages.getOrPut(service) { Page(service, today) }
            page.beginDay(today)
            page.rows.forEach { row -> renewIfNeeded(current, page, row, history, isRetry) }
            page.state.asStateFlow()
        }
    }

    fun request(service: StreamingService, rowId: String) {
        val history = source.history()
        synchronized(lock) {
            // Without a page of this profile and language the call comes from a screen that hasn't opened it yet.
            val current = session?.takeIf { it.isCurrent } ?: return@synchronized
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
        session?.takeIf { it.isCurrent }?.let { return it }
        clear()
        return Session(source.profileId, source.language).also { session = it }
    }

    /** Lets a row load again whose requests failed, whose list is too old or whose history has changed. */
    private fun renewIfNeeded(
        session: Session,
        page: Page,
        row: ServiceRow,
        history: ServiceHistory,
        isRetry: Boolean,
    ) {
        val load = page.loads[row.id] ?: return
        val result = load.result
        val now = source.now()
        // Its queries change with the day.
        val isExpired = load.row != row || (result != null && load.validUntil?.let { now >= it } == true)
        val isOutdated = when (row.kind) {
            ServiceRowKind.CONTINUE_WATCHING -> !load.history.hasSameContinueWatchingAs(history)
            ServiceRowKind.BECAUSE_YOU_WATCHED -> !load.history.isSameAs(history)
            ServiceRowKind.MY_LIST -> !load.history.hasSameSavedTitlesAs(history)
            else -> false
        }
        val isWaiting = !isRetry && isNetflixTopTen(page.service, row) && now - load.endedAt in 0 until FAILURE_WAIT_MS
        val asksAgain = result?.isComplete == false && !isWaiting
        if (!isExpired && !isOutdated && !asksAgain) return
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
        val load = Load(session, row, history)
        page.loads[row.id] = load
        load.job = session.scope.launch {
            val result = orNull { loadRow(load, page.service) } ?: RowResult(emptyList(), isComplete = false)
            synchronized(lock) {
                if (page.loads[row.id] === load) {
                    load.endedAt = source.now()
                    load.result = result
                    page.show(row.id, result.toState(), hasFailed = result.items.isEmpty() && !result.isComplete)
                }
            }
        }
    }

    private fun isNetflixTopTen(service: StreamingService, row: ServiceRow): Boolean =
        service == StreamingService.NETFLIX &&
            (row.kind == ServiceRowKind.TOP_FILMS || row.kind == ServiceRowKind.TOP_SHOWS)

    private suspend fun loadRow(load: Load, service: StreamingService): RowResult = when (load.row.kind) {
        ServiceRowKind.CONTINUE_WATCHING -> continueWatching(load, service)
        ServiceRowKind.BECAUSE_YOU_WATCHED -> becauseYouWatched(load, service)
        ServiceRowKind.MY_LIST -> myList(load, service)
        ServiceRowKind.TOP_FILMS -> topTen(load, service, TmdbCollectionMediaType.MOVIE)
        ServiceRowKind.TOP_SHOWS -> topTen(load, service, TmdbCollectionMediaType.TV)
        ServiceRowKind.POPULAR -> discovered(
            load = load,
            // Netflix's Top 10 isn't made from this list, so there is nothing to take out.
            skip = if (service == StreamingService.NETFLIX) 0 else TOP_TEN,
        )
        ServiceRowKind.NEW_RELEASES,
        ServiceRowKind.OWN_SERIES,
        ServiceRowKind.GENRE -> discovered(load)
    }

    /** The answers to the row's queries in turn, each without its first [skip] titles. */
    private suspend fun discovered(load: Load, skip: Int = 0): RowResult {
        val lists = load.row.queries.map { discover(load, it) }.awaitAll()
        return RowResult(
            items = inTurn(lists.map { it.orEmpty().drop(skip) }).map { ServiceRowItem(it) },
            isComplete = null !in lists,
        )
    }

    private suspend fun topTen(
        load: Load,
        service: StreamingService,
        mediaType: TmdbCollectionMediaType,
    ): RowResult {
        if (service == StreamingService.NETFLIX) return netflixTopTen(load, mediaType)
        val loaded = discovered(load)
        return loaded.copy(
            items = loaded.items.take(TOP_TEN).mapIndexed { index, item -> item.copy(rank = index + 1) },
        )
    }

    /** Netflix's page is an answer like the others, so when a match has failed only that one is asked for again. */
    private suspend fun netflixTopTen(load: Load, mediaType: TmdbCollectionMediaType): RowResult {
        val language = load.session.language
        source.keptNetflixTopTen(mediaType)?.let { kept ->
            kept.itemsAt(source.now(), language)?.let { items ->
                return RowResult(items, validUntil = kept.readAt + NETFLIX_TOP_TEN_AGE_MS)
            }
        }
        val entries = shared(load, "netflix:${mediaType.value}") {
            source.netflixTopTenPage(mediaType)?.let { parseNetflixTopTen(it, mediaType) }
        }.await()
        if (entries == null) {
            log.w { "Netflix's Top 10 (${mediaType.value}) can't be read" }
            return RowResult(emptyList(), isComplete = false)
        }
        val popular = discover(load, popularOn(StreamingService.NETFLIX, mediaType)).await().orEmpty()
        val matches = coroutineScope {
            entries.map { entry -> async { matchOnNetflix(load, mediaType, entry, popular) } }.awaitAll()
        }
        val items = matches.mapNotNull { it.item }
        val isComplete = matches.none { it.hasFailed }
        if (isComplete && items.isNotEmpty()) {
            val readAt = synchronized(lock) { load.oldestAnswerAt } ?: source.now()
            source.keepNetflixTopTen(
                mediaType,
                KeptNetflixTopTen(readAt, language, items.mapNotNull { it.toKeptNetflixTitle() }),
            )
        }
        return RowResult(items, isComplete)
    }

    private data class NetflixMatch(val item: ServiceRowItem? = null, val hasFailed: Boolean = false)

    /**
     * The one title on Netflix with exactly this name. With none, or more than one, the place stays empty. Also when a
     * title of this name has just come out: it may be the one, and TMDB doesn't know yet that Netflix has it.
     */
    private suspend fun matchOnNetflix(
        load: Load,
        mediaType: TmdbCollectionMediaType,
        entry: NetflixTopTenEntry,
        popular: List<MetaPreview>,
    ): NetflixMatch {
        val found = shared(load, "search:${mediaType.value}:${comparableName(entry.name)}") {
            source.search(mediaType, entry.name)
        }.await() ?: return NetflixMatch(hasFailed = true)
        // Popular on Netflix, so it is there.
        val known = popular.filter { isSameName(entry.name, it.name) }.distinctBy { it.id }
        val others = found.filter { isSameName(entry.name, it.title.name, it.originalName) }
            .map { it.title }
            .distinctBy { it.id }
            .filter { other -> known.none { it.id == other.id } }
        val checks = others.map { candidate ->
            val id = (TitleId.of(candidate.id) as? TitleId.Tmdb)?.id ?: return NetflixMatch()
            includedOn(load, mediaType, id)
        }.awaitAll()
        // One of them unchecked could be the right one.
        if (null in checks) return NetflixMatch(hasFailed = true)
        val (onNetflix, elsewhere) = others.zip(checks).partition { (_, services) ->
            services.includes(StreamingService.NETFLIX)
        }
        if (elsewhere.any { (title, _) -> hasJustComeOut(title, source.today()) }) return NetflixMatch()
        val title = (known + onNetflix.map { (title, _) -> title }).singleOrNull() ?: return NetflixMatch()
        return NetflixMatch(ServiceRowItem(title, rank = entry.rank, season = entry.season))
    }

    private suspend fun continueWatching(load: Load, service: StreamingService): RowResult {
        val checks = coroutineScope {
            load.history.continueWatching.map { entry ->
                async {
                    val mediaType = historyMediaType(entry.parentMetaType)
                    checked(load, service, entry, mediaType, TitleId.of(entry.parentMetaId))
                }
            }.awaitAll()
        }
        return RowResult(continueWatchingOnService(checks), isComplete = checks.none { it.isOnService == null })
    }

    private suspend fun myList(load: Load, service: StreamingService): RowResult {
        val checks = coroutineScope {
            load.history.savedTitles.map { saved ->
                async { checked(load, service, saved, saved.mediaType, saved.id) }
            }.awaitAll()
        }
        return RowResult(savedOnService(checks), isComplete = checks.none { it.isOnService == null })
    }

    private suspend fun <T> checked(
        load: Load,
        service: StreamingService,
        title: T,
        mediaType: TmdbCollectionMediaType?,
        id: TitleId?,
    ): ServiceCheck<T> {
        if (mediaType == null) return ServiceCheck(title, tmdbId = null, isOnService = null)
        val knownId = tmdbId(load, mediaType, id)
        // Answered: a title TMDB doesn't know is on no service.
        if (knownId == NOT_ON_TMDB) return ServiceCheck(title, tmdbId = null, isOnService = false)
        val providers = knownId?.let { includedOn(load, mediaType, it).await() }
        return ServiceCheck(title, knownId, providers?.includes(service))
    }

    /**
     * The row of the watched title number [ServiceRow.seedIndex]. The rows before it are worked out as well, from the
     * same answers, because two watched titles of one kind can lead to the same list.
     */
    private suspend fun becauseYouWatched(load: Load, service: StreamingService): RowResult {
        val seedIndex = load.row.seedIndex
        val watched = load.history.watchedTitles()
        val newest = watched.filter { it.id != null }.take(MAX_HISTORY_TITLES)
        val ids = coroutineScope { newest.map { async { tmdbId(load, it.mediaType, it.id) } }.awaitAll() }
        val known = newest.zip(ids).mapNotNull { (title, id) -> id?.takeIf { it != NOT_ON_TMDB }?.let { title to it } }
            .distinctBy { (title, id) -> title.mediaType to id }
        val seeds = known.take(seedIndex + 1)
        val (seed, _) = seeds.getOrNull(seedIndex) ?: return RowResult(emptyList(), isComplete = null !in ids)
        val shown = mutableSetOf<String>()
        var items = emptyList<MetaPreview>()
        var isComplete = null !in ids
        for ((title, id) in seeds) {
            val genres = shared<List<Int>>(load, "genres:${title.mediaType.value}:$id", lasts = { true }) {
                source.genres(title.mediaType, id)
            }.await()
            if (genres == null) isComplete = false
            var found = emptyList<MetaPreview>()
            for (query in queriesLike(service, title.mediaType, genres.orEmpty())) {
                val answer = discover(load, query).await()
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
    private suspend fun tmdbId(load: Load, mediaType: TmdbCollectionMediaType, id: TitleId?): Int? = when (id) {
        null -> null
        is TitleId.Tmdb -> id.id
        // TMDB can get to know the title later, but an id it has given stays.
        is TitleId.Imdb -> shared<Int>(load, "id:${mediaType.value}:${id.id}", lasts = { it != NOT_ON_TMDB }) {
            source.tmdbId(mediaType, id.id)
        }.await()
    }

    private fun discover(load: Load, query: ServiceQuery): Deferred<List<MetaPreview>?> =
        shared(load, query) { source.discover(query) }

    private fun includedOn(load: Load, mediaType: TmdbCollectionMediaType, tmdbId: Int): Deferred<Set<Int>?> =
        shared(load, "providers:${mediaType.value}:$tmdbId") { source.includedOn(mediaType, tmdbId) }

    private fun Set<Int>?.includes(service: StreamingService): Boolean =
        this != null && service.providerIds.any { it in this }

    /**
     * One request for everyone who asks with the same [key] in this session within a day, or for good when the answer
     * [lasts]. [ask] sends exactly one.
     */
    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> shared(
        load: Load,
        key: Any,
        lasts: (T) -> Boolean = { false },
        ask: suspend () -> T?,
    ): Deferred<T?> {
        val session = load.session
        val answer = synchronized(lock) {
            val now = source.now()
            val answer = session.answers[key]?.takeIf { it.isValid(now) }
                ?: newAnswer(session, key, now, lasts, ask).also { session.answers[key] = it }
            load.answers += answer
            answer
        }
        answer.result.start()
        return answer.result as Deferred<T?>
    }

    private fun <T : Any> newAnswer(
        session: Session,
        key: Any,
        now: Long,
        lasts: (T) -> Boolean,
        ask: suspend () -> T?,
    ): Answer {
        val answer = Answer(askedAt = now)
        // Lazy, so that it can't end before it is in the map.
        answer.result = session.scope.async(start = CoroutineStart.LAZY) {
            // After another profile or language it would be an answer for that one.
            val result = orNull { requests.withPermit { if (session.isCurrent) ask() else null } }
            synchronized(lock) {
                if (result != null) {
                    answer.lasts = lasts(result)
                } else if (session.answers[key] === answer) {
                    session.answers.remove(key)
                }
            }
            result
        }
        return answer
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

/** How long an answer counts, and with it the rows made from it. */
internal const val ANSWER_AGE_MS = 24L * 60L * 60L * 1000L

/** After a failure Netflix's Top 10 and the names of the genres aren't asked for again before this has passed. */
internal const val FAILURE_WAIT_MS = 5L * 60L * 1000L

/** The first of each list, then the second of each, and so on; every title once. */
internal fun inTurn(lists: List<List<MetaPreview>>): List<MetaPreview> =
    (0 until (lists.maxOfOrNull { it.size } ?: 0))
        .flatMap { index -> lists.mapNotNull { it.getOrNull(index) } }
        .distinctBy { it.stableKey() }
