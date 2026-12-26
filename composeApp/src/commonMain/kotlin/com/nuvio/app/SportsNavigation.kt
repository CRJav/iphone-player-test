package com.nuvio.app

import androidx.compose.runtime.staticCompositionLocalOf
import com.nuvio.app.navigation.LiveTvSportsGameRoute
import com.nuvio.app.navigation.LiveTvSportsRoute
import com.nuvio.app.navigation.NuvioNavigator
import com.nuvio.app.navigation.TabsRoute

/** Opens the Sports settings screen from any page the app shows (Settings > Live TV uses it). */
internal val LocalOpenSportsSettings = staticCompositionLocalOf<() -> Unit> { {} }

/**
 * The tab a game's or league's page opens in: a visible native Sports tab, so Back returns to the
 * Sports page. Null: the route's own choice (Live TV).
 */
internal fun sportsDestinationTab(showSportsTab: Boolean, useNativeNavigation: Boolean): String? =
    if (useNativeNavigation && showSportsTab) "Sports" else null

/** A visible native Sports tab owns its root; other shells keep the shared route. */
internal fun NuvioNavigator.openSportsRoot(
    showSportsTab: Boolean,
    useNativeNavigation: Boolean,
    title: String,
    activateTab: (AppScreenTab) -> Unit,
) {
    if (useNativeNavigation && showSportsTab) {
        activateTab(AppScreenTab.Sports)
    } else if (!showSportsTab) {
        activateTab(AppScreenTab.LiveTv)
        navigate(LiveTvSportsRoute(title)) { launchSingleTop = true }
    } else {
        activateTab(AppScreenTab.Sports)
        navigate(TabsRoute) {
            popUpTo<TabsRoute>()
            launchSingleTop = true
        }
    }
}

internal fun NuvioNavigator.openSportsGameNotification(
    eventId: String,
    title: String,
    showSportsTab: Boolean,
    useNativeNavigation: Boolean,
    activateTab: (AppScreenTab) -> Unit,
) {
    if (useNativeNavigation && showSportsTab) {
        activateTab(AppScreenTab.Sports)
    } else if (!showSportsTab) {
        activateTab(AppScreenTab.LiveTv)
    } else {
        openSportsRoot(showSportsTab, useNativeNavigation, title, activateTab)
    }
    navigate(
        LiveTvSportsGameRoute(
            eventId = eventId,
            title = title,
            destinationTabName = sportsDestinationTab(showSportsTab, useNativeNavigation),
        ),
    ) { launchSingleTop = true }
}
