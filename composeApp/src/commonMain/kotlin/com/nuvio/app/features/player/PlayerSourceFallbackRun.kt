package com.nuvio.app.features.player

import com.nuvio.app.features.streams.StreamItem

/** The sources auto source selection tried before the one that plays, and how many further ones. */
internal data class PlayerSourceFallbackTried(val keys: Set<String>, val attempts: Int) {
    companion object {
        /** A source auto selection picked first, with nothing tried before it. */
        val None = PlayerSourceFallbackTried(keys = emptySet(), attempts = 0)
    }
}

/** What resolving one auto-selected source gave. */
internal sealed interface PlayerSourceResolveAttempt<out T, out F> {
    /** The source is ready to play. */
    data class Resolved<T>(val value: T) : PlayerSourceResolveAttempt<T, Nothing>

    /** The source cannot be played, in a way the next source may get past. */
    data class Failed<F>(val failure: F) : PlayerSourceResolveAttempt<Nothing, F>
}

internal data class PlayerSourceFallbackRun<T, F>(
    /** What the source that resolved gave, or null when none did. */
    val resolved: T?,
    /** The failure of the last source tried, to show when none resolved. */
    val failure: F?,
    /** The sources tried, the one that resolved included. */
    val tried: PlayerSourceFallbackTried,
)

/**
 * Resolves [first] and, while a source cannot be played, the one [nextCandidate] picks next, up to
 * [maxSources] further ones. With [maxSources] at 0 only [first] is tried.
 */
internal suspend fun <T : Any, F : Any> resolveWithSourceFallback(
    first: StreamItem,
    maxSources: Int,
    resolve: suspend (StreamItem) -> PlayerSourceResolveAttempt<T, F>,
    nextCandidate: (failed: StreamItem, triedKeys: Set<String>) -> StreamItem?,
): PlayerSourceFallbackRun<T, F> {
    val triedKeys = mutableSetOf<String>()
    var attempts = 0
    var candidate = first
    while (true) {
        val attempt = resolve(candidate)
        candidate.playerSourceIdentityKey()?.let(triedKeys::add)
        val failure = when (attempt) {
            is PlayerSourceResolveAttempt.Resolved -> {
                return PlayerSourceFallbackRun(attempt.value, null, PlayerSourceFallbackTried(triedKeys, attempts))
            }
            is PlayerSourceResolveAttempt.Failed -> attempt.failure
        }
        val next = if (attempts < maxSources) nextCandidate(candidate, triedKeys) else null
        if (next == null) return PlayerSourceFallbackRun(null, failure, PlayerSourceFallbackTried(triedKeys, attempts))
        attempts++
        candidate = next
    }
}

/**
 * The error of the source at [url]. [isDue]: the app no longer looks for another one, as the viewer has chosen something.
 * [timedOut]: the source took too long to start, so it may only be slow. Any other error is one of the engine.
 */
internal data class HeldBackError(
    val url: String,
    val message: String?,
    val isDue: Boolean = false,
    val timedOut: Boolean = false,
)

/** A time that runs out doesn't take the place of an error the engine has told of this source. */
internal fun PlayerScreenRuntime.holdBackError(
    failedUrl: String,
    message: String?,
    isDue: Boolean = false,
    timedOut: Boolean = false,
) {
    val engineError = heldBackError?.takeIf { timedOut && it.url == failedUrl && !it.timedOut }
    heldBackError = engineError?.copy(isDue = isDue) ?: HeldBackError(failedUrl, message, isDue, timedOut)
}

/**
 * The source on screen, whose error is held back, plays. After a time that ran out it is also enough that it has loaded
 * and is paused or buffers. Not after an error of the engine: the length stays known when a source breaks.
 */
internal fun PlayerScreenRuntime.hasStartedAfterAll(
    timedOut: Boolean = heldBackError?.let { it.url == activeSourceUrl && it.timedOut } == true,
): Boolean = playbackSnapshot.isPlaying || (timedOut && initialLoadCompleted && playbackSnapshot.durationMs > 0L)

/**
 * Shows [message] for a source that didn't start, unless it [hasStartedAfterAll]. Should it play later,
 * [clearStartErrorOncePlaying] takes it away.
 */
internal fun PlayerScreenRuntime.showStartError(message: String?, timedOut: Boolean) {
    if (hasStartedAfterAll(timedOut)) return
    errorMessage = message
    shownStartError = message
    controlsVisible = !playerControlsLocked
}

/** With every answer of the player. An error that came later is another one and stays. */
internal fun PlayerScreenRuntime.clearStartErrorOncePlaying() {
    val shown = shownStartError ?: return
    if (!playbackSnapshot.isPlaying || playbackSnapshot.isLoading) return
    shownStartError = null
    if (errorMessage == shown) errorMessage = null
}

/**
 * With every choice of the viewer, as they make it, and every switch: what the app looks for in place of a source that
 * failed doesn't open any more. Should the choice fail, [showHeldBackError] tells what is wrong with the one on screen.
 */
internal fun PlayerScreenRuntime.cancelSourceFallback() {
    val running = listOfNotNull(sourceFallbackJob, usenetFallbackJob, linkRefreshJob).filter { it.isActive }
    sourceFallbackJob = null
    usenetFallbackJob = null
    linkRefreshJob = null
    if (running.isEmpty()) return
    running.forEach { it.cancel() }
    heldBackError = heldBackError?.copy(isDue = true)
}

/** What the viewer chose last is searched for or prepared: a source, the next episode by a tap, one from the list. */
internal val PlayerScreenRuntime.isViewersChoiceOnItsWay: Boolean
    get() = sourcePreparation != null || (isNextEpisodeOnItsWay && !nextEpisodeAutoPlayAutomatic)

/** True when no fallback may start for [failedUrl], as the viewer's choice comes first. */
internal fun PlayerScreenRuntime.waitsForViewersChoice(failedUrl: String, message: String?, timedOut: Boolean = false): Boolean {
    if (!isViewersChoiceOnItsWay) return false
    holdBackError(failedUrl, message, isDue = true, timedOut = timedOut)
    return true
}

/** The viewer's choice didn't open, so the source that failed is still on screen. */
internal fun PlayerScreenRuntime.showHeldBackError() {
    val error = heldBackError?.takeIf { it.isDue } ?: return
    if (isViewersChoiceOnItsWay) return
    heldBackError = null
    if (error.url != activeSourceUrl || errorMessage != null || playbackSnapshot.isPlaying) return
    if (error.timedOut) return showStartError(error.message, timedOut = true)
    errorMessage = error.message
    controlsVisible = !playerControlsLocked
}

/**
 * Starts the fallback over for a source that replaced the playing one in place, such as the next
 * episode. Only a source auto source selection picked falls back, [autoSelection] then holds the
 * sources tried before it, and the count belongs to the episode the sources were tried for.
 */
internal fun PlayerScreenRuntime.restartSourceFallback(
    sourceUrl: String,
    autoSelection: PlayerSourceFallbackTried?,
) {
    cancelSourceFallback()
    autoSelectedSourceUrl = sourceUrl.takeIf { autoSelection != null && it.isNotBlank() }
    sourceFallbackAttempts = autoSelection?.attempts ?: 0
    sourceFallbackTriedKeys.clear()
    autoSelection?.let { tried -> sourceFallbackTriedKeys += tried.keys }
}
