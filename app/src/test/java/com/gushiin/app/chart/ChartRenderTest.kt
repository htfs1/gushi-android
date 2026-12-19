package com.gushiin.app.chart

import com.gushiin.app.data.Quant
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.math.abs

/**
 * 用网页当时拿到的同一份数据（chart-data + 腾讯日线/分时，抓自 i.gushi.in/chart.html，未登录）
 * 跑 App 的解析、合并、均线和视窗；渲染成 PNG 的对比在 tools/chart-render。
 */
class ChartRenderTest {
    private val codes = listOf("000001", "600519", "300750", "688585")
    private fun res(path: String) = javaClass.classLoader!!.getResource(path)!!.readText()

    private fun daily(code: String): DailyData {
        val r = Quant.result(res("quant/chart/$code/web_daily_200.json"))
        val server = ChartData.parseDaily(r)
        val t = ChartData.parseTencentDaily(JSONObject(res("quant/chart/$code/tx_daily.txt")), code, server.rows)
        val m = ChartData.mergeDailyData(server, t)
        return m.copy(rows = ChartData.fillMa(m.rows))
    }

    private fun minute(code: String): MinuteData {
        val r = Quant.result(res("quant/chart/$code/web_minute_200.json"))
        return ChartData.mergeMinuteData(ChartData.parseMinute(r), ChartData.parseTencentMinute(JSONObject(res("quant/chart/$code/tx_minute.txt")), code))
    }

    @Test fun dailyParsesAndMergesTencent() {
        for (c in codes) {
            val d = daily(c)
            assertTrue("$c rows", d.rows.size >= 100)
            assertEquals("$c 按日期升序、不重复", d.rows.map { it.date }.distinct().sorted(), d.rows.map { it.date })
            d.rows.forEach { assertTrue("$c ${it.date} 高低", it.high + 1e-9 >= maxOf(it.open, it.close) && it.low - 1e-9 <= minOf(it.open, it.close)) }
        }
    }

    /** 网站自己给的 MA5/10/30 和 App 用收盘价算的一致 */
    @Test fun movingAveragesMatchServer() {
        for (c in codes) {
            val server = ChartData.parseDaily(Quant.result(res("quant/chart/$c/web_daily_200.json"))).rows
            val recomputed = ChartData.fillMa(server.map { it.copy(ma5 = null, ma10 = null, ma30 = null) })
            var n = 0
            server.zip(recomputed).drop(30).forEach { (s, a) ->
                if (s.ma5 != null && a.ma5 != null) { assertEquals("$c ${s.date} MA5", s.ma5!!, a.ma5!!, .011); n++ }
                if (s.ma30 != null && a.ma30 != null) assertEquals("$c ${s.date} MA30", s.ma30!!, a.ma30!!, .011)
            }
            assertTrue("$c 比对了 MA", n > 20)
        }
    }

    /** 腾讯和网站都有的日子，开高低收一致（不复权） */
    @Test fun tencentOhlcMatchesServer() {
        for (c in codes) {
            val server = ChartData.parseDaily(Quant.result(res("quant/chart/$c/web_daily_200.json"))).rows.associateBy { it.date }
            val t = ChartData.parseTencentDaily(JSONObject(res("quant/chart/$c/tx_daily.txt")), c, server.values.toList())
            val merged = ChartData.mergeDaily(server.values.sortedBy { it.date }, t.rows)
            var n = 0
            for (r in merged) { val s = server[r.date] ?: continue; assertEquals("$c ${r.date} close", s.close, r.close, .006); n++ }
            assertTrue(n > 50)
        }
    }

    @Test fun defaultWindowIsFourMonthsLikeWeb() {
        for (c in codes) {
            val d = daily(c)
            val vp = DailyViewport.initial(d.rows)
            val first = d.rows[vp.start].date; val last = d.rows[vp.end].date
            assertEquals("$c 最后一根是最新", d.rows.last().date, last)
            val months = (last.substring(0, 4).toInt() * 12 + last.substring(5, 7).toInt()) - (first.substring(0, 4).toInt() * 12 + first.substring(5, 7).toInt())
            assertTrue("$c $first~$last", months in 3..4)
            assertTrue("$c ${vp.count} 根", vp.count in 70..95)
        }
    }

    @Test fun viewportZoomAndPanStayInBounds() {
        var v = DailyViewport(200, 118, 82)
        v = v.zoom(.1f, 1f); assertEquals(160, v.count); assertEquals(199, v.end)
        v = v.zoom(100f, .5f); assertEquals(DailyViewport.MIN_BARS, v.count)
        v = v.pan(10_000); assertEquals(0, v.start)
        v = v.pan(-10_000); assertEquals(199, v.end)
        val small = DailyViewport(12, 0, 12).zoom(.2f); assertEquals(12, small.count)
        val z = DailyViewport(200, 100, 80).zoom(2f, 0f); assertEquals(100, z.start)
    }

    @Test fun minuteParsesAndMerges() {
        for (c in codes) {
            val m = minute(c)
            assertTrue("$c minute rows ${m.rows.size}", m.rows.size >= 200)
            assertEquals("09:30", m.rows.first().time.let { if (it.length == 4) it.take(2) + ":" + it.drop(2) else it }.take(5))
            assertTrue(m.previousClose > 0)
        }
    }

    @Test fun generating202IsRetriedWithClampedDelay() = runBlocking {
        val bodies = ArrayDeque(listOf(
            202 to res("quant/chart/web_daily_202.json"),
            202 to """{"code":202,"msg":"数据正在后台生成","result":{"state":"generating","retry_after_ms":99999}}""",
            202 to """{"code":202,"result":{"retry_after_ms":5}}""",
            200 to res("quant/chart/000001/web_daily_200.json"),
        ))
        val waits = ArrayList<Long>()
        val oldF = Quant.fetcher; val oldS = Quant.sleeper
        try {
            Quant.fetcher = { _, _ -> bodies.removeFirst() }
            Quant.sleeper = { waits += it }
            val r = Quant.readGenerated("chart-data", "code" to "000001")
            assertTrue(r.optJSONArray("rows")!!.length() > 50)
            assertEquals(listOf(400L, 2000L, 100L), waits)
        } finally { Quant.fetcher = oldF; Quant.sleeper = oldS }
    }

    @Test fun generatingGivesUpAfterThirtySeconds() = runBlocking {
        val oldF = Quant.fetcher; val oldS = Quant.sleeper; val oldC = Quant.clock
        var t = 0L
        try {
            Quant.fetcher = { _, _ -> 202 to """{"code":202,"msg":"数据正在后台生成","result":{"retry_after_ms":2000}}""" }
            Quant.sleeper = { t += it }; Quant.clock = { t }
            val e = runCatching { Quant.readGenerated("chart-data") }.exceptionOrNull()
            assertNotNull(e); assertTrue(e!!.message!!.contains("正在后台生成"))
            assertTrue(t in 28_000..30_000)
        } finally { Quant.fetcher = oldF; Quant.sleeper = oldS; Quant.clock = oldC }
    }

    /** 科创板成交量统一成“手”：腾讯和网站重叠的日子量级一致 */
    @Test fun starMarketVolumeInLots() {
        val c = "688585"
        val server = ChartData.parseDaily(Quant.result(res("quant/chart/$c/web_daily_200.json"))).rows.associateBy { it.date }
        val t = ChartData.parseTencentDaily(JSONObject(res("quant/chart/$c/tx_daily.txt")), c, server.values.toList())
        var n = 0
        for (r in t.rows) { val s = server[r.date] ?: continue; if (s.volume <= 0) continue; val ratio = r.volume / s.volume; assertTrue("${r.date} ratio $ratio", ratio in .8..1.25); n++ }
        assertTrue(n > 10)
    }

    @Test fun hoverTextLikeWeb() {
        val d = daily("000001"); val r = d.rows.last()
        val s = DailyRenderer.hoverText(r)
        assertTrue(s, s.startsWith(r.date)); assertTrue(s, s.contains("开") && s.contains("收") && s.contains("涨幅"))
    }

}
