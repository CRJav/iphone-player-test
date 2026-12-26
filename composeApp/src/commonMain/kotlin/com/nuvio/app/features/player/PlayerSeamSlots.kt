package com.nuvio.app.features.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioTokens

/**
 * What [PlayerSeam] has registered, over the video and under the panels and menus. Card and status
 * line: top right, the goal pop-up's corner, and like it they wait while the controls are visible.
 * Buttons: with the controls, left of the picture sideways and above it upright, where the controls
 * have nothing. Draws nothing when nothing is registered.
 */
@Composable
internal fun PlayerScreenRuntime.RenderPlayerSeam(modifier: Modifier = Modifier) {
    val card = PlayerSeam.card.collectAsStateWithLifecycle().value
    val status = PlayerSeam.statusLine.collectAsStateWithLifecycle().value
    val buttons = PlayerSeam.buttons.collectAsStateWithLifecycle().value
    if (card == null && status == null && buttons.isEmpty()) return
    val state = PlayerSeam.state.collectAsStateWithLifecycle().value
    if (!state.open || state.kind == PlayerKind.OTHER || playerControlsLocked || seamInPip) return
    val controls = controlsVisible || showParentalGuide

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val landscape = maxWidth > maxHeight
        if (!controls && !goalPopupShown) {
            Column(
                modifier = Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(NuvioTokens.Space.s16),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
            ) {
                if (card != null) card()
                if (status != null) SeamText(status, maxWidth = 420.dp)
            }
        } else if (controlsVisible && (buttons.isNotEmpty() || status != null)) {
            Column(
                modifier = Modifier.align(if (landscape) Alignment.CenterStart else Alignment.TopStart)
                    .safeDrawingPadding()
                    .padding(start = NuvioTokens.Space.s16, end = NuvioTokens.Space.s16, top = if (landscape) 0.dp else 132.dp),
                verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
            ) {
                // Sideways the controls' play button is next to it.
                if (status != null) SeamText(status, maxWidth = if (landscape) 300.dp else 420.dp)
                val pills: @Composable () -> Unit = {
                    buttons.take(3).forEach { button ->
                        SeamButton(button.label) {
                            controlsActivityTick += 1
                            button.onClick()
                        }
                    }
                }
                if (landscape) pills()
                else FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
                    verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
                ) { pills() }
            }
        }
    }
}

@Composable
private fun SeamText(text: String, maxWidth: Dp) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = Color.White,
        // Centred: a text that wraps leaves the same room on both sides of its box.
        textAlign = TextAlign.Center,
        maxLines = 2, // was 1: the longer languages were cut off
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.widthIn(max = maxWidth)
            .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
            .padding(horizontal = NuvioTokens.Space.s12, vertical = NuvioTokens.Space.s8),
    )
}

/** The look of the live player's own actions (Channels, Multiview). */
@Composable
private fun SeamButton(label: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(NuvioTokens.Radius.full)
    Text(
        label,
        style = MaterialTheme.typography.labelLarge,
        color = Color.White,
        textAlign = TextAlign.Center,
        // No line limit (was 2): long languages with large text would be cut off.
        modifier = Modifier.widthIn(max = 200.dp).clip(shape)
            .background(Color.Black.copy(alpha = 0.55f))
            .border(1.dp, Color.White.copy(alpha = 0.2f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = NuvioTokens.Space.s14, vertical = NuvioTokens.Space.s10),
    )
}
