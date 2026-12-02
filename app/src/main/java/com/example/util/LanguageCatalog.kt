package com.example.util

import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetManager
import android.content.res.Configuration
import android.content.res.Resources
import java.util.Locale

data class WorldLanguageOption(
    val code: String,
    val englishName: String,
    val nativeName: String
)

data class CountryRegionOption(
    val code: String,
    val displayName: String
)

private class LocalizedActivityContextWrapper(
    base: Context,
    private val localizedDelegate: Context
) : ContextWrapper(base) {
    override fun getResources(): Resources = localizedDelegate.resources
    override fun getAssets(): AssetManager = localizedDelegate.assets
    override fun getTheme(): Resources.Theme = baseContext.theme
}

object LanguageCatalog {

    val systemDefault = WorldLanguageOption(
        code = "",
        englishName = "System Default",
        nativeName = "Follow device language"
    )

    val allWorldLanguages: List<WorldLanguageOption> by lazy {
        val byTag = LinkedHashMap<String, WorldLanguageOption>()

        // 1. Every ISO 639 language code in the world (2- and 3-letter codes)
        for (isoCode in Locale.getISOLanguages()) {
            val locale = Locale.forLanguageTag(isoCode)
            val tag = locale.toLanguageTag().ifBlank { isoCode }
            val english = locale.getDisplayLanguage(Locale.ENGLISH).trim()
            if (english.isBlank() || english.equals(tag, ignoreCase = true)) continue
            val native = locale.getDisplayLanguage(locale).trim().ifBlank { english }
            byTag.putIfAbsent(
                tag.lowercase(Locale.ROOT),
                WorldLanguageOption(
                    code = tag,
                    englishName = english.replaceFirstChar { it.titlecase(Locale.ENGLISH) },
                    nativeName = native.replaceFirstChar { it.titlecase(locale) }
                )
            )
        }

        // 2. Include available regional variants where distinct (e.g. zh-CN, zh-TW, pt-BR, es-419, en-IN)
        for (locale in Locale.getAvailableLocales()) {
            val lang = locale.language
            if (lang.isBlank()) continue
            val tag = locale.toLanguageTag()
            if (tag.isBlank() || tag == "und") continue
            val english = locale.getDisplayName(Locale.ENGLISH).trim()
            if (english.isBlank() || english.equals(tag, ignoreCase = true)) continue
            val native = locale.getDisplayName(locale).trim().ifBlank { english }
            byTag.putIfAbsent(
                tag.lowercase(Locale.ROOT),
                WorldLanguageOption(
                    code = tag,
                    englishName = english,
                    nativeName = native
                )
            )
        }

        listOf(systemDefault) + byTag.values.sortedBy { it.englishName.lowercase(Locale.ROOT) }
    }

    val allRegions: List<CountryRegionOption> by lazy {
        Locale.getISOCountries()
            .map { code ->
                val loc = Locale("", code)
                CountryRegionOption(
                    code = code,
                    displayName = loc.getDisplayCountry(Locale.ENGLISH).ifBlank { code }
                )
            }
            .sortedBy { it.displayName }
    }

    fun findByCode(code: String): WorldLanguageOption {
        if (code.isBlank()) return systemDefault
        return allWorldLanguages.firstOrNull { it.code.equals(code, ignoreCase = true) }
            ?: WorldLanguageOption(
                code = code,
                englishName = Locale.forLanguageTag(code).getDisplayName(Locale.ENGLISH).ifBlank { code },
                nativeName = Locale.forLanguageTag(code).getDisplayName(Locale.forLanguageTag(code)).ifBlank { code }
            )
    }

    fun resolveApiLanguageCode(languageTag: String): String {
        val raw = languageTag.ifBlank { Locale.getDefault().toLanguageTag() }
        return raw.substringBefore('-').ifBlank { "en" }
    }

    fun applyLocale(base: Context, languageTag: String): Context {
        val sysLocales = Resources.getSystem().configuration.locales
        val targetLocale = if (languageTag.isBlank()) {
            if (!sysLocales.isEmpty) sysLocales[0] else Locale.ENGLISH
        } else {
            Locale.forLanguageTag(languageTag)
        }
        Locale.setDefault(targetLocale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(targetLocale)
        val localizedConfigContext = base.createConfigurationContext(config)
        return LocalizedActivityContextWrapper(base, localizedConfigContext)
    }
}
