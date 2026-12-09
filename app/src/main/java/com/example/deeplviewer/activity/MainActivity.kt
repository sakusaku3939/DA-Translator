package com.example.deeplviewer.activity

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageButton
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.example.deeplviewer.R
import com.example.deeplviewer.config.WebViewConfig
import com.example.deeplviewer.helper.CookieManagerHelper
import com.example.deeplviewer.helper.UrlHelper
import com.example.deeplviewer.webview.MyWebChromeClient
import com.example.deeplviewer.webview.MyWebViewClient
import com.example.deeplviewer.webview.WebAppInterface

class MainActivity : AppCompatActivity() {
    private lateinit var webView: WebView
    private lateinit var webViewClient: MyWebViewClient
    private lateinit var startUrl: String
    private var reloadPending = false
    private var rendererFailures = 0
    // Android 12+ moves the root activity to the background on back instead of finishing it,
    // which would keep the cookies of a session the user left with back.
    private val finishOnBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = finish()
    }

    val testWebViewClient: MyWebViewClient?
        get() = if (::webViewClient.isInitialized) webViewClient else null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CookieManagerHelper().onScreenOpened(this, restored = savedInstanceState != null)
        onBackPressedDispatcher.addCallback(this, finishOnBack)
        initializeMainScreen()
        createWebView(extractReceivedText(intent, savedInstanceState))
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (findViewById<WebView>(R.id.webview) !== webView || reloadPending) {
            reloadPending = false
            destroyWebView()
            initializeMainScreen()
        }
        createWebView(extractReceivedText(intent, null))
    }

    /**
     * Replaces the WebView with a new one and loads the page again, keeping the text that
     * was being translated. Used when the renderer process is gone and for the retry button.
     */
    fun reloadWebView() {
        reloadPending = false
        val text = UrlHelper.extractText(webView.url) ?: extractReceivedText(intent, null)
        destroyWebView()
        initializeMainScreen()
        createWebView(text)
    }

    /**
     * Called when the renderer process is gone. The WebView is replaced right away while the
     * screen is visible, or on the next resume so the system is not asked for memory again from
     * the background. Returns false when it keeps failing before any page finishes loading, so
     * the caller shows the error screen instead of looping.
     */
    fun onRendererGone(): Boolean {
        if (isFinishing || isDestroyed) return true
        if (++rendererFailures > MAX_RENDERER_FAILURES) return false
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            reloadWebView()
        } else {
            reloadPending = true
        }
        return true
    }

    override fun onResume() {
        super.onResume()
        finishOnBack.isEnabled = CookieManagerHelper().isAutoDeleteEnabled(this)
        if (reloadPending) reloadWebView()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        saveWebViewState(outState)
    }

    override fun onDestroy() {
        destroyWebView()
        CookieManagerHelper().onScreenClosed(this, finishing = isFinishing)
        super.onDestroy()
    }

    override fun onPause() {
        super.onPause()
        try {
            CookieManagerHelper().persistCookies(this)
        } catch (e: Exception) {
            Log.w("MainActivity", "Cookie save failed", e)
        }
    }

    private fun destroyWebView() {
        if (::webView.isInitialized) {
            (webView.parent as? android.view.ViewGroup)?.removeView(webView)
            webView.stopLoading()
            webView.webViewClient = WebViewClient()
            webView.webChromeClient = null
            webView.destroy()
        }
    }

    private fun initializeMainScreen() {
        setContentView(R.layout.activity_main)
        startUrl = UrlHelper.buildStartUrl(this)
        initializeWebView()
        setupWriteButton()
        setupSettingsButton()
    }

    /**
     * Creates and configures the WebView and loads the page with the provided text
     */
    private fun createWebView(receivedText: String) {
        setupWebViewClient()
        setupCookies()

        // Load the initial URL
        val targetUrl = UrlHelper.buildWebViewUrl(startUrl, receivedText)
        com.example.deeplviewer.diagnostics.Diagnostics.webView(webView)
        webViewClient.loadUrl(webView, targetUrl)
    }

    /**
     * Initializes the WebView
     */
    private fun initializeWebView() {
        webView = findViewById(R.id.webview)
        webView.setBackgroundColor(Color.TRANSPARENT)
        WebViewConfig.applyBasicSettings(webView)
        WebViewConfig.applyOptimizedSettings(webView)
        WebAppInterface.install(webView)
        if (com.example.deeplviewer.BuildConfig.DEBUG) {
            WebView.setWebContentsDebuggingEnabled(true)
        }
        // addDocumentStartJavaScript internally requires WebViewRenderProcessClient (API 29+).
        // isFeatureSupported() incorrectly returns true on API 28, so we must also guard
        // with the API level check to avoid a NoClassDefFoundError at runtime.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            val polyfillJs = assets.open("hide-elements.js").reader().use { it.readText() }
            WebViewCompat.addDocumentStartJavaScript(
                webView,
                """
                if(!window.chrome){window.chrome={};}
                if(!window.speechSynthesis){window.speechSynthesis={getVoices:function(){return[];},speak:function(){},cancel:function(){},pause:function(){},resume:function(){},addEventListener:function(){},removeEventListener:function(){}};}
                """.trimIndent() + "\n" + polyfillJs,
                setOf("https://www.deepl.com")
            )
        }
    }

    /**
     * Extracts the text from the intent or saved instance state
     */
    private fun extractReceivedText(intent: Intent?, savedInstanceState: Bundle?): String {
        return savedInstanceState?.getString("SavedText")
            ?: intent?.getStringExtra("FLOATING_TEXT")
            ?: intent?.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
            ?: ""
    }

    /**
     * Sets up the WebViewClient to handle page loading and animations
     */
    private fun setupWebViewClient() {
        val toolbar = findViewById<View>(R.id.toolbar)
        val attribution = findViewById<View>(R.id.attribution)
        webViewClient = MyWebViewClient(this)
        webViewClient.loadFinishedListener = {
            rendererFailures = 0
            toolbar.visibility = View.VISIBLE
            attribution.visibility = View.VISIBLE
        }
        webView.webViewClient = webViewClient
        webView.webChromeClient = MyWebChromeClient(webView)
    }

    /**
     * Sets up cookies for the WebView
     */
    private fun setupCookies() {
        try {
            CookieManagerHelper().apply {
                migrateCookie(this@MainActivity)
                addPrivacyCookie()
            }
        } catch (e: Exception) {
            Log.w("MainActivity", "Cookie setup failed", e)
        }
    }

    private fun setupWriteButton() {
        val button = findViewById<ImageButton>(R.id.writeButton)
        updateWriteButtonIcon(button)
        button.setOnClickListener {
            val urlParam = getSharedPreferences("config", Context.MODE_PRIVATE)
                .getString("urlParam", null)
            val isCurrentlyWrite = startUrl.contains("/write")
            val newPageType = if (isCurrentlyWrite) "translator" else "write"
            val newUrl = UrlHelper.buildPageUrl(newPageType, urlParam ?: "")
            startUrl = newUrl
            webViewClient.loadUrl(webView, newUrl)
            updateWriteButtonIcon(button)
        }
    }

    private fun updateWriteButtonIcon(button: ImageButton) {
        val isWrite = startUrl.contains("/write")
        button.setImageResource(
            if (isWrite) R.drawable.ic_deepl_translate else R.drawable.ic_deepl_write
        )
    }

    /**
     * Sets up the settings button to open the SettingsActivity
     */
    private fun setupSettingsButton() {
        findViewById<ImageButton>(R.id.settingButton).setOnClickListener {
            val intent = Intent(this, SettingsActivity::class.java)
            startActivity(intent)
        }
    }

    /**
     * Saves the current state of the WebView to the outState bundle
     */
    private fun saveWebViewState(outState: Bundle) {
        val url = webView.url ?: ""

        val pageType = UrlHelper.extractPageType(url)

        pageType?.let {
            getSharedPreferences("config", Context.MODE_PRIVATE).edit {
                putString("pageType", it)
            }

            outState.putString("SavedText", UrlHelper.extractText(url) ?: "")
        }

    }

    private companion object {
        const val MAX_RENDERER_FAILURES = 3
    }
}
