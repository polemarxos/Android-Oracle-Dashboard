package com.polemarxos.serverdashboard.web

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.webkit.*
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.ByteArrayInputStream
import java.io.File

/** A WebView that shows files of one origin and nothing else: every other address opens in the browser. */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
class Web(context: Context, val origin: String, private val plainKeys: Boolean, private val read: (String) -> ByteArray?) : WebView(context) {
    init {
        settings.run {
            javaScriptEnabled = true; domStorageEnabled = true
            allowFileAccess = false; allowContentAccess = false
            // Pages keep their own text size like in a browser; the terminal must not be blown up behind its back.
            if (plainKeys) textZoom = 100
        }
        webChromeClient = WebChromeClient()
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, r: WebResourceRequest): WebResourceResponse? {
                if (r.url.scheme + "://" + r.url.host != origin) return null
                val path = r.url.path.orEmpty().trimStart('/')
                val b = read(path) ?: return WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                return WebResourceResponse(mime(path), "utf-8", 200, "OK", mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(b))
            }

            override fun shouldOverrideUrlLoading(view: WebView, r: WebResourceRequest): Boolean {
                if (r.url.scheme + "://" + r.url.host == origin) return false
                if (r.isForMainFrame && r.url.scheme in setOf("https", "http")) runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, r.url)) }
                return true
            }

            override fun onRenderProcessGone(view: WebView, d: RenderProcessGoneDetail): Boolean { gone(); return true }
        }
    }

    /** Android ended the page's process to get memory. */
    var gone: () -> Unit = {}

    override fun onCreateInputConnection(a: EditorInfo): InputConnection? {
        val c = super.onCreateInputConnection(a)
        // Else keyboards hold back whole words and correct commands.
        if (plainKeys) { a.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS; a.imeOptions = a.imeOptions or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN }
        return c
    }

    /** Messages only from pages of this origin, only from the page itself and not from a frame in it. */
    fun listen(name: String, on: (String, androidx.webkit.JavaScriptReplyProxy) -> Unit) =
        WebViewCompat.addWebMessageListener(this, name, setOf(origin)) { _, m, _, main, reply -> if (main) m.data?.let { on(it, reply) } }

    private var first: androidx.webkit.ScriptHandler? = null

    /** Runs before every page load from now on, in place of the last one given. */
    fun before(script: String) { first?.remove(); first = WebViewCompat.addDocumentStartJavaScript(this, script, setOf(origin)) }

    companion object {
        val possible get() = WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)

        fun mime(p: String) = when (p.substringAfterLast('.').lowercase()) {
            "html", "htm" -> "text/html"; "js", "mjs" -> "text/javascript"; "css" -> "text/css"; "json" -> "application/json"; "svg" -> "image/svg+xml"
            "png" -> "image/png"; "jpg", "jpeg" -> "image/jpeg"; "webp" -> "image/webp"; "gif" -> "image/gif"; "woff2" -> "font/woff2"; "wasm" -> "application/wasm"
            else -> "text/plain"
        }
    }
}
