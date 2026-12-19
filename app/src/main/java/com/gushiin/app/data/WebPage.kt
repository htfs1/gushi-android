package com.gushiin.app.data

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import kotlin.coroutines.resume

/** 所有 WebView 共用的设置：UA 和网络层一致，不带 X-Requested-With: 包名 */
object WebSetup {
    fun apply(web: WebView) {
        val s = web.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.userAgentString = Api.UA
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST))
                WebSettingsCompat.setRequestedWithHeaderOriginAllowList(s, emptySet())
        }
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(web, true)
    }

    /** 把隐藏的 WebView 挂到当前窗口上（1x1、透明），不挂的话部分机型会把脚本节流 */
    fun attachHidden(web: WebView): ViewGroup? {
        val act = CapSolver.activity?.get()?.takeIf { !it.isFinishing && !it.isDestroyed } ?: return null
        val root = act.findViewById<ViewGroup>(android.R.id.content) ?: return null
        web.alpha = 0f
        web.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        root.addView(web, FrameLayout.LayoutParams(1, 1))
        return root
    }

    fun hiddenContext(ctx: Context): Context =
        CapSolver.activity?.get()?.takeIf { !it.isFinishing && !it.isDestroyed } ?: ctx.applicationContext
}

/**
 * 用看不见的 WebView 打开一个网站页面，等脚本跑完后取回最终地址、状态码和 HTML。
 * 网络层拿不到正常页面时（被跳转、被 CDN 拦一下、要跑脚本才出内容）用它兜底。
 */
object WebPage {
    data class Result(val url: String, val status: Int?, val title: String, val html: String, val error: String?) {
        fun describe() = "地址 $url · 状态码 ${status ?: "200（WebView 未报错）"} · 标题「${title.ifEmpty { "（无标题）" }}」" + (error?.let { " · 错误 $it" } ?: "")
    }

    /** ready 脚本返回 true 就算加载完：页面上有登录框，或者已经是登录状态 */
    private const val READY_JS = """(function(){try{return !!document.querySelector('main.wrap,.wrap,form input[type=password]');}catch(e){return false;}})()"""

    suspend fun load(ctx: Context, url: String, timeoutMs: Long = 30_000): Result = withContext(Dispatchers.Main) {
        withTimeout(timeoutMs) { loadInner(ctx, url) }
    }

    /** 已经显示着的 WebView（网页登录页）取当前页面的 HTML */
    suspend fun html(web: WebView): String = suspendCancellableCoroutine { cont ->
        web.evaluateJavascript("document.documentElement.outerHTML") { v -> if (cont.isActive) cont.resume(decode(v)) }
    }

    fun decode(v: String?): String =
        if (v == null || v == "null") "" else runCatching { JSONArray("[$v]").getString(0) }.getOrDefault("")

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun loadInner(ctx: Context, url: String): Result = suspendCancellableCoroutine { cont ->
        val web = WebView(WebSetup.hiddenContext(ctx))
        WebSetup.apply(web)
        var host: ViewGroup? = null
        var status: Int? = null
        var error: String? = null
        var finishedCount = 0
        var polling = false
        fun cleanup() {
            web.post {
                runCatching { host?.removeView(web) }
                runCatching { web.stopLoading(); web.destroy() }
            }
        }
        fun finish() {
            if (!cont.isActive) return
            web.evaluateJavascript("document.documentElement.outerHTML") { v ->
                if (cont.isActive) cont.resume(Result(web.url ?: url, status, web.title ?: "", decode(v), error))
                cleanup()
            }
        }
        fun poll(left: Int) {
            if (!cont.isActive) return
            web.evaluateJavascript(READY_JS) { v ->
                if (v == "true" || left <= 0) finish() else web.postDelayed({ poll(left - 1) }, 500)
            }
        }
        web.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, u: String, favicon: Bitmap?) { status = null; error = null }
            override fun onReceivedHttpError(view: WebView, req: WebResourceRequest, resp: WebResourceResponse) {
                if (req.isForMainFrame) status = resp.statusCode
            }
            override fun onReceivedError(view: WebView, req: WebResourceRequest, err: WebResourceError) {
                if (req.isForMainFrame) error = "${err.errorCode} ${err.description}"
            }
            override fun onPageFinished(view: WebView, u: String) {
                finishedCount++
                // CDN 的脚本验证页会自己跳转，所以每次加载完都重新等一轮，最多等 8 秒
                if (!polling) { polling = true; poll(16) }
            }
        }
        host = WebSetup.attachHidden(web)
        cont.invokeOnCancellation { cleanup() }
        web.loadUrl(url)
    }
}
