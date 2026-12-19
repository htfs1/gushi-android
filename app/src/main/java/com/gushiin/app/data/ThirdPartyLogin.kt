package com.gushiin.app.data

import org.json.JSONObject

/**
 * 网页登录里的三方登录（LINUX DO、GitHub）和它们的人机验证。
 *
 * LINUX DO 是 Discourse，登录时弹出的「人机验证」面板用的是 hCaptcha：
 * 脚本来自 js.hcaptcha.com，验证框是 newassets.hcaptcha.com 的 iframe，接口在 api.hcaptcha.com。
 * 这里放不依赖 Android 的判断逻辑，方便单元测试：WebView 那边只管调用。
 */
object ThirdPartyLogin {
    enum class Kind { SITE, LOGIN_PROVIDER, CAPTCHA, OTHER }

    /** 三方登录页所在的站点 */
    private val providers = listOf(
        "linux.do" to "LINUX DO",
        "github.com" to "GitHub",
    )

    /** 人机验证服务的域名 → 名字 */
    private val captchaHosts = listOf(
        "hcaptcha.com" to "hCaptcha",
        "challenges.cloudflare.com" to "Cloudflare Turnstile",
        "recaptcha.net" to "reCAPTCHA",
        "arkoselabs.com" to "GitHub 验证",
        "octocaptcha.com" to "GitHub 验证",
    )

    fun host(url: String?): String? =
        runCatching { java.net.URI(url ?: return null).host?.lowercase()?.trimEnd('.') }.getOrNull()

    private fun under(host: String, domain: String) = host == domain || host.endsWith(".$domain")

    fun kind(url: String?): Kind {
        val h = host(url) ?: return Kind.OTHER
        if (under(h, "gushi.in")) return Kind.SITE
        if (captchaName(url) != null) return Kind.CAPTCHA
        if (providers.any { under(h, it.first) }) return Kind.LOGIN_PROVIDER
        return Kind.OTHER
    }

    /** 三方登录站的名字；不是已知的就用域名 */
    fun providerName(url: String?): String {
        val h = host(url) ?: return "三方网站"
        return providers.firstOrNull { under(h, it.first) }?.second ?: h
    }

    fun captchaName(url: String?): String? {
        val h = host(url) ?: return null
        captchaHosts.firstOrNull { under(h, it.first) }?.let { return it.second }
        // reCAPTCHA 在 google.com/recaptcha 和 gstatic.com/recaptcha 下
        if ((under(h, "google.com") || under(h, "gstatic.com")) && (url ?: "").contains("/recaptcha")) return "reCAPTCHA"
        return null
    }

    /** 验证服务自己的链接（hCaptcha 框里的「隐私」「条款」等）：新窗口打开时交给系统浏览器 */
    fun isProviderInfoLink(url: String?): Boolean {
        val h = host(url) ?: return false
        return captchaName(url) != null || under(h, "hcaptcha.com") || under(h, "cloudflare.com") || under(h, "policies.google.com")
    }

    enum class Route { WEBVIEW, EXTERNAL, BLOCK }

    /**
     * 导航怎么处理。http(s) 全部留在 WebView（不按域名拦，验证和 OAuth 跳转都要走得通）。
     * 子框架的导航一律交给 WebView 自己处理：2.1.8 把子框架的 about:/blob:/data: 也拦掉了，可能卡住验证 iframe。
     * 主框架的 intent:/mailto:/tel: 等交给系统，其它未知协议不打开。
     */
    fun route(url: String, mainFrame: Boolean): Route {
        val scheme = url.substringBefore(':', "").lowercase()
        if (scheme == "http" || scheme == "https") return Route.WEBVIEW
        if (!mainFrame) return Route.WEBVIEW
        return when (scheme) {
            "about", "blob", "data", "javascript" -> Route.WEBVIEW
            "intent", "mailto", "tel", "sms", "market" -> Route.EXTERNAL
            else -> Route.BLOCK
        }
    }

    /** 写进日志的地址：去掉查询串和 # 后面（OAuth 的 code、state、token 都在那里） */
    fun safeUrl(url: String?): String {
        if (url.isNullOrEmpty()) return "（空）"
        val u = runCatching { java.net.URI(url) }.getOrNull()
        if (u?.scheme == null || u.host == null) return url.substringBefore('?').substringBefore('#').take(80)
        val q = if (u.rawQuery != null || u.rawFragment != null) "?…" else ""
        return ("${u.scheme}://${u.host}${u.rawPath ?: ""}".take(160)) + q
    }

    enum class ConsoleNote { LOG, HARMLESS, SKIP }

    /**
     * 控制台消息怎么记。已知无害的两种只记一次说明，不算问题：
     * - Turnstile 的「Fetch API cannot load data:, … Content Security Policy」：linux.do 登录页上那个看不见的
     *   Cloudflare Turnstile 自己去连 data:, 被它自己页面的安全策略拦下。电脑上的 Chrome 也一样报，不影响验证。
     * - hCaptcha 框里的「Blocked aria-hidden on a <body> element」：Chrome 的无障碍提示，框里弹出挑战时会出现，不影响显示。
     */
    fun classifyConsole(msg: String, source: String?): ConsoleNote {
        val h = host(source) ?: ""
        if (under(h, "challenges.cloudflare.com") && msg.contains("data:,") && msg.contains("Content Security Policy", ignoreCase = true)) return ConsoleNote.HARMLESS
        if (msg.contains("aria-hidden") && msg.contains("accessibility", ignoreCase = true)) return ConsoleNote.HARMLESS
        return if (consoleWorthLogging(msg)) ConsoleNote.LOG else ConsoleNote.SKIP
    }

    fun harmlessNote(msg: String): String =
        if (msg.contains("aria-hidden")) "hCaptcha 框里有一条无障碍提示（aria-hidden），说明框里已经在弹挑战，这条本身不影响显示；同类的不再记"
        else "Cloudflare Turnstile 自己的报错（它连 data:, 被它自己页面的安全策略拦下），电脑上的 Chrome 也一样报，不影响登录；同类的不再记"

    /** 控制台消息里只记和验证、拦截有关的 */
    fun consoleWorthLogging(msg: String): Boolean =
        Regex("(?i)captcha|turnstile|refused|content security|csp|blocked|cross-origin|frame-ancestors|third-party|storage access").containsMatchIn(msg)

    /** 控制台消息脱敏：去掉地址里的查询串，去掉长串（可能是令牌） */
    fun sanitizeConsole(msg: String): String =
        msg.replace(Regex("""(https?://[^\s?#'"]+)[?#][^\s'"]*"""), "$1?…")
            .replace(Regex("""[A-Za-z0-9_\-.]{40,}"""), "…")
            .replace('\n', ' ').take(300)

    // ------------------------------------------------------------------ 验证组件状态

    /**
     * 2.1.10 找到的白框原因：Compose 的 AndroidView 给 WebView 的布局参数是 WRAP_CONTENT，
     * Android WebView 碰到高度 WRAP_CONTENT 会打开 Blink 的 forceZeroLayoutHeight，页面里的 100vh 变成 0。
     * linux.do 的样式表有一条 `iframe { max-height: min(1000px, 200vh) }`，于是 hCaptcha 的验证框
     * 被压成 302x0：框在、内容也在加载、消息也在发，就是看不见。
     * 根治在 WebSetup（布局参数改成 MATCH_PARENT）；这里再兜一层：给验证框去掉 max-height 限制。
     * 只加一条样式、只改验证框自己的 max-height，不重建、不重载验证框，也不碰页面上的其它东西。
     */
    val CAPTCHA_FIX_JS = """(function(){try{var d=document,r='';
if(!d.getElementById('gs-cap-fix')){var s=d.createElement('style');s.id='gs-cap-fix';
s.textContent='iframe[src*="hcaptcha.com"],iframe[src*="challenges.cloudflare.com"],iframe[src*="/recaptcha/"],.h-captcha iframe,#h-captcha-field iframe,.captcha-container iframe,.cf-turnstile iframe,.g-recaptcha iframe{max-height:none !important}';
(d.head||d.documentElement).appendChild(s);r='added';}
var l=d.querySelectorAll('iframe[src*="hcaptcha.com"]'),n=0;
for(var i=0;i<l.length;i++){var f=l[i];if(f.getBoundingClientRect().height===0&&parseInt(f.style.height||'0',10)>0&&getComputedStyle(f).display!=='none'&&f.style.getPropertyValue('max-height')!=='none'){f.style.setProperty('max-height','none','important');n++;}}
return r+(n?' forced '+n:'');}catch(e){return 'err';}})()"""

    /**
     * 注入到三方登录页里只读地看验证组件的状态，不点任何东西。
     * 第一次运行时挂上三个只看不改的监听（被动、不拦截、不改消息）：
     * - message：按来源数验证框发给页面的消息，hCaptcha 的再按 label 数一下类型（只取 label，不碰 token）
     * - resize：窗口尺寸变化次数和时间
     * - MutationObserver：hCaptcha 勾选框 iframe 有几个不同的（同一个元素挪位置不算），被移走时记一下原因
     *   （弹窗关了 / 容器换了 / 框换了，之前窗口尺寸刚变过）
     * 每次运行时临时放一个看不见的 100vh 方块量一下 vh，量完马上移走。
     */
    val PROBE_JS = """(function(){try{
var w=window,d=document;
function hn(u){try{return new URL(u,location.href).hostname;}catch(x){return '';}}
function un(h,dm){return h===dm||h.slice(-dm.length-1)==='.'+dm;}
function kd(h){return un(h,'hcaptcha.com')?'h':un(h,'challenges.cloudflare.com')?'t':(un(h,'google.com')||un(h,'recaptcha.net'))?'g':(un(h,'arkoselabs.com')||un(h,'octocaptcha.com'))?'a':'';}
function ic(f){return kd(hn(f.src))==='h'&&/frame=checkbox(&|${'$'})/.test(f.src||'');}
function cf(n){var o=[];if(!n||n.nodeType!==1)return o;if(n.tagName==='IFRAME'){if(ic(n))o.push(n);return o;}if(n.querySelectorAll){var l=n.querySelectorAll('iframe');for(var i=0;i<l.length;i++)if(ic(l[i]))o.push(l[i]);}return o;}
if(!w.__gsCap){w.__gsCap={};w.__gsLb={};w.__gsRb={a:0,r:0,y:[]};w.__gsRs=0;w.__gsRn=0;w.__gsA=new WeakSet();w.__gsR=new WeakSet();
(function(){var l=d.querySelectorAll('iframe');for(var i=0;i<l.length;i++)if(ic(l[i])){w.__gsA.add(l[i]);w.__gsRb.a++;}})();
w.addEventListener('message',function(e){try{var k=kd(hn(e.origin));if(!k)return;w.__gsCap[k]=(w.__gsCap[k]||0)+1;
if(k==='h'&&typeof e.data==='string'&&e.data.length<50000&&e.data.indexOf('hcaptcha')>=0){var o=JSON.parse(e.data),lb=String(o&&o.label||'');if(/^[A-Za-z0-9_-]{1,40}${'$'}/.test(lb))w.__gsLb[lb]=(w.__gsLb[lb]||0)+1;}}catch(x){}},{capture:true,passive:true});
w.addEventListener('resize',function(){w.__gsRs=Date.now();w.__gsRn++;},{passive:true});
try{new MutationObserver(function(ms){for(var i=0;i<ms.length;i++){var m=ms[i],j,k,g;
for(j=0;j<m.addedNodes.length;j++){g=cf(m.addedNodes[j]);for(k=0;k<g.length;k++)if(!w.__gsA.has(g[k])){w.__gsA.add(g[k]);w.__gsRb.a++;}}
for(j=0;j<m.removedNodes.length;j++){var n=m.removedNodes[j];g=cf(n);for(k=0;k<g.length;k++){if(w.__gsR.has(g[k])||g[k].isConnected)continue;w.__gsR.add(g[k]);w.__gsRb.r++;var y=!d.querySelector('.d-modal')?'m':n.tagName==='IFRAME'?'f':'c';if(Date.now()-w.__gsRs<1500)y+='r';w.__gsRb.y.push(y);if(w.__gsRb.y.length>6)w.__gsRb.y.shift();}}}}).observe(d.documentElement,{childList:true,subtree:true});}catch(x){}}
var all=d.querySelectorAll('.captcha-container,#h-captcha-field,.h-captcha,.cf-turnstile,.g-recaptcha,#g-recaptcha');
var c=null;for(var j=0;j<all.length;j++){var el0=all[j];if((el0.closest&&el0.closest('.d-modal'))||el0.getBoundingClientRect().height>0||el0.querySelector('iframe')){c=el0;break;}}
var ck=!c?'':(c.id==='h-captcha-field'||/(^|\s)h-captcha/.test(c.className))?'h':/cf-turnstile/.test(c.className)?'t':/g-recaptcha/.test(c.className+' '+c.id)?'g':'';
var list=c?c.querySelectorAll('iframe'):[];
var f=[];for(var i=0;i<list.length;i++){var el=list[i];var r=el.getBoundingClientRect();var st=getComputedStyle(el);f.push({h:hn(el.src),w:Math.round(r.width),ht:Math.round(r.height),v:st.visibility!=='hidden'&&st.display!=='none'&&st.opacity!=='0',sw:String(el.style.width||'').slice(0,12),sh:String(el.style.height||'').slice(0,12),mh:String(st.maxHeight||'').slice(0,24)});}
var vh=-1;try{var t=d.createElement('div');t.style.cssText='position:absolute;left:0;top:0;width:1px;height:100vh;visibility:hidden;pointer-events:none';(d.body||d.documentElement).appendChild(t);vh=Math.round(t.getBoundingClientRect().height);t.remove();}catch(x){}
var e=d.querySelector('.d-modal .alert-error');
var cr=c?c.getBoundingClientRect():null;
return JSON.stringify({c:!!c,k:ck,l:!!(c&&/captcha-loading/.test(c.className)),cw:cr?Math.round(cr.width):0,ch:cr?Math.round(cr.height):0,e:e?(e.innerText||'').slice(0,160):'',f:f,n:w.__gsCap,lb:w.__gsLb,rb:w.__gsRb,rs:w.__gsRn,vh:vh,ih:w.innerHeight,fx:!!d.getElementById('gs-cap-fix'),a:{h:!!w.hcaptcha,t:!!w.turnstile,g:!!w.grecaptcha},m:!!d.querySelector('.d-modal')});
}catch(err){return JSON.stringify({x:String(err).slice(0,120)});}})()"""

    data class Frame(
        val host: String, val w: Int, val h: Int, val visible: Boolean,
        /** iframe 自己 style 上写的宽高（hCaptcha 的 api.js 设的），和算出来的 max-height */
        val styleW: String = "", val styleH: String = "", val maxH: String = "",
    ) {
        val shown get() = visible && w > 0 && h > 0
        /** 有宽度、没高度：被压扁了 */
        val squashed get() = visible && w > 0 && h == 0
    }

    data class Rebuilds(val added: Int = 0, val removed: Int = 0, val reasons: List<String> = emptyList()) {
        /** 第一次放进来不算重建 */
        val count get() = maxOf(0, added - 1)
    }

    data class Probe(
        val container: Boolean,
        val loading: Boolean,
        val error: String,
        val frames: List<Frame>,
        /** 各家验证框发给页面的消息数：h=hCaptcha t=Turnstile g=reCAPTCHA a=GitHub */
        val messages: Map<String, Int>,
        val apiLoaded: Map<String, Boolean>,
        val modal: Boolean,
        /** 容器自己表明的是哪家：h / t / g，空 = 看不出来（比如还在「加载中」） */
        val kind: String = "",
        val scriptError: String? = null,
        /** hCaptcha 消息按类型（label）计数，不含内容 */
        val labels: Map<String, Int> = emptyMap(),
        val rebuilds: Rebuilds = Rebuilds(),
        val resizes: Int = 0,
        /** 页面里 100vh 量出来是多少 px；-1 = 没量到 */
        val vh: Int = -1,
        val innerHeight: Int = 0,
        val fixApplied: Boolean = false,
        val containerW: Int = 0,
        val containerH: Int = 0,
    ) {
        /**
         * 页面用的是哪家：先看验证框的域名，再看容器的类名，最后看 hCaptcha 脚本有没有加载。
         * 不按 window.turnstile 判断：linux.do 登录页上本来就有一个看不见的 Cloudflare Turnstile，和弹出的验证不是一回事。
         */
        val provider: String?
            get() {
                frames.firstNotNullOfOrNull { captchaName("https://${it.host}/") }?.let { return it }
                return when {
                    kind == "h" -> "hCaptcha"
                    kind == "t" -> "Cloudflare Turnstile"
                    kind == "g" -> "reCAPTCHA"
                    apiLoaded["h"] == true -> "hCaptcha"
                    else -> null
                }
            }

        private val key get() = when (provider ?: "hCaptcha") { "Cloudflare Turnstile" -> "t"; "reCAPTCHA" -> "g"; "GitHub 验证" -> "a"; else -> "h" }
        val providerMessages get() = messages[key] ?: 0

        /** 写进诊断日志的一行 */
        fun describe(): String {
            if (scriptError != null) return "检测脚本出错：$scriptError"
            val fr = if (frames.isEmpty()) "无" else frames.joinToString("，") { f ->
                val style = if (f.styleW.isNotEmpty() || f.styleH.isNotEmpty()) "（样式 ${f.styleW.ifEmpty { "-" }}×${f.styleH.ifEmpty { "-" }}" +
                    (if (f.maxH.isNotEmpty() && f.maxH != "none") "，max-height ${f.maxH}" else "") + "）" else ""
                "${f.host} 实际 ${f.w}x${f.h}$style${if (f.visible) "" else " 隐藏"}"
            }
            val api = provider ?: "hCaptcha"
            val sb = StringBuilder()
            sb.append("验证：${provider ?: "未知"}，$api 脚本${if (apiLoaded[key] == true) "已加载" else "未加载"}，")
            if (loading) sb.append("显示「加载中」，")
            sb.append("验证框 $fr，验证框消息 $providerMessages 条")
            if (labels.isNotEmpty()) sb.append("（").append(labelSummary(labels)).append("）")
            if (container) sb.append("，容器 ${containerW}x$containerH")
            if (vh >= 0) sb.append("，页面 100vh=${vh}px、窗口高 $innerHeight")
            if (vh == 0) sb.append("（vh 为 0）")
            if (rebuilds.count > 0) sb.append("，验证框重建 ${rebuilds.count} 次（${rebuilds.reasons.joinToString("、") { reasonText(it) }}）")
            if (resizes > 0) sb.append("，窗口尺寸变过 $resizes 次")
            if (fixApplied) sb.append("，已加撑开样式")
            if (error.isNotBlank()) sb.append("，网站提示「${error.trim()}」")
            return sb.toString()
        }
    }

    fun labelSummary(labels: Map<String, Int>, max: Int = 8): String =
        labels.entries.sortedByDescending { it.value }.take(max).joinToString(" ") { "${it.key}×${it.value}" } +
            (if (labels.size > max) " 等 ${labels.size} 种" else "")

    fun reasonText(code: String): String {
        val base = when (code.firstOrNull()) { 'm' -> "弹窗被关掉"; 'c' -> "验证容器被换掉"; 'f' -> "验证框被换掉"; else -> "原因不明" }
        return if (code.endsWith("r")) "$base，之前窗口尺寸刚变过" else base
    }

    fun parseProbe(raw: String?): Probe? {
        if (raw.isNullOrBlank() || raw == "null") return null
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        o.optString("x").takeIf { it.isNotEmpty() }?.let {
            return Probe(false, false, "", emptyList(), emptyMap(), emptyMap(), false, scriptError = it)
        }
        val frames = o.optJSONArray("f")?.let { a ->
            (0 until a.length()).map { i ->
                a.getJSONObject(i).let {
                    Frame(it.optString("h"), it.optInt("w"), it.optInt("ht"), it.optBoolean("v", true),
                        it.optString("sw"), it.optString("sh"), it.optString("mh"))
                }
            }
        } ?: emptyList()
        fun map(name: String): Map<String, Any> = o.optJSONObject(name)?.let { j -> j.keys().asSequence().associateWith { j.get(it) } } ?: emptyMap()
        val rb = o.optJSONObject("rb")?.let { j ->
            val y = j.optJSONArray("y")
            Rebuilds(j.optInt("a"), j.optInt("r"), y?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList())
        } ?: Rebuilds()
        return Probe(
            container = o.optBoolean("c"),
            loading = o.optBoolean("l"),
            error = o.optString("e"),
            frames = frames,
            messages = map("n").mapValues { (it.value as? Number)?.toInt() ?: 0 },
            apiLoaded = map("a").mapValues { it.value == true },
            modal = o.optBoolean("m"),
            kind = o.optString("k"),
            labels = map("lb").mapValues { (it.value as? Number)?.toInt() ?: 0 },
            rebuilds = rb,
            resizes = o.optInt("rs"),
            vh = o.optInt("vh", -1),
            innerHeight = o.optInt("ih"),
            fixApplied = o.optBoolean("fx"),
            containerW = o.optInt("cw"),
            containerH = o.optInt("ch"),
        )
    }

    enum class Verdict(val problem: Boolean) {
        NONE(false), LOADING(false), OK(false),
        /** 一直停在「加载中」：验证脚本没下载下来 */
        STUCK_LOADING(true),
        /** 脚本加载了，但容器里没有验证框 */
        NO_FRAME(true),
        /** 验证框在、有宽度，但高度是 0（2.1.9 手机上的 302x0） */
        ZERO_HEIGHT(true),
        /** 验证框在，但框里的内容一直没加载（没收到它的任何消息） */
        FRAME_SILENT(true),
        /** 网站自己报了验证错误 */
        ERROR(true),
    }

    const val LOADING_LIMIT_MS = 15_000L
    const val FRAME_LIMIT_MS = 8_000L
    const val SILENT_LIMIT_MS = 10_000L
    /** 高度为 0 时先等撑开样式生效，再报问题 */
    const val ZERO_LIMIT_MS = 4_000L

    /** sinceMs：验证容器出现了多久 */
    fun verdict(p: Probe?, sinceMs: Long): Verdict {
        if (p == null || p.scriptError != null || !p.container) return Verdict.NONE
        if (p.error.isNotBlank()) return Verdict.ERROR
        if (p.loading) return if (sinceMs >= LOADING_LIMIT_MS) Verdict.STUCK_LOADING else Verdict.LOADING
        if (p.frames.none { it.shown }) {
            if (p.frames.any { it.squashed }) return if (sinceMs >= ZERO_LIMIT_MS) Verdict.ZERO_HEIGHT else Verdict.LOADING
            return if (sinceMs >= FRAME_LIMIT_MS) Verdict.NO_FRAME else Verdict.LOADING
        }
        if (p.providerMessages == 0) return if (sinceMs >= SILENT_LIMIT_MS) Verdict.FRAME_SILENT else Verdict.LOADING
        return Verdict.OK
    }

    /** 该不该再跑一次撑开脚本：有被压扁的 hCaptcha 验证框 */
    fun needsFix(p: Probe?): Boolean = p != null && p.frames.any { it.squashed && under(it.host, "hcaptcha.com") }

    /** 看不出是哪家时按站点推：LINUX DO 登录弹的是 hCaptcha */
    fun providerFor(p: Probe?, site: String): String? = p?.provider ?: if (site == "LINUX DO") "hCaptcha" else null

    /** 给用户看的说明 */
    fun explain(v: Verdict, provider: String?, site: String, harmony: String? = null, chromeMajor: Int? = null): String =
        explainBase(v, provider, site) + envAdvice(v, harmony, chromeMajor)

    /**
     * 鸿蒙卓易通、内核太老时补一句：第三方的人机验证全靠内置浏览器，App 帮不上忙；
     * 账号密码登录的人机验证从 2.1.11 起由 App 自己算，受影响小，所以推荐它。
     */
    fun envAdvice(v: Verdict, harmony: String?, chromeMajor: Int?): String {
        if (v == Verdict.OK) return ""
        val old = chromeMajor != null && chromeMajor < 100
        return when {
            harmony != null && harmony.contains("鸿蒙") ->
                "你的手机像是鸿蒙上的卓易通，里面的内置浏览器" + (if (chromeMajor != null) "（内核 Chrome $chromeMajor）" else "") +
                    "和普通安卓不一样，第三方的人机验证可能一直显示不出来。建议改用账号密码登录，那边的验证由 App 自己算。"
            old -> "手机内置浏览器的内核是 Chrome $chromeMajor，比较老，第三方的人机验证可能显示不出来。建议改用账号密码登录，或者先在应用商店更新 Android System WebView。"
            else -> ""
        }
    }

    private fun explainBase(v: Verdict, provider: String?, site: String): String {
        val who = provider ?: "人机验证"
        val domain = when (provider) {
            "hCaptcha" -> "hcaptcha.com"; "Cloudflare Turnstile" -> "challenges.cloudflare.com"; "reCAPTCHA" -> "google.com"; else -> "验证服务"
        }
        return when (v) {
            Verdict.STUCK_LOADING -> "$site 的人机验证（$who）脚本一直没下载下来，多半是手机当前网络连不上 $domain。"
            Verdict.NO_FRAME -> "$site 的人机验证（$who）脚本已加载，但验证框没有出现。"
            Verdict.ZERO_HEIGHT -> "$site 的人机验证（$who）验证框已经加载了，但被页面压成了 0 高度。App 已经试着把它撑开，还是空白就点「重新加载」。"
            Verdict.FRAME_SILENT -> "$site 的人机验证（$who）验证框里的内容没加载出来，多半是手机当前网络连不上 $domain。"
            Verdict.ERROR -> "$site 的人机验证（$who）报错了。"
            else -> "看不到验证框时，先试试「切换显示方式」。"
        }
    }
}
