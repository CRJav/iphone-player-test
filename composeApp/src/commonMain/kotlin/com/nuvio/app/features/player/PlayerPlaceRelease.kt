package com.nuvio.app.features.player

/**
 * Whether the place of the playback on screen may lower the one the Nuvio account has. After a resume that failed,
 * or in a source that can't seek, the film plays on from 0:00 and nobody meant that. So only when the viewer sought
 * or chose "Start over", or once the film has played on for two minutes.
 *
 * One object per playback. It counts the film's own steps, so a pause and time spent suspended don't count.
 */
internal class PlayerPlaceRelease(isStartOver: Boolean = false) {
    private var isChosen = isStartOver
    private var playedMs = 0L
    private var lastMs: Long? = null

    /** Played since a viewer's seek whose jump hasn't come yet; null: none is expected. */
    private var sinceSeekMs: Long? = null

    val mayLower: Boolean get() = isChosen || playedMs >= RELEASED_AFTER_MS

    /** Only for the viewer's own seeks, wherever they come from. Not for the app's: resuming, skipping by itself, a party. */
    fun viewerSeeks() {
        isChosen = true
        sinceSeekMs = 0L
    }

    /** Every answer of the engine about a source that is loaded. */
    fun answer(positionMs: Long, isPlaying: Boolean) {
        val stepMs = positionMs - (lastMs ?: positionMs)
        lastMs = positionMs
        val seekMs = sinceSeekMs
        when {
            stepMs < -JUMP_MS && seekMs == null -> {
                // Back without the viewer: the film was loaded again and its place was lost.
                isChosen = false
                playedMs = 0L
            }
            stepMs < -JUMP_MS || stepMs > JUMP_MS -> sinceSeekMs = null
            isPlaying && stepMs > 0L -> {
                playedMs += stepMs
                // A short seek is no jump, so what comes later isn't its doing.
                sinceSeekMs = seekMs?.plus(stepMs)?.takeIf { it < SEEK_DONE_AFTER_MS }
            }
        }
    }

    private companion object {
        const val RELEASED_AFTER_MS = 2 * 60_000L
        const val JUMP_MS = 5_000L
        const val SEEK_DONE_AFTER_MS = 10_000L
    }
}

/** The title the viewer chose "Start over" for, until another one starts or this one starts at a place. Main thread only. */
internal object PlayerStartOver {
    private var chosen: String? = null

    fun choose(parentMetaId: String, season: Int?, episode: Int?) {
        chosen = key(parentMetaId, season, episode)
    }

    /** Asked when a playback starts, also for the next source of the same title. */
    fun isFor(parentMetaId: String, season: Int?, episode: Int?, startsAtZero: Boolean): Boolean {
        if (!startsAtZero || chosen != key(parentMetaId, season, episode)) chosen = null
        return chosen != null
    }

    private fun key(parentMetaId: String, season: Int?, episode: Int?) = "$parentMetaId|$season|$episode"
}
