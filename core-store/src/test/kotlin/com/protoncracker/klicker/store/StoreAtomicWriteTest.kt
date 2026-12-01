package com.protoncracker.klicker.store

import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.ErrStore
import com.protoncracker.klicker.model.Macro
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.Profile
import com.protoncracker.klicker.model.RecordedContact
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

public class StoreAtomicWriteTest {
    @Rule
    @JvmField
    public val tempFolder: TemporaryFolder = TemporaryFolder()

    private enum class FaultPoint {
        CreateTemp,
        WriteTemp,
        WriteHalfway,
        FsyncTemp,
        CloseTemp,
        AtomicReplace,
        FsyncDir,
    }

    private class FaultTempHandle(
        val tempPath: String,
        val buffer: java.io.ByteArrayOutputStream = java.io.ByteArrayOutputStream(),
        var closed: Boolean = false,
    ) : TempHandle

    private class InMemoryFaultFileSystem : StoreFileSystem {
        val files = ConcurrentHashMap<String, ByteArray>()
        @Volatile var faultPoint: FaultPoint? = null
        @Volatile var injectedError: (String) -> McError = { path -> ErrStore.Io(path, "injected") }

        override fun readBytes(relativePath: String): Result<ByteArray?, McError> {
            val bytes = files[relativePath] ?: return Result.Ok(null)
            return Result.Ok(bytes.copyOf())
        }

        override fun listFiles(relativeDir: String): Result<List<String>, McError> {
            val prefix = if (relativeDir.isEmpty()) "" else "$relativeDir/"
            val result = files.keys
                .filter { it.startsWith(prefix) && !it.substring(prefix.length).contains('/') }
                .map { it.substring(prefix.length) }
                .sorted()
            return Result.Ok(result)
        }

        override fun deleteIfExists(relativePath: String): Result<Unit, McError> {
            files.remove(relativePath)
            return Result.Ok(Unit)
        }

        override fun createTemp(tempRelativePath: String): Result<TempHandle, McError> {
            if (faultPoint == FaultPoint.CreateTemp) {
                return Result.Err(injectedError(tempRelativePath))
            }
            val handle = FaultTempHandle(tempRelativePath)
            files[tempRelativePath] = ByteArray(0)
            return Result.Ok(handle)
        }

        override fun writeTemp(handle: TempHandle, bytes: ByteArray): Result<Unit, McError> {
            val h = handle as FaultTempHandle
            if (faultPoint == FaultPoint.WriteHalfway) {
                val half = bytes.size / 2
                h.buffer.write(bytes, 0, half)
                files[h.tempPath] = h.buffer.toByteArray()
                return Result.Err(injectedError(h.tempPath))
            }
            if (faultPoint == FaultPoint.WriteTemp) {
                return Result.Err(injectedError(h.tempPath))
            }
            h.buffer.write(bytes, 0, bytes.size)
            files[h.tempPath] = h.buffer.toByteArray()
            return Result.Ok(Unit)
        }

        override fun fsyncTemp(handle: TempHandle): Result<Unit, McError> {
            val h = handle as FaultTempHandle
            if (faultPoint == FaultPoint.FsyncTemp) {
                return Result.Err(injectedError(h.tempPath))
            }
            return Result.Ok(Unit)
        }

        override fun closeTemp(handle: TempHandle): Result<Unit, McError> {
            val h = handle as FaultTempHandle
            h.closed = true
            if (faultPoint == FaultPoint.CloseTemp) {
                return Result.Err(injectedError(h.tempPath))
            }
            return Result.Ok(Unit)
        }

        override fun atomicReplace(tempRelativePath: String, targetRelativePath: String): Result<Unit, McError> {
            if (faultPoint == FaultPoint.AtomicReplace) {
                return Result.Err(injectedError(targetRelativePath))
            }
            val tempBytes = files.remove(tempRelativePath)
                ?: return Result.Err(ErrStore.Io(targetRelativePath, "missing_temp"))
            files[targetRelativePath] = tempBytes
            return Result.Ok(Unit)
        }

        override fun fsyncDir(relativeDir: String): Result<Unit, McError> {
            if (faultPoint == FaultPoint.FsyncDir) {
                return Result.Err(injectedError(relativeDir.ifEmpty { "." }))
            }
            return Result.Ok(Unit)
        }
    }

    @Test public fun preCommitFaultsPreservePreviousBytesAndCleanTemp() {
        val fs = InMemoryFaultFileSystem()
        val store = Store.create(fs).value()
        val initial = listOf(makeProfile("p1", "Initial", 10, 20))
        store.writeProfiles(initial).value()
        val initialBytes = fs.files["profiles.klck"]!!.copyOf()

        val updated = listOf(makeProfile("p2", "Updated", 30, 40))

        for (point in listOf(
            FaultPoint.CreateTemp,
            FaultPoint.WriteTemp,
            FaultPoint.WriteHalfway,
            FaultPoint.FsyncTemp,
            FaultPoint.CloseTemp,
            FaultPoint.AtomicReplace,
        )) {
            fs.faultPoint = point
            fs.injectedError = { path -> ErrStore.Io(path, "fault_${point.name}") }

            val writeResult = store.writeProfiles(updated)
            assertTrue("Expected Err for $point", writeResult is Result.Err)
            assertArrayEquals(
                "Previous content altered at $point",
                initialBytes,
                fs.files["profiles.klck"],
            )
            assertFalse("Temp file left behind at $point", fs.files.containsKey("profiles.klck.tmp"))
            val readBack = store.readProfiles().value()
            assertEquals(1, readBack.size)
            assertEquals("p1", readBack[0].id)
        }
    }

    @Test public fun postCommitFsyncDirFailureReturnsUncertainDurabilityAndKeepsCommittedFrame() {
        val fs = InMemoryFaultFileSystem()
        val store = Store.create(fs).value()
        store.writeProfiles(listOf(makeProfile("p1", "Old", 10, 20))).value()

        fs.faultPoint = FaultPoint.FsyncDir
        fs.injectedError = { path -> ErrStore.Io(path, "fsyncDir_failed") }

        val updated = listOf(makeProfile("p2", "Committed", 50, 60))
        val result = store.writeProfiles(updated)
        assertEquals(
            ErrStore.UncertainDurability("profiles.klck", "fsyncDir"),
            result.error(),
        )
        assertFalse(fs.files.containsKey("profiles.klck.tmp"))

        fs.faultPoint = null
        val readBack = store.readProfiles().value()
        assertEquals(1, readBack.size)
        assertEquals("p2", readBack[0].id)
    }

    @Test public fun noSpaceAtWriteAndRenameAndReadOnlyDirectoryAreTypedErrors() {
        val fs = InMemoryFaultFileSystem()
        val store = Store.create(fs).value()
        store.writeProfiles(listOf(makeProfile("p1", "Baseline", 10, 20))).value()
        val baselineBytes = fs.files["profiles.klck"]!!.copyOf()

        // Disk full at write
        fs.faultPoint = FaultPoint.WriteTemp
        fs.injectedError = { path -> ErrStore.NoSpace(path) }
        assertEquals(
            ErrStore.NoSpace("profiles.klck.tmp"),
            store.writeProfiles(listOf(makeProfile("p2", "Next", 1, 2))).error(),
        )
        assertArrayEquals(baselineBytes, fs.files["profiles.klck"])
        assertFalse(fs.files.containsKey("profiles.klck.tmp"))

        // Disk full at rename
        fs.faultPoint = FaultPoint.AtomicReplace
        fs.injectedError = { path -> ErrStore.NoSpace(path) }
        assertEquals(
            ErrStore.NoSpace("profiles.klck"),
            store.writeProfiles(listOf(makeProfile("p2", "Next", 1, 2))).error(),
        )
        assertArrayEquals(baselineBytes, fs.files["profiles.klck"])
        assertFalse(fs.files.containsKey("profiles.klck.tmp"))

        // Read-only directory simulated at createTemp
        fs.faultPoint = FaultPoint.CreateTemp
        fs.injectedError = { path -> ErrStore.Io(path, "read_only") }
        assertTrue(store.writeSettings(StoreSettings(firstRunComplete = true)).error() is ErrStore.Io)
        assertFalse(fs.files.containsKey("settings.klck"))
    }

    @Test public fun strayTmpPresentAtReadIsDeletedAndNeverAdopted() {
        val baseDir = tempFolder.newFolder("stray_tmp").toPath()
        val fs = JvmStoreFileSystem(baseDir)
        val store = Store.create(fs).value()

        store.writeSettings(StoreSettings(overlayX = 11, overlayY = 22)).value()

        val strayFrame = StoreFile.encode(
            StoreKind.Settings,
            Schemas.settingsToJson(StoreSettings(overlayX = 999, overlayY = 999)).value(),
        ).value()
        Files.write(baseDir.resolve("settings.klck.tmp"), strayFrame)

        val loaded = store.readSettings().value()
        assertEquals(11, loaded.overlayX)
        assertEquals(22, loaded.overlayY)
        assertFalse(Files.exists(baseDir.resolve("settings.klck.tmp")))
    }

    @Test public fun jvmFileSystemCreatesMissingParentDirsAndRejectsTraversalAndFileConflict() {
        val baseDir = tempFolder.newFolder("jvm_fs").toPath()
        val fs = JvmStoreFileSystem(baseDir)
        val store = Store.create(fs).value()

        // Missing files return defaults / missing error for specific macro
        assertEquals(emptyList<Profile>(), store.readProfiles().value())
        assertEquals(StoreSettings(), store.readSettings().value())
        assertEquals(CosmeticsState(), store.readCosmetics().value())
        assertTrue(store.readMacro("does_not_exist").error() is ErrStore.Io)

        // Missing parent directory ("macros/") is created automatically
        val macro = (Macro.create(
            id = "m_one",
            name = "Macro One",
            captureWidth = 1080,
            captureHeight = 2400,
            contacts = listOf(RecordedContact(0L, Point(10, 20), 1_000_000L)),
        ) as Result.Ok).value
        store.writeMacro(macro).value()
        assertEquals(listOf("m_one"), store.listMacroIds().value())
        assertEquals("m_one", store.readMacro("m_one").value().id)
        store.deleteMacro("m_one").value()
        assertEquals(emptyList<String>(), store.listMacroIds().value())

        // Path traversal rejected
        assertTrue(fs.readBytes("../escape.klck").error() is ErrStore.Io)
        assertTrue(fs.readBytes("/abs/path.klck").error() is ErrStore.Io)
        assertTrue(store.readMacro("../escape").error() is ErrStore.Io)

        // Parent path is a regular file instead of directory -> typed ErrStore.Io
        Files.deleteIfExists(baseDir.resolve("macros"))
        Files.write(baseDir.resolve("macros"), byteArrayOf(1, 2, 3))
        assertTrue(store.writeMacro(macro).error() is ErrStore.Io)
    }

    @Test public fun concurrentReadersAndWritersObserveOnlyCompleteFrames() {
        val baseDir = tempFolder.newFolder("concurrent_rw").toPath()
        val fs = JvmStoreFileSystem(baseDir)
        val store = Store.create(fs).value()
        store.writeProfiles(listOf(makeProfile("p_init", "Init", 1, 1))).value()

        val stop = AtomicBoolean(false)
        val failure = AtomicReference<Throwable?>(null)
        val pool = Executors.newFixedThreadPool(4)
        val startLatch = CountDownLatch(1)

        // Two concurrent writers racing on Profiles
        val writer1 = pool.submit(Runnable {
            startLatch.await()
            for (i in 1..60) {
                if (stop.get()) break
                val r = store.writeProfiles(listOf(makeProfile("w1_$i", "Writer1 $i", i, i + 1)))
                if (r is Result.Err) {
                    failure.compareAndSet(null, AssertionError("Writer1 failed: ${r.error}"))
                    stop.set(true)
                }
            }
        })
        val writer2 = pool.submit(Runnable {
            startLatch.await()
            for (i in 1..60) {
                if (stop.get()) break
                val r = store.writeProfiles(listOf(makeProfile("w2_$i", "Writer2 $i", i + 10, i + 20)))
                if (r is Result.Err) {
                    failure.compareAndSet(null, AssertionError("Writer2 failed: ${r.error}"))
                    stop.set(true)
                }
            }
        })
        // Two concurrent readers observing only complete valid frames
        val reader = Runnable {
            startLatch.await()
            while (!stop.get()) {
                when (val r = store.readProfiles()) {
                    is Result.Ok -> {
                        if (r.value.size != 1) {
                            failure.compareAndSet(null, AssertionError("Expected 1 profile, got ${r.value.size}"))
                            stop.set(true)
                        }
                    }
                    is Result.Err -> {
                        failure.compareAndSet(null, AssertionError("Reader observed error: ${r.error}"))
                        stop.set(true)
                    }
                }
            }
        }
        val reader1 = pool.submit(reader)
        val reader2 = pool.submit(reader)

        startLatch.countDown()
        writer1.get(15, TimeUnit.SECONDS)
        writer2.get(15, TimeUnit.SECONDS)
        stop.set(true)
        reader1.get(5, TimeUnit.SECONDS)
        reader2.get(5, TimeUnit.SECONDS)
        pool.shutdownNow()

        val err = failure.get()
        if (err != null) throw err
    }

    @Test public fun bundleExportAndImportRoundTripsAndRejectsHostileBytes() {
        val fs = InMemoryFaultFileSystem()
        val store = Store.create(fs).value()
        val profile = makeProfile("bundle_p", "Bundled", 42, 84)
        val macro = (Macro.create(
            id = "bundle_m",
            name = "Bundled Macro",
            captureWidth = 1080,
            captureHeight = 2400,
            contacts = listOf(RecordedContact(0L, Point(42, 84), 2_000_000L)),
        ) as Result.Ok).value

        val bundle = ExportBundle(
            formatVersion = 1,
            exportedAtEpochMillis = 1_760_000_000_000L,
            profiles = listOf(profile),
            macros = listOf(macro),
        )
        val bytes = store.exportBundle(bundle).value()
        assertEquals("KLCK1", String(bytes, 0, 5, Charsets.US_ASCII))

        val imported = store.importBundle(bytes).value()
        assertEquals(1, imported.profiles.size)
        assertEquals("bundle_p", imported.profiles[0].id)
        assertEquals(1, imported.macros.size)
        assertEquals("bundle_m", imported.macros[0].id)

        assertTrue(store.importBundle(byteArrayOf(0, 1, 2, 3, 4)).error() is ErrStore.BadMagic)
    }

    private fun makeProfile(id: String, name: String, x: Int, y: Int): Profile {
        val config = (RunConfig.create(ClickMode.FreeRun, points = listOf(Point(x, y))) as Result.Ok).value
        return (Profile.create(id, name, config, null) as Result.Ok).value
    }
}
