package com.gushiin.app.data

import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

/**
 * 「仓位控制」：网站侧栏 section.position-meter-card（plugins.js 里的 position_meter 插件）。
 * 服务器在首页 / 和快讯页的侧栏里直接生成卡片（访客也有），卡片上的 data-pm-url="/pm_data" 是页面脚本轮询的接口，
 * 返回 {ok, score, pct, chen, chen_text, label, date, time, stale, pending}。这个接口只认站内请求（要带 Referer）。
 * 2.2.4 起「炒作风向」(market_focus) 插件已从网站下线，行情页原来那张卡片的位置换成这张。
 */
object PositionMeter {
    data class Card(
        /** 建议仓位，比如「1 成」 */
        val chenText: String,
        val chen: Int?,
        /** 百分比 0..100 */
        val pct: Int,
        /** 风险档位文字，比如「高度谨慎」 */
        val label: String?,
        /** 交易日 2026-12-25 */
        val date: String?,
        /** 「09:29 更新」 */
        val time: String?,
        /** 0..5 的分值（网页阶梯用），没有时 null */
        val score: Double? = null,
        /** 接口说数据已过期 */
        val stale: Boolean = false,
        /** 当日值还没发布 */
        val pending: Boolean = false,
        /** 页面脚本轮询的接口，默认 /pm_data */
        val dataUrl: String = "/pm_data",
        /** 轮询间隔（秒），网页 data-pm-gap */
        val gapSec: Int? = null,
    )

    private fun pctOf(s: String?): Int? = s?.let { Regex("(\\d+(?:\\.\\d+)?)").find(it)?.groupValues?.get(1)?.toDoubleOrNull()?.toInt() }?.coerceIn(0, 100)

    fun parse(html: String): Card? = parse(Jsoup.parse(html).body())

    fun parse(root: Element): Card? {
        val e = root.selectFirst("[data-position-meter]") ?: root.selectFirst(".position-meter-card") ?: return null
        val chenText = e.selectFirst("[data-pm-chen]")?.text()?.trim().orEmpty()
        val pctText = e.selectFirst("[data-pm-pct]")?.text()?.trim()
        val barW = e.selectFirst("[data-pm-bar] i")?.attr("style")?.let { Regex("width\\s*:\\s*([\\d.]+)%").find(it)?.groupValues?.get(1) }
        val pct = pctOf(pctText) ?: pctOf(barW)
        if (chenText.isBlank() && pct == null) return null
        val date = e.selectFirst("[data-pm-date-short]")?.text()?.trim()?.takeIf { it.isNotBlank() }
            ?: e.selectFirst("[data-pm-date]")?.text()?.removePrefix("交易日")?.trim()?.takeIf { it.isNotBlank() }
        return Card(
            chenText = chenText.ifBlank { "${(pct ?: 0) / 10} 成" },
            chen = Regex("(\\d+)").find(chenText)?.groupValues?.get(1)?.toIntOrNull(),
            pct = pct ?: 0,
            label = e.selectFirst("[data-pm-label]")?.text()?.trim()?.takeIf { it.isNotBlank() },
            date = date,
            time = e.selectFirst("[data-pm-time]")?.text()?.trim()?.takeIf { it.isNotBlank() },
            dataUrl = e.attr("data-pm-url").ifBlank { "/pm_data" },
            gapSec = e.attr("data-pm-gap").toIntOrNull(),
        )
    }

    /** /pm_data 的回应合到页面卡片上：照网页脚本 paint()，接口给了哪项就换哪项；ok 不是 1 时返回 null */
    fun parseJson(body: String, base: Card? = null): Card? {
        val j = runCatching { JSONObject(body) }.getOrNull() ?: return null
        if (j.optInt("ok", 0) != 1 && !j.optBoolean("ok", false)) return null
        val pct = if (j.has("pct")) j.optDouble("pct").takeIf { !it.isNaN() }?.toInt()?.coerceIn(0, 100) else null
        val chen = if (j.has("chen")) j.optInt("chen") else null
        val chenText = j.optString("chen_text").ifBlank { null }
        if (base == null && chenText == null && pct == null) return null
        val b = base ?: Card(chenText = "", chen = null, pct = 0, label = null, date = null, time = null)
        val p = pct ?: b.pct
        return b.copy(
            chenText = chenText ?: b.chenText.ifBlank { "${chen ?: p / 10} 成" },
            chen = chen ?: b.chen,
            pct = p,
            label = j.optString("label").ifBlank { null } ?: b.label,
            date = j.optString("date").ifBlank { null } ?: b.date,
            time = j.optString("time").ifBlank { null } ?: b.time,
            score = if (j.has("score")) j.optDouble("score").takeIf { !it.isNaN() }?.coerceIn(0.0, 5.0) else b.score,
            stale = j.optInt("stale", 0) == 1,
            pending = j.optInt("pending", 0) == 1,
        )
    }
}
