package com.protoncracker.klicker.app.locale

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/** Supported application locales matching res/values, values-pt-rBR, and values-es. */
public enum class SupportedLocale(public val tag: String?) {
    System(null),
    English("en"),
    PortugueseBrazil("pt-BR"),
    Spanish("es"),
}

/** Owns the active locale override tag and applies platform/context configuration safely. */
public class LocaleController(initialTag: String? = null) {
    private val _currentTagFlow: MutableStateFlow<String?> = MutableStateFlow(normalizeTag(initialTag))
    public val currentTagFlow: StateFlow<String?> = _currentTagFlow.asStateFlow()

    /** Normalizes a persisted or user-supplied locale tag to one of SupportedLocale or null (system).
     * Inputs: nullable tag string.
     * Returns: canonical tag string ("en", "pt-BR", "es") or null for System/unsupported tags.
     * Errors: none. Side effects: none. */
    public fun normalizeTag(tag: String?): String? {
        if (tag.isNullOrBlank()) return null
        val trimmed = tag.trim().replace('_', '-')
        for (i in SupportedLocale.entries.indices) {
            val candidate = SupportedLocale.entries[i].tag ?: continue
            if (candidate.equals(trimmed, ignoreCase = true)) {
                return candidate
            }
        }
        return null
    }

    /** Applies [tag] (or clears override when null) and updates [currentTagFlow].
     * Inputs: Android Context and nullable locale tag.
     * Returns: Unit.
     * Errors: none; platform failures are safely ignored.
     * Side effects: updates LocaleManager.applicationLocales on API 33+ and updates currentTagFlow. */
    public fun applyOverride(context: Context, tag: String?) {
        val normalized = normalizeTag(tag)
        _currentTagFlow.value = normalized
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                val manager = context.getSystemService(LocaleManager::class.java)
                if (manager != null) {
                    manager.applicationLocales = if (normalized == null) {
                        LocaleList.getEmptyLocaleList()
                    } else {
                        LocaleList.forLanguageTags(normalized)
                    }
                }
            } catch (_: Throwable) {
                // Fallback to Context wrapping when LocaleManager is unavailable.
            }
        }
    }

    /** Wraps [base] with a Configuration override for [tag] on pre-API 33 or configuration attachment.
     * Inputs: base Context and nullable locale tag.
     * Returns: wrapped Context if [tag] resolves to a supported locale, otherwise [base].
     * Errors: none. Side effects: none on caller state. */
    public fun wrapContext(base: Context, tag: String?): Context {
        val normalized = normalizeTag(tag) ?: return base
        return try {
            val locale = Locale.forLanguageTag(normalized)
            val config = Configuration(base.resources.configuration)
            config.setLocale(locale)
            config.setLocales(LocaleList(locale))
            base.createConfigurationContext(config)
        } catch (_: Throwable) {
            base
        }
    }
}
