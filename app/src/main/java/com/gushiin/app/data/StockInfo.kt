package com.gushiin.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * 个股页下面的「题材 / 基本信息 / 新闻 / 董秘问答」四个栏目。
 * 照网页 chart-info-direct.js：只向东方财富的公开接口发股票代码，不带本站任何登录信息。
 */
object StockInfo {
    enum class Section(val label: String) { THEMES("题材"), BASIC("基本信息"), NEWS("新闻"), QA("董秘问答") }

    data class Theme(val name: String, val reason: String, val boardCode: String)
    data class News(val title: String, val date: String, val link: String)
    data class Qa(val question: String, val answer: String, val time: String)
    data class Field(val name: String, val value: String)

    sealed class Result {
        data class Themes(val list: List<Theme>) : Result()
        data class Basic(val fields: List<Field>) : Result()
        data class NewsList(val list: List<News>) : Result()
        data class QaList(val list: List<Qa>) : Result()
    }

    private const val ENDPOINT = "https://datacenter-web.eastmoney.com/api/data/v1/get"
    private const val NEWS_ENDPOINT = "https://np-listapi.eastmoney.com/comm/web/getListInfo"
    private const val QA_ENDPOINT = "https://search-api-web.eastmoney.com/search/jsonp"

    private fun checkCode(code: String) { require(Regex("^\\d{6}$").matches(code)) { "股票代码无效" } }
    private fun s(o: JSONObject, k: String) = if (o.isNull(k)) "" else o.optString(k, "").trim()
    private fun rows(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    private val tag = Regex("<[^>]+>")

    // ------------------------------------------------------------------ 解析（单元测试用真实返回）
    fun parseThemes(p: JSONObject, code: String): List<Theme> {
        val data = p.optJSONObject("result")?.optJSONArray("data")
        if (!p.optBoolean("success", false) || data == null) throw IllegalStateException("题材暂不可用")
        val list = rows(data)
        if (list.any { s(it, "SECURITY_CODE") != code }) throw IllegalStateException("题材股票不匹配")
        return list.filter { s(it, "BOARD_NAME").isNotEmpty() }
            .map { Theme(s(it, "BOARD_NAME"), s(it, "SELECTED_BOARD_REASON"), s(it, "NEW_BOARD_CODE").takeIf { c -> Regex("^BK\\d+$").matches(c) } ?: "") }
            .distinctBy { it.name }
    }

    fun parseBasic(p: JSONObject, code: String): List<Field> {
        val list = rows(p.optJSONObject("result")?.optJSONArray("data"))
        if (!p.optBoolean("success", false) || list.isEmpty()) throw IllegalStateException("基本资料暂不可用")
        val r = list[0]
        if (s(r, "SECURITY_CODE") != code || s(r, "ORG_NAME").isEmpty()) throw IllegalStateException("基本资料股票不匹配")
        return listOf(
            "公司名称" to "ORG_NAME", "股票名称" to "SECURITY_NAME_ABBR", "所属行业" to "EM2016", "主营业务" to "MAIN_BUSINESS",
            "上市日期" to "LISTING_DATE", "董事长" to "CHAIRMAN", "法定代表人" to "LEGAL_PERSON", "董秘" to "SECRETARY",
            "实际控制人" to "ACTUAL_HOLDER", "注册资本(万元)" to "REG_CAPITAL", "员工人数" to "EMP_NUM", "办公地址" to "ADDRESS",
            "注册地址" to "REG_ADDRESS", "联系电话" to "ORG_TEL", "经营范围" to "BUSINESS_SCOPE", "公司简介" to "ORG_PROFILE",
        ).mapNotNull { (n, k) ->
            var v = s(r, k)
            if (k == "LISTING_DATE") v = v.take(10)
            if (v.isEmpty() || v == "null") null else Field(n, v)
        }
    }

    /** 只放行 eastmoney.com 的 http(s) 链接，统一改成 https */
    fun publicNewsLink(v: String): String = runCatching {
        val u = java.net.URI(v)
        val host = u.host ?: return ""
        if (u.scheme !in setOf("http", "https") || u.userInfo != null) return ""
        if (!(host == "eastmoney.com" || host.endsWith(".eastmoney.com"))) return ""
        if (u.port != -1 && u.port != 80 && u.port != 443) return ""
        java.net.URI("https", null, host, -1, u.rawPath, u.rawQuery, null).toString()
    }.getOrDefault("")

    fun parseNews(p: JSONObject): List<News> {
        if (p.optInt("code", -1) != 1) throw IllegalStateException("新闻暂不可用")
        val list = p.optJSONObject("data")?.optJSONArray("list") ?: throw IllegalStateException("新闻暂不可用")
        return rows(list).map { News(s(it, "Art_Title"), s(it, "Art_ShowTime"), publicNewsLink(s(it, "Art_Url").ifEmpty { s(it, "Art_OriginUrl") })) }
            .filter { it.title.isNotEmpty() }
    }

    fun parseJsonp(text: String): JSONObject {
        val t = text.trim()
        val m = Regex("^[\\w$]+\\((.*)\\)\\s*;?$", RegexOption.DOT_MATCHES_ALL).find(t)
        return JSONObject(m?.groupValues?.get(1) ?: t)
    }

    fun parseQa(p: JSONObject, code: String): List<Qa> {
        val list = p.optJSONObject("result")?.optJSONArray("wenDongMiWeb") ?: throw IllegalStateException("问答暂不可用")
        val r = rows(list)
        if (p.optInt("code", -1) != 0 || r.any { s(it, "gubaId") != code }) throw IllegalStateException("问答股票不匹配")
        return r.filter { s(it, "title").isNotEmpty() && s(it, "content").isNotEmpty() && s(it, "responseTime").isNotEmpty() }
            .map { Qa(s(it, "title").replace(tag, ""), s(it, "content").replace(tag, ""), s(it, "responseTime")) }
    }

    // ------------------------------------------------------------------ 取数（不带 Cookie，结果短时缓存，时长照网页）
    private val ttl = mapOf(Section.BASIC to 30 * 60_000L, Section.THEMES to 5 * 60_000L, Section.NEWS to 60_000L, Section.QA to 5 * 60_000L)
    private val cache = LinkedHashMap<String, Pair<Long, Result>>()
    private val plain by lazy { Api.client.newBuilder().cookieJar(okhttp3.CookieJar.NO_COOKIES).build() }

    private fun fetch(url: String): String {
        val req = Request.Builder().url(url).header("Accept", "application/json,*/*").build()
        plain.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IllegalStateException("HTTP ${r.code}")
            return r.body?.string() ?: ""
        }
    }

    private fun datacenter(report: String, code: String, size: Int) = ENDPOINT.toHttpUrl().newBuilder()
        .addQueryParameter("reportName", report).addQueryParameter("columns", "ALL").addQueryParameter("pageNumber", "1")
        .addQueryParameter("pageSize", size.toString()).addQueryParameter("source", "WEB").addQueryParameter("client", "WEB")
        .addQueryParameter("filter", "(SECURITY_CODE=\"$code\")").build().toString()

    fun qaUrl(code: String): String {
        val param = JSONObject().put("uid", "").put("keyword", code).put("type", JSONArray().put("wenDongMiWeb")).put("client", "web")
            .put("clientVersion", "9.8").put("clientType", "web").put("param", JSONObject().put("wenDongMiWeb", JSONObject()
                .put("webSearchScope", 4).put("pageindex", 1).put("pagesize", 15).put("startTime", "").put("endTime", "")
                .put("sortOrder", 2).put("preTag", "").put("postTag", "").put("gubaId", code)))
        return QA_ENDPOINT.toHttpUrl().newBuilder().addQueryParameter("cb", "chartInfoQa").addQueryParameter("param", param.toString()).build().toString()
    }

    suspend fun load(code: String, section: Section): Result = withContext(Dispatchers.IO) {
        checkCode(code)
        val key = "$code:$section"
        synchronized(cache) { cache[key]?.let { (t, v) -> if (System.currentTimeMillis() - t < ttl.getValue(section)) return@withContext v } }
        val v: Result = when (section) {
            Section.THEMES -> Result.Themes(parseThemes(JSONObject(fetch(datacenter("RPT_F10_CORETHEME_BOARDTYPE", code, 50))), code))
            Section.BASIC -> Result.Basic(parseBasic(JSONObject(fetch(datacenter("RPT_F10_BASIC_ORGINFO", code, 1))), code))
            Section.NEWS -> Result.NewsList(parseNews(JSONObject(fetch(NEWS_ENDPOINT.toHttpUrl().newBuilder()
                .addQueryParameter("cfh", "1").addQueryParameter("client", "web")
                .addQueryParameter("mTypeAndCode", (if (code.startsWith("6")) "1." else "0.") + code)
                .addQueryParameter("type", "1").addQueryParameter("pageSize", "10").build().toString()))))
            Section.QA -> Result.QaList(parseQa(parseJsonp(fetch(qaUrl(code))), code))
        }
        synchronized(cache) {
            cache.remove(key); cache[key] = System.currentTimeMillis() to v
            while (cache.size > 40) cache.remove(cache.keys.first())
        }
        v
    }
}
