package com.gushiin.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * 2.2.3：帖子里插的股票（qe-card）的小图数据。网页 plugins.js 的 quote_embed 向 data-endpoint（/quote_embed_data）要：
 *   GET /quote_embed_data?code=301226&period=minute|day
 *   → {ok, code, market, period, date, name, quote:{price, prev_close, change, pct, high, low, time…},
 *      points:[["09:30", 价, 均价, 量]…]（分时） 或 candles:[["2026-10-12", 开, 收, 高, 低, 量]…]（日线）}
 * 缓存时间照网页 data-ttl-*：分时盘中 30 秒、盘后 300 秒；日线盘中 120 秒、盘后 1800 秒。
 */
object QuoteChart {
    data class Quote(val name: String, val price: Double?, val prevClose: Double?, val change: Double?, val pct: Double?, val time: String?)
    data class Point(val time: String, val price: Double, val avg: Double?, val vol: Double)
    data class Candle(val date: String, val open: Double, val close: Double, val high: Double, val low: Double, val vol: Double)
    data class Data(val code: String, val name: String, val day: Boolean, val date: String?, val quote: Quote?,
                    val points: List<Point>, val candles: List<Candle>)

    sealed class Result {
        data class Ok(val data: Data) : Result()
        data class Fail(val message: String) : Result()
    }

    private fun d(a: JSONArray, i: Int): Double? = if (i < a.length() && !a.isNull(i)) a.optDouble(i).takeIf { !it.isNaN() } else null
    private fun od(o: JSONObject?, k: String): Double? = if (o == null || !o.has(k) || o.isNull(k)) null else o.optDouble(k).takeIf { !it.isNaN() }

    fun parse(body: String): Result {
        val j = runCatching { JSONObject(body.trim()) }.getOrNull() ?: return Result.Fail("行情加载失败")
        if (!ChatSend.jsTruthy(j.opt("ok"))) return Result.Fail(j.optString("message").ifBlank { j.optString("error") }.ifBlank { "行情加载失败" })
        val q = j.optJSONObject("quote")
        val quote = q?.let { Quote(it.optString("name").ifBlank { j.optString("name") }, od(it, "price"), od(it, "prev_close"), od(it, "change"), od(it, "pct"), it.optString("time").ifBlank { null }) }
        val points = ArrayList<Point>()
        j.optJSONArray("points")?.let { arr ->
            for (i in 0 until arr.length()) {
                val a = arr.optJSONArray(i) ?: continue
                val p = d(a, 1) ?: continue
                points += Point(a.optString(0), p, d(a, 2), d(a, 3) ?: 0.0)
            }
        }
        val candles = ArrayList<Candle>()
        j.optJSONArray("candles")?.let { arr ->
            for (i in 0 until arr.length()) {
                val a = arr.optJSONArray(i) ?: continue
                val o = d(a, 1) ?: continue; val c = d(a, 2) ?: continue; val h = d(a, 3) ?: continue; val l = d(a, 4) ?: continue
                candles += Candle(a.optString(0), o, c, h, l, d(a, 5) ?: 0.0)
            }
        }
        val day = j.optString("period") == "day" || (candles.isNotEmpty() && points.isEmpty())
        if (points.isEmpty() && candles.isEmpty()) return Result.Fail("暂无行情数据")
        return Result.Ok(Data(j.optString("code"), j.optString("name").ifBlank { quote?.name ?: "" }, day, j.optString("date").ifBlank { null }, quote, points, candles))
    }

    /** 网页 niceRange：上下留白前先把区间撑开，一字板也能画 */
    fun niceRange(lo: Double, hi: Double): Pair<Double, Double> {
        if (!lo.isFinite() || !hi.isFinite()) return 0.0 to 1.0
        if (hi - lo < 1e-9) { val p = maxOf(kotlin.math.abs(hi) * 0.01, 0.01); return (lo - p) to (hi + p) }
        return lo to hi
    }

    fun movingAverage(v: List<Double>, n: Int): List<Double?> {
        var sum = 0.0
        return v.indices.map { i -> sum += v[i]; if (i >= n) sum -= v[i - n]; if (i >= n - 1) sum / n else null }
    }

    /** 成交量照网页按 90 分位封顶：max(p90 * 1.6, 1) */
    fun volScale(vols: List<Double>): Double {
        val v = vols.filter { it > 0 }.sorted()
        val p90 = if (v.isEmpty()) 0.0 else v[((v.size - 1) * 0.9).toInt()]
        return maxOf(p90 * 1.6, 1.0)
    }

    private data class Entry(val r: Result, val at: Long)
    private val cache = ConcurrentHashMap<String, Entry>()

    fun cached(code: String, day: Boolean): Result? = cache["$code|$day"]?.r

    /** 盘中（工作日 9:15–15:05）缓存短，盘后长，照网页 data-ttl-* */
    fun ttlMs(day: Boolean, now: java.util.Calendar = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("Asia/Shanghai"))): Long {
        val dow = now.get(java.util.Calendar.DAY_OF_WEEK)
        val m = now.get(java.util.Calendar.HOUR_OF_DAY) * 60 + now.get(java.util.Calendar.MINUTE)
        val live = dow != java.util.Calendar.SATURDAY && dow != java.util.Calendar.SUNDAY && m in (9 * 60 + 15)..(15 * 60 + 5)
        return 1000L * if (day) (if (live) 120 else 1800) else (if (live) 30 else 300)
    }

    suspend fun get(code: String, day: Boolean, force: Boolean = false): Result = withContext(Dispatchers.IO) {
        val key = "$code|$day"
        cache[key]?.let { if (!force && System.currentTimeMillis() - it.at < ttlMs(day) && it.r is Result.Ok) return@withContext it.r }
        val url = "${Api.BASE}/quote_embed_data?code=${java.net.URLEncoder.encode(code, "UTF-8")}&period=${if (day) "day" else "minute"}"
        val r = runCatching {
            Api.client.newCall(Request.Builder().url(url).header("X-Requested-With", "XMLHttpRequest").header("Accept", "application/json")
                .header("Referer", Api.BASE + "/").build()).execute().use { parse(it.body?.string() ?: "") }
        }.getOrElse { Result.Fail("行情加载失败") }
        if (r is Result.Ok || cache[key] == null) cache[key] = Entry(r, System.currentTimeMillis())
        (cache[key]?.r as? Result.Ok)?.takeIf { r is Result.Fail } ?: r
    }
}
