package com.protoncracker.klicker.engine

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

public class NoAndroidOnClasspathTest {
    @Test public fun noAndroidOrAndroidxClassesResolveAtRuntime() {
        val forbiddenClasses = listOf(
            "android.view.MotionEvent",
            "android.content.Context",
            "android.app.Activity",
            "androidx.core.app.ActivityCompat",
        )
        for (className in forbiddenClasses) {
            val resolved = try {
                Class.forName(className)
                true
            } catch (_: ClassNotFoundException) {
                false
            }
            assertFalse("Forbidden class resolved on core-engine classpath: $className", resolved)
        }
    }

    @Test public fun runtimeClasspathContainsNoAndroidOrForbiddenArtifacts() {
        val classpath = System.getProperty("test.runtimeClasspath")
        assertNotNull("test.runtimeClasspath system property must be set", classpath)
        assertTrue(classpath!!.isNotBlank())

        val forbiddenTokens = listOf("android-", "androidx.", "uiautomator", "play-services", "shizuku")
        val entries = classpath.split(File.pathSeparator)
        for (entry in entries) {
            if (entry.isBlank()) continue
            val name = File(entry).name.lowercase()
            for (token in forbiddenTokens) {
                assertFalse("Forbidden artifact token '$token' found on classpath entry: $entry", name.contains(token))
            }
        }
    }
}
