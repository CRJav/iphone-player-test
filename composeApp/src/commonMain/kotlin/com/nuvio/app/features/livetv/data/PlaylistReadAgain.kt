package com.nuvio.app.features.livetv.data

/** When a playlist is read again for one game that has no channel (see [LiveTvRepository.readAgainForGame]). */
internal object PlaylistReadAgain {
    /** A file younger than this is new enough, and a playlist asked for early or for a game isn't asked again this soon, also when that failed. */
    const val AFTER_MS = 30L * 60L * 1000L

    enum class Answer { READ, NEW_ENOUGH, VIDEO_PLAYING, JUST_TRIED }

    /** [fileMs]: when the file was last read; [triedMs]: when it was last tried before its update time, null for never. */
    fun answer(fileMs: Long, triedMs: Long?, now: Long, videoPlaying: Boolean): Answer = when {
        now - fileMs < AFTER_MS -> Answer.NEW_ENOUGH
        videoPlaying -> Answer.VIDEO_PLAYING
        triedMs != null && now - triedMs < AFTER_MS -> Answer.JUST_TRIED
        else -> Answer.READ
    }

    /** Tries older than this decide nothing any more: the longest wait after one is an hour (see [PlaylistNameDates]). */
    private const val KEEP_TRIES_MS = 24L * 60L * 60L * 1000L

    /** The last tries (file name, time) as kept over an app restart: one line each. */
    fun writeTries(tries: Map<String, Long>, now: Long): String =
        tries.filterValues { now - it < KEEP_TRIES_MS }.entries.sortedBy { it.key }.joinToString("\n") { "${it.value} ${it.key}" }

    /** What [writeTries] wrote. Not old ones, and not ones ahead of [now] (the clock was set back): those would block for too long. */
    fun readTries(text: String, now: Long): Map<String, Long> = buildMap {
        for (line in text.lines()) {
            val at = line.substringBefore(' ').toLongOrNull() ?: continue
            val file = line.substringAfter(' ', "")
            if (file.isNotEmpty() && at <= now && now - at < KEEP_TRIES_MS) put(file, at)
        }
    }

    /**
     * Fix channel's search. First in the list the app has ([here]; null when that couldn't be done now): done when that
     * gives a real channel ([real]: not only a team's own). Then in the playlists read again ([fresh]; null when there
     * was nothing to read), so the viewer waits for a download only when it can help. [settled]: the search in what is
     * there, waiting for a running update, when neither of the two could be done.
     */
    suspend fun search(here: suspend () -> Int?, real: () -> Boolean, fresh: suspend () -> Int?, settled: suspend () -> Int): Int {
        val found = here()
        if (found != null && found > 0 && real()) return found
        return fresh() ?: found ?: settled()
    }
}
