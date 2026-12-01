package com.protoncracker.klicker.store

import com.protoncracker.klicker.model.BackendPreference
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.ErrStore
import com.protoncracker.klicker.model.HumanizerConfig
import com.protoncracker.klicker.model.HumanizerDistribution
import com.protoncracker.klicker.model.Macro
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Path
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.Profile
import com.protoncracker.klicker.model.RecordedContact
import com.protoncracker.klicker.model.Region
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.Screen
import com.protoncracker.klicker.model.TargetSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

public class SchemasRoundTripTest {
    private val screen = (Screen.create(1080, 2400) as Result.Ok).value

    @Test public fun geometryAndHumanizerAndTargetSpecRoundTrip() {
        val point = Point(123, 456)
        val pointRt = Schemas.pointFromJson(roundTripJson(Schemas.pointToJson(point).value())).value()
        assertEquals(point, pointRt)

        val screenRt = Schemas.screenFromJson(roundTripJson(Schemas.screenToJson(screen).value())).value()
        assertEquals(screen.width, screenRt.width)
        assertEquals(screen.height, screenRt.height)

        val region = (Region.create(Point(10, 20), Point(500, 900), screen) as Result.Ok).value
        val regionRt = Schemas.regionFromJson(roundTripJson(Schemas.regionToJson(region).value())).value()
        assertEquals(region, regionRt)

        val path = (Path.create(listOf(Point(10, 20), Point(10, 20), Point(300, 400)), screen) as Result.Ok).value
        val pathRt = Schemas.pathFromJson(roundTripJson(Schemas.pathToJson(path).value())).value()
        assertEquals(path.points, pathRt.points)

        val humanizer = HumanizerConfig(
            enabled = true,
            radiusPx = 6,
            intervalDeviationFraction = 0.25,
            distribution = HumanizerDistribution.Uniform,
        )
        val humanizerRt = Schemas.humanizerFromJson(roundTripJson(Schemas.humanizerToJson(humanizer).value())).value()
        assertEquals(humanizer, humanizerRt)

        val target = TargetSpec.ForegroundPackage("com.example.klicker")
        val targetRt = Schemas.targetSpecFromJson(roundTripJson(Schemas.targetSpecToJson(target).value())).value()
        assertEquals(target, targetRt)
    }

    @Test public fun allEightClickModesRoundTripThroughRunConfigAndProfile() {
        val region = (Region.create(Point(10, 20), Point(500, 900), screen) as Result.Ok).value
        val path = (Path.create(listOf(Point(15, 25), Point(150, 250), Point(300, 400)), screen) as Result.Ok).value
        val macro = (Macro.create(
            id = "replay_macro",
            name = "Replay Macro",
            captureWidth = 1080,
            captureHeight = 2400,
            contacts = listOf(
                RecordedContact(0L, Point(100, 200), 5_000_000L),
                RecordedContact(20_000_000L, Point(200, 300), 8_000_000L),
            ),
        ) as Result.Ok).value

        val configs = listOf(
            (RunConfig.create(
                mode = ClickMode.FreeRun,
                points = listOf(Point(100, 200)),
                periodNanos = 25_000_000L,
                contactDurationNanos = 2_000_000L,
                backendPreference = BackendPreference.Accessibility,
            ) as Result.Ok).value,
            (RunConfig.create(
                mode = ClickMode.Multipoint,
                points = listOf(Point(10, 20), Point(30, 40)),
                pointPeriodsNanos = listOf(10_000_000L, 20_000_000L),
                pointPhasesNanos = listOf(0L, 5_000_000L),
                backendPreference = BackendPreference.Shizuku,
            ) as Result.Ok).value,
            (RunConfig.create(
                mode = ClickMode.Synchronous,
                points = listOf(Point(50, 60), Point(70, 80)),
                periodNanos = 30_000_000L,
                contactDurationNanos = 3_000_000L,
                backendPreference = BackendPreference.Root,
            ) as Result.Ok).value,
            (RunConfig.create(
                mode = ClickMode.LongClick,
                points = listOf(Point(400, 500)),
                periodNanos = 5_000_000_000L,
                contactDurationNanos = 3_000_000_000L,
            ) as Result.Ok).value,
            (RunConfig.create(
                mode = ClickMode.Replay,
                macro = macro,
            ) as Result.Ok).value,
            (RunConfig.create(
                mode = ClickMode.SlidingClick,
                path = path,
                periodNanos = 50_000_000L,
                contactDurationNanos = 15_000_000L,
            ) as Result.Ok).value,
            (RunConfig.create(
                mode = ClickMode.PerimeterClick,
                region = region,
                perimeterStepPx = 12L,
            ) as Result.Ok).value,
            (RunConfig.create(
                mode = ClickMode.RegionClick,
                region = region,
                humanizer = HumanizerConfig(enabled = false, radiusPx = 0, intervalDeviationFraction = 0.0),
            ) as Result.Ok).value,
            (RunConfig.create(
                mode = ClickMode.Steps,
                steps = listOf(com.protoncracker.klicker.model.StepItem(100, 200, 5_000_000L, 2_000_000L)),
                repeatCount = 2,
            ) as Result.Ok).value,
        )

        assertEquals(ClickMode.entries.toSet(), configs.map { it.mode }.toSet())

        val profiles = configs.mapIndexed { index, config ->
            val target = if (index % 2 == 0) TargetSpec.ForegroundPackage("com.example.app$index") else null
            (Profile.create("profile_$index", "Profile $index", config, target) as Result.Ok).value
        }

        val encoded = roundTripJson(Schemas.profilesToJson(profiles).value())
        val decoded = Schemas.profilesFromJson(encoded).value()
        assertEquals(profiles.size, decoded.size)
        for (index in profiles.indices) {
            assertProfileEquals(profiles[index], decoded[index])
        }
    }

    @Test public fun macroSettingsCosmeticsAndExportBundleRoundTrip() {
        val macro = (Macro.create(
            id = "macro-01",
            name = "Combo Tap 😀",
            captureWidth = 1080,
            captureHeight = 2400,
            contacts = listOf(
                RecordedContact(0L, Point(0, 0), 1_000_000L),
                RecordedContact(15_000_000L, Point(1079, 2399), 2_500_000L),
            ),
        ) as Result.Ok).value
        val macroRt = Schemas.macroFromJson(roundTripJson(Schemas.macroToJson(macro).value())).value()
        assertMacroEquals(macro, macroRt)

        val settings = StoreSettings(
            localeOverride = "pt-BR",
            preferredBackend = BackendPreference.Shizuku,
            humanizerDefaults = HumanizerConfig(
                enabled = true,
                radiusPx = 4,
                intervalDeviationFraction = 0.15,
                distribution = HumanizerDistribution.Uniform,
            ),
            overlayX = -12,
            overlayY = 340,
            firstRunComplete = true,
            restoreOverlayAtBoot = true,
            rearmProfileAtBoot = false,
            lastBoundProfileId = "profile_0",
        )
        val settingsRt = Schemas.settingsFromJson(roundTripJson(Schemas.settingsToJson(settings).value())).value()
        assertEquals(settings, settingsRt)

        val defaultSettingsRt = Schemas.settingsFromJson(
            roundTripJson(Schemas.settingsToJson(StoreSettings()).value()),
        ).value()
        assertEquals(StoreSettings(), defaultSettingsRt)
        assertNull(defaultSettingsRt.localeOverride)
        assertNull(defaultSettingsRt.lastBoundProfileId)

        val cosmetics = CosmeticsState(
            unlockedIds = setOf("skin_obsidian", "palette_neon"),
            grantSources = mapOf("skin_obsidian" to "foss", "palette_neon" to "built_in"),
            selectedSkinId = "skin_obsidian",
            selectedPaletteId = "palette_neon",
            selectedIconPackId = null,
            selectedHudStyleId = "hud_compact",
        )
        val cosmeticsRt = Schemas.cosmeticsFromJson(roundTripJson(Schemas.cosmeticsToJson(cosmetics).value())).value()
        assertEquals(cosmetics, cosmeticsRt)

        val config = (RunConfig.create(ClickMode.FreeRun, points = listOf(Point(50, 60))) as Result.Ok).value
        val profile = (Profile.create("p1", "Primary", config, null) as Result.Ok).value
        val bundle = ExportBundle(
            formatVersion = 1,
            exportedAtEpochMillis = 1_760_000_000_123L,
            profiles = listOf(profile),
            macros = listOf(macro),
        )
        val bundleRt = Schemas.bundleFromJson(roundTripJson(Schemas.bundleToJson(bundle).value())).value()
        assertEquals(bundle.formatVersion, bundleRt.formatVersion)
        assertEquals(bundle.exportedAtEpochMillis, bundleRt.exportedAtEpochMillis)
        assertEquals(1, bundleRt.profiles.size)
        assertProfileEquals(profile, bundleRt.profiles[0])
        assertEquals(1, bundleRt.macros.size)
        assertMacroEquals(macro, bundleRt.macros[0])
    }

    @Test public fun hostileJsonShapesAreRejectedWithTypedErrors() {
        val hostileProfiles = listOf(
            "[]",
            "{}",
            "{\"profiles\":{}}",
            "{\"profiles\":[],\"extra\":1}",
            "{\"profiles\":[{\"id\":\"../bad\",\"name\":\"Ok\",\"targetSpec\":null,\"config\":{}}]}",
        )
        for (text in hostileProfiles) {
            val tree = MiniJson.parse(text).value()
            assertTrue("expected err for $text", Schemas.profilesFromJson(tree).error() is ErrStore.BadJson)
        }

        val hostilePoints = listOf(
            "{\"x\":1}",
            "{\"x\":\"1\",\"y\":2}",
            "{\"x\":1.5,\"y\":2}",
            "{\"x\":9223372036854775807,\"y\":2}",
            "{\"x\":1,\"y\":2,\"z\":3}",
        )
        for (text in hostilePoints) {
            val tree = MiniJson.parse(text).value()
            assertTrue("expected err for $text", Schemas.pointFromJson(tree).error() is ErrStore.BadJson)
        }

        val hostileRegions = listOf(
            "{\"left\":10,\"top\":10,\"right\":10,\"bottom\":20}",
            "{\"left\":20,\"top\":10,\"right\":10,\"bottom\":20}",
            "{\"left\":-1,\"top\":10,\"right\":20,\"bottom\":20}",
            "{\"left\":0,\"top\":0,\"right\":2147483647,\"bottom\":20}",
        )
        for (text in hostileRegions) {
            val tree = MiniJson.parse(text).value()
            assertTrue("expected err for $text", Schemas.regionFromJson(tree).error() is ErrStore.BadJson)
        }

        val hostilePaths = listOf(
            "{\"points\":[]}",
            "{\"points\":[{\"x\":1,\"y\":1}]}",
            "{\"points\":[{\"x\":-1,\"y\":1},{\"x\":2,\"y\":2}]}",
        )
        for (text in hostilePaths) {
            val tree = MiniJson.parse(text).value()
            assertTrue("expected err for $text", Schemas.pathFromJson(tree).error() is ErrStore.BadJson)
        }

        val hostileHumanizers = listOf(
            "{\"distribution\":\"Gaussian\",\"enabled\":true,\"intervalDeviationFraction\":0.1,\"radiusPx\":2}",
            "{\"distribution\":\"Triangular\",\"enabled\":true,\"intervalDeviationFraction\":1.5,\"radiusPx\":2}",
            "{\"distribution\":\"Triangular\",\"enabled\":true,\"intervalDeviationFraction\":-0.1,\"radiusPx\":2}",
            "{\"distribution\":\"Triangular\",\"enabled\":true,\"intervalDeviationFraction\":0.1,\"radiusPx\":-1}",
        )
        for (text in hostileHumanizers) {
            val tree = MiniJson.parse(text).value()
            assertTrue("expected err for $text", Schemas.humanizerFromJson(tree).error() is ErrStore.BadJson)
        }

        val hostileTargets = listOf(
            "{\"kind\":\"Unknown\",\"packageName\":\"com.example\"}",
            "{\"kind\":\"ForegroundPackage\",\"packageName\":\"../bad\"}",
        )
        for (text in hostileTargets) {
            val tree = MiniJson.parse(text).value()
            assertTrue("expected err for $text", Schemas.targetSpecFromJson(tree).error() is ErrStore.BadJson)
        }

        val hostileSettings = listOf(
            "{}",
            "{\"firstRunComplete\":false,\"humanizerDefaults\":{\"distribution\":\"Triangular\",\"enabled\":true,\"intervalDeviationFraction\":0.1,\"radiusPx\":2},\"lastBoundProfileId\":\"../bad\",\"localeOverride\":null,\"overlayX\":0,\"overlayY\":0,\"preferredBackend\":\"Automatic\",\"rearmProfileAtBoot\":false,\"restoreOverlayAtBoot\":false}",
            "{\"firstRunComplete\":false,\"humanizerDefaults\":{\"distribution\":\"Triangular\",\"enabled\":true,\"intervalDeviationFraction\":0.1,\"radiusPx\":2},\"lastBoundProfileId\":null,\"localeOverride\":null,\"overlayX\":0,\"overlayY\":0,\"preferredBackend\":\"UnknownBackend\",\"rearmProfileAtBoot\":false,\"restoreOverlayAtBoot\":false}",
        )
        for (text in hostileSettings) {
            val tree = MiniJson.parse(text).value()
            assertTrue("expected err for $text", Schemas.settingsFromJson(tree).error() is ErrStore.BadJson)
        }

        val hostileMacros = listOf(
            "{\"captureScreen\":{\"height\":100,\"width\":100},\"contacts\":[],\"formatVersion\":1,\"id\":\"m1\",\"name\":\"M1\"}",
            "{\"captureScreen\":{\"height\":100,\"width\":100},\"contacts\":[{\"durationNanos\":1,\"offsetNanos\":0,\"point\":{\"x\":100,\"y\":1}}],\"formatVersion\":1,\"id\":\"m1\",\"name\":\"M1\"}",
            "{\"captureScreen\":{\"height\":100,\"width\":100},\"contacts\":[{\"durationNanos\":1,\"offsetNanos\":0,\"point\":{\"x\":1,\"y\":1}}],\"formatVersion\":2,\"id\":\"m1\",\"name\":\"M1\"}",
        )
        for (text in hostileMacros) {
            val tree = MiniJson.parse(text).value()
            assertTrue("expected err for $text", Schemas.macroFromJson(tree).error() is ErrStore.BadJson)
        }

        val invalidBundle = MiniJson.parse(
            "{\"exportedAtEpochMillis\":-1,\"formatVersion\":1,\"macros\":[],\"profiles\":[]}",
        ).value()
        assertTrue(Schemas.bundleFromJson(invalidBundle).error() is ErrStore.BadJson)
    }

    @Test public fun invalidInputsOnSerializeReturnTypedSerializeError() {
        val badHumanizer = HumanizerConfig(enabled = true, radiusPx = -1, intervalDeviationFraction = Double.NaN)
        assertTrue(Schemas.humanizerToJson(badHumanizer).error() is ErrStore.Serialize)
        val badSettings = StoreSettings(lastBoundProfileId = "../evil")
        assertTrue(Schemas.settingsToJson(badSettings).error() is ErrStore.Serialize)
        val badBundle = ExportBundle(formatVersion = 99, exportedAtEpochMillis = 0L, profiles = emptyList(), macros = emptyList())
        assertTrue(Schemas.bundleToJson(badBundle).error() is ErrStore.Serialize)
        val badCosmetics = CosmeticsState(unlockedIds = setOf(""))
        assertTrue(Schemas.cosmeticsToJson(badCosmetics).error() is ErrStore.Serialize)
        // Confirm McError is the boundary type even on error
        val err: McError = Schemas.settingsToJson(badSettings).error()
        assertTrue(err is ErrStore.Serialize)
    }

    private fun roundTripJson(value: JsonValue): JsonValue {
        val text = MiniJson.serialize(value).value()
        return MiniJson.parse(text).value()
    }

    private fun assertProfileEquals(expected: Profile, actual: Profile) {
        assertEquals(expected.id, actual.id)
        assertEquals(expected.name, actual.name)
        assertEquals(expected.targetSpec, actual.targetSpec)
        assertRunConfigEquals(expected.config, actual.config)
    }

    private fun assertRunConfigEquals(expected: RunConfig, actual: RunConfig) {
        assertEquals(expected.mode, actual.mode)
        assertEquals(expected.points, actual.points)
        assertEquals(expected.region, actual.region)
        assertEquals(expected.path?.points, actual.path?.points)
        if (expected.macro == null) {
            assertNull(actual.macro)
        } else {
            assertMacroEquals(expected.macro!!, actual.macro!!)
        }
        assertEquals(expected.periodNanos, actual.periodNanos)
        assertEquals(expected.contactDurationNanos, actual.contactDurationNanos)
        assertEquals(expected.humanizer, actual.humanizer)
        assertEquals(expected.backendPreference, actual.backendPreference)
        assertEquals(expected.pointPeriodsNanos, actual.pointPeriodsNanos)
        assertEquals(expected.pointPhasesNanos, actual.pointPhasesNanos)
        assertEquals(expected.perimeterStepPx, actual.perimeterStepPx)
        assertEquals(expected.repeatCount, actual.repeatCount)
        assertEquals(expected.steps, actual.steps)
        assertEquals(expected.smartStepsEnabled, actual.smartStepsEnabled)
    }

    @Test public fun stepsAndRepeatCountRoundTripAndLegacyDefaultsLoad() {
        val sig = com.protoncracker.klicker.model.UiTargetSignature(
            "com.example.app",
            "com.example.app:id/action",
            "android.widget.Button",
            10,
            20,
            110,
            120,
        )
        val cfg = RunConfig.create(
            mode = ClickMode.Steps,
            repeatCount = 5,
            steps = listOf(
                com.protoncracker.klicker.model.StepItem(60, 70, 5_000_000L, 2_000_000L, sig),
                com.protoncracker.klicker.model.StepItem(120, 140, 0L, 1_500_000L, null),
            ),
            smartStepsEnabled = true,
        ).value()

        val encoded = Schemas.runConfigToJson(cfg).value()
        val decoded = Schemas.runConfigFromJson(encoded).value()
        assertRunConfigEquals(cfg, decoded)

        // Legacy 12-key JSON without repeatCount, steps, smartStepsEnabled
        val legacyJson = """
            {
              "mode": "FreeRun",
              "points": [{"x": 10, "y": 20}],
              "region": null,
              "path": null,
              "macro": null,
              "periodNanos": 20000000,
              "contactDurationNanos": 1000000,
              "humanizer": {
                "enabled": false,
                "radiusPx": 0,
                "intervalDeviationFraction": 0.0,
                "distribution": "Uniform"
              },
              "backendPreference": "Automatic",
              "pointPeriodsNanos": [],
              "pointPhasesNanos": [],
              "perimeterStepPx": 1
            }
        """.trimIndent()
        val parsed = MiniJson.parse(legacyJson).value()
        val legacyCfg = Schemas.runConfigFromJson(parsed, "legacy.klck").value()
        assertEquals(0, legacyCfg.repeatCount)
        assertEquals(emptyList<com.protoncracker.klicker.model.StepItem>(), legacyCfg.steps)
        assertEquals(false, legacyCfg.smartStepsEnabled)
    }

    private fun assertMacroEquals(expected: Macro, actual: Macro) {
        assertEquals(expected.id, actual.id)
        assertEquals(expected.name, actual.name)
        assertEquals(expected.captureScreen.width, actual.captureScreen.width)
        assertEquals(expected.captureScreen.height, actual.captureScreen.height)
        assertEquals(expected.contacts, actual.contacts)
        assertEquals(expected.formatVersion, actual.formatVersion)
    }
}
