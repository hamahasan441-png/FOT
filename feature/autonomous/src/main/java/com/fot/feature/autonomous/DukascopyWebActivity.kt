package com.fot.feature.autonomous

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.theme.FotTheme

/** The pages of JForex Web, the browser platform of Dukascopy. */
enum class BankPage(val label: String, val url: String) {
    DEMO("Open the demo login", "https://demo-login.dukascopy.com/web-platform/"),
    LIVE("Open the live login", "https://live-login.dukascopy.com/web-platform/"),
}

/**
 * Shows JForex Web in the browser component of Android, as any browser does. The owner logs in there. The app has no
 * script in the page, reads neither its content nor its cookies, and shows the address, so that the owner sees who
 * asks for the password. Only pages of the bank open here; another link goes to the browser of the phone.
 */
class DukascopyWebActivity : ComponentActivity() {
    private var web: WebView? = null
    private var host by mutableStateOf("")
    private var problem by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A password is typed here, so no screenshot and no picture in the list of recent apps.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val page = BankPage.entries.firstOrNull { it.name == intent.getStringExtra(PAGE) } ?: BankPage.DEMO
        val view = runCatching { browser() }.onFailure { problem = "This phone has no working browser component (Android System WebView)." }.getOrNull()
        web = view
        view?.loadUrl(page.url)
        setContent {
            FotTheme {
                val tokens = FotTheme.tokens
                BackHandler { view?.takeIf { it.canGoBack() }?.goBack() ?: finish() }
                Column(Modifier.fillMaxSize().background(tokens.colors.canvas).safeDrawingPadding()) {
                    FotText(host.ifEmpty { "Dukascopy" }, style = tokens.type.caption, color = tokens.colors.textSecondary)
                    QuantActionRow {
                        QuantActionButton("Close", "bank_close", { it() }) { finish() }
                        QuantActionButton("Load again", "bank_reload", { it() }) { problem = null; view?.reload() }
                        QuantActionButton("Delete the login data", "bank_forget", { it() }) { forget(page) }
                    }
                    problem?.let { FotText(it, style = tokens.type.caption, color = tokens.colors.warning) }
                    if (view != null) AndroidView(factory = { view }, modifier = Modifier.fillMaxWidth().weight(1f))
                }
            }
        }
    }

    // The platform of the bank is a script. No interface of the app is given to it.
    @SuppressLint("SetJavaScriptEnabled")
    private fun browser() = WebView(this).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame || isBank(request.url)) return false
                if (request.url.scheme == "https") runCatching { startActivity(Intent(Intent.ACTION_VIEW, request.url)) }
                return true
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) { host = url?.let(Uri::parse)?.host.orEmpty() }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean { finish(); return true }
        }
    }

    private fun forget(page: BankPage) {
        CookieManager.getInstance().removeAllCookies(null)
        WebStorage.getInstance().deleteAllData()
        web?.run { clearCache(true); clearHistory(); loadUrl(page.url) }
    }

    override fun onDestroy() {
        web?.destroy()
        web = null
        super.onDestroy()
    }

    companion object {
        private const val PAGE = "page"

        fun intent(context: Context, page: BankPage): Intent = Intent(context, DukascopyWebActivity::class.java).putExtra(PAGE, page.name)

        fun isBank(url: Uri): Boolean = url.scheme == "https" && url.host?.lowercase().let { it == "dukascopy.com" || it?.endsWith(".dukascopy.com") == true }
    }
}
