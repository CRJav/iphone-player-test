package com.nuvio.app.features.servicepages

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** What the shared parts of the pages take from a service: colors, corners, sizes and times. */
@Immutable
internal data class ServicePageStyle(
    val pageTop: Color,
    val pageMiddle: Color,
    val pageBottom: Color,
    val bar: Color,
    /** The background of the title page. */
    val titlePage: Color,
    /** A card whose picture hasn't loaded, and the placeholders. */
    val card: Color,
    val text: Color = Color.White,
    val softText: Color,
    val frame: Color = Color.White,
    val progress: Color,
    val button: Color = Color.White,
    val onButton: Color = Color.Black,
    val quietButton: Color,
    val cardRadius: Dp,
    val topCardRadius: Dp,
    val buttonRadius: Dp,
    val topCardHeight: Dp,
    val titlePictureHeight: Dp,
    /** The title page fades in and out in this time. */
    val openMillis: Int,
    /** The top card's text folds away in this time, [quietAfterMillis] after its trailer has begun to show. */
    val foldMillis: Int,
    val quietAfterMillis: Long,
)

/** With Reduce Motion every movement is a fade of this length. */
internal const val CALM_FADE_MILLIS = 150

internal val NetflixStyle = ServicePageStyle(
    pageTop = Color(0xFF3A3A3D),
    pageMiddle = Color(0xFF141414),
    pageBottom = Color.Black,
    bar = Color(0xFF353538),
    titlePage = Color(0xFF0B0B0C),
    card = Color(0xFF222222),
    softText = Color(0xFFC9C6C8),
    progress = Color(0xFFE2192A),
    quietButton = Color(0xB86B6B6E),
    cardRadius = 9.dp,
    topCardRadius = 16.dp,
    buttonRadius = 8.dp,
    topCardHeight = 430.dp,
    titlePictureHeight = 400.dp,
    openMillis = 400,
    foldMillis = 600,
    quietAfterMillis = 5_000L,
)

internal val AppleTvStyle = ServicePageStyle(
    pageTop = Color(0xFF17131C),
    pageMiddle = Color(0xFF17131C),
    pageBottom = Color(0xFF17131C),
    bar = Color(0xFF17131C),
    titlePage = Color(0xFF17131C),
    card = Color(0xFF2A2530),
    softText = Color(0xFFE6E2E8),
    progress = Color(0xFF9A949F),
    quietButton = Color(0x33FFFFFF),
    cardRadius = 12.dp,
    topCardRadius = 0.dp,
    buttonRadius = 22.dp,
    topCardHeight = 560.dp,
    titlePictureHeight = 740.dp,
    openMillis = 400,
    foldMillis = 0,
    quietAfterMillis = 0L,
)
