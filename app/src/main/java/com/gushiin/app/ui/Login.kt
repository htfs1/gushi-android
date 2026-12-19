package com.gushiin.app.ui

import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.clickable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.gushiin.app.data.Api
import com.gushiin.app.data.ThirdPartyLogin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

private fun jsStr(s: String) = JSONObject.quote(s)

@SuppressLint("SetJavaScriptEnabled")
/**
 * 布局参数必须是 MATCH_PARENT。Compose 的 AndroidView 不给 WebView 设布局参数时，WebView 拿到的是
 * ViewGroup 默认的 WRAP_CONTENT；Android WebView 看到高度 WRAP_CONTENT 会打开 Blink 的
 * forceZeroLayoutHeight，页面里的 100vh 就成了 0。linux.do 的 `iframe { max-height: min(1000px, 200vh) }`
 * 因此把 hCaptcha 验证框压成 302x0（2.1.9 手机诊断日志里的那个白框）。
 */
fun makeWebView(ctx: android.content.Context): WebView = WebView(ctx).apply {
    layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
    com.gushiin.app.data.WebSetup.apply(this)
}

/** 登录完成后：读当前用户（带重试），刷新各处列表，顺便触发当天的自动签到 */
suspend fun afterLogin(ctx: android.content.Context): Boolean {
    val u = Api.meAfterLogin() ?: return false
    onLoggedIn(ctx, u)
    return true
}

fun onLoggedIn(ctx: android.content.Context, u: com.gushiin.app.data.CurrentUser) {
    Session.user.value = u; Session.checked.value = true
    HomeState.reset()
    AutoCheckin.maybeRun(ctx, u.id)
}

/**
 * 原生登录界面。网站登录要过 Cap 人机验证：App 在看不见的 WebView 里跑网站自己的验证脚本拿到 token，
 * 再连同账号密码一起提交（见 Api.login）。密码只在这一次提交里用，不保存；之后靠网站发的 Cookie 保持登录。
 */
@Composable
fun LoginScreen() {
    val ctx = LocalContext.current
    // 2.1.14 记住密码：勾过就从本机加密存储里取出来自动填好
    val saved = remember { com.gushiin.app.data.SavedLogin.load(ctx) }
    var username by remember { mutableStateOf(saved?.username ?: ctx.getSharedPreferences("app", 0).getString("last_user", "") ?: "") }
    var password by remember { mutableStateOf(saved?.password ?: "") }
    // 2.1.16：默认勾上（用户自己取消过、清除过密码的话，下次打开还是勾上，由用户决定）
    var remember by remember { mutableStateOf(true) }
    // 登录请求放在 App 级作用域里：界面重组、切到后台都不会把它中途取消
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var showDiag by remember { mutableStateOf(false) }
    if (showDiag) DiagDialog { showDiag = false }

    fun submit() {
        if (busy || username.isBlank() || password.isEmpty()) return
        busy = true; error = null; status = null
        val u = username.trim(); val p = password
        ctx.getSharedPreferences("app", 0).edit().putString("last_user", u).apply()
        AppScope.scope.launch {
            try {
                val user = Api.login(ctx.applicationContext, u, p) { status = it }
                if (remember) com.gushiin.app.data.SavedLogin.save(ctx, u, p) else com.gushiin.app.data.SavedLogin.clearCommunity(ctx)
                // 2.1.16：量化平台还没登录的话，顺手用同一组账号密码在后台登录量化平台
                if (remember && QuantState.me.value?.isGuest == true) QuantState.refreshAll()
                password = ""
                onLoggedIn(ctx, user)
                if (Nav.stack.lastOrNull() == Screen.Login) Nav.pop()
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                val at = status ?: "登录"
                com.gushiin.app.data.Diag.log("超时：卡在「$at」")
                error = "超时了，卡在「${at.trimEnd('…')}」这一步。请再试一次，或者用下面的「网页登录」"
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.userMessage()
            } finally {
                busy = false; status = null
            }
        }
    }

    SubScaffold("登录") { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            // 2.1.16：整页可以滚动，键盘弹出时「记住密码」和登录按钮不会被挤出屏幕
            Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.height(16.dp))
                Text("牛来股市社区", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Text("用网站账号登录", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(28.dp))
                OutlinedTextField(username, { username = it }, Modifier.fillMaxWidth(), label = { Text("用户名 / 邮箱") }, singleLine = true, enabled = !busy,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next))
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), label = { Text("密码") }, singleLine = true, enabled = !busy,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { submit() }))
                RememberRow(remember, enabled = !busy, hint = "加密存在本机；登录失效时自动重新登录，量化平台也用这一组") { remember = it }
                Spacer(Modifier.height(8.dp))
                Button(onClick = { submit() }, Modifier.fillMaxWidth().height(48.dp), enabled = !busy && username.isNotBlank() && password.isNotEmpty()) {
                    if (busy) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary); Spacer(Modifier.width(10.dp)) }
                    Text(if (busy) "登录中" else "登录")
                }
                status?.let { Text(it, Modifier.padding(top = 12.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                error?.let {
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Text(it, Modifier.padding(top = 12.dp), fontSize = 14.sp, color = MaterialTheme.colorScheme.error)
                    }
                    Row(Modifier.padding(top = 4.dp)) {
                        TextButton(onClick = { showDiag = true }) { Text("查看诊断日志") }
                        TextButton(onClick = { com.gushiin.app.data.Diag.copy(ctx) }) { Text("复制诊断日志") }
                    }
                }
                Spacer(Modifier.height(28.dp))
                HorizontalDivider()
                Spacer(Modifier.height(16.dp))
                OutlinedButton(onClick = { Nav.push(Screen.WebLogin) }, Modifier.fillMaxWidth(), enabled = !busy) { Text("网页登录（GitHub / LINUX DO / 注册）") }
                Text("第三方登录和注册会打开网站自己的登录页，登录完自动回到 App。只有勾了「记住密码」，密码才会用系统密钥加密存在本机，不会上传。",
                    Modifier.padding(top = 10.dp), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * 网页登录页上的账号密码暂存：网站登录表单（username / password）提交或改动时，页面脚本把值交给这里。
 * 只收 gushi.in 页面上的值，只放内存，登录成功后取走一次就清空；不写日志。
 */
class WebPwdCapture {
    @Volatile var onSite = false
    @Volatile private var u: String? = null
    @Volatile private var p: String? = null
    @android.webkit.JavascriptInterface fun put(username: String?, password: String?) {
        if (!onSite) return
        if (!username.isNullOrBlank()) u = username.trim()
        if (!password.isNullOrEmpty()) p = password
    }
    fun take(): Pair<String, String>? { val r = if (!u.isNullOrBlank() && !p.isNullOrEmpty()) u!! to p!! else null; u = null; p = null; return r }

    companion object {
        const val NAME = "GushiPwd"
        private fun q(v: String?) = org.json.JSONObject.quote(v ?: "")
        /** 页面加载完注入：预填保存的账号密码（框是空的才填），并在输入、提交时把值交给 App */
        fun js(user: String?, pass: String?) = """
            (function(){
              var U=${q(user)},P=${q(pass)};
              function f(){var u=document.querySelector('form input[name=username]'),p=document.querySelector('form input[name=password]');return [u,p];}
              function send(){var a=f();if(a[0]&&a[1]&&window.$NAME)$NAME.put(a[0].value||'',a[1].value||'');}
              function fill(el,v){if(!el||!v||el.value)return;var s=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set;s.call(el,v);el.dispatchEvent(new Event('input',{bubbles:true}));el.dispatchEvent(new Event('change',{bubbles:true}));}
              var a=f();fill(a[0],U);fill(a[1],P);
              if(window.__gushiPwdHooked)return;window.__gushiPwdHooked=true;
              document.addEventListener('input',function(e){if(e.target&&(e.target.name==='username'||e.target.name==='password'))send();},true);
              document.addEventListener('submit',send,true);
              document.addEventListener('click',function(e){if(e.target&&e.target.closest&&e.target.closest('button,[type=submit]'))send();},true);
              send();
            })();
        """.trimIndent()
    }
}

/** 「记住密码」勾选行：勾选框、文字一行，说明另起一行，窄屏也不会被挤掉。所有登录界面共用 */
@Composable
fun RememberRow(checked: Boolean, enabled: Boolean = true, hint: String? = null, onChange: (Boolean) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        // 整行是一个勾选框（读屏也读成「记住密码，已勾选」），点文字也能切换
        Row(Modifier.fillMaxWidth().toggleable(checked, enabled = enabled, role = androidx.compose.ui.semantics.Role.Checkbox) { onChange(it) },
            verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked, null, enabled = enabled)
            Text("记住密码", fontSize = 15.sp)
        }
        hint?.let { Text(it, Modifier.padding(start = 14.dp), fontSize = 12.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/** 第三方登录：只在这一步显示网站自己的登录页，登录后立刻回到原生界面 */
@Composable
fun WebLoginScreen() {
    val ctx = LocalContext.current
    var progress by remember { mutableIntStateOf(0) }
    var checking by remember { mutableStateOf(false) }
    // 当前页面地址、验证组件状态（见 ThirdPartyLogin）
    var pageUrl by remember { mutableStateOf("") }
    // 2.1.16：网页登录页上也有「记住密码」。用户在网站表单里填的账号密码，只在本机内存里暂存，登录成功并勾选了才加密保存
    var rememberWeb by remember { mutableStateOf(true) }
    val typed = remember { WebPwdCapture() }
    var probe by remember { mutableStateOf<ThirdPartyLogin.Probe?>(null) }
    var verdict by remember { mutableStateOf(ThirdPartyLogin.Verdict.NONE) }
    var helpOpen by remember { mutableStateOf(false) }
    var dismissedFor by remember { mutableStateOf<ThirdPartyLogin.Verdict?>(null) }
    // 硬件加速 / 软件绘制。2.1.9 验证框一出现就自动切到软件绘制，但白框的真正原因是高度为 0（见 makeWebView），
    // 和绘制方式无关；软件绘制下提示条一插进来 WebView 就变矮，旧画面被拉伸，面板看起来被压扁。
    // 所以 2.1.10 默认一直用硬件加速，只有用户在提示里点「切换显示方式」才换
    var softwareChoice by remember { mutableStateOf(false) }
    var showDiag by remember { mutableStateOf(false) }
    if (showDiag) DiagDialog { showDiag = false }
    val consoleCount = remember { intArrayOf(0) }
    val harmlessSeen = remember { HashSet<String>() }
    val sizeLogs = remember { intArrayOf(0) }
    val subErrors = remember { HashSet<String>() }

    val web = remember {
        makeWebView(ctx).apply {
            settings.setSupportMultipleWindows(true)
            settings.javaScriptCanOpenWindowsAutomatically = true
            // hCaptcha 的语音验证要放音频
            settings.mediaPlaybackRequiresUserGesture = false
        }
    }
    fun log(msg: String) = com.gushiin.app.data.Diag.log("网页登录：$msg")
    fun applyLayer() {
        val software = softwareChoice
        val want = if (software) android.view.View.LAYER_TYPE_SOFTWARE else android.view.View.LAYER_TYPE_HARDWARE
        if (web.layerType != want) {
            web.setLayerType(want, null)
            // 换了绘制方式马上整页重画一次，不留旧画面
            web.invalidate()
            log("切换到${if (software) "软件绘制" else "硬件加速"}（手动）")
        }
    }
    fun applyCaptchaFix(why: String) {
        web.evaluateJavascript(ThirdPartyLogin.CAPTCHA_FIX_JS) { v ->
            val r = com.gushiin.app.data.WebPage.decode(v) ?: ""
            if (r.isNotBlank()) log("验证框撑开样式（$why）：${if (r.contains("added")) "已加上" else ""}${if (r.contains("forced")) " 给被压扁的验证框单独去掉了 max-height" else ""}${if (r == "err") "出错" else ""}")
        }
    }
    DisposableEffect(Unit) { onDispose { web.stopLoading(); web.destroy() } }
    LaunchedEffect(Unit) {
        web.webChromeClient = object : android.webkit.WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) { progress = newProgress }
            override fun onConsoleMessage(m: android.webkit.ConsoleMessage): Boolean {
                val text = m.message() ?: return false
                when (ThirdPartyLogin.classifyConsole(text, m.sourceId())) {
                    ThirdPartyLogin.ConsoleNote.HARMLESS -> {
                        val note = ThirdPartyLogin.harmlessNote(text)
                        if (harmlessSeen.add(note)) log("说明：$note")
                    }
                    ThirdPartyLogin.ConsoleNote.LOG -> if (consoleCount[0] < 40) {
                        consoleCount[0]++
                        log("控制台 ${m.messageLevel()}：${ThirdPartyLogin.sanitizeConsole(text)}（${ThirdPartyLogin.safeUrl(m.sourceId())}）")
                    }
                    ThirdPartyLogin.ConsoleNote.SKIP -> {}
                }
                return false
            }
            // 网页要开新窗口（target=_blank、window.open）。
            // 验证服务的「隐私」「条款」交给浏览器，其它（登录、授权页）在当前页打开，保持和以前一样
            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message): Boolean {
                if (!isUserGesture) log("网页不经点击打开了新窗口")
                val temp = WebView(view.context)
                temp.webViewClient = object : WebViewClient() {
                    var done = false
                    fun take(u: String) {
                        if (done) return
                        done = true
                        if (ThirdPartyLogin.isProviderInfoLink(u)) {
                            log("新窗口 ${ThirdPartyLogin.safeUrl(u)} 交给浏览器")
                            runCatching { view.context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(u))) }
                        } else if (ThirdPartyLogin.route(u, true) == ThirdPartyLogin.Route.WEBVIEW) {
                            log("新窗口 ${ThirdPartyLogin.safeUrl(u)} 在当前页打开")
                            view.loadUrl(u)
                        }
                        temp.post { runCatching { temp.stopLoading(); temp.destroy() } }
                    }
                    override fun shouldOverrideUrlLoading(v: WebView, req: WebResourceRequest): Boolean { take(req.url.toString()); return true }
                    override fun onPageStarted(v: WebView, url: String, favicon: Bitmap?) { if (url != "about:blank") { take(url); v.stopLoading() } }
                }
                (resultMsg.obj as WebView.WebViewTransport).webView = temp
                resultMsg.sendToTarget()
                return true
            }
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                val u = req.url.toString()
                return when (ThirdPartyLogin.route(u, req.isForMainFrame)) {
                    ThirdPartyLogin.Route.WEBVIEW -> false
                    ThirdPartyLogin.Route.EXTERNAL -> {
                        log("${req.url.scheme}: 链接交给系统")
                        runCatching {
                            val i = if (req.url.scheme == "intent") android.content.Intent.parseUri(u, android.content.Intent.URI_INTENT_SCHEME)
                                .apply { addCategory(android.content.Intent.CATEGORY_BROWSABLE); component = null; selector = null }
                            else android.content.Intent(android.content.Intent.ACTION_VIEW, req.url)
                            view.context.startActivity(i)
                        }.onFailure { log("没有能打开它的 App") }
                        true
                    }
                    ThirdPartyLogin.Route.BLOCK -> { log("没打开 ${req.url.scheme}: 链接"); true }
                }
            }
            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                pageUrl = url
                probe = null; verdict = ThirdPartyLogin.Verdict.NONE; helpOpen = false; dismissedFor = null
                consoleCount[0] = 0
                applyLayer()
            }
            override fun onReceivedError(view: WebView, req: WebResourceRequest, err: android.webkit.WebResourceError) {
                val u = req.url.toString()
                if (req.isForMainFrame || ThirdPartyLogin.captchaName(u) != null) {
                    val key = ThirdPartyLogin.safeUrl(u)
                    if (subErrors.add("e$key")) log("${if (req.isForMainFrame) "页面" else "验证资源"}加载失败 $key：${err.errorCode} ${err.description}")
                }
            }
            override fun onReceivedHttpError(view: WebView, req: WebResourceRequest, resp: android.webkit.WebResourceResponse) {
                val u = req.url.toString()
                if (req.isForMainFrame || ThirdPartyLogin.captchaName(u) != null) {
                    val key = ThirdPartyLogin.safeUrl(u)
                    if (subErrors.add("h$key${resp.statusCode}")) log("${if (req.isForMainFrame) "页面" else "验证资源"}返回 ${resp.statusCode} $key")
                }
            }
            override fun onReceivedSslError(view: WebView, handler: android.webkit.SslErrorHandler, error: android.net.http.SslError) {
                // 证书不对照旧拒绝（和系统默认一样），只记下来：公司 VPN 或代理替换证书时验证会加载不出来
                log("证书错误 ${ThirdPartyLogin.safeUrl(error.url)}（错误码 ${error.primaryError}），已拒绝连接")
                handler.cancel()
            }
            override fun onSafeBrowsingHit(view: WebView, req: WebResourceRequest, threatType: Int, callback: android.webkit.SafeBrowsingResponse) {
                log("安全浏览拦截 ${ThirdPartyLogin.safeUrl(req.url.toString())}（类型 $threatType）")
                callback.showInterstitial(true)
            }
            override fun onPageFinished(view: WebView, url: String) {
                val uri = android.net.Uri.parse(url)
                val onSite = uri.host?.endsWith("gushi.in") == true
                val path = uri.path ?: "/"
                typed.onSite = onSite
                if (onSite && path.startsWith("/login")) {
                    val saved = com.gushiin.app.data.SavedLogin.load(ctx)
                    view.evaluateJavascript(WebPwdCapture.js(saved?.username, saved?.password), null)
                }
                log("打开了 ${ThirdPartyLogin.safeUrl(url)}（标题「${view.title ?: ""}」）")
                if (!onSite && ThirdPartyLogin.kind(url) != ThirdPartyLogin.Kind.CAPTCHA) applyCaptchaFix("页面加载完")
                if (onSite && !checking && !path.startsWith("/login") && !path.startsWith("/register") && !path.contains("oauth") && !path.contains("callback")) {
                    checking = true
                    AppScope.scope.launch {
                        // 先直接看 WebView 里这一页是不是已登录：不依赖网络层，Cookie 没同步好也能认出来
                        val html = runCatching { com.gushiin.app.data.WebPage.html(view) }.getOrDefault("")
                        val fromPage = runCatching { com.gushiin.app.data.Parser.currentUser(com.gushiin.app.data.Parser.doc(html, url)) }.getOrNull()
                        android.webkit.CookieManager.getInstance().flush()
                        log("页面里${if (fromPage != null) "是已登录（${fromPage.name}）" else "没看到登录用户"}，Cookie：${com.gushiin.app.data.Diag.cookieNames()}")
                        val ok = if (fromPage != null) { onLoggedIn(ctx.applicationContext, fromPage); true } else afterLogin(ctx.applicationContext)
                        log("App ${if (ok) "已进入登录状态" else "仍未读到登录状态"}")
                        if (ok) {
                            // 用户是在网站表单里输的账号密码（不是 GitHub / LINUX DO）：照勾选框存或不存
                            typed.take()?.let { (u, p) ->
                                if (rememberWeb) com.gushiin.app.data.SavedLogin.save(ctx, u, p)
                                else com.gushiin.app.data.SavedLogin.clearCommunity(ctx)
                                ctx.getSharedPreferences("app", 0).edit().putString("last_user", u).apply()
                                log(if (rememberWeb) "网页表单登录，已记住密码" else "网页表单登录，没记住密码")
                            }
                            // 登录页 + 网页登录页一起关掉
                            Nav.pop(); if (Nav.stack.lastOrNull() == Screen.Login) Nav.pop()
                        } else checking = false
                    }
                }
            }
        }
        val pkg = runCatching { androidx.webkit.WebViewCompat.getCurrentWebViewPackage(ctx) }.getOrNull()
        com.gushiin.app.data.Diag.section("网页登录 · WebView ${pkg?.packageName ?: "未知"} ${pkg?.versionName ?: ""} · Cookie：${com.gushiin.app.data.Diag.cookieNames()}")
        com.gushiin.app.data.WebEnv.logOnce(ctx)
        val lpH = web.layoutParams?.height
        log("WebView 布局高度：${when (lpH) { android.view.ViewGroup.LayoutParams.MATCH_PARENT -> "MATCH_PARENT"; android.view.ViewGroup.LayoutParams.WRAP_CONTENT -> "WRAP_CONTENT（页面 vh 会变 0）"; null -> "未设"; else -> "${lpH}px" }}，${if (web.layerType == android.view.View.LAYER_TYPE_SOFTWARE) "软件绘制" else "硬件加速"}")
        // 验证弹出期间 WebView 尺寸要是变了（会让页面重新排版），记下来
        web.addOnLayoutChangeListener { v, l, t, r, b, ol, ot, orr, ob ->
            if ((r - l != orr - ol || b - t != ob - ot) && probe?.container == true && sizeLogs[0] < 10) {
                sizeLogs[0]++
                log("验证弹出时 WebView 尺寸变了：${orr - ol}x${ob - ot} → ${r - l}x${b - t}")
            }
        }
        web.addJavascriptInterface(typed, WebPwdCapture.NAME)
        web.loadUrl("${Api.BASE}/login")
    }
    // 三方登录页上每秒看一眼验证组件：只读，不动页面
    LaunchedEffect(pageUrl) {
        if (pageUrl.isEmpty() || ThirdPartyLogin.kind(pageUrl) == ThirdPartyLogin.Kind.SITE) return@LaunchedEffect
        var since = 0L
        var lastLogged = ""
        var lastRebuilds = 0
        var fixTries = 0
        while (true) {
            delay(1000)
            val raw = kotlinx.coroutines.suspendCancellableCoroutine<String?> { c ->
                web.evaluateJavascript(ThirdPartyLogin.PROBE_JS) { v -> if (c.isActive) c.resumeWith(Result.success(com.gushiin.app.data.WebPage.decode(v))) }
            }
            val p = ThirdPartyLogin.parseProbe(raw)
            since = if (p?.container == true) since + 1000 else 0L
            val v = ThirdPartyLogin.verdict(p, since)
            probe = p
            // 验证容器出来了还没加撑开样式（页面加载完时那次没赶上），或者验证框还是被压扁：再补一次，最多 5 次
            if (p?.container == true && (!p.fixApplied || ThirdPartyLogin.needsFix(p)) && fixTries < 5) {
                fixTries++
                applyCaptchaFix(if (ThirdPartyLogin.needsFix(p)) "验证框高度为 0" else "验证弹出")
            }
            if (p != null && p.rebuilds.count > lastRebuilds) {
                lastRebuilds = p.rebuilds.count
                log("${ThirdPartyLogin.providerName(pageUrl)} · 验证框重建第 ${p.rebuilds.count} 次：${p.rebuilds.reasons.lastOrNull()?.let { ThirdPartyLogin.reasonText(it) } ?: "原因不明"} · ${p.describe()}")
            }
            if (v != verdict) {
                verdict = v
                if (v != ThirdPartyLogin.Verdict.NONE || lastLogged.isNotEmpty()) {
                    val line = "${ThirdPartyLogin.providerName(pageUrl)} · ${v.name} · ${p?.describe() ?: "验证已关闭"}"
                    if (line != lastLogged) { log(line); lastLogged = line }
                }
            }
        }
    }
    androidx.activity.compose.BackHandler { if (web.canGoBack()) web.goBack() else Nav.pop() }
    SubScaffold("网页登录") { pad ->
        // 提示条和进度条盖在网页上面，不占 WebView 的位置：2.1.9 把它们插在 WebView 上方，
        // 一出现 WebView 就变矮，页面跟着重新排版，验证面板也会被重绘
        Box(Modifier.padding(pad).fillMaxSize()) {
            AndroidView({ web }, Modifier.fillMaxSize())
            Column(Modifier.fillMaxWidth().align(Alignment.TopCenter)) {
            if (progress in 1..99) LinearProgressIndicator(progress = { progress / 100f }, Modifier.fillMaxWidth())
            val site = ThirdPartyLogin.providerName(pageUrl)
            val captchaShown = probe?.container == true
            val autoOpen = verdict.problem && dismissedFor != verdict
            if (captchaShown && (autoOpen || helpOpen)) {
                CaptchaHelp(
                    text = ThirdPartyLogin.explain(verdict, ThirdPartyLogin.providerFor(probe, site), site,
                        com.gushiin.app.data.WebEnv.harmonyHint, com.gushiin.app.data.WebEnv.chromeMajor(com.gushiin.app.data.Api.UA)),
                    software = web.layerType == android.view.View.LAYER_TYPE_SOFTWARE,
                    offerGithub = site == "LINUX DO",
                    onReload = { log("用户点了重新加载"); web.reload() },
                    onToggleLayer = {
                        softwareChoice = web.layerType != android.view.View.LAYER_TYPE_SOFTWARE
                        applyLayer()
                        applyCaptchaFix("切换显示方式")
                    },
                    onPassword = { log("用户改用账号密码登录"); Nav.pop() },
                    onGithub = { log("用户改用 GitHub 登录"); web.loadUrl("${Api.BASE}/oauth_login?provider=github") },
                    onDiag = { showDiag = true },
                    onClose = { helpOpen = false; dismissedFor = verdict },
                )
            } else if (captchaShown) {
                Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f), shadowElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = { helpOpen = true }, Modifier.fillMaxWidth()) { Text("人机验证没显示？点这里", fontSize = 13.sp) }
                }
            }
            }
            // 盖在网页底部，不改 WebView 尺寸；只在网站自己的登录页上显示（GitHub、LINUX DO 的密码 App 拿不到也不存）
            val onLoginPage = pageUrl.isEmpty() || android.net.Uri.parse(pageUrl).let { it.host?.endsWith("gushi.in") == true && (it.path ?: "").startsWith("/login") }
            if (onLoginPage) Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f), shadowElevation = 6.dp,
                modifier = Modifier.fillMaxWidth().align(Alignment.BottomCenter).imePadding()) {
                Column(Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) {
                    RememberRow(rememberWeb, hint = "在上面网页里用账号密码登录时生效，加密存在本机") { rememberWeb = it }
                }
            }
        }
    }
}

/** 人机验证加载不出来时的提示和替代办法 */
@Composable
private fun CaptchaHelp(
    text: String, software: Boolean, offerGithub: Boolean,
    onReload: () -> Unit, onToggleLayer: () -> Unit, onPassword: () -> Unit, onGithub: () -> Unit, onDiag: () -> Unit, onClose: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("人机验证没显示出来", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = onClose) { Text("收起") }
            }
            Text(text, fontSize = 13.sp)
            Text(
                "可以先切换显示方式（当前：${if (software) "软件绘制" else "硬件加速"}）或重新加载。还不行就换一种登录方式：" +
                    "App 里的账号密码登录用的是牛来自己的验证，不经过这一步。用系统浏览器登录不行：登录状态会留在浏览器里，App 拿不到。",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
            )
            Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onToggleLayer, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("切换显示方式", fontSize = 13.sp) }
                OutlinedButton(onClick = onReload, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("重新加载", fontSize = 13.sp) }
                TextButton(onClick = onDiag) { Text("诊断日志", fontSize = 13.sp) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onPassword, contentPadding = PaddingValues(horizontal = 12.dp)) { Text("改用账号密码登录", fontSize = 13.sp) }
                if (offerGithub) OutlinedButton(onClick = onGithub, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("改用 GitHub", fontSize = 13.sp) }
            }
        }
    }
}
