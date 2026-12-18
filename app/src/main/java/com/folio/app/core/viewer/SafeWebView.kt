package com.folio.app.core.viewer

import android.webkit.RenderProcessGoneDetail
import android.content.Context
import android.os.Build
import android.view.GestureDetector
import android.view.MotionEvent
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import java.io.ByteArrayInputStream

/**
 * The only WebView in Folio (plan §4.10): no JavaScript, no network, no file or content access, links do nothing.
 * Every sub-resource except inline `data:` URIs and Folio's own bundled font is answered with an empty response.
 */
object SafeWeb {

    fun newWebView(context: Context, client: WebViewClient = SafeClient()): WebView = WebView(context).apply {
        settings.apply {
            javaScriptEnabled = false
            blockNetworkLoads = true
            blockNetworkImage = true
            allowFileAccess = false
            allowContentAccess = false
            domStorageEnabled = false
            setGeolocationEnabled(false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) safeBrowsingEnabled = false
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        webViewClient = client
    }

    fun load(webView: WebView, html: String) = webView.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)

    /** @param onGone Android stopped the page's own process, usually for lack of memory; the WebView can't be used any more. */
    open class SafeClient(private val onGone: () -> Unit = {}) : WebViewClient() {
        // Answering true keeps Folio itself alive.
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean { onGone(); return true }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = request.url.toString()
            return if (url.startsWith("data:")) null
            else WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
        }
    }
}

/** Shows [html] in a [SafeWeb] WebView on [background], wired to the find bar ([state]) and single taps ([onTap]). */
@Composable
fun SafeWebView(html: String, background: Color, state: ViewerState, onTap: () -> Unit, modifier: Modifier = Modifier) {
    val tap by rememberUpdatedState(onTap)
    var webView by remember { mutableStateOf<WebView?>(null) }
    var gone by remember(html) { mutableStateOf(false) }
    if (gone) return ViewerError("This file is too large to preview on this phone.", modifier)
    // The match the WebView last reported, so find-bar arrows can be turned into findNext(forward) steps.
    var shown by remember { mutableIntStateOf(0) }

    AndroidView(
        // A WebView paints its background over the whole window on some phones (seen on Android 15), hiding the top bar.
        modifier = modifier.clipToBounds(),
        factory = { context ->
            SafeWeb.newWebView(context, SafeWeb.SafeClient { webView = null; gone = true }).apply {
                val taps = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
                    override fun onSingleTapConfirmed(e: MotionEvent): Boolean { tap(); return true }
                })
                setOnTouchListener { view, event ->
                    taps.onTouchEvent(event)
                    if (event.action == MotionEvent.ACTION_UP) view.performClick()
                    false
                }
                setFindListener { ordinal, count, done ->
                    if (done) {
                        state.matchCount = count
                        shown = ordinal.coerceAtLeast(0)
                        state.matchIndex = shown
                    }
                }
                webView = this
            }
        },
        update = { it.setBackgroundColor(background.toArgb()) },
        onRelease = { view ->
            (view.parent as? android.view.ViewGroup)?.removeView(view)
            // Not view.post: a detached view holds posted work until it's attached again, so destroy() would never run.
            android.os.Handler(android.os.Looper.getMainLooper()).post { view.destroy() }
        },
    )

    LaunchedEffect(webView, html) { webView?.let { SafeWeb.load(it, html) } }
    LaunchedEffect(webView, state.query) {
        val view = webView ?: return@LaunchedEffect
        if (state.query.isBlank()) {
            view.clearMatches()
            state.matchCount = 0
        } else {
            view.findAllAsync(state.query)
        }
    }
    LaunchedEffect(webView, state.matchIndex) {
        val view = webView ?: return@LaunchedEffect
        val count = state.matchCount
        if (count == 0 || state.matchIndex == shown) return@LaunchedEffect
        view.findNext(state.matchIndex == (shown + 1) % count)
    }
}
