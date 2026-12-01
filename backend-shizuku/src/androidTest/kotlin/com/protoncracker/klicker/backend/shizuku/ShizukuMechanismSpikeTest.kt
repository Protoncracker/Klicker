package com.protoncracker.klicker.backend.shizuku

import android.hardware.input.IInputManager
import android.os.Build
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper

@RunWith(AndroidJUnit4::class)
public class ShizukuMechanismSpikeTest {
    @Test public fun inputManagerInjectInputEventTransactionHoldsWhenShizukuAuthorized() {
        val state = ShizukuAvailability.currentState()
        Assume.assumeTrue(
            "SKIPPED[ShizukuMechanismSpikeTest]: Shizuku absent or unauthorized (state=$state)",
            state is ShizukuState.Authorized,
        )

        val authorized = state as ShizukuState.Authorized
        println("ShizukuMechanismSpikeTest: Build.VERSION.SDK_INT=${Build.VERSION.SDK_INT}, shizukuVersion=${authorized.version}")

        val rawBinder = SystemServiceHelper.getSystemService("input")
        assertNotNull("Expected input system service binder", rawBinder)
        val manager = IInputManager.Stub.asInterface(ShizukuBinderWrapper(rawBinder!!))
        assertNotNull("Expected IInputManager proxy", manager)

        val deviceIds = manager.inputDeviceIds
        assertNotNull("Expected non-null input device IDs", deviceIds)
        assertTrue("Expected non-empty input device IDs", deviceIds.isNotEmpty())

        val now = SystemClock.uptimeMillis()
        val properties = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                toolType = MotionEvent.TOOL_TYPE_FINGER
            },
        )
        val coords = arrayOf(
            MotionEvent.PointerCoords().apply {
                x = 1f
                y = 1f
                pressure = 1f
                size = 1f
            },
        )
        var event: MotionEvent? = null
        val injected = try {
            event = MotionEvent.obtain(
                now,
                now,
                MotionEvent.ACTION_CANCEL,
                1,
                properties,
                coords,
                0,
                0,
                1f,
                1f,
                0,
                0,
                InputDevice.SOURCE_TOUCHSCREEN,
                0,
            )
            assertNotNull("Expected pooled MotionEvent", event)
            manager.injectInputEvent(event!!, ShizukuBackend.INJECT_INPUT_EVENT_MODE_ASYNC)
        } finally {
            event?.recycle()
        }
        assertTrue("Expected IInputManager.injectInputEvent transaction to return true", injected)
    }
}
