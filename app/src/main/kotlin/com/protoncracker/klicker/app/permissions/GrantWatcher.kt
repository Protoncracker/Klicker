package com.protoncracker.klicker.app.permissions

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import com.protoncracker.klicker.app.diagnostics.EventRing
import com.protoncracker.klicker.backend.a11y.KlickerService
import com.protoncracker.klicker.backend.root.RootAvailability
import com.protoncracker.klicker.backend.shizuku.ShizukuAvailability
import com.protoncracker.klicker.backend.shizuku.ShizukuState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Collections
import java.util.EnumMap
import java.util.concurrent.atomic.AtomicBoolean

/** Observes platform grant and backend transitions without ever starting dispatch on regain. */
public class GrantWatcher(
    context: Context,
    private val permissions: PermissionCoordinator,
    private val onCapabilityLost: (Capability) -> Unit,
    private val onCapabilityRegained: (Capability) -> Unit = {},
    private val eventRing: EventRing? = null,
) {
    private val appContext: Context = context.applicationContext ?: context
    private val stateLock = Any()
    private val observing = AtomicBoolean(false)

    private var lastSnapshot: Map<Capability, Boolean> = readCapabilitiesMap()
    private val _capabilityFlow: MutableStateFlow<Map<Capability, Boolean>> = MutableStateFlow(lastSnapshot)
    public val capabilityFlow: StateFlow<Map<Capability, Boolean>> = _capabilityFlow.asStateFlow()

    private var settingsObserver: ContentObserver? = null

    /** Registers system observers for accessibility settings changes and polls initial capability state.
     * Inputs: none. Returns: Unit. Errors: none; failures recorded in EventRing.
     * Side effects: registers ContentObserver; idempotent. */
    public fun startObserving() {
        if (!observing.compareAndSet(false, true)) {
            return
        }
        try {
            val handler = Handler(Looper.getMainLooper())
            val observer = object : ContentObserver(handler) {
                override fun onChange(selfChange: Boolean) {
                    pollNow()
                }

                override fun onChange(selfChange: Boolean, uri: Uri?) {
                    pollNow()
                }
            }
            settingsObserver = observer
            val resolver = appContext.contentResolver
            resolver.registerContentObserver(
                Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
                false,
                observer,
            )
            resolver.registerContentObserver(
                Settings.Secure.getUriFor(Settings.Secure.ACCESSIBILITY_ENABLED),
                false,
                observer,
            )
        } catch (_: Throwable) {
            eventRing?.recordWarn("GrantWatcher", "content_observer_register_failed")
        }
        pollNow()
    }

    /** Unregisters all system observers.
     * Inputs: none. Returns: Unit. Errors: none; idempotent. */
    public fun stopObserving() {
        if (!observing.compareAndSet(true, false)) {
            return
        }
        val observer = settingsObserver
        settingsObserver = null
        if (observer != null) {
            try {
                appContext.contentResolver.unregisterContentObserver(observer)
            } catch (_: Throwable) {
                eventRing?.recordWarn("GrantWatcher", "content_observer_unregister_failed")
            }
        }
    }

    /** Polls current Capability availability, updates [capabilityFlow], and emits only edge transitions.
     * Inputs: none. Returns: Unit. Errors: none.
     * Side effects: refreshes PermissionCoordinator and invokes loss/regain callbacks outside the state lock.
     * Invariants: regained capabilities never start dispatch. */
    public fun pollNow() {
        permissions.refresh()
        val next = readCapabilitiesMap()
        val lost = ArrayList<Capability>(Capability.entries.size)
        val regained = ArrayList<Capability>(Capability.entries.size)

        synchronized(stateLock) {
            val prev = lastSnapshot
            var changed = false
            for (i in Capability.entries.indices) {
                val cap = Capability.entries[i]
                val wasAvailable = prev[cap] ?: false
                val isAvailable = next[cap] ?: false
                if (wasAvailable && !isAvailable) {
                    lost.add(cap)
                    changed = true
                } else if (!wasAvailable && isAvailable) {
                    regained.add(cap)
                    changed = true
                }
            }
            if (changed) {
                lastSnapshot = next
                _capabilityFlow.value = next
            }
        }

        for (i in lost.indices) {
            val cap = lost[i]
            try {
                onCapabilityLost(cap)
            } catch (_: Throwable) {
                eventRing?.recordError("GrantWatcher", "capability_lost_handler_threw:${cap.name}")
            }
        }
        for (i in regained.indices) {
            val cap = regained[i]
            try {
                onCapabilityRegained(cap)
            } catch (_: Throwable) {
                eventRing?.recordWarn("GrantWatcher", "capability_regained_handler_threw:${cap.name}")
            }
        }
    }

    private fun readCapabilitiesMap(): Map<Capability, Boolean> {
        val accessibilityGranted = permissions.isAccessibilityEnabled()
        val map = EnumMap<Capability, Boolean>(Capability::class.java)
        map[Capability.AccessibilityGrant] = accessibilityGranted
        map[Capability.OverlayGrant] = permissions.canDrawOverlays()
        map[Capability.NotificationPermission] = permissions.hasNotificationPermission()
        map[Capability.BatteryOptimizationExemption] = permissions.isIgnoringBatteryOptimizations()
        map[Capability.BackendRoot] = try {
            RootAvailability.isRootAvailable()
        } catch (_: Throwable) {
            false
        }
        map[Capability.BackendShizuku] = try {
            ShizukuAvailability.currentState() is ShizukuState.Authorized
        } catch (_: Throwable) {
            false
        }
        map[Capability.BackendAccessibility] = accessibilityGranted && KlickerService.current() != null
        return Collections.unmodifiableMap(map)
    }
}
