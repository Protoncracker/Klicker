package com.protoncracker.klicker.app

import java.io.File
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element

public class ManifestExportTest {
    @Test
    public fun rawModuleManifestsRespectExportAndPermissionContracts() {
        val repoRoot = findRepoRoot()
        val manifestPaths = listOf(
            "app/src/main/AndroidManifest.xml",
            "backend-a11y/src/main/AndroidManifest.xml",
            "backend-shizuku/src/main/AndroidManifest.xml",
            "backend-root/src/main/AndroidManifest.xml",
        )

        val appOwnedExported = mutableSetOf<String>()
        var sawBootReceiver = false
        var sawShizukuProvider = false

        for (relPath in manifestPaths) {
            val file = File(repoRoot, relPath)
            assertTrue("Expected manifest to exist: $relPath", file.isFile)
            val result = inspectManifest(file.readText(), checkInternetForbidden = true)
            assertTrue("Manifest violations in $relPath: ${result.violations}", result.violations.isEmpty())
            appOwnedExported.addAll(result.appOwnedExportedComponents)
            if (result.bootReceiverSeen) sawBootReceiver = true
            if (result.shizukuProviderSeen) sawShizukuProvider = true
        }

        assertEquals(
            setOf(
                "com.protoncracker.klicker.app.MainActivity",
                "com.protoncracker.klicker.backend.a11y.KlickerService",
            ),
            appOwnedExported,
        )
        assertTrue("BootReceiver must be declared in app manifest", sawBootReceiver)
        assertTrue("ShizukuProvider must be declared in backend-shizuku manifest", sawShizukuProvider)
    }

    @Test
    public fun mergedManifestsIfPresentRespectExportAndPermissionContracts() {
        val repoRoot = findRepoRoot()
        val intermediates = File(repoRoot, "app/build/intermediates")
        if (!intermediates.isDirectory) {
            return
        }
        val mergedManifests = intermediates.walkTopDown()
            .filter {
                it.isFile &&
                    it.name == "AndroidManifest.xml" &&
                    it.absolutePath.replace('\\', '/').contains("merged_manifest")
            }
            .toList()

        for (manifest in mergedManifests) {
            val normalizedPath = manifest.absolutePath.replace('\\', '/').lowercase()
            if (normalizedPath.contains("androidtest")) {
                continue
            }
            val result = inspectManifest(manifest.readText(), checkInternetForbidden = true)
            assertTrue(
                "Merged manifest violations in ${manifest.path}: ${result.violations}",
                result.violations.isEmpty(),
            )
            assertEquals(
                "Unexpected app-owned exported components in ${manifest.path}",
                setOf(
                    "com.protoncracker.klicker.app.MainActivity",
                    "com.protoncracker.klicker.backend.a11y.KlickerService",
                ),
                result.appOwnedExportedComponents,
            )
            assertTrue("BootReceiver missing in ${manifest.path}", result.bootReceiverSeen)
        }
    }

    @Test
    public fun hostileExportedReceiverAndProhibitedPermissionsAreRejected() {
        val hostileManifest = """
            <?xml version="1.0" encoding="utf-8"?>
            <manifest xmlns:android="http://schemas.android.com/apk/res/android">
                <uses-permission android:name="android.permission.QUERY_ALL_PACKAGES" />
                <uses-permission android:name="android.permission.INTERNET" />
                <application>
                    <receiver
                        android:name=".app.resilience.BootReceiver"
                        android:exported="true" />
                    <provider
                        android:name="rikka.shizuku.ShizukuProvider"
                        android:exported="true" />
                </application>
            </manifest>
        """.trimIndent()

        val result = inspectManifest(hostileManifest, checkInternetForbidden = true)
        assertFalse("Hostile manifest must produce violations", result.violations.isEmpty())
        assertTrue(result.violations.any { it.contains("QUERY_ALL_PACKAGES") })
        assertTrue(result.violations.any { it.contains("INTERNET") })
        assertTrue(result.violations.any { it.contains("BootReceiver") })
        assertTrue(result.violations.any { it.contains("ShizukuProvider") })
    }

    private data class InspectionResult(
        val appOwnedExportedComponents: Set<String>,
        val bootReceiverSeen: Boolean,
        val shizukuProviderSeen: Boolean,
        val violations: List<String>,
    )

    private fun inspectManifest(xmlContent: String, checkInternetForbidden: Boolean): InspectionResult {
        val doc = parseXml(xmlContent)
        val root = doc.documentElement
        val pkg = root.getAttribute("package").takeIf { it.isNotBlank() } ?: ROOT_PACKAGE
        val violations = mutableListOf<String>()

        val forbiddenAlways = setOf(
            "android.permission.QUERY_ALL_PACKAGES",
            "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
            "android.permission.FOREGROUND_SERVICE",
            "android.permission.WRITE_EXTERNAL_STORAGE",
            "android.permission.READ_EXTERNAL_STORAGE",
            "android.permission.MANAGE_EXTERNAL_STORAGE",
        )

        val permNodes = root.getElementsByTagName("uses-permission")
        for (i in 0 until permNodes.length) {
            val elem = permNodes.item(i) as? Element ?: continue
            if (elem.getAttributeNS(TOOLS_NS, "node") == "remove") {
                continue
            }
            val permName = elem.getAttributeNS(ANDROID_NS, "name")
            if (permName in forbiddenAlways) {
                violations.add("Prohibited permission declared: $permName")
            }
            if (checkInternetForbidden && permName == "android.permission.INTERNET") {
                violations.add("Prohibited INTERNET permission declared")
            }
        }

        val exportedAppComponents = mutableSetOf<String>()
        var bootReceiverSeen = false
        var shizukuProviderSeen = false

        val componentTags = listOf("activity", "service", "receiver", "provider")
        for (tag in componentTags) {
            val nodes = root.getElementsByTagName(tag)
            for (i in 0 until nodes.length) {
                val elem = nodes.item(i) as? Element ?: continue
                val rawName = elem.getAttributeNS(ANDROID_NS, "name")
                val resolvedName = resolveComponentName(rawName, pkg)
                val exportedAttr = elem.getAttributeNS(ANDROID_NS, "exported")

                if (resolvedName.startsWith(ROOT_PACKAGE)) {
                    if (exportedAttr.isBlank()) {
                        violations.add("Missing explicit android:exported on $tag $resolvedName")
                    }
                    if (exportedAttr == "true") {
                        exportedAppComponents.add(resolvedName)
                        if (resolvedName !in ALLOWED_APP_EXPORTED) {
                            violations.add("Unexpected exported app component: $resolvedName")
                        }
                    }
                }

                if (resolvedName == BOOT_RECEIVER) {
                    bootReceiverSeen = true
                    if (exportedAttr != "false") {
                        violations.add("BootReceiver must declare android:exported=\"false\", was '$exportedAttr'")
                    }
                }

                if (resolvedName == SHIZUKU_PROVIDER) {
                    shizukuProviderSeen = true
                    val perm = elem.getAttributeNS(ANDROID_NS, "permission")
                    if (perm != "android.permission.INTERACT_ACROSS_USERS_FULL") {
                        violations.add("ShizukuProvider must require INTERACT_ACROSS_USERS_FULL, was '$perm'")
                    }
                }
            }
        }

        return InspectionResult(
            appOwnedExportedComponents = exportedAppComponents,
            bootReceiverSeen = bootReceiverSeen,
            shizukuProviderSeen = shizukuProviderSeen,
            violations = violations,
        )
    }

    private fun resolveComponentName(rawName: String, pkg: String): String = when {
        rawName.startsWith(".") -> pkg + rawName
        !rawName.contains(".") -> "$pkg.$rawName"
        else -> rawName
    }

    private fun parseXml(xmlContent: String): Document {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        return factory.newDocumentBuilder().parse(xmlContent.byteInputStream())
    }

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

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
        const val TOOLS_NS = "http://schemas.android.com/tools"
        const val ROOT_PACKAGE = "com.protoncracker.klicker"
        const val BOOT_RECEIVER = "com.protoncracker.klicker.app.resilience.BootReceiver"
        const val SHIZUKU_PROVIDER = "rikka.shizuku.ShizukuProvider"
        val ALLOWED_APP_EXPORTED = setOf(
            "com.protoncracker.klicker.app.MainActivity",
            "com.protoncracker.klicker.backend.a11y.KlickerService",
        )
    }
}
