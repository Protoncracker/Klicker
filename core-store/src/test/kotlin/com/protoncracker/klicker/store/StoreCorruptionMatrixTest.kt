package com.protoncracker.klicker.store

import com.protoncracker.klicker.model.ErrStore
import com.protoncracker.klicker.model.Result
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

public class StoreCorruptionMatrixTest {
    @Rule
    @JvmField
    public val tempFolder: TemporaryFolder = TemporaryFolder()

    @Test public fun corruptionMatrixCoversAllSevenFixturesAndPreservesHostileFiles() {
        val baseDir = tempFolder.newFolder("store").toPath()
        val fs = JvmStoreFileSystem(baseDir)
        val store = Store.create(fs).value()

        // 1. Valid profiles-v1.klck
        val profilesBytes = readFixtureBytes("profiles-v1.klck")
        Files.write(baseDir.resolve("profiles.klck"), profilesBytes)
        val profiles = store.readProfiles().value()
        assertEquals(1, profiles.size)
        assertEquals("default", profiles[0].id)

        // 2. Valid macro-v1.klck
        val macroBytes = readFixtureBytes("macro-v1.klck")
        Files.createDirectories(baseDir.resolve("macros"))
        Files.write(baseDir.resolve("macros/macro_v1.klck"), macroBytes)
        val macro = store.readMacro("macro_v1").value()
        assertEquals("macro_v1", macro.id)
        assertEquals(2, macro.contacts.size)

        // 3..7. All five hostile fixtures
        val hostileCases = listOf(
            "badmagic.klck" to ErrStore.BadMagic::class.java,
            "truncated.klck" to ErrStore.TruncatedFrame::class.java,
            "future-version.klck" to ErrStore.FutureVersion::class.java,
            "duplicate-key.klck" to ErrStore.DuplicateKey::class.java,
            "oversize.klck" to ErrStore.Oversize::class.java,
        )

        for ((fixtureName, expectedErrorType) in hostileCases) {
            val fixtureBytes = readFixtureBytes(fixtureName)
            val targetFile = baseDir.resolve("profiles.klck")
            Files.write(targetFile, fixtureBytes)

            val result = store.readProfiles()
            assertTrue("Expected Err for $fixtureName", result is Result.Err)
            val err = (result as Result.Err).error
            assertTrue(
                "Expected ${expectedErrorType.simpleName} for $fixtureName but got $err",
                expectedErrorType.isInstance(err),
            )

            // File on disk must remain byte-identical after failed read
            val afterBytes = Files.readAllBytes(targetFile)
            assertArrayEquals("Hostile file $fixtureName was modified on read", fixtureBytes, afterBytes)
        }
    }

    private fun readFixtureBytes(name: String): ByteArray {
        val stream = StoreCorruptionMatrixTest::class.java.getResourceAsStream("/fixtures/$name")
            ?: throw AssertionError("Missing fixture $name")
        return stream.use { it.readBytes() }
    }
}
