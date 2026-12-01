package com.protoncracker.klicker.backend.a11y

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

public class ForegroundWatcherTest {
    @Test
    public fun notifiesListenersAndRejectsNullOrBlankPackages() {
        val observed = ArrayList<String>()
        val listener = ForegroundWatcher.Listener { pkg -> observed.add(pkg) }
        ForegroundWatcher.addListener(listener)
        ForegroundWatcher.addListener(listener)
        try {
            ForegroundWatcher.onWindowStateChanged(null)
            ForegroundWatcher.onWindowStateChanged("")
            ForegroundWatcher.onWindowStateChanged("   ")
            ForegroundWatcher.onWindowStateChanged("com.example.game")
            assertEquals(listOf("com.example.game"), observed)
        } finally {
            ForegroundWatcher.removeListener(listener)
        }
        ForegroundWatcher.onWindowStateChanged("com.example.after")
        assertEquals(listOf("com.example.game"), observed)
    }

    @Test
    public fun isolatesThrowingListenerFromRemainingListeners() {
        val observed = ArrayList<String>()
        val throwing = ForegroundWatcher.Listener { throw IllegalStateException("boom") }
        val healthy = ForegroundWatcher.Listener { pkg -> observed.add(pkg) }
        ForegroundWatcher.addListener(throwing)
        ForegroundWatcher.addListener(healthy)
        try {
            ForegroundWatcher.onWindowStateChanged("com.example.target")
            assertEquals(listOf("com.example.target"), observed)
        } finally {
            ForegroundWatcher.removeListener(throwing)
            ForegroundWatcher.removeListener(healthy)
        }
    }

    @Test
    public fun resolvesProfileIdDeterministically() {
        val bindings = listOf(
            "com.example.alpha" to "profile-a",
            "com.example.empty" to "",
            "com.example.alpha" to "profile-duplicate",
        )
        assertNull(ForegroundWatcher.resolveProfileId(null, bindings))
        assertNull(ForegroundWatcher.resolveProfileId("  ", bindings))
        assertNull(ForegroundWatcher.resolveProfileId("com.example.empty", bindings))
        assertNull(ForegroundWatcher.resolveProfileId("com.example.unknown", bindings))
        assertEquals("profile-a", ForegroundWatcher.resolveProfileId("com.example.alpha", bindings))
    }
}
