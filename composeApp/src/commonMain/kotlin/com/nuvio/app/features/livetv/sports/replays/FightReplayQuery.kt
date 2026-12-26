package com.nuvio.app.features.livetv.sports.replays

/** Which fight evening a replay is looked for. */
internal data class FightReplayQuery(
    /** "ufc", "pfl", "boxing" or "wwe". */
    val promotion: String,
    val eventName: String,
    /** The event's number, as in "UFC 335". */
    val number: Int?,
    /** Both last names. */
    val mainEvent: Pair<String, String>?,
    val startMs: Long,
)
