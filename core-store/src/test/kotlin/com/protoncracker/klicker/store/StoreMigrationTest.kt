package com.protoncracker.klicker.store

import com.protoncracker.klicker.model.ErrStore
import com.protoncracker.klicker.model.Macro
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.RecordedContact
import com.protoncracker.klicker.model.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

public class StoreMigrationTest {
    @Test public fun shippedV1FixturesDecodeThroughDefaultMigrations() {
        val defaultMigrations = StoreMigrations.default()
        assertTrue(defaultMigrations.verifyComplete() is Result.Ok)

        val profilesBytes = readFixtureBytes("profiles-v1.klck")
        val profilesFrame = StoreFile.parse(profilesBytes, StoreKind.Profiles, "profiles-v1.klck").value()
        val migratedProfilesBody = defaultMigrations.migrate(
            StoreKind.Profiles,
            profilesFrame.formatVersion,
            profilesFrame.body,
            "profiles-v1.klck",
        ).value()
        val profiles = Schemas.profilesFromJson(migratedProfilesBody, "profiles-v1.klck").value()
        assertEquals(1, profiles.size)
        assertEquals("default", profiles[0].id)

        val macroBytes = readFixtureBytes("macro-v1.klck")
        val macroFrame = StoreFile.parse(macroBytes, StoreKind.Macros, "macro-v1.klck").value()
        val migratedMacroBody = defaultMigrations.migrate(
            StoreKind.Macros,
            macroFrame.formatVersion,
            macroFrame.body,
            "macro-v1.klck",
        ).value()
        val macro = Schemas.macroFromJson(migratedMacroBody, "macro-v1.klck").value()
        assertEquals("macro_v1", macro.id)
        assertEquals(2, macro.contacts.size)
    }

    @Test public fun twoChainedMigrationsRunInOrderFromV1Fixture() {
        val step1To2 = StoreMigrationStep { body, fileName ->
            val root = body as? JsonValue.ObjectValue ?: return@StoreMigrationStep Result.Err(ErrStore.BadJson(fileName, 0))
            val migrated = HashMap(root.values)
            migrated["schemaTag"] = JsonValue.StringValue("v2")
            Result.Ok(JsonValue.ObjectValue(migrated))
        }
        val step2To3 = StoreMigrationStep { body, fileName ->
            val root = body as? JsonValue.ObjectValue ?: return@StoreMigrationStep Result.Err(ErrStore.BadJson(fileName, 0))
            if (root.values["schemaTag"] != JsonValue.StringValue("v2")) {
                return@StoreMigrationStep Result.Err(ErrStore.BadJson(fileName, 0))
            }
            val migrated = HashMap(root.values)
            migrated.remove("schemaTag")
            val existing = (migrated["profiles"] as JsonValue.ArrayValue).values
            migrated["profiles"] = JsonValue.ArrayValue(existing)
            Result.Ok(JsonValue.ObjectValue(migrated))
        }

        val migrations = StoreMigrations.create(
            steps = mapOf(
                MigrationKey(StoreKind.Profiles, 1) to step1To2,
                MigrationKey(StoreKind.Profiles, 2) to step2To3,
            ),
            targetVersions = mapOf(StoreKind.Profiles to 3),
        ).value()
        assertTrue(migrations.verifyComplete() is Result.Ok)

        val fixtureBytes = readFixtureBytes("profiles-v1.klck")
        val parsed = StoreFile.parse(fixtureBytes, StoreKind.Profiles, "profiles-v1.klck").value()
        val migratedBody = migrations.migrate(StoreKind.Profiles, parsed.formatVersion, parsed.body, "profiles-v1.klck").value()
        val profiles = Schemas.profilesFromJson(migratedBody, "profiles-v1.klck").value()
        assertEquals(1, profiles.size)
        assertEquals("default", profiles[0].id)
    }

    @Test public fun gapInMigrationChainFailsCreateAndVerifyComplete() {
        val step1To2 = StoreMigrationStep { body, _ -> Result.Ok(body) }
        val result = StoreMigrations.create(
            steps = mapOf(MigrationKey(StoreKind.Profiles, 1) to step1To2),
            targetVersions = mapOf(StoreKind.Profiles to 3),
        )
        assertTrue(result.error() is ErrStore.Io)
    }

    @Test public fun failingMigrationStepHaltsChainAndReturnsTypedError() {
        var secondStepCalled = false
        val failingStep = StoreMigrationStep { _, fileName ->
            Result.Err(ErrStore.BadJson(fileName, 12))
        }
        val step2To3 = StoreMigrationStep { body, _ ->
            secondStepCalled = true
            Result.Ok(body)
        }
        val migrations = StoreMigrations.create(
            steps = mapOf(
                MigrationKey(StoreKind.Macros, 1) to failingStep,
                MigrationKey(StoreKind.Macros, 2) to step2To3,
            ),
            targetVersions = mapOf(StoreKind.Macros to 3),
        ).value()

        val macro = (Macro.create("m1", "M1", 100, 100, listOf(RecordedContact(0, Point(1, 1), 10))) as Result.Ok).value
        val body = Schemas.macroToJson(macro).value()
        val err = migrations.migrate(StoreKind.Macros, 1, body, "macros/m1.klck").error()
        assertEquals(ErrStore.BadJson("macros/m1.klck", 12), err)
        assertTrue(!secondStepCalled)
    }

    @Test public fun downgradeAndZeroOrFutureVersionsAreRefused() {
        val migrations = StoreMigrations.default()
        val body = MiniJson.parse("{\"profiles\":[]}").value()
        assertEquals(
            ErrStore.FutureVersion("profiles.klck", 2),
            migrations.migrate(StoreKind.Profiles, 2, body, "profiles.klck").error(),
        )
        assertEquals(
            ErrStore.BadJson("profiles.klck", 5),
            migrations.migrate(StoreKind.Profiles, 0, body, "profiles.klck").error(),
        )
        assertEquals(
            ErrStore.BadJson("profiles.klck", 5),
            migrations.migrate(StoreKind.Profiles, -1, body, "profiles.klck").error(),
        )
    }

    @Test public fun validJsonWithWrongShapeForDeclaredVersionReturnsTypedStoreError() {
        val migrations = StoreMigrations.default()
        // Valid JSON object and valid KLCK1 v1 frame, but wrong schema shape for Profiles v1
        val wrongShapeBody = MiniJson.parse("{\"wrongField\":123}").value()
        val frameBytes = StoreFile.encode(StoreKind.Profiles, wrongShapeBody, 1).value()
        val parsed = StoreFile.parse(frameBytes, StoreKind.Profiles).value()
        val migrated = migrations.migrate(StoreKind.Profiles, parsed.formatVersion, parsed.body).value()
        assertTrue(Schemas.profilesFromJson(migrated).error() is ErrStore.BadJson)
    }

    private fun readFixtureBytes(name: String): ByteArray {
        val stream = StoreMigrationTest::class.java.getResourceAsStream("/fixtures/$name")
            ?: throw AssertionError("Missing fixture $name")
        return stream.use { it.readBytes() }
    }
}
