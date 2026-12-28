package com.nuvio.app.features.details.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.core.format.formatShortReleaseDate
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.nuvioHorizontalScrollBleed
import com.nuvio.app.core.ui.withDuplicateSafeLazyKeys
import com.nuvio.app.features.tmdb.TitleReview
import com.nuvio.app.features.tmdb.TitleWatchProvider
import com.nuvio.app.features.tmdb.WatchProviderKind
import com.nuvio.app.features.watchprogress.CurrentDateProvider
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun DetailWhereToWatchSection(
    providers: List<TitleWatchProvider>,
    region: String,
    showHeader: Boolean = true,
    horizontalScrollPadding: Dp = 0.dp,
) {
    SourcedDetailSection(
        title = stringResource(Res.string.details_where_to_watch),
        source = stringResource(Res.string.details_where_to_watch_source, region),
        showHeader = showHeader,
    ) {
        LazyRow(
            modifier = Modifier
                .nuvioHorizontalScrollBleed(horizontalScrollPadding)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = horizontalScrollPadding),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(items = providers, key = { it.id }) { provider ->
                WatchProviderTile(provider)
            }
        }
    }
}

@Composable
private fun WatchProviderTile(provider: TitleWatchProvider) {
    Column(
        modifier = Modifier.width(76.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        AsyncImage(
            model = provider.logo,
            contentDescription = null,
            modifier = Modifier
                .padding(bottom = 4.dp)
                .size(56.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentScale = ContentScale.Crop,
        )
        Text(
            text = provider.name,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onBackground,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = stringResource(
                when (provider.kind) {
                    WatchProviderKind.STREAM -> Res.string.watch_provider_stream
                    WatchProviderKind.FREE -> Res.string.watch_provider_free
                    WatchProviderKind.RENT -> Res.string.watch_provider_rent
                    WatchProviderKind.BUY -> Res.string.watch_provider_buy
                },
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun DetailReviewsSection(
    reviews: List<TitleReview>,
    onReviewClick: (TitleReview) -> Unit,
    showHeader: Boolean = true,
    horizontalScrollPadding: Dp = 0.dp,
) {
    val keyedReviews = remember(reviews) { reviews.withDuplicateSafeLazyKeys { it.id } }
    SourcedDetailSection(
        title = stringResource(Res.string.details_reviews),
        source = stringResource(Res.string.details_reviews_source),
        showHeader = showHeader,
    ) {
        LazyRow(
            modifier = Modifier
                .nuvioHorizontalScrollBleed(horizontalScrollPadding)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = horizontalScrollPadding),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(items = keyedReviews, key = { it.lazyKey }) { keyedReview ->
                ReviewCard(
                    review = keyedReview.value,
                    onClick = { onReviewClick(keyedReview.value) },
                )
            }
        }
    }
}

@Composable
private fun ReviewCard(
    review: TitleReview,
    onClick: () -> Unit,
) {
    var isCut by remember(review.text) { mutableStateOf(false) }

    Surface(
        onClick = onClick,
        modifier = Modifier.width(276.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ReviewAuthorRow(review)
            Column {
                Text(
                    text = review.text,
                    style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    minLines = 4,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { isCut = it.hasVisualOverflow },
                )
                // The line stays when nothing was cut, so that all cards are equally high.
                Text(
                    text = if (isCut) {
                        stringResource(Res.string.details_show_more).trimEnd().removeSuffix("▾").trimEnd()
                    } else {
                        ""
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun ReviewAuthorRow(review: TitleReview) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = review.author.take(1).uppercase(),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (review.avatar != null) {
                AsyncImage(
                    model = review.avatar,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = review.author,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val date = review.date?.let { formatShortReleaseDate(it, CurrentDateProvider.todayIsoDate()) }
            Text(
                text = listOfNotNull("TMDB", date).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        review.score?.let { score ->
            Text(
                text = score,
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReviewDetailSheet(
    review: TitleReview,
    onDismiss: () -> Unit,
) {
    NuvioModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ReviewAuthorRow(review)
            Text(
                text = review.text,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

/** A section that names its source beside the title, or above the content where a tab carries the title. */
@Composable
private fun SourcedDetailSection(
    title: String,
    source: String,
    showHeader: Boolean,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (showHeader) {
                DetailSectionTitle(title = title, fullWidth = false)
            }
            Text(
                text = source,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        content()
    }
}
