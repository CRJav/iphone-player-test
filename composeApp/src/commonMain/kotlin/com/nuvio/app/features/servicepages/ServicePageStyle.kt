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
    /** The line of news, which holds only what the app knows; null: the service has none. */
    val news: Color? = null,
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

internal val HboMaxStyle = ServicePageStyle(
    pageTop = Color.Black,
    pageMiddle = Color.Black,
    pageBottom = Color.Black,
    bar = Color.Black,
    titlePage = Color.Black,
    card = Color(0xFF1C1B1F),
    softText = Color(0xFFD0CCD0),
    progress = Color(0xFFE8E4EE),
    button = Color(0xFFF4F3F6),
    onButton = Color(0xFF111111),
    quietButton = Color(0x26FFFFFF),
    cardRadius = 0.dp,
    topCardRadius = 0.dp,
    buttonRadius = 4.dp,
    topCardHeight = 580.dp,
    titlePictureHeight = 580.dp,
    openMillis = 400,
    foldMillis = 600,
    quietAfterMillis = 0L,
)

internal val ParamountPlusStyle = ServicePageStyle(
    pageTop = Color(0xFF141416),
    pageMiddle = Color(0xFF141416),
    pageBottom = Color(0xFF141416),
    bar = Color(0xFF141416),
    titlePage = Color(0xFF141416),
    card = Color(0xFF26262A),
    softText = Color(0xFFD0CCD0),
    progress = Color(0xFF4FD07A),
    news = Color(0xFF4FD07A),
    button = Color(0xFF1F5AF0),
    onButton = Color(0xFFFFFFFF),
    quietButton = Color(0x26FFFFFF),
    cardRadius = 6.dp,
    topCardRadius = 0.dp,
    buttonRadius = 5.dp,
    topCardHeight = 580.dp,
    titlePictureHeight = 580.dp,
    openMillis = 400,
    foldMillis = 600,
    quietAfterMillis = 6_000L,
)

internal val PeacockStyle = ServicePageStyle(
    pageTop = Color(0xFF050506),
    pageMiddle = Color(0xFF050506),
    pageBottom = Color(0xFF050506),
    bar = Color(0xFF050506),
    titlePage = Color(0xFF050506),
    card = Color(0xFF1D1D22),
    softText = Color(0xFFD0CCD0),
    progress = Color(0xFFFCCF3A),
    button = Color(0xFFFCCF3A),
    onButton = Color(0xFF111111),
    quietButton = Color(0x26FFFFFF),
    cardRadius = 8.dp,
    topCardRadius = 0.dp,
    buttonRadius = 22.dp,
    topCardHeight = 580.dp,
    titlePictureHeight = 580.dp,
    openMillis = 400,
    foldMillis = 600,
    quietAfterMillis = 0L,
)

internal val PrimeVideoStyle = ServicePageStyle(
    pageTop = Color(0xFF050A17),
    pageMiddle = Color(0xFF050A17),
    pageBottom = Color(0xFF050A17),
    bar = Color(0xFF050A17),
    titlePage = Color(0xFF050A17),
    card = Color(0xFF172033),
    softText = Color(0xFFD0CCD0),
    progress = Color(0xFF6FDC9B),
    news = Color(0xFF6FDC9B),
    button = Color(0xFFFFFFFF),
    onButton = Color(0xFF111111),
    quietButton = Color(0x26FFFFFF),
    cardRadius = 7.dp,
    topCardRadius = 0.dp,
    buttonRadius = 7.dp,
    topCardHeight = 580.dp,
    titlePictureHeight = 580.dp,
    openMillis = 400,
    foldMillis = 600,
    quietAfterMillis = 0L,
)

internal val DisneyPlusStyle = ServicePageStyle(
    pageTop = Color(0xFF1A1A22),
    pageMiddle = Color(0xFF1A1A22),
    pageBottom = Color(0xFF1A1A22),
    bar = Color(0xFF1A1A22),
    titlePage = Color(0xFF1A1A22),
    card = Color(0xFF2B2B36),
    softText = Color(0xFFD0CCD0),
    progress = Color(0xFF5CC3D6),
    button = Color(0xFFFFFFFF),
    onButton = Color(0xFF111111),
    quietButton = Color(0x26FFFFFF),
    cardRadius = 9.dp,
    topCardRadius = 0.dp,
    buttonRadius = 22.dp,
    topCardHeight = 580.dp,
    titlePictureHeight = 580.dp,
    openMillis = 400,
    foldMillis = 600,
    quietAfterMillis = 0L,
)

internal val HuluStyle = ServicePageStyle(
    pageTop = Color(0xFF0D1B22),
    pageMiddle = Color(0xFF0D1B22),
    pageBottom = Color(0xFF0D1B22),
    bar = Color(0xFF0D1B22),
    titlePage = Color(0xFF0D1B22),
    card = Color(0xFF1C2D36),
    softText = Color(0xFFD0CCD0),
    progress = Color(0xFF3DDC84),
    button = Color(0xFFFFFFFF),
    onButton = Color(0xFF111111),
    quietButton = Color(0x26FFFFFF),
    cardRadius = 10.dp,
    topCardRadius = 0.dp,
    buttonRadius = 22.dp,
    topCardHeight = 580.dp,
    titlePictureHeight = 580.dp,
    openMillis = 500,
    foldMillis = 600,
    quietAfterMillis = 0L,
)
