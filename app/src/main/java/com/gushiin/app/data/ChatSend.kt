package com.gushiin.app.data

import android.annotation.SuppressLint
import android.content.Context
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import kotlin.coroutines.resume

/**
 * 2.1.5：聊天室发消息 / 传图。
 *
 * 网站脚本（plugins.js 里的 online chat）发消息的真实做法，2026-11-09 在网站上实际发过一条核对过：
 * - fetch(data-send, {method:'POST', body: FormData, credentials:'same-origin', cache:'no-store'})，不是走 WebSocket
 * - FormData 字段：text、_csrf（页面上的 data-csrf）、client_id、image_id、mentions[]（可多个）、stock_token、quote_id、quote_ts
 * - client_id 是 16 个随机字节的小写十六进制，32 位，不带横杠（网站存下来的就是这个格式）
 * - 文字先 trim，最长 500 字；换行在表单里按浏览器规则变成 \r\n，网站原样存 \r\n；链接不需要特殊处理
 * - 传图：POST data-tools.upload，字段 _csrf、image；只收 jpeg/png/webp，最大 5MB；返回 {ok, image:{id,...}}
 * - 被跳转、401、403 都当"登录状态或权限已变化"；返回读不成 JSON 当"服务暂不可用"；ok=false 用网站给的 message
 *
 * 2.1.4 及以前 App 和网站的差别：client_id 用的是带横杠的 36 位 UUID；表单是 OkHttp 的 multipart
 * （每个字段多带 Content-Length 头）；会自动跟随跳转，被跳到别的页面时拿到的是一整页 HTML。
 * 这里改成和浏览器一样的格式，并且不跟随跳转；原生请求还是拿不到数据时，
 * 先查一遍历史确认这条没有发出去，再用看不见的 WebView 照网站脚本原样 fetch 一次。
 */
object ChatSend {
    const val MAX_TEXT = 500
    const val IMAGE_MAX = 5L * 1024 * 1024
    val IMAGE_TYPES = setOf("image/jpeg", "image/png", "image/webp")

    private val rnd = SecureRandom()

    /** 和网站一样：16 个随机字节转成 32 位小写十六进制 */
    fun clientId(): String {
        val b = ByteArray(16); rnd.nextBytes(b)
        return b.joinToString("") { String.format("%02x", it.toInt() and 0xff) }
    }

    /** 网站 send() 里的 input.value.trim()，再加上 textarea 的 maxlength=500 */
    fun cleanText(raw: String): String {
        val t = raw.trim()
        return if (t.codePointCount(0, t.length) > MAX_TEXT) t.substring(0, t.offsetByCodePoints(0, MAX_TEXT)) else t
    }

    /** 浏览器把 FormData 编成 multipart 时，字符串里的 \n 和单独的 \r 都会变成 \r\n */
    fun crlf(s: String): String = s.replace("\r\n", "\n").replace('\r', '\n').replace("\n", "\r\n")

    fun sendFields(csrf: String, text: String, clientId: String, imageId: String?, mentions: List<String> = emptyList(),
                   stockToken: String = "", quoteId: String = "", quoteTs: String = ""): List<Pair<String, String>> {
        val f = ArrayList<Pair<String, String>>()
        f += "text" to text; f += "_csrf" to csrf; f += "client_id" to clientId; f += "image_id" to (imageId ?: "")
        mentions.forEach { f += "mentions[]" to it }
        f += "stock_token" to stockToken; f += "quote_id" to quoteId; f += "quote_ts" to quoteTs
        return f
    }

    class FilePart(val field: String, val fileName: String, val mime: String, val bytes: ByteArray)

    /** 照浏览器的格式拼 multipart/form-data：每段只有 Content-Disposition，文件段再加 Content-Type */
    fun multipart(fields: List<Pair<String, String>>, file: FilePart? = null, boundary: String = webkitBoundary()): RequestBody {
        val out = ByteArrayOutputStream()
        fun w(s: String) = out.write(s.toByteArray(Charsets.UTF_8))
        fun esc(s: String) = s.replace("\r", "%0D").replace("\n", "%0A").replace("\"", "%22")
        for ((k, v) in fields) {
            w("--$boundary\r\nContent-Disposition: form-data; name=\"${esc(k)}\"\r\n\r\n"); w(crlf(v)); w("\r\n")
        }
        if (file != null) {
            w("--$boundary\r\nContent-Disposition: form-data; name=\"${esc(file.field)}\"; filename=\"${esc(file.fileName)}\"\r\n")
            w("Content-Type: ${file.mime}\r\n\r\n"); out.write(file.bytes); w("\r\n")
        }
        w("--$boundary--\r\n")
        return out.toByteArray().toRequestBody("multipart/form-data; boundary=$boundary".toMediaType())
    }

    private const val ALNUM = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
    fun webkitBoundary(): String = "----WebKitFormBoundary" + (1..16).map { ALNUM[rnd.nextInt(ALNUM.length)] }.joinToString("")

    /** 和浏览器 fetch 同源请求带的头一致 */
    fun request(url: String, body: RequestBody, referer: String = Api.BASE + Chat.PAGE, ajax: Boolean = false): Request = Request.Builder().url(url).post(body)
        .header("Accept", "*/*")
        .apply { if (ajax) header("X-Requested-With", "XMLHttpRequest") }
        .header("Origin", Api.BASE).header("Referer", referer)
        .header("Cache-Control", "no-cache").header("Pragma", "no-cache")
        .header("Sec-Fetch-Site", "same-origin").header("Sec-Fetch-Mode", "cors").header("Sec-Fetch-Dest", "empty")
        .build()

    // ------------------------------------------------------------------ 返回
    enum class Kind { LOGIN, REJECTED, NOT_DATA, REDIRECT, EMPTY, NETWORK }

    /**
     * 照 JavaScript 的真假判断读 ok 这类字段。网站脚本写的是 if (!data.ok)，
     * 服务器有的接口回 true，有的回 1（2.1.7 回帖就是栽在这：网站回 ok:1，App 只认 true，收下了的回帖被当成拒绝）。
     */
    fun jsTruthy(v: Any?): Boolean = when (v) {
        null, JSONObject.NULL -> false
        is Boolean -> v
        is Number -> v.toDouble().let { it != 0.0 && !it.isNaN() }
        is String -> v.isNotEmpty()
        else -> true
    }

    /** 网站认为成功没有：没有 ok 字段按网站脚本算失败 */
    fun okOf(j: JSONObject): Boolean = jsTruthy(j.opt("ok"))

    /** 原样记下 ok 的值，便于诊断（只记类型和值，不含别的字段） */
    fun okRaw(j: JSONObject): String = if (!j.has("ok")) "没有 ok 字段" else j.opt("ok").let { v ->
        when (v) { is String -> "ok=\"${v.take(20)}\"（字符串）"; is Number -> "ok=$v（数字）"; is Boolean -> "ok=$v"; JSONObject.NULL -> "ok=null"; else -> "ok 是 ${v?.javaClass?.simpleName}" } }

    class SendError(val kind: Kind, msg: String, val detail: String = "", val unexplained: Boolean = false) : ApiException(msg) {
        /** 原生请求这种失败，值得换 WebView 原样再发一次 */
        val retryInWeb get() = kind == Kind.NOT_DATA || kind == Kind.REDIRECT || kind == Kind.EMPTY
    }

    /** 一次请求的结果，原生和 WebView 两条路都整理成这个样子再判断 */
    data class Reply(val via: String, val url: String, val code: Int, val contentType: String?, val location: String?, val body: String)

    fun title(body: String): String =
        Regex("<title[^>]*>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE).find(body)?.groupValues?.get(1)
            ?.replace(Regex("\\s+"), " ")?.trim()?.take(80) ?: ""

    /** 给诊断日志用的返回开头：去掉标签和长串令牌（CSRF、ticket 这类），不留 Cookie 和 token */
    fun head(body: String, max: Int = 160): String {
        var t = body
        t = Regex("<(script|style)[\\s\\S]*?</\\1>", RegexOption.IGNORE_CASE).replace(t, " ")
        t = Regex("(?i)(csrf|token|ticket|session|cookie|key)([\"'=:\\s]+)[^\\s\"'&<>,}]+").replace(t) { it.groupValues[1] + it.groupValues[2] + "…" }
        t = Regex("<[^>]+>").replace(t, " ")
        t = Regex("[A-Za-z0-9_\\-]{24,}").replace(t, "…")
        t = Regex("\\s+").replace(t, " ").trim()
        return if (t.length > max) t.take(max) + "…" else t
    }

    private fun isLoginUrl(u: String?) = u != null && Regex("(^|//[^/]+)/login(\\b|/|\\?|$)").containsMatchIn(u)

    /** 整理成一句诊断日志：地址、状态码、类型、跳转、标题、返回开头 */
    fun describe(r: Reply): String = buildString {
        append("[").append(r.via).append("] POST ").append(r.url.substringBefore('?')).append(" → ").append(r.code)
        r.contentType?.takeIf { it.isNotBlank() }?.let { append(" · ").append(it.substringBefore(';')) }
        r.location?.takeIf { it.isNotBlank() }?.let { append(" · 跳转到 ").append(it.substringBefore('?')) }
        title(r.body).takeIf { it.isNotEmpty() }?.let { append(" · 标题「").append(it).append("」") }
        append(" · 返回开头：").append(head(r.body).ifEmpty { "（空）" })
    }

    /**
     * 按网站脚本 request() 的规则判断一次返回：成功返回 JSON，失败抛 [SendError]，原因分得比网站细一些。
     * what 是"发送"或"图片上传"。
     */
    fun classify(r: Reply, what: String = "发送"): JSONObject {
        val code = r.code
        val t = r.body.trimStart().removePrefix("\uFEFF")
        val pageTitle = title(r.body)
        if (code == 401 || code == 403 && !t.startsWith("{") && !looksLikeCdn(pageTitle, t))
            throw SendError(Kind.LOGIN, "登录已过期，请重新登录后再$what（网站返回 $code）")
        if (code in 300..399 || r.location != null) {
            if (isLoginUrl(r.location)) throw SendError(Kind.LOGIN, "登录已过期，网站把${what}请求跳到了登录页，请重新登录")
            throw SendError(Kind.REDIRECT, "${what}请求被网站跳转了（状态码 $code，跳到 ${r.location?.substringBefore('?') ?: "别的页面"}）")
        }
        if (isLoginUrl(r.url)) throw SendError(Kind.LOGIN, "登录已过期，网站把${what}请求跳到了登录页，请重新登录")
        if (t.startsWith("{")) {
            val j = runCatching { JSONObject(t) }.getOrNull()
                ?: throw SendError(Kind.NOT_DATA, "${what}失败：网站返回的数据不完整（状态码 $code）")
            if (j.has("ok") && !okOf(j)) {
                val said = j.optString("message").ifBlank { j.optString("error") }.ifBlank { j.optString("msg") }
                if (code == 401 || code == 403 || said.contains("登录")) throw SendError(Kind.LOGIN, "网站拒绝了$what：${said.ifBlank { "登录已过期（状态码 $code）" }}")
                if (said.isNotBlank()) throw SendError(Kind.REJECTED, "网站拒绝了$what：$said")
                throw SendError(Kind.REJECTED, "网站没有收下这次$what，也没说原因（状态码 $code，${okRaw(j)}，返回开头：${head(t).ifEmpty { "（空）" }}）", unexplained = true)
            }
            if (code >= 400) throw SendError(Kind.REJECTED, "网站拒绝了$what（状态码 $code）" + (j.optString("message").takeIf { it.isNotBlank() }?.let { "：$it" } ?: ""))
            return j
        }
        if (t.isEmpty()) throw SendError(Kind.EMPTY, "${what}失败：网站返回了空内容（状态码 $code）")
        val tt = pageTitle.ifEmpty { "无标题" }
        if (looksLikeCdn(pageTitle, t)) throw SendError(Kind.NOT_DATA, "${what}被网站的防护（Cloudflare）拦下了（状态码 $code，页面「$tt」）")
        if (looksLikeLoginPage(t)) throw SendError(Kind.LOGIN, "登录已过期，网站返回了登录页，请重新登录后再$what")
        throw SendError(Kind.NOT_DATA, "${what}失败：网站返回的不是数据（状态码 $code，页面「$tt」）")
    }

    private fun looksLikeCdn(title: String, body: String): Boolean {
        val s = title.lowercase()
        return s.contains("just a moment") || s.contains("attention required") || s.contains("cloudflare") ||
            body.contains("cf-browser-verification") || body.contains("challenge-platform") || body.contains("cf_chl_")
    }

    private fun looksLikeLoginPage(body: String): Boolean =
        Regex("<form[^>]*action=[\"'][^\"']*/login", RegexOption.IGNORE_CASE).containsMatchIn(body) &&
            Regex("type=[\"']password", RegexOption.IGNORE_CASE).containsMatchIn(body)

    /**
     * 解压后再读字：拦截器按响应头解开 br 和 gzip；万一网站没写 Content-Encoding 却压缩了，这里再试一次，
     * 免得把压缩字节当成"不是数据"。
     */
    fun decodeBody(bytes: ByteArray, charset: java.nio.charset.Charset = Charsets.UTF_8): String {
        if (bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte())
            runCatching { return GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() }.toString(charset) }
        val s = bytes.toString(charset)
        if (s.isNotEmpty() && Net.undecodable(null, s) != null)
            runCatching { return org.brotli.dec.BrotliInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() }.toString(charset) }
        return s
    }

    fun reply(r: Response, via: String = "原生"): Reply {
        val bytes = r.body?.bytes() ?: ByteArray(0)
        val cs = r.body?.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
        return Reply(via, r.request.url.toString(), r.code, r.header("Content-Type"), r.header("Location"), decodeBody(bytes, cs))
    }

    fun networkError(e: IOException, what: String): SendError = when (e) {
        is SendError -> e
        is InterruptedIOException -> SendError(Kind.NETWORK, "${what}超时了，请检查网络后重试")
        is java.net.UnknownHostException -> SendError(Kind.NETWORK, "网络出错：连不上网站（${e.message ?: "域名解析失败"}）")
        else -> SendError(Kind.NETWORK, "网络出错：${e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName}")
    }

    /** 不跟随跳转：被跳到登录页或别的页面时要知道，不能把那一页 HTML 当成返回 */
    val noRedirect: OkHttpClient by lazy { Api.client.newBuilder().followRedirects(false).followSslRedirects(false).build() }

    /** 原生发一次，返回整理好的结果；网络错误转成 [SendError] */
    fun post(client: OkHttpClient, url: String, fields: List<Pair<String, String>>, file: FilePart?, what: String,
             referer: String = Api.BASE + Chat.PAGE, ajax: Boolean = false): Reply = try {
        client.newCall(request(url, multipart(fields, file), referer, ajax)).execute().use { reply(it) }
    } catch (e: IOException) { throw networkError(e, what) }

    // ------------------------------------------------------------------ WebView 兜底
    private const val HOST = "https://www.gushi.in/__app_chat__"

    fun fetchJs(url: String, fields: List<Pair<String, String>>, file: FilePart?, ajax: Boolean = false): String {
        val hdr = if (ajax) ",headers:{'X-Requested-With':'XMLHttpRequest'}" else ""
        val f = JSONArray(); fields.forEach { (k, v) -> f.put(JSONArray().put(k).put(v)) }
        val fileJs = if (file == null) "null" else JSONObject().put("field", file.field).put("name", file.fileName).put("mime", file.mime)
            .put("b64", okio.ByteString.of(*file.bytes).base64()).toString()
        return """(async function(){try{const fd=new FormData();for(const p of $f)fd.append(p[0],p[1]);
const file=$fileJs;if(file){const bin=atob(file.b64);const u=new Uint8Array(bin.length);for(let i=0;i<bin.length;i++)u[i]=bin.charCodeAt(i);fd.append(file.field,new Blob([u],{type:file.mime}),file.name);}
const ctl=new AbortController();const tm=setTimeout(()=>ctl.abort(),20000);
const r=await fetch(${JSONObject.quote(url)},{method:'POST',body:fd,credentials:'same-origin',cache:'no-store',signal:ctl.signal$hdr});clearTimeout(tm);
const t=await r.text();ChatBridge.done(JSON.stringify({status:r.status,redirected:r.redirected,url:r.url,ct:r.headers.get('content-type')||'',body:t}));
}catch(e){ChatBridge.fail(String(e&&e.name==='AbortError'?'请求超时':(e&&e.message||e)));}})();"""
    }

    /** WebView 里 fetch 的结果整理成 [Reply]：redirected=true 时没有 Location，用最终地址代替 */
    fun webReply(json: String): Reply {
        val j = JSONObject(json)
        val redirected = j.optBoolean("redirected")
        val finalUrl = j.optString("url")
        return Reply("WebView", finalUrl, j.optInt("status"), j.optString("ct"), if (redirected) finalUrl else null, j.optString("body"))
    }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    suspend fun webPost(ctx: Context, url: String, fields: List<Pair<String, String>>, file: FilePart?, what: String, ajax: Boolean = false): Reply =
        withContext(Dispatchers.Main) {
            withTimeout(30_000) {
                suspendCancellableCoroutine { cont ->
                    val web = WebView(WebSetup.hiddenContext(ctx))
                    WebSetup.apply(web)
                    var host: ViewGroup? = null
                    fun cleanup() = web.post { runCatching { host?.removeView(web) }; runCatching { web.stopLoading(); web.destroy() } }
                    web.addJavascriptInterface(object {
                        @JavascriptInterface fun done(s: String) { if (cont.isActive) cont.resume(runCatching { webReply(s) }.getOrElse { Reply("WebView", url, 0, null, null, "") }); cleanup() }
                        @JavascriptInterface fun fail(m: String) { if (cont.isActive) cont.resumeWith(Result.failure(SendError(Kind.NETWORK, "网络出错：$m"))); cleanup() }
                    }, "ChatBridge")
                    var started = false
                    web.webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, u: String) {
                            if (started) return
                            started = true
                            view.evaluateJavascript(fetchJs(url, fields, file, ajax), null)
                        }
                    }
                    host = WebSetup.attachHidden(web)
                    cont.invokeOnCancellation { cleanup() }
                    web.loadDataWithBaseURL(HOST, "<!doctype html><html><head><meta charset=utf-8></head><body></body></html>", "text/html", "utf-8", null)
                }
            }
        }
}
