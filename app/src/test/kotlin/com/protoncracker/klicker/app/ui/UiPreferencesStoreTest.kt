package com.protoncracker.klicker.app.ui

import com.protoncracker.klicker.app.ui.theme.ThemeMode
import com.protoncracker.klicker.model.ErrStore
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.store.JvmStoreFileSystem
import com.protoncracker.klicker.store.StoreFileSystem
import com.protoncracker.klicker.store.TempHandle
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM verification for [UiPreferencesStore] persistence, KLCK1 validation, and atomic failure recovery. */
public class UiPreferencesStoreTest {
    private class FaultyStoreFileSystem(
        private val delegate: StoreFileSystem,
        var failWriteTemp: Boolean = false,
        var failFsyncTemp: Boolean = false,
        var failAtomicReplace: Boolean = false,
        var failFsyncDir: Boolean = false,
    ) : StoreFileSystem by delegate {
        override fun writeTemp(handle: TempHandle, bytes: ByteArray): Result<Unit, McError> =
            if (failWriteTemp) Result.Err(ErrStore.NoSpace(UiPreferencesStore.FILE_NAME))
            else delegate.writeTemp(handle, bytes)

        override fun fsyncTemp(handle: TempHandle): Result<Unit, McError> =
            if (failFsyncTemp) Result.Err(ErrStore.Io(UiPreferencesStore.FILE_NAME, "fsync"))
            else delegate.fsyncTemp(handle)

        override fun atomicReplace(tempRelativePath: String, targetRelativePath: String): Result<Unit, McError> =
            if (failAtomicReplace) Result.Err(ErrStore.Io(targetRelativePath, "replace"))
            else delegate.atomicReplace(tempRelativePath, targetRelativePath)

        override fun fsyncDir(relativeDir: String): Result<Unit, McError> =
            if (failFsyncDir) Result.Err(ErrStore.Io(".", "fsync_dir"))
            else delegate.fsyncDir(relativeDir)
    }

    @Test
    public fun missingFileReturnsDefaults() {
        val dir = Files.createTempDirectory("klicker-ui-prefs-empty-")
        val store = UiPreferencesStore(JvmStoreFileSystem(dir))

        val expected = UiPreferences(
            themeMode = ThemeMode.System,
            visualCueEnabled = true,
            hapticCueEnabled = false,
        )
        assertEquals(expected, store.prefsFlow.value)
        assertEquals(Result.Ok(expected), store.reload())
    }

    @Test
    public fun roundTripsAllThemeModesAndCueTogglesAcrossReload() {
        val dir = Files.createTempDirectory("klicker-ui-prefs-rt-")
        val store = UiPreferencesStore(JvmStoreFileSystem(dir))

        for (mode in ThemeMode.entries) {
            val prefs = UiPreferences(
                themeMode = mode,
                visualCueEnabled = mode == ThemeMode.Dark || mode == ThemeMode.Light,
                hapticCueEnabled = mode == ThemeMode.Dim,
            )
            assertEquals(Result.Ok(Unit), store.update(prefs))
            assertEquals(prefs, store.prefsFlow.value)

            val reloaded = UiPreferencesStore(JvmStoreFileSystem(dir))
            assertEquals(prefs, reloaded.prefsFlow.value)
            assertEquals(Result.Ok(prefs), reloaded.reload())
        }
    }

    @Test
    public fun cycleThemeModeAndSettersUpdateFlowAndDisk() {
        val dir = Files.createTempDirectory("klicker-ui-prefs-cycle-")
        val store = UiPreferencesStore(JvmStoreFileSystem(dir))

        assertEquals(Result.Ok(Unit), store.cycleThemeMode())
        assertEquals(ThemeMode.Dark, store.prefsFlow.value.themeMode)
        assertEquals(Result.Ok(Unit), store.cycleThemeMode())
        assertEquals(ThemeMode.Dim, store.prefsFlow.value.themeMode)
        assertEquals(Result.Ok(Unit), store.cycleThemeMode())
        assertEquals(ThemeMode.Light, store.prefsFlow.value.themeMode)
        assertEquals(Result.Ok(Unit), store.cycleThemeMode())
        assertEquals(ThemeMode.System, store.prefsFlow.value.themeMode)

        assertEquals(Result.Ok(Unit), store.setVisualCueEnabled(true))
        assertEquals(Result.Ok(Unit), store.setHapticCueEnabled(true))

        val reloaded = UiPreferencesStore(JvmStoreFileSystem(dir)).prefsFlow.value
        assertEquals(ThemeMode.System, reloaded.themeMode)
        assertTrue(reloaded.visualCueEnabled)
        assertTrue(reloaded.hapticCueEnabled)
    }

    @Test
    public fun rejectsCorruptKlck1HeadersAndMalformedJson() {
        val dir = Files.createTempDirectory("klicker-ui-prefs-corrupt-")
        val file = dir.resolve(UiPreferencesStore.FILE_NAME)
        val store = UiPreferencesStore(JvmStoreFileSystem(dir))

        // Bad magic
        Files.write(file, byteArrayOf(1, 2, 3, 4, 5, 1, 0, 2, 0, 0, 0, '{'.code.toByte(), '}'.code.toByte()))
        assertTrue((store.reload() as Result.Err).error is ErrStore.BadMagic)

        // Truncated header
        Files.write(file, byteArrayOf(75, 76, 67, 75, 49, 1, 0))
        assertTrue((store.reload() as Result.Err).error is ErrStore.TruncatedFrame)

        // Future version
        Files.write(file, byteArrayOf(75, 76, 67, 75, 49, 2, 0, 2, 0, 0, 0, '{'.code.toByte(), '}'.code.toByte()))
        assertTrue((store.reload() as Result.Err).error is ErrStore.FutureVersion)

        // Version 0
        Files.write(file, byteArrayOf(75, 76, 67, 75, 49, 0, 0, 2, 0, 0, 0, '{'.code.toByte(), '}'.code.toByte()))
        assertTrue((store.reload() as Result.Err).error is ErrStore.BadJson)

        // Unknown themeMode enum value
        val badModeBody = """{"themeMode":"NeonPurple"}""".toByteArray(Charsets.UTF_8)
        Files.write(file, klck1Frame(badModeBody))
        assertTrue((store.reload() as Result.Err).error is ErrStore.BadJson)

        // Wrong field type
        val badTypeBody = """{"visualCueEnabled":"yes"}""".toByteArray(Charsets.UTF_8)
        Files.write(file, klck1Frame(badTypeBody))
        assertTrue((store.reload() as Result.Err).error is ErrStore.BadJson)
    }

    @Test
    public fun failedAtomicWritePreservesCommittedDataAndCleansTempFile() {
        val dir = Files.createTempDirectory("klicker-ui-prefs-fault-")
        val faultyFs = FaultyStoreFileSystem(JvmStoreFileSystem(dir))
        val store = UiPreferencesStore(faultyFs)

        val baseline = UiPreferences(ThemeMode.Dim, visualCueEnabled = true, hapticCueEnabled = false)
        assertEquals(Result.Ok(Unit), store.update(baseline))

        val candidate = UiPreferences(ThemeMode.Light, visualCueEnabled = false, hapticCueEnabled = true)

        faultyFs.failWriteTemp = true
        assertTrue(store.update(candidate) is Result.Err)
        assertEquals(baseline, store.prefsFlow.value)
        assertFalse(Files.exists(dir.resolve(UiPreferencesStore.TEMP_FILE_NAME)))
        faultyFs.failWriteTemp = false

        faultyFs.failFsyncTemp = true
        assertTrue(store.update(candidate) is Result.Err)
        assertEquals(baseline, store.prefsFlow.value)
        assertFalse(Files.exists(dir.resolve(UiPreferencesStore.TEMP_FILE_NAME)))
        faultyFs.failFsyncTemp = false

        faultyFs.failAtomicReplace = true
        assertTrue(store.update(candidate) is Result.Err)
        assertEquals(baseline, store.prefsFlow.value)
        assertEquals(Result.Ok(baseline), store.reload())
        assertFalse(Files.exists(dir.resolve(UiPreferencesStore.TEMP_FILE_NAME)))
        faultyFs.failAtomicReplace = false

        faultyFs.failFsyncDir = true
        val dirSyncResult = store.update(candidate)
        assertTrue(dirSyncResult is Result.Err)
        assertTrue((dirSyncResult as Result.Err).error is ErrStore.UncertainDurability)
        // Commit already succeeded on disk before fsyncDir
        assertEquals(candidate, store.prefsFlow.value)
    }

    @Test
    public fun panicKeysPersistAndRejectDisablingAllKeys() {
        val dir = Files.createTempDirectory("klicker-ui-prefs-panic-")
        val store = UiPreferencesStore(JvmStoreFileSystem(dir))

        assertEquals(PanicKeysConfig(powerScreenOff = true, volumeUp = true, volumeDown = true), store.prefsFlow.value.panicKeys)

        val volDownOnly = PanicKeysConfig(powerScreenOff = false, volumeUp = false, volumeDown = true)
        assertEquals(Result.Ok(Unit), store.setPanicKeys(volDownOnly))
        assertEquals(volDownOnly, store.prefsFlow.value.panicKeys)
        assertEquals(volDownOnly, UiPreferencesStore(JvmStoreFileSystem(dir)).prefsFlow.value.panicKeys)

        val none = PanicKeysConfig(powerScreenOff = false, volumeUp = false, volumeDown = false)
        assertTrue(store.setPanicKeys(none) is Result.Err)
        assertEquals(volDownOnly, store.prefsFlow.value.panicKeys)

        // Corrupted on-disk file with all panic keys disabled must fail validation
        val file = dir.resolve(UiPreferencesStore.FILE_NAME)
        val badBody = """{"panicPowerScreenOff":false,"panicVolumeUp":false,"panicVolumeDown":false}""".toByteArray(Charsets.UTF_8)
        Files.write(file, klck1Frame(badBody))
        assertTrue((store.reload() as Result.Err).error is ErrStore.BadJson)
    }

    private fun klck1Frame(body: ByteArray): ByteArray {
        val out = ByteArray(11 + body.size)
        byteArrayOf(75, 76, 67, 75, 49).copyInto(out)
        out[5] = 1
        out[6] = 0
        out[7] = (body.size and 0xFF).toByte()
        out[8] = ((body.size ushr 8) and 0xFF).toByte()
        out[9] = ((body.size ushr 16) and 0xFF).toByte()
        out[10] = ((body.size ushr 24) and 0xFF).toByte()
        body.copyInto(out, 11)
        return out
    }
}
