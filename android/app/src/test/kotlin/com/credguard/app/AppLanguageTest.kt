package com.credguard.app

import com.credguard.app.util.AppLanguage
import org.junit.Assert.assertEquals
import org.junit.Test

class AppLanguageTest {
    @Test
    fun savedPreferencesAndSystemLanguageTagsResolveToTheSameSelection() {
        AppLanguage.entries.forEach { assertEquals(it, AppLanguage.fromTag(it.tag)) }
        assertEquals(AppLanguage.ZH_CN, AppLanguage.fromTag("zh_CN"))
        assertEquals(AppLanguage.ZH_TW, AppLanguage.fromTag("zh_HK"))
        assertEquals(AppLanguage.EN, AppLanguage.fromTag(" en-GB "))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromTag(null))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromTag("fr-FR"))
    }

    @Test
    fun explicitChineseScriptWinsOverRegion() {
        assertEquals(AppLanguage.ZH_TW, AppLanguage.fromTag("zh-Hant-CN"))
        assertEquals(AppLanguage.ZH_CN, AppLanguage.fromTag("zh-Hans-HK"))
        assertEquals(AppLanguage.ZH_TW, AppLanguage.fromTag("zh-Hant-TW"))
        assertEquals(AppLanguage.ZH_CN, AppLanguage.fromTag("zh-hans-cn"))
    }
}
