package com.nuvio.app.features.livetv

/**
 * Functions the base app added in its release build 244, each with its own switch: false hides it.
 */
internal object NewInRelease244 {
    /** Manage: press and hold groups or channels to tick several, then drag them to a new place together. */
    const val MOVE_SEVERAL_AT_ONCE = true

    /** Pick Your Teams: also lists the leagues without teams (Boxing, MotoGP, darts...), to follow whole. */
    const val PICK_LEAGUES_WITHOUT_TEAMS = true

    /** Edit League List: Follow / Unfollow in the menu that opens when a league is pressed and held. */
    const val FOLLOW_IN_LEAGUE_LIST = true
}
