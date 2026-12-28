package com.nuvio.app.features.details.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.format.formatReleaseDateForDisplay
import com.nuvio.app.core.i18n.localizedMediaStatusLabel
import com.nuvio.app.features.details.MetaCompany
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.formatRuntimeForDisplay
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** The tablet hero names the director, or the writer when there is none; Details leaves that one out there. */
private fun MetaDetails.showsDirector(creditInHero: Boolean): Boolean =
    director.isNotEmpty() && !creditInHero

private fun MetaDetails.showsWriter(creditInHero: Boolean): Boolean =
    writer.isNotEmpty() && !(creditInHero && director.isEmpty())

internal fun MetaDetails.hasAdditionalInfo(creditInHero: Boolean): Boolean =
    showsDirector(creditInHero) ||
        showsWriter(creditInHero) ||
        status != null ||
        releaseInfo != null ||
        runtime != null ||
        ageRating != null ||
        country != null ||
        language != null ||
        productionCompanies.isNotEmpty() ||
        networks.isNotEmpty()

private val MetaDetails.isSeriesLike: Boolean
    get() = type == "series" || videos.any { it.season != null || it.episode != null }

/** The names of the Production row and what they are ("network" or "company"): a series goes by its networks. */
private fun MetaDetails.productionCredits(): Pair<List<MetaCompany>, String> {
    val showsNetworks = if (isSeriesLike) networks.isNotEmpty() else productionCompanies.isEmpty()
    return if (showsNetworks) networks.take(6) to "network" else productionCompanies.take(6) to "company"
}

@Composable
fun DetailAdditionalInfoSection(
    meta: MetaDetails,
    modifier: Modifier = Modifier,
    showHeader: Boolean = true,
    creditInHero: Boolean = false,
    onCompanyClick: ((MetaCompany, String) -> Unit)? = null,
) {
    val isSeriesLike = meta.isSeriesLike
    val title = if (isSeriesLike) {
        stringResource(Res.string.details_show_details)
    } else {
        stringResource(Res.string.details_movie_details)
    }
    val (companies, companyKind) = meta.productionCredits()
    val rows = buildList {
        if (meta.showsDirector(creditInHero)) {
            add(stringResource(Res.string.details_director) to meta.director.joinToString(", "))
        }
        if (meta.showsWriter(creditInHero)) {
            add(stringResource(Res.string.details_writer) to meta.writer.joinToString(", "))
        }
        meta.status?.let {
            add(stringResource(Res.string.details_status) to localizedMediaStatusLabel(it, isSeriesLike))
        }
        meta.releaseInfo?.let {
            add(stringResource(Res.string.details_release_info) to formatReleaseDateForDisplay(it))
        }
        formatRuntimeForDisplay(meta.runtime)?.let {
            add(stringResource(Res.string.details_runtime) to it)
        }
        meta.ageRating?.let { add(stringResource(Res.string.details_certification) to it) }
        meta.country?.let { add(stringResource(Res.string.details_origin_country) to it) }
        meta.language?.let {
            add(stringResource(Res.string.details_original_language) to it.uppercase())
        }
    }
    if (rows.isEmpty() && companies.isEmpty()) return

    DetailSection(
        title = title,
        modifier = modifier,
        showHeader = showHeader,
    ) {
        rows.forEachIndexed { index, (label, value) ->
            DetailInfoRow(
                label = label,
                showDivider = index < rows.lastIndex || companies.isNotEmpty(),
            ) {
                DetailInfoValue(text = value, modifier = Modifier.fillMaxWidth(), maxLines = 2)
            }
        }
        if (companies.isNotEmpty()) {
            DetailInfoRow(
                label = stringResource(Res.string.meta_section_production_title),
                showDivider = false,
            ) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                ) {
                    companies.forEachIndexed { index, company ->
                        DetailInfoValue(
                            text = if (index < companies.lastIndex) "${company.name}," else company.name,
                            modifier = if (onCompanyClick != null && company.tmdbId != null) {
                                Modifier.clickable { onCompanyClick(company, companyKind) }
                            } else {
                                Modifier
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailInfoValue(
    text: String,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
) {
    Text(
        text = text,
        modifier = modifier,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface,
        fontWeight = FontWeight.Medium,
        textAlign = TextAlign.End,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun DetailInfoRow(
    label: String,
    showDivider: Boolean,
    value: @Composable () -> Unit,
) {
    androidx.compose.foundation.layout.Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                fontWeight = FontWeight.SemiBold,
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 16.dp),
            ) {
                value()
            }
        }

        if (showDivider) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)),
            )
        }
    }
}
