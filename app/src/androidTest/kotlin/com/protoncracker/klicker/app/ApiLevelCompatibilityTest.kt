package com.protoncracker.klicker.app

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.view.WindowManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.protoncracker.klicker.app.resilience.BootReceiver
import com.protoncracker.klicker.app.ui.currentScreen
import com.protoncracker.klicker.backend.root.RootAvailability
import com.protoncracker.klicker.backend.root.RootBackend
import com.protoncracker.klicker.model.Result
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
public class ApiLevelCompatibilityTest {
    @Test
    public fun apiLevelObligationsHoldOnCurrentDevice() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val wiring = KlickerApp.from(context).wiring
        println("API_LEVEL=${Build.VERSION.SDK_INT}")

        // API 29+: BootReceiver never launches an activity and never enters Running
        BootReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertTrue(
            wiring.runController.snapshotFlow.value.state != com.protoncracker.klicker.model.RunState.Running,
        )

        // API 30+: <queries> populates launchable apps without QUERY_ALL_PACKAGES
        val appsResult = wiring.permissions.queryLaunchableApps()
        assertTrue("Expected queryLaunchableApps Ok, got $appsResult", appsResult is Result.Ok)
        val pkgInfo = if (Build.VERSION.SDK_INT >= 33) {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        }
        val requestedPerms = pkgInfo.requestedPermissions?.toSet() ?: emptySet()
        assertFalse(requestedPerms.contains("android.permission.QUERY_ALL_PACKAGES"))
        assertFalse(requestedPerms.contains("android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"))
        assertFalse(requestedPerms.contains("android.permission.FOREGROUND_SERVICE"))

        // API 33+: notification denial sets degraded flag without crashing
        if (Build.VERSION.SDK_INT >= 33) {
            wiring.permissions.onNotificationPermissionResult(false)
            assertTrue(wiring.permissions.snapshotFlow.value.notificationDegraded)
            wiring.permissions.refresh()
        }

        // API 35+: native library check for supported ABIs (16 KB ELF alignment when arm64-v8a / armeabi-v7a)
        if (RootAvailability.isAbiSupported()) {
            val screen = currentScreen(context)
            val rootRes = RootBackend.create(context, screen.width, screen.height)
            assertTrue("Expected RootBackend.create Ok on supported ABI, got $rootRes", rootRes is Result.Ok)
        } else {
            println("SKIPPED[ApiLevelCompatibilityTest]: native root helper unsupported on ABI=${Build.SUPPORTED_ABIS.joinToString()}")
        }

        // API 30+/36 edge-to-edge visible window bounds check
        val screen = currentScreen(context)
        assertTrue(screen.width > 0 && screen.height > 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val wm = context.getSystemService(WindowManager::class.java)
            val bounds = wm.currentWindowMetrics.bounds
            assertTrue(bounds.width() > 0 && bounds.height() > 0)
        }
    }
}
