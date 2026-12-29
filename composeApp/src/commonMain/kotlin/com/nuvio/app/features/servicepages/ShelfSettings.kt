package com.nuvio.app.features.servicepages

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.meta_section_details_title
import nuvio.composeapp.generated.resources.service_section_also_like
import nuvio.composeapp.generated.resources.service_section_suggested

/** How the cards of a row look, and how high the row is with its name. */
internal enum class ShelfCards(val rowHeight: Dp) {
    /** The first one is wide and has a frame. */
    WIDE_FIRST(SERVICE_ROW_TITLE_HEIGHT + (WIDE_ROW_CARD_HEIGHT + 8f).dp + WIDE_CARD_INFO_HEIGHT),

    /** High ones with all text on them. */
    LARGE(SERVICE_ROW_TITLE_HEIGHT + SHELF_LARGE_CARD_HEIGHT + 20.dp),

    /** Wide pictures with the name and one line under them. */
    WITH_TEXT(SERVICE_ROW_TITLE_HEIGHT + SHELF_CARD_HEIGHT + SHELF_CARD_TEXT_HEIGHT + 14.dp),
}

/**
 * All that tells the services with plain rows under a large top apart. Their page is [ShelfPage], their title page
 * [StageTitleLayer] with [StageTitleTop].
 */
@Immutable
internal data class ShelfPageSettings(
    val style: ServicePageStyle,
    /** In dp */
    val gap: Int,
    val top: StageTopSettings = StageTopSettings(),
    /** The cards of the first list row, see [largeRowOf]. All others are [ShelfCards.WITH_TEXT]. */
    val firstRow: ShelfCards,
    /** The size of a card under the finger, 1 is no change. */
    val heldCard: Float = 1f,
    /** Trailers play in the top picture and in the wide card of the first row. */
    val hasPreviews: Boolean = true,
    val title: StageTitleSettings,
)

/** Null for a service with another arrangement. */
internal val StreamingService.shelfSettings: ShelfPageSettings?
    get() = when (this) {
        StreamingService.DISNEY_PLUS -> DisneyPlusSettings
        StreamingService.HULU -> HuluSettings
        else -> null
    }

private val DisneyPlusSettings = ShelfPageSettings(
    style = DisneyPlusStyle,
    gap = 12,
    top = StageTopSettings(moreInfo = StageMoreInfo.ROUND, savesTitles = true),
    firstRow = ShelfCards.WIDE_FIRST,
    title = StageTitleSettings(
        // The text comes 800 ms after the picture has begun to show.
        opening = StageOpening.ThroughBlack(groundMillis = 300, titleMillis = 400, textAfterMillis = 400L),
        parts = listOf(StageTitlePart.INFO, StageTitlePart.TEXT, StageTitlePart.BUTTONS),
        playProgress = DisneyPlusStyle.progress,
        tabs = StageTabSettings(StageTabLook.LINE, moreLikeThis = Res.string.service_section_suggested),
    ),
)

private val HuluSettings = ShelfPageSettings(
    style = HuluStyle,
    gap = 14,
    top = StageTopSettings(moreInfoText = Res.string.meta_section_details_title),
    firstRow = ShelfCards.LARGE,
    heldCard = 1.06f,
    hasPreviews = false,
    title = StageTitleSettings(
        opening = StageOpening.Fades(millis = 500, textAfterMillis = 300L),
        parts = listOf(StageTitlePart.TEXT, StageTitlePart.INFO, StageTitlePart.EPISODE, StageTitlePart.BUTTONS),
        stacksButtons = true,
        playIsLowest = true,
        playProgress = Color(0xFF2E9E60),
        takesColorFromArt = true,
        tabs = StageTabSettings(StageTabLook.BAR, moreLikeThis = Res.string.service_section_also_like),
    ),
)
