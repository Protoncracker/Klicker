package com.protoncracker.klicker.app.resilience

import android.content.Intent
import com.protoncracker.klicker.app.ui.PanicKeysConfig
import com.protoncracker.klicker.model.RunState
import org.junit.Assert.assertEquals
import org.junit.Test

public class HardwareSafetyGuardTest {
    @Test
    public fun screenOffStopsRunningAndDisarmsArmedWithoutTouchingIdle() {
        var state = RunState.Running
        val stops = mutableListOf<String>()
        var disarms = 0
        val guard = HardwareSafetyGuard(
            context = null,
            currentState = { state },
            onEmergencyStop = { reason -> stops.add(reason) },
            onDisarm = { disarms++ },
        )

        guard.handleBroadcastAction(Intent.ACTION_SCREEN_OFF)
        assertEquals(listOf(HardwareSafetyGuard.REASON_SCREEN_OFF), stops)
        assertEquals(0, disarms)

        state = RunState.Armed
        guard.handleBroadcastAction(Intent.ACTION_SCREEN_OFF)
        assertEquals(1, disarms)

        state = RunState.Idle
        guard.handleBroadcastAction(Intent.ACTION_SCREEN_OFF)
        assertEquals(1, stops.size)
        assertEquals(1, disarms)
    }

    @Test
    public fun volumeChangeStopsOnlyWhenRunningOrPausedAndValueChanged() {
        var state = RunState.Running
        val stops = mutableListOf<String>()
        val guard = HardwareSafetyGuard(
            context = null,
            currentState = { state },
            onEmergencyStop = { reason -> stops.add(reason) },
            onDisarm = {},
        )

        // Same volume value broadcast must not spuriously stop.
        guard.handleBroadcastAction(HardwareSafetyGuard.ACTION_VOLUME_CHANGED, prevVolume = 5, currentVolume = 5)
        assertEquals(0, stops.size)

        // Real physical volume step stops Running immediately.
        guard.handleBroadcastAction(HardwareSafetyGuard.ACTION_VOLUME_CHANGED, prevVolume = 5, currentVolume = 4)
        assertEquals(listOf(HardwareSafetyGuard.REASON_VOLUME_KEY), stops)

        // Armed/Idle states are not stopped by normal volume adjustments.
        state = RunState.Armed
        guard.handleBroadcastAction(HardwareSafetyGuard.ACTION_VOLUME_CHANGED, prevVolume = 4, currentVolume = 3)
        assertEquals(1, stops.size)
    }

    @Test
    public fun configurablePanicKeysHonorPowerVolumeUpAndVolumeDownIndependently() {
        var cfg = PanicKeysConfig(powerScreenOff = false, volumeUp = true, volumeDown = false)
        val stops = mutableListOf<String>()
        val guard = HardwareSafetyGuard(
            context = null,
            currentState = { RunState.Running },
            onEmergencyStop = { reason -> stops.add(reason) },
            onDisarm = {},
            panicKeysProvider = { cfg },
        )

        // Power disabled -> ignored
        guard.handleBroadcastAction(Intent.ACTION_SCREEN_OFF)
        // Volume Down disabled -> ignored
        guard.handleBroadcastAction(HardwareSafetyGuard.ACTION_VOLUME_CHANGED, prevVolume = 6, currentVolume = 5)
        assertEquals(0, stops.size)

        // Volume Up enabled -> triggers
        guard.handleBroadcastAction(HardwareSafetyGuard.ACTION_VOLUME_CHANGED, prevVolume = 5, currentVolume = 6)
        assertEquals(listOf(HardwareSafetyGuard.REASON_VOLUME_KEY), stops)

        // Switch to Volume Down only
        cfg = PanicKeysConfig(powerScreenOff = false, volumeUp = false, volumeDown = true)
        guard.handleBroadcastAction(HardwareSafetyGuard.ACTION_VOLUME_CHANGED, prevVolume = 5, currentVolume = 6)
        assertEquals(1, stops.size)
        guard.handleBroadcastAction(HardwareSafetyGuard.ACTION_VOLUME_CHANGED, prevVolume = 6, currentVolume = 5)
        assertEquals(2, stops.size)

        // Defensive fallback: an impossible all-false config still keeps safety active
        cfg = PanicKeysConfig(powerScreenOff = false, volumeUp = false, volumeDown = false)
        guard.handleBroadcastAction(Intent.ACTION_SCREEN_OFF)
        assertEquals(3, stops.size)
    }
}
