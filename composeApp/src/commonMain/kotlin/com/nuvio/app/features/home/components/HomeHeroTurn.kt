package com.nuvio.app.features.home.components

internal enum class HomeHeroTrailer {
    /** There is none, it is over, or it may not play now. */
    None,

    /** Looked up or loading; the still picture shows. */
    Coming,
    Playing,
}

/**
 * How long the top of Home stays on one film. Without a trailer [HERO_AUTO_SCROLL_INTERVAL_MS], as always. While a trailer
 * is looked up it stays longer, but no more than [HERO_TRAILER_WAIT_LIMIT_MS] in all; when nothing is found after the usual
 * time it moves on at once. It also waits for a trailer that plays; then the picture is seen again for a moment.
 */
internal class HomeHeroTurn(private val films: Int) {
    private var stillSinceMs = 0L
    private var trailer = HomeHeroTrailer.None
    private var trailerSinceMs = 0L
    private var played = false

    /** Asked again and again; [nowMs] counts from the start of the turn. */
    fun isOver(nowMs: Long, trailer: HomeHeroTrailer, swiping: Boolean): Boolean {
        if (trailer != this.trailer) {
            if (trailer == HomeHeroTrailer.Playing) played = true
            if (trailer == HomeHeroTrailer.None && swiping) {
                // The user's finger ended it: the film gets its full time again, so nothing moves under that finger.
                stillSinceMs = nowMs
                played = false
            }
            this.trailer = trailer
            trailerSinceMs = nowMs
        }
        if (films <= 1) return false
        return when (trailer) {
            HomeHeroTrailer.Playing -> false
            HomeHeroTrailer.Coming -> nowMs - stillSinceMs >= HERO_TRAILER_WAIT_LIMIT_MS
            HomeHeroTrailer.None -> nowMs - stillSinceMs >= HERO_AUTO_SCROLL_INTERVAL_MS &&
                (!played || nowMs - trailerSinceMs >= HERO_AFTER_TRAILER_MS)
        }
    }
}

/** From when the film came to rest to the trailer's first picture: as long as all attempts to find one may take. */
internal const val HERO_TRAILER_WAIT_LIMIT_MS = 15_000L // was 10_000, from the start of the lookup
internal const val HERO_AFTER_TRAILER_MS = 2_000L
