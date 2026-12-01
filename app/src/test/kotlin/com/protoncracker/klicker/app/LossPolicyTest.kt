package com.protoncracker.klicker.app

import com.protoncracker.klicker.app.permissions.Capability
import com.protoncracker.klicker.app.permissions.LossAction
import com.protoncracker.klicker.app.permissions.LossPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

public class LossPolicyTest {
    @Test
    public fun policyCoversEveryCapabilityEntryForRunningAndIdle() {
        val entries = Capability.entries
        assertEquals(7, entries.size)
        for (cap in entries) {
            assertNotNull(LossPolicy.actionFor(cap, running = true))
            assertNotNull(LossPolicy.actionFor(cap, running = false))
        }
    }

    @Test
    public fun runningCapabilityLossesMatchSafetyContract() {
        assertEquals(LossAction.StopAndRelease, LossPolicy.actionFor(Capability.AccessibilityGrant, running = true))
        assertEquals(LossAction.StopAndRelease, LossPolicy.actionFor(Capability.OverlayGrant, running = true))
        assertEquals(LossAction.DisableFeature, LossPolicy.actionFor(Capability.NotificationPermission, running = true))
        assertEquals(LossAction.WarnOnly, LossPolicy.actionFor(Capability.BatteryOptimizationExemption, running = true))
        assertEquals(LossAction.StopAndRelease, LossPolicy.actionFor(Capability.BackendRoot, running = true))
        assertEquals(LossAction.StopAndRelease, LossPolicy.actionFor(Capability.BackendShizuku, running = true))
        assertEquals(LossAction.StopAndRelease, LossPolicy.actionFor(Capability.BackendAccessibility, running = true))
    }

    @Test
    public fun idleCapabilityLossesMatchReadinessContract() {
        assertEquals(LossAction.DisableFeature, LossPolicy.actionFor(Capability.AccessibilityGrant, running = false))
        assertEquals(LossAction.DisableFeature, LossPolicy.actionFor(Capability.OverlayGrant, running = false))
        assertEquals(LossAction.DisableFeature, LossPolicy.actionFor(Capability.NotificationPermission, running = false))
        assertEquals(LossAction.WarnOnly, LossPolicy.actionFor(Capability.BatteryOptimizationExemption, running = false))
        assertEquals(LossAction.DegradeBackend, LossPolicy.actionFor(Capability.BackendRoot, running = false))
        assertEquals(LossAction.DegradeBackend, LossPolicy.actionFor(Capability.BackendShizuku, running = false))
        assertEquals(LossAction.DegradeBackend, LossPolicy.actionFor(Capability.BackendAccessibility, running = false))
    }

    @Test
    public fun noBackendEverDegradesMidRun() {
        val backends = listOf(
            Capability.BackendRoot,
            Capability.BackendShizuku,
            Capability.BackendAccessibility,
        )
        for (backend in backends) {
            assertNotEquals(LossAction.DegradeBackend, LossPolicy.actionFor(backend, running = true))
            assertEquals(LossAction.StopAndRelease, LossPolicy.actionFor(backend, running = true))
        }
    }
}
