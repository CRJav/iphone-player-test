package com.nuvio.app.features.seerr

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.jellyfin_logo
import nuvio.composeapp.generated.resources.seerr_checking
import nuvio.composeapp.generated.resources.seerr_in_jellyfin
import nuvio.composeapp.generated.resources.seerr_minutes_left
import nuvio.composeapp.generated.resources.seerr_refused
import nuvio.composeapp.generated.resources.seerr_request
import nuvio.composeapp.generated.resources.seerr_request_rest
import nuvio.composeapp.generated.resources.seerr_requested
import nuvio.composeapp.generated.resources.seerr_season
import nuvio.composeapp.generated.resources.seerr_seasons
import nuvio.composeapp.generated.resources.seerr_sign_in_again
import nuvio.composeapp.generated.resources.seerr_try_again
import nuvio.composeapp.generated.resources.seerr_unreachable
import nuvio.composeapp.generated.resources.seerr_waiting
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock

private val ButtonHeight = 48.dp
private val ButtonShape = RoundedCornerShape(14.dp) // as Play in DetailActionButtons

// Orange marks what is in Jellyfin; no other button has it.
private val JellyfinOrange = Color(0xFFFFB04A)
private val JellyfinDark = Color(0xFF0A171D)
private val JellyfinText = Color(0xFFF4F1EA)

/** Request, its progress, or the way into Jellyfin: full width, directly below the small buttons. */
@Composable
internal fun SeerrRequestArea(page: SeerrPage) {
    val key = page.key ?: return
    val login by SeerrRepository.login.collectAsStateWithLifecycle()
    val state by remember(key) {
        SeerrRepository.titles.states.map { it[key] }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = SeerrRepository.titles.states.value[key])
    val view = seerrPageView(
        signedIn = login?.cookie != null,
        wasSignedIn = page.wasSignedIn,
        state = state,
        isSeries = page.isSeries,
        isJellyfinSeries = page.isJellyfinSeries,
    )
    if (view == SeerrPageView.Hidden) return
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (view) {
            SeerrPageView.Hidden -> Unit
            SeerrPageView.SignInAgain -> Line(stringResource(Res.string.seerr_sign_in_again))
            is SeerrPageView.Shown -> {
                if (view.seasons.isEmpty()) {
                    view.button?.let { PageButton(it, page, view.isRest, compact = false, modifier = Modifier.fillMaxWidth()) }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val compact = view.button != null
                        JellyfinButton(
                            label = stringResource(
                                if (view.seasons.size == 1) Res.string.seerr_season else Res.string.seerr_seasons,
                                seerrSeasonNumbers(view.seasons),
                            ),
                            page = page,
                            compact = compact,
                            modifier = Modifier.weight(1f),
                        )
                        view.button?.let { PageButton(it, page, view.isRest, compact = true, modifier = Modifier.weight(1f)) }
                    }
                }
                if (view.refused) Line(stringResource(Res.string.seerr_refused))
                page.jellyfinLine?.let { Line(stringResource(it)) }
            }
        }
    }
}

@Composable
private fun Line(text: String) {
    Text(
        text = text,
        modifier = Modifier.fillMaxWidth(),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
    )
}

/** [compact]: half the width, beside the seasons that are there. [isRest]: its Request asks for the missing ones. */
@Composable
private fun PageButton(button: SeerrPageButton, page: SeerrPage, isRest: Boolean, compact: Boolean, modifier: Modifier) {
    when (button) {
        SeerrPageButton.Checking -> PlainButton(modifier) {
            ButtonIcon(CheckingIcon)
            Label(stringResource(Res.string.seerr_checking), compact, dimmed = true)
        }
        SeerrPageButton.Unreachable -> PlainButton(modifier, onClick = page::tryAgain) {
            ButtonIcon(UnreachableIcon)
            Label(stringResource(Res.string.seerr_unreachable), compact)
            Detail(stringResource(Res.string.seerr_try_again), compact, underlined = true)
        }
        is SeerrPageButton.Title -> when (val title = button.button) {
            is SeerrButton.Request -> PlainButton(modifier, alpha = 0.15f, onClick = { page.request(rest = isRest) }) {
                ButtonIcon(RequestIcon)
                Label(stringResource(if (isRest) Res.string.seerr_request_rest else Res.string.seerr_request), compact)
            }
            SeerrButton.Waiting -> PlainButton(modifier) {
                ButtonIcon(WaitingIcon)
                Label(stringResource(Res.string.seerr_requested), compact)
                // Half the width has no room for both.
                if (!compact) Detail(stringResource(Res.string.seerr_waiting), compact, dimmed = true)
            }
            is SeerrButton.Downloading -> PlainButton(modifier, filled = title.download.percent / 100f) {
                ButtonIcon(DownloadingIcon)
                if (!compact) Label(stringResource(Res.string.seerr_requested), compact)
                Detail(title.download.progressText(), compact)
            }
            SeerrButton.InJellyfin ->
                JellyfinButton(stringResource(Res.string.seerr_in_jellyfin), page, compact = compact, modifier = modifier)
        }
    }
}

/** "42% · 6 min left", or only the percentage when Seerr gives no time. */
@Composable
private fun SeerrDownload.progressText(): String {
    val minutes = remember(this) { minutesLeft(Clock.System.now().toEpochMilliseconds()) } ?: return "$percent%"
    return "$percent% · " + stringResource(Res.string.seerr_minutes_left, if (minutes == 0) "<1" else "$minutes")
}

/** A button without [onClick] only tells something. [filled] is how much of it is lit up from the left. */
@Composable
private fun PlainButton(
    modifier: Modifier,
    alpha: Float = 0.08f,
    filled: Float = 0f,
    onClick: (() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val foreground = MaterialTheme.colorScheme.onBackground
    val body: @Composable () -> Unit = {
        Box(Modifier.fillMaxSize()) {
            if (filled > 0f) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(filled.coerceAtMost(1f)).background(foreground.copy(alpha = 0.20f)))
            }
            Row(
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }
    }
    val size = modifier.height(ButtonHeight)
    if (onClick == null) {
        Surface(size, ButtonShape, foreground.copy(alpha = alpha), foreground, content = body)
    } else {
        Surface(
            onClick = onClick,
            modifier = size,
            shape = ButtonShape,
            color = foreground.copy(alpha = alpha),
            contentColor = foreground,
            content = body,
        )
    }
}

@Composable
private fun JellyfinButton(label: String, page: SeerrPage, compact: Boolean, modifier: Modifier) {
    Surface(
        onClick = page::openInJellyfin,
        modifier = modifier.height(ButtonHeight),
        shape = ButtonShape,
        color = JellyfinDark,
        contentColor = JellyfinText,
        border = BorderStroke(1.5.dp, JellyfinOrange),
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(start = if (compact) 12.dp else 16.dp, end = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painter = painterResource(Res.drawable.jellyfin_logo),
                contentDescription = null,
                modifier = Modifier.size(if (compact) 20.dp else 26.dp),
            )
            Label(label, compact, modifier = Modifier.weight(1f))
            Box(
                modifier = Modifier.size(if (compact) 32.dp else 36.dp).background(JellyfinOrange, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (page.opening) {
                    NuvioLoadingIndicator(color = JellyfinDark, size = 18.dp)
                } else {
                    Icon(PlayIcon, contentDescription = null, modifier = Modifier.size(18.dp), tint = JellyfinDark)
                }
            }
        }
    }
}

@Composable
private fun ButtonIcon(icon: ImageVector) {
    Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp))
}

@Composable
private fun Label(text: String, compact: Boolean, modifier: Modifier = Modifier, dimmed: Boolean = false) {
    Text(
        text = text,
        modifier = modifier,
        style = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
        color = if (dimmed) MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f) else Color.Unspecified,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun Detail(text: String, compact: Boolean, dimmed: Boolean = false, underlined: Boolean = false) {
    Text(
        text = text,
        style = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
        color = if (dimmed) MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f) else Color.Unspecified,
        fontWeight = FontWeight.Medium,
        textDecoration = if (underlined) TextDecoration.Underline else null,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

private const val CIRCLE = "M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18z"
private val RequestIcon = lineIcon("SeerrRequest", CIRCLE, "M12 7.5v8M8.5 12.5L12 16l3.5-3.5")
private val CheckingIcon = lineIcon("SeerrChecking", "M12 3a9 9 0 1 1-9 9")
private val WaitingIcon = lineIcon("SeerrWaiting", CIRCLE, "M12 7v5.5l3.5 2")
private val DownloadingIcon = lineIcon("SeerrDownloading", "M5 12.5l4.5 4.5L19 7.5")
private val UnreachableIcon = lineIcon("SeerrUnreachable", CIRCLE, "M12 7.5v5.5M12 16.4v.1")

private val PlayIcon: ImageVector = ImageVector.Builder("SeerrPlay", 24.dp, 24.dp, 24f, 24f)
    .addPath(addPathNodes("M7 4.5v15l12-7.5z"), fill = SolidColor(Color.Black))
    .build()

private fun lineIcon(name: String, vararg paths: String): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        paths.forEach { path ->
            addPath(
                pathData = addPathNodes(path),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
    }.build()
