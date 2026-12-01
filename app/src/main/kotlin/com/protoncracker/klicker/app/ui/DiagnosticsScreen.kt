package com.protoncracker.klicker.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.protoncracker.klicker.R
import com.protoncracker.klicker.app.Wiring
import com.protoncracker.klicker.app.diagnostics.DiagnosticEvent
import com.protoncracker.klicker.app.diagnostics.EventLevel
import com.protoncracker.klicker.app.ui.theme.Dimens
import com.protoncracker.klicker.app.ui.theme.KlickerTelemetryStyles
import com.protoncracker.klicker.app.ui.theme.KlickerThemeTokens
import com.protoncracker.klicker.model.ErrResilience

private enum class DiagnosticsFilter {
    All,
    Errors,
    Lifecycle,
    Permissions,
}

private val filterLabelResIds: IntArray = intArrayOf(
    R.string.diagnostics_filter_all,
    R.string.diagnostics_filter_errors,
    R.string.diagnostics_filter_lifecycle,
    R.string.diagnostics_filter_permissions,
)

/** Bounded 200+ redacted diagnostic ring viewer with explicit SAF export trigger. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
public fun DiagnosticsScreen(
    wiring: Wiring,
    uncleanShutdown: ErrResilience.UncleanShutdown?,
    exportStatusMessage: String?,
    onExportDiagnostics: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = KlickerThemeTokens.colors
    var activeFilter by remember { mutableStateOf(DiagnosticsFilter.All) }
    val allEvents = wiring.eventRing.snapshot().asReversed()
    val filtered = remember(allEvents, activeFilter) {
        when (activeFilter) {
            DiagnosticsFilter.All -> allEvents
            DiagnosticsFilter.Errors -> allEvents.filter { it.level == EventLevel.Error }
            DiagnosticsFilter.Lifecycle -> allEvents.filter { ev ->
                ev.tag.contains("RunController", ignoreCase = true) ||
                    ev.tag.contains("Wiring", ignoreCase = true) ||
                    ev.tag.contains("Overlay", ignoreCase = true) ||
                    ev.message.contains("unclean", ignoreCase = true) ||
                    ev.message.contains("boot", ignoreCase = true)
            }
            DiagnosticsFilter.Permissions -> allEvents.filter { ev ->
                ev.tag.contains("GrantWatcher", ignoreCase = true) ||
                    ev.tag.contains("Permission", ignoreCase = true) ||
                    ev.message.contains("capability", ignoreCase = true) ||
                    ev.message.contains("permission", ignoreCase = true)
            }
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(Dimens.SpaceSm),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
    ) {
        item {
            SectionCard {
                SectionHeader(
                    title = stringResource(R.string.diagnostics_title),
                    subtitle = stringResource(R.string.diagnostics_redaction_note),
                    trailing = {
                        Text(
                            text = filtered.size.toString(),
                            style = KlickerTelemetryStyles.readout,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                        )
                    },
                )
                KlickerPrimaryButton(
                    onClick = onExportDiagnostics,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.diagnostics_export_btn),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (exportStatusMessage != null) {
                    Text(
                        text = exportStatusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.ready,
                    )
                }
            }
        }

        if (uncleanShutdown != null) {
            item {
                SectionCard {
                    SectionHeader(
                        title = stringResource(R.string.diagnostics_unclean_banner_title),
                    )
                    Text(
                        text = stringResource(
                            R.string.diagnostics_unclean_banner_body_fmt,
                            uncleanShutdown.profileId ?: stringResource(R.string.status_unclean_shutdown_unknown),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.warning,
                    )
                    KlickerSecondaryButton(
                        onClick = { wiring.dismissUncleanShutdown() },
                    ) {
                        Text(text = stringResource(R.string.action_dismiss))
                    }
                }
            }
        }

        item {
            SectionCard {
                SectionHeader(
                    title = stringResource(R.string.diagnostics_filter_label),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                    verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                ) {
                    DiagnosticsFilter.entries.forEach { filter ->
                        FilterChip(
                            selected = activeFilter == filter,
                            onClick = { activeFilter = filter },
                            shape = Dimens.ShapeSm,
                            label = { Text(text = stringResource(filterLabelResIds[filter.ordinal])) },
                            modifier = Modifier.defaultMinSize(minHeight = Dimens.MinTouchTarget),
                        )
                    }
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                SectionCard {
                    EmptyStateView(
                        iconKind = KlickerIconKind.Diagnostics,
                        bodyResId = R.string.diagnostics_empty,
                    )
                }
            }
        } else {
            items(filtered) { event ->
                DiagnosticEventRow(event = event)
            }
        }
    }
}

@Composable
private fun DiagnosticEventRow(event: DiagnosticEvent) {
    val colors = KlickerThemeTokens.colors
    val (labelResId, iconKind, bg, fg) = when (event.level) {
        EventLevel.Info -> Quadruple(
            R.string.diag_level_info,
            KlickerIconKind.Idle,
            colors.neutralBadge,
            colors.onNeutralBadge,
        )
        EventLevel.Warn -> Quadruple(
            R.string.diag_level_warn,
            KlickerIconKind.Warning,
            colors.warningContainer,
            colors.onWarningContainer,
        )
        EventLevel.Error -> Quadruple(
            R.string.diag_level_error,
            KlickerIconKind.Error,
            colors.dangerContainer,
            colors.onDangerContainer,
        )
    }
    SectionCard(
        modifier = Modifier.semantics(mergeDescendants = true) {},
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusBadge(
                label = stringResource(labelResId),
                containerColor = bg,
                contentColor = fg,
                iconKind = iconKind,
            )
            Text(
                text = event.tag,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = formatProbeTimestamp(event.timestampMillis),
                style = KlickerTelemetryStyles.readout,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
            )
        }
        Text(
            text = event.message,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private data class Quadruple<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D,
)
