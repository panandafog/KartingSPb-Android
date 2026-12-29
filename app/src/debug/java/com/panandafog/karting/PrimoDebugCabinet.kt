package com.panandafog.karting

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.View
import android.webkit.*
import android.widget.FrameLayout
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CancellationException
import java.io.ByteArrayInputStream

@Composable
internal fun PrimoDebugCabinet(account: PrimoAccount, copy: @Composable (() -> String) -> Unit) {
    val directory = account.directory ?: return
    var open by remember(directory) { mutableStateOf(false) }
    val title = stringResource(R.string.primo_cabinet)
    SettingsLink(R.string.primo_cabinet, stringResource(R.string.primo_cabinet_help)) { open = true }
    if (!open) return
    DetailPage(title, { open = false }, secureFullScreenDialogProperties) {
        val log = remember { PrimoCabinetLog() }
        var attempt by remember { mutableIntStateOf(0) }
        key(attempt) {
            val browser = remember { PrimoBrowser(log) }
            var headers by remember { mutableStateOf<List<String>?>(null) }
            LaunchedEffect(directory) {
                try {
                    val cookies = account.cabinetCookies(directory).mapNotNull { it.cabinetHeader() }
                    if (cookies.isEmpty()) browser.failed = R.string.primo_cabinet_signin
                    else headers = cookies
                } catch (e: CancellationException) {
                    throw e
                } catch (_: PrimoExpired) {
                    browser.failed = R.string.primo_cabinet_signin
                } catch (_: Exception) {
                    browser.failed = R.string.primo_cabinet_failed
                }
            }
            Column(Modifier.fillMaxSize()) {
                FlowRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton({ browser.back() }, enabled = browser.backEnabled) { Text(stringResource(R.string.back)) }
                    TextButton({ browser.home() }, enabled = browser.ready) { Text(stringResource(R.string.primo_cabinet_home)) }
                    copy(log::report)
                }
                val error = browser.failed
                if (error != null) {
                    Column(Modifier.padding(16.dp)) {
                        Text(stringResource(error))
                        TextButton({ attempt++ }) { Text(stringResource(R.string.retry)) }
                    }
                } else {
                    if (browser.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    headers?.let { values ->
                        AndroidView(factory = { context ->
                            FrameLayout(context).also { host ->
                                try {
                                    val view = WebView(context)
                                    browser.open(view, values)
                                    host.addView(view)
                                } catch (_: RuntimeException) {
                                    // An OEM can ship without an enabled WebView provider.
                                    browser.failed = R.string.primo_cabinet_failed
                                }
                            }
                        }, modifier = Modifier.fillMaxSize(), onRelease = { host ->
                            host.removeAllViews()
                            browser.close()
                        }, update = {})
                    }
                }
            }
        }
    }
}

private class PrimoBrowser(private val log: PrimoCabinetLog) : WebViewClient() {
    var failed by mutableStateOf<Int?>(null)
    var loading by mutableStateOf(true)
    var ready by mutableStateOf(false)
    var backEnabled by mutableStateOf(false)
    private var browser: WebView? = null
    private var manager: CookieManager? = null
    @Volatile private var detailed = false

    fun back() { browser?.goBack() }
    fun home() { browser?.loadUrl(PRIMO_HOME) }

    @SuppressLint("SetJavaScriptEnabled")
    fun open(view: WebView, headers: List<String>) {
        browser = view
        // This is the only WebView in the debug APK. On older providers the
        // app-private WebView jar is used. It is separate from all native clients.
        val jar = if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            WebViewCompat.setProfile(view, "primo-debug")
            WebViewCompat.getProfile(view).cookieManager
        } else CookieManager.getInstance()
        manager = jar
        jar.setAcceptThirdPartyCookies(view, false)
        view.webViewClient = this
        view.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        with(view.settings) {
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_NO_CACHE
            javaScriptEnabled = true
        }
        // Never expose a general JavascriptInterface. Old providers fall back to
        // request names from shouldInterceptRequest, without reading any bodies.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                val origins = setOf(PRIMO_ORIGIN)
                WebViewCompat.addWebMessageListener(view, "primoNetwork", origins) { source, message, origin, main, _ ->
                    if (source === browser && main && origin.toString().trimEnd('/') == PRIMO_ORIGIN &&
                        message.type == WebMessageCompat.TYPE_STRING) message.data?.let(log::message)
                }
                val script = view.resources.openRawResource(R.raw.primo_requests).bufferedReader().use { it.readText() }
                WebViewCompat.addDocumentStartJavaScript(view, script, origins)
                detailed = true
            }
        }
        jar.removeAllCookies {
            if (view !== browser) return@removeAllCookies
            var remaining = headers.size
            headers.forEach { header ->
                jar.setCookie(PRIMO_HOME, header) { accepted ->
                    if (view !== browser || failed != null) return@setCookie
                    if (!accepted) failed = R.string.primo_cabinet_failed
                    else if (--remaining == 0) {
                        ready = true
                        home()
                    }
                }
            }
        }
    }

    fun close() {
        val view = browser ?: return
        browser = null
        ready = false
        backEnabled = false
        view.destroy()
        manager?.removeAllCookies(null)
        manager = null
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        if (cabinetPath(request.url.toString(), document = true) != null) return false
        if (request.isForMainFrame && request.url.path == "/gokarts/login.php") failed = R.string.primo_cabinet_signin
        return true
    }

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        val raw = request.url.toString()
        if (cabinetPath(raw, request.isForMainFrame) == null)
            return WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(byteArrayOf()))
        if (request.isForMainFrame || !detailed) log.request(raw, request.method, request.isForMainFrame)
        return null
    }

    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
        if (cabinetPath(url, document = true) == null) {
            view.stopLoading()
            failed = R.string.primo_cabinet_signin
        } else loading = true
    }

    override fun onPageFinished(view: WebView, url: String) {
        if (view !== browser) return
        loading = false
        backEnabled = view.canGoBack()
    }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        failed = R.string.primo_cabinet_failed
        return true
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        if (request.isForMainFrame) failed = R.string.primo_cabinet_failed
    }

    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
        if (request.isForMainFrame) {
            log.request(request.url.toString(), request.method, true, response.statusCode)
            failed = if (response.statusCode == 401) R.string.primo_cabinet_signin else R.string.primo_cabinet_failed
        }
    }
}
