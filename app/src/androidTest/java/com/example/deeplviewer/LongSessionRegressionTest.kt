package com.example.deeplviewer

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.example.deeplviewer.activity.MainActivity
import com.example.deeplviewer.helper.UrlHelper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LongSessionRegressionTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val config = context.getSharedPreferences("config", Context.MODE_PRIVATE)
    private val autoDeleteKey = context.getString(R.string.key_auto_delete_cookies)
    private var autoDeleteBefore = false

    @Before
    fun rememberSetting() {
        autoDeleteBefore = config.getBoolean(autoDeleteKey, false)
    }

    @After
    fun restoreSetting() {
        config.edit { putBoolean(autoDeleteKey, autoDeleteBefore) }
    }

    @Test
    fun autoDeleteKeepsCookiesWhileOpenAndDeletesThemOnExit() {
        config.edit { putBoolean(autoDeleteKey, true) }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.findViewById<WebView>(R.id.webview).stopLoading()
                CookieManager.getInstance().setCookie(DEEPL, "$TEST_COOKIE=1")
            }
            // Screen off or another app in front: the page is still open.
            scenario.moveToState(Lifecycle.State.CREATED)
            SystemClock.sleep(1000)
            assertTrue("Cookies must survive while the screen stays open", hasTestCookie())
            scenario.moveToState(Lifecycle.State.RESUMED)
            assertTrue(hasTestCookie())
        }
        assertTrue("Cookies must be deleted on exit", waitUntil { !hasTestCookie() })
    }

    @Test
    fun backFinishesActivityWhenAutoDeleteIsOn() {
        config.edit { putBoolean(autoDeleteKey, true) }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { it.findViewById<WebView>(R.id.webview).stopLoading() }
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            assertTrue("Back must finish the activity", waitUntil { scenario.state == Lifecycle.State.DESTROYED })
        }
    }

    @Test
    fun autoDeleteRemovesCookiesLeftByPreviousSessionBeforeLoading() {
        config.edit { putBoolean(autoDeleteKey, true) }
        CookieManager.getInstance().setCookie(DEEPL, "$TEST_COOKIE=1")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { it.findViewById<WebView>(R.id.webview).stopLoading() }
            assertTrue("Leftover cookies must be deleted", waitUntil { !hasTestCookie() })
            assertTrue(
                "The privacy cookie of the new session must be kept",
                CookieManager.getInstance().getCookie(DEEPL).orEmpty().contains("privacySettings=")
            )
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 26)
    fun rendererGoneReplacesWebViewAndKeepsText() {
        val text = "こんにちは / renderer"
        val intent = Intent(context, MainActivity::class.java).putExtra(Intent.EXTRA_TEXT, text)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            lateinit var oldWebView: WebView
            scenario.onActivity { activity ->
                oldWebView = activity.findViewById(R.id.webview)
                oldWebView.stopLoading()
                val handled = activity.testWebViewClient!!.onRenderProcessGone(oldWebView, rendererKilled)
                assertTrue("Returning false would terminate the app", handled)
            }
            scenario.onActivity { activity ->
                val webView = activity.findViewById<WebView>(R.id.webview)
                assertNotSame(oldWebView, webView)
                assertNotNull(webView.parent)
                assertTrue(activity.findViewById<View>(R.id.settingButton).hasOnClickListeners())
            }
            assertTrue("The text must be loaded again", waitUntil { loadedText(scenario) == text })
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 26)
    fun appSurvivesRealRendererCrash() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var oldWebView: WebView
            scenario.onActivity { activity ->
                oldWebView = activity.findViewById(R.id.webview)
                oldWebView.loadUrl("chrome://crash")
            }
            var replaced = false
            assertTrue("The crashed WebView must be replaced", waitUntil {
                scenario.onActivity { activity ->
                    val webView = activity.findViewById<WebView>(R.id.webview)
                    replaced = webView != null && webView !== oldWebView
                }
                replaced
            })
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 26)
    fun rendererGoneInBackgroundReplacesWebViewOnResume() {
        val text = "こんにちは / background"
        val intent = Intent(context, MainActivity::class.java).putExtra(Intent.EXTRA_TEXT, text)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            lateinit var oldWebView: WebView
            scenario.onActivity { activity ->
                oldWebView = activity.findViewById(R.id.webview)
                oldWebView.stopLoading()
            }
            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.onActivity { activity ->
                assertTrue(activity.testWebViewClient!!.onRenderProcessGone(oldWebView, rendererKilled))
                assertSame("Nothing is reloaded while in the background",
                    oldWebView, activity.findViewById<WebView>(R.id.webview))
            }
            scenario.moveToState(Lifecycle.State.RESUMED)
            scenario.onActivity { activity ->
                assertNotSame(oldWebView, activity.findViewById<WebView>(R.id.webview))
            }
            assertTrue("The text must be loaded again", waitUntil { loadedText(scenario) == text })
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 26)
    fun repeatedRendererLossShowsErrorScreenInsteadOfLooping() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                repeat(3) {
                    val webView = activity.findViewById<WebView>(R.id.webview)
                    webView.stopLoading()
                    activity.testWebViewClient!!.onRenderProcessGone(webView, rendererKilled)
                    assertNotNull("Recovery must keep the translator", activity.findViewById<WebView>(R.id.webview))
                }
                val webView = activity.findViewById<WebView>(R.id.webview)
                webView.stopLoading()
                activity.testWebViewClient!!.onRenderProcessGone(webView, rendererKilled)
                assertNotNull("The error screen must be shown", activity.findViewById<View>(R.id.reload))
                assertEquals(context.getString(R.string.renderer_err),
                    activity.findViewById<android.widget.TextView>(R.id.errText).text.toString())
            }
        }
    }

    @Test
    fun retryAfterNetworkErrorKeepsText() {
        val text = "こんにちは / retry"
        val intent = Intent(context, MainActivity::class.java).putExtra(Intent.EXTRA_TEXT, text)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                val oldWebView = activity.findViewById<WebView>(R.id.webview)
                oldWebView.stopLoading()
                activity.testWebViewClient!!.onReceivedError(oldWebView, mainFrameRequest, null)
                activity.findViewById<View>(R.id.reload).performClick()
                val webView = activity.findViewById<WebView>(R.id.webview)
                assertNotNull("Retry must bring the translator back", webView)
                assertNotSame(oldWebView, webView)
            }
            assertTrue("The text must be loaded again", waitUntil { loadedText(scenario) == text })
        }
    }

    private fun loadedText(scenario: ActivityScenario<MainActivity>): String? {
        var text: String? = null
        scenario.onActivity { activity ->
            text = UrlHelper.extractText(activity.findViewById<WebView>(R.id.webview).originalUrl)
        }
        return text
    }

    private fun hasTestCookie(): Boolean =
        CookieManager.getInstance().getCookie(DEEPL).orEmpty().contains("$TEST_COOKIE=")

    private fun waitUntil(condition: () -> Boolean): Boolean {
        val deadline = SystemClock.uptimeMillis() + 10000
        while (SystemClock.uptimeMillis() < deadline) {
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            if (condition()) return true
            SystemClock.sleep(100)
        }
        return false
    }

    private val rendererKilled = object : RenderProcessGoneDetail() {
        override fun didCrash(): Boolean = false
        override fun rendererPriorityAtExit(): Int = WebView.RENDERER_PRIORITY_IMPORTANT
    }

    private val mainFrameRequest = object : android.webkit.WebResourceRequest {
        override fun getUrl(): android.net.Uri = android.net.Uri.parse("https://www.deepl.com/en/translator")
        override fun isForMainFrame(): Boolean = true
        override fun isRedirect(): Boolean = false
        override fun hasGesture(): Boolean = false
        override fun getMethod(): String = "GET"
        override fun getRequestHeaders(): Map<String, String> = emptyMap()
    }

    companion object {
        private const val DEEPL = "https://www.deepl.com"
        private const val TEST_COOKIE = "da_translator_test"
    }
}
