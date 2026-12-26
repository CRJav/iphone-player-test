package com.nuvio.app.features.party

import co.touchlab.kermit.Logger
import com.nuvio.app.core.sync.AppForegroundMonitor
import com.nuvio.app.core.sync.AppVisibility
import com.nuvio.app.features.party.net.PartyAccount
import com.nuvio.app.features.party.net.PartyServer
import com.nuvio.app.features.party.net.PartySignIn
import com.nuvio.app.features.party.net.PartySignInNeeded
import com.nuvio.app.features.party.net.PartyStore
import com.nuvio.app.features.player.PlayerKind
import com.nuvio.app.features.player.PlayerSeam
import io.github.jan.supabase.realtime.Presence
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark

@OptIn(ExperimentalCoroutinesApi::class)
object PartyRepository {
    private val log = Logger.withTag("Party")
    private val dispatcher = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val mutex = Mutex()
    private val clock = PartyClock()

    private val _state = MutableStateFlow(PartyUiState())
    val state: StateFlow<PartyUiState> = _state.asStateFlow()

    private val _playback = MutableStateFlow<PartyPlayback?>(null)
    val playback: StateFlow<PartyPlayback?> = _playback.asStateFlow()

    private val _events = MutableSharedFlow<PartyEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<PartyEvent> = _events.asSharedFlow()

    private val _notices = MutableSharedFlow<PartyNotice>(extraBufferCapacity = 8)
    val notices: SharedFlow<PartyNotice> = _notices.asSharedFlow()

    /** Whether this build has Watch Party at all. Without it nothing of it is visible. */
    val available: StateFlow<Boolean> = MutableStateFlow(PartyServer.current != null).asStateFlow()

    private val _enabled = MutableStateFlow(true)

    /** False once the server said it is switched off, or lacks a function it needs. */
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _ownName = MutableStateFlow(PartyStore.name)

    /** The name others see: typed for parties only, never the profile's. */
    val ownName: StateFlow<String> = _ownName.asStateFlow()

    private var channel: PartyChannel? = null
    private var sessionScope: CoroutineScope? = null
    private var sessionJob: Job? = null
    private var persistJob: Job? = null
    private var presenceJob: Job? = null
    private var localPresence: PartyPresence? = null
    private var waitStartedAt: TimeMark? = null
    private var resumedAt: TimeMark? = null
    private val ignoredWaiting = mutableSetOf<String>()
    private var rejoining = false

    private var refreshJob: Job? = null
    private var refreshAgain = false
    private var refreshedAt: TimeMark? = null

    /** A message said this phone was removed. Only the server's "not_member" makes it true. */
    private var removalTold = false

    /** How often this phone began or ended telling the server its own new title, and how many of those still run. */
    private var mediaSends = 0
    private var mediaSending = 0

    init {
        scope.launch {
            PartyAccount.state.collect { signIn ->
                if (signIn != PartySignIn.SIGNED_IN && _state.value.party != null) {
                    mutex.withLock { stopSession() }
                }
            }
        }
        scope.launch {
            refreshEnabled()
            AppForegroundMonitor.events()
                .flowOn(Dispatchers.Main)
                .filter { it == AppVisibility.Foreground }
                .collect { refreshEnabled() }
        }
    }

    private val canUse: Boolean
        get() = available.value && PartyAccount.isSignedIn

    fun setOwnName(name: String) {
        PartyStore.name = name
        _ownName.value = PartyStore.name
    }

    /** Leaves the party first, so the seat is free, then ends this phone's session. */
    suspend fun signOut() {
        scope.launch {
            mutex.withLock {
                val party = _state.value.party
                stopSession()
                // Whatever becomes of this call, the sign-out on this phone follows.
                if (party != null) runCatching { withTimeoutOrNull(LEAVE_WAIT_MS) { runRemote { PartyApi.leave(party.id, deviceId()) } } }
            }
            PartyAccount.signOut()
        }.join()
    }

    fun nowMs(): Long = clock.nowMs()

    suspend fun create(media: PartyMedia): PartyError? =
        if (!media.isPartyTitle()) PartyError.FilmsOnly else start { identity -> PartyApi.create(identity, media, null) }

    suspend fun join(code: String): PartyError? =
        start { identity -> PartyApi.join(normalizePartyCode(code), identity) }

    suspend fun preview(code: String): PartyPreview =
        withContext(dispatcher) {
            try {
                val preview = PartyApi.preview(normalizePartyCode(code))
                when {
                    partyErrorOf(preview.error) == PartyError.Unavailable -> preview.also { _enabled.value = false }
                    preview.media?.isPartyTitle() == false -> PartyPreview(error = FILMS_ONLY)
                    else -> preview.copy(media = preview.media?.fromOthers())
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: PartyFunctionMissing) {
                _enabled.value = false
                PartyPreview(error = "unavailable")
            } catch (error: Throwable) {
                log.w { "Watch party preview failed: ${error::class.simpleName}" }
                PartyPreview(error = "network")
            }
        }

    fun leave() {
        scope.launch {
            mutex.withLock {
                val party = _state.value.party ?: return@withLock
                stopSession()
                runRemote { PartyApi.leave(party.id, deviceId()) }
            }
        }
    }

    fun end() {
        scope.launch {
            mutex.withLock {
                val party = _state.value.party ?: return@withLock
                val result = runRemote { PartyApi.end(party.id, deviceId()) } ?: return@withLock
                if (result.error == null) stopSession()
            }
        }
    }

    fun removeMember(memberId: String) {
        scope.launch {
            val party = _state.value.party ?: return@launch
            val snapshot = runRemote { PartyApi.removeMember(party.id, deviceId(), memberId) } ?: return@launch
            applySnapshot(snapshot)
        }
    }

    fun setHostOnly(enabled: Boolean) {
        scope.launch {
            val party = _state.value.party ?: return@launch
            if (!party.isHost || party.hostOnly == enabled) return@launch
            updateParty { it.copy(hostOnly = enabled) }
            val snapshot = runRemote { PartyApi.setHostOnly(party.id, deviceId(), enabled) }
            if (snapshot?.party == null) updateParty { it.copy(hostOnly = party.hostOnly) }
            snapshot?.let(::applySnapshot)
        }
    }

    fun publishPlayback(paused: Boolean, positionMs: Long, rate: Float) {
        val at = clock.nowMs()
        scope.launch { publish(paused = paused, positionMs = positionMs, rate = rate, waiting = false, at = at) }
    }

    fun publishMedia(media: PartyMedia, positionMs: Long) {
        scope.launch {
            val party = _state.value.party ?: return@launch
            if ((media == party.media && !party.elsewhere) || !party.isHost || !media.isPartyTitle()) return@launch
            val sameContent = media.key == party.media.key
            updateParty { it.copy(media = media, elsewhere = false) }
            val next = if (sameContent) {
                _playback.value
            } else {
                nextPlayback(party, paused = false, positionMs = positionMs, rate = 1f, waiting = false, mediaKey = media.key, at = clock.nowMs())
                    .also { _playback.value = it }
            }
            persistJob?.cancel()
            mediaSends++
            mediaSending++
            val snapshot = try {
                runRemote { PartyApi.update(party.id, deviceId(), media, next) }
            } finally {
                mediaSends++
                mediaSending--
            }
            snapshot?.let(::applySnapshot)
        }
    }

    fun setLocalStatus(status: PartyMemberStatus, mediaKey: String?, behindMs: Long? = null) {
        scope.launch {
            val party = _state.value.party ?: return@launch
            val next = PartyPresence(memberId = party.memberId, status = status, mediaKey = mediaKey, behindMs = behindMs)
            if (next == localPresence) return@launch
            localPresence = next
            if (status == PartyMemberStatus.Ready) ignoredWaiting.remove(party.memberId)
            updateParty { it.copy(presence = it.presence + (party.memberId to next)) }
            presenceJob?.cancel()
            presenceJob = sessionScope?.launch {
                delay(250)
                runCatching { channel?.send("status", encodePresence(next)) }
            }
        }
    }

    private suspend fun start(request: suspend (PartyIdentity) -> PartySnapshot): PartyError? {
        if (!available.value || !_enabled.value) return PartyError.Unavailable
        if (!canUse) return PartyError.SignInRequired
        val player = PlayerSeam.state.value
        if (player.open && (player.kind == PlayerKind.LIVE || player.kind == PlayerKind.OTHER)) return PartyError.FilmsOnly
        return withContext(dispatcher) {
            mutex.withLock {
                _state.update { it.copy(busy = true) }
                try {
                    val sentAt = clock.mark()
                    val snapshot = request(identity())
                    partyErrorOf(snapshot.error)?.let { error ->
                        if (error == PartyError.Unavailable) _enabled.value = false
                        return@withLock error
                    }
                    val party = snapshot.toActiveParty() ?: return@withLock PartyError.Network
                    if (!party.media.isPartyTitle()) {
                        runRemote { PartyApi.leave(party.id, deviceId()) }
                        return@withLock PartyError.FilmsOnly
                    }
                    stopSession()
                    clock.reset()
                    snapshot.serverTimeMs?.let { clock.addSample(it, sentAt) }
                    startSession(party, snapshot.party?.playback)
                    null
                } catch (error: CancellationException) {
                    throw error
                } catch (error: PartySignInNeeded) {
                    // Still signed in: the session only couldn't be renewed, for want of a connection.
                    if (PartyAccount.isSignedIn) PartyError.Network else PartyError.SignInRequired
                } catch (error: PartyFunctionMissing) {
                    _enabled.value = false
                    PartyError.Unavailable
                } catch (error: Throwable) {
                    log.w { "Watch party request failed: ${error::class.simpleName}" }
                    PartyError.Network
                } finally {
                    _state.update { it.copy(busy = false) }
                }
            }
        }
    }

    private fun startSession(party: ActiveParty, playback: PartyPlayback?) {
        val job = SupervisorJob(scope.coroutineContext[Job])
        val session = CoroutineScope(dispatcher + job)
        val partyChannel = PartyChannel(party.id, party.memberId)
        sessionJob = job
        sessionScope = session
        channel = partyChannel
        localPresence = null
        ignoredWaiting.clear()
        waitStartedAt = null
        resumedAt = null
        refreshJob = null
        refreshAgain = false
        refreshedAt = null
        removalTold = false
        _playback.value = playback?.takeIf { it.mediaKey == null || it.mediaKey == party.media.key }?.let(PartySync::limited)
        _state.value = PartyUiState(party = party)
        session.launch {
            runCatching {
                partyChannel.open(
                    scope = session,
                    onMessage = { event, payload -> session.launch { onMessage(event, payload) } },
                    onPresence = { joins, leaves -> session.launch { onPresence(joins, leaves) } },
                    onConnected = { connected -> session.launch { onConnection(connected) } },
                )
            }.onFailure { error -> log.w { "Watch party channel failed: ${error::class.simpleName}" } }
        }
        session.launch { heartbeatLoop() }
        session.launch { refineClock() }
        session.launch { coordinatorLoop() }
        PartyChat.start(PartyChatRoom(party.id, party.memberId, party.members))
    }

    private suspend fun stopSession() {
        sessionJob?.cancel()
        sessionJob = null
        sessionScope = null
        persistJob?.cancel()
        persistJob = null
        presenceJob = null
        channel?.close()
        channel = null
        localPresence = null
        _playback.value = null
        _state.value = PartyUiState()
        PartyChat.stop()
    }

    private fun finish(event: PartyEvent) {
        val partyId = _state.value.party?.id ?: return
        scope.launch {
            mutex.withLock {
                if (_state.value.party?.id != partyId) return@withLock
                stopSession()
                _events.tryEmit(event)
            }
        }
    }

    private suspend fun onConnection(connected: Boolean) {
        if (!connected) {
            updateParty { current -> current.copy(connected = false, presence = current.presence.filterKeys { it == current.memberId }) }
            return
        }
        updateParty { it.copy(connected = true) }
        val party = _state.value.party ?: return
        val presence = encodePresence(ownPresence(party))
        runCatching { channel?.track(presence) }
        runCatching { channel?.send("status", presence) }
        _playback.value?.let { current -> runCatching { channel?.send("state", encodePlayback(current)) } }
        requestState(party)
        PartyChat.refresh()
    }

    private suspend fun onMessage(event: String, payload: JsonObject) {
        val party = _state.value.party ?: return
        when (event) {
            "state" -> decode(payload, PartyPlayback.serializer())?.let(::accept)
            "state_request" -> {
                if (payload.string("member_id") == party.memberId) return
                runCatching { channel?.send("status", encodePresence(ownPresence(party))) }
                val current = _playback.value ?: return
                runCatching { channel?.send("state", encodePlayback(current)) }
            }
            "status" -> decode(payload, PartyPresence.serializer())?.let(::applyStatus)
            // Any member can send these, so what they say is not believed: the server is asked, and its answer counts.
            "control", "member_joined", "ended", "media" -> requestRefresh()
            "member_left" -> {
                if (payload.string("member_id") == party.memberId && payload.string("reason") == "removed") removalTold = true
                requestRefresh()
            }
            "chat" -> PartyChat.receive(payload)
        }
    }

    private fun onPresence(joins: Map<String, Presence>, leaves: Map<String, Presence>) {
        val party = _state.value.party ?: return
        val presence = party.presence.toMutableMap()
        val left = leaves.keys.filter { it != party.memberId && it !in joins }
        presence -= left.toSet()
        joins.forEach { (key, value) ->
            if (key == party.memberId || key in presence) return@forEach
            val decoded = decode(value.state, PartyPresence.serializer()) ?: PartyPresence(memberId = key)
            presence[key] = decoded.copy(memberId = key)
            if (decoded.status == PartyMemberStatus.Ready) ignoredWaiting.remove(key)
        }
        updateParty { it.copy(presence = presence) }
        if (left.isNotEmpty()) sessionScope?.launch { requestState(party) }
    }

    private suspend fun requestState(party: ActiveParty) {
        runCatching { channel?.send("state_request", buildJsonObject { put("member_id", party.memberId) }) }
    }

    private fun applyStatus(status: PartyPresence) {
        val party = _state.value.party ?: return
        if (status.memberId == party.memberId) return
        if (status.status == PartyMemberStatus.Ready) ignoredWaiting.remove(status.memberId)
        updateParty { it.copy(presence = it.presence + (status.memberId to status)) }
    }

    private fun ownPresence(party: ActiveParty): PartyPresence =
        localPresence ?: PartyPresence(memberId = party.memberId)

    /** Asks the server how the party stands: one request at a time, with a gap, and once more when something came meanwhile. */
    private fun requestRefresh() {
        refreshAgain = true
        if (refreshJob?.isActive == true) return
        refreshJob = sessionScope?.launch {
            var failures = 0
            while (refreshAgain) {
                refreshedAt?.let { delay(REFRESH_GAP - it.elapsedNow()) }
                refreshAgain = false
                val answered = refresh()
                refreshedAt = clock.mark()
                // What the message was about is still not known: ask again, but not for ever.
                failures = if (answered) 0 else failures + 1
                if (!answered && failures < REFRESH_TRIES) refreshAgain = true
            }
        }
    }

    /** False: no answer, or none this app understands. */
    private suspend fun refresh(): Boolean {
        val party = _state.value.party ?: return true
        val told = removalTold
        val sends = mediaSends
        val snapshot = runRemote { PartyApi.heartbeat(party.id, deviceId()) } ?: return false
        if (mediaSending > 0 || sends != mediaSends) {
            // This phone changed the title meanwhile: the answer may still hold the old one.
            refreshAgain = true
            return true
        }
        // Still a member: the message was wrong. One that came after the question waits for the next answer.
        if (told && snapshot.error == null && snapshot.party != null) removalTold = false
        if (!applySnapshot(snapshot)) return false
        val now = _state.value.party ?: return true
        // A play or pause sent before this answer came was refused as one of another title or host: ask for it again.
        if (now.media.key != party.media.key || now.hostMemberId != party.hostMemberId || now.hostOnly != party.hostOnly ||
            now.elsewhere != party.elsewhere
        ) requestState(now)
        return true
    }

    /** False: an answer that says nothing this app understands. */
    private fun applySnapshot(snapshot: PartySnapshot): Boolean {
        when (snapshot.error) {
            null -> Unit
            "not_member" -> {
                // Whoever was removed doesn't come back by itself.
                if (removalTold) finish(PartyEvent.Removed) else rejoinOrFinish()
                return true
            }
            "removed" -> {
                finish(PartyEvent.Removed)
                return true
            }
            "party_ended", "party_not_found" -> {
                finish(PartyEvent.Ended)
                return true
            }
            "unavailable" -> {
                switchedOff()
                return true
            }
            else -> return false
        }
        val info = snapshot.party ?: return false
        val before = _state.value.party ?: return true
        updateParty { current ->
            current.copy(
                members = snapshot.members,
                hostMemberId = info.hostMemberId,
                maxMembers = info.maxMembers,
                hostOnly = info.hostOnly,
                presence = current.presence.filterKeys { key -> snapshot.members.any { it.id == key } },
            )
        }
        announceChanges(before, snapshot.members, info.hostOnly)
        val known = _state.value.party
        if (known?.elsewhere == true || info.media.key != known?.media?.key) applyMedia(info.media, info.playback)
        info.playback?.let(::accept)
        return true
    }

    /** Who came, who left and who may control now, told by comparing the server's answer with what this phone knew. */
    private fun announceChanges(before: ActiveParty, members: List<PartyMember>, hostOnly: Boolean) {
        before.members.filter { old -> old.id != before.memberId && members.none { it.id == old.id } }.forEach {
            ignoredWaiting.remove(it.id)
            _events.tryEmit(PartyEvent.MemberLeft(it.displayName))
        }
        members.filter { it.id != before.memberId && before.member(it.id) == null }.forEach {
            _events.tryEmit(PartyEvent.MemberJoined(it.displayName))
        }
        if (hostOnly != before.hostOnly && !before.isHost) _events.tryEmit(PartyEvent.ControlChanged(hostOnly))
    }

    private fun applyMedia(sent: PartyMedia, playback: PartyPlayback?) {
        val party = _state.value.party ?: return
        if (!sent.isPartyTitle()) {
            // Without a playback to follow, the player no longer pulls the viewer back to the old one.
            _playback.value = null
            updateParty { it.copy(elsewhere = true) }
            return
        }
        val media = sent.fromOthers()
        val changed = media.key != party.media.key
        updateParty { it.copy(media = media, elsewhere = false) }
        if (changed) {
            _playback.value = playback?.takeIf { it.mediaKey == null || it.mediaKey == media.key }?.let(PartySync::limited)
            ignoredWaiting.clear()
            waitStartedAt = null
            _events.tryEmit(PartyEvent.MediaChanged(media))
        } else {
            playback?.let(::accept)
        }
    }

    private fun accept(sent: PartyPlayback) {
        val candidate = PartySync.limited(sent) ?: return
        val party = _state.value.party ?: return
        if (party.elsewhere) return
        if (candidate.mediaKey != null && candidate.mediaKey != party.media.key) return
        if (party.hostOnly && candidate.memberId != party.hostMemberId) return
        val current = _playback.value
        if (!PartySync.isNewer(candidate, current)) return
        if (current != null && current.paused && !candidate.paused) {
            resumedAt = clock.mark()
            if (current.waiting) ignoredWaiting += PartySync.waitingMemberIds(party, emptySet())
        }
        _playback.value = candidate
        if (candidate.memberId == party.memberId) return
        val action = PartySync.actionOf(current, candidate) ?: return
        val name = party.member(candidate.memberId)?.displayName ?: return
        _notices.tryEmit(PartyNotice(name, action, candidate.positionMs, candidate.rate))
    }

    private suspend fun publish(
        paused: Boolean,
        positionMs: Long,
        rate: Float,
        waiting: Boolean,
        at: Long = clock.nowMs(),
    ) {
        val party = _state.value.party ?: return
        if (!party.canControl || party.elsewhere) return
        val current = _playback.value
        val next = nextPlayback(party, paused, positionMs, rate, waiting, party.media.key, at)
        if (current != null && current.paused && !paused) {
            resumedAt = clock.mark()
            if (current.waiting && !waiting) ignoredWaiting += PartySync.waitingMemberIds(party, emptySet())
        }
        if (!waiting) waitStartedAt = null
        _playback.value = next
        runCatching { channel?.send("state", encodePlayback(next)) }
        schedulePersist()
    }

    private fun nextPlayback(
        party: ActiveParty,
        paused: Boolean,
        positionMs: Long,
        rate: Float,
        waiting: Boolean,
        mediaKey: String,
        at: Long,
    ) = PartyPlayback(
        seq = (_playback.value?.seq ?: 0L) + 1L,
        memberId = party.memberId,
        paused = paused,
        positionMs = positionMs.coerceAtLeast(0L),
        rate = rate.coerceIn(PartySync.RATES),
        at = at,
        mediaKey = mediaKey,
        waiting = waiting,
    )

    private fun schedulePersist() {
        persistJob?.cancel()
        persistJob = sessionScope?.launch {
            delay(PERSIST_DELAY)
            val party = _state.value.party ?: return@launch
            val playback = _playback.value ?: return@launch
            runRemote { PartyApi.update(party.id, deviceId(), null, playback) }?.let { applySnapshot(it) }
        }
    }

    private suspend fun heartbeatLoop() {
        while (currentScopeActive()) {
            delay(HEARTBEAT_INTERVAL)
            if (_state.value.party == null) return
            requestRefresh()
        }
    }

    private suspend fun refreshEnabled() {
        // Asked only once parties were used in this run: opening the app sends nothing.
        if (!PartyAccount.isOpen) return
        val enabled = runRemote { PartyApi.enabled() } ?: return
        if (enabled) _enabled.value = true else switchedOff()
    }

    private fun switchedOff() {
        _enabled.value = false
        finish(PartyEvent.Ended)
    }

    private suspend fun refineClock() {
        repeat(CLOCK_SAMPLES) {
            delay(CLOCK_SAMPLE_GAP)
            val sentAt = clock.mark()
            runCatching { PartyApi.clock() }.getOrNull()?.let { clock.addSample(it, sentAt) }
        }
    }

    private suspend fun coordinatorLoop() {
        while (currentScopeActive()) {
            delay(COORDINATOR_TICK)
            val party = _state.value.party ?: return
            if (!party.connected) continue
            if (PartySync.coordinatorId(party) != party.memberId) {
                waitStartedAt = null
                continue
            }
            val playback = _playback.value ?: continue
            if (playback.mediaKey != null && playback.mediaKey != party.media.key) continue
            val waiting = PartySync.waitingMemberIds(party, ignoredWaiting)
            if (!playback.paused) {
                val graceOver = resumedAt?.let { it.elapsedNow() > RESUME_GRACE } ?: true
                if (waiting.isNotEmpty() && graceOver) {
                    val position = PartySync.expectedPositionMs(playback, clock.nowMs())
                    publish(paused = true, positionMs = position, rate = playback.rate, waiting = true)
                    waitStartedAt = clock.mark()
                }
            } else if (playback.waiting) {
                val started = waitStartedAt ?: clock.mark().also { waitStartedAt = it }
                if (waiting.isEmpty() || started.elapsedNow() > WAIT_LIMIT) {
                    ignoredWaiting += waiting
                    publish(paused = false, positionMs = playback.positionMs, rate = playback.rate, waiting = false)
                }
            }
        }
    }

    private fun rejoinOrFinish() {
        val party = _state.value.party ?: return
        if (rejoining) return
        rejoining = true
        scope.launch {
            try {
                mutex.withLock {
                    if (_state.value.party?.id != party.id) return@withLock
                    val snapshot = runRemote { PartyApi.join(party.code, identity()) }
                    val rejoined = snapshot?.takeIf { it.error == null }?.toActiveParty()
                    if (rejoined == null || !rejoined.media.isPartyTitle()) {
                        stopSession()
                        if (rejoined != null) runRemote { PartyApi.leave(rejoined.id, deviceId()) }
                        _events.tryEmit(if (snapshot?.error == "removed") PartyEvent.Removed else PartyEvent.Ended)
                        return@withLock
                    }
                    if (rejoined.memberId == party.memberId) {
                        updateParty { it.copy(members = rejoined.members, hostMemberId = rejoined.hostMemberId) }
                        return@withLock
                    }
                    val playback = _playback.value
                    stopSession()
                    startSession(rejoined, playback)
                }
            } finally {
                rejoining = false
            }
        }
    }

    private fun currentScopeActive(): Boolean = sessionScope?.isActive == true

    private fun updateParty(transform: (ActiveParty) -> ActiveParty) {
        _state.update { state -> state.party?.let { state.copy(party = transform(it)) } ?: state }
    }

    private suspend fun <T> runRemote(block: suspend () -> T): T? =
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (error: PartyFunctionMissing) {
            switchedOff()
            null
        } catch (error: Throwable) {
            // The kind only: the text may hold the server's address, or a party code from a reply that couldn't be read.
            log.w { "Watch party call failed: ${error::class.simpleName}" }
            null
        }

    private fun identity() = PartyIdentity(deviceId = deviceId(), displayName = _ownName.value)

    private fun deviceId(): String = PartyStore.deviceId()

    private fun encodePlayback(playback: PartyPlayback): JsonObject =
        PartyApi.json.encodeToJsonElement(PartyPlayback.serializer(), playback).jsonObject

    private fun encodePresence(presence: PartyPresence): JsonObject =
        PartyApi.json.encodeToJsonElement(PartyPresence.serializer(), presence).jsonObject

    private fun <T> decode(element: JsonElement, serializer: KSerializer<T>): T? =
        runCatching { PartyApi.json.decodeFromJsonElement(serializer, element) }.getOrNull()

    private fun JsonObject.string(key: String): String? =
        (get(key) as? JsonPrimitive)?.contentOrNull

    private fun PartySnapshot.toActiveParty(): ActiveParty? {
        val info = party ?: return null
        val self = memberId ?: return null
        return ActiveParty(
            id = info.id,
            code = info.code,
            memberId = self,
            hostMemberId = info.hostMemberId,
            members = members,
            presence = emptyMap(),
            media = info.media.fromOthers(),
            maxMembers = info.maxMembers,
            connected = false,
            hostOnly = info.hostOnly,
        )
    }

    private val HEARTBEAT_INTERVAL = 2.minutes
    private val REFRESH_GAP = 2.seconds
    private const val REFRESH_TRIES = 3
    private const val LEAVE_WAIT_MS = 5_000L
    private val PERSIST_DELAY = 1.5.seconds
    private val COORDINATOR_TICK = 0.5.seconds
    private val RESUME_GRACE = 3.seconds
    private val WAIT_LIMIT = 15.seconds
    private val CLOCK_SAMPLE_GAP = 0.4.seconds
    private const val CLOCK_SAMPLES = 4
}

fun normalizePartyCode(input: String): String =
    input.uppercase().filter { it in PARTY_CODE_ALPHABET }

fun isValidPartyCode(input: String): Boolean = normalizePartyCode(input).length == PARTY_CODE_LENGTH

fun formatPartyCode(code: String): String =
    normalizePartyCode(code).let { if (it.length == PARTY_CODE_LENGTH) "${it.take(3)} ${it.drop(3)}" else it }

const val PARTY_CODE_LENGTH = 6
private const val PARTY_CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
