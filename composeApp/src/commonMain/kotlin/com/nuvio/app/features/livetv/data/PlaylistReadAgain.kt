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
}
