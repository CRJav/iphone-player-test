package com.nuvio.app.features.livetv.sports

import com.nuvio.app.features.livetv.sports.cards.ScoreCards

/**
 * Switch was pressed on a goal notification while the app is in the background (called from Swift). [at]: when the
 * notification was made. [done] is called once, when the switch is over or after 20 seconds.
 */
fun handleAwaySwitch(gameId: String, at: String, done: () -> Unit) {
    ScoreCards.switchFromNotice(gameId, at.toLongOrNull() ?: 0L, done)
}
