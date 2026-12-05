package com.example.deeplviewer

import com.example.deeplviewer.helper.UrlHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlHelperTest {
    @Test
    fun savedRegionalLanguagesProduceHashStartUrlsAndSharedTextUrls() {
        val languages = listOf("en-US", "en-GB", "pt-BR", "pt-PT", "zh-Hans", "zh-Hant", "es-419", "de-DE", "de-CH", "fr-CA")
        val text = "Hello / + # %\nworld"
        for (language in languages) {
            for (stored in listOf(language.lowercase(java.util.Locale.US), language.uppercase(java.util.Locale.US), language)) {
                for (param in listOf("/l/ru/$stored", "#ru/$stored/")) {
                    val url = UrlHelper.buildPageUrl("translator", param, deviceLanguage = "en")
                    assertEquals("https://www.deepl.com/translator#ru/$language/", url)
                    assertEquals(url, UrlHelper.buildWebViewUrl(url, ""))
                    val saved = UrlHelper.extractUrlParam(url)
                    assertEquals(url, UrlHelper.buildPageUrl("translator", saved, deviceLanguage = "en"))
                    val sharedUrl = UrlHelper.buildWebViewUrl(url, text)
                    org.junit.Assert.assertTrue(sharedUrl.startsWith("https://www.deepl.com/translator#ru/$language/"))
                    assertEquals(text, UrlHelper.extractText(sharedUrl))
                    assertEquals("https://www.deepl.com/write", UrlHelper.buildPageUrl("write", saved, deviceLanguage = "en"))
                }
            }
        }
    }

    @Test
    fun sourceScriptAndDefaultTargetUseCanonicalCase() {
        assertEquals("https://www.deepl.com/translator#zh-Hant/en-US/",
            UrlHelper.buildPageUrl("translator", "/l/ZH-HANT/en-us", deviceLanguage = "en"))
        assertEquals("https://www.deepl.com/translator#en/pt-BR/",
            UrlHelper.buildPageUrl("translator", null, deviceLanguage = "pt-br"))
        assertEquals("https://www.deepl.com/translator#en/de/",
            UrlHelper.buildPageUrl("translator", null, deviceLanguage = "en-us"))
    }

    @Test
    fun malformedLanguagePathsAreNotSaved() {
        listOf(
            "https://www.deepl.com/en/translator/l/ru/en-US,/en/translator/l/ru/en-US",
            "https://www.deepl.com/ja/translator/l/en/en-US,/ja/translator/l/en/en-US",
            "https://www.deepl.com/ja/translator/l/en/en-US,",
            "https://www.deepl.com/ja/translator/l/en/en-US%2C",
            "https://www.deepl.com/ja/translator/l/en/en-US/ja/translator/l/en/en-US"
        ).forEach { url -> assertNull(url, UrlHelper.extractUrlParam(url)) }
    }

    @Test
    fun corruptedSavedLanguageDoesNotBecomeARequestUrl() {
        listOf("/l/en/en-us,", "/l/en/en-us%2C", "/l/en/ja?bad", "#en/ja,/")
            .forEach { param ->
                assertNull(param, UrlHelper.normalizeUrlParam(param))
                assertEquals(
                    "https://www.deepl.com/translator#en/ja/",
                    UrlHelper.buildPageUrl("translator", param, deviceLanguage = "ja")
                )
            }
    }

    @Test
    fun languagePathsPreserveRegionalCodesAndTextFragments() {
        assertEquals("/l/ja/en-US", UrlHelper.extractUrlParam(
            "https://www.deepl.com/ja/translator/l/ja/en-US?source=test#hello,world"
        ))
        assertEquals("/l/ja/en-GB", UrlHelper.extractUrlParam(
            "https://www.deepl.com/ja/translator#ja/en-GB/hello%2Cworld"
        ))
        assertEquals("/l/zh-Hans/en-US", UrlHelper.normalizeUrlParam("/l/ZH-HANS/EN-US"))
    }

    @Test
    fun sameLanguageWithRegionalVariantsDoesNotBecomeARequestUrl() {
        listOf("/l/en/en-us", "/l/en-gb/en-us", "/l/pt/pt-br").forEach { param ->
            assertNull(param, UrlHelper.normalizeUrlParam(param))
            assertNull(param, UrlHelper.extractUrlParam("https://www.deepl.com/ja/translator$param"))
            assertEquals(
                "https://www.deepl.com/translator#en/ja/",
                UrlHelper.buildPageUrl("translator", param, deviceLanguage = "ja")
            )
        }
    }

    @Test
    fun translatorTextRoundTripsSpecialCharacters() {
        val text = "こんにちは / + # %\nsecond line"
        val url = UrlHelper.buildWebViewUrl("https://www.deepl.com/en/translator/l/ja/en-us", text)
        assertEquals(text, UrlHelper.extractText(url))
    }

    @Test
    fun writeTextRoundTripsIncludingSlashesAndNewlines() {
        val text = "Improve this / sentence.\nA+B #1 100%"
        val url = UrlHelper.buildWebViewUrl("https://www.deepl.com/en/write", text)
        assertEquals(text, UrlHelper.extractText(url))
    }

    @Test
    fun clearedTextAndMissingTextAreDistinct() {
        assertEquals("", UrlHelper.extractText("https://www.deepl.com/en/write#"))
        assertEquals("", UrlHelper.extractText("https://www.deepl.com/en/translator#ja/en/"))
        assertNull(UrlHelper.extractText("https://www.deepl.com/en/write"))
        assertNull(UrlHelper.extractText("https://www.deepl.com/en/translator/l/ja/en"))
    }

    @Test
    fun literalPlusIsPreservedAndMalformedInputIsIgnored() {
        assertEquals("A+B", UrlHelper.extractText("https://www.deepl.com/en/write#A+B"))
        assertNull(UrlHelper.extractText("https://www.deepl.com/en/write#%ZZ"))
        assertNull(UrlHelper.extractText(null))
    }

    @Test
    fun startUrlLeavesUiLanguageChoiceToDeepL() {
        // DeepL redirects unsupported UI languages to /en/<language>/..., which used to be blocked.
        listOf("ja", "da", "vi", "in", "iw", "fil", "en").forEach { deviceLanguage ->
            val translatorUrl = UrlHelper.buildPageUrl("translator", null, deviceLanguage = deviceLanguage)
            assertTrue(translatorUrl, translatorUrl.startsWith("https://www.deepl.com/translator#en/"))
            assertEquals("https://www.deepl.com/write",
                UrlHelper.buildPageUrl("write", null, deviceLanguage = deviceLanguage))
        }
    }

    @Test
    fun legacyLanguageCodesBecomeDeepLCodes() {
        assertEquals("https://www.deepl.com/translator#en/id/",
            UrlHelper.buildPageUrl("translator", null, deviceLanguage = "in"))
        assertEquals("https://www.deepl.com/translator#en/he/",
            UrlHelper.buildPageUrl("translator", null, deviceLanguage = "iw"))
        assertEquals("/l/en/id", UrlHelper.normalizeUrlParam("/l/en/in"))
        assertEquals("/l/yi/he", UrlHelper.normalizeUrlParam("#ji/iw/"))
        assertEquals("/l/en/id", UrlHelper.extractUrlParam("https://www.deepl.com/id/translator/l/en/in"))
        assertNull(UrlHelper.normalizeUrlParam("/l/id/in"))
    }
}
