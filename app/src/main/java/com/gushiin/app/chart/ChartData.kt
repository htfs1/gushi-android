package com.gushiin.app.chart

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max

/*
 * 量化选股个股图的数据，字段和网页 i.gushi.in 的 chart-data 接口一一对应。
 * 规则照网页脚本：
 *  - chart-payload-adapter.js：服务器响应 → 绘图载荷（权限、最近 4 个月的窗口）
 *  - chart-public-direct.js：腾讯日线/分时直连和合并
 *  - chart-daily-window.js：日线窗口
 */

data class Capital(val buyYi: Double?, val sellYi: Double?, val netYi: Double?)

data class DayRow(
    val date: String,
    val open: Double, val high: Double, val low: Double, val close: Double,
    val volume: Double, val amount: Double,
    val changePct: Double?, val amplitude: Double?,
    val ma5: Double?, val ma10: Double?, val ma30: Double?,
    val capital: Capital? = null,
    val volumeHighlight: Boolean = false,
    val upperShadowHighlight: Boolean = false,
    val lowerShadowHighlight: Boolean = false,
    val buy: Boolean = false, val sell: Boolean = false,
    val boom2: Boolean = false, val fiveStarBuy: Boolean = false,
    val strongStart: Boolean = false,
    val powerFlag: Boolean? = null, val power: Double? = null, val powerLevel: Double? = null,
    /** 这一根来自腾讯直连（服务器还没有这天） */
    val direct: Boolean = false,
) {
    fun ma(p: Int) = when (p) { 5 -> ma5; 10 -> ma10; 30 -> ma30; else -> null }
}

data class PriceBand(
    val date: String, val kind: String, val price: Double, val width: Double,
    val color: String, val opacity: Double, val dash: FloatArray?, val age: Double,
)

data class StockInfo(
    val code: String, val name: String, val date: String,
    val price: Double?, val preClose: Double?, val pct: Double?,
    val turnover: Double?, val amountYi: Double?, val floatCapYi: Double?,
    val predictLow: Double?, val predictHigh: Double?,
)

data class DailyData(
    val stock: StockInfo,
    /** 全部日线（服务器 + 腾讯合并后），按日期升序；网页默认只显示其中最近 4 个自然月 */
    val rows: List<DayRow>,
    val priceBands: List<PriceBand> = emptyList(),
    val maxCapitalYi: Double = 0.0,
    /** access.daily_capital：会员能看到最新的资金数据 */
    val dailyCapital: Boolean = false,
    val capitalDelayDays: Int = 10,
    val capitalRestrictedDates: Set<String> = emptySet(),
    val serverTime: String = "",
    /** 腾讯日线合并状态，给用户和诊断日志看 */
    val directNote: String? = null,
)

data class MinuteRow(
    val time: String,
    val price: Double,
    val avg: Double?,
    val threeAvg: Double?,
    val volume: Double,
    val amount: Double,
    val sentimentPrice: Double? = null,
    val sentimentMaPrice: Double? = null,
    val attack: Double = 0.0,
)

data class ActiveColumn(val time: String, val kind: String, val heightUnits: Double)

data class Funds(val mainRatio: Double?, val inflowYi: Double?, val outflowYi: Double?, val netYi: Double?, val cost: Double?)

data class HawkEvent(val at: String, val type: String)

data class MinuteData(
    val stock: StockInfo,
    val date: String,
    val previousClose: Double,
    val rows: List<MinuteRow>,
    val priceStep: Double? = null,
    val strongBase: Double? = null,
    val weakBase: Double? = null,
    val activeThreshold: Double? = null,
    val activeColumns: List<ActiveColumn> = emptyList(),
    val activeRestrictedTimes: Set<String> = emptySet(),
    /** access.minute_active_volume */
    val minuteActiveVolume: Boolean = false,
    val activeDelayMinutes: Double = 0.0,
    val directActiveVolume: Boolean = false,
    val funds: Funds? = null,
    val hawkTimeline: List<HawkEvent> = emptyList(),
    val serverTime: String = "",
    val directNote: String? = null,
)

object ChartData {

    fun num(o: JSONObject?, k: String): Double? {
        if (o == null || !o.has(k) || o.isNull(k)) return null
        val v = o.opt(k)
        val d = when (v) { is Number -> v.toDouble(); is String -> v.trim().toDoubleOrNull(); is Boolean -> null; else -> null }
        return d?.takeIf { it.isFinite() }
    }

    private fun str(o: JSONObject?, k: String) = if (o == null || o.isNull(k)) "" else o.optString(k, "")

    /** 网页里的 `=== true` */
    private fun isTrue(o: JSONObject, k: String) = o.opt(k) == true

    fun parseStock(s: JSONObject?): StockInfo = StockInfo(
        code = str(s, "code"), name = str(s, "name"), date = str(s, "date"),
        price = num(s, "最新价"), preClose = num(s, "昨收"), pct = num(s, "涨跌幅"),
        turnover = num(s, "换手率"), amountYi = num(s, "成交额亿"), floatCapYi = num(s, "流通市值亿"),
        predictLow = num(s, "预测低"), predictHigh = num(s, "预测高"),
    )

    fun parseDayRow(k: JSONObject): DayRow? {
        val date = str(k, "date").take(10)
        val c = num(k, "close") ?: return null
        if (date.isBlank()) return null
        val cap = k.optJSONObject("capital")?.let { Capital(num(it, "buyYi"), num(it, "sellYi"), num(it, "netYi")) }
        return DayRow(
            date = date,
            open = num(k, "open") ?: c, high = num(k, "high") ?: c, low = num(k, "low") ?: c, close = c,
            volume = num(k, "volume") ?: 0.0, amount = num(k, "amount") ?: 0.0,
            changePct = num(k, "changePct"), amplitude = num(k, "amplitude"),
            ma5 = num(k, "ma5"), ma10 = num(k, "ma10"), ma30 = num(k, "ma30"),
            capital = cap,
            volumeHighlight = isTrue(k, "volumeHighlight"),
            upperShadowHighlight = isTrue(k, "upperShadowHighlight"),
            lowerShadowHighlight = isTrue(k, "lowerShadowHighlight"),
            buy = k.optBoolean("buy", false), sell = k.optBoolean("sell", false),
            boom2 = k.optBoolean("boom2", false), fiveStarBuy = k.optBoolean("fiveStarBuy", false),
            strongStart = k.optBoolean("strongStart", false),
            powerFlag = (k.opt("powerFlag") as? Boolean),
            power = num(k, "power"), powerLevel = num(k, "powerLevel"),
        )
    }

    /** 服务器 chart-data（view=daily）的 result */
    fun parseDaily(r: JSONObject): DailyData {
        val a = r.optJSONArray("rows") ?: JSONArray()
        val rows = (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::parseDayRow) }.sortedBy { it.date }
        val bandsA = r.optJSONArray("price_bands") ?: JSONArray()
        val bands = (0 until bandsA.length()).mapNotNull { i ->
            val b = bandsA.optJSONObject(i) ?: return@mapNotNull null
            val dash = str(b, "dash").split(' ').mapNotNull { it.toFloatOrNull() }.takeIf { it.isNotEmpty() }?.toFloatArray()
            PriceBand(str(b, "date"), str(b, "kind"), num(b, "price") ?: Double.NaN, num(b, "width") ?: 0.0,
                str(b, "color").ifBlank { "#8e8e93" }, num(b, "opacity") ?: 1.0, dash, num(b, "age") ?: Double.NaN)
        }
        val access = r.optJSONObject("access") ?: JSONObject()
        val restricted = r.optJSONArray("capital_restricted_dates")?.let { x -> (0 until x.length()).map { x.optString(it) }.toSet() } ?: emptySet()
        return DailyData(
            stock = parseStock(r.optJSONObject("stock")),
            rows = rows,
            priceBands = bands,
            maxCapitalYi = num(r, "max_capital_yi") ?: 0.0,
            dailyCapital = access.opt("daily_capital") == true,
            capitalDelayDays = access.optInt("daily_capital_delay_days", 10),
            capitalRestrictedDates = restricted,
            serverTime = str(r, "server_time"),
        )
    }

    // ------------------------------------------------------------------ 日线窗口（chart-daily-window.js）

    /** 网页日线固定显示的窗口：结束日（最后一根）往前 4 个自然月的同一天起 */
    fun windowStart(endDate: String): String {
        val end = runCatching { LocalDate.parse(endDate.take(10)) }.getOrNull() ?: return ""
        val first = end.withDayOfMonth(1).minusMonths(4)
        return first.withDayOfMonth(minOf(end.dayOfMonth, first.lengthOfMonth())).toString()
    }

    /** 行里没有均线值的，按全部收盘价补上（网页 movingAverages 的兜底算法），缩放到更早的日子也有均线 */
    fun fillMa(rows: List<DayRow>): List<DayRow> {
        val closes = rows.map { it.close }
        fun sma(i: Int, p: Int): Double? = if (i < p - 1) null else closes.subList(i - p + 1, i + 1).sum() / p
        return rows.mapIndexed { i, r -> r.copy(ma5 = r.ma5 ?: sma(i, 5), ma10 = r.ma10 ?: sma(i, 10), ma30 = r.ma30 ?: sma(i, 30)) }
    }

    /** 返回 rows 里属于网页默认窗口的下标范围 */
    fun defaultWindow(rows: List<DayRow>, focusDate: String? = null): IntRange {
        if (rows.isEmpty()) return IntRange.EMPTY
        val endIdx = focusDate?.let { f -> rows.indexOfFirst { it.date == f } }?.takeIf { it >= 0 } ?: rows.lastIndex
        val start = windowStart(rows[endIdx].date)
        val s = rows.indexOfFirst { it.date >= start }.takeIf { it >= 0 } ?: endIdx
        return s..endIdx
    }

    // ------------------------------------------------------------------ 腾讯直连（chart-public-direct.js）

    /** 网页 marketSymbol：8/4/9 开头是北交所，不直连；5/6/7 开头上交所，其余深交所 */
    fun tencentSymbol(code: String): String? {
        val c = code.filter { it.isDigit() }.take(6)
        if (c.length != 6) return null
        if (Regex("^(8|4|9)").containsMatchIn(c)) return null
        return (if (Regex("^(5|6|7)").containsMatchIn(c)) "sh" else "sz") + c
    }

    fun tencentDailyUrl(sym: String) = "https://web.ifzq.gtimg.cn/appstock/app/fqkline/get?param=$sym,day,,,160,bfq"
    fun tencentMinuteUrl(sym: String) = "https://web.ifzq.gtimg.cn/appstock/app/minute/query?code=$sym"

    private fun dateText(v: String): String {
        val d = v.filter { it.isDigit() }.take(8)
        return if (d.length == 8) "${d.substring(0, 4)}-${d.substring(4, 6)}-${d.substring(6, 8)}" else ""
    }

    private fun qnum(q: JSONArray?, i: Int): Double? = q?.optString(i)?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() }

    fun tencentStock(code: String, q: JSONArray?, fallbackDate: String): StockInfo {
        val latest = qnum(q, 3) ?: 0.0
        val prev = qnum(q, 4) ?: latest
        val pct = if (prev > 0) (latest - prev) * 100 / prev else qnum(q, 32)
        return StockInfo(
            code = code, name = q?.optString(1)?.takeIf { it.isNotBlank() } ?: code,
            date = dateText(q?.optString(30) ?: "").ifBlank { fallbackDate },
            price = latest, preClose = prev, pct = pct,
            turnover = qnum(q, 38), amountYi = qnum(q, 37)?.div(10000), floatCapYi = qnum(q, 44),
            predictLow = null, predictHigh = null,
        )
    }

    class TencentDaily(val stock: StockInfo, val rows: List<DayRow>, val volumeDivisor: Double, val unitNote: String)

    /**
     * 腾讯不复权日线。日线行是 [日期, 开, 收, 高, 低, 成交量]。
     *
     * 成交量单位：本站一律是「手」；腾讯对 688/689 科创板给的是「股」，其余是「手」。
     * 网页直接当手用，科创板会大 100 倍。这里先用和服务器重叠的日期对比判断，
     * 没有重叠就用腾讯报价里的成交额（万元）反推，再不行按代码前缀。统一换成手。
     */
    fun parseTencentDaily(root: JSONObject, code: String, server: List<DayRow> = emptyList()): TencentDaily {
        val sym = tencentSymbol(code) ?: throw IllegalArgumentException("北交所不支持腾讯直连")
        if (root.optInt("code", -1) != 0) throw IllegalStateException("腾讯日线返回 code=${root.opt("code")}")
        val node = root.optJSONObject("data")?.optJSONObject(sym) ?: throw IllegalStateException("腾讯日线没有 $sym")
        val q = node.optJSONObject("qt")?.optJSONArray(sym)
        val day = node.optJSONArray("day") ?: JSONArray()
        data class Raw(val date: String, val o: Double, val c: Double, val h: Double, val l: Double, val v: Double)
        val raw = (0 until day.length()).mapNotNull { i ->
            val s = day.optJSONArray(i) ?: return@mapNotNull null
            val d = s.optString(0).take(10)
            val vals = (1..5).map { s.optString(it).trim().toDoubleOrNull() }
            if (!Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(d) || vals.any { it == null || !it.isFinite() }) null
            else Raw(d, vals[0]!!, vals[1]!!, vals[2]!!, vals[3]!!, vals[4]!!)
        }
        // 成交量单位
        val byDate = server.associateBy { it.date }
        val ratios = raw.mapNotNull { r -> byDate[r.date]?.volume?.takeIf { it > 0 && r.v > 0 }?.let { r.v / it } }.sorted()
        val (divisor, note) = when {
            ratios.isNotEmpty() -> {
                val m = ratios[ratios.size / 2]
                if (m > 30) 100.0 to "腾讯成交量是股（和本站重叠 ${ratios.size} 天对比，中位比 ${"%.1f".format(m)}），已换算成手"
                else 1.0 to "腾讯成交量是手（和本站重叠 ${ratios.size} 天对比）"
            }
            qnum(q, 37) != null && qnum(q, 6) != null && qnum(q, 3) != null && qnum(q, 6)!! > 0 && qnum(q, 3)!! > 0 -> {
                val perUnitYuan = qnum(q, 37)!! * 10000 / (qnum(q, 6)!! * qnum(q, 3)!!)
                if (perUnitYuan < 10) 100.0 to "腾讯成交量是股（按报价成交额推算），已换算成手" else 1.0 to "腾讯成交量是手（按报价成交额推算）"
            }
            code.startsWith("688") || code.startsWith("689") -> 100.0 to "科创板腾讯成交量按股换算成手"
            else -> 1.0 to "腾讯成交量按手"
        }
        var prevClose = 0.0
        val rows0 = raw.map { r ->
            val base = if (prevClose != 0.0) prevClose else if (r.o != 0.0) r.o else 1.0
            val vol = r.v / divisor
            DayRow(
                date = r.date, open = r.o, high = r.h, low = r.l, close = r.c,
                volume = vol, amount = vol * 100 * r.c,
                changePct = if (base > 0) (r.c - base) * 100 / base else 0.0,
                amplitude = if (base > 0) (r.h - r.l) * 100 / base else 0.0,
                ma5 = null, ma10 = null, ma30 = null, power = 0.0, direct = true,
            ).also { prevClose = r.c }
        }
        val closes = rows0.map { it.close }
        val m5 = completeMa(closes, 5); val m10 = completeMa(closes, 10); val m30 = completeMa(closes, 30)
        val rows = rows0.mapIndexed { i, r -> r.copy(ma5 = m5[i], ma10 = m10[i], ma30 = m30[i]) }
        if (rows.isEmpty()) throw IllegalStateException("腾讯日线暂无数据")
        return TencentDaily(tencentStock(code, q, rows.last().date), rows, divisor, note)
    }

    /** 网页 completeMovingAverage：凑满 size 根才有值 */
    fun completeMa(values: List<Double>, size: Int): List<Double?> {
        var sum = 0.0
        return values.mapIndexed { i, v ->
            sum += v
            if (i >= size) sum -= values[i - size]
            if (i >= size - 1) sum / size else null
        }
    }

    /**
     * 网页 mergeDailyRows：服务器的行用腾讯的行情字段覆盖（开高低收、量、振幅、涨幅、均线），
     * 信号和资金保留服务器的；腾讯多出来的日期（盘中最新一根）追加到后面。
     * 成交额和网页一样换成 量×100×收盘价 的估算值；均线腾讯凑不满时保留服务器的。
     */
    fun mergeDaily(server: List<DayRow>, direct: List<DayRow>): List<DayRow> {
        val d = direct.associateBy { it.date }
        val seen = HashSet<String>()
        val merged = server.map { s ->
            seen += s.date
            val t = d[s.date] ?: return@map s
            s.copy(open = t.open, high = t.high, low = t.low, close = t.close, volume = t.volume,
                amount = t.amount,
                amplitude = t.amplitude, changePct = t.changePct,
                ma5 = t.ma5 ?: s.ma5, ma10 = t.ma10 ?: s.ma10, ma30 = t.ma30 ?: s.ma30)
        }.toMutableList()
        direct.forEach { if (seen.add(it.date)) merged += it }
        merged.sortBy { it.date }
        return merged
    }

    /** 网页 mergeStock：报价里的行情字段用腾讯的，预测区间留服务器的 */
    fun mergeStock(s: StockInfo, t: StockInfo) = s.copy(
        code = t.code.ifBlank { s.code }, name = s.name.ifBlank { t.name }, date = t.date.ifBlank { s.date },
        price = t.price ?: s.price, preClose = t.preClose ?: s.preClose, pct = t.pct ?: s.pct,
        turnover = t.turnover ?: s.turnover, amountYi = t.amountYi ?: s.amountYi, floatCapYi = t.floatCapYi ?: s.floatCapYi,
    )

    fun mergeDailyData(server: DailyData, t: TencentDaily): DailyData {
        if (t.stock.code != server.stock.code && server.stock.code.isNotBlank()) return server
        val rows = mergeDaily(server.rows, t.rows)
        val added = rows.count { it.direct }
        return server.copy(
            stock = mergeStock(server.stock, t.stock),
            rows = rows,
            directNote = "已合并腾讯日线 ${t.rows.size} 根" + (if (added > 0) "，补上 $added 根本站还没有的" else "") + "；${t.unitNote}",
        )
    }

    // ------------------------------------------------------------------ 分时

    fun parseMinuteRow(o: JSONObject): MinuteRow? {
        val time = str(o, "time").take(5)
        val price = num(o, "price") ?: return null
        if (time.length != 5) return null
        return MinuteRow(time, price, num(o, "avg"), num(o, "threeAvg"), num(o, "volume") ?: 0.0, num(o, "amount") ?: 0.0,
            num(o, "sentimentPrice"), num(o, "sentimentMaPrice"), num(o, "attack") ?: 0.0)
    }

    /** 服务器 chart-data（view=minute）的 result，规则照 chart-payload-adapter.js */
    fun parseMinute(r: JSONObject): MinuteData {
        val a = r.optJSONArray("rows") ?: JSONArray()
        val rows = (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::parseMinuteRow) }
        val access = r.optJSONObject("access") ?: JSONObject()
        val cols = r.optJSONArray("active_columns") ?: JSONArray()
        val fundsO = r.optJSONObject("funds")
        val funds = fundsO?.takeIf { f -> listOf("mainRatio", "inflowYi", "outflowYi", "netYi", "cost").any { f.has(it) } }?.let {
            Funds(num(it, "mainRatio"), num(it, "inflowYi"), num(it, "outflowYi"), num(it, "netYi"), num(it, "cost"))
        }
        val hawk = r.optJSONArray("hawk_timeline") ?: JSONArray()
        return MinuteData(
            stock = parseStock(r.optJSONObject("stock")),
            date = str(r, "date"),
            previousClose = num(r, "previous_close") ?: rows.firstOrNull()?.price ?: 1.0,
            rows = rows,
            priceStep = num(r, "price_step"), strongBase = num(r, "strong_base"), weakBase = num(r, "weak_base"),
            activeThreshold = num(r, "active_threshold_shares") ?: fundsO?.let { num(it, "thresholdShares") },
            activeColumns = (0 until cols.length()).mapNotNull { i -> cols.optJSONObject(i)?.let { ActiveColumn(str(it, "time"), str(it, "kind"), num(it, "heightUnits") ?: 0.0) } },
            activeRestrictedTimes = r.optJSONArray("active_restricted_times")?.let { x -> (0 until x.length()).map { x.optString(it) }.toSet() } ?: emptySet(),
            minuteActiveVolume = access.opt("minute_active_volume") == true,
            activeDelayMinutes = num(access, "minute_active_volume_delay_minutes") ?: 0.0,
            funds = funds,
            hawkTimeline = (0 until hawk.length()).mapNotNull { i -> hawk.optJSONObject(i)?.let { HawkEvent(str(it, "at"), str(it, "type")) } },
            serverTime = str(r, "server_time"),
        )
    }

    private fun officialMinute(t: String) = (t >= "09:30" && t <= "11:30") || (t >= "13:01" && t <= "14:58") || t == "15:00"

    class TencentMinute(val stock: StockInfo, val date: String, val previousClose: Double, val rows: List<MinuteRow>, val unitNote: String)

    /** 腾讯分时（chart-public-direct.js normalizeTencentMinute）：每行 "HHMM 价 累计量 累计额" */
    fun parseTencentMinute(root: JSONObject, code: String): TencentMinute {
        val sym = tencentSymbol(code) ?: throw IllegalArgumentException("北交所不支持腾讯直连")
        if (root.optInt("code", -1) != 0) throw IllegalStateException("腾讯分时返回 code=${root.opt("code")}")
        val node = root.optJSONObject("data")?.optJSONObject(sym) ?: throw IllegalStateException("腾讯分时没有 $sym")
        val q = node.optJSONObject("qt")?.optJSONArray(sym)
        val inner = node.optJSONObject("data")
        val date = dateText(inner?.optString("date").orEmpty().ifBlank { q?.optString(30).orEmpty() })
        val lines = inner?.optJSONArray("data") ?: JSONArray()
        data class P(val time: String, val price: Double, val v: Double, val a: Double)
        val parsed = (0 until lines.length()).mapNotNull { i ->
            val f = lines.optString(i).trim().split(Regex("\\s+"))
            val t = f.getOrNull(0)?.takeIf { it.length == 4 }?.let { "${it.take(2)}:${it.substring(2)}" } ?: ""
            val p = f.getOrNull(1)?.toDoubleOrNull(); val v = f.getOrNull(2)?.toDoubleOrNull(); val a = f.getOrNull(3)?.toDoubleOrNull()
            if (!officialMinute(t) || p == null || v == null || a == null) null else P(t, p, v, a)
        }
        if (date.isBlank() || parsed.isEmpty()) throw IllegalStateException("腾讯分时暂无数据")
        // 累计量单位：用 累计额/累计量 和价格比较，判断每单位是 1 股还是 100 股
        var v0 = 0; var v1 = 0
        parsed.forEach { r ->
            if (r.price <= 0 || r.v <= 0 || r.a <= 0) return@forEach
            val unit = r.a / r.v
            fun dist(c: Double) = if (c > 0) abs(ln(c / r.price)) else Double.POSITIVE_INFINITY
            if (dist(unit) <= dist(unit / 100)) v0++ else v1++
        }
        val shares = if (v0 >= v1) 1.0 else 100.0
        var pv = 0.0; var pa = 0.0; var cum = 0.0
        val prices = parsed.map { it.price }
        val rows = parsed.mapIndexed { i, r ->
            val vol = max(0.0, r.v - pv) * shares / 100
            val amt = max(0.0, r.a - pa)
            pv = r.v; pa = r.a; cum += r.price
            val s3 = max(0, i - 2)
            MinuteRow(r.time, r.price, cum / (i + 1), prices.subList(s3, i + 1).average(), vol, amt)
        }
        val prev = qnum(q, 4) ?: rows.first().price
        return TencentMinute(tencentStock(code, q, date), date, prev, rows,
            if (shares == 1.0) "腾讯分时累计量是股，已换算成手" else "腾讯分时累计量是手")
    }

    /** 网页 mergeDirectMarketPayload（分时）：同一天才合并；行情字段用腾讯的，情绪线等保留服务器的 */
    fun mergeMinuteData(server: MinuteData, t: TencentMinute): MinuteData {
        if (server.date.isNotBlank() && t.date.isNotBlank() && server.date != t.date) return server
        if (server.stock.code.isNotBlank() && t.stock.code != server.stock.code) return server
        val byTime = server.rows.associateBy { it.time }
        val rows = t.rows.map { d ->
            val s = byTime[d.time]
            s?.copy(price = d.price, avg = d.avg, threeAvg = d.threeAvg, volume = d.volume, amount = d.amount)
                ?: d
        }
        return server.copy(
            stock = mergeStock(server.stock, t.stock), date = t.date, previousClose = t.previousClose,
            rows = rows, directActiveVolume = false,
            directNote = "已合并腾讯分时 ${t.rows.size} 分钟；${t.unitNote}",
        )
    }

    // ------------------------------------------------------------------ 「正在生成」

    /**
     * 服务器还在生成数据时回 HTTP 202：
     * {"code":202,"msg":"数据正在后台生成","result":{"state":"generating","retry_after_ms":400}}
     * 网页（js/core/server-generated-read.js）按 retry_after_ms 等一会儿再取，等待时间限制在 100~2000 毫秒。
     * 返回 null 表示不是「正在生成」。
     */
    fun generatingDelayMs(status: Int, body: String): Long? {
        val o = runCatching { JSONObject(body) }.getOrNull()
        val r = o?.optJSONObject("result")
        val generating = (status == 202 || o?.optInt("code") == 202) && (r == null || r.optString("state", "generating") == "generating")
        if (!generating) return null
        val ms = r?.optLong("retry_after_ms", 400L)?.takeIf { it > 0 } ?: 400L
        return ms.coerceIn(100L, 2000L)
    }
}
