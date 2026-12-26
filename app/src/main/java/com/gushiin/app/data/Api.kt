package com.gushiin.app.data

import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MediaType.Companion.toMediaType
import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

open class ApiException(msg: String) : IOException(msg)

/** 首页已经没有「炒作风向」板块（网站下线了） */
class MarketFocusOffline : ApiException("网站已暂停炒作风向板块")

/** Cookie 直接存在系统 WebView 的 CookieManager 里，这样网页登录（GitHub / LINUX DO）和原生请求共用一份登录态 */
object WebViewCookieJar : CookieJar {
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val cm = CookieManager.getInstance()
        for (c in cookies) cm.setCookie(url.toString(), c.toString())
        cm.flush()
        if (Api.trace && cookies.isNotEmpty()) Diag.log("  Set-Cookie ${url.encodedPath}: " + cookies.joinToString(", ") { c ->
            val exp = if (c.expiresAt < System.currentTimeMillis()) "已删除" else if (c.persistent) "持久" else "会话"
            "${c.name}(${if (c.hostOnly) "仅" + url.host else "域 ." + c.domain} path=${c.path}${if (c.secure) " Secure" else ""}${if (c.httpOnly) " HttpOnly" else ""} $exp)"
        })
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val raw = CookieManager.getInstance().getCookie(url.toString()) ?: return emptyList()
        return raw.split(';').mapNotNull { Cookie.parse(url, it.trim()) }
    }
}

data class SubmitResult(val ok: Boolean, val message: String?, val redirect: String?, val page: String? = null, val json: String? = null)

object Api {
    const val BASE = Parser.BASE
    private const val FALLBACK_UA = "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    /** 网络层和所有 WebView 用同一个 UA：手机系统 WebView 自己的 UA。启动时由 init() 填上 */
    @Volatile var UA: String = FALLBACK_UA
        private set

    /** 登录、签到期间为 true：每一跳请求和网站设的 Cookie（只记名字和属性）写进诊断日志 */
    @Volatile var trace = false

    var appCtx: android.content.Context? = null
        internal set  // 测试里直接设

    fun init(ctx: android.content.Context) {
        appCtx = ctx.applicationContext
        CrashLog.install(ctx)
        Diag.init(ctx)
        KnownUsers.init(ctx)
        UA = runCatching { android.webkit.WebSettings.getDefaultUserAgent(ctx.applicationContext) }.getOrNull()?.takeIf { it.isNotBlank() } ?: FALLBACK_UA
    }

    /** 只给电脑上的界面测试用：设了就由它直接回应请求，不走网络。App 里永远是 null */
    @Volatile var testResponder: ((okhttp3.Request) -> okhttp3.Response?)? = null

    val client: OkHttpClient = Net.decoding(OkHttpClient.Builder()
        .addInterceptor { ch -> testResponder?.invoke(ch.request()) ?: ch.proceed(ch.request()) }
        .cookieJar(WebViewCookieJar)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .addInterceptor { ch -> ch.proceed(ch.request().newBuilder().header("User-Agent", UA).build()) })
        .addNetworkInterceptor { ch ->
            val req = ch.request()
            val r = ch.proceed(req)
            if (trace) Diag.log("  ${req.method} ${req.url.encodedPath}${req.url.encodedQuery?.let { "?$it" } ?: ""} → ${r.code}" +
                (r.header("Location")?.let { " 跳转到 $it" } ?: "") + (r.header("Content-Type")?.let { " [$it]" } ?: "") +
                (r.header("Content-Encoding")?.let { " 压缩=$it" } ?: "") +
                (r.header("cf-mitigated")?.let { " cf-mitigated=$it" } ?: ""))
            r
        }
        .build()

    @Volatile var indexNames: Map<String, Pair<String, String>> = emptyMap()

    private fun url(path: String) = if (path.startsWith("http")) path else BASE + path

    private fun check(r: Response): String {
        val body = r.body?.string() ?: ""
        if (!r.isSuccessful) throw ApiException("服务器返回 ${r.code}")
        return body
    }

    /** 一次 GET 的原始结果：最终地址（跟随跳转后）、状态码、HTML */
    data class Fetched(val url: String, val code: Int, val body: String, val hops: List<String>, val mitigated: String?) {
        val title: String get() = Regex("<title[^>]*>([^<]*)</title>", RegexOption.IGNORE_CASE).find(body)?.groupValues?.get(1)?.trim()?.let { org.jsoup.parser.Parser.unescapeEntities(it, false) } ?: ""
        fun describe() = "地址 $url · 状态码 $code · 标题「${title.ifEmpty { "（无标题）" }}」" + (if (hops.size > 1) " · 跳转 ${hops.joinToString(" → ")}" else "") + " · ${body.length} 字节"
    }

    suspend fun fetch(path: String): Fetched = withContext(Dispatchers.IO) {
        client.newCall(Request.Builder().url(url(path)).build()).execute().use { r ->
            val hops = ArrayList<String>()
            var p: Response? = r
            while (p != null) { hops.add(0, "${p.code} ${p.request.url.encodedPath}"); p = p.priorResponse }
            val body = r.body?.string() ?: ""
            // BrotliInterceptor 解开后会去掉 Content-Encoding；还留着就是没解开
            Net.undecodable(r.header("Content-Encoding"), body)?.let { why ->
                Diag.log("取 $path 失败：$why · 状态码 ${r.code} · ${body.length} 字节")
                throw ApiException(why)
            }
            Fetched(r.request.url.toString(), r.code, body, hops, r.header("cf-mitigated"))
        }
    }

    /**
     * CDN 的人机验证页（Cloudflare「Just a moment」、阿里云 WAF 的 acw_sc__v2 脚本页等）：
     * 网络层不会跑脚本，拿到的是一个空壳页面。这时交给看不见的 WebView 去打开一次，
     * 验证通过后的 Cookie 存在 CookieManager 里，网络层下次请求自动带上（两边 UA 一样）。
     */
    fun looksLikeChallenge(f: Fetched): Boolean {
        if (f.mitigated != null) return true
        val b = f.body
        if (b.contains("challenge-platform") || b.contains("cf-chl") || b.contains("acw_sc__v2") || b.contains("_waf_") || b.contains("aliyun_waf") || b.contains("slide-captcha", true)) return true
        if (f.title.contains("Just a moment", true) || f.title.contains("Attention Required", true) || f.title.contains("安全验证") || f.title.contains("访问验证")) return true
        // 正常页面都有 <main class="wrap">；没有、又很小、还带脚本的，多半是验证页
        return f.code in 200..299 && b.length < 6000 && !b.contains("class=\"wrap") && b.contains("<script", true)
    }

    private suspend fun viaWebView(path: String, why: String): WebPage.Result? {
        val ctx = appCtx ?: return null
        Diag.log("网络层拿到的不是正常页面（$why），改用 WebView 打开 $path")
        return try {
            WebPage.load(ctx, url(path)).also { Diag.log("WebView 结果：${it.describe()}") }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            Diag.log("WebView 打开失败：${e.javaClass.simpleName} ${e.message}"); null
        }
    }

    suspend fun html(path: String): Pair<String, String> {
        var f = fetch(path)
        if (looksLikeChallenge(f)) {
            val w = viaWebView(path, f.describe())
            if (w != null && w.html.isNotEmpty()) {
                // WebView 过了验证后网络层再取一次，拿服务端原始 HTML（WebView 的是脚本改过的 DOM）
                val again = fetch(path)
                f = if (!looksLikeChallenge(again)) again else Fetched(w.url, w.status ?: 200, w.html, listOf("WebView"), null)
            }
        }
        if (f.code !in 200..299) {
            Diag.log("取 $path 失败：${f.describe()}")
            throw ApiException("服务器返回 ${f.code}（页面「${f.title.ifEmpty { "无标题" }}」）")
        }
        loginGate(f.body)
        return f.body to f.url
    }

    /**
     * 列表解析出 0 条时分两种：真的没帖子（正常页面，有页面主体），或者拿到的根本不是列表页
     * （拦截页、验证页、跳到了别处、内容解不开）。后一种要报错，不能显示成空白。
     */
    private fun checkList(path: String, html: String, url: String, list: ListPage) {
        if (list.items.isNotEmpty()) return
        val d = Parser.doc(html, url)
        if (Parser.isListPage(d)) return
        val title = d.title().trim().ifEmpty { "无标题" }
        Diag.log("列表为空且不是正常列表页：$path → 地址 $url · ${Diag.pageSummary(d)} · ${html.length} 字节")
        throw ApiException("拿到的不是帖子列表页（页面「$title」，地址 ${url.removePrefix(BASE).ifEmpty { "/" }}）。详情见「我的 → 诊断日志」")
    }

    /**
     * 服务端用“提示：请登录后操作”之类的错误页代替 4xx。
     * 只认页面上真实显示的错误面板：脚本、模板里出现这个类名不算，否则登录后的正常页面也会被当成错误页。
     */
    private fun loginGate(html: String) {
        if (!html.contains("form-error-panel")) return
        val d = Parser.doc(html)
        val panel = d.select(".form-error-panel").firstOrNull { el -> el.parents().none { it.tagName() == "template" } } ?: return
        val p = panel.selectFirst("p")?.text()?.trim()?.ifEmpty { null } ?: "操作失败"
        throw ApiException(p)
    }

    // ------------------------------------------------------------------ 读
    data class Home(val user: CurrentUser?, val forums: List<Forum>, val list: ListPage, val guest: Boolean = false)

    suspend fun home(sort: String, page: Int): Home {
        val path = if (page <= 1) "/?sort=$sort" else "/?sort=$sort&p=$page"
        val (h, u) = html(path)
        return withContext(Dispatchers.Default) {
            val d = Parser.doc(h, u)
            if (indexNames.isEmpty()) indexNames = Parser.indexNames(h)
            val list = Parser.topicList(h, u)
            checkList(path, h, u, list)
            KnownUsers.addTopics(list.items)
            val forums = Parser.forums(h)
            if (forums.isEmpty()) Diag.log("首页没解析出版块列表：$path · ${Diag.pageSummary(d)}")
            Home(Parser.currentUser(d), forums, list, Parser.isGuest(d))
        }
    }

    suspend fun list(path: String, page: Int): ListPage {
        val sep = if (path.contains('?')) '&' else '?'
        val full = if (page <= 1) path else "$path${sep}p=$page"
        val (h, u) = html(full)
        return withContext(Dispatchers.Default) { Parser.topicList(h, u).also { checkList(full, h, u, it); KnownUsers.addTopics(it.items) } }
    }

    suspend fun topic(id: Long, page: Int): TopicPage {
        val (h, u) = html(if (page <= 1) "/topic/$id" else "/topic/$id?p=$page")
        return withContext(Dispatchers.Default) {
            Parser.topic(h, id, u).also { t ->
                KnownUsers.addPosts(t.posts)
                if (t.skipped.isNotEmpty()) Diag.log("帖子 $id 第 $page 页：${t.skipped.size} 个节点没当楼层显示 · " + t.skipped.joinToString(" | ").take(400))
                if (t.posts.isEmpty() && t.title.isBlank()) {
                    val d = Parser.doc(h, u)
                    val title = d.title().trim().ifEmpty { "无标题" }
                    Diag.log("帖子 $id 没解析出内容：地址 $u · ${Diag.pageSummary(d)} · ${h.length} 字节")
                    throw ApiException("拿到的不是帖子页面（页面「$title」）。详情见「我的 → 诊断日志」")
                }
            }
        }
    }

    /** 读当前登录用户。不走 loginGate：首页上任何提示面板都不该让"读登录状态"失败 */
    suspend fun me(): CurrentUser? {
        var f = fetch("/?sort=comment")
        if (looksLikeChallenge(f)) {
            viaWebView("/?sort=comment", f.describe())?.let { w ->
                val again = fetch("/?sort=comment")
                f = if (!looksLikeChallenge(again)) again else Fetched(w.url, w.status ?: 200, w.html, listOf("WebView"), null)
            }
        }
        if (f.code !in 200..299) throw ApiException("服务器返回 ${f.code}")
        return withContext(Dispatchers.Default) { Parser.currentUser(Parser.doc(f.body, f.url)) }
    }

    /** 登录刚完成时 Cookie 可能还没落盘，多试几次 */
    suspend fun meAfterLogin(): CurrentUser? {
        CookieManager.getInstance().flush()
        for (i in 0 until 4) {
            val u = try { me() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
            if (u != null) return u
            kotlinx.coroutines.delay(400L * (i + 1))
        }
        return null
    }

    // ------------------------------------------------------------------ 登录
    /**
     * 原生登录：直接拉网站的登录表单，在看不见的 WebView 里用网站自己的 cap.js 过人机验证，
     * 再由网络层把账号、密码和验证 token 一起提交（和网站页面脚本提交的字段一样）。
     * 不依赖登录页的布局，也不在网页里填表。密码只用这一次，不保存。
     */
    /** 登录失败时带上阶段，界面上直接显示，用户截图就能看出卡在哪一步 */
    class LoginError(val stage: String, detail: String) : ApiException("$stage：$detail")

    internal fun findLoginForm(d: org.jsoup.nodes.Document): org.jsoup.nodes.Element? {
        val live = { el: org.jsoup.nodes.Element -> el.parents().none { it.tagName() == "template" } }
        // 先找带密码框的 form；jsoup 偶尔会把 <form> 标签丢掉，那就退到 password 框所在的最近容器
        val pw = d.select("input[type=password], input[name=password]").firstOrNull(live) ?: return null
        return pw.parents().firstOrNull { it.tagName() == "form" }
            ?: d.select("form[action*=login]").firstOrNull(live)
            ?: pw.parents().firstOrNull { it.select("input[name=_csrf]").isNotEmpty() }
    }

    suspend fun login(ctx: android.content.Context, username: String, password: String, onStatus: (String) -> Unit): CurrentUser {
        Diag.section("账号密码登录 · App ${com.gushiin.app.BuildConfig.VERSION_NAME} · Android ${android.os.Build.VERSION.RELEASE} · ${android.os.Build.MODEL}")
        Diag.log("UA: $UA")
        Diag.log("登录前 Cookie：${Diag.cookieNames()}")
        trace = true
        try {
            return loginInner(ctx, username, password, onStatus).also { Diag.log("登录成功：用户 ${it.name}（id ${it.id}）") }
        } catch (e: ApiException) {
            Diag.log("登录失败 → ${e.message}"); throw e
        } catch (e: kotlinx.coroutines.CancellationException) {
            Diag.log("登录被取消"); throw e
        } catch (e: Exception) {
            Diag.log("登录异常 → ${e.javaClass.simpleName}: ${e.message}")
            throw LoginError("网络出错", "${e.javaClass.simpleName}：${e.message ?: "没有详细信息"}")
        } finally {
            trace = false
            Diag.log("结束时 Cookie：${Diag.cookieNames()}")
        }
    }

    private suspend fun loginInner(ctx: android.content.Context, username: String, password: String, onStatus: (String) -> Unit): CurrentUser {
        // ---------- 第 1 步：取登录页
        onStatus("正在打开登录页…")
        Diag.log("第 1 步：取登录页 /login")
        val f = fetch("/login")
        Diag.log("网络层结果：${f.describe()}")
        var pageHtml = f.body
        var pageUrl = f.url
        var d = Parser.doc(pageHtml, pageUrl)
        var formEl = findLoginForm(d)
        if (formEl == null) {
            Parser.currentUser(d)?.let { Diag.log("登录页跳到了已登录页面，直接用当前账号"); return it }
            Diag.log("网络层页面里没有登录表单：${Diag.pageSummary(d)}")
            // 交给 WebView 打开：会跑 CDN 验证脚本、也能拿到脚本渲染出来的表单
            onStatus("正在用内置浏览器打开登录页…")
            val w = viaWebView("/login", f.describe())
                ?: throw LoginError("取登录页失败", "${f.describe()}。内置浏览器也没能打开登录页")
            val wd = Parser.doc(w.html, w.url)
            Parser.currentUser(wd)?.let { Diag.log("内置浏览器里已是登录状态"); return it }
            // WebView 过了验证后，网络层再取一次，拿服务端原始表单（csrf 和会话对得上）
            val again = fetch("/login")
            Diag.log("网络层重试：${again.describe()}")
            val ad = Parser.doc(again.body, again.url)
            formEl = findLoginForm(ad)
            if (formEl != null) { d = ad; pageHtml = again.body; pageUrl = again.url }
            else {
                formEl = findLoginForm(wd)
                if (formEl != null) { d = wd; pageHtml = w.html; pageUrl = w.url }
            }
            if (formEl == null) throw LoginError("取登录页失败",
                "没在登录页里找到账号密码表单。网络层：${f.describe()}，${Diag.pageSummary(d)}；内置浏览器：${w.describe()}，${Diag.pageSummary(wd)}")
        }
        val spec = Parser.form(formEl)
        Diag.log("登录表单：提交到 ${spec.action}，字段 ${spec.fields.joinToString(",") { it.name + ":" + it.kind }}，人机验证 ${spec.cap?.let { "有（" + it.tokenField + "）" } ?: "无"}")
        val fl = baseFields(spec)
        if (fl.none { it.first == "_csrf" && it.second.isNotEmpty() }) Diag.log("注意：表单里没有 _csrf 值")
        val userField = spec.fields.firstOrNull { it.name in setOf("username", "user", "login", "account", "email", "name") }
            ?: spec.fields.firstOrNull { it.kind in setOf("text", "email") }
            ?: throw LoginError("取登录页失败", "登录表单里没有用户名栏（字段：${spec.fields.joinToString(",") { it.name }}）")
        val pwName = formEl.select("input[type=password]").firstOrNull()?.attr("name")?.ifEmpty { null } ?: "password"
        fl.put(userField.name, username)
        fl.put(pwName, password)
        spec.fields.filter { it.kind == "checkbox" && it.name.contains("remember", true) }.forEach { fl.put(it.name, it.value.ifEmpty { "1" }) }

        // ---------- 第 2 步：人机验证
        spec.cap?.let { cap ->
            onStatus("正在完成人机验证，大约需要几秒…")
            Diag.log("第 2 步：人机验证 ${cap.endpoint}")
            val token = try { CapSolver.solve(ctx, cap, onStatus) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                throw LoginError("人机验证失败", e.message ?: e.javaClass.simpleName)
            }
            Diag.log("人机验证通过，token 长度 ${token.length}")
            fl.put(cap.tokenField, token)
        }

        // ---------- 第 3 步：提交
        onStatus("正在登录…")
        Diag.log("第 3 步：提交 ${spec.action}")
        val r = try { submit(spec.action, fl, pageUrl) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            throw LoginError("提交登录失败", "${e.javaClass.simpleName}：${e.message}")
        }
        Diag.log("提交结果：ok=${r.ok}，网站提示「${r.message ?: ""}」，最终地址 ${r.redirect ?: ""}")
        if (!r.ok) throw LoginError("网站拒绝登录", r.message ?: "没有返回原因")

        // ---------- 第 4 步：确认登录状态
        onStatus("正在读取账号信息…")
        Diag.log("第 4 步：读取登录用户，Cookie：${Diag.cookieNames()}")
        r.page?.let { html -> Parser.currentUser(Parser.doc(html, r.redirect ?: "$BASE/"))?.let { Diag.log("提交后的页面已是登录状态"); return it } }
        return meAfterLogin() ?: throw LoginError("登录后读取不到用户",
            "网站没有报错，但首页还是未登录状态。提交后到了 ${r.redirect ?: "（未知）"}，当前 Cookie：${Diag.cookieNames()}")
    }

    // ------------------------------------------------------------------ 签到
    sealed class Checkin {
        data class Done(val message: String) : Checkin()
        object Already : Checkin()
        object NotLoggedIn : Checkin()
        data class Failed(val reason: String) : Checkin()
    }

    private val alreadyRe = Regex("今日已(领取|签到|获得)|已经签到|已签到|已领取")

    /**
     * 每日签到：页面 /user_level_checkin 里「领取今日签到奖励」的表单，要先过人机验证。
     * 网站脚本的做法是把验证 token 放进表单再提交，这里照做。
     */
    suspend fun checkin(ctx: android.content.Context): Checkin {
        val (h, u) = html("/user_level_checkin")
        val d = Parser.doc(h, u)
        if (Parser.currentUser(d) == null) return Checkin.NotLoggedIn
        val main = d.selectFirst(".main-panel") ?: d.body()
        val forms = main.select("form").filter { el -> el.parents().none { it.tagName() == "template" } }
        val formEl = forms.firstOrNull { it.attr("action").contains("checkin", true) && it.selectFirst("template[data-user-review-form-captcha]") != null }
            ?: forms.firstOrNull { it.selectFirst("template[data-user-review-form-captcha]") != null && it.text().contains("签到") }
            ?: forms.firstOrNull { it.attr("action").contains("checkin", true) && it.text().contains("领取") }
        if (formEl == null) {
            return if (alreadyRe.containsMatchIn(main.text())) Checkin.Already else Checkin.Failed("没找到签到按钮")
        }
        val spec = Parser.form(formEl)
        val f = baseFields(spec)
        spec.cap?.let { cap -> f.put(cap.tokenField, CapSolver.solve(ctx, cap)) }
        val r = submit(spec.action, f, "$BASE/user_level_checkin")
        if (!r.ok) {
            val m = r.message ?: ""
            return if (alreadyRe.containsMatchIn(m)) Checkin.Already else Checkin.Failed(m.ifEmpty { "签到失败" })
        }
        // 网站返回的提示优先；没有就回签到页读「今日已获得 N 积分」「连签 N 天」
        val pts = try {
            val (h2, u2) = html("/user_level_checkin")
            Parser.checkinSummary(Parser.doc(h2, u2))
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
        val msg = r.message?.takeIf { it.isNotBlank() && !it.startsWith("http") }
        return Checkin.Done(listOfNotNull(msg ?: "签到成功", pts?.takeIf { msg == null || !msg.contains("积分") }).joinToString("，"))
    }

    suspend fun notices(userId: Long, page: Int): Pair<List<Notice>, Boolean> {
        val (h, u) = html("/user/$userId?tab=notifications&box=all&p=$page")
        return withContext(Dispatchers.Default) {
            val d = Parser.doc(h, u)
            Parser.notices(h, u) to Parser.pagination(d).second
        }
    }

    suspend fun profile(userId: Long): UserProfile {
        val (h, _) = html("/user/$userId")
        return withContext(Dispatchers.Default) { Parser.profile(h, userId).also { KnownUsers.add(it.id, it.name, it.avatar) } }
    }

    /**
     * 页面脚本用的 JSON 接口（暗盘、复盘等）。拿不到数据时说清原因并写诊断日志：
     * 跳到登录页＝未登录；非 2xx＝接口报错；返回的不是 JSON＝接口或页面结构变了。
     */
    suspend fun json(path: String, referer: String): String = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url(path)).header("X-Requested-With", "XMLHttpRequest")
            .header("Accept", "application/json, text/plain, */*").header("Referer", url(referer)).build()
        client.newCall(req).execute().use { r ->
            val body = r.body?.string() ?: ""
            val finalPath = r.request.url.encodedPath
            val where = "$path → ${r.code} ${r.request.url}"
            when {
                finalPath.startsWith("/login") || (r.priorResponse != null && body.contains("name=\"password\"")) -> {
                    Diag.log("接口要登录：$where"); throw ApiException("需要先登录论坛才能看这里的数据")
                }
                !r.isSuccessful -> { Diag.log("接口报错：$where · ${body.take(200)}"); throw ApiException("接口报错（${r.code}）") }
                !body.trimStart().startsWith("{") && !body.trimStart().startsWith("[") -> {
                    Diag.log("接口返回的不是 JSON：$where · ${body.length} 字节 · ${body.take(120).replace("\n", " ")}")
                    throw ApiException(if (body.contains("信任等级")) "账号的信任等级不够，网站不给看" else "网站返回的不是数据，接口或页面结构可能变了")
                }
                else -> body
            }
        }
    }

    suspend fun quotes(): Pair<String, List<IndexQuote>> = withContext(Dispatchers.IO) {
        if (indexNames.isEmpty()) try { indexNames = Parser.indexNames(html("/").first) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { }
        val b = client.newCall(Request.Builder().url("$BASE/index.php?a=gi_quote").build()).execute().use { check(it) }
        Parser.quotes(JSONObject(b), indexNames)
    }

    suspend fun flashes(): Pair<String, List<Flash>> = withContext(Dispatchers.IO) {
        val b = client.newCall(Request.Builder().url("$BASE/market_flash_feed").build()).execute().use { check(it) }
        val j = JSONObject(b)
        j.optString("updated") to Parser.flashes(j.optString("html"))
    }

    // ------------------------------------------------------------------ 写
    /** 网页 topic_move_submit 发的表单：multipart 的 _csrf、topic_id、forum_id */
    fun moveFields(m: TopicMove, forumId: Int) = listOf("_csrf" to m.csrf, "topic_id" to m.topicId, "forum_id" to forumId.toString())

    /** 网页要求 HTTP 成功且 JSON 里 ok 为真；否则用 message，没有就是「移动失败，请稍后重试」 */
    fun moveResult(code: Int, body: String): SubmitResult {
        val j = runCatching { JSONObject(body.trim()) }.getOrNull()
        if (code !in 200..299 || j == null || !truthy(j.opt("ok")))
            return SubmitResult(false, j?.optString("message")?.ifBlank { null } ?: "移动失败，请稍后重试", null)
        return SubmitResult(true, j.optString("message").ifBlank { "已移动" }, j.optString("redirect").ifBlank { null }, json = body)
    }

    suspend fun moveTopic(m: TopicMove, forumId: Int, referer: String): SubmitResult = withContext(Dispatchers.IO) {
        val mb = okhttp3.MultipartBody.Builder().setType(okhttp3.MultipartBody.FORM)
        for ((k, v) in moveFields(m, forumId)) mb.addFormDataPart(k, v)
        val req = Request.Builder().url(m.endpoint).post(mb.build())
            .header("X-Requested-With", "XMLHttpRequest").header("Accept", "application/json")
            .header("Referer", referer).header("Origin", BASE).build()
        client.newCall(req).execute().use { r ->
            val body = r.body?.string() ?: ""
            Diag.log("移动版块：${r.code}，${body.take(200)}")
            moveResult(r.code, body)
        }
    }

    private fun truthy(v: Any?) = ChatSend.jsTruthy(v)

    /**
     * multipart=true 时和网页 fetch(form.action, {body: new FormData(form)}) 一样用 multipart/form-data 提交（2.1.17，私信用）。
     * 回应的解读一样：JSON 的 ok 为真才算成功，失败原因原样取 message / error。
     */
    suspend fun submit(action: String, fields: List<Pair<String, String>>, referer: String, multipart: Boolean = false): SubmitResult = withContext(Dispatchers.IO) {
        val reqBody: okhttp3.RequestBody = if (multipart) {
            val mb = okhttp3.MultipartBody.Builder().setType(okhttp3.MultipartBody.FORM)
            for ((k, v) in fields) mb.addFormDataPart(k, v)
            mb.build()
        } else {
            val fb = FormBody.Builder()
            for ((k, v) in fields) fb.add(k, v)
            fb.build()
        }
        val req = Request.Builder().url(action).post(reqBody)
            .header("X-Requested-With", "XMLHttpRequest")
            .header("Accept", "application/json, text/html;q=0.8")
            .header("Referer", referer)
            .header("Origin", BASE)
            .build()
        client.newCall(req).execute().use { r ->
            val body = r.body?.string() ?: ""
            val t = body.trimStart()
            val title = Regex("<title[^>]*>([^<]*)</title>", RegexOption.IGNORE_CASE).find(body)?.groupValues?.get(1)?.trim() ?: ""
            if (trace) Diag.log("  提交响应：${r.code}，最终地址 ${r.request.url}，${r.header("Content-Type") ?: "无类型"}，${body.length} 字节" +
                (if (title.isNotEmpty()) "，标题「$title」" else "") + (if (t.startsWith("{")) "，JSON ${t.take(300)}" else ""))
            if (t.startsWith("{")) {
                val j = JSONObject(t)
                val ok = truthy(j.opt("ok")) || (j.has("success") && truthy(j.opt("success")))
                return@use SubmitResult(ok && r.isSuccessful, j.optString("message").ifBlank { j.optString("msg") }.ifBlank { j.optString("error") }.ifBlank { null }, j.optString("redirect").ifBlank { null }, json = t)
            }
            if (!r.isSuccessful) return@use SubmitResult(false, "服务器返回 ${r.code}" + (if (title.isNotEmpty()) "（页面标题「$title」）" else "") +
                (r.header("cf-mitigated")?.let { "，被 CDN 防护拦下（$it）" } ?: ""), null)
            if (body.contains("form-error-panel")) {
                val panel = Parser.doc(body).select(".form-error-panel").firstOrNull { el -> el.parents().none { it.tagName() == "template" } }
                if (panel != null) return@use SubmitResult(false, panel.selectFirst("p")?.text()?.trim()?.ifEmpty { null } ?: panel.text().trim().ifEmpty { "操作失败" }, null)
            }
            // 表单页上内联显示的错误（不是错误页，而是登录页重新出现并带着提示）
            if (r.request.url.encodedPath.startsWith("/login") && body.contains("type=\"password\"")) {
                val dd = Parser.doc(body)
                val err = dd.select(".form-error, .alert, .error, .notice-error, [role=alert], .flash").firstOrNull { el -> el.parents().none { it.tagName() == "template" } && el.text().isNotBlank() }?.text()?.trim()
                return@use SubmitResult(false, err ?: "提交后又回到了登录页（网站没给出原因）", r.request.url.toString())
            }
            SubmitResult(true, null, r.request.url.toString(), body)
        }
    }

    private fun baseFields(form: FormSpec): MutableList<Pair<String, String>> =
        // 不带提交按钮自己的 name/value：网站脚本用 requestSubmit() 无参提交，同样不带
        form.fields.filter { it.checked && it.kind !in setOf("file", "submit", "button", "image", "reset") }
            .map { it.name to it.value }.toMutableList()

    private fun MutableList<Pair<String, String>>.put(name: String, value: String) {
        val i = indexOfFirst { it.first == name }
        if (i >= 0) this[i] = name to value else add(name to value)
    }

    suspend fun reply(topic: TopicPage, text: String): SubmitResult {
        // 每次重新取一下表单，拿最新的 _csrf
        val fresh = (try { topic(topic.id, maxOf(1, topic.lastPage ?: 1)).replyForm } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }) ?: topic.replyForm
            ?: throw ApiException("没找到回复框，可能需要重新登录")
        val f = baseFields(fresh)
        val ta = fresh.fields.firstOrNull { it.kind == "textarea" } ?: throw ApiException("回复框格式变了")
        f.put(ta.name, text)
        return submit(fresh.action, f, "$BASE/topic/${topic.id}")
    }

    fun applyExtras(base: MutableList<Pair<String, String>>, extras: Map<String, String?>): MutableList<Pair<String, String>> {
        for ((k, v) in extras) {
            if (k.endsWith("[]")) { base.removeAll { it.first == k }; v?.split('\u0000')?.filter { it.isNotEmpty() }?.forEach { base.add(k to it) }; continue }
            if (v == null) base.removeAll { it.first == k } else base.put(k, v)
        }
        return base
    }

    /** 原生表单提交：fields 是用户在原生界面上改过的完整值（字段名 → 值，null 表示不提交） */
    suspend fun submitNative(form: FormSpec, values: Map<String, String?>, referer: String): SubmitResult =
        submit(form.action, applyExtras(baseFields(form), values), referer)

    // ------------------------------------------------------------------ 上传（照网站 attachment_upload / paste_image_upload 脚本的做法）
    private fun mediaType(mime: String) = mime.toMediaTypeOrNull() ?: "application/octet-stream".toMediaType()

    /** 编辑器图片上传：POST file + _csrf → {url} 或 {data:{url}}，正文里插入 ![name](url) */
    suspend fun uploadImage(form: FormSpec, bytes: ByteArray, name: String, mime: String): String = withContext(Dispatchers.IO) {
        val url = form.upload?.imageUrl ?: throw ApiException("这个编辑器没有开放图片上传")
        val csrf = form.fields.firstOrNull { it.name == "_csrf" }?.value ?: ""
        val body = okhttp3.MultipartBody.Builder().setType(okhttp3.MultipartBody.FORM)
            .addFormDataPart("file", name, bytes.toRequestBody(mediaType(mime))).addFormDataPart("_csrf", csrf).build()
        val req = Request.Builder().url(url).post(body).header("X-Requested-With", "XMLHttpRequest").header("X-CSRF-Token", csrf)
            .header("Accept", "application/json").header("Referer", "$BASE/topic_edit").header("Origin", BASE).build()
        client.newCall(req).execute().use { r ->
            val b = r.body?.string() ?: ""
            val j = runCatching { JSONObject(b) }.getOrNull() ?: throw ApiException("图片上传失败（${r.code}）")
            val u = j.optString("url").ifBlank { j.optJSONObject("data")?.optString("url") ?: "" }
            if (u.isBlank()) throw ApiException(j.optString("err").ifBlank { j.optString("error").ifBlank { j.optString("message").ifBlank { "图片上传失败（${r.code}）" } } })
            if (u.startsWith("/")) BASE + u else u
        }
    }

    /** 附件上传：POST attachment + _csrf 到 .attachment-uploader[data-upload-url] → {ok, markdown}，网站返回的 markdown 直接插入正文 */
    suspend fun uploadAttachment(form: FormSpec, bytes: ByteArray, name: String, mime: String): String = withContext(Dispatchers.IO) {
        val up = form.upload ?: throw ApiException("这个编辑器没有开放附件上传")
        val url = up.attachmentUrl ?: throw ApiException("这个编辑器没有开放附件上传")
        if (bytes.size > up.attachmentMaxMb * 1024L * 1024L) throw ApiException("附件不能超过 ${up.attachmentMaxMb}MB")
        val csrf = form.fields.firstOrNull { it.name == "_csrf" }?.value ?: ""
        val body = okhttp3.MultipartBody.Builder().setType(okhttp3.MultipartBody.FORM)
            .addFormDataPart("_csrf", csrf).addFormDataPart("attachment", name, bytes.toRequestBody(mediaType(mime))).build()
        val req = Request.Builder().url(url).post(body).header("X-Requested-With", "XMLHttpRequest").header("X-CSRF-Token", csrf)
            .header("Accept", "application/json").header("Referer", "$BASE/topic_edit").header("Origin", BASE).build()
        client.newCall(req).execute().use { r ->
            val b = r.body?.string() ?: ""
            val j = runCatching { JSONObject(b) }.getOrNull() ?: throw ApiException("附件上传失败（${r.code}）")
            val md = j.optString("markdown")
            if ((j.has("ok") && !ChatSend.okOf(j)) || md.isBlank()) throw ApiException(j.optString("error").ifBlank { j.optString("message").ifBlank { "附件上传失败（${r.code}）" } })
            md
        }
    }

    /** 和网站编辑器一样由服务端渲染预览（只渲染，不保存）；没有预览接口时返回 null，调用方用本地转换 */
    suspend fun preview(form: FormSpec, body: String): String? = withContext(Dispatchers.IO) {
        val url = form.upload?.previewUrl ?: return@withContext null
        val csrf = form.fields.firstOrNull { it.name == "_csrf" }?.value ?: ""
        val fb = okhttp3.MultipartBody.Builder().setType(okhttp3.MultipartBody.FORM)
            .addFormDataPart("body", body).addFormDataPart("topic_id", form.upload.topicId).addFormDataPart("_csrf", csrf).build()
        val req = Request.Builder().url(url).post(fb).header("X-Requested-With", "XMLHttpRequest").header("Referer", "$BASE/topic_edit").header("Origin", BASE).build()
        client.newCall(req).execute().use { r ->
            val j = runCatching { JSONObject(r.body?.string() ?: "") }.getOrNull()
            if (j == null || !ChatSend.okOf(j)) { Diag.log("预览接口失败：${r.code} ${j?.optString("message").orEmpty()}"); null } else j.optString("html")
        }
    }

    /** points：网页 submitLike 里 data.set("like_coin_coin_points", points)；0 是直接点赞 / 取消点赞，主楼「点赞打赏」至少 1 */
    suspend fun like(info: LikeInfo, topicId: Long, points: Int = 0): SubmitResult {
        val f = info.fields.toMutableList()
        f.put("like_coin_coin_points", maxOf(0, points).toString())
        return submit(info.formAction, f, "$BASE/topic/$topicId")
    }

    /** 2.1.22：编辑页（/topic_edit/ID、/reply_edit/ID）就是带原内容的发帖 / 回帖表单 */
    suspend fun editForm(url: String): FormSpec {
        val (h, u) = html(url)
        if (u.contains("/login")) throw ApiException("登录后才能编辑")
        return Parser.newTopicForm(h, url) ?: throw ApiException("没找到编辑表单，可能没有编辑权限")
    }

    /** 2.1.22：提交编辑。回帖的编辑页没有标题和版块，只填表单里有的栏 */
    suspend fun submitEdit(form: FormSpec, editUrl: String, forum: String?, title: String, content: String,
                           items: List<TopicExtras.Item>, values: Map<String, List<String>>): SubmitResult {
        val f = TopicExtras.merge(baseFields(form), items, values)
        val ln = TopicExtras.levelName(items)
        if (f.any { it.first == ln }) TopicExtras.ensureViewLevel(f, ln, levelOptions(items))
        forumField(form)?.let { if (forum != null) f.put(it.name, forum) }
        titleField(form)?.let { f.put(it.name, title) }
        bodyField(form)?.let { f.put(it.name, content) } ?: throw ApiException("编辑表单里没有内容栏")
        return submit(form.action, f, if (editUrl.startsWith("http")) editUrl else BASE + editUrl)
    }

    private fun levelOptions(items: List<TopicExtras.Item>) = items.firstOrNull { TopicExtras.isLevel(it) }?.first?.options.orEmpty()

    suspend fun newTopicForm(): FormSpec {
        val (h, _) = html("/topic_edit")
        return Parser.newTopicForm(h) ?: throw ApiException("没找到发帖表单，可能需要登录")
    }

    // 2.1.22：编辑回帖的表单没有标题和版块，退而求其次时不能把「查看等级」下拉框、红包口令框认成版块和标题
    private fun extraName(n: String) = n == TopicExtras.VIEW_LEVEL || n.startsWith("point_gift") || n.contains("pass", true) || n.contains("level", true)
    fun forumField(form: FormSpec) = form.fields.firstOrNull { it.kind == "select" && (it.name.contains("forum", true) || it.name == "node_id") }
        ?: form.fields.firstOrNull { it.kind == "select" && !extraName(it.name) && form.fields.any { f -> f.kind == "text" && f.name.contains("title", true) } }
    fun titleField(form: FormSpec) = form.fields.firstOrNull { it.kind == "text" && it.name.contains("title", true) }
        ?: form.fields.firstOrNull { it.kind == "text" && !extraName(it.name) && form.fields.any { f -> f.kind == "select" && (f.name.contains("forum", true) || f.name == "node_id") } }
    fun bodyField(form: FormSpec) = form.fields.firstOrNull { it.kind == "textarea" && (it.name.contains("content", true) || it.name.contains("body", true) || it.name.contains("message", true)) }
        ?: form.fields.firstOrNull { it.kind == "textarea" }

    /**
     * extras：发帖页上「下载资源」「点赞设置」「添加投票」「等级权限」等附加字段的值（字段名 → 值）。
     * 勾选框 / 单选取消时传 null，从提交里去掉。
     */
    /** 带四个附加选项的发帖：附加字段按原生界面上的值提交，其余字段照表单原样 */
    suspend fun postTopicFull(form: FormSpec, forum: String?, title: String, content: String,
                              items: List<TopicExtras.Item>, values: Map<String, List<String>>): SubmitResult {
        val ln = TopicExtras.levelName(items)
        val f = TopicExtras.ensureViewLevel(TopicExtras.merge(baseFields(form), items, values), ln, levelOptions(items))
        forumField(form)?.let { if (forum != null) f.put(it.name, forum) }
        titleField(form)?.let { f.put(it.name, title) } ?: throw ApiException("发帖表单里没有标题栏")
        bodyField(form)?.let { f.put(it.name, content) } ?: throw ApiException("发帖表单里没有内容栏")
        return submit(form.action, f, "$BASE/topic_edit")
    }

    suspend fun postTopic(form: FormSpec, forum: String?, title: String, content: String, extras: Map<String, String?> = emptyMap()): SubmitResult {
        val items = TopicExtras.items(form)
        val ln = TopicExtras.levelName(items)
        val f = TopicExtras.ensureViewLevel(applyExtras(baseFields(form), extras), ln, levelOptions(items))
        forumField(form)?.let { if (forum != null) f.put(it.name, forum) }
        titleField(form)?.let { f.put(it.name, title) } ?: throw ApiException("发帖表单里没有标题栏")
        bodyField(form)?.let { f.put(it.name, content) } ?: throw ApiException("发帖表单里没有内容栏")
        return submit(form.action, f, "$BASE/topic_edit")
    }

    suspend fun sitePage(path: String, page: Int = 1): SitePage {
        val sep = if (path.contains('?')) '&' else '?'
        val (h, u) = html(if (page <= 1) path else "$path${sep}p=$page")
        if (u.contains("/login") && !path.startsWith("/login")) throw ApiException("这个页面要登录后才能看")
        return Parser.sitePage(h, u)
    }

    /**
     * 「炒作风向」卡片：服务器只在登录后的首页 / 里渲染，没有单独接口。
     * 没登录、页面上没有卡片、卡片里认不出条目，都给出明确原因并写诊断日志。
     */
    /** 侧栏「涨跌统计」「市场量能」「涨停表现」：服务器在 /market_flash 页面里直接生成 */
    suspend fun marketSentiment(): MarketSentiment.Card {
        val (h, _) = html("/market_flash")
        return withContext(Dispatchers.Default) { MarketSentiment.parse(h) } ?: throw IllegalStateException("页面里没有涨跌统计")
    }

    /**
     * 「仓位控制」：先取页面脚本轮询的 /pm_data（只认站内请求，带 Referer），拿不到再读首页侧栏卡片。
     */
    suspend fun positionMeter(): PositionMeter.Card {
        val fromJson = runCatching { json("/pm_data", "/") }
            .mapCatching { withContext(Dispatchers.Default) { PositionMeter.parseJson(it) } }
            .onFailure { Diag.log("仓位控制：/pm_data 没取到（${it.message}），改读首页侧栏") }
            .getOrNull()
        if (fromJson != null) return fromJson
        val (h, u) = html("/")
        return withContext(Dispatchers.Default) {
            PositionMeter.parse(h) ?: run {
                Diag.log("仓位控制：首页没有 data-position-meter 卡片 · 地址 $u · ${h.length} 字节")
                throw ApiException("网站上暂时没有仓位控制数据")
            }
        }
    }

    suspend fun marketFocus(): MarketFocus.Card {
        val (h, u) = html("/")
        return withContext(Dispatchers.Default) {
            val d = Parser.doc(h, u)
            val card = MarketFocus.parseCard(d)
            if (card == null) {
                val guest = Parser.isGuest(d) || Parser.currentUser(d) == null
                Diag.log("炒作风向：首页没有 data-mf-card 卡片（${if (guest) "访客状态" else "已登录"}）· 地址 $u · ${Diag.pageSummary(d)} · ${h.length} 字节")
                if (guest) throw ApiException("炒作风向要先登录论坛才能看（网站只给登录用户显示）")
                // 2026-12 起网站首页和脚本里都没有 market_focus 了：当成板块已下线，卡片只留一行
                throw MarketFocusOffline()
            }
            Diag.log("炒作风向：${card.tabs.joinToString { "${it.label} ${it.items.size} 条" }}，${card.updated ?: "无更新时间"}，默认页签 ${card.defaultTab}")
            if (card.itemCount == 0 && card.tabs.all { it.empty == null } && card.closed == null)
                Diag.log("炒作风向：卡片在，但一条也没认出来，也没有空态提示，可能页面结构变了")
            card
        }
    }

    /** 炒作风向条目详情 /mf_detail/{id}[?kind=topic] */
    suspend fun marketFocusDetail(path: String): MarketFocus.Detail {
        val (h, u) = html(path)
        if (u.contains("/login") && !path.startsWith("/login")) { Diag.log("炒作风向详情 $path 跳到了登录页"); throw ApiException("这条炒作风向要先登录论坛才能看") }
        return withContext(Dispatchers.Default) {
            MarketFocus.parseDetail(h, u) ?: run {
                Diag.log("炒作风向详情 $path 没认出结构 · ${Diag.pageSummary(Parser.doc(h, u))} · ${h.length} 字节")
                throw ApiException("这条详情的页面结构没认出来，可以点「网页版」查看。详情见「我的 → 诊断日志」")
            }
        }
    }

    /** 个人页（积分、钱包、动态、评审团、等级、点赞、邀请、API Key）：原生解析，拿不到主内容时同时给出通用解析的结果做兜底 */
    suspend fun personal(path: String, page: Int = 1): Pair<Personal.Page, SitePage?> {
        val url = Personal.pageUrl(path, page)
        val (h, u) = html(url)
        if (u.contains("/login") && !path.startsWith("/login")) { Diag.log("个人页 $path 跳到了登录页"); throw ApiException("这个页面要登录后才能看，请先登录") }
        val p = Personal.parse(h, u)
        val d = Parser.doc(h, u)
        Diag.log("个人页 $url：统计 ${p.stats.size}、记录 ${p.records.size}、规则 ${p.rules.size}、表单 ${p.forms.size}、第 ${p.page}/${p.lastPage ?: "?"} 页 · ${Diag.pageSummary(d)}")
        p.problems.forEach { Diag.log("个人页 $url：$it") }
        if (p.recognized) return p to null
        val weak = p.records.isEmpty() && p.stats.isEmpty() && p.rules.isEmpty() && p.forms.isEmpty() && p.empty == null
        val missing = p.records.isEmpty() && p.topics.isEmpty() && (p.lastPage ?: 1) > 1
        // 翻页（第 2 页以后）认不出时不回退整页，只当作没有更多
        if (page > 1) { if (p.records.isEmpty()) Diag.log("个人页 $url 第 $page 页没认出记录，停止加载更多"); return p to null }
        if (weak || missing) Diag.log("个人页 $url 没认出主要内容（${if (missing) "有分页但没认出记录" else "页面结构没认出"}），只显示通用解析的网页内容")
        return p to (if (weak || missing) runCatching { Parser.sitePage(h, u) }.getOrNull() else null)
    }

    /** 搜索是登录后才能用的 POST 表单（标题 / 内容 / 回帖三种范围） */
    suspend fun search(q: String, scope: String): ListPage {
        val (h, u) = html("/search")
        val d = Parser.doc(h, u)
        val fEl = (d.selectFirst(".main-panel") ?: d.body()).select("form").toList()
            .firstOrNull { it.selectFirst("input[type=text][name], input[type=search][name], input:not([type])[name]") != null }
        if (fEl == null) {
            // 偶尔服务端也支持 GET
            return list("/search?q=" + URLEncoder.encode(q, "UTF-8"), 1)
        }
        val form = Parser.form(fEl)
        val fields = form.fields.filter { it.kind !in setOf("radio", "checkbox", "submit", "button", "file") || (it.kind == "checkbox" && it.checked) }
            .map { it.name to it.value }.toMutableList()
        val text = form.fields.first { it.kind == "text" || it.kind == "search" }
        fields.put(text.name, q)
        val radios = form.fields.filter { it.kind == "radio" }
        if (radios.isNotEmpty()) {
            val pick = radios.firstOrNull { (it.label ?: "").contains(scope) } ?: radios.firstOrNull { it.checked } ?: radios.first()
            fields.put(pick.name, pick.value)
        }
        return withContext(Dispatchers.IO) {
            val req = if (form.method == "post") {
                val fb = FormBody.Builder(); fields.forEach { fb.add(it.first, it.second) }
                Request.Builder().url(form.action).post(fb.build()).header("Referer", "$BASE/search").header("Origin", BASE).build()
            } else {
                val b = okhttp3.HttpUrl.Builder().scheme("https").host("www.gushi.in").encodedPath(java.net.URL(form.action).path)
                fields.forEach { b.addQueryParameter(it.first, it.second) }
                Request.Builder().url(b.build()).build()
            }
            client.newCall(req).execute().use { r ->
                val b = check(r); loginGate(b)
                Parser.topicList(b, r.request.url.toString()).copy(hasNext = false)
            }
        }
    }

    fun logout() {
        val cm = CookieManager.getInstance()
        cm.removeAllCookies(null)
        cm.flush()
    }
}
