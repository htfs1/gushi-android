package com.gushiin.app.data

import org.jsoup.nodes.Element

/**
 * 网站侧栏的 section.market-sentiment-card（「涨跌统计」「市场量能」「涨停表现」）。
 * 服务器直接生成，没有 JSON 接口：App 取 /market_flash 页面，把文字、柱高、比例、曲线坐标原样读出来。
 * 颜色规则照 plugins.css：is-up 红 #fb4b42，is-down 绿 #2fd05f，is-mid 橙 #ff9f0a，is-flat 灰。
 */
object MarketSentiment {
    /** 1 涨（红）、-1 跌（绿）、2 中（橙）、0 平（灰），null 没标 */
    fun toneOf(e: Element?): Int? {
        if (e == null) return null
        return when {
            e.hasClass("is-up") -> 1
            e.hasClass("is-down") -> -1
            e.hasClass("is-mid") -> 2
            e.hasClass("is-flat") -> 0
            else -> null
        }
    }

    data class Dist(val label: String, val count: Int, val tone: Int, val barPx: Float, val title: String)
    data class Metric(val label: String, val value: String, val tone: Int?, val level: String?, val levelTone: Int?, val title: String?)
    /** data-ms-points 的一项：[时间, 增减%, 描述, 横轴比例] */
    data class Point(val time: String, val ratio: Double, val detail: String?, val xr: Float?)

    data class Capacity(
        val date: String?,
        val label: String,
        val main: String,
        val extra: String?,
        val tone: Int?,
        /** svg viewBox 0 0 300 100 里的今日量能折线 */
        val line: List<Pair<Float, Float>>,
        /** 昨日总能量虚线的 y（同一坐标系） */
        val refY: Float?,
        val refLabel: String?,
        val axis: List<String>,
        val legend: List<String>,
        val points: List<Point>,
    )

    data class Limit(
        val title: String,
        val date: String?,
        val theme: String?,
        val top: List<Metric>,
        val rateLabel: String,
        val rates: List<Metric>,
        val extra: List<Metric>,
    )

    data class Card(
        val title: String,
        val mood: String?,
        val limitUp: String?,
        val limitDown: String?,
        val dist: List<Dist>,
        /** 涨、平、跌家数占比（%），网页 .ms-dist-split 的 width */
        val split: Triple<Float, Float, Float>?,
        val upTotal: String?,
        val downTotal: String?,
        val capacity: Capacity?,
        val limit: Limit?,
        val foot: String?,
    )

    private val barRe = Regex("--bar-height:\\s*([0-9.]+)px")
    private val widthRe = Regex("width:\\s*([0-9.]+)%")
    private val topRe = Regex("top:\\s*([0-9.]+)%")
    private val refPathRe = Regex("^M\\s*[0-9.]+[ ,]([0-9.]+)\\s*H")

    private fun txt(e: Element?) = e?.text()?.trim()?.ifEmpty { null }

    private fun metric(m: Element): Metric? {
        val label = txt(m.selectFirst("> span")) ?: return null
        val strong = m.selectFirst("strong") ?: return null
        val lv = strong.selectFirst(".ms-level, .ms-lvl")
        val value = strong.ownText().trim()
        return Metric(label, value, toneOf(strong), txt(lv), toneOf(lv) ?: lv?.let { toneOf(strong) }, strong.attr("title").ifBlank { null })
    }

    private fun points(s: String): List<Pair<Float, Float>> = s.trim().split(Regex("\\s+")).mapNotNull { p ->
        val i = p.indexOf(','); if (i <= 0) return@mapNotNull null
        val x = p.substring(0, i).toFloatOrNull() ?: return@mapNotNull null
        val y = p.substring(i + 1).toFloatOrNull() ?: return@mapNotNull null
        x to y
    }

    fun parsePoints(raw: String): List<Point> {
        val a = runCatching { org.json.JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val r = a.optJSONArray(i) ?: return@mapNotNull null
            val xr = r.opt(3).let { if (it is Number) it.toFloat() else null }
            Point(r.optString(0), r.optDouble(1, 0.0), r.optString(2).ifBlank { null }, xr)
        }
    }

    fun parse(html: String): Card? = parse(Parser.doc(html))

    fun parse(d: org.jsoup.nodes.Document): Card? {
        val c = d.selectFirst("section.market-sentiment-card, .market-sentiment-card") ?: return null
        val head = c.selectFirst("> .ms-head")
        val dist = c.select(".ms-dist-item").mapNotNull { it ->
            val count = txt(it.selectFirst(".ms-dist-count"))?.replace(",", "")?.toIntOrNull() ?: return@mapNotNull null
            Dist(txt(it.selectFirst(".ms-dist-label")) ?: "", count, toneOf(it) ?: -1,
                barRe.find(it.attr("style"))?.groupValues?.get(1)?.toFloatOrNull() ?: 2f, it.attr("title"))
        }
        fun w(sel: String) = c.selectFirst(sel)?.let { widthRe.find(it.attr("style"))?.groupValues?.get(1)?.toFloatOrNull() }
        val su = w(".ms-dist-split-up"); val sf = w(".ms-dist-split-flat"); val sd = w(".ms-dist-split-down")
        val total = c.selectFirst(".ms-total")

        val cap = c.selectFirst(".ms-capacity")?.let { cp ->
            val strong = cp.selectFirst(".ms-capacity-line strong")
            val svg = cp.selectFirst("svg.ms-chart")
            val ref = cp.selectFirst(".ms-chart-ref")
            val refY = svg?.selectFirst(".ms-chart-yesterday")?.attr("d")?.let { refPathRe.find(it.trim())?.groupValues?.get(1)?.toFloatOrNull() }
                ?: ref?.let { topRe.find(it.attr("style"))?.groupValues?.get(1)?.toFloatOrNull() }
            Capacity(
                date = txt(cp.selectFirst(".ms-head .ms-date")),
                label = txt(cp.selectFirst(".ms-cap-label")) ?: "量能预测",
                main = txt(cp.selectFirst(".ms-cap-main")) ?: strong?.text()?.trim() ?: "--",
                extra = txt(cp.selectFirst(".ms-cap-extra")),
                tone = toneOf(strong) ?: toneOf(cp),
                line = svg?.selectFirst("polyline")?.attr("points")?.let { points(it) } ?: emptyList(),
                refY = refY,
                refLabel = txt(ref),
                axis = cp.select(".ms-chart-axis > span").map { it.text().trim() },
                legend = cp.selectFirst(".ms-legend")?.textNodes()?.map { it.text().trim() }?.filter { it.isNotEmpty() } ?: emptyList(),
                points = parsePoints(cp.attr("data-ms-points")),
            )
        }

        val limitLine = c.selectFirst(".ms-limit-line")
        val metrics = c.selectFirst(".ms-limit-metrics")
        val limit = if (limitLine == null && metrics == null) null else Limit(
            title = txt(limitLine?.selectFirst("> span:not(.ms-date)")) ?: "涨停表现",
            date = txt(limitLine?.selectFirst(".ms-date")),
            theme = txt(limitLine?.selectFirst("strong")),
            top = metrics?.select(".ms-limit-top > .ms-metric")?.mapNotNull { metric(it) } ?: emptyList(),
            rateLabel = txt(metrics?.selectFirst(".ms-rate-label")) ?: "连板率",
            rates = metrics?.select(".ms-rate-value")?.mapNotNull { rv ->
                val s = rv.selectFirst("strong") ?: return@mapNotNull null
                val lv = s.selectFirst(".ms-lvl, .ms-level")
                Metric("", s.ownText().trim(), toneOf(s), txt(lv), toneOf(s), s.attr("title").ifBlank { null })
            } ?: emptyList(),
            extra = metrics?.select(".ms-limit-extra > .ms-metric")?.mapNotNull { metric(it) } ?: emptyList(),
        )

        return Card(
            title = txt(head?.selectFirst(".ms-title")) ?: "涨跌统计",
            mood = txt(head?.selectFirst(".ms-head-note")),
            limitUp = txt(c.selectFirst(".ms-limit-counts .ms-up")),
            limitDown = txt(c.selectFirst(".ms-limit-counts .ms-down")),
            dist = dist,
            split = if (su != null && sd != null) Triple(su, sf ?: 0f, sd) else null,
            upTotal = txt(total?.selectFirst(".ms-up")),
            downTotal = txt(total?.selectFirst(".ms-down")),
            capacity = cap,
            limit = limit,
            foot = txt(c.selectFirst(".ms-foot")),
        )
    }

    /** 网页长按提示：按横轴比例找最近的点；超过最后一点 0.02 就不显示 */
    fun pointAt(points: List<Point>, ratioX: Float): Int {
        if (points.isEmpty()) return -1
        fun xr(i: Int) = points[i].xr ?: (i.toFloat() / maxOf(1, points.size - 1))
        if (ratioX < 0f || ratioX > xr(points.size - 1) + 0.02f) return -1
        var best = 0; var bd = Float.MAX_VALUE
        for (i in points.indices) { val dd = kotlin.math.abs(xr(i) - ratioX); if (dd < bd) { bd = dd; best = i } }
        return best
    }

    /** 网页提示里没有描述时的写法：带符号的两位小数百分比 */
    fun detailOf(p: Point) = p.detail ?: ((if (p.ratio > 0) "+" else "") + String.format(java.util.Locale.US, "%.2f", p.ratio) + "%")
}
