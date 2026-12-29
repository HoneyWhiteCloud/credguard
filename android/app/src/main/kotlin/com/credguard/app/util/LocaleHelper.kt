package com.credguard.app.util

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.core.content.edit
import java.util.Locale

enum class AppLanguage(val tag: String) {
    SYSTEM("system"),
    ZH_CN("zh-CN"),
    ZH_TW("zh-TW"),
    EN("en");

    fun toDaemonLanguage(): String = when (this) {
        SYSTEM -> "auto"
        ZH_CN -> "zh-CN"
        ZH_TW -> "zh-TW"
        EN -> "en"
    }

    companion object {
        fun fromTag(tag: String?): AppLanguage {
            if (tag.isNullOrBlank()) return SYSTEM
            val locale = Locale.forLanguageTag(tag.trim().replace('_', '-'))
            return when (locale.language) {
                "en" -> EN
                "zh" -> when {
                    locale.script == "Hant" -> ZH_TW
                    locale.script == "Hans" -> ZH_CN
                    locale.country in setOf("TW", "HK", "MO") -> ZH_TW
                    locale.country in setOf("CN", "SG") -> ZH_CN
                    else -> SYSTEM
                }
                else -> SYSTEM
            }
        }
    }
}

object LocaleHelper {
    private const val PREFS_NAME = "credguard_prefs"
    private const val KEY_LANG = "app_language"

    fun getSelectedLanguage(context: Context): AppLanguage {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val lm = context.getSystemService(LocaleManager::class.java)
            val locales = lm?.applicationLocales
            if (locales != null && !locales.isEmpty) {
                return AppLanguage.fromTag(locales[0]?.toLanguageTag())
            }
            return AppLanguage.SYSTEM
        }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return AppLanguage.fromTag(prefs.getString(KEY_LANG, AppLanguage.SYSTEM.tag))
    }

    fun applyLanguage(activity: Activity, language: AppLanguage) {
        val prefs = activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit { putString(KEY_LANG, language.tag) }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val lm = activity.getSystemService(LocaleManager::class.java)
            lm?.applicationLocales = if (language == AppLanguage.SYSTEM) {
                LocaleList.getEmptyLocaleList()
            } else {
                LocaleList.forLanguageTags(language.tag)
            }
        } else {
            if (language == AppLanguage.SYSTEM) {
                // The activity is still wrapped in the old locale until recreation.
                activity.applicationContext.resources.configuration.locales[0]?.let { Locale.setDefault(it) }
            }
            activity.recreate()
        }
    }

    fun wrapContext(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return base
        }
        val prefs = base.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lang = AppLanguage.fromTag(prefs.getString(KEY_LANG, AppLanguage.SYSTEM.tag))
        if (lang == AppLanguage.SYSTEM) {
            return base
        }
        val locale = Locale.forLanguageTag(lang.tag)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }
}
