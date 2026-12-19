package com.gushiin.app.chart

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.floor
import kotlin.math.roundToInt

/** 网页 chart-native-utils.js 里的常量和小工具 */
object ChartStyle {
    val GRID = css("#e3e5e8"); val TEXT = css("#70757b")
    val UP = css("#e53446"); val DOWN = css("#00a868")
    val BLUE = css("#1684e8"); val PURPLE = css("#8a5cf6"); val GOLD = css("#d4a600")
    val ORANGE = css("#f59a23"); val CYAN = css("#20c7c9")

    /** 网页 MA_COLORS */
    fun maColor(p: Int) = when (p) { 5 -> css("#ff91b6"); 10 -> css("#00c8e5"); 20 -> css("#2b6cff"); 30 -> css("#86c900"); 60 -> css("#d95f9f"); else -> css("#888888") }

    /** 网页 money() */
    fun money(v: Double?): String {
        val n = v ?: 0.0
        return when {
            abs(n) >= 1e8 -> (n / 1e8).fixed(2) + "亿"
            abs(n) >= 1e4 -> (n / 1e4).fixed(1) + "万"
            else -> n.fixed(0)
        }
    }

    fun f(v: Double?, n: Int = 2) = if (v == null || !v.isFinite()) "--" else v.fixed(n)

    fun signedPct(v: Double?) = if (v == null || !v.isFinite()) "--" else (if (v > 0) "+" else "") + v.fixed(2) + "%"

    /** 网页 dailyColumnCenter */
    fun columnCenter(width: Float, count: Int, i: Int, l: Float = 48f, r: Float = 12f) = l + (i + .5f) * (width - l - r) / max(1, count)

    /** 网页 nativeMinuteIndex：一天 241 个分时位置 */
    fun minuteIndex(time: String): Int {
        val p = time.split(':'); val h = p.getOrNull(0)?.toIntOrNull() ?: 0; val m = p.getOrNull(1)?.toIntOrNull() ?: 0
        return when (h) { 9 -> m - 30; 10 -> 30 + m; 11 -> 90 + min(m, 30); 13 -> 121 + max(0, m - 1); 14 -> 180 + m; 15 -> 240; else -> if (h < 9) 0 else 240 }
    }
}

/** 网页 canvasTheme 和 drawNativeDaily 里的 theme 合在一起 */
class ChartTheme(val dark: Boolean) {
    val bg = if (dark) css("#15191e") else css("#ffffff")
    val grid = if (dark) css("#343b44") else ChartStyle.GRID           // 日线价格区
    val capGrid = if (dark) css("#343b44") else css("#d8dde3")          // canvasTheme.grid
    val gridStrong = if (dark) css("#46515d") else css("#aeb4ba")
    val text = if (dark) css("#aeb6bf") else css("#777777")            // 日线价格区
    val capText = if (dark) css("#aeb6bf") else css("#59616a")          // canvasTheme.text
    val textStrong = if (dark) css("#dce2e8") else css("#30363d")
    val neutral = if (dark) css("#aeb6bf") else css("#aaaaaa")
    val gold = if (dark) css("#ffe500") else css("#9a7800")
    val marker = if (dark) css("#eeeeee") else css("#444444")
}

/** 网页 chart-daily-layout.js */
data class DailyLayout(val width: Float, val priceHeight: Float, val capitalTop: Float, val capitalHeight: Float, val height: Float) {
    companion object {
        fun of(width: Float, hasCapital: Boolean): DailyLayout {
            val w = max(300f, width)
            val ph = (w * .30f).coerceIn(310f, 420f).roundToInt().toFloat()
            val overlap = if (hasCapital) min(96f, (ph - 46f) * .28f).roundToInt().toFloat() else 0f
            val ch = if (hasCapital) 200f else 0f
            val top = ph - overlap
            return DailyLayout(w, ph, top, ch, top + ch)
        }
    }
}

/**
 * 日线画法，逐行对应网页 chart-native-main.js 的 drawNativeDaily 和 chart-native-panels.js 的 drawCapital。
 * rows 是当前显示的那一段（网页默认是最近 4 个自然月）。
 */
object DailyRenderer {
    const val PAD_L = 48f; const val PAD_R = 12f; const val PAD_T = 22f; const val PAD_B = 24f
    val MA_PERIODS = intArrayOf(5, 10, 30)

    class Scale(val hi: Double, val lo: Double, val top: Float, val h: Float) {
        fun y(v: Double) = (top + (hi - v) * h / (hi - lo)).toFloat()
        fun value(y: Float) = hi - (y - top) * (hi - lo) / h
    }

    /** 网页 movingAverages：优先用行里的 maN，没有就按收盘价算 */
    fun movingAverage(rows: List<DayRow>, period: Int): List<Double?> {
        val closes = rows.map { it.close }
        return rows.mapIndexed { i, r ->
            r.ma(period)?.takeIf { it.isFinite() } ?: run {
                if (i < period - 1) null else {
                    var sum = 0.0; var n = 0
                    for (j in i - period + 1..i) { val c = closes[j]; if (c.isFinite()) { sum += c; n++ } }
                    if (n == period) sum / period else null
                }
            }
        }
    }

    fun scale(rows: List<DayRow>, averages: List<List<Double?>>, layout: DailyLayout): Scale {
        val prices = ArrayList<Double>()
        rows.forEach { prices += it.low; prices += it.high }
        averages.forEach { a -> a.forEach { v -> if (v != null && v.isFinite()) prices += v } }
        var hi = prices.maxOrNull() ?: 1.0; var lo = prices.minOrNull() ?: 0.0
        val gap = max((hi - lo) * .06, .02)
        hi += gap; lo -= gap
        return Scale(hi, lo, PAD_T, layout.priceHeight - PAD_T - PAD_B)
    }

    /** 网页 limitRate / isDailyLimitUp */
    fun limitRate(code: String, name: String) = when {
        name.uppercase().contains("ST") -> .05
        Regex("^(30|68)").containsMatchIn(code) -> .20
        Regex("^(4|8)").containsMatchIn(code) -> .30
        else -> .10
    }

    fun isLimitUp(stock: StockInfo, r: DayRow): Boolean {
        val pct = r.changePct ?: return false
        return pct >= limitRate(stock.code, stock.name) * 100 - .1
    }

    /** 网页 dailyPowerLevel */
    fun powerLevel(r: DayRow): Double? {
        if (r.powerFlag == false) return null
        if (r.powerFlag == true) return r.powerLevel ?: r.power ?: 0.0
        r.powerLevel?.let { return it }
        val p = r.power ?: return null
        return if (p > 0) p else null
    }

    class Box(val x: Float, val y: Float, val w: Float, val h: Float)

    /** 网页 dailyMarkerLayout：小旗锚点 (44/60, 82/83)，箭头锚点 (28/41, 28/41) */
    fun markerLayout(cw: Float, cx: Float, highY: Float): Pair<Box, Box> {
        val nomW = cw * 6; val nomH = cw * 4 * 83f / 60f
        val fw = nomW * .5f; val fh = nomH * .5f
        val flag = Box(cx - fw * 44f / 60f, highY + 3 - fh * 82f / 83f, fw, fh)
        val s = nomW * .3f
        val arrow = Box(cx - s * 28f / 41f, highY - s * 28f / 41f, s, s)
        return flag to arrow
    }

    data class Label(val text: String, val color: Int, val side: Int)

    fun labels(r: DayRow, t: ChartTheme) = buildList {
        if (r.sell) add(Label("卖", ChartStyle.DOWN, -1))
        if (r.buy) add(Label("买", ChartStyle.UP, 1))
        if (r.boom2) add(Label("2炮", t.gold, -1))
        if (r.fiveStarBuy) add(Label("★", t.gold, 1))
    }

    fun draw(g: Gfx, data: DailyData, rows: List<DayRow>, layout: DailyLayout, dark: Boolean) {
        val t = ChartTheme(dark)
        val n = rows.size
        val w = layout.width - PAD_L - PAD_R
        val h = layout.priceHeight - PAD_T - PAD_B
        val step = w / max(1, n)
        val cw = max(1f, min(9f, step * .62f))
        fun x(i: Int) = ChartStyle.columnCenter(layout.width, n, i, PAD_L, PAD_R)
        val averages = MA_PERIODS.map { movingAverage(rows, it) }
        val sc = scale(rows, averages, layout)
        val y = sc::y

        g.fillRect(0f, 0f, layout.width, layout.height, t.bg)
        if (n == 0) return

        // 网格和价格刻度：6 条虚线
        for (i in 0..5) {
            val yy = PAD_T + i * h / 5
            g.line(PAD_L, yy, layout.width - PAD_R, yy, t.grid, 1f, floatArrayOf(3f, 4f))
            g.text((sc.hi - i * (sc.hi - sc.lo) / 5).fixed(2), PAD_L - 5, yy + 4, t.text, 10f, Align.RIGHT)
        }

        // 支撑压力线（price_bands）
        g.save(); g.clipRect(PAD_L, PAD_T, PAD_L + w, PAD_T + h)
        val idx = rows.withIndex().associate { it.value.date to it.index }
        for (b in data.priceBands) {
            val i = idx[b.date] ?: continue
            if (i <= 0 || !b.price.isFinite() || b.width <= 0) continue
            val start = if (b.kind == "ma3-peak") x(i) - cw else x(i) - cw / 2 - (if (b.age < 14) 20 else 0)
            g.save(); g.setAlpha(b.opacity.toFloat())
            g.line(max(PAD_L, start), y(b.price), PAD_L + w, y(b.price), css(b.color), b.width.toFloat(), b.dash, 1f, roundCap = false)
            g.restore()
        }
        g.restore()

        // 均线和左上角数值
        MA_PERIODS.forEachIndexed { k, p ->
            val vals = averages[k]
            g.polyline(vals.mapIndexed { i, v -> v?.let { Pt(x(i), y(it)) } }, ChartStyle.maColor(p), 1.5f)
            val last = vals.lastOrNull { it != null && it.isFinite() }
            if (last != null) g.text("MA$p:${last.fixed(2)}", PAD_L + 5 + k * 96, 14f, ChartStyle.maColor(p), 10f, Align.LEFT, bold = true)
        }

        // K 线
        rows.forEachIndexed { i, r ->
            val px = x(i)
            val up = r.close > r.open
            val limitUp = isLimitUp(data.stock, r)
            val color = if (up) ChartStyle.UP else if (r.close < r.open) ChartStyle.DOWN else t.neutral
            val bodyColor = if (r.volumeHighlight) css("#f0b90b") else if (limitUp) css("#ff4b4f") else color
            val top = min(y(r.open), y(r.close)); val bottom = max(y(r.open), y(r.close))
            if (r.upperShadowHighlight) g.line(px, y(r.high), px, top, if (dark) css("#00ffff") else css("#008fa8"), 2f)
            else g.line(px, y(r.high), px, top, color, 1.15f)
            if (r.lowerShadowHighlight) g.line(px, bottom, px, y(r.low), if (dark) css("#ffff00") else css("#b58b00"), 1.5f)
            else g.line(px, bottom, px, y(r.low), color, 1.15f)
            val bh = max(1.5f, bottom - top)
            if (!up || limitUp || r.volumeHighlight) g.fillRect(px - cw / 2, top, cw, bh, bodyColor)
            g.strokeRect(px - cw / 2, top, cw, bh, bodyColor, 1.15f)
        }

        // 买卖等文字标注、强资金小旗、强势启动箭头
        rows.forEachIndexed { i, r ->
            val px = x(i)
            var a = 0; var b = 0
            val fs = min(14f, max(11f, step * .8f))
            for (l in labels(r, t)) {
                val yy = if (l.side < 0) max(13f, y(r.high) - 7 - (a++) * 16) else min(PAD_T + h + PAD_B - 7, y(r.low) + 15 + (b++) * 16)
                g.text(l.text, px, yy, l.color, fs, Align.CENTER, bold = true)
            }
            val (flag, arrow) = markerLayout(cw, px, y(r.high))
            val power = powerLevel(r)
            if (power != null) {
                val superPower = power >= 2
                val label = if (superPower) "超强资金" else "强资金"
                val size = max(8f, min(12f, step * .55f))
                g.image(Marker.FLAG, flag.x, flag.y, flag.w, flag.h)
                // 2.1.17：最右边的「超强资金」会被画布右边裁掉，放不下时往左排
                val lx = labelX(if (superPower) flag.x - flag.w / 9 else flag.x, g.measure(label, size, true), layout.width)
                g.text(label, lx, flag.y + flag.h / 17,
                    if (superPower) (if (dark) t.gold else css("#c4a300")) else t.marker, size, Align.LEFT, bold = true)
            }
            if (r.strongStart) g.image(Marker.STRONG_START, arrow.x, arrow.y, arrow.w, arrow.h)
        }

        if (layout.capitalHeight > 0) drawCapital(g, data, rows, layout, t)
        drawMask(g, data, rows, layout)
    }

    /** 小旗文字的起点：右边放不下就往左挪，贴着画布右边留 2 像素；也不越过左边 */
    fun labelX(x: Float, textWidth: Float, canvasWidth: Float): Float =
        if (x + textWidth <= canvasWidth - 2f) x else max(0f, canvasWidth - 2f - textWidth)

    /** 主力资金图（网页 drawCapital），叠在 K 线区下半部分 */
    fun drawCapital(g: Gfx, data: DailyData, rows: List<DayRow>, layout: DailyLayout, t: ChartTheme) {
        val top = layout.capitalTop; val height = layout.capitalHeight
        val pl = 48f; val pr = 12f; val pt = top + 8; val pb = 30f
        val w = layout.width - pl - pr
        val n = rows.size
        val step = w / max(1, n)
        fun x(i: Int) = pl + (i + .5f) * step
        val caps = rows.map { it.capital }
        var mx = max(data.maxCapitalYi, .01)
        var maxNeg = 0.0
        caps.forEach { c ->
            if (c == null) return@forEach
            c.buyYi?.let { mx = max(mx, it) }; c.sellYi?.let { mx = max(mx, it) }
            val d = (c.sellYi ?: 0.0) - (c.buyYi ?: 0.0); if (d > 0) maxNeg = max(maxNeg, d)
        }
        val span = min(160.0, max(1.0, (top + height - pt - pb - 4) / (1 + maxNeg / mx))).toFloat()
        val zero = pt + 2 + span
        val k = span / mx
        fun y(v: Double) = (zero - max(v, 0.0) * k).toFloat()

        g.fillRect(pl, top, w, height - pb, if (t.dark) css("rgba(210,220,235,.045)") else css("rgba(100,115,130,.045)"))
        for (i in 0..7) {
            val gx = pl + i * w / 7
            g.line(gx, top, gx, top + height, t.capGrid, 1.15f, floatArrayOf(3f, 5f))
        }
        val strongY = max(pt, zero - 20)
        g.line(pl, strongY, layout.width - pr, strongY, css("#20c7c9"), 1.15f)
        g.text("主力资金强弱分界线", pl + 4, max(15f, zero - 27), t.textStrong, 12f, Align.LEFT, bold = true)
        g.line(pl, zero, layout.width - pr, zero, t.gridStrong, 1.15f)

        caps.forEachIndexed { i, c ->
            if (c == null) return@forEachIndexed
            val delta = (c.buyYi ?: 0.0) - (c.sellYi ?: 0.0)
            val dy = (zero - delta * k).toFloat()
            val bt = min(zero, dy); val bh = max(2.6f, abs(dy - zero))
            g.fillRect(x(i) - max(1.2f, step * .37f), bt, max(1.2f, step * .74f), bh, if (delta >= 0) css("#f4d20b") else css("#0da8f2"))
        }
        val buyC = css("#ff4f55"); val sellC = css("#27d94f")
        g.polyline(caps.mapIndexed { i, c -> c?.buyYi?.let { Pt(x(i), y(it)) } }, buyC, 1.15f)
        g.polyline(caps.mapIndexed { i, c -> c?.sellYi?.let { Pt(x(i), y(it)) } }, sellC, 1.15f)
        caps.forEachIndexed { i, c ->
            if (c == null) return@forEachIndexed
            c.buyYi?.let { g.fillCircle(x(i), y(it), 2.55f, buyC); g.strokeCircle(x(i), y(it), 2.55f, t.bg, 1f) }
            c.sellYi?.let { g.fillCircle(x(i), y(it), 2.55f, sellC); g.strokeCircle(x(i), y(it), 2.55f, t.bg, 1f) }
        }
        // 最近 45 天主卖最少的那天
        minSellIndex(rows)?.let { i ->
            val px = x(i); val py = y(caps[i]!!.sellYi!!)
            g.polyline(circle(px, py, 11f), css("#f4d20b"), 1.5f, floatArrayOf(3f, 3f))
            g.fillCircle(px, py, 7f, css("#e23ef3")); g.strokeCircle(px, py, 7f, css("#ffffff"), 1.35f)
            g.line(px + 8, py, layout.width - pr, py, css("#e23ef3"), 1.1f, floatArrayOf(3f, 3f))
        }
        // 底部月份
        var lastMonth = ""
        rows.forEachIndexed { i, r ->
            val m = r.date.take(7)
            if (m == lastMonth) return@forEachIndexed
            lastMonth = m
            val label = if (layout.width < 600) (if (i == 0) r.date.substring(5).replace('-', '/') else r.date.substring(5, 7) + "月") else m.replace('-', '/')
            g.text(label, x(i), top + height - 6, t.capText, 10f, if (i == 0) Align.LEFT else Align.CENTER, bold = true)
        }
    }

    private fun circle(cx: Float, cy: Float, r: Float): List<Pt?> = (0..48).map { k ->
        val a = k * Math.PI * 2 / 48; Pt(cx + (r * Math.cos(a)).toFloat(), cy + (r * Math.sin(a)).toFloat())
    }

    /** 网页：最后 45 根里主卖有值、最小的第一天 */
    fun minSellIndex(rows: List<DayRow>): Int? {
        var best: Int? = null
        for (i in max(0, rows.size - 45) until rows.size) {
            val s = rows[i].capital?.sellYi ?: continue
            if (best == null || s < rows[best].capital!!.sellYi!!) best = i
        }
        return best
    }

    /** 不是会员时最近几天资金的遮罩（网页 capitalMaskRange + direct-daily-permission-mask） */
    fun maskRange(data: DailyData, rows: List<DayRow>): IntRange? {
        if (data.dailyCapital || data.capitalRestrictedDates.isEmpty()) return null
        val ids = rows.indices.filter { rows[it].date in data.capitalRestrictedDates }
        if (ids.isEmpty()) return null
        return ids.min()..ids.max()
    }

    fun drawMask(g: Gfx, data: DailyData, rows: List<DayRow>, layout: DailyLayout) {
        val r = maskRange(data, rows) ?: return
        val slot = (layout.width - PAD_L - PAD_R) / max(1, rows.size)
        val left = PAD_L + r.first * slot; val width = (r.last - r.first + 1) * slot
        val top = layout.priceHeight; val h = layout.height - layout.priceHeight - 26
        if (h <= 0) return
        g.fillRoundRect(left, top, width, h, 4f, css("rgba(42,48,54,.94)"))
        g.strokeRoundRect(left + .5f, top + .5f, width - 1, h - 1, 4f, css("#59636d"), 1f)
        drawWrapped(g, "会员查看最新数据", left + 4, top + 4, width - 8, h - 8, css("#c3c9cf"), 13f)
    }

    /** CSS 居中、overflow-wrap:anywhere 的文字 */
    fun drawWrapped(g: Gfx, s: String, x: Float, y: Float, w: Float, h: Float, color: Int, size: Float) {
        val lines = ArrayList<String>(); var cur = ""
        for (ch in s) { if (cur.isNotEmpty() && g.measure(cur + ch, size, true) > w) { lines += cur; cur = "" }; cur += ch }
        if (cur.isNotEmpty()) lines += cur
        val lh = size * 1.35f
        val total = lh * lines.size
        var yy = y + (h - total) / 2 + lh / 2 + size * .36f
        g.save(); g.clipRect(x, y, x + w, y + h)
        for (l in lines) { g.text(l, x + w / 2, yy, color, size, Align.CENTER, bold = true); yy += lh }
        g.restore()
    }

    // ------------------------------------------------------------------ 点按（网页 chart-renderer.js）

    fun hoverIndex(px: Float, width: Float, n: Int): Int {
        if (n <= 0) return -1
        val ratio = ((px - PAD_L) / (width - PAD_L - PAD_R)).coerceIn(0f, 1f)
        return min(n - 1, floor(ratio * n).toInt())
    }

    /** 网页日线点按时上方那一行字（chart-renderer.js hoverText） */
    fun hoverText(r: DayRow): String {
        val f = ChartStyle::f
        val sb = StringBuilder("${r.date} 开 ${f(r.open, 2)} 高 ${f(r.high, 2)} 低 ${f(r.low, 2)} 收 ${f(r.close, 2)} 涨幅 ${ChartStyle.signedPct(r.changePct)} 额 ${ChartStyle.money(r.amount)}")
        r.capital?.let { c ->
            val net = if (c.buyYi != null && c.sellYi != null) c.buyYi - c.sellYi else null
            sb.append(" 主买 ${f(c.buyYi, 2)}亿 主卖 ${f(c.sellYi, 2)}亿 净额 ${f(net, 2)}亿")
        }
        return sb.toString()
    }

    /** 长按十字光标：网页只有竖的虚线；App 再加一条横线和左侧价格标签 */
    fun drawCrosshair(g: Gfx, data: DailyData, rows: List<DayRow>, layout: DailyLayout, i: Int, fingerY: Float?, dark: Boolean) {
        if (i !in rows.indices) return
        val weak = if (dark) css("#7d8590") else css("#9aa0a6")
        val cx = ChartStyle.columnCenter(layout.width, rows.size, i, PAD_L, PAD_R)
        g.line(cx, 8f, cx, layout.height - 32, weak, 1f, floatArrayOf(4f, 3f), roundCap = false)
        val y = fingerY ?: return
        if (y < PAD_T || y > layout.priceHeight - PAD_B) return
        val sc = scale(rows, MA_PERIODS.map { movingAverage(rows, it) }, layout)
        g.line(PAD_L, y, layout.width - PAD_R, y, weak, 1f, floatArrayOf(4f, 3f), roundCap = false)
        val label = sc.value(y).fixed(2)
        val tw = g.measure(label, 10f) + 8
        g.fillRoundRect(PAD_L - tw - 1, y - 8, tw, 16f, 3f, if (dark) css("#46515d") else css("#5f666d"))
        g.text(label, PAD_L - 5, y + 3.5f, css("#ffffff"), 10f, Align.RIGHT)
    }
}
