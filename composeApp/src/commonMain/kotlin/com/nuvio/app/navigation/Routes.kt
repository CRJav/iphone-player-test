package com.nuvio.app.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable
sealed interface AppRoute : NavKey {
    val title: String?
        get() = null

    val subtitle: String?
        get() = null

    /** Full-screen destinations such as the video player keep native navigation chrome hidden. */
    val hidesNavigationBar: Boolean
        get() = false

    /** Stable enough to apply Navigation 3 launchSingleTop semantics in SwiftUI. */
    val navigationIdentity: String
        get() = toString()

    /** Lets an explicitly cross-tab route select its native SwiftUI stack. */
    val preferredTabName: String?
        get() = null
}

@Serializable
sealed interface SettingsDestinationRoute : AppRoute {
    override val preferredTabName: String
        get() = "Settings"
}

@Serializable
data object TabsRoute : AppRoute

@Serializable
data class DetailRoute(
    val type: String,
    val id: String,
    override val title: String? = null,
    val chooseDownloadEpisode: Boolean = false,
    val episodeFocus: DetailEpisodeFocus? = null,
) : AppRoute

@Serializable
data class DetailEpisodeFocus(
    val videoId: String,
    val seasonNumber: Int?,
    val episodeNumber: Int?,
)

@Serializable
data class PersonDetailRoute(
    val personId: Int,
    val personName: String,
    val personPhoto: String? = null,
    val castAvatarTransitionKey: String? = null,
    val preferCrew: Boolean = false,
) : AppRoute {
    override val title: String
        get() = personName
}

@Serializable
data class EntityBrowseRoute(
    val entityKind: String,
    val entityId: Int,
    val entityName: String,
    val sourceType: String = "tv",
) : AppRoute {
    override val title: String
        get() = entityName
}

/** A settings leaf promoted from the former in-screen page state machine. */
@Serializable
data class SettingsPageRoute(
    val pageName: String,
    override val title: String,
    val settingTitle: String? = null,
) : SettingsDestinationRoute

@Serializable
data class HomescreenSettingsRoute(override val title: String = "") : SettingsDestinationRoute

@Serializable
data class CatalogsSettingsRoute(override val title: String = "") : SettingsDestinationRoute

@Serializable
data class MetaScreenSettingsRoute(override val title: String = "") : SettingsDestinationRoute

@Serializable
data class ContinueWatchingSettingsRoute(override val title: String = "") : SettingsDestinationRoute

@Serializable
data class PartyRoute(
    val code: String = "",
    override val title: String = "",
) : SettingsDestinationRoute

@Serializable
data class DownloadsRoute(override val title: String = "") : AppRoute {
    override val preferredTabName: String
        get() = "Library"
}

/** Settings › Downloads on its own, from the ⚙ on the Downloads page. */
@Serializable
data class DownloadsSettingsRoute(override val title: String = "") : AppRoute {
    override val preferredTabName: String
        get() = "Library"
}

@Serializable
data class CalendarRoute(override val title: String = "") : AppRoute {
    override val preferredTabName: String
        get() = "Library"
}

@Serializable
data class DownloadShowRoute(
    val showId: String,
    override val title: String,
) : AppRoute

@Serializable
data class AddonsSettingsRoute(override val title: String = "") : SettingsDestinationRoute

@Serializable
data class PluginsSettingsRoute(override val title: String = "") : SettingsDestinationRoute

@Serializable
data class AccountSettingsRoute(override val title: String = "") : SettingsDestinationRoute

@Serializable
data class SupportersContributorsSettingsRoute(override val title: String = "") : SettingsDestinationRoute

@Serializable
data class LicensesAttributionsSettingsRoute(override val title: String = "") : SettingsDestinationRoute

@Serializable
data class CollectionsRoute(override val title: String = "") : SettingsDestinationRoute

@Serializable
data class CollectionEditorRoute(
    val collectionId: String? = null,
    override val title: String = "",
) : AppRoute

@Serializable
data class CollectionEditorPageRoute(
    val collectionId: String? = null,
    val pageName: String,
    override val title: String,
) : AppRoute

@Serializable
data class FolderDetailRoute(
    val collectionId: String,
    val folderId: String,
    override val title: String = "",
    /**
     * The name of the streaming service whose own page opens instead of the folder's. Decided at the tap, so that a
     * setting changed later doesn't exchange the page under the viewer.
     */
    val servicePage: String? = null,
) : AppRoute {
    override val hidesNavigationBar: Boolean
        get() = servicePage != null
}

/** The app's search with a name to look for. No preferred tab: Back returns to the page it was opened from. */
@Serializable
data class SearchRoute(val query: String, override val title: String = "") : AppRoute {
    /** Search draws its own header, here with Back. */
    override val hidesNavigationBar: Boolean
        get() = true
}

@Serializable
data class StreamRoute(
    val launchId: Long,
    override val title: String = "",
) : AppRoute

@Serializable
data class CatalogRoute(
    val launchId: Long,
    override val title: String = "",
    override val subtitle: String? = null,
) : AppRoute

@Serializable
data class LiveTvGuideRoute(override val title: String = "") : AppRoute {
    override val preferredTabName: String
        get() = "LiveTv"
}

@Serializable
data class LiveTvOnDemandRoute(override val title: String = "") : AppRoute {
    override val preferredTabName: String
        get() = "LiveTv"
}

@Serializable
data class LiveTvRecordingsRoute(override val title: String = "") : AppRoute {
    override val preferredTabName: String
        get() = "LiveTv"
}

/** Recordings settings on their own, from the gear on Recordings. */
@Serializable
data class LiveTvRecordingSettingsRoute(override val title: String = "") : AppRoute {
    override val preferredTabName: String
        get() = "LiveTv"
}

@Serializable
data class LiveTvCalendarRoute(override val title: String = "") : AppRoute {
    override val preferredTabName: String
        get() = "LiveTv"
}

@Serializable
data class LiveTvManageRoute(override val title: String = "") : AppRoute {
    override val preferredTabName: String
        get() = "LiveTv"
}

@Serializable
data class LiveTvMultiviewRoute(override val title: String = "Multiview", val sportsMode: Boolean = false) : AppRoute {
    override val preferredTabName: String
        get() = "LiveTv"
    override val hidesNavigationBar: Boolean
        get() = true
}

@Serializable
data class LiveTvSportsRoute(override val title: String = "") : AppRoute {
    override val preferredTabName: String
        get() = "LiveTv"
}

@Serializable
data class LiveTvSportsGameRoute(
    val eventId: String,
    override val title: String = "",
    val destinationTabName: String? = null,
) : AppRoute {
    override val preferredTabName: String
        get() = destinationTabName ?: "LiveTv"

    /** The page draws its own header with Back: the native bar would show the title twice. */
    override val hidesNavigationBar: Boolean
        get() = true
}

@Serializable
data class LiveTvSportsLeagueRoute(
    val leagueId: String,
    override val title: String = "",
    val destinationTabName: String? = null,
    /** Opens in the tab it was opened from (Sports settings), so Back returns there. */
    val inCurrentTab: Boolean = false,
) : AppRoute {
    override val preferredTabName: String?
        get() = if (inCurrentTab) null else destinationTabName ?: "LiveTv"
}

/**
 * A sport's page, from its card on the Sports start page ([sportId]: a SportCards id). No preferred
 * tab: on the native iOS tabs it opens in the tab it was opened from, so Back returns there.
 */
@Serializable
data class LiveTvSportsSportRoute(val sportId: String, override val title: String = "") : AppRoute {
    /** As the game's page: its own header with Back. */
    override val hidesNavigationBar: Boolean
        get() = true
}

/** Big plays: clips one after the other, over whatever tab it was opened from. */
@Serializable
data class BigPlaysRoute(override val title: String = "") : AppRoute {
    override val hidesNavigationBar: Boolean
        get() = true
}

/** The fight cards ([promotion]: a FightPromotion key; null: the first). No preferred tab, as a sport's page. */
@Serializable
data class LiveTvFightsRoute(override val title: String = "", val promotion: String? = null) : AppRoute {
    /** As the game's page: its own header with Back. */
    override val hidesNavigationBar: Boolean
        get() = true
}

/** The connected fantasy team's week. No preferred tab, as a sport's page. */
@Serializable
data class LiveTvFantasyRoute(override val title: String = "") : AppRoute {
    /** As the game's page: its own header with Back. */
    override val hidesNavigationBar: Boolean
        get() = true
}

/** The one Sports settings screen, from the Sports page or Settings > Live TV (stays in that tab, as above). */
@Serializable
data class LiveTvSportsSettingsRoute(
    override val title: String = "",
    /** Opens at the score card choices: one sport's (a SportCards id) or, when empty, all. Null: the settings. */
    val cardChoices: String? = null,
) : AppRoute {
    /** It draws its own back arrow and has a page inside it: the native bar's Back would leave both at once. */
    override val hidesNavigationBar: Boolean
        get() = true
}

@Serializable
data class LiveTvOnDemandSeeAllRoute(
    val kind: String,
    val categoryUid: String? = null,
    override val title: String = "",
) : AppRoute {
    override val preferredTabName: String
        get() = "LiveTv"
}

@Serializable
data class PlayerRoute(
    val launchId: Long,
    override val title: String = "",
) : AppRoute {
    override val hidesNavigationBar: Boolean
        get() = true
}
