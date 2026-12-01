package com.protoncracker.klicker.app.ui

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import com.protoncracker.klicker.R
import com.protoncracker.klicker.app.Wiring
import com.protoncracker.klicker.app.permissions.Capability
import com.protoncracker.klicker.app.permissions.ManufacturerFamily
import com.protoncracker.klicker.app.ui.theme.Dimens
import com.protoncracker.klicker.app.ui.theme.KlickerThemeTokens
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.store.StoreSettings

/** Ordinal-indexed Capability labels matching Capability enum without a when chain. */
private val capabilityTitleResIds: IntArray = intArrayOf(
    R.string.resilience_cap_accessibility,
    R.string.resilience_cap_overlay,
    R.string.resilience_cap_notifications,
    R.string.resilience_cap_battery,
    R.string.resilience_cap_backend_root,
    R.string.resilience_cap_backend_shizuku,
    R.string.resilience_cap_backend_a11y,
)

/** Ordinal-indexed OEM survival guidance matching ManufacturerFamily without a when chain. */
private val oemGuidanceResIds: IntArray = intArrayOf(
    R.string.resilience_oem_xiaomi,
    R.string.resilience_oem_samsung,
    R.string.resilience_oem_oneplus_oppo,
    R.string.resilience_oem_huawei_honor,
    R.string.resilience_oem_vivo,
    R.string.resilience_oem_generic,
)

/** Capability health, battery optimization settings handoff, and honest OEM survival guidance. */
@Composable
public fun ResilienceScreen(
    wiring: Wiring,
    settings: StoreSettings,
    onRequestNotifications: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = KlickerThemeTokens.colors
    val capabilityMap by wiring.grantWatcher.capabilityFlow.collectAsState()
    val permSnapshot by wiring.permissions.snapshotFlow.collectAsState()
    var batteryHandlerMissing by remember { mutableStateOf(false) }

    val manufacturerRaw = Build.MANUFACTURER.orEmpty().trim()
    val manufacturerDisplay = manufacturerRaw.ifEmpty { stringResource(R.string.label_unknown) }
    val oemFamily: ManufacturerFamily = wiring.permissions.manufacturerFamily(manufacturerRaw)
    val oemGuidanceRes = oemGuidanceResIds[oemFamily.ordinal]
    val batteryExempt = capabilityMap[Capability.BatteryOptimizationExemption]
        ?: wiring.permissions.isIgnoringBatteryOptimizations()

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Dimens.SpaceSm),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
    ) {
        SectionCard {
            val overlayBootText = stringResource(
                if (settings.restoreOverlayAtBoot) R.string.label_enabled else R.string.label_disabled,
            )
            val rearmBootText = stringResource(
                if (settings.rearmProfileAtBoot) R.string.label_enabled else R.string.label_disabled,
            )
            SectionHeader(
                title = stringResource(R.string.resilience_title),
                subtitle = stringResource(R.string.resilience_boot_status_fmt, overlayBootText, rearmBootText),
            )
        }

        // Live Capability list mapped by ordinal table
        SectionCard {
            SectionHeader(
                title = stringResource(R.string.resilience_capabilities_title),
            )
            Capability.entries.forEach { cap ->
                val available = capabilityMap[cap] ?: false
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics(mergeDescendants = true) {},
                    horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(capabilityTitleResIds[cap.ordinal]),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    StatusBadge(
                        label = stringResource(if (available) R.string.label_granted else R.string.label_missing),
                        containerColor = if (available) colors.readyContainer else colors.warningContainer,
                        contentColor = if (available) colors.onReadyContainer else colors.onWarningContainer,
                        iconKind = if (available) KlickerIconKind.Check else KlickerIconKind.Warning,
                    )
                }
            }

            if (permSnapshot.notificationDegraded) {
                Text(
                    text = stringResource(R.string.resilience_notif_degraded_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.warning,
                )
                KlickerSecondaryButton(
                    onClick = {
                        if (Build.VERSION.SDK_INT >= 33) {
                            onRequestNotifications()
                        } else {
                            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            }
                            try {
                                context.startActivity(intent)
                            } catch (_: Throwable) {
                                // Ignore missing settings handler on stripped ROMs.
                            }
                        }
                    },
                ) {
                    Text(text = stringResource(R.string.action_grant))
                }
            }
        }

        // Battery optimization exemption via unrestricted ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS
        SectionCard {
            SectionHeader(
                title = stringResource(R.string.resilience_battery_title),
            )
            Text(
                text = stringResource(
                    if (batteryExempt) R.string.resilience_battery_exempt_on else R.string.resilience_battery_exempt_off,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = if (batteryExempt) colors.ready else colors.warning,
            )
            KlickerPrimaryButton(
                onClick = {
                    batteryHandlerMissing = false
                    val activity = context.findActivity()
                    if (activity == null) {
                        batteryHandlerMissing = true
                    } else {
                        val res = wiring.permissions.openBatteryOptimizationSettings(activity)
                        if (res is Result.Err) {
                            batteryHandlerMissing = true
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(text = stringResource(R.string.resilience_battery_open_settings))
            }
            if (batteryHandlerMissing) {
                Text(
                    text = stringResource(R.string.resilience_battery_no_settings_handler),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.danger,
                )
            }
            Text(
                text = stringResource(R.string.resilience_battery_honest_disclaimer),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // Manufacturer survival guidance (honest; never claims app cannot be killed)
        SectionCard {
            SectionHeader(
                title = stringResource(R.string.resilience_oem_title_fmt, manufacturerDisplay),
            )
            Text(
                text = stringResource(oemGuidanceRes),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
