package com.protoncracker.klicker.app.permissions

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.protoncracker.klicker.backend.a11y.KlickerService
import com.protoncracker.klicker.model.ErrPermission
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Collections
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

public enum class GrantStatus {
    Granted,
    Denied,
    Unavailable,
}

public enum class ManufacturerFamily {
    Xiaomi,
    Samsung,
    OnePlusOppo,
    HuaweiHonor,
    Vivo,
    StockGeneric,
}

public data class LaunchableApp(
    public val packageName: String,
    public val label: String,
)

public data class PermissionSnapshot(
    public val accessibility: GrantStatus,
    public val overlay: GrantStatus,
    public val notifications: GrantStatus,
    public val batteryExemption: GrantStatus,
    public val notificationDegraded: Boolean,
)

/** Single owner of permission state, session-bounded prompt tracking, and explicit Activity settings handoffs. */
public class PermissionCoordinator(context: Context) {
    private val appContext: Context = context.applicationContext ?: context
    private val serviceComponent: ComponentName = ComponentName(appContext, KlickerService::class.java)

    private val notificationsRequested = AtomicBoolean(false)
    private val overlayRequested = AtomicBoolean(false)
    private val accessibilityRequested = AtomicBoolean(false)

    private val _snapshotFlow: MutableStateFlow<PermissionSnapshot> = MutableStateFlow(computeSnapshot())
    public val snapshotFlow: StateFlow<PermissionSnapshot> = _snapshotFlow.asStateFlow()

    /** Re-queries all platform grant states and publishes an updated PermissionSnapshot.
     * Inputs: none. Returns: Unit. Errors: none. Side effects: reads system settings/managers. */
    public fun refresh() {
        _snapshotFlow.value = computeSnapshot()
    }

    /** Returns true when KlickerService is connected or enabled in secure accessibility settings.
     * Inputs: none. Returns: Boolean. Errors: none; returns false if platform query fails. */
    public fun isAccessibilityEnabled(): Boolean {
        if (KlickerService.current() != null) {
            return true
        }
        return try {
            val resolver = appContext.contentResolver
            val enabledFlag = Settings.Secure.getInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0)
            if (enabledFlag != 1) {
                return false
            }
            val enabledServices = Settings.Secure.getString(
                resolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ) ?: return false
            val entries = enabledServices.split(':')
            for (i in entries.indices) {
                val entry = entries[i].trim()
                if (entry.isEmpty()) continue
                val parsed = ComponentName.unflattenFromString(entry)
                if (parsed != null && parsed == serviceComponent) {
                    return true
                }
            }
            false
        } catch (_: Throwable) {
            false
        }
    }

    /** Returns true when SYSTEM_ALERT_WINDOW is currently granted to this package.
     * Inputs: none. Returns: Boolean. Errors: none; returns false on platform failure. */
    public fun canDrawOverlays(): Boolean = try {
        Settings.canDrawOverlays(appContext)
    } catch (_: Throwable) {
        false
    }

    /** Returns true when notifications may be posted (POST_NOTIFICATIONS on API 33+, or channel-enabled on API 29-32).
     * Inputs: none. Returns: Boolean. Errors: none; returns false on platform failure. */
    public fun hasNotificationPermission(): Boolean = try {
        if (Build.VERSION.SDK_INT >= 33) {
            appContext.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.areNotificationsEnabled() ?: true
        }
    } catch (_: Throwable) {
        false
    }

    /** Returns true when the device reports this package is ignoring battery optimizations.
     * Inputs: none. Returns: Boolean. Errors: none; returns false if PowerManager is unavailable. */
    public fun isIgnoringBatteryOptimizations(): Boolean = try {
        val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        pm?.isIgnoringBatteryOptimizations(appContext.packageName) ?: false
    } catch (_: Throwable) {
        false
    }

    /** Classifies the device manufacturer into a known process-manager guidance family.
     * Inputs: manufacturer string (defaults to Build.MANUFACTURER).
     * Returns: ManufacturerFamily. Errors: none. Side effects: none; pure. */
    public fun manufacturerFamily(manufacturer: String = Build.MANUFACTURER): ManufacturerFamily {
        val normalized = manufacturer.trim().lowercase(Locale.ROOT)
        return when {
            normalized.contains("xiaomi") || normalized.contains("redmi") || normalized.contains("poco") ->
                ManufacturerFamily.Xiaomi
            normalized.contains("samsung") ->
                ManufacturerFamily.Samsung
            normalized.contains("oneplus") || normalized.contains("oppo") || normalized.contains("realme") ->
                ManufacturerFamily.OnePlusOppo
            normalized.contains("huawei") || normalized.contains("honor") ->
                ManufacturerFamily.HuaweiHonor
            normalized.contains("vivo") || normalized.contains("iqoo") ->
                ManufacturerFamily.Vivo
            else ->
                ManufacturerFamily.StockGeneric
        }
    }

    /** Opens system accessibility settings from an active foreground [activity].
     * Inputs: non-finishing, non-destroyed Activity.
     * Returns: Result.Ok(Unit) or ErrPermission.Denied if activity/intent is unavailable.
     * Side effects: starts system accessibility settings activity.
     * Invariants: never launches an activity from a background Context. */
    public fun openAccessibilitySettings(activity: Activity): Result<Unit, McError> {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        return launchSettingsIntent(activity, intent, "accessibility_settings_unavailable")
    }

    /** Opens system overlay permission settings for this package from an active foreground [activity].
     * Inputs: non-finishing, non-destroyed Activity.
     * Returns: Result.Ok(Unit) or ErrPermission.Denied if activity/intent is unavailable.
     * Side effects: starts system overlay settings activity.
     * Invariants: never launches an activity from a background Context. */
    public fun openOverlaySettings(activity: Activity): Result<Unit, McError> {
        val packageIntent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${appContext.packageName}"),
        )
        if (canResolve(packageIntent)) {
            return launchSettingsIntent(activity, packageIntent, "overlay_settings_unavailable")
        }
        val fallbackIntent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
        return launchSettingsIntent(activity, fallbackIntent, "overlay_settings_unavailable")
    }

    /** Opens the unrestricted battery optimization settings list from an active foreground [activity].
     * Inputs: non-finishing, non-destroyed Activity.
     * Returns: Result.Ok(Unit) or ErrPermission.Denied if activity/intent is unavailable.
     * Side effects: starts ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS (never REQUEST_IGNORE_BATTERY_OPTIMIZATIONS). */
    public fun openBatteryOptimizationSettings(activity: Activity): Result<Unit, McError> {
        val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        return launchSettingsIntent(activity, intent, "battery_settings_unavailable")
    }

    /** Returns true only when API >= 33, notification permission is missing, and it has not been requested this session.
     * Inputs: none. Returns: Boolean. Errors: none. */
    public fun shouldRequestNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT >= 33 && !hasNotificationPermission() && !notificationsRequested.get()

    /** Records that notification permission was requested during this session and refreshes snapshot.
     * Inputs: none. Returns: Unit. Errors: none. */
    public fun markNotificationsRequested() {
        notificationsRequested.set(true)
        refresh()
    }

    /** Updates session state and snapshot after a runtime notification permission prompt outcome.
     * Inputs: granted boolean. Returns: Unit. Errors: none. */
    public fun onNotificationPermissionResult(granted: Boolean) {
        notificationsRequested.set(true)
        if (!granted) {
            _snapshotFlow.value = computeSnapshot(forceNotificationDegraded = true)
            return
        }
        refresh()
    }

    /** Returns true when overlay permission is absent and has not been auto-requested this session.
     * Inputs: none. Returns: Boolean. Errors: none. */
    public fun canRequestOverlayInSession(): Boolean =
        !canDrawOverlays() && !overlayRequested.get()

    /** Records that the overlay settings handoff was prompted in this session.
     * Inputs: none. Returns: Unit. Errors: none. */
    public fun markOverlayRequested() {
        overlayRequested.set(true)
    }

    /** Returns true when accessibility is disabled and has not been auto-requested this session.
     * Inputs: none. Returns: Boolean. Errors: none. */
    public fun canRequestAccessibilityInSession(): Boolean =
        !isAccessibilityEnabled() && !accessibilityRequested.get()

    /** Records that the accessibility settings handoff was prompted in this session.
     * Inputs: none. Returns: Unit. Errors: none. */
    public fun markAccessibilityRequested() {
        accessibilityRequested.set(true)
    }

    /** Queries launcher-visible applications using declared `<queries>` without QUERY_ALL_PACKAGES.
     * Inputs: none.
     * Returns: sorted unmodifiable list of LaunchableApp, or ErrPermission.Denied / AllocationFailed.
     * Errors: Denied if package manager fails; AllocationFailed on OOM.
     * Side effects: reads PackageManager launcher intent resolution. */
    public fun queryLaunchableApps(): Result<List<LaunchableApp>, McError> = try {
        val pm = appContext.packageManager
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolveInfos = if (Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
        val seenPackages = HashSet<String>(resolveInfos.size)
        val apps = ArrayList<LaunchableApp>(resolveInfos.size)
        for (i in resolveInfos.indices) {
            val info = resolveInfos[i]
            val pkg = info.activityInfo?.packageName ?: continue
            if (pkg.isBlank() || !seenPackages.add(pkg)) continue
            val rawLabel = try {
                info.loadLabel(pm).toString()
            } catch (_: Throwable) {
                null
            }
            val label = if (rawLabel.isNullOrBlank()) pkg else rawLabel
            apps.add(LaunchableApp(packageName = pkg, label = label))
        }
        apps.sortWith(compareBy<LaunchableApp> { it.label.lowercase(Locale.ROOT) }.thenBy { it.packageName })
        Result.Ok(Collections.unmodifiableList(apps))
    } catch (_: OutOfMemoryError) {
        Result.Err(McError.AllocationFailed)
    } catch (_: Throwable) {
        Result.Err(ErrPermission.Denied("query_launchable_apps_failed"))
    }

    private fun launchSettingsIntent(
        activity: Activity,
        intent: Intent,
        failureReason: String,
    ): Result<Unit, McError> {
        if (activity.isFinishing || activity.isDestroyed) {
            return Result.Err(ErrPermission.Denied("activity_not_active"))
        }
        if (!canResolve(intent)) {
            return Result.Err(ErrPermission.Denied(failureReason))
        }
        return try {
            activity.startActivity(intent)
            Result.Ok(Unit)
        } catch (_: Throwable) {
            Result.Err(ErrPermission.Denied(failureReason))
        }
    }

    private fun canResolve(intent: Intent): Boolean = try {
        val pm = appContext.packageManager
        if (Build.VERSION.SDK_INT >= 33) {
            pm.resolveActivity(intent, PackageManager.ResolveInfoFlags.of(0L)) != null
        } else {
            @Suppress("DEPRECATION")
            pm.resolveActivity(intent, 0) != null
        }
    } catch (_: Throwable) {
        false
    }

    private fun computeSnapshot(forceNotificationDegraded: Boolean = false): PermissionSnapshot {
        val accessibility = if (isAccessibilityEnabled()) GrantStatus.Granted else GrantStatus.Denied
        val overlay = if (canDrawOverlays()) GrantStatus.Granted else GrantStatus.Denied
        val notifGranted = hasNotificationPermission()
        val notifications = if (notifGranted) GrantStatus.Granted else GrantStatus.Denied
        val battery = if (isIgnoringBatteryOptimizations()) GrantStatus.Granted else GrantStatus.Denied
        return PermissionSnapshot(
            accessibility = accessibility,
            overlay = overlay,
            notifications = notifications,
            batteryExemption = battery,
            notificationDegraded = forceNotificationDegraded || !notifGranted,
        )
    }
}
