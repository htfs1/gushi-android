package com.gushiin.app.chart

/**
 * 量化选股 K 线/分时的绘图接口。
 *
 * 网页版（i.gushi.in chart-native-*.js）用 Canvas 2D 画图，这里把用到的那几种操作抽出来：
 * 手机上由 [AndroidGfx] 画到 android.graphics.Canvas，单元测试里画到 java.awt 图片，
 * 这样同一份绘图代码既能在 App 里用，也能在电脑上渲染出来和网页截图对比。
 * 坐标单位都是网页的 CSS 像素（dp），颜色是 0xAARRGGBB。
 */
interface Gfx {
    val width: Float
    val height: Float

    fun save()
    fun restore()
    fun clipRect(l: Float, t: Float, r: Float, b: Float)

    /** 0..1，影响之后所有绘制，restore 时还原 */
    fun setAlpha(a: Float)

    fun fillRect(x: Float, y: Float, w: Float, h: Float, color: Int)
    fun strokeRect(x: Float, y: Float, w: Float, h: Float, color: Int, width: Float)

    /** 折线；null 点把线断开。dash 为空是实线；cap: true 圆头，false 平头 */
    fun polyline(points: List<Pt?>, color: Int, width: Float, dash: FloatArray? = null, dashOffset: Float = 0f, roundCap: Boolean = true)

    fun line(x1: Float, y1: Float, x2: Float, y2: Float, color: Int, width: Float, dash: FloatArray? = null, dashOffset: Float = 0f, roundCap: Boolean = true) =
        polyline(listOf(Pt(x1, y1), Pt(x2, y2)), color, width, dash, dashOffset, roundCap)

    fun fillPolygon(points: List<Pt>, color: Int)
    fun strokePolygon(points: List<Pt>, color: Int, width: Float, dash: FloatArray? = null)
    fun fillCircle(cx: Float, cy: Float, r: Float, color: Int)
    fun strokeCircle(cx: Float, cy: Float, r: Float, color: Int, width: Float)
    fun fillRoundRect(x: Float, y: Float, w: Float, h: Float, r: Float, color: Int)
    fun strokeRoundRect(x: Float, y: Float, w: Float, h: Float, r: Float, color: Int, width: Float)

    /** 网页 ctx.fillText：y 是基线；align = left/center/right；bold 对应 font-weight ≥ 600 */
    fun text(s: String, x: Float, y: Float, color: Int, size: Float, align: Align = Align.LEFT, bold: Boolean = false)
    fun measure(s: String, size: Float, bold: Boolean = false): Float

    /** 位图标记（强资金小旗、强势启动箭头），没加载到就不画 */
    fun image(kind: Marker, x: Float, y: Float, w: Float, h: Float)
}

data class Pt(val x: Float, val y: Float)

enum class Align { LEFT, CENTER, RIGHT }

enum class Marker { FLAG, STRONG_START }

/** 解析网页里的颜色写法：#rgb #rrggbb rgba(r,g,b,a) */
fun css(c: String): Int {
    val s = c.trim()
    if (s.startsWith("#")) {
        val h = s.substring(1)
        val full = if (h.length == 3) h.map { "$it$it" }.joinToString("") else h
        return (0xFF000000.toInt()) or full.take(6).toLong(16).toInt()
    }
    val m = Regex("rgba?\\(([^)]*)\\)").find(s) ?: return 0xFF888888.toInt()
    val p = m.groupValues[1].split(',').map { it.trim() }
    val r = p[0].toFloat().toInt(); val g = p[1].toFloat().toInt(); val b = p[2].toFloat().toInt()
    val a = if (p.size > 3) p[3].toFloat() else 1f
    return ((a * 255 + .5f).toInt().coerceIn(0, 255) shl 24) or (r shl 16) or (g shl 8) or b
}

/** JS Number.prototype.toFixed */
fun Double.fixed(n: Int): String = java.math.BigDecimal(this).setScale(n, java.math.RoundingMode.HALF_UP).toPlainString().let { if (this < 0 && !it.startsWith("-")) "-$it" else it }
