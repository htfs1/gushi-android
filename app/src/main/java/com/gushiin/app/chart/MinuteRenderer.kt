package com.gushiin.app.chart

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** 分时图，逐行对应网页 chart-native-main.js 的 drawNativeMinute 和 minuteVolumeMarks */
object MinuteRenderer {
    const val HEIGHT = 390f
    const val PAD_L = 48f; const val PAD_R = 46f; const val PAD_T = 12f; const val PAD_B = 24f

    data class Mark(val time: String, val kind: String, val heightUnits: Double, val attackUnits: Double, val attack: Double)

    /** 网页 minuteVolumeMarks：主动买卖竖线 */
    fun volumeMarks(d: MinuteData): List<Mark> {
        val rows = d.rows
        val paid = d.minuteActiveVolume; val direct = d.directActiveVolume
        val delay = max(0.0, d.activeDelayMinutes)
        val show = paid || direct || delay > 0
        val threshold = max(d.activeThreshold ?: 0.0, 1.0)
        val guest = d.activeColumns.associateBy { it.time }
        return rows.mapIndexed { i, r ->
            val volume = max(0.0, r.volume)
            val previous = if (i > 0) rows[i - 1].price else d.previousClose
            val factor = if (i < 31) 1.755 else 1.49175
            val shares = volume * 100
            val activeBuy = r.price > previous && shares > threshold * 1.755
            val activeSell = r.price <= previous && shares > threshold * factor * .75
            val opening = i == 0 && r.time == "09:30"
            val g = guest[r.time]
            val kind = when {
                direct -> g?.kind ?: ""
                opening -> "opening-neutral"
                paid -> if (activeBuy) "active-buy" else if (activeSell) "active-sell" else ""
                else -> g?.kind ?: ""
            }
            val activeVolume = volume * (if (activeBuy) 1.55 else 1.0)
            val units = if (paid && !direct) (if (opening) volume else activeVolume) * 50 / threshold else max(0.0, g?.heightUnits ?: 0.0)
            Mark(r.time, if (show && r.time !in d.activeRestrictedTimes) kind else "", units,
                if (r.attack > 0) volume * 1.55 * 50 / threshold * .99 else 0.0, r.attack)
        }
    }

    class Scale(val prev: Double, val hi: Double, val lo: Double, val width: Float) {
        val w = width - PAD_L - PAD_R; val h = HEIGHT - PAD_T - PAD_B
        fun y(v: Double) = (PAD_T + (hi - v) * h / (hi - lo)).toFloat()
        fun x(time: String) = PAD_L + ChartStyle.minuteIndex(time) * w / 240
        fun value(yy: Float) = hi - (yy - PAD_T) * (hi - lo) / h
    }

    fun scale(d: MinuteData, width: Float): Scale {
        val prev = d.previousClose.takeIf { it != 0.0 && !it.isNaN() } ?: d.rows.firstOrNull()?.price?.takeIf { it != 0.0 } ?: 1.0
        var dev = .10
        d.rows.forEach { r -> dev = max(dev, abs((if (r.price != 0.0) r.price else prev) / prev - 1) + .015) }
        return Scale(prev, prev * (1 + dev), prev * (1 - dev), width)
    }

    private fun polygon(g: Gfx, pts: List<Pt>, color: Int, alpha: Float) {
        g.save(); g.setAlpha(alpha); g.fillPolygon(pts, color); g.restore()
    }

    fun draw(g: Gfx, d: MinuteData, width: Float, dark: Boolean) {
        val rows = d.rows
        val sc = scale(d, width)
        val w = sc.w; val h = sc.h; val prev = sc.prev
        val y = sc::y
        fun x(r: MinuteRow) = sc.x(r.time)
        val bg = if (dark) css("#15191e") else css("#ffffff")
        val grid = if (dark) css("#343b44") else ChartStyle.GRID
        val zero = if (dark) css("#aeb6bf") else css("#333333")
        val textC = if (dark) css("#aeb6bf") else css("#555555")
        val labelC = if (dark) css("#aeb6bf") else css("#777777")
        val average = if (dark) css("#ffff00") else css("#d9a400")

        g.fillRect(0f, 0f, width, HEIGHT, bg)
        for (i in 0..10) {
            val yy = PAD_T + i * h / 10
            val value = sc.hi - i * (sc.hi - sc.lo) / 10
            val pct = (value / prev - 1) * 100
            val c = when (i) { 5 -> css("#aeb4ba"); 3 -> css("#8c9196"); 8 -> css("#cc1a1a"); else -> grid }
            g.line(PAD_L, yy, width - PAD_R, yy, c, 1f, if (i == 5) floatArrayOf(6f, 5f) else floatArrayOf(3f, 4f))
            val tc = if (pct > 0) ChartStyle.UP else if (pct < 0) ChartStyle.DOWN else zero
            g.text(value.fixed(2), PAD_L - 5, yy + 4, tc, 10f, Align.RIGHT)
            g.text((if (pct > 0) "+" else "") + pct.fixed(2) + "%", width - PAD_R + 5, yy + 4, tc, 10f)
        }
        for (i in 0..6) {
            val xx = PAD_L + i * w / 6
            g.line(xx, PAD_T, xx, PAD_T + h, grid, 1f, floatArrayOf(3f, 4f))
        }

        // 价格和均价之间的红绿底色，以及偏离过大时的提示色
        val priceStep = max(d.priceStep?.takeIf { it != 0.0 && !it.isNaN() } ?: (prev * .02), 1e-9)
        for (i in 1 until rows.size) {
            val a = rows[i - 1]; val b = rows[i]
            val x1 = x(a); val x2 = x(b); val ap = y(a.price); val bp = y(b.price)
            val aAvg = a.avg; val bAvg = b.avg
            if (aAvg != null && bAvg != null) {
                val below = b.price <= bAvg
                polygon(g, listOf(Pt(x1, ap), Pt(x2, bp), Pt(x2, y(bAvg)), Pt(x1, y(aAvg))), if (below) css("#00c853") else css("#ff4c4c"), if (below) .50f else .35f)
            }
            if (bAvg == null) continue
            val down = bAvg - b.price; val up = b.price - bAvg
            if (down > priceStep) {
                val boundary = y(bAvg - priceStep)
                val strong = down > priceStep * 2
                polygon(g, if (strong) listOf(Pt(x2, bp), Pt(x2, boundary), Pt(x1, boundary), Pt(x1, ap)) else listOf(Pt(x2, bp), Pt(x2, boundary), Pt(x1, ap)),
                    if (strong) css("#ffff1a") else css("#f91717"), if (strong) .61f else 1f)
            }
            if (up > priceStep * 2) {
                val bpv = bAvg + priceStep * 1.8
                polygon(g, listOf(Pt(x2, bp), Pt(x2, y(bpv)), Pt(x1, y(min(bpv, a.price))), Pt(x1, ap)), css("#00c853"), if (up > priceStep * 3) .70f else .48f)
            }
        }
        // 情绪线
        for (i in 1 until rows.size) {
            val a = rows[i - 1]; val b = rows[i]
            val asp = a.sentimentPrice; val bsp = b.sentimentPrice; val am = a.sentimentMaPrice; val bm = b.sentimentMaPrice
            if (asp == null || bsp == null || am == null || bm == null) continue
            polygon(g, listOf(Pt(x(a), y(asp)), Pt(x(b), y(bsp)), Pt(x(b), y(bm)), Pt(x(a), y(am))), if (bsp >= bm) css("#fd6363") else css("#007aff"), .25f)
        }
        g.polyline(rows.filter { it.sentimentPrice != null }.map { Pt(x(it), y(it.sentimentPrice!!)) }, css("#f2ccd9"), .7f, floatArrayOf(3f, 3f))
        g.polyline(rows.filter { it.sentimentMaPrice != null }.map { Pt(x(it), y(it.sentimentMaPrice!!)) }, css("#ffffff"), 1f, floatArrayOf(5f, 4f))

        // 成交量竖线（主动买卖、开盘、攻击）
        val priceGrid = h / 10
        val marks = volumeMarks(d)
        rows.forEachIndexed { i, r ->
            val m = marks[i]
            if (m.kind == "active-buy" || m.kind == "active-sell" || m.kind == "opening-neutral") {
                val hh = min(h, max(0f, (priceGrid * m.heightUnits).toFloat()))
                val c = when (m.kind) { "active-buy" -> css("#d9a400"); "active-sell" -> css("#00a83b"); else -> css("#59636d") }
                g.line(x(r), PAD_T + h, x(r), PAD_T + h - hh, c, if (m.kind == "opening-neutral") 2.2f else if (i == 1) 2f else 1.6f)
            }
            if (m.attack > 0) {
                val hh = min(h, max(0f, (priceGrid * m.attackUnits).toFloat()))
                g.save(); g.setAlpha(if (m.attack == 1.0) .58f else .98f)
                g.line(x(r), PAD_T + h, x(r), PAD_T + h - hh, css("#ff0000"), if (m.attack == 1.0) 1.05f else 1.65f)
                g.restore()
            }
        }
        // 均价线和价格线
        g.polyline(rows.filter { (it.avg ?: 0.0) > 0 }.map { Pt(x(it), y(it.avg!!)) }, average, 1f)
        val strong = d.strongBase ?: 0.0; val weak = d.weakBase ?: 0.0
        // 网页画分界线时没重设线宽，沿用最后一段价格线的线宽
        var lastWidth = if (rows.size > 1) .85f else 1f
        for (i in 1 until rows.size) {
            val a = rows[i - 1]; val b = rows[i]
            val s = strong > 0 && b.price / strong > 1.097
            val q = weak > 0 && b.price / weak < .95
            g.line(x(a), y(a.price), x(b), y(b.price), if (s) css("#ff4b4f") else if (q) css("#19a8ff") else if (dark) textC else css("#62676d"), if (s || q) 1.3f else .85f)
            lastWidth = if (s || q) 1.3f else .85f
        }
        // 抓板时间
        d.hawkTimeline.filter { it.type.contains("首次出现") || it.type == "开始记录时已在榜" }.forEach { e ->
            val minute = e.at.substring(min(11, e.at.length), min(16, e.at.length))
            val time = e.at.substring(min(11, e.at.length), min(19, e.at.length))
            val row = rows.firstOrNull { it.time.take(5) == minute } ?: return@forEach
            val color = css("#e53935")
            val label = "抓板 $time"
            val px = x(row); val py = y(row.price)
            val boxY = max(PAD_T + 15, min(PAD_T + h - 10, py - 24))
            val boxX = max(PAD_L + 34, min(PAD_L + w - 34, px))
            g.line(px, py, px, boxY + 4, color, 1.2f, floatArrayOf(3f, 3f))
            g.fillCircle(px, py, 3.2f, color)
            val bw = max(45f, g.measure(label, 9f, true) + 16)
            g.fillRoundRect(boxX - bw / 2, boxY - 11, bw, 22f, 3f, color)
            g.text(label, boxX, boxY + 4, css("#ffffff"), 12f, Align.CENTER, bold = true)
        }
        // 主力比和流入流出
        d.funds?.let { f ->
            val net = f.netYi ?: 0.0
            val total = (f.inflowYi ?: 0.0) + (f.outflowYi ?: 0.0)
            val c = if (net < 0) css("#00a83b") else if (total > 0 && abs(net) > .15) css("#ff00ff") else css("#d2a900")
            val compact = width < 500
            g.text("${d.date}; 主力比${jsNum(f.mainRatio)}%", PAD_L + 6, PAD_T + 25, c, if (compact) 12f else 15f, Align.LEFT, true)
            val inflow = (f.inflowYi ?: 0.0).fixed(2); val cost = (f.cost ?: 0.0).fixed(2); val outflow = (f.outflowYi ?: 0.0).fixed(2)
            if (compact) {
                g.text("流入${inflow}亿_成本:$cost;", PAD_L + 6, PAD_T + 43, c, 10f, Align.LEFT, true)
                g.text("流出${outflow}亿;净入:${net.fixed(2)}亿;", PAD_L + 6, PAD_T + 59, c, 10f, Align.LEFT, true)
            } else g.text("流入${inflow}亿_成本:$cost;流出 ${outflow}亿;净入:${net.fixed(2)}亿;", PAD_L + 6, PAD_T + 46, c, 13f, Align.LEFT, true)
        }
        // 两条分界线和底线
        g.line(PAD_L, PAD_T + h * .30f, PAD_L + w, PAD_T + h * .30f, css("rgba(140,145,150,.82)"), lastWidth, floatArrayOf(4f, 4f))
        g.line(PAD_L, PAD_T + h * .80f, PAD_L + w, PAD_T + h * .80f, css("rgba(204,26,26,.82)"), lastWidth, floatArrayOf(4f, 4f))
        g.line(PAD_L, PAD_T + h, PAD_L + w, PAD_T + h, css("#7e848a"), 1.6f)
        g.text("价格强弱分界点", PAD_L + w * .47f, PAD_T + h * .30f - 7, labelC, 13f)
        g.text("成交量强势分界点", PAD_L + w * .47f, PAD_T + h * .80f - 7, labelC, 13f)
        listOf("09:30" to 0f, "10:00" to .125f, "10:30" to .25f, "11:30" to .5f, "14:00" to .75f, "14:30" to .875f, "15:00" to 1f).forEach { (l, p) ->
            g.text(l, PAD_L + w * p, HEIGHT - 6, textC, 10f, if (p == 0f) Align.LEFT else if (p == 1f) Align.RIGHT else Align.CENTER)
        }
        drawMask(g, d, width, dark)
    }

    /** JS 里直接把数字拼进字符串的写法：12.0 显示 12 */
    fun jsNum(v: Double?): String {
        val n = v ?: 0.0
        return if (n == Math.floor(n) && abs(n) < 1e15) n.toLong().toString() else n.toString()
    }

    /** 不是会员时，最近一段的主动买卖被遮住（网页 minuteMaskRange + direct-minute-permission-mask） */
    fun maskRange(d: MinuteData): Pair<Int, Int>? {
        if (d.minuteActiveVolume || d.activeRestrictedTimes.isEmpty()) return null
        val restricted = d.activeRestrictedTimes.toSet()
        // 网页只遮住 rows 里有的、且在受限名单里的分钟
        val ids = d.rows.filter { it.time in restricted }.map { ChartStyle.minuteIndex(it.time) }.filter { it in 0..240 }
        if (ids.isEmpty()) return null
        return ids.min() to ids.max()
    }

    fun drawMask(g: Gfx, d: MinuteData, width: Float, dark: Boolean = false) {
        val (a, b) = maskRange(d) ?: return
        val plotW = width - PAD_L - PAD_R
        val slot = plotW / 240
        fun cx(i: Int) = PAD_L + i * plotW / 240
        val rightEdge = max(PAD_L + slot, width - PAD_R)
        val rawLeft = cx(a) - slot / 2; val rawRight = cx(b) + slot / 2
        val maskW = min(rightEdge - PAD_L, max(slot, rawRight - rawLeft))
        val left = max(PAD_L, min(rawLeft, rightEdge - maskW)); val right = left + maskW
        val plotBottom = HEIGHT - PAD_B
        val top = max(PAD_T, plotBottom - 76); val h = 72f
        if (right - left <= 0) return
        // 网页 .direct-permission-mask 浅色；只有深色主题下 .direct-minute-permission-mask 才换成深色
        g.fillRoundRect(left, top, right - left, h, 4f, css(if (dark) "rgba(42,48,54,.94)" else "rgba(242,242,242,.94)"))
        g.strokeRoundRect(left + .5f, top + .5f, right - left - 1, h - 1, 4f, css(if (dark) "#59636d" else "#aeb4ba"), 1f)
        DailyRenderer.drawWrapped(g, "会员查看最新数据", left + 4, top + 4, right - left - 8, h - 8, css(if (dark) "#c3c9cf" else "#5f666d"), 13f)
    }

    // ------------------------------------------------------------------ 点按

    /** 网页：按手指位置换算成 0..240，取最近的一分钟 */
    fun hoverIndex(px: Float, width: Float, d: MinuteData): Int {
        if (d.rows.isEmpty()) return -1
        val ratio = ((px - PAD_L) / (width - PAD_L - PAD_R)).coerceIn(0f, 1f)
        val target = ratio * 240
        var best = 0; var bd = Float.MAX_VALUE
        d.rows.forEachIndexed { i, r -> val dd = abs(ChartStyle.minuteIndex(r.time) - target); if (dd < bd) { bd = dd; best = i } }
        return best
    }

    fun hoverText(d: MinuteData, i: Int): String {
        val r = d.rows[i]
        val prev = d.previousClose
        val pct = if (prev != 0.0) (r.price - prev) * 100 / prev else null
        return "${r.time} 价 ${ChartStyle.f(r.price)} 涨幅 ${ChartStyle.signedPct(pct)} 均 ${ChartStyle.f(r.avg)} 量 ${ChartStyle.f(r.volume, 0)}手 额 ${ChartStyle.money(r.amount)}"
    }

    fun drawCrosshair(g: Gfx, d: MinuteData, width: Float, i: Int, fingerY: Float?, dark: Boolean) {
        if (i !in d.rows.indices) return
        val sc = scale(d, width)
        val weak = if (dark) css("#7d8590") else css("#9aa0a6")
        val cx = sc.x(d.rows[i].time)
        g.line(cx, PAD_T, cx, HEIGHT - PAD_B, weak, 1f, floatArrayOf(4f, 3f), roundCap = false)
        val y = fingerY?.takeIf { it in PAD_T..(HEIGHT - PAD_B) } ?: sc.y(d.rows[i].price)
        g.line(PAD_L, y, width - PAD_R, y, weak, 1f, floatArrayOf(4f, 3f), roundCap = false)
        g.fillCircle(cx, sc.y(d.rows[i].price), 3f, if (dark) css("#dce2e8") else css("#30363d"))
        val v = sc.value(y)
        val label = v.fixed(2)
        val tw = g.measure(label, 10f) + 8
        val bg = if (dark) css("#46515d") else css("#5f666d")
        g.fillRoundRect(PAD_L - tw - 1, y - 8, tw, 16f, 3f, bg)
        g.text(label, PAD_L - 5, y + 3.5f, css("#ffffff"), 10f, Align.RIGHT)
        val pct = (v / sc.prev - 1) * 100
        val pl = (if (pct > 0) "+" else "") + pct.fixed(2) + "%"
        val pw = g.measure(pl, 10f) + 8
        g.fillRoundRect(width - PAD_R + 1, y - 8, pw, 16f, 3f, bg)
        g.text(pl, width - PAD_R + 5, y + 3.5f, css("#ffffff"), 10f, Align.LEFT)
    }
}
