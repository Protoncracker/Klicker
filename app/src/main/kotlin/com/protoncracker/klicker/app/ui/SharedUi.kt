package com.protoncracker.klicker.app.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.WindowManager
import androidx.annotation.StringRes
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.protoncracker.klicker.R
import com.protoncracker.klicker.app.RunController
import com.protoncracker.klicker.app.RunSnapshot
import com.protoncracker.klicker.app.ui.theme.Dimens
import com.protoncracker.klicker.app.ui.theme.KlickerTelemetryStyles
import com.protoncracker.klicker.app.ui.theme.KlickerThemeTokens
import com.protoncracker.klicker.backend.BackendSelection
import com.protoncracker.klicker.model.BackendId
import com.protoncracker.klicker.model.BackendPreference
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.ConfigField
import com.protoncracker.klicker.model.ErrBackend
import com.protoncracker.klicker.model.ErrConfig
import com.protoncracker.klicker.model.ErrPermission
import com.protoncracker.klicker.model.ErrRecord
import com.protoncracker.klicker.model.ErrResilience
import com.protoncracker.klicker.model.ErrStore
import com.protoncracker.klicker.model.HumanizerConfig
import com.protoncracker.klicker.model.Macro
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Path
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.Profile
import com.protoncracker.klicker.model.Region
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.RunState
import com.protoncracker.klicker.model.Screen
import com.protoncracker.klicker.model.StepItem
import com.protoncracker.klicker.model.TargetSpec
import com.protoncracker.klicker.model.UiTargetSignature
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val NANOS_PER_MILLI: Long = 1_000_000L
private const val DEFAULT_PERIOD_MS: Long = 20L
private const val DEFAULT_CONTACT_MS: Long = 5L
private const val DEFAULT_PERIMETER_STEP_PX: Long = 40L
private const val FALLBACK_SCREEN_WIDTH: Long = 1080L
private const val FALLBACK_SCREEN_HEIGHT: Long = 1920L
private const val DISABLED_ALPHA: Float = 0.42f
private const val EXPAND_ANIM_MS: Int = 180

/** All screens hosted by MainActivity. */
public enum class AppDestination {
    Harness,
    Onboarding,
    Modes,
    Humanizer,
    Backends,
    Profiles,
    Recorder,
    Cosmetics,
    Settings,
    Diagnostics,
    Resilience,
    PointPicker,
    RegionPicker,
    PathPicker,
    Authors,
}

/** O(1) ordinal-indexed navigation title lookup. */
public val destinationTitleResIds: IntArray = intArrayOf(
    R.string.nav_harness,
    R.string.nav_onboarding,
    R.string.nav_modes,
    R.string.nav_humanizer,
    R.string.nav_backends,
    R.string.nav_profiles,
    R.string.nav_recorder,
    R.string.nav_cosmetics,
    R.string.nav_settings,
    R.string.nav_diagnostics,
    R.string.nav_resilience,
    R.string.point_picker_title,
    R.string.region_picker_title,
    R.string.path_picker_title,
    R.string.nav_authors,
)

/** Per-mode UI capability specification indexed by ClickMode.ordinal (never a when chain). */
public data class ModeUiSpec(
    public val nameResId: Int,
    public val descResId: Int,
    public val needsPoints: Boolean,
    public val singlePointOnly: Boolean,
    public val needsSchedulePerPoint: Boolean,
    public val needsRegion: Boolean,
    public val needsPath: Boolean,
    public val needsMacro: Boolean,
    public val needsPeriod: Boolean,
    public val needsContactDuration: Boolean,
    public val needsPerimeterStep: Boolean,
    public val needsSteps: Boolean = false,
)

/** Total O(1) table indexed by ClickMode.ordinal matching core-model and core-engine. */
public val modeUiSpecs: Array<ModeUiSpec> = arrayOf(
    ModeUiSpec(
        nameResId = R.string.mode_name_freerun,
        descResId = R.string.mode_desc_freerun,
        needsPoints = true,
        singlePointOnly = true,
        needsSchedulePerPoint = false,
        needsRegion = false,
        needsPath = false,
        needsMacro = false,
        needsPeriod = true,
        needsContactDuration = true,
        needsPerimeterStep = false,
    ),
    ModeUiSpec(
        nameResId = R.string.mode_name_multipoint,
        descResId = R.string.mode_desc_multipoint,
        needsPoints = true,
        singlePointOnly = false,
        needsSchedulePerPoint = true,
        needsRegion = false,
        needsPath = false,
        needsMacro = false,
        needsPeriod = true,
        needsContactDuration = true,
        needsPerimeterStep = false,
    ),
    ModeUiSpec(
        nameResId = R.string.mode_name_synchronous,
        descResId = R.string.mode_desc_synchronous,
        needsPoints = true,
        singlePointOnly = false,
        needsSchedulePerPoint = false,
        needsRegion = false,
        needsPath = false,
        needsMacro = false,
        needsPeriod = true,
        needsContactDuration = true,
        needsPerimeterStep = false,
    ),
    ModeUiSpec(
        nameResId = R.string.mode_name_longclick,
        descResId = R.string.mode_desc_longclick,
        needsPoints = true,
        singlePointOnly = true,
        needsSchedulePerPoint = false,
        needsRegion = false,
        needsPath = false,
        needsMacro = false,
        needsPeriod = true,
        needsContactDuration = true,
        needsPerimeterStep = false,
    ),
    ModeUiSpec(
        nameResId = R.string.mode_name_replay,
        descResId = R.string.mode_desc_replay,
        needsPoints = false,
        singlePointOnly = false,
        needsSchedulePerPoint = false,
        needsRegion = false,
        needsPath = false,
        needsMacro = true,
        needsPeriod = true,
        needsContactDuration = true,
        needsPerimeterStep = false,
    ),
    ModeUiSpec(
        nameResId = R.string.mode_name_slidingclick,
        descResId = R.string.mode_desc_slidingclick,
        needsPoints = false,
        singlePointOnly = false,
        needsSchedulePerPoint = false,
        needsRegion = false,
        needsPath = true,
        needsMacro = false,
        needsPeriod = true,
        needsContactDuration = true,
        needsPerimeterStep = false,
    ),
    ModeUiSpec(
        nameResId = R.string.mode_name_perimeterclick,
        descResId = R.string.mode_desc_perimeterclick,
        needsPoints = false,
        singlePointOnly = false,
        needsSchedulePerPoint = false,
        needsRegion = true,
        needsPath = false,
        needsMacro = false,
        needsPeriod = true,
        needsContactDuration = true,
        needsPerimeterStep = true,
    ),
    ModeUiSpec(
        nameResId = R.string.mode_name_regionclick,
        descResId = R.string.mode_desc_regionclick,
        needsPoints = false,
        singlePointOnly = false,
        needsSchedulePerPoint = false,
        needsRegion = true,
        needsPath = false,
        needsMacro = false,
        needsPeriod = true,
        needsContactDuration = true,
        needsPerimeterStep = false,
        needsSteps = false,
    ),
    ModeUiSpec(
        nameResId = R.string.mode_steps_name,
        descResId = R.string.mode_steps_desc,
        needsPoints = false,
        singlePointOnly = false,
        needsSchedulePerPoint = false,
        needsRegion = false,
        needsPath = false,
        needsMacro = false,
        needsPeriod = false,
        needsContactDuration = false,
        needsPerimeterStep = false,
        needsSteps = true,
    ),
)

/** O(1) ordinal-indexed string resources for BackendId. */
public val backendNameResIds: IntArray = intArrayOf(
    R.string.backend_name_a11y,
    R.string.backend_name_shizuku,
    R.string.backend_name_root,
)

/** O(1) ordinal-indexed string resources for BackendPreference. */
public val backendPrefResIds: IntArray = intArrayOf(
    R.string.backend_pref_auto,
    R.string.backend_pref_a11y,
    R.string.backend_pref_shizuku,
    R.string.backend_pref_root,
)

/** O(1) ordinal-indexed string resources for RunState. */
public val runStateLabelResIds: IntArray = intArrayOf(
    R.string.run_state_idle,
    R.string.run_state_armed,
    R.string.run_state_running,
    R.string.run_state_paused,
    R.string.run_state_stopping,
    R.string.run_state_failed,
)

/** O(1) ordinal-indexed string resources for ConfigField. */
public val configFieldResIds: IntArray = intArrayOf(
    R.string.field_screen_width,
    R.string.field_screen_height,
    R.string.field_coord_x,
    R.string.field_coord_y,
    R.string.field_region,
    R.string.field_path,
    R.string.field_radius,
    R.string.field_deviation,
    R.string.field_duration,
    R.string.field_macro,
    R.string.field_profile,
    R.string.field_target,
    R.string.field_capabilities,
)

/** Unwraps an Activity from a Compose LocalContext safely. */
public tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Reads current visible window bounds into a validated Screen without raw display-size bugs on API 30+. */
public fun currentScreen(context: Context): Screen {
    val wm = context.getSystemService(WindowManager::class.java)
    val (width, height) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
        val bounds = wm.currentWindowMetrics.bounds
        bounds.width().toLong() to bounds.height().toLong()
    } else {
        val metrics = context.resources.displayMetrics
        metrics.widthPixels.toLong() to metrics.heightPixels.toLong()
    }
    val w = maxOf(1L, width)
    val h = maxOf(1L, height)
    return when (val r = Screen.create(w, h)) {
        is Result.Ok -> r.value
        is Result.Err -> (Screen.create(FALLBACK_SCREEN_WIDTH, FALLBACK_SCREEN_HEIGHT) as Result.Ok).value
    }
}

/** Formats a probe epoch timestamp into a concise local timestamp string. */
public fun formatProbeTimestamp(epochMillis: Long): String {
    if (epochMillis <= 0L) return ""
    val formatter = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    return formatter.format(Date(epochMillis))
}

/** Maps internal snake_case error/status reason slugs to localized strings.xml entries (never leaks raw slugs). */
public fun formatReasonSlug(context: Context, reason: String): String {
    val normalized = reason.trim().lowercase(Locale.ROOT)
    val resId = when (normalized) {
        "no_backend" -> R.string.err_reason_no_backend
        "service_disabled" -> R.string.err_reason_service_disabled
        "not_armed" -> R.string.err_reason_not_armed
        "illegal_state_idle" -> R.string.err_reason_illegal_state_idle
        "invalid_config" -> R.string.err_reason_invalid_config
        "permission_revoked" -> R.string.err_reason_permission_revoked
        "dispatch_failed" -> R.string.err_reason_dispatch_failed
        "ledger_state" -> R.string.err_reason_dispatch_failed
        "not_granted" -> R.string.err_reason_not_granted
        "helper_unavailable" -> R.string.err_reason_helper_unavailable
        "cancelled", "calibration_cancelled", "calibration_interrupted" -> R.string.err_reason_cancelled
        "timeout", "calibration_timeout" -> R.string.err_reason_timeout
        "calibration_rejected", "calibration_threw", "dispatch_rejected" -> R.string.err_reason_dispatch_failed
        "calibration_not_permitted" -> R.string.err_reason_not_granted
        "overlay_emergency" -> R.string.settings_overlay_title
        "emergency_stop" -> R.string.action_emergency_stop
        "screen_off" -> R.string.err_reason_screen_off
        "volume_key" -> R.string.err_reason_volume_key
        "accessibilitygrant" -> R.string.resilience_cap_accessibility
        "overlaygrant" -> R.string.resilience_cap_overlay
        "notificationgrant" -> R.string.resilience_cap_notifications
        "batteryexemption" -> R.string.resilience_cap_battery
        "backendroot", "rootgrant" -> R.string.resilience_cap_backend_root
        "backendshizuku", "shizukugrant" -> R.string.resilience_cap_backend_shizuku
        "backendaccessibility" -> R.string.resilience_cap_backend_a11y
        else -> null
    }
    if (resId != null) return context.getString(resId)
    val isSlugOrBlank = normalized.isEmpty() ||
        normalized.contains('_') ||
        normalized.none { it.isWhitespace() }
    return if (isSlugOrBlank) {
        context.getString(R.string.err_reason_unknown)
    } else {
        reason
    }
}

/** Formats any McError leaf into a localized, actionable message using strings.xml resources. */
public fun formatMcError(context: Context, error: McError): String = when (error) {
    McError.AllocationFailed -> context.getString(R.string.err_allocation_failed)
    is ErrConfig.OutOfBounds -> {
        val fieldLabel = context.getString(configFieldResIds[error.field.ordinal])
        context.getString(R.string.err_config_out_of_bounds_fmt, fieldLabel, error.value, error.maximum)
    }
    is ErrConfig.EmptyPointSet ->
        context.getString(R.string.err_config_empty_points_fmt, error.required, error.actual)
    is ErrConfig.TooManyPoints ->
        context.getString(R.string.err_config_too_many_points_fmt, error.maximum, error.actual)
    is ErrConfig.PeriodTooSmall ->
        context.getString(R.string.err_config_period_too_small_fmt, error.minimumNanos, error.actualNanos)
    is ErrConfig.ModeMismatch -> {
        val modeLabel = context.getString(modeUiSpecs[error.mode.ordinal].nameResId)
        context.getString(R.string.err_config_mode_mismatch_fmt, modeLabel)
    }
    is ErrStore.Io ->
        context.getString(R.string.err_store_io_fmt, error.fileName, error.operation)
    is ErrStore.NoSpace ->
        context.getString(R.string.err_store_no_space_fmt, error.fileName)
    is ErrStore.Serialize ->
        context.getString(R.string.err_store_serialize_fmt, error.fileName)
    is ErrStore.BadMagic ->
        context.getString(R.string.err_store_bad_magic_fmt, error.fileName)
    is ErrStore.TruncatedFrame ->
        context.getString(R.string.err_store_truncated_fmt, error.fileName)
    is ErrStore.FutureVersion ->
        context.getString(R.string.err_store_future_version_fmt, error.fileName, error.version)
    is ErrStore.Oversize ->
        context.getString(R.string.err_store_oversize_fmt, error.fileName, error.size)
    is ErrStore.BadJson ->
        context.getString(R.string.err_store_bad_json_fmt, error.fileName, error.offset)
    is ErrStore.DuplicateKey ->
        context.getString(R.string.err_store_duplicate_key_fmt, error.fileName, error.offset)
    is ErrStore.UncertainDurability ->
        context.getString(R.string.err_store_uncertain_durability_fmt, error.fileName, error.operation)
    is ErrBackend.Unavailable ->
        context.getString(
            R.string.err_backend_unavailable_fmt,
            backendLabel(context, error.backend),
            formatReasonSlug(context, error.reason),
        )
    is ErrBackend.ProbeFailed ->
        context.getString(
            R.string.err_backend_probe_failed_fmt,
            backendLabel(context, error.backend),
            formatReasonSlug(context, error.reason),
        )
    is ErrBackend.Rejected ->
        context.getString(
            R.string.err_backend_rejected_fmt,
            backendLabelOrNone(context, error.backend),
            formatReasonSlug(context, error.reason),
        )
    is ErrBackend.Overrun ->
        context.getString(R.string.err_backend_overrun_fmt, backendLabelOrNone(context, error.backend), error.capacity)
    is ErrBackend.NotRunning ->
        context.getString(R.string.err_backend_not_running_fmt, backendLabel(context, error.backend))
    is ErrBackend.ReleaseFailed ->
        context.getString(
            R.string.err_backend_release_failed_fmt,
            backendLabel(context, error.backend),
            error.openContactIds.joinToString(","),
        )
    is ErrBackend.HelperDead ->
        context.getString(
            R.string.err_backend_helper_dead_fmt,
            error.exitCode?.toString() ?: context.getString(R.string.label_unknown),
        )
    is ErrBackend.HelperProtocol ->
        context.getString(R.string.err_backend_helper_protocol_fmt, error.code)
    is ErrBackend.LostMidRun ->
        context.getString(R.string.err_backend_lost_mid_run_fmt, backendLabel(context, error.backend))
    is ErrPermission.Denied ->
        context.getString(R.string.err_perm_denied_fmt, error.permission)
    is ErrPermission.Revoked ->
        context.getString(R.string.err_perm_revoked_fmt, error.permission)
    ErrPermission.OverlayMissing ->
        context.getString(R.string.err_perm_overlay_missing)
    ErrPermission.ServiceDisabled ->
        context.getString(R.string.err_perm_service_disabled)
    ErrRecord.Aborted ->
        context.getString(R.string.err_record_aborted)
    ErrRecord.Empty ->
        context.getString(R.string.err_record_empty)
    is ErrRecord.LimitReached ->
        context.getString(R.string.err_record_limit_reached_fmt, error.limit)
    is ErrRecord.ScreenChanged ->
        context.getString(
            R.string.err_record_screen_changed_fmt,
            error.previousWidth,
            error.previousHeight,
            error.currentWidth,
            error.currentHeight,
        )
    is ErrResilience.UncleanShutdown ->
        context.getString(
            R.string.err_resilience_unclean_fmt,
            error.profileId ?: context.getString(R.string.status_unclean_shutdown_unknown),
        )
    is ErrResilience.BootRestoreFailed ->
        context.getString(R.string.err_resilience_boot_failed_fmt, error.operation)
    is ErrResilience.CapabilityLost ->
        context.getString(R.string.err_resilience_capability_lost_fmt, error.capabilityId)
}

private fun backendLabel(context: Context, id: BackendId): String =
    context.getString(backendNameResIds[id.ordinal])

private fun backendLabelOrNone(context: Context, id: BackendId?): String =
    if (id == null) context.getString(R.string.label_none) else backendLabel(context, id)

@Composable
public fun mcErrorText(error: McError): String = formatMcError(LocalContext.current, error)

/** Built-in mode presets (100% free across all builds). */
public enum class ModePreset {
    ReadingAutoScroller,
    HoldToCharge,
    MultiZoneSweep,
    BurstTapper,
}

/** Editable draft representation of a single sequential step for ClickMode.Steps. */
public data class DraftStep(
    public val x: Int,
    public val y: Int,
    public val waitBeforeMsText: String = "500",
    public val holdMsText: String = "10",
    public val smartTarget: UiTargetSignature? = null,
)

/** Shared editable draft state for configuring a RunConfig across screens and pickers. */
@Stable
public class DraftRunConfigState(initialScreen: Screen) {
    public var mode: ClickMode by mutableStateOf(ClickMode.FreeRun)
    public var points: List<Point> by mutableStateOf(
        listOf(Point(initialScreen.width / 2, initialScreen.height / 2)),
    )
    public var pointsScreen: Screen by mutableStateOf(initialScreen)
    public var region: Region? by mutableStateOf(null)
    public var path: Path? by mutableStateOf(null)
    public var macro: Macro? by mutableStateOf(null)
    public var periodMsText: String by mutableStateOf(DEFAULT_PERIOD_MS.toString())
    public var contactDurationMsText: String by mutableStateOf(DEFAULT_CONTACT_MS.toString())
    public var perimeterStepPxText: String by mutableStateOf(DEFAULT_PERIMETER_STEP_PX.toString())
    public var pointPeriodsMsText: List<String> by mutableStateOf(emptyList())
    public var pointPhasesMsText: List<String> by mutableStateOf(emptyList())
    public var humanizer: HumanizerConfig by mutableStateOf(HumanizerConfig())
    public var loopForever: Boolean by mutableStateOf(true)
    public var repeatCountText: String by mutableStateOf("1")
    public var smartStepsEnabled: Boolean by mutableStateOf(true)
    public val steps: MutableList<DraftStep> = mutableStateListOf()
    public var loadedProfileId: String? by mutableStateOf(null)
    public var loadedProfileName: String? by mutableStateOf(null)
    public var loadedTargetSpec: TargetSpec? by mutableStateOf(null)
    public var activePreset: ModePreset? by mutableStateOf(null)

    /** Replaces points and records the screen dimensions at pick time. */
    public fun updatePoints(newPoints: List<Point>, pickedAt: Screen) {
        points = newPoints
        pointsScreen = pickedAt
        if (mode == ClickMode.Multipoint) {
            syncMultipointSchedules(newPoints.size)
        }
    }

    /** Ensures Multipoint per-point period/phase lists match the current point count. */
    public fun syncMultipointSchedules(size: Int) {
        val basePeriod = periodMsText.ifBlank { DEFAULT_PERIOD_MS.toString() }
        val nextPeriods = ArrayList<String>(size)
        val nextPhases = ArrayList<String>(size)
        for (i in 0 until size) {
            nextPeriods.add(pointPeriodsMsText.getOrNull(i) ?: basePeriod)
            nextPhases.add(pointPhasesMsText.getOrNull(i) ?: "0")
        }
        pointPeriodsMsText = nextPeriods
        pointPhasesMsText = nextPhases
    }

    /** Updates one Multipoint point period string in milliseconds. */
    public fun updatePointPeriod(index: Int, value: String) {
        if (index !in pointPeriodsMsText.indices) return
        val copy = ArrayList(pointPeriodsMsText)
        copy[index] = value
        pointPeriodsMsText = copy
    }

    /** Updates one Multipoint point phase offset string in milliseconds. */
    public fun updatePointPhase(index: Int, value: String) {
        if (index !in pointPhasesMsText.indices) return
        val copy = ArrayList(pointPhasesMsText)
        copy[index] = value
        pointPhasesMsText = copy
    }

    /** Applies one of the free built-in mode presets against current screen dimensions. */
    public fun applyPreset(preset: ModePreset, screen: Screen) {
        activePreset = preset
        val w = screen.width
        val h = screen.height
        when (preset) {
            ModePreset.ReadingAutoScroller -> {
                mode = ClickMode.SlidingClick
                val p1 = Point((w * 0.5).toInt(), (h * 0.75).toInt().coerceAtMost(h - 1))
                val p2 = Point((w * 0.5).toInt(), (h * 0.30).toInt().coerceAtLeast(0))
                val builtPath = Path.create(listOf(p1, p2), screen)
                if (builtPath is Result.Ok) path = builtPath.value
                periodMsText = "3000"
                contactDurationMsText = "450"
            }
            ModePreset.HoldToCharge -> {
                mode = ClickMode.LongClick
                points = listOf(Point(w / 2, h / 2))
                pointsScreen = screen
                periodMsText = "100"
                contactDurationMsText = "5000"
            }
            ModePreset.MultiZoneSweep -> {
                mode = ClickMode.Multipoint
                val zonePoints = listOf(
                    Point((w * 0.25).toInt(), (h * 0.35).toInt()),
                    Point((w * 0.75).toInt(), (h * 0.35).toInt()),
                    Point((w * 0.50).toInt(), (h * 0.65).toInt()),
                )
                points = zonePoints
                pointsScreen = screen
                periodMsText = "250"
                contactDurationMsText = "15"
                pointPeriodsMsText = listOf("250", "350", "500")
                pointPhasesMsText = listOf("0", "60", "120")
            }
            ModePreset.BurstTapper -> {
                mode = ClickMode.FreeRun
                points = listOf(Point(w / 2, h / 2))
                pointsScreen = screen
                periodMsText = "20"
                contactDurationMsText = "5"
            }
        }
    }

    /** Syncs draft fields from an active/armed [RunConfig] without clearing loaded profile metadata. */
    public fun syncFromConfig(cfg: RunConfig, screen: Screen) {
        mode = cfg.mode
        points = cfg.points
        pointsScreen = screen
        region = cfg.region
        path = cfg.path
        macro = cfg.macro
        periodMsText = (cfg.periodNanos / NANOS_PER_MILLI).coerceAtLeast(0L).toString()
        contactDurationMsText = (cfg.contactDurationNanos / NANOS_PER_MILLI).coerceAtLeast(0L).toString()
        perimeterStepPxText = cfg.perimeterStepPx.toString()
        pointPeriodsMsText = cfg.pointPeriodsNanos.map { (it / NANOS_PER_MILLI).toString() }
        pointPhasesMsText = cfg.pointPhasesNanos.map { (it / NANOS_PER_MILLI).toString() }
        humanizer = cfg.humanizer
        val isLoopingForever = cfg.repeatCount == -1 ||
            (cfg.repeatCount == 0 && cfg.mode != ClickMode.Replay && cfg.mode != ClickMode.Steps)
        loopForever = isLoopingForever
        repeatCountText = if (cfg.repeatCount > 0) cfg.repeatCount.toString() else "1"
        smartStepsEnabled = cfg.smartStepsEnabled
        steps.clear()
        cfg.steps.forEach { step ->
            steps.add(
                DraftStep(
                    x = step.x,
                    y = step.y,
                    waitBeforeMsText = (step.waitBeforeNanos / NANOS_PER_MILLI).coerceAtLeast(0L).toString(),
                    holdMsText = (step.holdDurationNanos / NANOS_PER_MILLI).coerceAtLeast(0L).toString(),
                    smartTarget = step.smartTarget,
                ),
            )
        }
    }

    /** Alias for [syncFromConfig] to populate draft fields from an existing [RunConfig]. */
    public fun applyRunConfig(cfg: RunConfig, screen: Screen) {
        syncFromConfig(cfg, screen)
    }

    /** Loads an existing Profile's exact configuration without clamping or mutating invalid fields. */
    public fun loadFromProfile(profile: Profile, screen: Screen) {
        syncFromConfig(profile.config, screen)
        loadedProfileId = profile.id
        loadedProfileName = profile.name
        loadedTargetSpec = profile.targetSpec
        activePreset = null
    }

    /** Builds a raw RunConfig using the active mode's O(1) field specification. */
    public fun buildRunConfig(backendPreference: BackendPreference): Result<RunConfig, McError> {
        val spec = modeUiSpecs[mode.ordinal]
        val periodNanos = parseMsToNanos(periodMsText, -1L)
        val contactNanos = parseMsToNanos(contactDurationMsText, -1L)
        val stepPx = perimeterStepPxText.trim().toLongOrNull() ?: 0L

        val activePoints = if (spec.needsPoints) {
            if (spec.singlePointOnly && points.size > 1) listOf(points.first()) else points
        } else {
            emptyList()
        }
        val activePeriods = if (spec.needsSchedulePerPoint && activePoints.isNotEmpty()) {
            activePoints.indices.map { i ->
                parseMsToNanos(pointPeriodsMsText.getOrNull(i) ?: periodMsText, -1L)
            }
        } else {
            emptyList()
        }
        val activePhases = if (spec.needsSchedulePerPoint && activePoints.isNotEmpty()) {
            activePoints.indices.map { i ->
                parseMsToNanos(pointPhasesMsText.getOrNull(i) ?: "0", -1L)
            }
        } else {
            emptyList()
        }
        val resolvedRepeatCount = if (loopForever) {
            if (mode == ClickMode.Replay || mode == ClickMode.Steps) -1 else 0
        } else {
            repeatCountText.trim().toIntOrNull()?.takeIf { it > 0 } ?: -2
        }
        val activeSteps = if (spec.needsSteps) {
            steps.map { step ->
                StepItem(
                    x = step.x,
                    y = step.y,
                    waitBeforeNanos = parseMsToNanos(step.waitBeforeMsText, -1L),
                    holdDurationNanos = parseMsToNanos(step.holdMsText, -1L),
                    smartTarget = if (smartStepsEnabled) step.smartTarget else null,
                )
            }
        } else {
            emptyList()
        }

        return RunConfig.create(
            mode = mode,
            points = activePoints,
            region = if (spec.needsRegion) region else null,
            path = if (spec.needsPath) path else null,
            macro = if (spec.needsMacro) macro else null,
            periodNanos = periodNanos,
            contactDurationNanos = contactNanos,
            humanizer = humanizer,
            backendPreference = backendPreference,
            pointPeriodsNanos = activePeriods,
            pointPhasesNanos = activePhases,
            perimeterStepPx = if (spec.needsPerimeterStep) stepPx else 1L,
            repeatCount = resolvedRepeatCount,
            steps = activeSteps,
            smartStepsEnabled = smartStepsEnabled,
        )
    }

    /** Alias for [buildRunConfig]. */
    public fun toRunConfig(backendPreference: BackendPreference): Result<RunConfig, McError> =
        buildRunConfig(backendPreference)

    /** Validates this draft against capabilities and screen, returning proof or the typed McError. */
    public fun validate(
        capabilities: Capabilities?,
        screen: Screen,
        backendPreference: BackendPreference,
    ): Result<com.protoncracker.klicker.model.Validated<RunConfig>, McError> {
        if (capabilities == null) {
            return Result.Err(ErrBackend.Unavailable(BackendId.Accessibility, "no_backend"))
        }
        val built = when (val r = buildRunConfig(backendPreference)) {
            is Result.Err -> return r
            is Result.Ok -> r.value
        }
        return built.validate(capabilities, screen)
    }

    private fun parseMsToNanos(raw: String, invalidValue: Long): Long {
        val ms = raw.trim().toLongOrNull() ?: return invalidValue
        if (ms < 0L || ms > Long.MAX_VALUE / NANOS_PER_MILLI) return invalidValue
        return ms * NANOS_PER_MILLI
    }
}

/** Crisp Canvas-drawn vector icons with zero external icon-pack dependencies. */
public enum class KlickerIconKind {
    Harness,
    Onboarding,
    Modes,
    Humanizer,
    Backends,
    Profiles,
    Recorder,
    Cosmetics,
    Settings,
    Diagnostics,
    Resilience,
    More,
    EmergencyStop,
    Back,
    Delete,
    MoveUp,
    MoveDown,
    Menu,
    ThemeCycle,
    Play,
    Pause,
    Stop,
    Check,
    Warning,
    Error,
    Idle,
    Clear,
    Plus,
    Minus,
    Eye,
    EyeOff,
    Sliders,
    Close,
    Steps,
    Authors,
}

@Composable
public fun KlickerIcon(
    kind: KlickerIconKind,
    tint: Color,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp = Dimens.IconMd,
) {
    val semModifier = if (contentDescription != null) {
        modifier.size(size).semantics {
            this.contentDescription = contentDescription
        }
    } else {
        modifier.size(size)
    }
    Canvas(modifier = semModifier) {
        val w = this.size.width
        val h = this.size.height
        val stroke = Stroke(width = w * 0.10f, cap = StrokeCap.Round)
        when (kind) {
            KlickerIconKind.Harness -> {
                drawCircle(tint, radius = w * 0.36f, style = stroke)
                drawCircle(tint, radius = w * 0.10f)
                drawLine(tint, Offset(w * 0.5f, h * 0.05f), Offset(w * 0.5f, h * 0.24f), strokeWidth = w * 0.09f)
                drawLine(tint, Offset(w * 0.5f, h * 0.76f), Offset(w * 0.5f, h * 0.95f), strokeWidth = w * 0.09f)
                drawLine(tint, Offset(w * 0.05f, h * 0.5f), Offset(w * 0.24f, h * 0.5f), strokeWidth = w * 0.09f)
                drawLine(tint, Offset(w * 0.76f, h * 0.5f), Offset(w * 0.95f, h * 0.5f), strokeWidth = w * 0.09f)
            }
            KlickerIconKind.Onboarding -> {
                drawCircle(tint, radius = w * 0.40f, style = stroke)
                drawLine(tint, Offset(w * 0.28f, h * 0.52f), Offset(w * 0.44f, h * 0.68f), strokeWidth = w * 0.11f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.44f, h * 0.68f), Offset(w * 0.74f, h * 0.34f), strokeWidth = w * 0.11f, cap = StrokeCap.Round)
            }
            KlickerIconKind.Modes -> {
                val cell = w * 0.32f
                drawRoundRect(tint, Offset(w * 0.12f, h * 0.12f), Size(cell, cell), CornerRadius(w * 0.06f), style = stroke)
                drawRoundRect(tint, Offset(w * 0.56f, h * 0.12f), Size(cell, cell), CornerRadius(w * 0.06f), style = stroke)
                drawRoundRect(tint, Offset(w * 0.12f, h * 0.56f), Size(cell, cell), CornerRadius(w * 0.06f), style = stroke)
                drawRoundRect(tint, Offset(w * 0.56f, h * 0.56f), Size(cell, cell), CornerRadius(w * 0.06f), style = stroke)
            }
            KlickerIconKind.Humanizer -> {
                drawCircle(tint, radius = w * 0.10f, center = Offset(w * 0.25f, h * 0.32f))
                drawCircle(tint, radius = w * 0.12f, center = Offset(w * 0.68f, h * 0.28f))
                drawCircle(tint, radius = w * 0.09f, center = Offset(w * 0.50f, h * 0.56f))
                drawCircle(tint, radius = w * 0.11f, center = Offset(w * 0.30f, h * 0.74f))
                drawCircle(tint, radius = w * 0.10f, center = Offset(w * 0.76f, h * 0.72f))
            }
            KlickerIconKind.Backends -> {
                drawRoundRect(tint, Offset(w * 0.14f, h * 0.16f), Size(w * 0.72f, h * 0.22f), CornerRadius(w * 0.05f), style = stroke)
                drawRoundRect(tint, Offset(w * 0.14f, h * 0.44f), Size(w * 0.72f, h * 0.22f), CornerRadius(w * 0.05f), style = stroke)
                drawLine(tint, Offset(w * 0.26f, h * 0.80f), Offset(w * 0.74f, h * 0.80f), strokeWidth = w * 0.10f, cap = StrokeCap.Round)
            }
            KlickerIconKind.Profiles -> {
                drawRoundRect(tint, Offset(w * 0.16f, h * 0.16f), Size(w * 0.68f, h * 0.68f), CornerRadius(w * 0.08f), style = stroke)
                drawLine(tint, Offset(w * 0.30f, h * 0.38f), Offset(w * 0.70f, h * 0.38f), strokeWidth = w * 0.09f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.30f, h * 0.58f), Offset(w * 0.60f, h * 0.58f), strokeWidth = w * 0.09f, cap = StrokeCap.Round)
            }
            KlickerIconKind.Recorder -> {
                drawCircle(tint, radius = w * 0.38f, style = stroke)
                drawCircle(tint, radius = w * 0.19f)
            }
            KlickerIconKind.Cosmetics -> {
                drawCircle(tint, radius = w * 0.38f, style = stroke)
                drawCircle(tint, radius = w * 0.10f, center = Offset(w * 0.38f, h * 0.40f))
                drawCircle(tint, radius = w * 0.10f, center = Offset(w * 0.62f, h * 0.40f))
                drawCircle(tint, radius = w * 0.10f, center = Offset(w * 0.50f, h * 0.64f))
            }
            KlickerIconKind.Settings -> {
                drawCircle(tint, radius = w * 0.24f, style = stroke)
                drawLine(tint, Offset(w * 0.50f, h * 0.08f), Offset(w * 0.50f, h * 0.22f), strokeWidth = w * 0.10f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.50f, h * 0.78f), Offset(w * 0.50f, h * 0.92f), strokeWidth = w * 0.10f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.08f, h * 0.50f), Offset(w * 0.22f, h * 0.50f), strokeWidth = w * 0.10f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.78f, h * 0.50f), Offset(w * 0.92f, h * 0.50f), strokeWidth = w * 0.10f, cap = StrokeCap.Round)
            }
            KlickerIconKind.Diagnostics -> {
                drawLine(tint, Offset(w * 0.10f, h * 0.55f), Offset(w * 0.32f, h * 0.55f), strokeWidth = w * 0.10f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.32f, h * 0.55f), Offset(w * 0.44f, h * 0.24f), strokeWidth = w * 0.10f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.44f, h * 0.24f), Offset(w * 0.58f, h * 0.76f), strokeWidth = w * 0.10f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.58f, h * 0.76f), Offset(w * 0.70f, h * 0.50f), strokeWidth = w * 0.10f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.70f, h * 0.50f), Offset(w * 0.90f, h * 0.50f), strokeWidth = w * 0.10f, cap = StrokeCap.Round)
            }
            KlickerIconKind.Resilience -> {
                val p = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.50f, h * 0.12f)
                    lineTo(w * 0.84f, h * 0.26f)
                    lineTo(w * 0.80f, h * 0.62f)
                    lineTo(w * 0.50f, h * 0.88f)
                    lineTo(w * 0.20f, h * 0.62f)
                    lineTo(w * 0.16f, h * 0.26f)
                    close()
                }
                drawPath(p, tint, style = stroke)
            }
            KlickerIconKind.More -> {
                drawCircle(tint, radius = w * 0.09f, center = Offset(w * 0.22f, h * 0.50f))
                drawCircle(tint, radius = w * 0.09f, center = Offset(w * 0.50f, h * 0.50f))
                drawCircle(tint, radius = w * 0.09f, center = Offset(w * 0.78f, h * 0.50f))
            }
            KlickerIconKind.EmergencyStop -> {
                val oct = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.34f, h * 0.10f)
                    lineTo(w * 0.66f, h * 0.10f)
                    lineTo(w * 0.90f, h * 0.34f)
                    lineTo(w * 0.90f, h * 0.66f)
                    lineTo(w * 0.66f, h * 0.90f)
                    lineTo(w * 0.34f, h * 0.90f)
                    lineTo(w * 0.10f, h * 0.66f)
                    lineTo(w * 0.10f, h * 0.34f)
                    close()
                }
                drawPath(oct, tint, style = stroke)
                drawRect(tint, topLeft = Offset(w * 0.34f, h * 0.34f), size = Size(w * 0.32f, h * 0.32f))
            }
            KlickerIconKind.Back -> {
                drawLine(tint, Offset(w * 0.78f, h * 0.50f), Offset(w * 0.22f, h * 0.50f), strokeWidth = w * 0.11f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.44f, h * 0.26f), Offset(w * 0.22f, h * 0.50f), strokeWidth = w * 0.11f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.44f, h * 0.74f), Offset(w * 0.22f, h * 0.50f), strokeWidth = w * 0.11f, cap = StrokeCap.Round)
            }
            KlickerIconKind.Delete -> {
                drawLine(tint, Offset(w * 0.24f, h * 0.28f), Offset(w * 0.76f, h * 0.28f), strokeWidth = w * 0.10f, cap = StrokeCap.Round)
                drawRoundRect(tint, Offset(w * 0.28f, h * 0.28f), Size(w * 0.44f, h * 0.54f), CornerRadius(w * 0.06f), style = stroke)
                drawLine(tint, Offset(w * 0.40f, h * 0.16f), Offset(w * 0.60f, h * 0.16f), strokeWidth = w * 0.10f, cap = StrokeCap.Round)
            }
            KlickerIconKind.MoveUp -> {
                drawLine(tint, Offset(w * 0.50f, h * 0.78f), Offset(w * 0.50f, h * 0.24f), strokeWidth = w * 0.11f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.26f, h * 0.48f), Offset(w * 0.50f, h * 0.24f), strokeWidth = w * 0.11f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.74f, h * 0.48f), Offset(w * 0.50f, h * 0.24f), strokeWidth = w * 0.11f, cap = StrokeCap.Round)
            }
            KlickerIconKind.MoveDown -> {
                drawLine(tint, Offset(w * 0.50f, h * 0.22f), Offset(w * 0.50f, h * 0.76f), strokeWidth = w * 0.11f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.26f, h * 0.52f), Offset(w * 0.50f, h * 0.76f), strokeWidth = w * 0.11f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.74f, h * 0.52f), Offset(w * 0.50f, h * 0.76f), strokeWidth = w * 0.11f, cap = StrokeCap.Round)
            }
            KlickerIconKind.Menu -> {
                drawLine(tint, Offset(w * 0.16f, h * 0.28f), Offset(w * 0.84f, h * 0.28f), strokeWidth = w * 0.11f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.16f, h * 0.50f), Offset(w * 0.84f, h * 0.50f), strokeWidth = w * 0.11f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.16f, h * 0.72f), Offset(w * 0.84f, h * 0.72f), strokeWidth = w * 0.11f, cap = StrokeCap.Round)
            }
            KlickerIconKind.ThemeCycle -> {
                drawCircle(tint, radius = w * 0.36f, style = stroke)
                drawArc(
                    color = tint,
                    startAngle = -90f,
                    sweepAngle = 180f,
                    useCenter = true,
                    topLeft = Offset(w * 0.14f, h * 0.14f),
                    size = Size(w * 0.72f, h * 0.72f),
                )
            }
            KlickerIconKind.Play -> {
                val tri = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.28f, h * 0.20f)
                    lineTo(w * 0.80f, h * 0.50f)
                    lineTo(w * 0.28f, h * 0.80f)
                    close()
                }
                drawPath(tri, tint)
            }
            KlickerIconKind.Pause -> {
                drawRoundRect(tint, Offset(w * 0.24f, h * 0.22f), Size(w * 0.18f, h * 0.56f), CornerRadius(w * 0.04f))
                drawRoundRect(tint, Offset(w * 0.58f, h * 0.22f), Size(w * 0.18f, h * 0.56f), CornerRadius(w * 0.04f))
            }
            KlickerIconKind.Stop -> {
                drawRoundRect(tint, Offset(w * 0.24f, h * 0.24f), Size(w * 0.52f, h * 0.52f), CornerRadius(w * 0.08f))
            }
            KlickerIconKind.Check -> {
                drawLine(tint, Offset(w * 0.20f, h * 0.52f), Offset(w * 0.42f, h * 0.74f), strokeWidth = w * 0.12f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.42f, h * 0.74f), Offset(w * 0.80f, h * 0.28f), strokeWidth = w * 0.12f, cap = StrokeCap.Round)
            }
            KlickerIconKind.Warning -> {
                val tri = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.50f, h * 0.14f)
                    lineTo(w * 0.86f, h * 0.82f)
                    lineTo(w * 0.14f, h * 0.82f)
                    close()
                }
                drawPath(tri, tint, style = stroke)
                drawLine(tint, Offset(w * 0.50f, h * 0.38f), Offset(w * 0.50f, h * 0.58f), strokeWidth = w * 0.10f, cap = StrokeCap.Round)
                drawCircle(tint, radius = w * 0.055f, center = Offset(w * 0.50f, h * 0.71f))
            }
            KlickerIconKind.Error -> {
                drawCircle(tint, radius = w * 0.38f, style = stroke)
                drawLine(tint, Offset(w * 0.34f, h * 0.34f), Offset(w * 0.66f, h * 0.66f), strokeWidth = w * 0.10f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.66f, h * 0.34f), Offset(w * 0.34f, h * 0.66f), strokeWidth = w * 0.10f, cap = StrokeCap.Round)
            }
            KlickerIconKind.Idle -> {
                drawCircle(tint, radius = w * 0.34f, style = stroke)
                drawCircle(tint, radius = w * 0.10f)
            }
            KlickerIconKind.Clear -> {
                drawLine(tint, Offset(w * 0.26f, h * 0.26f), Offset(w * 0.74f, h * 0.74f), strokeWidth = w * 0.11f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.74f, h * 0.26f), Offset(w * 0.26f, h * 0.74f), strokeWidth = w * 0.11f, cap = StrokeCap.Round)
            }
            KlickerIconKind.Plus -> {
                drawLine(tint, Offset(w * 0.50f, h * 0.22f), Offset(w * 0.50f, h * 0.78f), strokeWidth = w * 0.11f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.22f, h * 0.50f), Offset(w * 0.78f, h * 0.50f), strokeWidth = w * 0.11f, cap = StrokeCap.Round)
            }
            KlickerIconKind.Minus -> {
                drawLine(tint, Offset(w * 0.22f, h * 0.50f), Offset(w * 0.78f, h * 0.50f), strokeWidth = w * 0.11f, cap = StrokeCap.Round)
            }
            KlickerIconKind.Eye -> {
                val eye = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.12f, h * 0.50f)
                    quadraticTo(w * 0.50f, h * 0.18f, w * 0.88f, h * 0.50f)
                    quadraticTo(w * 0.50f, h * 0.82f, w * 0.12f, h * 0.50f)
                    close()
                }
                drawPath(eye, tint, style = stroke)
                drawCircle(tint, radius = w * 0.12f, center = Offset(w * 0.50f, h * 0.50f))
            }
            KlickerIconKind.EyeOff -> {
                val eye = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.12f, h * 0.50f)
                    quadraticTo(w * 0.50f, h * 0.18f, w * 0.88f, h * 0.50f)
                    quadraticTo(w * 0.50f, h * 0.82f, w * 0.12f, h * 0.50f)
                    close()
                }
                drawPath(eye, tint, style = stroke)
                drawCircle(tint, radius = w * 0.10f, center = Offset(w * 0.50f, h * 0.50f))
                drawLine(tint, Offset(w * 0.18f, h * 0.82f), Offset(w * 0.82f, h * 0.18f), strokeWidth = w * 0.11f, cap = StrokeCap.Round)
            }
            KlickerIconKind.Sliders -> {
                drawLine(tint, Offset(w * 0.14f, h * 0.26f), Offset(w * 0.86f, h * 0.26f), strokeWidth = w * 0.09f, cap = StrokeCap.Round)
                drawCircle(tint, radius = w * 0.10f, center = Offset(w * 0.34f, h * 0.26f))
                drawLine(tint, Offset(w * 0.14f, h * 0.50f), Offset(w * 0.86f, h * 0.50f), strokeWidth = w * 0.09f, cap = StrokeCap.Round)
                drawCircle(tint, radius = w * 0.10f, center = Offset(w * 0.68f, h * 0.50f))
                drawLine(tint, Offset(w * 0.14f, h * 0.74f), Offset(w * 0.86f, h * 0.74f), strokeWidth = w * 0.09f, cap = StrokeCap.Round)
                drawCircle(tint, radius = w * 0.10f, center = Offset(w * 0.42f, h * 0.74f))
            }
            KlickerIconKind.Close -> {
                drawLine(tint, Offset(w * 0.24f, h * 0.24f), Offset(w * 0.76f, h * 0.76f), strokeWidth = w * 0.11f, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.76f, h * 0.24f), Offset(w * 0.24f, h * 0.76f), strokeWidth = w * 0.11f, cap = StrokeCap.Round)
            }
            KlickerIconKind.Steps -> {
                drawCircle(tint, radius = w * 0.08f, center = Offset(w * 0.22f, h * 0.28f))
                drawLine(tint, Offset(w * 0.40f, h * 0.28f), Offset(w * 0.84f, h * 0.28f), strokeWidth = w * 0.10f, cap = StrokeCap.Round)
                drawCircle(tint, radius = w * 0.08f, center = Offset(w * 0.22f, h * 0.50f))
                drawLine(tint, Offset(w * 0.40f, h * 0.50f), Offset(w * 0.84f, h * 0.50f), strokeWidth = w * 0.10f, cap = StrokeCap.Round)
                drawCircle(tint, radius = w * 0.08f, center = Offset(w * 0.22f, h * 0.72f))
                drawLine(tint, Offset(w * 0.40f, h * 0.72f), Offset(w * 0.84f, h * 0.72f), strokeWidth = w * 0.10f, cap = StrokeCap.Round)
            }
            KlickerIconKind.Authors -> {
                val heart = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.50f, h * 0.82f)
                    cubicTo(w * 0.16f, h * 0.60f, w * 0.12f, h * 0.30f, w * 0.32f, h * 0.22f)
                    cubicTo(w * 0.42f, h * 0.18f, w * 0.48f, h * 0.26f, w * 0.50f, h * 0.32f)
                    cubicTo(w * 0.52f, h * 0.26f, w * 0.58f, h * 0.18f, w * 0.68f, h * 0.22f)
                    cubicTo(w * 0.88f, h * 0.30f, w * 0.84f, h * 0.60f, w * 0.50f, h * 0.82f)
                    close()
                }
                drawPath(heart, tint, style = stroke)
            }
        }
    }
}

/** Causal expand/collapse animation modifier honoring OS reduced-motion. */
public fun Modifier.klickerExpandable(): Modifier = composed {
    if (!KlickerThemeTokens.reducedMotion) {
        animateContentSize(animationSpec = tween(durationMillis = EXPAND_ANIM_MS))
    } else {
        this
    }
}

/** Accessible status pill carrying optional semantic icon and explicit text label without generic masking. */
@Composable
public fun StatusBadge(
    label: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    iconKind: KlickerIconKind? = null,
) {
    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = Dimens.ShapeXs,
        modifier = modifier,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXxs),
            modifier = Modifier.padding(horizontal = Dimens.SpaceXs, vertical = Dimens.SpaceXxs),
        ) {
            if (iconKind != null) {
                KlickerIcon(
                    kind = iconKind,
                    tint = contentColor,
                    contentDescription = null,
                    size = Dimens.IconSm,
                )
            }
            Text(
                text = label,
                style = KlickerTelemetryStyles.badge,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Compact 56dp top bar with drawer menu, tintable brand mark, title, optional badge, and 1-tap theme cycle. */
@Composable
public fun KlickerTopBar(
    title: String,
    onOpenDrawer: () -> Unit,
    onCycleTheme: () -> Unit,
    modifier: Modifier = Modifier,
    badgeText: String? = null,
    badgeContainerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    badgeContentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onBadgeClick: (() -> Unit)? = null,
) {
    val haptics = LocalHapticFeedback.current
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .defaultMinSize(minHeight = Dimens.TopBarMinHeight)
                .padding(horizontal = Dimens.SpaceXs, vertical = Dimens.SpaceXxs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
        ) {
            IconButton(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onOpenDrawer()
                },
                modifier = Modifier.defaultMinSize(
                    minWidth = Dimens.MinTouchTarget,
                    minHeight = Dimens.MinTouchTarget,
                ),
            ) {
                KlickerIcon(
                    kind = KlickerIconKind.Menu,
                    tint = MaterialTheme.colorScheme.onSurface,
                    contentDescription = stringResource(R.string.cd_open_drawer),
                    size = Dimens.IconLg,
                )
            }
            Icon(
                painter = painterResource(R.drawable.ic_klicker_mark),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(Dimens.IconLg),
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (badgeText != null) {
                Surface(
                    shape = Dimens.ShapeXs,
                    color = badgeContainerColor,
                    contentColor = badgeContentColor,
                    modifier = Modifier
                        .widthIn(max = 128.dp)
                        .then(
                            if (onBadgeClick != null) {
                                Modifier.clickable(role = Role.Button) {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onBadgeClick()
                                }
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    Text(
                        text = badgeText,
                        style = KlickerTelemetryStyles.badge,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = Dimens.SpaceXs, vertical = Dimens.SpaceXxs),
                    )
                }
            }
            IconButton(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onCycleTheme()
                },
                modifier = Modifier.defaultMinSize(
                    minWidth = Dimens.MinTouchTarget,
                    minHeight = Dimens.MinTouchTarget,
                ),
            ) {
                KlickerIcon(
                    kind = KlickerIconKind.ThemeCycle,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    contentDescription = stringResource(R.string.cd_cycle_theme),
                    size = Dimens.IconMd,
                )
            }
        }
    }
}

/** Shared section card wrapper using ShapeMd, surfaceContainerLow, and 1dp outlineVariant border. */
@Composable
public fun SectionCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        shape = Dimens.ShapeMd,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(Dimens.StrokeThin, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.SpaceMd),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
            content = content,
        )
    }
}

/** Semantic section heading with optional subtitle and trailing action slot. */
@Composable
public fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXxs),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (trailing != null) {
            trailing()
        }
    }
}

/** Tactile primary keycap button (ShapeSm, 48dp min height, focus/pressed border, 0.42f disabled alpha). */
@Composable
public fun KlickerPrimaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    hapticType: HapticFeedbackType? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val scheme = MaterialTheme.colorScheme
    val border = when {
        !enabled -> BorderStroke(Dimens.StrokeThin, scheme.outlineVariant.copy(alpha = DISABLED_ALPHA))
        isFocused || isPressed -> BorderStroke(Dimens.StrokeMedium, scheme.onPrimaryContainer)
        else -> null
    }
    Button(
        onClick = {
            if (hapticType != null) haptics.performHapticFeedback(hapticType)
            onClick()
        },
        enabled = enabled,
        shape = Dimens.ShapeSm,
        border = border,
        interactionSource = interactionSource,
        contentPadding = PaddingValues(horizontal = Dimens.SpaceMd, vertical = Dimens.SpaceXs),
        colors = ButtonDefaults.buttonColors(
            containerColor = scheme.primary,
            contentColor = scheme.onPrimary,
            disabledContainerColor = scheme.primary.copy(alpha = DISABLED_ALPHA),
            disabledContentColor = scheme.onPrimary.copy(alpha = DISABLED_ALPHA),
        ),
        modifier = modifier.defaultMinSize(minHeight = Dimens.MinTouchTarget),
        content = content,
    )
}

/** Tactile secondary keycap button (ShapeSm, 48dp min height, focus/pressed outline highlight). */
@Composable
public fun KlickerSecondaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    hapticType: HapticFeedbackType? = HapticFeedbackType.TextHandleMove,
    content: @Composable RowScope.() -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val scheme = MaterialTheme.colorScheme
    val borderColor = when {
        !enabled -> scheme.outline.copy(alpha = DISABLED_ALPHA)
        isFocused || isPressed -> scheme.primary
        else -> scheme.outline
    }
    OutlinedButton(
        onClick = {
            if (hapticType != null) haptics.performHapticFeedback(hapticType)
            onClick()
        },
        enabled = enabled,
        shape = Dimens.ShapeSm,
        border = BorderStroke(if (isFocused || isPressed) Dimens.StrokeMedium else Dimens.StrokeThin, borderColor),
        interactionSource = interactionSource,
        contentPadding = PaddingValues(horizontal = Dimens.SpaceMd, vertical = Dimens.SpaceXs),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = scheme.onSurface,
            disabledContentColor = scheme.onSurface.copy(alpha = DISABLED_ALPHA),
        ),
        modifier = modifier.defaultMinSize(minHeight = Dimens.MinTouchTarget),
        content = content,
    )
}

/** Tactile destructive outlined button using semantic danger tokens and LongPress confirmation haptic. */
@Composable
public fun KlickerDestructiveOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    hapticType: HapticFeedbackType? = HapticFeedbackType.LongPress,
    content: @Composable RowScope.() -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val colors = KlickerThemeTokens.colors
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val borderColor = if (enabled) colors.danger else colors.danger.copy(alpha = DISABLED_ALPHA)
    OutlinedButton(
        onClick = {
            if (hapticType != null) haptics.performHapticFeedback(hapticType)
            onClick()
        },
        enabled = enabled,
        shape = Dimens.ShapeSm,
        border = BorderStroke(if (isFocused || isPressed) Dimens.StrokeMedium else Dimens.StrokeThin, borderColor),
        interactionSource = interactionSource,
        contentPadding = PaddingValues(horizontal = Dimens.SpaceMd, vertical = Dimens.SpaceXs),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = colors.danger,
            disabledContentColor = colors.danger.copy(alpha = DISABLED_ALPHA),
        ),
        modifier = modifier.defaultMinSize(minHeight = Dimens.MinTouchTarget),
        content = content,
    )
}

/**
 * Numeric input field splitting `stringResource(labelResId)` on `" ("` into a clean floating label
 * and an extracted unit chip suffix (`ms`/`px`) with tabular numerals and keyboard focus clearing.
 */
@Composable
public fun KlickerNumericField(
    value: String,
    onValueChange: (String) -> Unit,
    @StringRes labelResId: Int,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
    isError: Boolean = false,
    enabled: Boolean = true,
    imeAction: ImeAction = ImeAction.Done,
    onImeAction: (() -> Unit)? = null,
) {
    val focusManager = LocalFocusManager.current
    val fullLabel = stringResource(labelResId)
    val splitIndex = fullLabel.indexOf(" (")
    val titleText = if (splitIndex >= 0) fullLabel.substring(0, splitIndex) else fullLabel
    val unitText = if (splitIndex >= 0) {
        fullLabel.substring(splitIndex + 2).removeSuffix(")").trim()
    } else {
        null
    }
    val colors = KlickerThemeTokens.colors
    val scheme = MaterialTheme.colorScheme

    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = {
            Text(
                text = titleText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        suffix = if (!unitText.isNullOrBlank()) {
            {
                Surface(
                    shape = Dimens.ShapeXs,
                    color = scheme.surfaceContainerHigh,
                    contentColor = scheme.onSurfaceVariant,
                ) {
                    Text(
                        text = unitText,
                        style = KlickerTelemetryStyles.badge,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = Dimens.SpaceXxs, vertical = 2.dp),
                    )
                }
            }
        } else {
            null
        },
        supportingText = supportingText?.let { msg ->
            {
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        isError = isError,
        enabled = enabled,
        singleLine = true,
        shape = Dimens.ShapeSm,
        textStyle = KlickerTelemetryStyles.metricValue,
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Number,
            imeAction = imeAction,
        ),
        keyboardActions = KeyboardActions(
            onDone = {
                focusManager.clearFocus()
                onImeAction?.invoke()
            },
            onNext = { onImeAction?.invoke() },
        ),
        colors = OutlinedTextFieldDefaults.colors(
            errorBorderColor = colors.danger,
            errorLabelColor = colors.danger,
            errorSupportingTextColor = colors.danger,
        ),
        modifier = modifier.fillMaxWidth(),
    )
}

/** Centered empty-state placeholder with 48dp ShapeSm icon badge, body copy, and optional CTA. */
@Composable
public fun EmptyStateView(
    iconKind: KlickerIconKind,
    @StringRes bodyResId: Int,
    modifier: Modifier = Modifier,
    @StringRes ctaLabelResId: Int? = null,
    onCtaClick: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(Dimens.SpaceLg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
    ) {
        Surface(
            shape = Dimens.ShapeSm,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(Dimens.StrokeThin, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.size(Dimens.MinTouchTarget),
        ) {
            Box(contentAlignment = Alignment.Center) {
                KlickerIcon(
                    kind = iconKind,
                    tint = MaterialTheme.colorScheme.primary,
                    contentDescription = null,
                    size = Dimens.IconLg,
                )
            }
        }
        Text(
            text = stringResource(bodyResId),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (ctaLabelResId != null && onCtaClick != null) {
            KlickerSecondaryButton(onClick = onCtaClick) {
                Text(text = stringResource(ctaLabelResId))
            }
        }
    }
}

/** Whole-row accessible toggle row with 48dp touch floor and haptic feedback. */
@Composable
public fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = Dimens.MinTouchTarget)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = { next ->
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onCheckedChange(next)
                },
            )
            .padding(vertical = Dimens.SpaceXxs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
        )
    }
}

/** Pulse/shimmer skeleton card for active backend probing, respecting reduced-motion. */
@Composable
public fun ProbeSkeletonCard(
    modifier: Modifier = Modifier,
) {
    val reducedMotion = KlickerThemeTokens.reducedMotion
    val pulseAlpha = if (reducedMotion) {
        0.5f
    } else {
        val transition = rememberInfiniteTransition(label = "probe_skeleton")
        val animated by transition.animateFloat(
            initialValue = 0.35f,
            targetValue = 0.75f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 800),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "probe_skeleton_alpha",
        )
        animated
    }
    val barColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = pulseAlpha)
    SectionCard(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(120.dp)
                    .height(20.dp)
                    .background(barColor, Dimens.ShapeXs),
            )
            Box(
                modifier = Modifier
                    .width(72.dp)
                    .height(22.dp)
                    .background(barColor, Dimens.ShapeXs),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth(0.85f)
                .height(14.dp)
                .background(barColor, Dimens.ShapeXs),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth(0.6f)
                .height(14.dp)
                .background(barColor, Dimens.ShapeXs),
        )
    }
}

/** Destructive confirmation dialog using ShapeLg, clear consequence copy, and LongPress haptic. */
@Composable
public fun ConfirmDestructiveDialog(
    title: String,
    body: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    confirmLabel: String? = null,
    dismissLabel: String? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = Dimens.ShapeLg,
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        dismissButton = {
            KlickerSecondaryButton(onClick = onDismiss) {
                Text(text = dismissLabel ?: stringResource(R.string.action_cancel))
            }
        },
        confirmButton = {
            KlickerDestructiveOutlinedButton(onClick = onConfirm) {
                Text(text = confirmLabel ?: stringResource(R.string.action_confirm))
            }
        },
    )
}

/** Compact 2-row Active Session Banner with concise tnum telemetry and always-reachable E-STOP. */
@Composable
public fun RunControlBar(
    snapshot: RunSnapshot,
    selection: BackendSelection?,
    draft: DraftRunConfigState,
    backendPreference: BackendPreference,
    screen: Screen,
    runController: RunController,
    modifier: Modifier = Modifier,
    onDismissSession: (() -> Unit)? = null,
) {
    val colors = KlickerThemeTokens.colors
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val caps = selection?.capabilities
    val validation = draft.validate(caps, screen, backendPreference)
    val stateLabel = if (snapshot.state == RunState.Armed) {
        stringResource(R.string.status_ready_pill)
    } else {
        stringResource(runStateLabelResIds[snapshot.state.ordinal])
    }

    val (stateBg, stateFg, stateIcon) = when (snapshot.state) {
        RunState.Idle -> Triple(colors.neutralBadge, colors.onNeutralBadge, KlickerIconKind.Idle)
        RunState.Armed -> Triple(colors.activeContainer, colors.onActiveContainer, KlickerIconKind.Check)
        RunState.Running -> Triple(colors.readyContainer, colors.onReadyContainer, KlickerIconKind.Play)
        RunState.Paused -> Triple(colors.warningContainer, colors.onWarningContainer, KlickerIconKind.Pause)
        RunState.Stopping -> Triple(colors.warningContainer, colors.onWarningContainer, KlickerIconKind.Stop)
        RunState.Failed -> Triple(colors.dangerContainer, colors.onDangerContainer, KlickerIconKind.Error)
    }

    val summaryText = when {
        snapshot.state == RunState.Running ||
            snapshot.state == RunState.Paused ||
            snapshot.contactCount > 0L -> {
            String.format(LocalConfiguration.current.locales[0], "%d · %.1f/s", snapshot.contactCount, snapshot.measuredCps)
        }
        validation is Result.Ok -> {
            val ceilingText = if (caps != null) {
                stringResource(R.string.status_ceiling_fmt, caps.measuredCeilingCps)
            } else {
                stringResource(R.string.status_ceiling_unmeasured)
            }
            "${stringResource(R.string.status_config_legal)} · $ceilingText"
        }
        else -> when (val err = (validation as Result.Err).error) {
            is ErrBackend.Unavailable -> formatReasonSlug(context, err.reason)
            is ErrBackend.ProbeFailed -> formatReasonSlug(context, err.reason)
            is ErrBackend.Rejected -> formatReasonSlug(context, err.reason)
            else -> formatMcError(context, err)
        }
    }

    val summaryColor = when {
        snapshot.state == RunState.Running -> colors.ready
        validation is Result.Err -> colors.danger
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        shape = Dimens.ShapeMd,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(Dimens.StrokeThin, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.SpaceSm, vertical = Dimens.SpaceXs),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
        ) {
            // Row 1: StatusBadge + 1-line tnum telemetry/legality summary + compact mode chip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusBadge(
                    label = stateLabel,
                    containerColor = stateBg,
                    contentColor = stateFg,
                    iconKind = stateIcon,
                )
                Text(
                    text = summaryText,
                    style = KlickerTelemetryStyles.readout,
                    color = summaryColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
                Surface(
                    shape = Dimens.ShapeXs,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.primary,
                ) {
                    Text(
                        text = stringResource(modeUiSpecs[draft.mode.ordinal].nameResId),
                        style = KlickerTelemetryStyles.badge,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = Dimens.SpaceXs, vertical = Dimens.SpaceXxs),
                    )
                }
            }

            // Row 2: Single horizontal row of 48dp ShapeSm controls + trailing E-STOP (or 2 stacked rows on narrow/large-font viewports)
            val stackTransport = LocalConfiguration.current.screenWidthDp <= 380 || LocalDensity.current.fontScale >= 1.15f
            val compactEstop = snapshot.state == RunState.Armed && !stackTransport
            val transportButtons: @Composable RowScope.() -> Unit = {
                when (snapshot.state) {
                    RunState.Armed -> {
                        KlickerPrimaryButton(
                            onClick = { runController.start() },
                            hapticType = HapticFeedbackType.LongPress,
                            modifier = Modifier.weight(1f),
                        ) {
                            KlickerIcon(
                                kind = KlickerIconKind.Play,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                contentDescription = null,
                                size = Dimens.IconSm,
                            )
                            Spacer(modifier = Modifier.width(Dimens.SpaceXxs))
                            Text(
                                text = stringResource(R.string.action_start),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        KlickerSecondaryButton(
                            onClick = {
                                if (onDismissSession != null) {
                                    onDismissSession()
                                } else {
                                    runController.disarm()
                                }
                            },
                            hapticType = HapticFeedbackType.LongPress,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = stringResource(R.string.action_close_controller),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    RunState.Running -> {
                        KlickerSecondaryButton(
                            onClick = { runController.pause() },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = stringResource(R.string.action_pause),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        KlickerPrimaryButton(
                            onClick = { runController.stop() },
                            hapticType = HapticFeedbackType.LongPress,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = stringResource(R.string.action_stop),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    RunState.Paused -> {
                        KlickerPrimaryButton(
                            onClick = { runController.resume() },
                            hapticType = HapticFeedbackType.LongPress,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = stringResource(R.string.action_resume),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        KlickerSecondaryButton(
                            onClick = { runController.stop() },
                            hapticType = HapticFeedbackType.LongPress,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = stringResource(R.string.action_stop),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    RunState.Idle, RunState.Failed -> {
                        KlickerSecondaryButton(
                            onClick = {
                                if (onDismissSession != null) {
                                    onDismissSession()
                                } else {
                                    runController.disarm()
                                }
                            },
                            hapticType = HapticFeedbackType.LongPress,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = stringResource(R.string.action_close_controller),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    RunState.Stopping -> {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }

            val estopCd = stringResource(R.string.cd_emergency_stop)
            val estopButton: @Composable (Modifier) -> Unit = { btnModifier ->
                Button(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        runController.emergencyStop()
                    },
                    shape = Dimens.ShapeSm,
                    border = BorderStroke(Dimens.StrokeThin, colors.emergencyStopBorder),
                    contentPadding = PaddingValues(horizontal = Dimens.SpaceSm, vertical = Dimens.SpaceXs),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.emergencyStop,
                        contentColor = colors.onEmergencyStop,
                    ),
                    modifier = btnModifier
                        .defaultMinSize(minWidth = Dimens.MinTouchTarget, minHeight = Dimens.MinTouchTarget)
                        .semantics { contentDescription = estopCd },
                ) {
                    KlickerIcon(
                        kind = KlickerIconKind.EmergencyStop,
                        tint = colors.onEmergencyStop,
                        contentDescription = null,
                        size = Dimens.IconSm,
                    )
                    if (!compactEstop) {
                        Spacer(modifier = Modifier.width(Dimens.SpaceXxs))
                        Text(
                            text = stringResource(R.string.action_emergency_stop),
                            style = KlickerTelemetryStyles.badge,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            if (stackTransport) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                    verticalAlignment = Alignment.CenterVertically,
                    content = transportButtons,
                )
                estopButton(Modifier.fillMaxWidth())
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    transportButtons()
                    estopButton(Modifier)
                }
            }

            // Expandable error / emergency stop strip
            val hasAlert = snapshot.lastError != null || snapshot.emergencyStopReason != null
            if (hasAlert) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .klickerExpandable()
                        .semantics { liveRegion = LiveRegionMode.Assertive },
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    snapshot.lastError?.let { err ->
                        Text(
                            text = formatMcError(context, err),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.danger,
                        )
                    }
                    snapshot.emergencyStopReason?.let { reason ->
                        Text(
                            text = stringResource(
                                R.string.status_emergency_stopped_fmt,
                                formatReasonSlug(context, reason),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.warning,
                        )
                    }
                }
            }
        }
    }
}
