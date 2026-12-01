package com.protoncracker.klicker.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.protoncracker.klicker.R
import com.protoncracker.klicker.app.Wiring
import com.protoncracker.klicker.app.ui.theme.Dimens
import com.protoncracker.klicker.app.ui.theme.KlickerColors
import com.protoncracker.klicker.app.ui.theme.KlickerTelemetryStyles
import com.protoncracker.klicker.app.ui.theme.KlickerThemeTokens
import com.protoncracker.klicker.backend.BackendSelection
import com.protoncracker.klicker.backend.shizuku.ShizukuAvailability
import com.protoncracker.klicker.backend.shizuku.ShizukuState
import com.protoncracker.klicker.model.BackendId
import com.protoncracker.klicker.model.BackendPreference
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ErrBackend
import com.protoncracker.klicker.model.ErrPermission
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.store.StoreSettings

private const val NANOS_PER_MILLI: Long = 1_000_000L
private const val SHIZUKU_PERMISSION_REQUEST_CODE: Int = 601

private enum class BackendBoundaryState {
    Selected,
    Available,
    Degraded,
    Unauthorized,
    Failed,
    Unavailable,
}

private data class BoundaryBadgeSpec(
    val labelResId: Int,
    val iconKind: KlickerIconKind,
    val containerColor: Color,
    val contentColor: Color,
)

/** Shows backend selection policy, degradation status, live Capabilities, and explicit re-probe. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
public fun BackendScreen(
    wiring: Wiring,
    settings: StoreSettings,
    selection: BackendSelection?,
    selectionTick: Result<BackendSelection, McError>,
    modifier: Modifier = Modifier,
) {
    val colors = KlickerThemeTokens.colors
    var actionError by remember { mutableStateOf<McError?>(null) }
    var isProbing by remember { mutableStateOf(false) }

    // Reference selectionTick so probe cards recompose after reprobe or grant changes.
    val tickMarker = selectionTick
    val shizukuState = ShizukuAvailability.currentState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Dimens.SpaceSm),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
    ) {
        SectionCard {
            SectionHeader(
                title = stringResource(R.string.backends_title),
                trailing = {
                    KlickerPrimaryButton(
                        onClick = {
                            actionError = null
                            isProbing = true
                            wiring.reprobeBackendsAsync { res ->
                                if (res is Result.Err) actionError = res.error
                                isProbing = false
                            }
                        },
                        enabled = !isProbing,
                    ) {
                        Text(
                            text = stringResource(
                                if (isProbing) R.string.backend_probing else R.string.action_reprobe,
                            ),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
            )

            Text(
                text = stringResource(R.string.backends_preference_label),
                style = MaterialTheme.typography.titleSmall,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
            ) {
                BackendPreference.entries.forEach { pref ->
                    FilterChip(
                        selected = settings.preferredBackend == pref,
                        onClick = {
                            actionError = null
                            val res = wiring.selectBackendPreference(pref)
                            if (res is Result.Err) actionError = res.error
                        },
                        shape = Dimens.ShapeSm,
                        label = { Text(text = stringResource(backendPrefResIds[pref.ordinal])) },
                        modifier = Modifier.defaultMinSize(minHeight = Dimens.MinTouchTarget),
                    )
                }
            }

            val degradation = selection?.degradation
            if (degradation != null) {
                Text(
                    text = stringResource(
                        R.string.backend_pinned_degraded_fmt,
                        stringResource(backendNameResIds[degradation.preferred.ordinal]),
                        stringResource(backendNameResIds[degradation.selected.ordinal]),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.warning,
                )
            }

            if (tickMarker is Result.Err) {
                Text(
                    text = mcErrorText(tickMarker.error),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.danger,
                )
            }
            if (actionError != null) {
                Text(
                    text = mcErrorText(actionError!!),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.danger,
                )
            }
        }

        if (isProbing) {
            BackendId.entries.forEach { _ ->
                ProbeSkeletonCard()
            }
        } else {
            BackendId.entries.forEach { id ->
                val probe = wiring.registry.probeResult(id)
                val isSelected = selection?.let {
                    when (val selId = it.backend.id) {
                        is Result.Ok -> selId.value == id
                        is Result.Err -> false
                    }
                } ?: false
                val boundaryState = resolveBoundaryState(
                    id = id,
                    isSelected = isSelected,
                    isDegradedFallback = isSelected && selection.degradation != null,
                    probe = probe,
                    shizukuState = shizukuState,
                )
                val badgeSpec = boundaryBadgeSpec(boundaryState, colors)

                BackendSummaryCard(
                    id = id,
                    probe = probe,
                    badgeSpec = badgeSpec,
                    shizukuState = shizukuState,
                    onActionError = { err -> actionError = err },
                )
            }
        }
    }
}

@Composable
private fun BackendSummaryCard(
    id: BackendId,
    probe: Result<Capabilities, McError>,
    badgeSpec: BoundaryBadgeSpec,
    shizukuState: ShizukuState,
    onActionError: (McError) -> Unit,
) {
    val colors = KlickerThemeTokens.colors
    SectionCard(
        modifier = Modifier.semantics(mergeDescendants = true) {},
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(backendNameResIds[id.ordinal]),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            StatusBadge(
                label = stringResource(badgeSpec.labelResId),
                containerColor = badgeSpec.containerColor,
                contentColor = badgeSpec.contentColor,
                iconKind = badgeSpec.iconKind,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .klickerExpandable(),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXxs),
        ) {
            when (probe) {
                is Result.Ok -> {
                    val caps = probe.value
                    Text(
                        text = stringResource(R.string.status_ceiling_fmt, caps.measuredCeilingCps),
                        style = KlickerTelemetryStyles.readout,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = stringResource(
                            R.string.status_probed_at_fmt,
                            formatProbeTimestamp(caps.probedAtEpochMillis),
                        ),
                        style = KlickerTelemetryStyles.readout,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = stringResource(
                            R.string.backend_max_contacts_fmt,
                            caps.maxConcurrentContacts,
                        ),
                        style = KlickerTelemetryStyles.readout,
                    )
                    Text(
                        text = stringResource(
                            R.string.backend_max_duration_fmt,
                            caps.maxGestureDurationNanos / NANOS_PER_MILLI,
                        ),
                        style = KlickerTelemetryStyles.readout,
                    )
                    Text(
                        text = stringResource(
                            R.string.backend_min_duration_fmt,
                            caps.minContactDurationNanos / NANOS_PER_MILLI,
                        ),
                        style = KlickerTelemetryStyles.readout,
                    )
                    Text(
                        text = stringResource(
                            R.string.backend_granularity_fmt,
                            caps.positionGranularityPx,
                        ),
                        style = KlickerTelemetryStyles.readout,
                    )
                }
                is Result.Err -> {
                    Text(
                        text = mcErrorText(probe.error),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.danger,
                    )
                }
            }
        }

        if (id == BackendId.Shizuku) {
            when (shizukuState) {
                ShizukuState.Absent -> Text(
                    text = stringResource(R.string.backend_shizuku_absent_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ShizukuState.PresentUnauthorized -> {
                    Text(
                        text = stringResource(R.string.backend_shizuku_unauth_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.warning,
                    )
                    KlickerSecondaryButton(
                        onClick = {
                            val reqRes = ShizukuAvailability.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
                            if (reqRes is Result.Err) onActionError(reqRes.error)
                        },
                    ) {
                        Text(text = stringResource(R.string.backend_shizuku_request_perm))
                    }
                }
                is ShizukuState.Authorized -> Unit
            }
        } else if (id == BackendId.Root) {
            Text(
                text = stringResource(R.string.backend_root_optional_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun resolveBoundaryState(
    id: BackendId,
    isSelected: Boolean,
    isDegradedFallback: Boolean,
    probe: Result<Capabilities, McError>,
    shizukuState: ShizukuState,
): BackendBoundaryState {
    if (isSelected && isDegradedFallback) return BackendBoundaryState.Degraded
    if (isSelected) return BackendBoundaryState.Selected
    if (id == BackendId.Shizuku && shizukuState is ShizukuState.PresentUnauthorized) {
        return BackendBoundaryState.Unauthorized
    }
    if (probe is Result.Ok) return BackendBoundaryState.Available
    val err = (probe as Result.Err).error
    if (err is ErrPermission ||
        (err is ErrBackend.Unavailable && (err.reason == "not_granted" || err.reason == "permission_revoked"))
    ) {
        return BackendBoundaryState.Unauthorized
    }
    return when (err) {
        is ErrBackend.ProbeFailed,
        is ErrBackend.HelperDead,
        is ErrBackend.HelperProtocol,
        is ErrBackend.LostMidRun,
        is ErrBackend.Rejected,
        -> BackendBoundaryState.Failed
        else -> BackendBoundaryState.Unavailable
    }
}

private fun boundaryBadgeSpec(
    state: BackendBoundaryState,
    colors: KlickerColors,
): BoundaryBadgeSpec = when (state) {
    BackendBoundaryState.Selected -> BoundaryBadgeSpec(
        labelResId = R.string.backend_state_selected,
        iconKind = KlickerIconKind.Check,
        containerColor = colors.readyContainer,
        contentColor = colors.onReadyContainer,
    )
    BackendBoundaryState.Available -> BoundaryBadgeSpec(
        labelResId = R.string.backend_state_available,
        iconKind = KlickerIconKind.Check,
        containerColor = colors.activeContainer,
        contentColor = colors.onActiveContainer,
    )
    BackendBoundaryState.Degraded -> BoundaryBadgeSpec(
        labelResId = R.string.backend_state_degraded,
        iconKind = KlickerIconKind.Warning,
        containerColor = colors.warningContainer,
        contentColor = colors.onWarningContainer,
    )
    BackendBoundaryState.Unauthorized -> BoundaryBadgeSpec(
        labelResId = R.string.backend_state_unauthorized,
        iconKind = KlickerIconKind.Warning,
        containerColor = colors.warningContainer,
        contentColor = colors.onWarningContainer,
    )
    BackendBoundaryState.Failed -> BoundaryBadgeSpec(
        labelResId = R.string.backend_state_failed,
        iconKind = KlickerIconKind.Error,
        containerColor = colors.dangerContainer,
        contentColor = colors.onDangerContainer,
    )
    BackendBoundaryState.Unavailable -> BoundaryBadgeSpec(
        labelResId = R.string.backend_state_unavailable,
        iconKind = KlickerIconKind.Idle,
        containerColor = colors.neutralBadge,
        contentColor = colors.onNeutralBadge,
    )
}
