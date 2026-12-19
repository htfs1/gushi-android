package com.gushiin.app.ui

import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.gushiin.app.data.Quant
import kotlinx.coroutines.launch

/**
 * 内置网页。只用在做不了原生的地方：第三方支付跳转、靠网站脚本的人机验证、LINUX DO 授权。
 * Cookie 和原生请求共用系统 CookieManager，在这里登录或操作后，原生界面马上生效。
 */
@Composable
fun WebScreen(s: Screen.Web) {
    val ctx = LocalContext.current
    var progress by remember { mutableIntStateOf(0) }
    var title by remember { mutableStateOf(s.title) }
    var done by remember { mutableStateOf(false) }
    val web = remember {
        makeWebView(ctx).apply {
            webChromeClient = object : android.webkit.WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) { progress = newProgress }
                override fun onReceivedTitle(view: WebView?, t: String?) { if (!t.isNullOrBlank() && s.mode == Screen.Web.PLAIN) title = t }
            }
        }
    }
    DisposableEffect(Unit) { onDispose { android.webkit.CookieManager.getInstance().flush(); web.stopLoading(); web.destroy() } }
    // 附件下载：带上登录 Cookie 交给系统下载管理器，不跳外部浏览器
    LaunchedEffect(Unit) {
        web.setDownloadListener { url, ua, disp, mime, _ ->
            runCatching {
                val name = android.webkit.URLUtil.guessFileName(url, disp, mime)
                val req = android.app.DownloadManager.Request(android.net.Uri.parse(url))
                    .addRequestHeader("Cookie", android.webkit.CookieManager.getInstance().getCookie(url) ?: "")
                    .addRequestHeader("User-Agent", ua).setMimeType(mime).setTitle(name)
                    .setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                if (android.os.Build.VERSION.SDK_INT >= 29) req.setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS, name)
                else req.setDestinationInExternalFilesDir(ctx, android.os.Environment.DIRECTORY_DOWNLOADS, name)
                (ctx.getSystemService(android.content.Context.DOWNLOAD_SERVICE) as android.app.DownloadManager).enqueue(req)
                com.gushiin.app.data.Diag.log("下载：$name")
                android.widget.Toast.makeText(ctx, "开始下载：$name", android.widget.Toast.LENGTH_SHORT).show()
            }.onFailure { android.widget.Toast.makeText(ctx, "下载失败：${it.message}", android.widget.Toast.LENGTH_SHORT).show() }
        }
    }
    LaunchedEffect(Unit) {
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                val sc = req.url.scheme ?: return true
                if (sc == "http" || sc == "https") return false
                // 支付宝 / 微信等第三方 App 的跳转交给系统
                runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, req.url).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                return true
            }
            override fun onPageFinished(view: WebView, url: String) {
                com.gushiin.app.data.Diag.log("内置网页：打开了 $url")
                if (s.mode == Screen.Web.QUANT_LOGIN && !done && isQuantReturn(url)) {
                    done = true
                    android.webkit.CookieManager.getInstance().flush()
                    AppScope.scope.launch {
                        QuantState.me.value = null
                        com.gushiin.app.data.QuantGate.loggedIn()
                        QuantState.refreshAll()
                        Nav.pop(); if (Nav.stack.lastOrNull() == Screen.QuantLogin) Nav.pop()
                    }
                }
            }
        }
        web.loadUrl(s.url)
    }
    androidx.activity.compose.BackHandler { if (web.canGoBack()) web.goBack() else Nav.pop() }
    SubScaffold(title, actions = {
        IconButton(onClick = { web.reload() }) { Icon(Icons.Default.Refresh, "刷新") }
        if (s.mode == Screen.Web.PLAIN) IconButton(onClick = {
            runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(web.url ?: s.url))) }
        }) { Icon(Icons.Default.OpenInBrowser, "在浏览器里打开") }
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (progress in 1..99) LinearProgressIndicator(progress = { progress / 100f }, Modifier.fillMaxWidth())
            AndroidView({ web }, Modifier.fillMaxSize())
        }
    }
}

fun isQuantReturn(url: String) = Quant.isReturnUrl(url)
