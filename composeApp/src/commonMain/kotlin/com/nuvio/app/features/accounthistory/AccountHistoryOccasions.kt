package com.nuvio.app.features.accounthistory

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** How often the account is asked for changes while the app stays in front. */
internal const val OCCASION_EVERY_MS = 15 * 60_000L

/**
 * The normal occasions of one phone profile: now, at every return to the app, every
 * [OCCASION_EVERY_MS] in front and after a sign-in. Runs until it is cancelled, for a change of profile. What
 * has begun then still runs to its end, so no write is cut off; it shows nothing in another profile.
 * Without a link an occasion ends before it asks for the session.
 */
internal suspend fun AccountHistorySync.keepUpToDate(
    phoneProfileId: Int,
    isInFront: Flow<Boolean>,
    isSignedIn: Flow<Boolean>,
) {
    // Together, so that the app's start is one occasion and not one for each.
    combine(isInFront, isSignedIn) { inFront, signedIn -> inFront to signedIn }
        .distinctUntilChanged()
        .collectLatest { (inFront, signedIn) ->
            if (!signedIn) {
                sessionLost()
                return@collectLatest
            }
            while (inFront) {
                occasionSoon(phoneProfileId, HistoryOccasion.NORMAL)
                delay(OCCASION_EVERY_MS)
            }
        }
}
