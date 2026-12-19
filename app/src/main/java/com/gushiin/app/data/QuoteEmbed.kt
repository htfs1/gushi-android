package com.gushiin.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONObject

/**
 * 2.2：网站「发帖插入股票」（quote_embed 插件，见 topic/2064）。
 * 网页发帖页点「插入股票行情」，按代码 / 名称 / 简拼搜 /quote_embed_search?q=…，
 * 选一只、选分时或日线，往正文里插一行 `[行情 代码 分时]` / `[行情 代码 日线]`。
 * 网站渲染时把这一行变成 span.qe-card[data-qe-card][data-code][data-period]。
 */
object QuoteEmbed {
    data class Hit(val code: String, val name: String, val market: String, val kind: String) {
        /** 照网页 displayCode()：个股只写 6 位代码，指数、基金带市场前缀 */
        val display: String get() = when {
            kind == "stock" && !(market == "sh" && code.startsWith("000")) -> code
            market == "sh" && (code.startsWith("000") || code.startsWith("399")) -> "sh$code"
            market == "sz" && code.startsWith("399") -> "sz$code"
            kind == "index" || kind == "fund" -> market + code
            else -> code
        }
    }

    class SearchResult(val ok: Boolean, val items: List<Hit>, val message: String?)

    const val SEARCH_PATH = "/quote_embed_search"

    /** 正文里的标记：[行情 301226 分时]、[行情 sh000001 日线] */
    val markerRe = Regex("^\\[行情\\s+([A-Za-z]{0,2}\\d{5,6})\\s+(分时|日线)\\]$")

    fun marker(hit: Hit, day: Boolean): String = marker(hit.display, day)
    fun marker(code: String, day: Boolean): String = "[行情 $code ${if (day) "日线" else "分时"}]"

    /** 照网页 insertText()：前后不是换行就补一个，光标停在插入内容后面 */
    fun insert(text: String, selStart: Int, selEnd: Int, marker: String): Pair<String, Int> {
        val s = selStart.coerceIn(0, text.length); val e = selEnd.coerceIn(s, text.length)
        val before = text.substring(0, s); val after = text.substring(e)
        val prefix = if (before.isEmpty() || before.endsWith("\n")) "" else "\n"
        val suffix = if (after.isEmpty() || after.startsWith("\n")) "" else "\n"
        val ins = prefix + marker + suffix
        return (before + ins + after) to (s + ins.length)
    }

    fun parseSearch(body: String): SearchResult = runCatching {
        val o = JSONObject(body)
        val arr = o.optJSONArray("items")
        val items = ArrayList<Hit>()
        if (arr != null) for (i in 0 until arr.length()) {
            val it = arr.optJSONObject(i) ?: continue
            val code = it.optString("code").trim()
            if (code.isEmpty()) continue
            items += Hit(code, it.optString("name").trim().ifEmpty { code }, it.optString("market").trim().lowercase(), it.optString("kind").trim())
        }
        SearchResult(o.optBoolean("ok"), items, o.optString("message").ifBlank { null })
    }.getOrElse { SearchResult(false, emptyList(), "搜索暂时不可用") }

    /** 只读的 GET，和网页一样带 X-Requested-With */
    @Volatile internal var fetcher: (String) -> String = { url ->
        val req = Request.Builder().url(url).header("Accept", "application/json").header("X-Requested-With", "XMLHttpRequest").build()
        Api.client.newCall(req).execute().use { r -> r.body?.string() ?: "" }
    }

    suspend fun search(q: String): SearchResult = withContext(Dispatchers.IO) {
        val kw = q.trim()
        if (kw.isEmpty()) return@withContext SearchResult(true, emptyList(), null)
        val url = (Api.BASE + SEARCH_PATH).toHttpUrl().newBuilder().addQueryParameter("q", kw).build().toString()
        runCatching { parseSearch(fetcher(url)) }.getOrElse { SearchResult(false, emptyList(), "搜索失败：${it.message ?: "网络错误"}") }
    }

    /** 本地预览用：照网站输出的 span.qe-card，Parser 认得 */
    fun cardHtml(code: String, day: Boolean): String =
        "<span class=\"qe-card\" data-qe-card data-code=\"$code\" data-period=\"${if (day) "day" else "minute"}\">" +
            "<a href=\"https://i.gushi.in/chart.html?code=$code\">查看完整行情</a></span>"
}
