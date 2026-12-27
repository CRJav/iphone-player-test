package com.nuvio.app.features.player

import com.nuvio.app.features.livetv.sports.cards.ScoreCards
import com.nuvio.app.features.livetv.sports.clips.BigPlaysWindow
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationState
import platform.UIKit.UIBackgroundTaskInvalid

/** Swift's side of [PlayerWindow]: read when asked. */
interface IosLowPowerSource {
    fun isLowPower(): Boolean
    fun isInCall(): Boolean
}

/** Called once by Swift at app start; the functions below tell what changes afterwards. Main thread only. */
fun installIosPlayerWindow(lowPower: IosLowPowerSource) {
    PlayerWindow.platform = IosPlayerWindow(lowPower)
}

/** [closedBy]: why it closes, when that is known. [interrupted]: iOS holds an audio interruption. Both for the log. */
fun setIosPlayerWindow(active: Boolean, closedBy: String?, interrupted: Boolean) =
    PlayerWindow.onWindow(active, closedBy, interrupted)

fun setIosAppBackground(background: Boolean) = PlayerWindow.onBackground(background)

fun setIosPhoneLocked(locked: Boolean) = PlayerWindow.onLocked(locked)

/**
 * The window's skip buttons: another clip of Big plays; on a live channel the next game, or the one before, while Follow
 * the action runs. False: nothing happens.
 */
fun skipInIosWindow(forward: Boolean): Boolean = BigPlaysWindow.skip(forward) || ScoreCards.skipInWindow(forward)

private class IosPlayerWindow(private val lowPowerSource: IosLowPowerSource) : PlayerWindowPlatform {
    override val lowPower: Boolean get() = lowPowerSource.isLowPower()
    override val inCall: Boolean get() = lowPowerSource.isInCall()

    override fun appState(): String {
        val app = UIApplication.sharedApplication
        val state = when (app.applicationState) {
            UIApplicationState.UIApplicationStateActive -> "in front"
            UIApplicationState.UIApplicationStateBackground -> "in the background"
            else -> "inactive"
        }
        // Without a limit (sound is playing) iOS gives a huge number.
        val left = app.backgroundTimeRemaining
        return if (left < 100_000.0) "$state, ${left.toInt()} s left" else state
    }

    override fun extraTime(name: String, onExpired: () -> Unit): () -> Unit {
        val app = UIApplication.sharedApplication
        var task = UIBackgroundTaskInvalid
        val giveBack: () -> Unit = {
            val held = task
            task = UIBackgroundTaskInvalid
            if (held != UIBackgroundTaskInvalid) app.endBackgroundTask(held)
        }
        task = app.beginBackgroundTaskWithName(name, {
            onExpired()
            giveBack()
        })
        if (task == UIBackgroundTaskInvalid) AwayLog.add("iOS gave no extra time")
        return giveBack
    }
}
