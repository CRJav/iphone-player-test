package com.nuvio.app.features.servicepages

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.collectMappedAsState
import com.nuvio.app.features.details.DetailTopState
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.details.MetaScreenSectionKey
import com.nuvio.app.features.details.blendTowards
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.meta_section_details_title
import nuvio.composeapp.generated.resources.service_section_extras
import nuvio.composeapp.generated.resources.settings_meta_episodes
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** How the selected section stands out, and what the row lies on. */
internal enum class StageTabLook {
    /** A white outline. */
    PILL,

    /** A white line under it. */
    LINE,

    /** The row is a bar in a lighter shade of the page, the selected one a white field in it. */
    BAR,

    /** Every one is a round button. Play is the first of them. */
    BUTTON,
}

/** The row of section tabs of a title page, see [StageTitleTabs]. */
@Immutable
internal data class StageTabSettings(
    val look: StageTabLook,
    val moreLikeThis: StringResource,
    val details: StringResource = Res.string.meta_section_details_title,
) {
    /** The name of a section in the service's words. */
    fun nameOf(section: MetaScreenSectionKey): StringResource = when (section) {
        MetaScreenSectionKey.MORE_LIKE_THIS -> moreLikeThis
        MetaScreenSectionKey.TRAILERS -> Res.string.service_section_extras
        MetaScreenSectionKey.DETAILS -> details
        else -> Res.string.settings_meta_episodes
    }
}

/**
 * Links to the sections of the title page: the last thing of [StageTitleTop], and once more, [isPinned], under the
 * page's header while that one is out of sight. Both have the same height and share [scroll]. While the title is loading
 * its place stays free, so that nothing under it moves when the tabs come; without any section there is no row.
 */
@Composable
internal fun StageTitleTabs(
    page: DetailTopState?,
    playIsPending: Boolean,
    style: ServicePageStyle,
    settings: StageTitleSettings,
    scroll: ScrollState,
    isPinned: Boolean,
    modifier: Modifier = Modifier,
) {
    val tabs = page?.tabs
    val sections = tabs?.keys.orEmpty()
    val hasPlay = settings.playIsInTabs && (page == null || page.showActions)
    if (sections.isEmpty() && !hasPlay) {
        val isLoading by MetaDetailsRepository.uiState.collectMappedAsState { it.isLoading }
        if (!isPinned && (page == null || isLoading)) Spacer(modifier.fillMaxWidth().height(TABS_HEIGHT))
        return
    }
    val look = settings.tabs.look
    val ground = when {
        look == StageTabLook.BAR -> style.titlePage.blendTowards(Color.White, 0.2f)
        isPinned -> style.titlePage
        else -> Color.Transparent
    }
    val current = tabs?.current?.value
    Row(
        modifier
            .fillMaxWidth()
            .then(
                when {
                    // Keeps touches from what scrolls below it.
                    isPinned -> Modifier.pointerInput(Unit) { }
                    tabs != null -> Modifier.onGloballyPositioned(tabs.onPlaced)
                    else -> Modifier
                },
            )
            .background(ground)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .horizontalScroll(scroll)
            .height(TABS_HEIGHT)
            .padding(horizontal = 16.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (hasPlay) {
            if (page == null && !playIsPending) {
                EmptyButton(style, Modifier.size(132.dp, 44.dp))
            } else {
                ServicePlayButton(
                    page = page,
                    isStarting = playIsPending,
                    style = remember(style, settings) { style.copy(progress = settings.playProgress) },
                    modifier = Modifier.widthIn(min = 120.dp, max = 220.dp),
                )
            }
        }
        sections.forEach { section ->
            StageTab(
                text = stringResource(settings.tabs.nameOf(section)),
                isCurrent = section == current,
                look = look,
                style = style,
                // Only there: in the page the request would move the page itself too.
                staysInView = isPinned,
                onClick = { tabs?.onClick?.invoke(section) },
            )
        }
    }
}

@Composable
private fun StageTab(
    text: String,
    isCurrent: Boolean,
    look: StageTabLook,
    style: ServicePageStyle,
    staysInView: Boolean,
    onClick: () -> Unit,
) {
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(isCurrent, staysInView) {
        if (!isCurrent || !staysInView) return@LaunchedEffect
        // Its place is known only after the first layout.
        withFrameNanos { }
        requester.bringIntoView()
    }
    val round = RoundedCornerShape(18.dp)
    val field = when (look) {
        StageTabLook.PILL -> if (isCurrent) Modifier.border(1.5.dp, style.text, round) else Modifier
        StageTabLook.LINE -> if (isCurrent) {
            Modifier.drawBehind {
                val line = 3.dp.toPx()
                drawRect(style.text, topLeft = Offset(0f, size.height - line), size = Size(size.width, line))
            }
        } else {
            Modifier
        }
        StageTabLook.BAR ->
            if (isCurrent) Modifier.background(style.text.copy(alpha = 0.85f), RoundedCornerShape(4.dp)) else Modifier
        // Yellow belongs to Play, so the selected one is only lighter.
        StageTabLook.BUTTON -> Modifier.background(style.text.copy(alpha = if (isCurrent) 0.38f else 0.14f), round)
    }
    Box(
        modifier = Modifier
            .bringIntoViewRequester(requester)
            .height(44.dp)
            .widthIn(min = 44.dp)
            .selectable(selected = isCurrent, role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            modifier = field.padding(horizontal = if (look == StageTabLook.LINE) 6.dp else 13.dp, vertical = 8.dp),
            style = serviceTextStyle(14, FontWeight.SemiBold),
            color = if (look == StageTabLook.BAR && isCurrent) style.onButton else style.text,
            maxLines = 1,
        )
    }
}

private val TABS_HEIGHT = 60.dp
