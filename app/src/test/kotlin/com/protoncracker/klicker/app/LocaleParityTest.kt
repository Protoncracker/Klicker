package com.protoncracker.klicker.app

import java.io.File
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

public class LocaleParityTest {
    @Test
    public fun allThreeLocalesHaveExactKeyParityAndValidTranslations() {
        val repoRoot = findRepoRoot()
        val resDir = File(repoRoot, "app/src/main/res")
        val localeFiles = mapOf(
            "en" to File(resDir, "values/strings.xml"),
            "pt-rBR" to File(resDir, "values-pt-rBR/strings.xml"),
            "es" to File(resDir, "values-es/strings.xml"),
        )

        for ((locale, file) in localeFiles) {
            assertTrue("Missing strings.xml for $locale at ${file.path}", file.isFile)
        }

        val parsed = localeFiles.mapValues { (_, file) -> parseStringsXml(file.readText()) }
        val errors = validateLocaleParity(parsed)
        assertTrue("Locale parity violations:\n${errors.joinToString("\n")}", errors.isEmpty())
    }

    @Test
    public fun hostileLocaleCasesAreRejected() {
        val baseEn = parseStringsXml(
            """
            <resources>
                <string name="app_name">Klicker</string>
                <string name="greeting_fmt">Hello %1${'$'}s (%2${'$'}d)</string>
                <string name="status_ok">Ready</string>
                <string name="untranslated_sample">Tap to configure target</string>
            </resources>
            """.trimIndent(),
        )
        val hostilePt = parseStringsXml(
            """
            <resources>
                <string name="app_name">Klicker</string>
                <string name="greeting_fmt">Olá %1${'$'}d</string>
                <string name="status_ok">Pronto</string>
                <string name="status_ok">Duplicated</string>
                <string name="untranslated_sample">Tap to configure target</string>
                <string name="extra_only">Extra</string>
                <string name="empty_val">   </string>
            </resources>
            """.trimIndent(),
        )
        val hostileEs = parseStringsXml(
            """
            <resources>
                <string name="app_name">Klicker</string>
                <string name="greeting_fmt">Hola %1${'$'}s (%2${'$'}d)</string>
                <string name="status_ok">Nunca será cerrado para evadir detección</string>
                <string name="untranslated_sample">Toca para configurar el objetivo</string>
            </resources>
            """.trimIndent(),
        )

        val errors = validateLocaleParity(mapOf("en" to baseEn, "pt-rBR" to hostilePt, "es" to hostileEs))
        assertFalse("Hostile locale inputs must fail validation", errors.isEmpty())
        assertTrue(errors.any { it.contains("Duplicate key") })
        assertTrue(errors.any { it.contains("Extra key") })
        assertTrue(errors.any { it.contains("Empty value") })
        assertTrue(errors.any { it.contains("Format specifier mismatch") })
        assertTrue(errors.any { it.contains("Untranslated value") })
        assertTrue(errors.any { it.contains("Forbidden claim") })
    }

    private data class ParsedStrings(
        val entries: Map<String, String>,
        val duplicates: List<String>,
        val emptyKeys: List<String>,
    )

    private fun parseStringsXml(xmlContent: String): ParsedStrings {
        val factory = DocumentBuilderFactory.newInstance().apply {
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        val doc = factory.newDocumentBuilder().parse(xmlContent.byteInputStream())
        val nodes = doc.documentElement.getElementsByTagName("string")

        val entries = LinkedHashMap<String, String>()
        val duplicates = mutableListOf<String>()
        val emptyKeys = mutableListOf<String>()

        for (i in 0 until nodes.length) {
            val elem = nodes.item(i) as? Element ?: continue
            val key = elem.getAttribute("name")
            if (key.isBlank()) continue
            val value = elem.textContent ?: ""
            if (entries.containsKey(key)) {
                duplicates.add(key)
            }
            entries[key] = value
            if (value.isBlank()) {
                emptyKeys.add(key)
            }
        }
        return ParsedStrings(entries = entries, duplicates = duplicates, emptyKeys = emptyKeys)
    }

    private fun validateLocaleParity(locales: Map<String, ParsedStrings>): List<String> {
        val errors = mutableListOf<String>()
        val en = locales["en"] ?: return listOf("Missing English baseline locale")

        for ((loc, parsed) in locales) {
            for (dup in parsed.duplicates) {
                errors.add("[$loc] Duplicate key: $dup")
            }
            for (empty in parsed.emptyKeys) {
                errors.add("[$loc] Empty value for key: $empty")
            }
            for ((key, value) in parsed.entries) {
                if (FORBIDDEN_CLAIM_RE.containsMatchIn(value)) {
                    errors.add("[$loc] Forbidden claim in '$key': $value")
                }
            }
        }

        val enKeys = en.entries.keys
        for (loc in listOf("pt-rBR", "es")) {
            val target = locales[loc]
            if (target == null) {
                errors.add("Missing locale: $loc")
                continue
            }
            val targetKeys = target.entries.keys
            for (missing in (enKeys - targetKeys).sorted()) {
                errors.add("[$loc] Missing key: $missing")
            }
            for (extra in (targetKeys - enKeys).sorted()) {
                errors.add("[$loc] Extra key not in English baseline: $extra")
            }
            for (key in (enKeys intersect targetKeys).sorted()) {
                val enVal = en.entries.getValue(key)
                val locVal = target.entries.getValue(key)
                val enSpecs = extractFormatSpecs(enVal).sorted()
                val locSpecs = extractFormatSpecs(locVal).sorted()
                if (enSpecs != locSpecs) {
                    errors.add("[$loc] Format specifier mismatch for '$key': en=$enSpecs vs $loc=$locSpecs")
                }
                if (key !in CANONICAL_LEXICON_KEYS && enVal == locVal) {
                    val stripped = FMT_SPEC_RE.replace(enVal, "")
                    if (stripped.any { it.isLetter() }) {
                        errors.add("[$loc] Untranslated value identical to English for '$key': $locVal")
                    }
                }
            }
        }

        return errors
    }

    private fun extractFormatSpecs(text: String): List<String> =
        FMT_SPEC_RE.findAll(text)
            .map { it.value }
            .filter { it != "%%" }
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

    private companion object {
        val CANONICAL_LEXICON_KEYS = setOf(
            "app_name",
            "nav_humanizer",
            "humanizer_title",
            "nav_backends",
            "field_macro",
            "humanizer_dist_triangular",
            "mode_name_freerun",
            "mode_name_multipoint",
            "mode_name_synchronous",
            "mode_name_longclick",
            "mode_name_replay",
            "mode_name_slidingclick",
            "mode_name_perimeterclick",
            "mode_name_regionclick",
            "backend_name_a11y",
            "backend_name_shizuku",
            "backend_name_root",
        )
        val FMT_SPEC_RE = Regex("""%(?:\d+\$)?[-#+ 0,(]*(?:\d+)?(?:\.\d+)?[a-zA-Z%]""")
        val FORBIDDEN_CLAIM_RE = Regex(
            """\b(?:conceal\w*|evad\w*|evasion|undetect\w*|bypass\w*|stealth\w*|anti-detect\w*|cannot\s+be\s+killed|never\s+killed|unkillable|resists?\s+being\s+killed|ocultar(?:se|\s+la\s+presencia|\s+a\s+presen[çc]a|\s+detec\w*)|evadir\w*|evas[ií][oó]n|indetect\w*|eludir\w*|burlar\w*|camuflar\w*|disfar[çc]ar\w*|disimular\w*|imposible\s+de\s+(?:cerrar|matar)|nunca\s+ser[aá]\s+cerrad[oa]|n[aã]o\s+pode\s+ser\s+(?:encerrad[oa]|mort[oa])|imposs[ií]vel\s+de\s+encerrar)\b""",
            RegexOption.IGNORE_CASE,
        )
    }
}
