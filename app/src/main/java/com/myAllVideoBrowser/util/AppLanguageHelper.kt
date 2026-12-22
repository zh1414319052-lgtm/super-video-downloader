package com.myAllVideoBrowser.util

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.LocaleList
import java.util.Locale

/**
 * Resolves and applies the app's UI language strictly from the FIRST entry
 * of the system's preferred language list:
 * - Any `zh` primary language tag (zh-CN, zh-SG, zh-Hans, zh-Hant, zh-HK, zh-TW, ...) -> Simplified Chinese (zh-CN)
 * - `en` or any other primary language tag (or unavailable) -> English (en)
 *
 * Secondary fallback locales in the system list are intentionally ignored so
 * configurations such as `[en-US, zh-CN]` or `[ja-JP, zh-TW]` stay in English.
 */
object AppLanguageHelper {

    val SIMPLIFIED_CHINESE: Locale = Locale.SIMPLIFIED_CHINESE
    val ENGLISH: Locale = Locale.ENGLISH

    /**
     * Resolves the target locale from the primary language tag string.
     */
    fun resolveTargetLocaleFromTag(languageTag: String?): Locale {
        if (languageTag.isNullOrBlank()) {
            return ENGLISH
        }
        val normalized = languageTag.trim().replace('_', '-').lowercase(Locale.ROOT)
        val primarySubtag = normalized.substringBefore('-')
        return if (primarySubtag == "zh") SIMPLIFIED_CHINESE else ENGLISH
    }

    /**
     * Resolves the target locale strictly from the first item of [locales].
     */
    fun resolveTargetLocale(locales: List<Locale>): Locale {
        val primary = locales.firstOrNull() ?: return ENGLISH
        val tag = primary.toLanguageTag().takeIf { it.isNotBlank() && it != "und" }
            ?: primary.language
        return resolveTargetLocaleFromTag(tag)
    }

    /**
     * Reads the real system primary locale (never the app-overridden locale)
     * and maps it to Simplified Chinese or English.
     */
    fun resolveSystemTargetLocale(): Locale {
        val primary = getSystemPrimaryLocale()
        return if (primary != null) {
            resolveTargetLocale(listOf(primary))
        } else {
            ENGLISH
        }
    }

    fun getSystemPrimaryLocale(): Locale? {
        return try {
            val systemLocales = Resources.getSystem().configuration.locales
            if (!systemLocales.isEmpty) {
                systemLocales.get(0)
            } else {
                val defaultList = LocaleList.getDefault()
                if (!defaultList.isEmpty) defaultList.get(0) else null
            }
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Wraps [base] in a configuration context locked to the single resolved target locale,
     * preserving existing uiMode/theme flags while blocking fallback scanning to secondary locales.
     */
    fun wrapContext(base: Context): Context {
        val targetLocale = resolveSystemTargetLocale()
        return wrapContextWithLocale(base, targetLocale)
    }

    fun wrapContextWithLocale(base: Context, targetLocale: Locale): Context {
        Locale.setDefault(targetLocale)
        // Use a fresh empty Configuration containing ONLY locale + layoutDirection
        // so uiMode (Day/Night) is never frozen across AppCompat DayNight switches.
        val config = Configuration()
        config.setLocales(LocaleList(targetLocale))
        config.setLayoutDirection(targetLocale)
        return base.createConfigurationContext(config)
    }

    /**
     * Refreshes an existing context's configuration when the system language changes.
     */
    @Suppress("DEPRECATION")
    fun applyToContextResources(context: Context): Locale {
        val targetLocale = resolveSystemTargetLocale()
        Locale.setDefault(targetLocale)
        val resources = context.resources
        val config = Configuration(resources.configuration)
        val currentFirst = if (!config.locales.isEmpty) config.locales.get(0) else null
        if (currentFirst != targetLocale || config.locales.size() != 1) {
            config.setLocales(LocaleList(targetLocale))
            config.setLayoutDirection(targetLocale)
            resources.updateConfiguration(config, resources.displayMetrics)
        }
        return targetLocale
    }

    fun localizedContext(context: Context): Context {
        return wrapContext(context)
    }
}
