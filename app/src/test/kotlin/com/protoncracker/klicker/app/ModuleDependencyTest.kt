package com.protoncracker.klicker.app

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

public class ModuleDependencyTest {
    @Test
    public fun allEightModulesComplyWithDependencyAndPurityPolicy() {
        val repoRoot = findRepoRoot()
        val pureJvmModules = listOf(
            "core-model",
            "core-engine",
            "core-store",
            "backend-api",
        )
        val allModules = pureJvmModules + listOf(
            "backend-a11y",
            "backend-shizuku",
            "backend-root",
            "app",
        )

        val violations = mutableListOf<String>()

        for (module in allModules) {
            val gradleFile = File(repoRoot, "$module/build.gradle.kts")
            assertTrue("Missing build.gradle.kts for $module", gradleFile.isFile)
            val content = gradleFile.readText()
            violations.addAll(checkGradlePolicy(module, content, pureJvmModules))
        }

        for (module in pureJvmModules) {
            val srcDir = File(repoRoot, "$module/src/main/kotlin")
            if (!srcDir.isDirectory) continue
            srcDir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { ktFile ->
                    val imports = extractImports(ktFile.readText())
                    for (imp in imports) {
                        if (imp.startsWith("android.") || imp.startsWith("androidx.")) {
                            violations.add("Pure module '$module' imports Android class '$imp' in ${ktFile.name}")
                        }
                    }
                }
        }

        // Klicker ships no ads: :app source must never import an ad SDK.
        val appMainSrc = File(repoRoot, "app/src/main/kotlin")
        if (appMainSrc.isDirectory) {
            appMainSrc.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { ktFile ->
                    val imports = extractImports(ktFile.readText())
                    for (imp in imports) {
                        if (imp.startsWith("com.google.android.gms") || imp.startsWith("com.google.ads")) {
                            violations.add("Common :app code imports ad SDK '$imp' in ${ktFile.name}")
                        }
                    }
                }
        }

        // No ads module may come back into the build.
        val settingsGradle = File(repoRoot, "settings.gradle.kts").readText()
        if (settingsGradle.contains(":ads-")) {
            violations.add("settings.gradle.kts must not include any :ads-* module")
        }

        assertTrue("Module dependency policy violations:\n${violations.joinToString("\n")}", violations.isEmpty())
    }

    @Test
    public fun hostileGradleConfigurationsAreRejectedByPolicyCheck() {
        val pureJvmModules = listOf("core-model", "core-engine", "core-store", "backend-api")
        val hostileCoreEngine = """
            plugins { alias(libs.plugins.android.library) }
            dependencies {
                implementation(libs.shizuku.api)
                implementation("androidx.datastore:datastore-preferences:1.1.0")
            }
        """.trimIndent()
        val coreViolations = checkGradlePolicy("core-engine", hostileCoreEngine, pureJvmModules)
        assertFalse("Hostile core-engine Gradle must fail", coreViolations.isEmpty())
        assertTrue(coreViolations.any { it.contains("kotlin.jvm") })
        assertTrue(coreViolations.any { it.contains("shizuku") })
        assertTrue(coreViolations.any { it.contains("datastore") })

        val hostileApp = """
            plugins { alias(libs.plugins.android.application) }
            dependencies {
                implementation(libs.play.services.ads)
                implementation("com.google.code.gson:gson:2.11.0")
            }
        """.trimIndent()
        val appViolations = checkGradlePolicy("app", hostileApp, pureJvmModules)
        assertFalse("Hostile app Gradle must fail", appViolations.isEmpty())
        assertTrue(appViolations.any { it.contains("play-services-ads") || it.contains("gms") })
        assertTrue(appViolations.any { it.contains("JSON") || it.contains("gson") })
    }

    private fun checkGradlePolicy(
        module: String,
        gradleText: String,
        pureJvmModules: List<String>,
    ): List<String> {
        val violations = mutableListOf<String>()
        if (module in pureJvmModules) {
            if (!gradleText.contains("kotlin.jvm") && !gradleText.contains("kotlin(\"jvm\")")) {
                violations.add("$module must apply kotlin.jvm plugin")
            }
            if (gradleText.contains("android.library") || gradleText.contains("android.application")) {
                violations.add("$module must not apply any Android plugin")
            }
        }
        if (module != "backend-shizuku" &&
            (gradleText.contains("libs.shizuku.") || gradleText.contains("dev.rikka.shizuku"))
        ) {
            violations.add("Shizuku dependency is permitted only in :backend-shizuku (found in $module)")
        }
        if (gradleText.contains("play-services-ads") ||
            gradleText.contains("play.services.ads") ||
            gradleText.contains("com.google.android.gms")
        ) {
            violations.add("Play Services / gms dependencies are prohibited: Klicker ships no ads (found in $module)")
        }
        if (gradleText.contains("datastore")) {
            violations.add("androidx.datastore is prohibited (found in $module)")
        }
        val forbiddenThirdParty = listOf("gson", "moshi", "kotlinx-serialization", "jackson", "room", "hilt", "koin", "dagger")
        for (lib in forbiddenThirdParty) {
            if (gradleText.contains(lib, ignoreCase = true)) {
                violations.add("Prohibited JSON/persistence/DI dependency '$lib' found in $module")
            }
        }
        return violations
    }

    private fun extractImports(source: String): List<String> =
        source.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("import ") }
            .map { it.removePrefix("import ").trim() }
            .toList()

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile && File(dir, "app/build.gradle.kts").isFile) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Could not locate MasterClicker repository root from user.dir=${System.getProperty("user.dir")}")
    }
}
