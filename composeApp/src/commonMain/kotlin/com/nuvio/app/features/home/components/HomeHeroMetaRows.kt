package com.nuvio.app.features.home.components

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.format.formatReleaseDateForDisplay
import com.nuvio.app.core.i18n.localizedMediaStatusLabel
import com.nuvio.app.features.details.components.DetailHeroMetaBadge
import com.nuvio.app.features.details.components.ImdbRatingSourceLabel
import com.nuvio.app.features.details.components.ImdbYellow
import com.nuvio.app.features.details.components.RatingsRow
import com.nuvio.app.features.details.components.formatOneDecimal
import com.nuvio.app.features.details.formatRuntimeForDisplay
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.releaseYear
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.home_top_label_movie
import nuvio.composeapp.generated.resources.home_top_label_series
import nuvio.composeapp.generated.resources.media_movie
import nuvio.composeapp.generated.resources.media_series
import org.jetbrains.compose.resources.stringResource

private const val HERO_RATINGS_LIMIT = 3

@Composable
internal fun HomeHeroMetaRows(
    item: MetaPreview,
    isTablet: Boolean,
    showImdbRating: Boolean,
    showMdbListRatings: Boolean,
    ratingOrder: List<String> = emptyList(),
) {
    val type = item.type.trim().lowercase()
    val isSeries = type == "series" || type == "tv"
    val typeLabel = when (type) {
        "movie" -> stringResource(Res.string.media_movie)
        "series" -> stringResource(Res.string.media_series)
        else -> item.type.replaceFirstChar(Char::uppercase)
    }
    val genre = item.genres.firstOrNull()?.takeIf { it.isNotBlank() }
    val runtime = formatRuntimeForDisplay(item.runtime)?.takeIf { it.isNotBlank() }
    val release = item.releaseInfo?.takeIf { it.isNotBlank() }?.let(::formatReleaseDateForDisplay)
    val status = item.status?.trim()?.takeIf { it.isNotBlank() }
        ?.let { localizedMediaStatusLabel(it, isSeries).uppercase() }
    val badges = listOfNotNull(item.ageRating?.trim()?.takeIf { it.isNotBlank() }, status)
    val language = item.language?.trim()?.takeIf { it.isNotBlank() }?.uppercase()
    val ratings = if (showMdbListRatings) item.externalRatings else emptyList()
    val imdbRating = item.heroImdbRating()?.takeIf { showImdbRating && ratings.isEmpty() }
    val primaryImdbRating = imdbRating?.takeIf { !isSeries && badges.isEmpty() }
    val secondaryImdbRating = imdbRating?.takeIf { primaryImdbRating == null }
    val horizontalAlignment = if (isTablet) Alignment.Start else Alignment.CenterHorizontally
    val rowArrangement = Arrangement.spacedBy(8.dp, horizontalAlignment)

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = horizontalAlignment,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = rowArrangement,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HeroMetaText(text = typeLabel)
            genre?.let {
                HeroMetaDot()
                HeroMetaText(text = it, modifier = Modifier.weight(1f, fill = false))
            }
            runtime?.let {
                HeroMetaDot()
                HeroMetaText(text = it)
            }
            release?.let {
                HeroMetaDot()
                HeroMetaText(text = it)
            }
            primaryImdbRating?.let {
                HeroMetaDot()
                HeroImdbRating(rating = it)
            }
        }

        if (badges.isNotEmpty() || secondaryImdbRating != null || language != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = rowArrangement,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (badges.isNotEmpty()) {
                    DetailHeroMetaBadge(
                        text = badges.first(),
                        secondaryText = badges.getOrNull(1),
                        contentColor = MaterialTheme.colorScheme.onBackground,
                    )
                }
                secondaryImdbRating?.let {
                    if (badges.isNotEmpty()) HeroMetaDot()
                    HeroImdbRating(rating = it)
                }
                language?.let {
                    if (badges.isNotEmpty() || secondaryImdbRating != null) HeroMetaDot()
                    HeroMetaText(text = it)
                }
            }
        }

        if (ratings.isNotEmpty()) {
            RatingsRow(
                ratings = ratings,
                maxItems = HERO_RATINGS_LIMIT,
                order = ratingOrder,
            )
        }
    }
}

/** What the iPhone's info line shows besides the kind of title; a missing part is null. */
internal data class HomeHeroInfo(val year: String?, val genres: String?, val ageRating: String?)

internal fun homeHeroInfo(item: MetaPreview): HomeHeroInfo = HomeHeroInfo(
    year = releaseYear(item.releaseInfo) ?: releaseYear(item.rawReleaseDate),
    genres = item.genres.map(String::trim).filter(String::isNotEmpty).take(2).joinToString(", ").ifEmpty { null },
    ageRating = item.ageRating?.trim()?.ifEmpty { null },
)

/** Under the title art on iPhone: info line, every rating that is switched on, description. */
@Composable
internal fun HomeHeroPhoneRows(
    item: MetaPreview,
    showImdbRating: Boolean,
    showMdbListRatings: Boolean,
    ratingOrder: List<String>,
    ratingsRow: HeroRatingsRow,
) {
    val info = homeHeroInfo(item)
    val kind = when (val type = item.type.trim().lowercase()) {
        "movie" -> stringResource(Res.string.home_top_label_movie)
        "series", "tv" -> stringResource(Res.string.home_top_label_series)
        else -> type.replaceFirstChar(Char::uppercase)
    }
    val ratings = if (showMdbListRatings) item.externalRatings else emptyList()
    val imdbRating = item.heroImdbRating()?.takeIf { showImdbRating && ratings.isEmpty() }
    val description = item.description?.trim()?.replace(whitespace, " ")?.ifEmpty { null }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            info.year?.let {
                HeroMetaText(text = it)
                HeroMetaDot()
            }
            info.genres?.let {
                // Only this part gives way when the line gets too long.
                HeroMetaText(text = it, modifier = Modifier.weight(1f, fill = false))
                HeroMetaDot()
            }
            info.ageRating?.let {
                DetailHeroMetaBadge(text = it, contentColor = MaterialTheme.colorScheme.onBackground)
            }
            Text(
                text = kind,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.onBackground.copy(alpha = 0.18f))
                    .padding(horizontal = 9.dp, vertical = 3.dp),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onBackground,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }

        if (ratings.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned { ratingsRow.coordinates = it },
                contentAlignment = Alignment.Center,
            ) {
                // As wide as its content, so that no rating breaks; it scrolls when that is wider than the page.
                RatingsRow(
                    ratings = ratings,
                    modifier = Modifier.horizontalScroll(ratingsRow.scroll),
                    order = ratingOrder,
                )
            }
        } else if (imdbRating != null) {
            HeroImdbRating(rating = imdbRating)
        }

        description?.let {
            Text(
                text = it,
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp),
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.86f),
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private val whitespace = Regex("\\s+")

private fun MetaPreview.heroImdbRating(): String? = imdbRating?.trim()
    ?.toDoubleOrNull()
    ?.takeIf { it > 0.0 }
    ?.let(::formatOneDecimal)

@Composable
private fun HeroImdbRating(rating: String) {
    val textStyle = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
    Row(verticalAlignment = Alignment.CenterVertically) {
        ImdbRatingSourceLabel(storeTextStyle = textStyle)
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = rating,
            style = textStyle,
            color = ImdbYellow,
            maxLines = 1,
        )
    }
}

@Composable
private fun HeroMetaText(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        modifier = modifier,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onBackground,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun HeroMetaDot() {
    Box(
        modifier = Modifier
            .size(4.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f)),
    )
}
