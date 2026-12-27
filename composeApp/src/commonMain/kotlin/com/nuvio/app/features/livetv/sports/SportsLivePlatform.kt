package com.nuvio.app.features.livetv.sports

/**
 * A notification while the app plays in its small window over another app. A tap opens [openUrl]. [switchLabel]: the text
 * of a button that takes the small window to the game ([inWindow]) or opens the app on it; null: no button.
 */
internal data class AwayNotice(
    val id: String,
    val title: String,
    val text: String,
    val openUrl: String,
    val gameId: String,
    val atMs: Long,
    val switchLabel: String?,
    val inWindow: Boolean,
)

/**
 * The live-score notice while a team you follow is playing: on Android a quiet notification
 * that stays at the top with the score and keeps the app checking in the background.
 */
internal expect object SportsLivePlatform {
    /** Whether this device can do it (and show Game Alerts at all). */
    val supported: Boolean

    /** Shows (or updates) the live-score notice; tapping it opens [openUrl]. False when the phone wouldn't allow it right now. */
    fun show(title: String, text: String, openUrl: String?): Boolean

    /** Takes the live-score notice down. */
    fun stop()

    /** Shows [notice] at once, in the place of an older one with the same id. */
    fun post(notice: AwayNotice)

    /** Takes the [AwayNotice] with this id down; nothing when there is none. */
    fun remove(id: String)

    /** Opens this app's notification settings in the phone's settings. */
    fun openNotificationSettings()
}
