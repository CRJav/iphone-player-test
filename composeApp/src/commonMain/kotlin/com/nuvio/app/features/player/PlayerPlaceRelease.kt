package com.nuvio.app.features.player

import kotlin.math.abs

/**
 * Whether the place of the playback on screen may lower the one the Nuvio account has. After a resume that failed,
 * or in a source that can't seek, the film plays on from 0:00 and nobody meant that. So only once a seek of the viewer
 * has landed, when the viewer chose "Start over", or once the film has played on for two minutes.
 *
 * One object per playback. It counts the film's own steps, so a pause and time spent suspended don't count.
 */
internal class PlayerPlaceRelease(isStartOver: Boolean = false) {
    private var isChosen = isStartOver
    private var isStartOverDue = isStartOver
    private var playedMs = 0L

    /** The last place that was judged: a source that loads isn't asked. */
    private var lastMs = 0L

    /** The film was resumed where it is. False while it plays from 0:00, for whatever reason. */
    private var isResumed = false
    private var seek: ViewerSeek? = null

    /**
     * [counts]: the place it leads to is the viewer's choice. A short one from a place that nobody meant isn't: after
     * a resume that failed, 10 seconds on is as wrong as before.
     *
     * [passed]: the targets just before it in a quick row of skips, where the film can still come by.
     */
    private class ViewerSeek(val targetMs: Long, val counts: Boolean, val passed: List<Long>) {
        var playedMs = 0L
        var answersBeside = 0
        var hasLanded = false
    }

    val mayLower: Boolean get() = isChosen || playedMs >= RELEASED_AFTER_MS

    /**
     * For the place that is saved. A source that loads again can report 0:02 before [answer] has judged it, and
     * the permission from before isn't meant for that.
     */
    fun mayLowerTo(positionMs: Long): Boolean = mayLower && positionMs >= lastMs - JUMP_MS

    /**
     * Only for the viewer's own seeks, wherever they come from. Not for the app's: resuming, skipping by itself, a
     * party. It releases nothing before the film is there: a seek can fail, and the film can be loaded again meanwhile.
     */
    fun viewerSeeks(targetMs: Long) {
        val before = seek?.takeUnless { it.hasLanded }
        seek = ViewerSeek(
            targetMs,
            counts = mayLower || isResumed || abs(targetMs - lastMs) > FAR_MS,
            passed = before?.let { it.passed + it.targetMs }.orEmpty(),
        )
    }

    /** From the place now, or from where the last seek still goes. Returns where this one goes. */
    fun viewerSeeksBy(offsetMs: Long): Long {
        val fromMs = seek?.takeUnless { it.hasLanded }?.targetMs ?: lastMs
        val targetMs = (fromMs + offsetMs).coerceAtLeast(0L)
        viewerSeeks(targetMs)
        return targetMs
    }

    /** Every answer of the engine about a source that is loaded. */
    fun answer(positionMs: Long, isPlaying: Boolean) {
        val stepMs = positionMs - lastMs
        lastMs = positionMs
        if (stepMs > FAR_MS) {
            isResumed = true
            // The app went elsewhere, so a short seek from before has nothing to do with what comes now.
            if (seek?.counts == false) seek = null
        }
        val now = seek
        if (stepMs < -JUMP_MS && !isWanted(now, positionMs)) {
            // Back without the viewer, or not to where the viewer wanted: the film was loaded again and lost its place.
            isChosen = false
            isResumed = false
            playedMs = 0L
        } else if (isPlaying && stepMs in 1L..JUMP_MS) {
            playedMs += stepMs
            if (now != null) now.playedMs += stepMs
        }
        if (now != null) follow(now, positionMs)
    }

    /** Whether a jump back to [positionMs] can come from the viewer's seek. */
    private fun isWanted(now: ViewerSeek?, positionMs: Long): Boolean = when {
        now == null || positionMs < now.targetMs - BESIDE_MS -> false
        // On its way there, or beside it.
        !now.hasLanded || positionMs <= now.targetMs + BESIDE_MS -> true
        // The old place can be near the target too, and pass for the landing before the skips have begun.
        else -> now.passed.any { abs(positionMs - it) <= BESIDE_MS }
    }

    /** Several skips in a row pass each other's targets, so a seek stays known for a while after it has landed. */
    private fun follow(now: ViewerSeek, positionMs: Long) {
        val besideMs = abs(positionMs - now.targetMs)
        if (besideMs > BESIDE_MS) now.answersBeside = 0 else now.answersBeside += 1
        // A key frame can be further off; then it counts once the film stays there.
        if (besideMs <= NEAR_MS || now.answersBeside >= SETTLED_ANSWERS) {
            now.hasLanded = true
            if (now.counts) isChosen = true
        }
        if (now.playedMs >= SEEK_DONE_AFTER_MS) seek = null
    }

    /** True once: the film that the viewer started over plays now. */
    fun hasJustStartedOver(): Boolean = (isStartOverDue && playedMs > 0L).also { if (it) isStartOverDue = false }

    private companion object {
        const val RELEASED_AFTER_MS = 2 * 60_000L
        const val JUMP_MS = 5_000L
        const val SEEK_DONE_AFTER_MS = 10_000L

        /** As in [PlayerReloadPlace]. */
        const val NEAR_MS = 5_000L
        const val SETTLED_ANSWERS = 4

        /** The furthest key frame that still passes for the target. */
        const val BESIDE_MS = 30_000L

        /** Places closer than this don't hold each other back in the account either; see lowersPlace. */
        const val FAR_MS = 5 * 60_000L
    }
}

/** The title the viewer chose "Start over" for, until it plays, starts at a place or another one starts. Main thread only. */
internal object PlayerStartOver {
    private var chosen: String? = null

    fun choose(parentMetaId: String, season: Int?, episode: Int?) {
        chosen = key(parentMetaId, season, episode)
    }

    /** It plays, so the choice is used up: the next time this title starts at zero nobody may have meant that. */
    fun used() {
        chosen = null
    }

    /** Asked when a playback starts, also for the next source while none has played yet. */
    fun isFor(parentMetaId: String, season: Int?, episode: Int?, startsAtZero: Boolean): Boolean {
        if (!startsAtZero || chosen != key(parentMetaId, season, episode)) chosen = null
        return chosen != null
    }

    private fun key(parentMetaId: String, season: Int?, episode: Int?) = "$parentMetaId|$season|$episode"
}
