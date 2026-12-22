package com.myAllVideoBrowser.util

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class AppLanguageHelperTest {

    @Test
    fun resolveTargetLocale_chineseVariantsMapToSimplifiedChinese() {
        val tags = listOf("zh", "zh-CN", "zh-SG", "zh-Hans", "zh-Hant", "zh-HK", "zh-TW", "ZH_tw")
        for (tag in tags) {
            assertEquals(
                "Expected zh-CN for $tag",
                AppLanguageHelper.SIMPLIFIED_CHINESE,
                AppLanguageHelper.resolveTargetLocaleFromTag(tag)
            )
        }
    }

    @Test
    fun resolveTargetLocale_englishAndOtherPrimaryTagsMapToEnglish() {
        val tags = listOf("en", "en-US", "en-GB", "ja-JP", "ko-KR", "fr-FR", "de-DE", "", null)
        for (tag in tags) {
            assertEquals(
                "Expected en for $tag",
                AppLanguageHelper.ENGLISH,
                AppLanguageHelper.resolveTargetLocaleFromTag(tag)
            )
        }
    }

    @Test
    fun resolveTargetLocale_usesOnlyFirstLocaleAndIgnoresSecondaryChinese() {
        assertEquals(
            AppLanguageHelper.ENGLISH,
            AppLanguageHelper.resolveTargetLocale(listOf(Locale.US, Locale.SIMPLIFIED_CHINESE))
        )
        assertEquals(
            AppLanguageHelper.ENGLISH,
            AppLanguageHelper.resolveTargetLocale(listOf(Locale.JAPAN, Locale.TRADITIONAL_CHINESE))
        )
        assertEquals(
            AppLanguageHelper.SIMPLIFIED_CHINESE,
            AppLanguageHelper.resolveTargetLocale(listOf(Locale.TRADITIONAL_CHINESE, Locale.US))
        )
    }

    @Test
    fun cleanFileNameOrEmpty_preservesChineseAndRejectsEmptyOrIllegalOnly() {
        assertEquals("大象梦境", FileNameCleaner.cleanFileNameOrEmpty("  大象梦境.mp4  ", "mp4"))
        assertEquals("my_audio_track", FileNameCleaner.cleanFileNameOrEmpty("my audio track.mp3", "mp3"))
        assertEquals("", FileNameCleaner.cleanFileNameOrEmpty("   ", "mp4"))
        assertEquals("", FileNameCleaner.cleanFileNameOrEmpty("/\\:*?\"<>|...", "mp4"))
    }
}
