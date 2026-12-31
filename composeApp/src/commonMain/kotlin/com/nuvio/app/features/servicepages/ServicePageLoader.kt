package com.nuvio.app.features.servicepages

import co.touchlab.kermit.Logger
import com.nuvio.app.core.ui.ScrollEvent
import com.nuvio.app.core.ui.ScrollWatch
import com.nuvio.app.features.addons.messageWithoutAddresses
import com.nuvio.app.features.collection.TmdbCollectionMediaType
import com.nuvio.app.features.collection.TmdbNamedTitle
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** A card of a row: a title, or in Netflix's Top 10 a [NetflixPlace] without one. */
internal sealed interface ServiceRowEntry {
    val rank: Int?

    /** Unique within its row. */
    val key: String
}

internal data class ServiceRowItem(
    val title: MetaPreview,
    /** The place in the Top 10. Netflix's have gaps, see [ServiceRowState.Ready.openPlaces]. */
    override val rank: Int? = null,
    /** The season Netflix's list names. One show can be in it with two seasons. */
    val season: Int? = null,
    /** Set in Continue watching. */
    val progress: WatchProgressEntry? = null,
) : ServiceRowEntry {
    override val key: String
        get() = if (rank == null) title.stableKey() else "$rank:${title.stableKey()}"
}

internal sealed interface ServiceRowState {
    /** Not asked for yet, or on its way. */
    data object Loading : ServiceRowState

    /**
     * [items] are the row's titles, [seedTitle] is the watched title a "because you watched" row starts from. Never without
     * a card, but in Netflix's Top 10 all of them can be [openPlaces]. No other row has any.
     */
    data class Ready(
        val items: List<ServiceRowItem>,
        val seedTitle: String? = null,
        val openPlaces: List<NetflixPlace> = emptyList(),
    ) : ServiceRowState {
        /** Everything a Top 10 shows, by place. */
        val entries: List<ServiceRowEntry>
            get() = if (openPlaces.isEmpty()) {
                items
            } else {
                buildList<ServiceRowEntry> {
                    addAll(items)
                    addAll(openPlaces)
                }.sortedBy { it.rank }
            }
    }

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

    fun request(service: StreamingService, rowId: String) =
        ScrollWatch.timed(ScrollEvent.REQUEST) { loader.request(service, rowId) }

    /** After each of these a page in front calls [renewHistory]. */
    val historyChanges: Flow<Any> get() = LiveServicePageSource.historyChanges

    fun renewHistory(service: StreamingService) = loader.renewHistory(service)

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
 * noticed by [open] as well: its titles stay until the new ones have loaded, when that fails for one more day. A history
 * that arrives while the page is open comes in with [renewHistory]. Everything belongs to one profile and one language,
 * and [clear] ends it.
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

        /** What rows that wait for their next [request] still show. */
        val old = mutableMapOf<String, OldRow>()

        /** The same rows, but the newest releases are asked for up to [today]. */
        fun beginDay(today: String) {
            if (day == today) return
            day = today
            rows = servicePageRows(service, today)
            state.update { page -> page.copy(rows = page.rows.zip(rows) { shown, row -> shown.copy(row = row) }) }
        }

        fun show(rowId: String, rowState: ServiceRowState, hasFailed: Boolean = false) {
            state.update { page ->
                page.copy(
                    rows = page.rows.map { if (it.row.id == rowId) it.copy(state = rowState, hasFailed = hasFailed) else it },
                )
            }
            if (rowState !is ServiceRowState.Loading) ScrollWatch.note(ScrollEvent.ROW_ANSWERED)
        }
    }

    /** One loading of a row; [result] is null while it runs. */
    private class Load(
        val session: Session,
        val row: ServiceRow,
        val history: ServiceHistory,
        /** What the row shows meanwhile. Once this has ended, it is set only if the row still shows it. */
        var old: OldRow?,
    ) {
        var job: Job? = null
        var result: RowResult? = null
        var endedAt = 0L

        /** The watched title a "because you watched" row has taken. The other such row doesn't take it as well. */
        var seed: Pair<TmdbCollectionMediaType, Int>? = null

        /** The keys of the requests that were sent for this row. */
        val asked = mutableSetOf<Any>()

        /** What the row was made from. */
        val answers = mutableListOf<Answer>()

        /** When the oldest of them was asked for, without those that last. */
        val oldestAnswerAt: Long? get() = answers.filterNot { it.lasts }.minOfOrNull { it.askedAt }

        /** A row ends with the first of its answers. */
        val validUntil: Long?
            get() = old?.takeIf { result != null }?.until ?: result?.validUntil ?: oldestAnswerAt?.let { it + ANSWER_AGE_MS }

        /** What the row shows now, for the time until it has loaded again. */
        fun shown(now: Long): OldRow? {
            val own = result?.takeUnless { it.isEmpty }?.let { OldRow(it, (validUntil ?: now) + ANSWER_AGE_MS) }
            return (own ?: old)?.takeIf { now < it.until }
        }
    }

    /** Titles that are too old. They may stay without new ones until [until], a day after their end. */
    private data class OldRow(val result: RowResult, val until: Long)

    private data class RowResult(
        val items: List<ServiceRowItem>,
        /** False when a request failed. What did load is shown. */
        val isComplete: Boolean = true,
        val seedTitle: String? = null,
        val seed: Pair<TmdbCollectionMediaType, Int>? = null,
        /** The id [seed] has in the history. */
        val seedId: TitleId? = null,
        /** Only for a list that was kept and so has no answers. */
        val validUntil: Long? = null,
        /** The titles of the history that TMDB has said aren't on the service. */
        val notOnService: Set<HistoryKey> = emptySet(),
        /** See [ServiceRowState.Ready.openPlaces]. */
        val openPlaces: List<NetflixPlace> = emptyList(),
    ) {
        val isEmpty: Boolean get() = items.isEmpty() && openPlaces.isEmpty()

        fun toState(): ServiceRowState =
            if (isEmpty) ServiceRowState.Hidden else ServiceRowState.Ready(items, seedTitle, openPlaces)
    }

    /** [isRetry]: the user asks for what has failed, so nothing waits. */
    fun open(service: StreamingService, isRetry: Boolean = false): StateFlow<ServicePageState> {
        source.loadHistory()
        return synchronized(lock) {
            val current = sessionNow()
            val history = source.history()
            val today = source.today()
            val page = current.pages.getOrPut(service) { Page(service, today) }
            page.beginDay(today)
            page.rows.forEach { row -> renewIfNeeded(current, page, row, history, isRetry) }
            page.state.asStateFlow()
        }
    }

    fun request(service: StreamingService, rowId: String) {
        synchronized(lock) {
            // Without a page of this profile and language the call comes from a screen that hasn't opened it yet.
            val current = session?.takeIf { it.isCurrent } ?: return@synchronized
            val page = current.pages[service] ?: return@synchronized
            val row = page.rows.firstOrNull { it.id == rowId } ?: return@synchronized
            startOnce(current, page, row, source.history())
        }
    }

    /**
     * The history may have changed while the page is open. This isn't an opening: it loads no history, and only the rows
     * that now start from other titles load again. That a row has failed is no reason here.
     */
    fun renewHistory(service: StreamingService) {
        synchronized(lock) {
            val current = session?.takeIf { it.isCurrent } ?: return@synchronized
            val page = current.pages[service] ?: return@synchronized
            // Only now: read before the check, it could be another profile's.
            val history = source.history()
            for (row in page.rows) {
                val load = page.loads[row.id]
                if (load == null) {
                    keepOld(page, row, page.old[row.id], history)
                    continue
                }
                val isSame = when (row.kind) {
                    ServiceRowKind.CONTINUE_WATCHING -> load.history.showsSameContinueWatchingAs(history)
                    ServiceRowKind.BECAUSE_YOU_WATCHED -> load.history.hasSameWatchedTitlesAs(history)
                    ServiceRowKind.MY_LIST -> load.history.hasSameSavedTitlesAs(history)
                    else -> true
                }
                if (isSame) continue
                // It was asked for before, so it is near the screen or was.
                drop(page, load, history)
                startOnce(current, page, row, history)
            }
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
        val now = source.now()
        val load = page.loads[row.id]
        if (load == null) {
            keepOld(page, row, page.old[row.id], history)
            return
        }
        val result = load.result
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
        // What it shows stays until the new one has loaded.
        if (!drop(page, load, history)) page.show(row.id, ServiceRowState.Loading)
        // Anything else waits until it is near the screen.
        if (!isExpired && result != null && !result.isEmpty) startOnce(session, page, row, history)
    }

    /** Ends [load], so that its row can load again. True when the row has titles to show until then. */
    private fun drop(page: Page, load: Load, history: ServiceHistory): Boolean {
        load.job?.cancel()
        page.loads.remove(load.row.id)
        return keepOld(page, load.row, load.shown(source.now()), history)
    }

    /** Keeps what [old] still may show until its row loads again. True when that is something. */
    private fun keepOld(page: Page, row: ServiceRow, old: OldRow?, history: ServiceHistory): Boolean {
        val left = old?.takeIf { source.now() < it.until }?.within(row, history)
        if (left == null) page.old.remove(row.id) else page.old[row.id] = left
        if (left != old) page.show(row.id, left?.result?.toState() ?: ServiceRowState.Loading)
        return left != null
    }

    private fun startOnce(session: Session, page: Page, row: ServiceRow, history: ServiceHistory) {
        if (row.id in page.loads) return
        val load = Load(session, row, history, old = page.old.remove(row.id))
        page.loads[row.id] = load
        load.job = session.scope.launch {
            val loaded = orNull { loadRow(load, page.service) } ?: RowResult(emptyList(), isComplete = false)
            synchronized(lock) {
                if (page.loads[row.id] === load) {
                    // Decided once, here: a row that is shown never changes its order because of another one.
                    val result = if (row.kind == ServiceRowKind.GENRE) {
                        loaded.copy(items = shownLast(loaded.items, titlesAbove(page.state.value.rows, row.id)))
                    } else {
                        loaded
                    }
                    val hasFailed = result.isEmpty && !result.isComplete
                    val old = if (hasFailed) oldTitles(page, load, result.notOnService) else null
                    load.endedAt = source.now()
                    load.result = result
                    load.old = old
                    if (old == null) {
                        page.show(row.id, result.toState(), hasFailed)
                    } else {
                        load.seed = old.result.seed
                        page.show(row.id, old.result.toState())
                    }
                }
            }
        }
    }

    /** What stays of the old titles when [load] has failed. Nothing of a row whose watched title the other one has taken. */
    private fun oldTitles(page: Page, load: Load, notOnService: Set<HistoryKey>): OldRow? {
        val old = load.old?.takeIf { source.now() < it.until } ?: return null
        val seed = old.result.seed
        if (seed != null && page.loads.values.any { it !== load && it.seed == seed }) return null
        return old.within(load.row, load.history, notOnService)
    }

    /**
     * Without the titles that have left [history] or are [notOnService]; null when nothing is left or the row's watched
     * title has left it.
     */
    private fun OldRow.within(
        row: ServiceRow,
        history: ServiceHistory,
        notOnService: Set<HistoryKey> = emptySet(),
    ): OldRow? {
        val keys = when (row.kind) {
            ServiceRowKind.CONTINUE_WATCHING -> history.continueWatching.map { it.historyKey }
            ServiceRowKind.MY_LIST -> history.savedTitles.map { it.title.historyKey }
            else -> return takeIf {
                result.seed == null || result.seedId == null || history.hasWatched(result.seed.first, result.seedId)
            }
        }
        val items = result.items.filter { it.title.historyKey in keys && it.title.historyKey !in notOnService }
        return if (items.isEmpty()) null else copy(result = result.copy(items = items))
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
                return RowResult(items, validUntil = kept.readAt + NETFLIX_TOP_TEN_AGE_MS, openPlaces = kept.places)
            }
        }
        val entries = shared(load, "netflix:${mediaType.value}") {
            source.netflixTopTenPage(mediaType)?.let { parseNetflixTopTen(it, mediaType) }
        }.await()
        if (entries == null) {
            log.w { "Netflix's Top 10 (${mediaType.value}) can't be read" }
            return RowResult(emptyList(), isComplete = false)
        }
        val popular = discover(load, popularOn(StreamingService.NETFLIX, mediaType)).await()
        val matches = coroutineScope {
            entries.map { entry -> async { matchOnNetflix(load, mediaType, entry, popular.orEmpty()) } }.awaitAll()
        }.map { match ->
            // The popular titles could have had it: without them nothing is known for certain.
            if (popular == null && match.item == null) NetflixMatch(hasFailed = true) else match
        }
        val items = matches.mapNotNull { it.item }
        // A failure isn't one of them: that match is asked for again.
        val openPlaces = entries.zip(matches).filter { (_, match) -> match.item == null && !match.hasFailed }
            .map { (entry, _) -> NetflixPlace(entry.rank, entry.name, entry.picture) }
        val isComplete = matches.none { it.hasFailed }
        // Complete, so every place is in one of the two.
        if (isComplete) {
            val readAt = synchronized(lock) { load.oldestAnswerAt } ?: source.now()
            source.keepNetflixTopTen(
                mediaType,
                KeptNetflixTopTen(
                    readAt = readAt,
                    language = language,
                    titles = items.mapNotNull { it.toKeptNetflixTitle() },
                    places = openPlaces,
                    version = NETFLIX_TOP_TEN_VERSION,
                ),
            )
        }
        return RowResult(items, isComplete, openPlaces = openPlaces)
    }

    private data class NetflixMatch(val item: ServiceRowItem? = null, val hasFailed: Boolean = false)

    /**
     * The one title on Netflix with exactly this name. With none, or more than one, the place stays open. Also when a
     * title of this name has just come out: it may be the one, and TMDB doesn't know yet that Netflix has it. The year
     * doesn't decide between titles of the same name, because several of them can be from one year.
     */
    private suspend fun matchOnNetflix(
        load: Load,
        mediaType: TmdbCollectionMediaType,
        entry: NetflixTopTenEntry,
        popular: List<MetaPreview>,
    ): NetflixMatch {
        val found = search(load, mediaType, entry.name).await() ?: return NetflixMatch(hasFailed = true)
        // Popular on Netflix, so it is there.
        val known = popular.filter { isSameName(entry.name, it.name) }.distinctBy { it.id }
        val others = found.filter { isSameName(entry.name, it.title.name, it.originalName) }
            .map { it.title }
            .distinctBy { it.id }
            .filter { other -> known.none { it.id == other.id } }
        if (known.isEmpty() && others.isEmpty()) return matchWithoutOwner(load, mediaType, entry, found)
        return onlyOneOnNetflix(load, mediaType, entry, known, others)
    }

    /**
     * Netflix writes "Dr. Seuss' The Grinch" where TMDB has "The Grinch". The shorter name says less, so only a film
     * counts that is from the same year as Netflix's.
     */
    private suspend fun matchWithoutOwner(
        load: Load,
        mediaType: TmdbCollectionMediaType,
        entry: NetflixTopTenEntry,
        found: List<TmdbNamedTitle>,
    ): NetflixMatch {
        if (mediaType != TmdbCollectionMediaType.MOVIE) return NetflixMatch()
        val year = entry.year ?: return NetflixMatch()
        val name = nameWithoutOwner(entry.name) ?: return NetflixMatch()
        val isFromYear = { title: MetaPreview -> title.rawReleaseDate?.take(4)?.toIntOrNull() == year }
        fun List<TmdbNamedTitle>.named() = filter { isSameName(name, it.title.name, it.originalName) }.map { it.title }
        // Also when the whole name's search has one of the year: the shorter name's may know a second one.
        val shorter = search(load, mediaType, name).await() ?: return NetflixMatch(hasFailed = true)
        val named = found.named() + shorter.named()
        val today = source.today()
        // A recent one counts whatever its year, because it leaves the place open.
        val candidates = named.distinctBy { it.id }.filter { isFromYear(it) || hasJustComeOut(it, today) }
        return onlyOneOnNetflix(load, mediaType, entry, known = emptyList(), candidates, isFromYear)
    }

    /** The one title that [fits] among the [known] ones, which are on Netflix, and those of the [others] that are too. */
    private suspend fun onlyOneOnNetflix(
        load: Load,
        mediaType: TmdbCollectionMediaType,
        entry: NetflixTopTenEntry,
        known: List<MetaPreview>,
        others: List<MetaPreview>,
        fits: (MetaPreview) -> Boolean = { true },
    ): NetflixMatch {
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
        val title = (known + onNetflix.map { (title, _) -> title }).filter(fits).singleOrNull() ?: return NetflixMatch()
        return NetflixMatch(ServiceRowItem(title, rank = entry.rank, season = entry.season))
    }

    /** From the newest on, in groups, until the row is full or [MAX_CHECKED_TITLES] have needed a request. */
    private suspend fun continueWatching(load: Load, service: StreamingService): RowResult {
        val titles = load.history.continueWatching
        val checks = mutableListOf<ServiceCheck<WatchProgressEntry>>()
        var items = emptyList<ServiceRowItem>()
        var requests = 0
        while (checks.size < titles.size && items.size < MAX_HISTORY_TITLES && requests < MAX_CHECKED_TITLES) {
            val group = titles.drop(checks.size).take(minOf(CHECK_GROUP, MAX_CHECKED_TITLES - requests))
            val answers = coroutineScope {
                group.map { entry ->
                    async {
                        val mediaType = historyMediaType(entry.parentMetaType)
                        checked(load, service, entry, mediaType, TitleId.of(entry.parentMetaId))
                    }
                }.awaitAll()
            }
            checks += answers
            requests += answers.count { it.neededRequest }
            items = continueWatchingOnService(checks)
        }
        return RowResult(
            items = items.take(MAX_HISTORY_TITLES),
            isComplete = checks.none { it.isOnService == null },
            notOnService = checks.filter { it.isOnService == false }.mapTo(mutableSetOf()) { it.title.historyKey },
        )
    }

    private suspend fun myList(load: Load, service: StreamingService): RowResult {
        val checks = coroutineScope {
            load.history.savedTitles.map { saved ->
                async { checked(load, service, saved, saved.mediaType, saved.id) }
            }.awaitAll()
        }
        return RowResult(
            items = savedOnService(checks),
            isComplete = checks.none { it.isOnService == null },
            notOnService = checks.filter { it.isOnService == false }.mapTo(mutableSetOf()) { it.title.title.historyKey },
        )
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
        val providers = knownId?.takeIf { it != NOT_ON_TMDB }?.let { includedOn(load, mediaType, it).await() }
        val neededRequest = synchronized(lock) {
            (id is TitleId.Imdb && idKey(mediaType, id) in load.asked) ||
                (knownId != null && providersKey(mediaType, knownId) in load.asked)
        }
        // Answered: a title TMDB doesn't know is on no service.
        if (knownId == NOT_ON_TMDB) return ServiceCheck(title, null, false, neededRequest)
        return ServiceCheck(title, knownId, providers?.includes(service), neededRequest)
    }

    /**
     * The row of the watched title number [ServiceRow.seedIndex], counting only those TMDB has given a name for: the
     * history's own can be an episode's or an id. The rows before it are worked out as well, from the same answers,
     * because two watched titles of one kind can lead to the same list.
     */
    private suspend fun becauseYouWatched(load: Load, service: StreamingService): RowResult {
        val watched = load.history.watchedTitles()
        val newest = watched.filter { it.id != null }.take(MAX_HISTORY_TITLES)
        val ids = coroutineScope { newest.map { async { tmdbId(load, it.mediaType, it.id) } }.awaitAll() }
        val known = newest.zip(ids).mapNotNull { (title, id) -> id?.takeIf { it != NOT_ON_TMDB }?.let { title to it } }
            .distinctBy { (title, id) -> title.mediaType to id }
        val shown = mutableSetOf<String>()
        var isComplete = null !in ids
        var before = 0
        var failedNames = 0
        for ((title, id) in known) {
            val seed = shared<SeedTitle>(load, "seed:${title.mediaType.value}:$id", lasts = { true }) {
                // Without a name it has failed, so that it is asked for again.
                source.seed(title.mediaType, id)?.takeIf { it.name.isNotBlank() }
            }.await()
            if (seed == null) {
                isComplete = false
                // Each can take a minute to fail.
                if (++failedNames == MAX_FAILED_NAMES) break
                continue
            }
            val isOwn = before >= load.row.seedIndex && takeSeed(load, service, title.mediaType to id)
            var found = emptyList<MetaPreview>()
            for (query in queriesLike(service, title.mediaType, seed.genres)) {
                val answer = discover(load, query).await()
                if (answer == null) isComplete = false
                found = answer.orEmpty()
                if (found.isNotEmpty()) break
            }
            val items = withoutWatched(
                items = found,
                mediaType = title.mediaType,
                watched = watched,
                watchedTmdbIds = known.filter { it.first.mediaType == title.mediaType }.mapTo(mutableSetOf()) { it.second },
            ).filter { shown.add(it.stableKey()) }
            if (isOwn) {
                return RowResult(items.map { ServiceRowItem(it) }, isComplete, seed.name, title.mediaType to id, title.id)
            }
            before++
        }
        return RowResult(emptyList(), isComplete)
    }

    /**
     * False when the other row starts from this title. That can happen after a failure: one row has gone on to the next
     * title, and when the other one asks, the first title is there again.
     */
    private fun takeSeed(load: Load, service: StreamingService, seed: Pair<TmdbCollectionMediaType, Int>): Boolean =
        synchronized(lock) {
            val isFree = load.session.pages[service]?.loads?.values.orEmpty().none { it !== load && it.seed == seed }
            if (isFree) load.seed = seed
            isFree
        }

    /** As [ServicePageSource.tmdbId]. */
    private suspend fun tmdbId(load: Load, mediaType: TmdbCollectionMediaType, id: TitleId?): Int? = when (id) {
        null -> null
        is TitleId.Tmdb -> id.id
        // TMDB can get to know the title later, but an id it has given stays.
        is TitleId.Imdb -> shared<Int>(load, idKey(mediaType, id), lasts = { it != NOT_ON_TMDB }) {
            source.tmdbId(mediaType, id.id)
        }.await()
    }

    private fun discover(load: Load, query: ServiceQuery): Deferred<List<MetaPreview>?> =
        shared(load, query) { source.discover(query) }

    private fun search(load: Load, mediaType: TmdbCollectionMediaType, name: String): Deferred<List<TmdbNamedTitle>?> =
        shared(load, "search:${mediaType.value}:${comparableName(name)}") { source.search(mediaType, name) }

    private fun includedOn(load: Load, mediaType: TmdbCollectionMediaType, tmdbId: Int): Deferred<Set<Int>?> =
        shared(load, providersKey(mediaType, tmdbId)) { source.includedOn(mediaType, tmdbId) }

    private fun idKey(mediaType: TmdbCollectionMediaType, id: TitleId.Imdb) = "id:${mediaType.value}:${id.id}"

    private fun providersKey(mediaType: TmdbCollectionMediaType, tmdbId: Int) = "providers:${mediaType.value}:$tmdbId"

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
                ?: newAnswer(session, key, now, lasts, ask).also {
                    session.answers[key] = it
                    load.asked += key
                }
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

        /** Titles of Continue watching that are checked at once. */
        const val CHECK_GROUP = 10

        /** After so many names that couldn't be read a "because you watched" row gives up. */
        const val MAX_FAILED_NAMES = 2
    }
}

/** A title in the history: a film and a show can have the same id. */
private typealias HistoryKey = Pair<TmdbCollectionMediaType?, String>

private val MetaPreview.historyKey: HistoryKey get() = historyMediaType(type) to id
private val WatchProgressEntry.historyKey: HistoryKey get() = historyMediaType(parentMetaType) to parentMetaId

/** How long an answer counts, and with it the rows made from it. */
internal const val ANSWER_AGE_MS = 24L * 60L * 60L * 1000L

/**
 * After a failure Netflix's Top 10 and the names of the genres aren't asked for again before this has passed. The same
 * goes for a card's details after the second failure.
 */
internal const val FAILURE_WAIT_MS = 5L * 60L * 1000L

/** The first of each list, then the second of each, and so on; every title once. */
internal fun inTurn(lists: List<List<MetaPreview>>): List<MetaPreview> =
    (0 until (lists.maxOfOrNull { it.size } ?: 0))
        .flatMap { index -> lists.mapNotNull { it.getOrNull(index) } }
        .distinctBy { it.stableKey() }
