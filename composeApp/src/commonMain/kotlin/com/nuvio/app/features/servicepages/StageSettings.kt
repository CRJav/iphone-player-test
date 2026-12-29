package com.nuvio.app.features.servicepages

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.service_more_info
import nuvio.composeapp.generated.resources.service_section_about
import nuvio.composeapp.generated.resources.service_section_also_like
import nuvio.composeapp.generated.resources.service_section_related
import org.jetbrains.compose.resources.StringResource

/** Which card of a row is the selected one. */
internal enum class StageSelection {
    /** The one at the left edge. The row slides under that place and always stops at a card. */
    LEFT_EDGE,

    /** From the first card to the last while the row moves from its beginning to its end. */
    WALKS,
}

/** How the top picture gives way to the next one. */
internal enum class StageTopMovement { CROSSFADE, SLIDE }

/** What stands under the logo of a title page, in the service's order. */
internal enum class StageTitlePart {
    NEWS, INFO, TEXT,

    /** The next episode of a show, whose picture takes the place of the title's, see [StageTitleEpisode]. */
    EPISODE,
    BUTTONS,
}

/** How a title page comes in. All of them fade out in the style's `openMillis`. */
@Immutable
internal sealed interface StageOpening {
    /** The text follows this long after the picture is there; 0: it comes with the picture. */
    val textAfterMillis: Long

    /** All of the title page fades in over the page. */
    data class Fades(val millis: Int, override val textAfterMillis: Long) : StageOpening

    /** First the ground covers the page, then the title fades in on it. */
    data class ThroughBlack(
        val groundMillis: Int,
        val titleMillis: Int,
        override val textAfterMillis: Long = 0L,
    ) : StageOpening

    /** The picture grows from the size it has on the page. */
    data class PictureGrows(val growMillis: Int, override val textAfterMillis: Long) : StageOpening
}

/** The second button of the large pictures, which opens the title. */
internal enum class StageMoreInfo { NONE, WITH_TEXT, ROUND }

/** The large pictures of a page, see [StageTop]. */
@Immutable
internal data class StageTopSettings(
    val movement: StageTopMovement = StageTopMovement.CROSSFADE,
    /** The next titles stand at the lower right as small posters; else there are dots. */
    val showsNextPosters: Boolean = false,
    val showsText: Boolean = true,
    val moreInfo: StageMoreInfo = StageMoreInfo.WITH_TEXT,
    val moreInfoText: StringResource = Res.string.service_more_info,
    /** The last button saves the title, see [ServiceSaving]. */
    val savesTitles: Boolean = false,
)

/** A title page over the service's page, see [StageTitleLayer] and [StageTitleTop]. */
@Immutable
internal data class StageTitleSettings(
    val opening: StageOpening,
    val parts: List<StageTitlePart>,
    /** The buttons stand under each other in full width; else Play and round ones in one row. */
    val stacksButtons: Boolean = false,
    /** Of the stacked buttons Play is the lowest instead of the first. */
    val playIsLowest: Boolean = false,
    /** How far Play has come: a color that shows on the button. */
    val playProgress: Color,
    /** The title page has a dark shade of the picture's color instead of the style's own. */
    val takesColorFromArt: Boolean = false,
    /** The links to the page's sections, under everything else. */
    val tabs: StageTabSettings,
) {
    /** Play is the first button of the row of tabs instead of standing with the others. */
    val playIsInTabs: Boolean get() = tabs.look == StageTabLook.BUTTON
    val showsNextEpisode: Boolean get() = StageTitlePart.EPISODE in parts
}

/**
 * All that tells the services with an "upper half" apart: HBO Max, Paramount+, Peacock and Prime Video. Their page is
 * [StagePage], their title page [StageTitleLayer] with [StageTitleTop].
 */
@Immutable
internal data class StagePageSettings(
    val style: ServicePageStyle,

    val cardWidth: Dp,
    val cardHeight: Dp,
    /** In dp */
    val gap: Int,
    /** Cards show the wide picture with the name on it instead of the poster. */
    val hasWideCards: Boolean = false,
    /** Cards say their place in the Top 10 or that they are new. */
    val labelsCards: Boolean = false,

    val selection: StageSelection,
    /** A thin frame stays at the left edge. */
    val hasFrame: Boolean = false,
    /** The size of the selected card, 1 is no change. */
    val grownCard: Float = 1f,
    /** The rows that aren't at rest under the upper half are darker. */
    val dimsOtherRows: Boolean = false,

    val top: StageTopSettings = StageTopSettings(),
    /** The top changes by itself until the first touch. */
    val changesByItself: Boolean = false,
    /** With one there is no menu, only the service's name. */
    val tabs: List<ServicePageTab> = listOf(ServicePageTab.HOME),

    val title: StageTitleSettings,
) {
    /** All rows of a page are equally high. There is room under the cards for the selected one to grow. */
    val rowHeight: Dp get() = STAGE_ROW_TITLE_HEIGHT + cardHeight + 14.dp
}

internal val STAGE_ROW_TITLE_HEIGHT = 44.dp

/** Null for a service with another arrangement. */
internal val StreamingService.stageSettings: StagePageSettings?
    get() = when (this) {
        StreamingService.HBO_MAX -> HboMaxSettings
        StreamingService.PARAMOUNT_PLUS -> ParamountPlusSettings
        StreamingService.PEACOCK -> PeacockSettings
        StreamingService.PRIME_VIDEO -> PrimeVideoSettings
        else -> null
    }

private val HboMaxSettings = StagePageSettings(
    style = HboMaxStyle,
    cardWidth = 118.dp,
    cardHeight = 177.dp,
    gap = 10,
    selection = StageSelection.LEFT_EDGE,
    hasFrame = true,
    title = StageTitleSettings(
        opening = StageOpening.ThroughBlack(groundMillis = 350, titleMillis = 350),
        parts = listOf(StageTitlePart.INFO, StageTitlePart.TEXT, StageTitlePart.BUTTONS),
        playProgress = Color(0xFF8A8690),
        tabs = StageTabSettings(StageTabLook.PILL, moreLikeThis = Res.string.service_section_also_like),
    ),
)

private val ParamountPlusSettings = StagePageSettings(
    style = ParamountPlusStyle,
    cardWidth = 122.dp,
    cardHeight = 183.dp,
    gap = 10,
    selection = StageSelection.LEFT_EDGE,
    grownCard = 1.08f,
    top = StageTopSettings(showsNextPosters = true, showsText = false, moreInfo = StageMoreInfo.NONE),
    title = StageTitleSettings(
        opening = StageOpening.ThroughBlack(groundMillis = 250, titleMillis = 350),
        parts = listOf(StageTitlePart.NEWS, StageTitlePart.BUTTONS, StageTitlePart.INFO, StageTitlePart.TEXT),
        playProgress = ParamountPlusStyle.progress,
        tabs = StageTabSettings(
            look = StageTabLook.PILL,
            moreLikeThis = Res.string.service_section_also_like,
            details = Res.string.service_section_about,
        ),
    ),
)

private val PeacockSettings = StagePageSettings(
    style = PeacockStyle,
    cardWidth = 118.dp,
    cardHeight = 170.dp,
    gap = 12,
    selection = StageSelection.WALKS,
    grownCard = 1.1f,
    top = StageTopSettings(movement = StageTopMovement.SLIDE, showsNextPosters = true, showsText = false),
    changesByItself = true,
    title = StageTitleSettings(
        opening = StageOpening.ThroughBlack(groundMillis = 300, titleMillis = 700),
        parts = listOf(StageTitlePart.INFO, StageTitlePart.TEXT, StageTitlePart.BUTTONS),
        // Yellow wouldn't show on the yellow button.
        playProgress = Color(0xFF8A5A00),
        tabs = StageTabSettings(StageTabLook.BUTTON, moreLikeThis = Res.string.service_section_also_like),
    ),
)

private val PrimeVideoSettings = StagePageSettings(
    style = PrimeVideoStyle,
    cardWidth = 172.dp,
    cardHeight = 97.dp,
    gap = 12,
    hasWideCards = true,
    labelsCards = true,
    selection = StageSelection.WALKS,
    grownCard = 1.1f,
    dimsOtherRows = true,
    tabs = listOf(ServicePageTab.HOME, ServicePageTab.MOVIES, ServicePageTab.SHOWS),
    title = StageTitleSettings(
        opening = StageOpening.PictureGrows(growMillis = 500, textAfterMillis = 900L),
        parts = listOf(StageTitlePart.NEWS, StageTitlePart.BUTTONS, StageTitlePart.INFO, StageTitlePart.TEXT),
        stacksButtons = true,
        playProgress = Color(0xFF2E9E60),
        tabs = StageTabSettings(StageTabLook.LINE, moreLikeThis = Res.string.service_section_related),
    ),
)
