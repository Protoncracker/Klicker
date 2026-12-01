package com.protoncracker.klicker.app.permissions

/** Runtime capabilities whose presence or disappearance governs Klicker's readiness and active runs. */
public enum class Capability {
    AccessibilityGrant,
    OverlayGrant,
    NotificationPermission,
    BatteryOptimizationExemption,
    BackendRoot,
    BackendShizuku,
    BackendAccessibility,
}

/** Explicit action taken when a Capability is lost. */
public enum class LossAction {
    StopAndRelease,
    DegradeBackend,
    DisableFeature,
    WarnOnly,
}

/** Pure, total mapping over Capability without a default branch. */
public object LossPolicy {
    private val whenRunning: Array<LossAction> = Array(Capability.entries.size) { ordinal ->
        when (Capability.entries[ordinal]) {
            Capability.AccessibilityGrant -> LossAction.StopAndRelease
            Capability.OverlayGrant -> LossAction.StopAndRelease
            Capability.NotificationPermission -> LossAction.DisableFeature
            Capability.BatteryOptimizationExemption -> LossAction.WarnOnly
            Capability.BackendRoot -> LossAction.StopAndRelease
            Capability.BackendShizuku -> LossAction.StopAndRelease
            Capability.BackendAccessibility -> LossAction.StopAndRelease
        }
    }

    private val whenIdle: Array<LossAction> = Array(Capability.entries.size) { ordinal ->
        when (Capability.entries[ordinal]) {
            Capability.AccessibilityGrant -> LossAction.DisableFeature
            Capability.OverlayGrant -> LossAction.DisableFeature
            Capability.NotificationPermission -> LossAction.DisableFeature
            Capability.BatteryOptimizationExemption -> LossAction.WarnOnly
            Capability.BackendRoot -> LossAction.DegradeBackend
            Capability.BackendShizuku -> LossAction.DegradeBackend
            Capability.BackendAccessibility -> LossAction.DegradeBackend
        }
    }

    /** Returns the LossAction for losing [capability] given whether dispatch is currently [running].
     * Inputs: Capability enum value and running flag.
     * Returns: LossAction resolved in O(1) via ordinal table.
     * Errors: none.
     * Side effects: none; pure function.
     * Invariants: total over all Capability.entries; losing a backend or stop-control while running is always StopAndRelease.
     * Ownership/lifetime: returns enum constant. */
    public fun actionFor(capability: Capability, running: Boolean): LossAction =
        (if (running) whenRunning else whenIdle)[capability.ordinal]
}
