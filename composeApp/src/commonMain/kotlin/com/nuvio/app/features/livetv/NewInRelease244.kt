package com.nuvio.app.features.livetv

/**
 * Functions the base app added in its release build 244 that this app doesn't show yet.
 * Each one is complete: true brings it back.
 */
internal object NewInRelease244 {
    /** Manage: press and hold groups or channels to tick several, then drag them to a new place together. */
    const val MOVE_SEVERAL_AT_ONCE = false

    /** Pick Your Teams: also lists the leagues without teams (Boxing, MotoGP, darts...), to follow whole. */
    const val PICK_LEAGUES_WITHOUT_TEAMS = false

    /** Edit League List: Follow / Unfollow in the menu that opens when a league is pressed and held. */
    const val FOLLOW_IN_LEAGUE_LIST = false
}
