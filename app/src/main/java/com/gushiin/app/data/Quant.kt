package com.gushiin.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/*
 * 量化选股：网站菜单里的「量化选股」就是 https://i.gushi.in/（量化研究平台），
 * 前端通过 /api.php?action=xxx 取 JSON，返回 {code, msg, result}。
 * 账号和论坛分开：游客能看到策略和股池规模，但股票代码、名称被打码成 ******。
 */

data class QuantFactor(val id: String, val name: String, val icon: String, val count: Int? = null)

data class QuantStock(
    val code: String,
    val name: String,
    val changeRate: Double?,
    val openRise: Double?,
    val blocks: List<String>,
    val factorTags: List<String>,
    val factorCount: Int,
    val masked: Boolean,
    // 以下字段照网页 stock-list-ui.js 的卡片：接口给了才显示
    val trade: Double? = null,          // 开盘价
    val price: Double? = null,          // 最新价
    val speedCharge: Double? = null,    // 速涨率
    val turnoverRate: Double? = null,   // 换手率
    val themeScore: Double? = null,     // 龙头分
    val entityRate: Double? = null,     // 实体涨幅
    val marketValue: Double? = null,    // 总市值（元）
    val ranking: String? = null,
    val resonance: Boolean = false,
    val joined: Boolean = false,        // 已在自选
    val totalScore: Double? = null,     // 评分（排序用）
    val createTime: Double? = null,     // 更新时间（排序用）
    val boardProbability: String? = null,
) {
    /** 网页排序 visibleStocks：按字段数值，取不到的排最后 */
    fun sortValue(field: String): Double? = when (field) {
        "change_rate" -> changeRate; "open_rise" -> openRise; "entity_rate" -> entityRate
        "total_score" -> totalScore; "market_value" -> marketValue; "create_time" -> createTime
        else -> null
    }
}

/** 策略列表的排序选项，照网页 factor.html 的下拉 */
val QUANT_SORTS = listOf(
    "change_rate:desc" to "涨跌幅 ↓", "change_rate:asc" to "涨跌幅 ↑", "open_rise:desc" to "开盘涨幅 ↓",
    "entity_rate:desc" to "实体涨幅 ↓", "total_score:desc" to "评分 ↓", "market_value:desc" to "总市值 ↓",
    "create_time:desc" to "更新时间 ↓",
)

/** 网页 visibleStocks：自选、关键字、概念、排序都只作用于当前这份结果 */
fun filterStocks(rows: List<QuantStock>, keyword: String, concepts: Set<String>, onlyWatch: Boolean,
                 watch: Set<String>, sort: String, keepOrder: Boolean = false): List<QuantStock> {
    var r = rows
    if (onlyWatch) r = r.filter { it.joined || it.code in watch }
    val k = keyword.trim().lowercase()
    if (k.isNotEmpty()) r = r.filter { it.name.lowercase().contains(k) || it.code.lowercase().contains(k) }
    if (concepts.isNotEmpty()) r = r.filter { s -> s.blocks.any { it in concepts } }
    if (keepOrder) return r
    val (field, dir) = sort.split(":").let { it[0] to it.getOrElse(1) { "desc" } }
    val cmp = compareBy<QuantStock> { it.sortValue(field) ?: Double.NEGATIVE_INFINITY }
    return r.sortedWith(if (dir == "asc") cmp else cmp.reversed())
}

data class QuantList(
    val count: Int,
    val date: String,
    val role: String,
    val stocks: List<QuantStock>,
    val message: String? = null,
    val status: String? = null,
)

data class MarketBand(val label: String, val count: Int, val color: String)
data class FocusTheme(val rank: Int, val name: String, val score: Double, val delta: Double, val count: Int)

data class MarketOverview(
    val score: Int,
    val weather: String,
    val suggestion: String,
    val rising: Int,
    val falling: Int,
    val flat: Int,
    val bands: List<MarketBand>,
    val focus: List<FocusTheme>,
    val dataTime: String,
)

data class HotStock(val code: String, val name: String, val theme: String, val score: Double, val rank: Int)

data class VipRow(val code: String, val name: String, val createTime: String, val pct: Double?, val tag: String? = null)
data class VipStrategy(val name: String, val earning: String, val days: String, val t1: String, val t2: String, val holdCode: String, val holdName: String, val createTime: String,
                       val holdPct: Double? = null, val recent: List<VipRow> = emptyList()) {
    /** 网页 appendStrategyCard：有 recent 用 recent，否则用持仓那一只 */
    val rows: List<VipRow> get() = recent.ifEmpty {
        if (holdCode.isNotBlank() && holdCode != "--") listOf(VipRow(holdCode, holdName, createTime, holdPct, "持仓")) else emptyList()
    }
}
data class VipPool(val name: String, val code: String, val stockName: String, val earning: String, val content: String, val createTime: String, val star: Int = 0, val pct: Double? = null)
data class VipHolding(val code: String, val name: String, val date: String, val pct: Double?, val createTime: String = "")
data class VipBoard(val updateTime: String, val strategies: List<VipStrategy>, val pool: List<VipPool>, val holdings: List<VipHolding>)

data class QuantMe(val role: String, val roleName: String, val username: String, val isGuest: Boolean,
                   /** 会员有效期，网站给的是 Unix 秒；null = 永久有效 */
                   val expiresAt: Long?, val csrf: String, val linuxdo: Boolean,
                   val expired: Boolean = false, val createdAt: Long? = null, val assignedGroup: String = "",
                   val watchlist: List<String> = emptyList(), val capabilities: List<String> = emptyList(),
                   val tradingDate: String = "") {
    /** 照网页 accountSummaryDisplay：只有 vip / svip 才显示有效期 */
    val expiryText: String? get() =
        if (assignedGroup.ifBlank { role }.lowercase() in setOf("vip", "svip")) QuantTime.expiryDisplay(expiresAt, expired) else null
}

/** 网站时间戳（Unix 秒）一律按北京时间显示，格式照网页 ui-format.js */
object QuantTime {
    private val zone = java.util.TimeZone.getTimeZone("Asia/Shanghai")
    private fun fmt(p: String) = java.text.SimpleDateFormat(p, java.util.Locale.US).apply { timeZone = zone }
    fun dateTime(sec: Long?): String = if (sec == null || sec == 0L) "-" else fmt("yyyy-MM-dd HH:mm:ss").format(java.util.Date(sec * 1000))
    fun date(sec: Long?): String = if (sec == null || sec == 0L) "-" else fmt("yyyy-MM-dd").format(java.util.Date(sec * 1000))
    /** 网页 expiryDisplay：永久有效 / 已过期 / 7 天内提示还剩几天 */
    fun expiryDisplay(sec: Long?, expired: Boolean, nowMs: Long = System.currentTimeMillis()): String {
        if (sec == null || sec == 0L) return "永久有效"
        val v = dateTime(sec)
        if (expired) return "$v（已过期）"
        val days = Math.ceil((sec - nowMs / 1000.0) / 86400).toInt()
        return if (days <= 7) "$v（${days}天后到期）" else v
    }
    /** 字段可能是秒数（数字或数字字符串）：认出来就转；已经是日期文字的原样返回 */
    fun parseSec(v: Any?): Long? = when (v) {
        null, JSONObject.NULL -> null
        is Number -> v.toLong().takeIf { it > 0 }
        else -> v.toString().trim().toLongOrNull()?.takeIf { it > 0 }
    }
}

data class Kline(
    val date: String, val open: Double, val high: Double, val low: Double, val close: Double,
    val volume: Double, val amount: Double, val pct: Double, val ma5: Double?, val ma10: Double?, val ma30: Double?,
    val netYi: Double?,
)

data class StockChart(
    val code: String,
    val name: String,
    val date: String,
    val price: Double?,
    val preClose: Double?,
    val pct: Double?,
    val turnover: Double?,
    val amountYi: Double?,
    val floatCapYi: Double?,
    val predictLow: Double?,
    val predictHigh: Double?,
    val rows: List<Kline>,
    val serverTime: String,
)

data class SearchHit(val code: String, val name: String)

/** 量化平台统一外壳里 code 不是 200：保留网站的 code（401 = 用户名或密码错误 / 未登录，403 = 请求校验失败） */
class QuantApiException(val code: Int, msg: String) : ApiException(msg)

object Quant {
    const val BASE = "https://i.gushi.in"
    const val API = "$BASE/api.php"

    /** 网站策略选股页上的策略顺序（大市值单独一个接口） */
    const val BIGCAP = "bigcap"

    @Volatile private var csrf = ""

    private fun dbl(o: JSONObject, k: String): Double? {
        if (!o.has(k) || o.isNull(k)) return null
        val v = o.opt(k)
        return when (v) { is Number -> v.toDouble(); is String -> v.trim().removeSuffix("%").toDoubleOrNull(); else -> null }?.takeIf { it.isFinite() }
    }

    private fun truthy(v: Any?): Boolean = when (v) {
        null, JSONObject.NULL -> false; is Boolean -> v; is Number -> v.toDouble() != 0.0
        else -> v.toString().let { it.isNotBlank() && it != "0" && it != "false" }
    }
    private fun str(o: JSONObject, k: String) = if (o.isNull(k)) "" else o.optString(k, "")

    private fun strings(a: JSONArray?): List<String> = if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }

    /** 解析统一外壳 {code,msg,result}，code 不是 200 时抛出网站的提示 */
    fun result(body: String): JSONObject {
        val t = body.trimStart()
        if (!t.startsWith("{")) throw ApiException("量化平台返回的不是数据（${t.take(40).replace(Regex("\\s+"), " ")}）")
        val j = JSONObject(t)
        val code = j.optInt("code", 200)
        if (code != 200) throw QuantApiException(code, j.optString("msg").ifBlank { "量化平台返回 $code" })
        val r = j.optJSONObject("result") ?: JSONObject()
        r.optString("csrf_token").takeIf { it.isNotBlank() }?.let { csrf = it }
        return r
    }

    /** 取一次，返回 (HTTP 状态码, 正文) */
    private fun fetch(action: String, params: Array<out Pair<String, String?>>): Pair<Int, String> {
        val b = API.toHttpUrl().newBuilder().addQueryParameter("action", action)
        for ((k, v) in params) if (!v.isNullOrBlank()) b.addQueryParameter(k, v)
        val req = Request.Builder().url(b.build()).header("Accept", "application/json").header("Referer", "$BASE/").build()
        Api.client.newCall(req).execute().use { r -> return r.code to (r.body?.string() ?: "") }
    }

    /** 测试里替换成假的网络 */
    @Volatile internal var fetcher: (String, Array<out Pair<String, String?>>) -> Pair<Int, String> = { a, p -> fetch(a, p) }
    @Volatile internal var sleeper: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) }
    @Volatile internal var clock: () -> Long = { System.currentTimeMillis() }

    /**
     * 网页 js/core/server-generated-read.js：服务器回 202「正在生成」时，按 retry_after_ms（限在 0.1~2 秒）
     * 等一会儿再取，最多等 30 秒；502/503/504 或网络错误重试一次。
     */
    internal suspend fun readGenerated(action: String, vararg params: Pair<String, String?>): JSONObject = withContext(Dispatchers.IO) {
        val deadline = clock() + 30_000
        var transient = 0
        var pending = ""
        while (true) {
            val (code, body) = try { fetcher(action, params) } catch (e: java.io.IOException) {
                if (transient++ < 1) { sleeper(300); continue } else throw e
            }
            val delay = com.gushiin.app.chart.ChartData.generatingDelayMs(code, body)
            if (delay != null) {
                pending = runCatching { JSONObject(body).optString("msg") }.getOrNull().orEmpty().ifBlank { "数据正在后台生成" }
                if (clock() + delay <= deadline) { sleeper(delay); continue }
                throw ApiException("$pending，请稍后再试")
            }
            if (code in intArrayOf(502, 503, 504) && transient++ < 1) { sleeper(300); continue }
            if (code !in 200..299 && !body.trimStart().startsWith("{")) throw ApiException("量化平台返回 $code")
            return@withContext result(body)
        }
        @Suppress("UNREACHABLE_CODE") JSONObject()
    }

    private suspend fun get(action: String, vararg params: Pair<String, String?>): JSONObject = readGenerated(action, *params)

    private suspend fun post(action: String, params: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        if (csrf.isBlank()) me()
        fun send(): JSONObject {
            val req = Request.Builder().url("$API?action=$action")
                .post(params.toString().toRequestBody("application/json".toMediaType()))
                .header("X-CSRF-Token", csrf).header("Accept", "application/json")
                .header("Origin", BASE).header("Referer", "$BASE/").build()
            return Api.client.newCall(req).execute().use { r -> result(r.body?.string() ?: "") }
        }
        try { send() } catch (e: QuantApiException) {
            // 照网页 fetchWriteWithCsrfRetry：会话 Cookie 轮换后 CSRF 失效，网站在执行前就拒绝（403 请求校验失败），刷新一次 me 再试
            if (e.code != 403 || !e.message.orEmpty().contains("请求校验失败")) throw e
            me(); send()
        }
    }

    /** LINUX DO 授权完成后会回到 i.gushi.in 的普通页面（不是回调地址本身） */
    fun isReturnUrl(url: String): Boolean {
        val u = runCatching { java.net.URI(url) }.getOrNull() ?: return false
        if (u.host == null || u.host != java.net.URI(BASE).host) return false
        val p = (u.path ?: "/") + "?" + (u.query ?: "")
        return !p.contains("callback") && !p.contains("oauth") && !p.contains("linuxdo")
    }

    // ------------------------------------------------------------------ 解析（单独拿出来便于用真实接口数据做单元测试）
    fun parseMe(r: JSONObject) = QuantMe(
        role = str(r, "role"), roleName = str(r, "assigned_group_name").ifBlank { str(r, "group_name") }.ifBlank { str(r, "role") },
        username = str(r, "username"), isGuest = r.optBoolean("is_guest", true),
        expiresAt = QuantTime.parseSec(r.opt("expires_at")), csrf = str(r, "csrf_token"),
        linuxdo = r.optBoolean("linuxdo_connect_enabled", false),
        expired = r.optBoolean("expired", false), createdAt = QuantTime.parseSec(r.opt("created_at")),
        assignedGroup = str(r, "assigned_group").ifBlank { str(r, "group") },
        watchlist = r.optJSONArray("watchlist")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } } ?: emptyList(),
        capabilities = r.optJSONArray("capabilities")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList(),
        tradingDate = str(r, "trading_date"),
    )

    fun parseFactors(r: JSONObject): List<QuantFactor> {
        val a = r.optJSONArray("factor_list") ?: return emptyList()
        return (0 until a.length()).map { a.getJSONObject(it) }.map {
            QuantFactor(str(it, "factor_id"), str(it, "factor_name"), str(it, "factor_icon"), if (it.has("stock_count")) it.optInt("stock_count") else null)
        }
    }

    fun parseCounts(r: JSONObject): Map<String, Int> {
        val c = r.optJSONObject("counts") ?: return emptyMap()
        return c.keys().asSequence().associateWith { c.optInt(it) }
    }

    fun parseStocks(r: JSONObject): QuantList {
        val a = r.optJSONArray("stock_list") ?: JSONArray()
        // 2.1.15：单条数据坏了只跳过这一条（记进诊断日志），不让整份列表加载失败
        var bad = 0
        val stocks = (0 until a.length()).mapNotNull { a.opt(it) as? JSONObject ?: run { bad++; null } }.mapNotNull { s -> runCatching {
            val tags = s.optJSONArray("factor_tags")
            val tagNames = if (tags == null) emptyList() else (0 until tags.length()).mapNotNull { i ->
                when (val t = tags.opt(i)) { is JSONObject -> t.optString("factor_name"); is String -> t; else -> null }?.takeIf { it.isNotBlank() }
            }
            QuantStock(
                code = str(s, "stock_code"), name = str(s, "stock_name"),
                changeRate = dbl(s, "change_rate"), openRise = dbl(s, "open_rise"),
                blocks = strings(s.optJSONArray("block_names")), factorTags = tagNames,
                factorCount = s.optInt("factor_count", tagNames.size),
                masked = s.optBoolean("masked", false) || str(s, "stock_code").startsWith("*"),
                trade = dbl(s, "trade"), price = dbl(s, "price"), speedCharge = dbl(s, "speed_charge"),
                turnoverRate = dbl(s, "turnover_rate"), themeScore = dbl(s, "theme_score"), entityRate = dbl(s, "entity_rate"),
                marketValue = dbl(s, "market_value"), ranking = str(s, "ranking").ifBlank { null },
                resonance = truthy(s.opt("resonance")), joined = truthy(s.opt("joined")),
                totalScore = dbl(s, "total_score"), createTime = dbl(s, "create_time") ?: dbl(s, "select_time"),
                boardProbability = str(s, "board_probability").ifBlank { null },
            )
        }.onFailure { bad++ }.getOrNull() }
        if (bad > 0) runCatching { Diag.log("量化列表有 $bad 条数据格式不对，已跳过") }
        return QuantList(
            count = r.optInt("stock_count", stocks.size), date = str(r, "trading_date"), role = str(r, "role"), stocks = stocks,
            message = str(r, "message").ifBlank { null },
            status = r.optJSONObject("collection_status")?.optString("label")?.ifBlank { null },
        )
    }

    fun parseOverview(r: JSONObject): MarketOverview {
        val bands = r.optJSONArray("bands") ?: JSONArray()
        val focus = r.optJSONArray("focus") ?: JSONArray()
        return MarketOverview(
            score = r.optInt("score"), weather = str(r, "weather"), suggestion = str(r, "suggestion"),
            rising = r.optInt("rising"), falling = r.optInt("falling"), flat = r.optInt("flat"),
            bands = (0 until bands.length()).map { bands.getJSONObject(it) }.map { MarketBand(str(it, "label"), it.optInt("count"), str(it, "color")) },
            focus = (0 until focus.length()).map { focus.getJSONObject(it) }.map {
                FocusTheme(it.optInt("rank"), str(it, "name"), dbl(it, "score") ?: 0.0, dbl(it, "score_delta") ?: 0.0, it.optInt("count"))
            },
            dataTime = str(r, "data_time"),
        )
    }

    fun parseHot(r: JSONObject): Pair<String, List<HotStock>> {
        val a = r.optJSONArray("rows") ?: JSONArray()
        return str(r, "dataTime") to (0 until a.length()).map { a.getJSONObject(it) }.map {
            HotStock(str(it, "code"), str(it, "name"), str(it, "theme"), dbl(it, "score") ?: 0.0, it.optInt("rank"))
        }
    }

    fun parseVip(r: JSONObject): VipBoard {
        fun arr(k: String) = r.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } } ?: emptyList()
        return VipBoard(
            updateTime = str(r, "update_time"),
            strategies = arr("strategy_list").map { o ->
                val rec = o.optJSONArray("recent")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
                VipStrategy(str(o, "strategy_name"), str(o, "earning_rate"), str(o, "total_days"), str(o, "t1_profit"), str(o, "t2_profit"), str(o, "hold_stock_code"), str(o, "hold_stock_name"), str(o, "create_time"),
                    holdPct = dbl(o, "hold_change_pct"), recent = rec.map { VipRow(str(it, "code"), str(it, "name"), str(it, "create_time"), dbl(it, "change_pct"), str(it, "tag").ifBlank { null }) })
            },
            pool = arr("stock_pool").map { VipPool(str(it, "name"), str(it, "stock_code"), str(it, "stock_name"), str(it, "earning_rate"), str(it, "content"), str(it, "create_time"), it.optInt("star", 0).coerceIn(0, 5), dbl(it, "change_pct")) },
            holdings = arr("holdings").map { VipHolding(str(it, "stock_code"), str(it, "stock_name"), str(it, "data_date"), dbl(it, "price_change_pct"), str(it, "create_time")) },
        )
    }

    fun parseChart(r: JSONObject): StockChart {
        val s = r.optJSONObject("stock") ?: JSONObject()
        val a = r.optJSONArray("rows") ?: JSONArray()
        val rows = (0 until a.length()).map { a.getJSONObject(it) }.mapNotNull { k ->
            val c = dbl(k, "close") ?: return@mapNotNull null
            Kline(
                str(k, "date"), dbl(k, "open") ?: c, dbl(k, "high") ?: c, dbl(k, "low") ?: c, c,
                dbl(k, "volume") ?: 0.0, dbl(k, "amount") ?: 0.0, dbl(k, "changePct") ?: 0.0,
                dbl(k, "ma5"), dbl(k, "ma10"), dbl(k, "ma30"), k.optJSONObject("capital")?.let { dbl(it, "netYi") },
            )
        }
        return StockChart(
            code = str(s, "code"), name = str(s, "name"), date = str(s, "date"),
            price = dbl(s, "最新价"), preClose = dbl(s, "昨收"), pct = dbl(s, "涨跌幅"),
            turnover = dbl(s, "换手率"), amountYi = dbl(s, "成交额亿"), floatCapYi = dbl(s, "流通市值亿"),
            predictLow = dbl(s, "预测低"), predictHigh = dbl(s, "预测高"), rows = rows, serverTime = str(r, "server_time"),
        )
    }

    fun parseSearch(r: JSONObject): List<SearchHit> {
        val a = r.optJSONArray("rows") ?: return emptyList()
        return (0 until a.length()).map { a.getJSONObject(it) }.map { SearchHit(str(it, "code"), str(it, "name")) }
    }

    fun parseTradingDates(r: JSONObject): Pair<String, List<String>> =
        str(r, "trading_date") to strings(r.optJSONArray("trading_dates")).sortedDescending()

    // ------------------------------------------------------------------ 接口
    suspend fun me(): QuantMe = parseMe(get("me"))
    suspend fun tradingMeta() = parseTradingDates(get("trading-meta"))
    suspend fun factors() = parseFactors(get("factors"))
    suspend fun strategyCounts(date: String?) = parseCounts(get("strategy-counts", "date" to date))
    suspend fun factorStocks(id: String, date: String?): QuantList =
        if (id == BIGCAP) parseStocks(get("bigcap", "date" to date)) else parseStocks(get("factor-stocks", "factor_id" to id, "date" to date))
    suspend fun resonanceFactors(date: String?) = parseFactors(get("resonance-factors", "date" to date))
    suspend fun resonanceStocks(ids: Collection<String>, date: String?) = parseStocks(get("resonance-stocks", "factor_ids" to ids.joinToString(","), "date" to date))
    suspend fun overview() = parseOverview(get("chart-market-overview"))
    suspend fun hot(limit: Int = 50) = parseHot(get("chart-hot-stocks", "limit" to limit.toString()))
    suspend fun vip() = parseVip(get("vip"))
    suspend fun conceptStocks(name: String, date: String?) = parseStocks(get("concept-stocks", "name" to name, "date" to date))
    suspend fun chartThemeStocks(name: String) = parseStocks(get("chart-theme-stocks", "name" to name))
    /** 自选：网页 watch-add / watch-remove，只在用户点星标时调用 */
    suspend fun watch(code: String, add: Boolean): Boolean { post(if (add) "watch-add" else "watch-remove", JSONObject().put("stock_code", code)); return add }
    suspend fun chart(code: String) = parseChart(get("chart-data", "code" to code, "view" to "daily"))

    /** 日线：网页 currentOptions('daily') 的默认指标，再合进腾讯 160 根不复权日线 */
    suspend fun chartDaily(code: String): Pair<StockChart, com.gushiin.app.chart.DailyData> {
        // 2.1.17：不是会员视角且量化平台没登录时，先用保存的密码自动登录再重取（QuantGate）
        val r = QuantGate.read { get("chart-data", "code" to code, "view" to "daily", "daily_main" to "MA", "daily_indicator" to "NONE") }
        val header = parseChart(r)
        var d = com.gushiin.app.chart.ChartData.parseDaily(r)
        d = tencentDaily(code, d)
        // 合并腾讯数据的说明只写诊断日志，不显示在界面上
        d.directNote?.let { Diag.log("个股日线 $code：$it") }
        return header to d.copy(rows = com.gushiin.app.chart.ChartData.fillMa(d.rows), directNote = null)
    }

    /** 分时：minute_indicator=NONE，再合进腾讯当天分时 */
    suspend fun chartMinute(code: String): com.gushiin.app.chart.MinuteData {
        val r = QuantGate.read { get("chart-data", "code" to code, "view" to "minute", "minute_indicator" to "NONE") }
        val m = tencentMinute(code, com.gushiin.app.chart.ChartData.parseMinute(r))
        m.directNote?.let { Diag.log("个股分时 $code：$it") }
        return m.copy(directNote = null)
    }

    private fun tencentGet(url: String): JSONObject {
        val req = Request.Builder().url(url).header("Referer", "$BASE/").build()
        Api.client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw ApiException("腾讯行情返回 ${r.code}")
            return JSONObject(r.body?.string() ?: "{}")
        }
    }

    @Volatile internal var tencentFetcher: (String) -> JSONObject = { tencentGet(it) }

    private suspend fun tencentDaily(code: String, d: com.gushiin.app.chart.DailyData) = withContext(Dispatchers.IO) {
        val C = com.gushiin.app.chart.ChartData
        val sym = C.tencentSymbol(code) ?: return@withContext d.copy(directNote = "北交所不合并腾讯日线")
        runCatching { C.mergeDailyData(d, C.parseTencentDaily(tencentFetcher(C.tencentDailyUrl(sym)), code, d.rows)) }
            .getOrElse { d.copy(directNote = "腾讯日线没取到：${it.message}") }
    }

    private suspend fun tencentMinute(code: String, m: com.gushiin.app.chart.MinuteData) = withContext(Dispatchers.IO) {
        val C = com.gushiin.app.chart.ChartData
        val sym = C.tencentSymbol(code) ?: return@withContext m.copy(directNote = "北交所不合并腾讯分时")
        runCatching { C.mergeMinuteData(m, C.parseTencentMinute(tencentFetcher(C.tencentMinuteUrl(sym)), code)) }
            .getOrElse { m.copy(directNote = "腾讯分时没取到：${it.message}") }
    }
    suspend fun search(q: String) = parseSearch(get("chart-stock-search", "q" to q, "limit" to "20"))

    /** 量化平台自己的账号密码登录（网站只给开了「本地登录」的账号用） */
    suspend fun login(username: String, password: String): QuantMe {
        me()
        post("login", JSONObject().put("username", username).put("password", password))
        return me()
    }

    /** LINUX DO 登录：网站返回 connect.linux.do 的授权地址，交给内置网页走完授权，回到 i.gushi.in 后 Cookie 共用 */
    suspend fun linuxDoUrl(): String {
        me()
        val r = post("linuxdo-start", JSONObject().put("mode", "login").put("return_to", "/"))
        val u = r.optString("redirect_url")
        if (!u.startsWith("https://connect.linux.do/")) throw ApiException("量化平台没给出有效的 LINUX DO 登录地址")
        return u
    }

    suspend fun logout() { runCatching { post("logout", JSONObject()) } }
}
