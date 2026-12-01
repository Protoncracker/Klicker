package com.protoncracker.klicker.app.ui

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import com.protoncracker.klicker.R
import com.protoncracker.klicker.app.Wiring
import com.protoncracker.klicker.app.recorder.CaptureOverlay
import com.protoncracker.klicker.app.ui.theme.Dimens
import com.protoncracker.klicker.app.ui.theme.KlickerTelemetryStyles
import com.protoncracker.klicker.app.ui.theme.KlickerThemeTokens
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.ErrRecord
import com.protoncracker.klicker.model.Macro
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result
import java.util.Locale

/** Macro recording and persistence screen preserving partial/unsaved captures across store failures. */
@Composable
public fun RecorderScreen(
    wiring: Wiring,
    draft: DraftRunConfigState,
    macros: List<Macro>,
    onLoadInReplay: () -> Unit,
    modifier: Modifier = Modifier,
    onMacroDeleted: ((deletedMacro: Macro, undoRestore: () -> Unit) -> Unit)? = null,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val colors = KlickerThemeTokens.colors
    val captureOverlay = remember(wiring) {
        CaptureOverlay(
            context = context.applicationContext,
            permissions = wiring.permissions,
            recorder = wiring.recorder,
            eventRing = wiring.eventRing,
        )
    }

    DisposableEffect(captureOverlay) {
        onDispose {
            if (captureOverlay.isShowingFlow.value) {
                captureOverlay.stopAndHide()
            }
        }
    }

    val overlayShowing by captureOverlay.isShowingFlow.collectAsState()
    val passthroughActive by captureOverlay.isPassthroughFlow.collectAsState()
    val liveCount by captureOverlay.capturedCountFlow.collectAsState()

    var macroNameInput by remember { mutableStateOf("") }
    var pendingCapture by remember { mutableStateOf<Macro?>(null) }
    var recorderError by remember { mutableStateOf<McError?>(null) }
    var pendingDeleteMacro by remember { mutableStateOf<Macro?>(null) }
    val defaultMacroName = stringResource(R.string.field_macro)

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Dimens.SpaceSm),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
    ) {
        SectionCard {
            SectionHeader(title = stringResource(R.string.recorder_title))

            val stateText = when {
                overlayShowing -> stringResource(R.string.recorder_state_recording_fmt, liveCount)
                pendingCapture != null -> stringResource(
                    R.string.recorder_state_captured_fmt,
                    pendingCapture!!.name,
                    pendingCapture!!.contacts.size,
                )
                else -> stringResource(R.string.recorder_state_idle)
            }
            val badgeColors = when {
                overlayShowing -> colors.activeContainer to colors.onActiveContainer
                pendingCapture != null -> colors.warningContainer to colors.onWarningContainer
                else -> colors.neutralBadge to colors.onNeutralBadge
            }
            val badgeIcon = when {
                overlayShowing -> KlickerIconKind.Recorder
                pendingCapture != null -> KlickerIconKind.Check
                else -> KlickerIconKind.Idle
            }
            val displayedSteps = when {
                overlayShowing -> liveCount
                pendingCapture != null -> pendingCapture!!.contacts.size
                else -> 0
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .klickerExpandable(),
                horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusBadge(
                    label = stateText,
                    containerColor = badgeColors.first,
                    contentColor = badgeColors.second,
                    iconKind = badgeIcon,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = displayedSteps.toString(),
                    style = KlickerTelemetryStyles.heroMetric,
                    color = if (overlayShowing) colors.active else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }

            if (overlayShowing) {
                StatusBadge(
                    label = stringResource(
                        if (passthroughActive) R.string.overlay_passthrough_on else R.string.overlay_passthrough_fallback,
                    ),
                    containerColor = if (passthroughActive) colors.readyContainer else colors.warningContainer,
                    contentColor = if (passthroughActive) colors.onReadyContainer else colors.onWarningContainer,
                    iconKind = if (passthroughActive) KlickerIconKind.Check else KlickerIconKind.Warning,
                    modifier = Modifier.klickerExpandable(),
                )
            }

            OutlinedTextField(
                value = macroNameInput,
                onValueChange = { macroNameInput = it },
                label = { Text(text = stringResource(R.string.recorder_macro_name_hint)) },
                singleLine = true,
                shape = Dimens.ShapeSm,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                trailingIcon = if (macroNameInput.isNotEmpty()) {
                    {
                        IconButton(
                            onClick = { macroNameInput = "" },
                            modifier = Modifier.defaultMinSize(
                                minWidth = Dimens.MinTouchTarget,
                                minHeight = Dimens.MinTouchTarget,
                            ),
                        ) {
                            KlickerIcon(
                                kind = KlickerIconKind.Clear,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                contentDescription = stringResource(R.string.recorder_discard_capture),
                            )
                        }
                    }
                } else {
                    null
                },
                modifier = Modifier.fillMaxWidth(),
            )

            if (!overlayShowing) {
                KlickerPrimaryButton(
                    onClick = {
                        focusManager.clearFocus()
                        recorderError = null
                        val cleanName = macroNameInput.trim().ifEmpty { defaultMacroName }
                        val macroId = buildMacroId(cleanName, macros.size + 1)
                        val startRes = captureOverlay.startCapture(macroId, cleanName) { outcome ->
                            when (outcome) {
                                is Result.Ok -> {
                                    pendingCapture = outcome.value
                                    recorderError = null
                                }
                                is Result.Err -> {
                                    recorderError = outcome.error
                                    if (outcome.error is ErrRecord.LimitReached) {
                                        val partial = wiring.recorder.consumeLastPartialMacro()
                                        if (partial != null) {
                                            pendingCapture = partial
                                        }
                                    }
                                }
                            }
                        }
                        if (startRes is Result.Err) {
                            recorderError = startRes.error
                        }
                    },
                    hapticType = HapticFeedbackType.LongPress,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(text = stringResource(R.string.recorder_start_capture))
                }
            } else {
                KlickerPrimaryButton(
                    onClick = { captureOverlay.stopAndHide() },
                    hapticType = HapticFeedbackType.LongPress,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(text = stringResource(R.string.recorder_stop_capture))
                }
            }

            if (pendingCapture != null && !overlayShowing) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                ) {
                    KlickerPrimaryButton(
                        onClick = {
                            focusManager.clearFocus()
                            recorderError = null
                            val base = pendingCapture!!
                            val targetName = macroNameInput.trim()
                            val toSave = if (targetName.isNotEmpty() && targetName != base.name) {
                                val renamed = Macro.create(
                                    id = buildMacroId(targetName, macros.size + 1),
                                    name = targetName,
                                    captureWidth = base.captureScreen.width.toLong(),
                                    captureHeight = base.captureScreen.height.toLong(),
                                    contacts = base.contacts,
                                    formatVersion = base.formatVersion,
                                )
                                when (renamed) {
                                    is Result.Err -> {
                                        recorderError = renamed.error
                                        return@KlickerPrimaryButton
                                    }
                                    is Result.Ok -> renamed.value
                                }
                            } else {
                                base
                            }
                            val saveRes = wiring.saveMacro(toSave)
                            if (saveRes is Result.Err) {
                                // Keep pendingCapture in memory so storage errors do not lose the recording
                                recorderError = saveRes.error
                            } else {
                                pendingCapture = null
                                macroNameInput = ""
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = stringResource(R.string.recorder_save_macro),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    KlickerSecondaryButton(
                        onClick = {
                            pendingCapture = null
                            recorderError = null
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = stringResource(R.string.recorder_discard_capture),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // Honest up-front disclosure of passthrough vs consuming capture
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = Dimens.ShapeSm,
                border = BorderStroke(Dimens.StrokeThin, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = stringResource(
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            R.string.recorder_limitation_passthrough
                        } else {
                            R.string.recorder_limitation_consuming
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(Dimens.SpaceSm),
                )
            }

            if (recorderError != null) {
                Text(
                    text = mcErrorText(recorderError!!),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.danger,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                )
            }
        }

        // Replay looping options when arming a recorded macro
        SectionCard {
            SectionHeader(title = stringResource(R.string.loop_section_title))
            SwitchRow(
                title = stringResource(R.string.loop_forever_label),
                checked = draft.loopForever,
                onCheckedChange = { draft.loopForever = it },
            )
            if (!draft.loopForever) {
                val loopInvalid = draft.repeatCountText.trim().toIntOrNull()?.let { it <= 0 } ?: true
                KlickerNumericField(
                    value = draft.repeatCountText,
                    onValueChange = { draft.repeatCountText = it },
                    labelResId = R.string.loop_count_label,
                    isError = loopInvalid,
                    imeAction = ImeAction.Done,
                )
            }
        }

        // Saved Macros list
        SectionCard {
            SectionHeader(title = stringResource(R.string.recorder_saved_macros_title))
            if (macros.isEmpty()) {
                EmptyStateView(
                    iconKind = KlickerIconKind.Recorder,
                    bodyResId = R.string.recorder_macros_empty,
                )
            } else {
                macros.forEach { macro ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = Dimens.ShapeSm,
                        border = BorderStroke(Dimens.StrokeThin, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(Dimens.SpaceSm),
                            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(end = Dimens.SpaceXs),
                                verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXxs),
                            ) {
                                Text(
                                    text = macro.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = stringResource(
                                        R.string.recorder_macro_meta_fmt,
                                        macro.contacts.size,
                                        macro.captureScreen.width,
                                        macro.captureScreen.height,
                                    ),
                                    style = KlickerTelemetryStyles.readout,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                            ) {
                                KlickerSecondaryButton(
                                    onClick = {
                                        draft.mode = ClickMode.Replay
                                        draft.macro = macro
                                        onLoadInReplay()
                                    },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(
                                        text = stringResource(R.string.recorder_replay_macro_btn),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                KlickerDestructiveOutlinedButton(
                                    onClick = { pendingDeleteMacro = macro },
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
    }

    pendingDeleteMacro?.let { target ->
        ConfirmDestructiveDialog(
            title = stringResource(R.string.confirm_delete_macro_title),
            body = "${target.name}\n${stringResource(R.string.confirm_delete_macro_body)}",
            onConfirm = {
                pendingDeleteMacro = null
                recorderError = null
                val delRes = wiring.deleteMacro(target.id)
                if (delRes is Result.Err) {
                    recorderError = delRes.error
                } else {
                    onMacroDeleted?.invoke(target) {
                        val restoreRes = wiring.saveMacro(target)
                        if (restoreRes is Result.Err) recorderError = restoreRes.error
                    }
                }
            },
            onDismiss = { pendingDeleteMacro = null },
        )
    }
}

private fun buildMacroId(rawName: String, suffixIndex: Int): String {
    val sb = StringBuilder()
    for (ch in rawName.lowercase(Locale.ROOT)) {
        if (ch in 'a'..'z' || ch in '0'..'9' || ch == '_' || ch == '-') {
            sb.append(ch)
        } else if (ch == ' ') {
            sb.append('_')
        }
    }
    val base = sb.toString().trim('_').ifEmpty { "macro" }
    val suffix = "_${System.currentTimeMillis()}_$suffixIndex"
    return (base.take(64 - suffix.length) + suffix).take(64)
}
