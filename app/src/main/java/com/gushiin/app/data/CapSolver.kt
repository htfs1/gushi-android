package com.gushiin.app.data

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/** 网站表单里人机验证的参数：从 <template data-user-review-form-captcha> 里解析出来 */
data class CapSpec(val tokenField: String, val endpoint: String, val scriptSrc: String, val wasmUrl: String?)

/**
 * 网站登录、签到都要先过 Cap 人机验证，换一个一次性 token。
 *
 * 首选原生方式：App 自己要题、用多线程算工作量证明（协议见 [CapProtocol]），只把网站下发的那段检测脚本
 * 放进一个看不见的 WebView 里跑。这样不管内置浏览器有没有 WebAssembly、Worker、算得快不快，都不影响。
 *
 * 原生失败时再用旧办法：在网站同源下加载一张只有验证组件的最小页面，让网站自己的 cap.js 算。
 */
object CapSolver {
    private const val HOST_URL = "${Parser.BASE}/__app_cap__"
    private const val INSTR_URL = "${Parser.BASE}/__app_cap_instr__"
    const val WEB_TIMEOUT_MS = 45_000L
    const val INSTR_TIMEOUT_MS = 20_000L

    /** 网页方式的页面模板。结果用 console 传回，不往 window 上挂原生对象（检测脚本会查 window 上的属性名） */
    const val PAGE = """<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<style>html,body{background:transparent;margin:0}cap-widget{opacity:0}</style>
<script>{{PROBE}}</script>
<script>window.CAP_CUSTOM_WASM_URL={{WASM}};</script>
<script type="module" src={{SRC}}></script></head><body>
<cap-widget id="w" data-cap-api-endpoint={{EP}}></cap-widget>
<script>
(function(){
  var sent=false, tries=0, MAX=3;
  function ok(t){ if(sent||!t) return; sent=true; console.log('CAPTOKEN:'+String(t)); }
  function bad(m){ if(sent) return; sent=true; console.log('CAPERR:'+String(m||'error')); }
  setTimeout(function(){ if(!customElements.get('cap-widget')) bad('cap.js 没加载出来（可能不支持 ES 模块或网络问题）'); }, 20000);
  if(!window.customElements){ bad('不支持 customElements'); return; }
  customElements.whenDefined('cap-widget').then(function(){
    var w=document.getElementById('w');
    if(typeof w.solve!=='function'){ bad('no solve()'); return; }
    var last='';
    function run(){
      if(sent) return;
      if(tries++>=MAX){ bad(last||'verify error'); return; }
      try{ if(tries>1&&w.reset) w.reset(); }catch(e){}
      try{
        var p=w.solve();
        if(p&&typeof p.then==='function') p.then(function(r){ if(r&&r.token) ok(r.token); else setTimeout(run,600); }, function(e){ last=e&&e.message; setTimeout(run,600); });
      }catch(e){ last=e&&e.message; setTimeout(run,600); }
    }
    w.addEventListener('solve',function(e){ ok(e.detail&&e.detail.token); });
    w.addEventListener('progress',function(e){ var p=e.detail&&e.detail.progress; if(typeof p==='number') console.log('CAPPROG:'+Math.round(p)); });
    w.addEventListener('error',function(e){ last=(e.detail&&(e.detail.message||e.detail.error))||'verify error'; });
    run();
  });
})();
</script></body></html>"""

    fun page(spec: CapSpec): String = PAGE
        .replace("{{PROBE}}", WebEnv.PROBE_JS)
        .replace("{{WASM}}", if (spec.wasmUrl != null) JSONObject.quote(spec.wasmUrl) else "undefined")
        .replace("{{SRC}}", attr(spec.scriptSrc))
        .replace("{{EP}}", attr(spec.endpoint))

    /** 原生方式跑检测脚本的页面：脚本发 postMessage({type:'cap:instr'})，这里接住后用 console 传回 */
    fun instrPage(script: String): String =
        "<!doctype html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
            "<style>html,body{background:transparent;margin:0}</style></head><body>" +
            "<script>" + WebEnv.PROBE_JS + "</script>" +
            "<script>addEventListener('message',function(e){var d=e.data;if(d&&d.type==='cap:instr'){try{console.log('CAPINSTR:'+JSON.stringify(d));}catch(x){console.log('CAPINSTR:{\"type\":\"cap:instr\"}');}}});</script>" +
            "<script>" + script.replace(Regex("</(script)", RegexOption.IGNORE_CASE), "<\\\\/$1") + "\n</script></body></html>"

    private fun attr(s: String) = "\"" + s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;") + "\""

    /** 应用当前的 Activity，用来把隐藏 WebView 挂到窗口上（不挂窗口部分机型会把脚本节流） */
    @Volatile var activity: java.lang.ref.WeakReference<Activity>? = null

    private val main by lazy { Handler(Looper.getMainLooper()) }

    /**
     * 拿一个 cap token。先原生，再网页；两种都失败抛 [ApiException]，带上各自的原因。
     * 不会抛 TimeoutCancellationException：超时也当成普通失败说清楚。
     */
    suspend fun solve(context: Context, spec: CapSpec, onStatus: (String) -> Unit = {}): String {
        WebEnv.logOnce(context)
        val status: (String) -> Unit = { s -> main.post { runCatching { onStatus(s) } } }
        val nativeErr = try {
            return solveNative(context, spec, status)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            e.message ?: e.javaClass.simpleName
        }
        Diag.log("原生求解没成功：$nativeErr → 改用内置网页方式")
        status("正在用内置网页完成人机验证…")
        val webErr = try {
            return solveWeb(context, spec, status)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            e.message ?: e.javaClass.simpleName
        }
        Diag.log("网页方式也没成功：$webErr")
        throw ApiException("人机验证没通过。App 自己算：$nativeErr；内置网页：$webErr")
    }

    // ------------------------------------------------------------------ 原生方式

    private fun endpointUrl(spec: CapSpec, path: String) = spec.endpoint.trimEnd('/') + "/" + path

    private fun capPost(url: String, json: String?): String {
        val body = (json ?: "").toRequestBody(if (json != null) "application/json".toMediaType() else null)
        val req = Request.Builder().url(url).post(body)
            .header("Origin", Parser.BASE).header("Referer", "${Parser.BASE}/login").header("Accept", "application/json, */*")
            .build()
        Api.client.newCall(req).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (r.code == 429) throw ApiException("请求太频繁（429），稍等一会儿再试")
            if (!r.isSuccessful && !text.trimStart().startsWith("{")) throw ApiException("${url.substringAfterLast('/')} 接口返回状态码 ${r.code}")
            return text
        }
    }

    private suspend fun solveNative(context: Context, spec: CapSpec, status: (String) -> Unit): String = coroutineScope {
        val t0 = SystemClock.elapsedRealtime()
        Diag.log("原生求解：要题 ${endpointUrl(spec, "challenge")}")
        val chText = withContext(Dispatchers.IO) { capPost(endpointUrl(spec, "challenge"), null) }
        val ch = try { CapProtocol.parseChallenge(chText) } catch (e: Exception) {
            throw ApiException("题目格式不认识（${e.message}）：" + chText.take(60).replace('\n', ' '))
        }
        Diag.log("原生求解：题目 ${ch.c} 道，salt ${ch.s} 位，难度 ${ch.d} 位十六进制，检测脚本${if (ch.instrumentation != null) "有" else "无"}")

        // 检测脚本和工作量证明同时跑，和 cap.js 一样
        val instrJob = ch.instrumentation?.let { b64 ->
            val script = try { CapProtocol.inflateInstr(b64) } catch (e: Exception) { throw ApiException("检测脚本解压失败（${e.message}）") }
            async(Dispatchers.Main) { runInstr(context, script) }
        }

        val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)
        status("正在完成人机验证（0/${ch.c}）…")
        val puzzles = CapProtocol.puzzles(ch.token, ch.c, ch.s, ch.d)
        val cancel = AtomicBoolean(false)
        var lastShown = 0L
        val tPow = SystemClock.elapsedRealtime()
        val solutions = try {
            runInterruptible(Dispatchers.Default) {
                CapProtocol.solveAll(puzzles, threads, cancel) { done ->
                    val now = SystemClock.elapsedRealtime()
                    if (done == puzzles.size || now - lastShown > 250) { lastShown = now; status("正在完成人机验证（$done/${ch.c}）…") }
                }
            }
        } finally { cancel.set(true) }
        val powMs = SystemClock.elapsedRealtime() - tPow
        Diag.log("原生求解：${ch.c} 道题算完，用时 ${"%.1f".format(powMs / 1000.0)} 秒，$threads 线程，尝试次数合计 ${solutions.sum() + solutions.size}")

        val instr = instrJob?.let {
            if (!it.isCompleted) status("正在完成人机验证（等检测脚本）…")
            it.await()
        }
        when (instr) {
            is CapProtocol.Instr.Ok -> {}
            is CapProtocol.Instr.Blocked -> Diag.log("检测脚本：判定为自动化浏览器（${instr.reason}），仍按 cap.js 的做法交给网站")
            CapProtocol.Instr.Timeout -> Diag.log("检测脚本：${INSTR_TIMEOUT_MS / 1000} 秒内没出结果，按 cap.js 的做法标记超时")
            null -> {}
        }

        status("正在完成人机验证（提交答案）…")
        val rText = withContext(Dispatchers.IO) { capPost(endpointUrl(spec, "redeem"), CapProtocol.redeemBody(ch.token, solutions.toList(), instr)) }
        val r = CapProtocol.parseRedeem(rText)
        val total = SystemClock.elapsedRealtime() - t0
        if (!r.success) {
            Diag.log("redeem 失败：${CapProtocol.describeReason(r)}（合计 ${"%.1f".format(total / 1000.0)} 秒）")
            throw ApiException("网站没认答案：" + CapProtocol.describeReason(r))
        }
        val left = r.expires?.let { (it - System.currentTimeMillis()) / 1000 }
        Diag.log("redeem 成功：token 长度 ${r.token!!.length}" + (left?.let { "，约 $it 秒后过期" } ?: "") + "；原生方式合计 ${"%.1f".format(total / 1000.0)} 秒")
        r.token
    }

    /** 把隐藏 WebView 放到当前窗口内容的最底层：全屏尺寸、透明、不接焦点，被界面盖住，脚本照常跑 */
    private fun attachBehind(web: WebView): ViewGroup? {
        val act = activity?.get()?.takeIf { !it.isFinishing && !it.isDestroyed } ?: return null
        val root = act.findViewById<ViewGroup>(android.R.id.content) ?: return null
        web.setBackgroundColor(Color.TRANSPARENT)
        web.isFocusable = false
        web.isFocusableInTouchMode = false
        web.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        root.addView(web, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        return root
    }

    private class Hidden(context: Context) {
        val web = WebView(WebSetup.hiddenContext(context))
        var host: ViewGroup? = null
        fun destroy() {
            web.post {
                runCatching { host?.removeView(web) }
                runCatching { web.stopLoading(); web.destroy() }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun runInstr(context: Context, script: String): CapProtocol.Instr {
        val t0 = SystemClock.elapsedRealtime()
        val h = Hidden(context)
        val res = try {
            withTimeoutOrNull(INSTR_TIMEOUT_MS) {
                suspendCancellableCoroutine<CapProtocol.Instr> { cont ->
                    WebSetup.apply(h.web)
                    h.web.webViewClient = WebViewClient()
                    h.web.webChromeClient = object : WebChromeClient() {
                        override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                            val t = m.message() ?: return true
                            when {
                                t.startsWith("CAPPROBE:") -> WebEnv.logFeatures(t.removePrefix("CAPPROBE:"))
                                t.startsWith("CAPINSTR:") -> if (cont.isActive) cont.resume(CapProtocol.parseInstrMessage(t.removePrefix("CAPINSTR:")))
                                m.messageLevel() == ConsoleMessage.MessageLevel.ERROR -> Diag.log("检测脚本报错：${t.take(160)}（第 ${m.lineNumber()} 行）")
                            }
                            return true
                        }
                    }
                    h.host = attachBehind(h.web)
                    h.web.loadDataWithBaseURL(INSTR_URL, instrPage(script), "text/html", "utf-8", null)
                }
            } ?: CapProtocol.Instr.Timeout
        } finally { h.destroy() }
        val ms = SystemClock.elapsedRealtime() - t0
        Diag.log("检测脚本：" + when (res) {
            is CapProtocol.Instr.Ok -> "完成"
            is CapProtocol.Instr.Blocked -> "被判定为自动化浏览器"
            CapProtocol.Instr.Timeout -> "超时"
        } + "，用时 ${"%.1f".format(ms / 1000.0)} 秒" + if (h.host == null) "（没挂到窗口上）" else "")
        return res
    }

    // ------------------------------------------------------------------ 网页方式（兜底）

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun solveWeb(context: Context, spec: CapSpec, status: (String) -> Unit): String = withContext(Dispatchers.Main) {
        val t0 = SystemClock.elapsedRealtime()
        val h = Hidden(context)
        var lastProgress = -1
        var errors = 0
        val res: Result<String>? = try {
            withTimeoutOrNull(WEB_TIMEOUT_MS) {
                suspendCancellableCoroutine<Result<String>> { cont ->
                    WebSetup.apply(h.web)
                    h.web.webViewClient = WebViewClient()
                    h.web.webChromeClient = object : WebChromeClient() {
                        override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                            val t = m.message() ?: return true
                            when {
                                t.startsWith("CAPPROBE:") -> WebEnv.logFeatures(t.removePrefix("CAPPROBE:"))
                                t.startsWith("CAPTOKEN:") -> if (cont.isActive) cont.resume(Result.success(t.removePrefix("CAPTOKEN:")))
                                t.startsWith("CAPERR:") -> if (cont.isActive) cont.resume(Result.failure(ApiException(t.removePrefix("CAPERR:"))))
                                t.startsWith("CAPPROG:") -> t.removePrefix("CAPPROG:").toIntOrNull()?.let { p ->
                                    if (p != lastProgress) { lastProgress = p; status("正在用内置网页完成人机验证（$p%）…") }
                                }
                                m.messageLevel() == ConsoleMessage.MessageLevel.ERROR && errors++ < 5 ->
                                    Diag.log("网页方式报错：${t.take(160)}（${m.sourceId()?.substringBefore('?')?.substringAfterLast('/') ?: ""}:${m.lineNumber()}）")
                            }
                            return true
                        }
                    }
                    h.host = attachBehind(h.web)
                    h.web.loadDataWithBaseURL(HOST_URL, page(spec), "text/html", "utf-8", null)
                }
            }
        } finally { h.destroy() }
        val ms = SystemClock.elapsedRealtime() - t0
        when {
            res == null -> {
                val where = if (lastProgress >= 0) "进度停在 $lastProgress%" else "一直没有进度（cap.js 可能没跑起来）"
                Diag.log("网页方式：${WEB_TIMEOUT_MS / 1000} 秒超时，$where")
                throw ApiException("${WEB_TIMEOUT_MS / 1000} 秒没算完，$where")
            }
            res.isSuccess -> {
                val token = res.getOrThrow()
                Diag.log("网页方式通过：token 长度 ${token.length}，用时 ${"%.1f".format(ms / 1000.0)} 秒")
                token
            }
            else -> throw res.exceptionOrNull()!!
        }
    }
}
