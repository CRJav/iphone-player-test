package com.nuvio.app.features.livetv.sports

import com.nuvio.app.features.notifications.IosNotificationAuthorization
import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotificationAction
import platform.UserNotifications.UNNotificationActionOptionForeground
import platform.UserNotifications.UNNotificationCategory
import platform.UserNotifications.UNNotificationInterruptionLevel
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNTimeIntervalNotificationTrigger
import platform.UserNotifications.UNUserNotificationCenter
import kotlin.concurrent.Volatile

private const val sportsLiveNotificationId = "sports-live-score"

// OrientationLockCoordinator.swift knows the first name and the keys "awayGame" and "awayAt".
private const val awaySwitchAction = "away-switch"
private const val awayOpenAction = "away-open"
private const val awaySwitchCategory = "nuvio.away.switch"
private const val awayOpenCategory = "nuvio.away.open"

private data class SportsLiveNotice(
    val title: String,
    val text: String,
    val openUrl: String?,
)

internal actual object SportsLivePlatform {
    private val center = UNUserNotificationCenter.currentNotificationCenter()

    @Volatile private var currentNotice: SportsLiveNotice? = null

    actual val supported: Boolean = true

    actual fun show(title: String, text: String, openUrl: String?): Boolean {
        if (!IosNotificationAuthorization.isAuthorized()) return false

        val notice = SportsLiveNotice(title, text, openUrl)
        if (currentNotice == notice) return true
        currentNotice = notice

        val content = UNMutableNotificationContent().apply {
            setTitle(notice.title)
            setBody(notice.text)
            setUserInfo(notice.openUrl?.let { mapOf("deeplink" to it) } ?: emptyMap<Any?, Any>())
            // This notification is the changing live-score row; goal alerts use their own requests.
            setInterruptionLevel(UNNotificationInterruptionLevel.UNNotificationInterruptionLevelPassive)
        }
        val trigger = UNTimeIntervalNotificationTrigger.triggerWithTimeInterval(
            timeInterval = 1.0,
            repeats = false,
        )
        val request = UNNotificationRequest.requestWithIdentifier(
            identifier = sportsLiveNotificationId,
            content = content,
            trigger = trigger,
        )

        center.removePendingNotificationRequestsWithIdentifiers(listOf(sportsLiveNotificationId))
        center.removeDeliveredNotificationsWithIdentifiers(listOf(sportsLiveNotificationId))
        center.addNotificationRequest(request) { error ->
            if (error != null && currentNotice == notice) currentNotice = null
        }
        return true
    }

    actual fun stop() {
        currentNotice = null
        center.removePendingNotificationRequestsWithIdentifiers(listOf(sportsLiveNotificationId))
        center.removeDeliveredNotificationsWithIdentifiers(listOf(sportsLiveNotificationId))
    }

    actual fun post(notice: AwayNotice) {
        notice.switchLabel?.let(::setAwayCategories)
        val content = UNMutableNotificationContent().apply {
            setTitle(notice.title)
            setBody(notice.text)
            setUserInfo(mapOf("deeplink" to notice.openUrl, "awayGame" to notice.gameId, "awayAt" to notice.atMs.toString()))
            if (notice.switchLabel != null) setCategoryIdentifier(if (notice.inWindow) awaySwitchCategory else awayOpenCategory)
        }
        remove(notice.id)
        center.addNotificationRequest(
            UNNotificationRequest.requestWithIdentifier(identifier = awayIdentifier(notice.id), content = content, trigger = null),
        ) { _ -> }
    }

    actual fun remove(id: String) {
        val identifiers = listOf(awayIdentifier(id))
        center.removePendingNotificationRequestsWithIdentifiers(identifiers)
        center.removeDeliveredNotificationsWithIdentifiers(identifiers)
    }

    private fun awayIdentifier(id: String): String = "nuvio.$id"

    /** Whether a button opens the app is fixed when it is shown, so there are two kinds. The app has no other categories. */
    private fun setAwayCategories(label: String) {
        val switch = UNNotificationAction.actionWithIdentifier(identifier = awaySwitchAction, title = label, options = 0uL)
        val open = UNNotificationAction.actionWithIdentifier(
            identifier = awayOpenAction,
            title = label,
            options = UNNotificationActionOptionForeground,
        )
        center.setNotificationCategories(
            setOf(
                UNNotificationCategory.categoryWithIdentifier(
                    identifier = awaySwitchCategory,
                    actions = listOf(switch),
                    intentIdentifiers = emptyList<String>(),
                    options = 0uL,
                ),
                UNNotificationCategory.categoryWithIdentifier(
                    identifier = awayOpenCategory,
                    actions = listOf(open),
                    intentIdentifiers = emptyList<String>(),
                    options = 0uL,
                ),
            ),
        )
    }

    actual fun openNotificationSettings() {
        val url = NSURL.URLWithString(UIApplicationOpenSettingsURLString) ?: return
        UIApplication.sharedApplication.openURL(
            url = url,
            options = emptyMap<Any?, Any>(),
            completionHandler = { _ -> },
        )
    }
}
