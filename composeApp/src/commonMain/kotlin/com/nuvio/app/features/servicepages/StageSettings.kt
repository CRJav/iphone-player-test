package com.nuvio.app.features.servicepages

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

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
internal enum class StageTitlePart { NEWS, INFO, TEXT, BUTTONS }

/** How a title page comes in. All of them fade out in the style's `openMillis`. */
@Immutable
internal sealed interface StageOpening {
    /** First the ground covers the page, then the title fades in on it. */
    data class ThroughBlack(val groundMillis: Int, val titleMillis: Int) : StageOpening

    /** The picture grows from the size it has on the page; the text follows [textAfterMillis] later. */
    data class PictureGrows(val growMillis: Int, val textAfterMillis: Long) : StageOpening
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

    val topMovement: StageTopMovement = StageTopMovement.CROSSFADE,
    /** The next titles stand at the lower right as small posters; else there are dots. */
    val showsNextPosters: Boolean = false,
    /** The top changes by itself until the first touch. */
    val changesByItself: Boolean = false,
    val showsTopText: Boolean = true,
    val hasMoreInfo: Boolean = true,
    /** The color of the line of news, which holds only what the app knows; null: the service has none. */
    val newsColor: Color? = null,
    /** With one there is no menu, only the service's name. */
    val tabs: List<ServicePageTab> = listOf(ServicePageTab.HOME),

    val opening: StageOpening,
    val titleParts: List<StageTitlePart>,
    /** The title page's buttons stand under each other in full width; else Play and round ones in one row. */
    val stacksTitleButtons: Boolean = false,
    /** How far Play has come: a color that shows on the button. */
    val playProgress: Color = style.progress,
) {
    /** All rows of a page are equally high. There is room under the cards for the selected one to grow. */
    val rowHeight: Dp get() = STAGE_ROW_TITLE_HEIGHT + cardHeight + 14.dp
}

internal val STAGE_ROW_TITLE_HEIGHT = 44.dp

/** Null for a service with another arrangement, or without a page yet. */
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
    opening = StageOpening.ThroughBlack(groundMillis = 350, titleMillis = 350),
    titleParts = listOf(StageTitlePart.INFO, StageTitlePart.TEXT, StageTitlePart.BUTTONS),
    playProgress = Color(0xFF8A8690),
)

private val ParamountPlusSettings = StagePageSettings(
    style = ParamountPlusStyle,
    cardWidth = 122.dp,
    cardHeight = 183.dp,
    gap = 10,
    selection = StageSelection.LEFT_EDGE,
    grownCard = 1.08f,
    showsNextPosters = true,
    showsTopText = false,
    hasMoreInfo = false,
    newsColor = Color(0xFF4FD07A),
    opening = StageOpening.ThroughBlack(groundMillis = 250, titleMillis = 350),
    titleParts = listOf(StageTitlePart.NEWS, StageTitlePart.BUTTONS, StageTitlePart.INFO, StageTitlePart.TEXT),
)

private val PeacockSettings = StagePageSettings(
    style = PeacockStyle,
    cardWidth = 118.dp,
    cardHeight = 170.dp,
    gap = 12,
    selection = StageSelection.WALKS,
    grownCard = 1.1f,
    topMovement = StageTopMovement.SLIDE,
    showsNextPosters = true,
    changesByItself = true,
    showsTopText = false,
    opening = StageOpening.ThroughBlack(groundMillis = 300, titleMillis = 700),
    titleParts = listOf(StageTitlePart.INFO, StageTitlePart.TEXT, StageTitlePart.BUTTONS),
    // Yellow wouldn't show on the yellow button.
    playProgress = Color(0xFF8A5A00),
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
    newsColor = Color(0xFF6FDC9B),
    tabs = listOf(ServicePageTab.HOME, ServicePageTab.MOVIES, ServicePageTab.SHOWS),
    opening = StageOpening.PictureGrows(growMillis = 500, textAfterMillis = 900L),
    titleParts = listOf(StageTitlePart.NEWS, StageTitlePart.BUTTONS, StageTitlePart.INFO, StageTitlePart.TEXT),
    stacksTitleButtons = true,
    playProgress = Color(0xFF2E9E60),
)
