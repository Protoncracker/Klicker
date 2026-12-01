package com.protoncracker.klicker.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.protoncracker.klicker.R
import com.protoncracker.klicker.app.Wiring
import com.protoncracker.klicker.app.permissions.LaunchableApp
import com.protoncracker.klicker.app.ui.theme.Dimens
import com.protoncracker.klicker.app.ui.theme.KlickerTelemetryStyles
import com.protoncracker.klicker.app.ui.theme.KlickerThemeTokens
import com.protoncracker.klicker.backend.BackendSelection
import com.protoncracker.klicker.model.BackendPreference
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Profile
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.Screen
import com.protoncracker.klicker.model.TargetSpec
import java.util.Locale
import kotlin.math.roundToInt

/** Profiles management screen with SAF export/import, launcher app picker, and safety summary card. */
@Composable
public fun ProfilesScreen(
    wiring: Wiring,
    draft: DraftRunConfigState,
    profiles: List<Profile>,
    selection: BackendSelection?,
    backendPreference: BackendPreference,
    screen: Screen,
    bundleMessage: String?,
    onExportBundle: () -> Unit,
    onImportBundle: () -> Unit,
    onLoadedToModes: () -> Unit,
    modifier: Modifier = Modifier,
    onProfileDeleted: ((deletedProfile: Profile, undoRestore: () -> Unit) -> Unit)? = null,
) {
    val colors = KlickerThemeTokens.colors
    val focusManager = LocalFocusManager.current
    val config = LocalConfiguration.current
    val compactStack = config.screenWidthDp <= 380 && config.fontScale >= 1.15f
    val caps = selection?.capabilities
    var nameInput by remember(draft.loadedProfileName) { mutableStateOf(draft.loadedProfileName ?: "") }
    var packageInput by remember(draft.loadedTargetSpec) {
        val initialPkg = (draft.loadedTargetSpec as? TargetSpec.ForegroundPackage)?.packageName ?: ""
        mutableStateOf(initialPkg)
    }
    var actionError by remember { mutableStateOf<McError?>(null) }
    var showAppPicker by remember { mutableStateOf(false) }
    var queriedApps by remember { mutableStateOf<List<LaunchableApp>>(emptyList()) }
    var showImportConfirm by remember { mutableStateOf(false) }
    var pendingDeleteProfile by remember { mutableStateOf<Profile?>(null) }

    fun saveProfileFromDraft() {
        actionError = null
        val configRes = draft.buildRunConfig(backendPreference)
        if (configRes is Result.Err) {
            actionError = configRes.error
            return
        }
        val builtConfig = (configRes as Result.Ok).value
        val trimmedPkg = packageInput.trim()
        val targetSpec = if (trimmedPkg.isEmpty()) null else TargetSpec.ForegroundPackage(trimmedPkg)
        val trimmedName = nameInput.trim()
        val id = buildSafeId(trimmedName, profiles.size + 1)
        when (val created = Profile.create(id = id, name = trimmedName, config = builtConfig, targetSpec = targetSpec)) {
            is Result.Err -> actionError = created.error
            is Result.Ok -> {
                val saved = wiring.saveProfile(created.value)
                if (saved is Result.Err) {
                    actionError = saved.error
                } else {
                    nameInput = ""
                }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Dimens.SpaceSm),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
    ) {
        SectionCard {
            SectionHeader(
                title = stringResource(R.string.profiles_title),
                subtitle = stringResource(R.string.profiles_activation_note),
            )
            if (compactStack) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                ) {
                    KlickerSecondaryButton(
                        onClick = onExportBundle,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.profiles_export_bundle),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    KlickerSecondaryButton(
                        onClick = { showImportConfirm = true },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.profiles_import_bundle),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                ) {
                    KlickerSecondaryButton(
                        onClick = onExportBundle,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = stringResource(R.string.profiles_export_bundle),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    KlickerSecondaryButton(
                        onClick = { showImportConfirm = true },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = stringResource(R.string.profiles_import_bundle),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (bundleMessage != null) {
                Text(
                    text = bundleMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.ready,
                    modifier = Modifier.klickerExpandable(),
                )
            }
        }

        // Save current draft config as Profile
        SectionCard {
            SectionHeader(title = stringResource(R.string.profiles_save_current_title))
            OutlinedTextField(
                value = nameInput,
                onValueChange = { nameInput = it },
                label = { Text(text = stringResource(R.string.profiles_name_hint)) },
                singleLine = true,
                shape = Dimens.ShapeSm,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = stringResource(R.string.profiles_target_package_label),
                style = MaterialTheme.typography.labelLarge,
            )
            val targetField: @Composable (Modifier) -> Unit = { fieldModifier ->
                OutlinedTextField(
                    value = packageInput,
                    onValueChange = { packageInput = it },
                    label = { Text(text = stringResource(R.string.profiles_manual_package_hint)) },
                    singleLine = true,
                    shape = Dimens.ShapeSm,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                    trailingIcon = if (packageInput.isNotEmpty()) {
                        {
                            IconButton(
                                onClick = { packageInput = "" },
                                modifier = Modifier.defaultMinSize(
                                    minWidth = Dimens.MinTouchTarget,
                                    minHeight = Dimens.MinTouchTarget,
                                ),
                            ) {
                                KlickerIcon(
                                    kind = KlickerIconKind.Clear,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    contentDescription = stringResource(R.string.profiles_target_none),
                                )
                            }
                        }
                    } else {
                        null
                    },
                    modifier = fieldModifier,
                )
            }
            val pickAppButton: @Composable (Modifier) -> Unit = { buttonModifier ->
                KlickerSecondaryButton(
                    onClick = {
                        when (val res = wiring.permissions.queryLaunchableApps()) {
                            is Result.Ok -> {
                                queriedApps = res.value
                                showAppPicker = true
                            }
                            is Result.Err -> actionError = res.error
                        }
                    },
                    modifier = buttonModifier,
                ) {
                    Text(
                        text = stringResource(R.string.profiles_pick_app),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (compactStack) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                ) {
                    targetField(Modifier.fillMaxWidth())
                    pickAppButton(Modifier.fillMaxWidth())
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    targetField(Modifier.weight(1f))
                    pickAppButton(Modifier)
                }
            }
            KlickerPrimaryButton(
                onClick = {
                    focusManager.clearFocus()
                    saveProfileFromDraft()
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(text = stringResource(R.string.action_save))
            }
            if (actionError != null) {
                Text(
                    text = mcErrorText(actionError!!),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.danger,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                )
            }
        }

        if (profiles.isEmpty()) {
            SectionCard {
                EmptyStateView(
                    iconKind = KlickerIconKind.Profiles,
                    bodyResId = R.string.profiles_empty,
                )
            }
        } else {
            profiles.forEach { profile ->
                val cfg = profile.config
                val validation = if (caps != null) profile.validate(caps, screen) else null
                val boundsDesc = buildBoundsSummary(
                    pointsFmt = stringResource(R.string.mode_points_count_fmt, cfg.points.size),
                    regionStr = cfg.region?.let {
                        stringResource(R.string.mode_region_summary_fmt, it.left, it.top, it.right, it.bottom)
                    },
                    pathStr = cfg.path?.let {
                        stringResource(R.string.mode_path_summary_fmt, it.size)
                    },
                    macroStr = cfg.macro?.let {
                        stringResource(R.string.mode_macro_selected_fmt, it.name, it.contacts.size)
                    },
                )
                val maxCapContacts = caps?.maxConcurrentContacts ?: 0
                val humStatus = stringResource(
                    if (cfg.humanizer.enabled) R.string.label_enabled else R.string.label_disabled,
                )
                val humPct = (cfg.humanizer.intervalDeviationFraction * 100.0).roundToInt()
                val targetPkg = (profile.targetSpec as? TargetSpec.ForegroundPackage)?.packageName

                SectionCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = Dimens.SpaceXs),
                            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXxs),
                        ) {
                            Text(
                                text = profile.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = targetPkg ?: stringResource(R.string.profiles_target_none),
                                style = KlickerTelemetryStyles.readout,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        StatusBadge(
                            label = stringResource(modeUiSpecs[cfg.mode.ordinal].nameResId),
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }

                    // Profile Safety Summary card
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = Dimens.ShapeSm,
                        border = BorderStroke(Dimens.StrokeThin, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics(mergeDescendants = true) {},
                    ) {
                        Column(
                            modifier = Modifier.padding(Dimens.SpaceSm),
                            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXxs),
                        ) {
                            Text(
                                text = stringResource(R.string.profiles_safety_summary_title),
                                style = MaterialTheme.typography.labelLarge,
                            )
                            Text(
                                text = stringResource(R.string.profiles_safety_bounds_fmt, boundsDesc),
                                style = KlickerTelemetryStyles.readout,
                            )
                            Text(
                                text = stringResource(
                                    R.string.profiles_safety_headroom_fmt,
                                    cfg.points.size,
                                    maxCapContacts,
                                ),
                                style = KlickerTelemetryStyles.readout,
                            )
                            Text(
                                text = stringResource(
                                    R.string.profiles_safety_humanizer_fmt,
                                    humStatus,
                                    cfg.humanizer.radiusPx,
                                    humPct,
                                ),
                                style = KlickerTelemetryStyles.readout,
                            )
                        }
                    }

                    if (validation is Result.Err) {
                        Text(
                            text = stringResource(
                                R.string.profiles_validation_illegal_fmt,
                                mcErrorText(validation.error),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.danger,
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                        ) {
                            // Invariant: Arming or launching a profile never auto-starts execution.
                            KlickerPrimaryButton(
                                onClick = {
                                    actionError = null
                                    draft.loadFromProfile(profile, screen)
                                    if (wiring.permissions.canDrawOverlays()) {
                                        val res = wiring.overlayController.launchSession(
                                            profile.config,
                                            screen,
                                            profile.id,
                                        )
                                        if (res is Result.Err) actionError = res.error
                                    } else {
                                        val res = wiring.armProfile(profile.id, screen)
                                        if (res is Result.Err) {
                                            actionError = res.error
                                        } else {
                                            onLoadedToModes()
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    text = stringResource(R.string.profiles_load_and_launch),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            KlickerSecondaryButton(
                                onClick = {
                                    draft.loadFromProfile(profile, screen)
                                    onLoadedToModes()
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    text = stringResource(R.string.profiles_load_btn),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                        ) {
                            KlickerSecondaryButton(
                                onClick = {
                                    actionError = null
                                    val dupName = "${profile.name} (2)".take(120)
                                    val dupId = buildSafeId("${profile.id}_copy", profiles.size + 1)
                                    when (val dup = Profile.create(dupId, dupName, profile.config, profile.targetSpec)) {
                                        is Result.Err -> actionError = dup.error
                                        is Result.Ok -> {
                                            val res = wiring.saveProfile(dup.value)
                                            if (res is Result.Err) actionError = res.error
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    text = stringResource(R.string.profiles_duplicate_btn),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            KlickerDestructiveOutlinedButton(
                                onClick = { pendingDeleteProfile = profile },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    text = stringResource(R.string.action_delete),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showImportConfirm) {
        ConfirmDestructiveDialog(
            title = stringResource(R.string.confirm_import_bundle_title),
            body = stringResource(R.string.confirm_import_bundle_body),
            onConfirm = {
                showImportConfirm = false
                onImportBundle()
            },
            onDismiss = { showImportConfirm = false },
        )
    }

    pendingDeleteProfile?.let { target ->
        ConfirmDestructiveDialog(
            title = stringResource(R.string.confirm_delete_profile_title),
            body = "${target.name}\n${stringResource(R.string.confirm_delete_profile_body)}",
            onConfirm = {
                pendingDeleteProfile = null
                actionError = null
                val res = wiring.deleteProfile(target.id)
                if (res is Result.Err) {
                    actionError = res.error
                } else {
                    onProfileDeleted?.invoke(target) {
                        val restoreRes = wiring.saveProfile(target)
                        if (restoreRes is Result.Err) actionError = restoreRes.error
                    }
                }
            },
            onDismiss = { pendingDeleteProfile = null },
        )
    }

    if (showAppPicker) {
        AlertDialog(
            onDismissRequest = { showAppPicker = false },
            shape = Dimens.ShapeLg,
            title = { Text(text = stringResource(R.string.profiles_app_picker_title)) },
            text = {
                if (queriedApps.isEmpty()) {
                    Text(text = stringResource(R.string.profiles_app_picker_empty))
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXxs),
                    ) {
                        items(queriedApps, key = { it.packageName }) { app ->
                            TextButton(
                                onClick = {
                                    packageInput = app.packageName
                                    showAppPicker = false
                                },
                                shape = Dimens.ShapeSm,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = Dimens.MinTouchTarget),
                            ) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Text(text = app.label, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        text = app.packageName,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                KlickerSecondaryButton(onClick = { showAppPicker = false }) {
                    Text(text = stringResource(R.string.action_close))
                }
            },
        )
    }
}

private fun buildBoundsSummary(
    pointsFmt: String,
    regionStr: String?,
    pathStr: String?,
    macroStr: String?,
): String = regionStr ?: pathStr ?: macroStr ?: pointsFmt

private fun buildSafeId(raw: String, suffixIndex: Int): String {
    val sb = StringBuilder()
    for (ch in raw.lowercase(Locale.ROOT)) {
        if (ch in 'a'..'z' || ch in '0'..'9' || ch == '_' || ch == '-') {
            sb.append(ch)
        } else if (ch == ' ') {
            sb.append('_')
        }
    }
    val base = sb.toString().trim('_').ifEmpty { "profile" }
    val suffix = "_${System.currentTimeMillis()}_$suffixIndex"
    return (base.take(64 - suffix.length) + suffix).take(64)
}
