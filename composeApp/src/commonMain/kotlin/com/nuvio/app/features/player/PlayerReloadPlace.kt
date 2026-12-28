package com.nuvio.app.features.player

import kotlin.math.abs

/** What to tell the app instead of the engine's own answer, and where the engine has to go now. */
internal class PlayerReloadAnswer(val snapshot: PlayerPlaybackSnapshot, val seekToMs: Long? = null)

/**
 * The place in a film or episode while the app loads the same source again, as when its VPN drops and comes back. The
 * engine starts such a file at 0:00, so the app hears the place from here until the engine is there again: nothing
 * that saves or sends progress sees 0:00 or the first seconds. Every seek replaces the place.
 *
 * Off until [keep]. When a party takes over during a reload, the place holds until that is done: so the host sends the
 * party this place and not 0:00, and a guest's jump to the party's place replaces it like any seek.
 *
 * Asked about four times a second; all limits here count those answers, so time spent suspended doesn't count.
 */
internal class PlayerReloadPlace {
    private var keeps = false

    /** Kept only until the reload under way is done, or the load that is owed. */
    private var isLeaving = false
    private var source: String? = null

    /** Where the film is, or where the last seek goes. */
    private var placeMs = 0L
    private var durationMs = 0L

    /** [placeMs] is a seek's target that the engine hasn't confirmed. */
    private var isTarget = false

    /** The answer right after a seek can still be the old place. */
    private var skipNext = false
    private var answersElsewhere = 0

    /** Where the file that is open now last was, null for one that hasn't reached the place yet. */
    private var fromMs: Long? = null

    /** The old file's last answer, and whether it has jumped since [fromMs]: playing on never does, only a seek. */
    private var lastMs = 0L
    private var hasJumped = false
    private var hasEnded = false

    /** The film had ended, so it was not loaded again. A seek needs that load. */
    private var owesLoad = false

    private var isReloading = false
    private var oldFile = ""
    private var isNewFile = false
    private var isSought = false
    private var tries = 0
    private var answersOpen = 0

    /** Answers since the old file last went on. */
    private var answersStill = 0

    /** For films and episodes on an iPhone, outside a synced party. */
    fun keep(keep: Boolean) {
        isLeaving = !keep && keeps && (isReloading || owesLoad)
        if (isLeaving) return
        if (!keep) forget()
        keeps = keep
    }

    /**
     * The app is about to load [source]; [file] is the engine's name for what it has now. False: don't. A film at its
     * end stays there and must not begin again.
     */
    fun loads(source: String, file: String): Boolean {
        val isAgain = keeps && source == this.source
        this.source = source
        if (!isAgain || (placeMs <= 0L && !isReloading)) {
            forget()
            return true
        }
        if (isReloading && file != oldFile) fromMs = null
        oldFile = file
        if (hasEnded) {
            owesLoad = true
            return false
        }
        startReload()
        return true
    }

    /** Any seek, whoever asks for it. True: load the source now, that was put off. */
    fun seeksTo(positionMs: Long): Boolean {
        if (!keeps) return false
        placeMs = positionMs.coerceAtLeast(0L).let { if (durationMs > 0L) it.coerceAtMost(durationMs) else it }
        isTarget = true
        skipNext = true
        answersElsewhere = 0
        // Where a seek before this one went is the old place now.
        if (fromMs != null) fromMs = lastMs
        hasJumped = false
        hasEnded = false
        isSought = false
        tries = 0
        if (!owesLoad) return false
        owesLoad = false
        startReload()
        return true
    }

    fun seeksBy(offsetMs: Long): Boolean = seeksTo(placeMs + offsetMs)

    /** [file] is asked only while a load is under way: the engine's name for what it has now, "" when it has none. */
    fun answer(engine: PlayerPlaybackSnapshot, file: () -> String): PlayerReloadAnswer {
        val answer = when {
            !keeps -> PlayerReloadAnswer(engine)
            owesLoad -> PlayerReloadAnswer(
                held(engine).copy(isLoading = false, isOpening = false, isPlaying = false, isEnded = true),
            )
            isReloading -> whileReloading(engine, file())
            else -> PlayerReloadAnswer(follow(engine))
        }
        if (isLeaving && !isReloading && !owesLoad) forget()
        return answer
    }

    /**
     * The engine's error, or null while it stops nothing: a load that failed, as without the VPN's route, leaves the old
     * file playing what it has. That can be the rest of the film, and its end counts then. Ask after [answer].
     */
    fun error(message: String?): String? {
        val goesOn = isReloading && !isNewFile && answersStill < STILL_ANSWERS
        return message.takeUnless { owesLoad || goesOn }
    }

    private fun follow(engine: PlayerPlaybackSnapshot): PlayerPlaybackSnapshot {
        if (skipNext) {
            skipNext = false
        } else if (hasPlace(engine)) {
            // A seek can end elsewhere: at a key frame, or nowhere in a source that can't seek.
            if (!isTarget || isNear(engine) || ++answersElsewhere >= SETTLED_ANSWERS) take(engine)
        }
        // A file that was lost answers 0.
        val isLost = engine.isLoading && !engine.isEnded && engine.positionMs <= 0L && placeMs > 0L
        return if (isLost) engine.copy(positionMs = placeMs, bufferedPositionMs = placeMs) else engine
    }

    private fun whileReloading(engine: PlayerPlaybackSnapshot, file: String): PlayerReloadAnswer {
        if (engine.isOpening) {
            // Also when it is opened once more: the seek has to be sent again.
            isNewFile = true
            fromMs = null
            isSought = false
            answersOpen = 0
            return PlayerReloadAnswer(held(engine))
        }
        if (!isNewFile && (file.isEmpty() || file == oldFile)) {
            // Not loaded, without the VPN's route or before the view is ready. What the old file still has goes on.
            if (hasPlace(engine)) noteJump(engine)
            if (skipNext) {
                skipNext = false
            } else if (hasPlace(engine) && (!engine.isEnded || isAtEnd(engine)) &&
                (!isTarget || isNear(engine) || hasLandedBeside(engine))
            ) {
                take(engine)
                answersStill = 0
                return PlayerReloadAnswer(engine)
            }
            answersStill += 1
            return PlayerReloadAnswer(held(engine))
        }
        isNewFile = true
        fromMs = null
        isTarget = true
        answersOpen += 1
        // Another file than before: a seek past its end would count as watched.
        if (engine.durationMs > 0L && placeMs > engine.durationMs + SHORTER_MS) return giveUp(engine)
        if (!isSought) {
            if (engine.durationMs <= 0L && answersOpen < SETTLED_ANSWERS) return PlayerReloadAnswer(held(engine))
            isSought = true
            skipNext = true
            answersElsewhere = 0
            tries += 1
            return PlayerReloadAnswer(held(engine), seekToMs = placeMs)
        }
        if (skipNext) {
            skipNext = false
            return PlayerReloadAnswer(held(engine))
        }
        if (engine.isLoading && !engine.isEnded) {
            return if (answersOpen >= LAST_ANSWER) giveUp(engine) else PlayerReloadAnswer(held(engine))
        }
        // Later than the place is fine: it plays on from there.
        if (engine.positionMs >= placeMs - NEAR_MS) {
            isReloading = false
            take(engine)
            return PlayerReloadAnswer(engine)
        }
        answersElsewhere += 1
        if (answersElsewhere >= SETTLED_ANSWERS) {
            if (tries >= MAX_TRIES) return giveUp(engine)
            isSought = false
        }
        return PlayerReloadAnswer(held(engine))
    }

    /** From here on the engine's own answers count again, wherever it is. */
    private fun giveUp(engine: PlayerPlaybackSnapshot): PlayerReloadAnswer {
        isReloading = false
        skipNext = false
        answersElsewhere = SETTLED_ANSWERS
        return PlayerReloadAnswer(follow(engine))
    }

    private fun startReload() {
        isReloading = true
        isNewFile = false
        isSought = false
        tries = 0
        answersOpen = 0
        answersStill = 0
    }

    private fun held(engine: PlayerPlaybackSnapshot) = engine.copy(
        isLoading = true,
        isEnded = false,
        durationMs = if (durationMs > 0L) durationMs else engine.durationMs,
        positionMs = placeMs,
        bufferedPositionMs = placeMs,
    )

    private fun hasPlace(engine: PlayerPlaybackSnapshot): Boolean =
        !engine.isOpening && (!engine.isLoading || engine.isEnded) && engine.positionMs > 0L

    private fun isNear(engine: PlayerPlaybackSnapshot): Boolean = abs(engine.positionMs - placeMs) <= NEAR_MS

    private fun noteJump(engine: PlayerPlaybackSnapshot) {
        if (abs(engine.positionMs - lastMs) > STEP_MS) {
            hasJumped = true
            answersElsewhere = 0
        }
        lastMs = engine.positionMs
    }

    /**
     * The seek went to a key frame further off. Skipping forwards and back can make the target the start again, so a jump
     * counts too, once it goes on from there. Where the file can't seek it plays on from where it was without one, and the
     * target holds for the next load.
     */
    private fun hasLandedBeside(engine: PlayerPlaybackSnapshot): Boolean {
        val from = fromMs ?: return false
        if (!hasJumped && abs(engine.positionMs - placeMs) >= abs(engine.positionMs - from)) return false
        answersElsewhere += 1
        return answersElsewhere >= SETTLED_ANSWERS
    }

    /** A stream that broke off reports an end too. */
    private fun isAtEnd(engine: PlayerPlaybackSnapshot): Boolean =
        engine.isEnded && engine.durationMs > 0L && engine.positionMs >= engine.durationMs - NEAR_MS

    private fun take(engine: PlayerPlaybackSnapshot) {
        placeMs = engine.positionMs
        fromMs = placeMs
        lastMs = placeMs
        hasJumped = false
        if (engine.durationMs > 0L) durationMs = engine.durationMs
        isTarget = false
        answersElsewhere = 0
        hasEnded = isAtEnd(engine)
    }

    private fun forget() {
        if (isLeaving) keeps = false
        isLeaving = false
        placeMs = 0L
        durationMs = 0L
        isTarget = false
        skipNext = false
        answersElsewhere = 0
        fromMs = null
        hasEnded = false
        owesLoad = false
        isReloading = false
    }

    private companion object {
        const val NEAR_MS = 5_000L
        const val SHORTER_MS = 1_000L

        /** Further than a film gets between two answers, also at a high speed. */
        const val STEP_MS = 2_000L

        /** One second. */
        const val SETTLED_ANSWERS = 4
        const val MAX_TRIES = 3

        /** Two seconds: longer than a seek takes to settle. */
        const val STILL_ANSWERS = 8

        /** One minute with the file open and the seek still under way. */
        const val LAST_ANSWER = 240
    }
}
