package com.gushiin.app.chart

import java.awt.AlphaComposite
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/** 电脑上的 [Gfx]：用和手机同一份绘图代码把 K 线渲染成 PNG，和网页画布对比 */
class AwtGfx(override val width: Float, override val height: Float, val scale: Float = 2f, private val images: Map<Marker, BufferedImage> = emptyMap()) : Gfx {
    val image = BufferedImage((width * scale).toInt(), (height * scale).toInt(), BufferedImage.TYPE_INT_ARGB)
    private val g: Graphics2D = image.createGraphics().apply {
        setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        scale(scale.toDouble(), scale.toDouble())
    }
    private val stack = ArrayList<Pair<Graphics2D, Float>>()
    private var cur = g
    private var alpha = 1f
    private val family = "WenQuanYi Zen Hei"

    private fun color(c: Int): Color { val a = ((c ushr 24) * alpha).toInt().coerceIn(0, 255); return Color((c shr 16) and 255, (c shr 8) and 255, c and 255, a) }
    private fun stroke(w: Float, dash: FloatArray?, off: Float, round: Boolean) = BasicStroke(w, if (round) BasicStroke.CAP_ROUND else BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 10f,
        dash?.takeIf { it.size >= 2 && it.any { d -> d > 0 } }, off)

    override fun save() { stack.add(cur to alpha); cur = cur.create() as Graphics2D }
    override fun restore() { if (stack.isEmpty()) return; cur.dispose(); val (gg, a) = stack.removeAt(stack.lastIndex); cur = gg; alpha = a }
    override fun clipRect(l: Float, t: Float, r: Float, b: Float) { cur.clip(Rectangle2D.Float(l, t, r - l, b - t)) }
    override fun setAlpha(a: Float) { alpha = a.coerceIn(0f, 1f) }

    override fun fillRect(x: Float, y: Float, w: Float, h: Float, color: Int) { cur.color = color(color); cur.fill(Rectangle2D.Float(x, y, w, h)) }
    override fun strokeRect(x: Float, y: Float, w: Float, h: Float, color: Int, width: Float) { cur.color = color(color); cur.stroke = stroke(width, null, 0f, false); cur.draw(Rectangle2D.Float(x, y, w, h)) }
    override fun polyline(points: List<Pt?>, color: Int, width: Float, dash: FloatArray?, dashOffset: Float, roundCap: Boolean) {
        val p = Path2D.Float(); var open = false
        for (pt in points) { if (pt == null || !pt.x.isFinite() || !pt.y.isFinite()) { open = false; continue }; if (!open) { p.moveTo(pt.x, pt.y); open = true } else p.lineTo(pt.x, pt.y) }
        cur.color = color(color); cur.stroke = stroke(width, dash, dashOffset, roundCap); cur.draw(p)
    }
    private fun poly(points: List<Pt>) = Path2D.Float().apply { points.forEachIndexed { i, pt -> if (i == 0) moveTo(pt.x, pt.y) else lineTo(pt.x, pt.y) }; closePath() }
    override fun fillPolygon(points: List<Pt>, color: Int) { if (points.size < 3) return; cur.color = color(color); cur.fill(poly(points)) }
    override fun strokePolygon(points: List<Pt>, color: Int, width: Float, dash: FloatArray?) { if (points.size < 2) return; cur.color = color(color); cur.stroke = stroke(width, dash, 0f, true); cur.draw(poly(points)) }
    override fun fillCircle(cx: Float, cy: Float, r: Float, color: Int) { cur.color = color(color); cur.fill(Ellipse2D.Float(cx - r, cy - r, 2 * r, 2 * r)) }
    override fun strokeCircle(cx: Float, cy: Float, r: Float, color: Int, width: Float) { cur.color = color(color); cur.stroke = stroke(width, null, 0f, true); cur.draw(Ellipse2D.Float(cx - r, cy - r, 2 * r, 2 * r)) }
    override fun fillRoundRect(x: Float, y: Float, w: Float, h: Float, r: Float, color: Int) { cur.color = color(color); cur.fill(RoundRectangle2D.Float(x, y, w, h, 2 * r, 2 * r)) }
    override fun strokeRoundRect(x: Float, y: Float, w: Float, h: Float, r: Float, color: Int, width: Float) { cur.color = color(color); cur.stroke = stroke(width, null, 0f, true); cur.draw(RoundRectangle2D.Float(x, y, w, h, 2 * r, 2 * r)) }
    private fun font(size: Float, bold: Boolean) = Font(family, if (bold) Font.BOLD else Font.PLAIN, 1).deriveFont(size)
    override fun text(s: String, x: Float, y: Float, color: Int, size: Float, align: Align, bold: Boolean) {
        cur.font = font(size, bold); cur.color = color(color)
        val w = cur.fontMetrics.stringWidth(s).toFloat()
        val dx = when (align) { Align.LEFT -> 0f; Align.CENTER -> -w / 2; Align.RIGHT -> -w }
        cur.drawString(s, x + dx, y)
    }
    override fun measure(s: String, size: Float, bold: Boolean): Float = g.getFontMetrics(font(size, bold)).stringWidth(s).toFloat()
    override fun image(kind: Marker, x: Float, y: Float, w: Float, h: Float) {
        val b = images[kind] ?: return
        val c = cur.create() as Graphics2D
        c.composite = AlphaComposite.getInstance(AlphaComposite.SRC_OVER, alpha)
        c.drawImage(b, x.toInt(), y.toInt(), w.toInt(), h.toInt(), null); c.dispose()
    }
    fun save(f: File) { f.parentFile?.mkdirs(); ImageIO.write(image, "png", f) }

    companion object {
        fun markers(root: File): Map<Marker, BufferedImage> = buildMap {
            val d = File(root, "src/main/res/drawable-nodpi")
            File(d, "chart_flag.png").takeIf { it.exists() }?.let { put(Marker.FLAG, ImageIO.read(it)) }
            File(d, "chart_strong_start.png").takeIf { it.exists() }?.let { put(Marker.STRONG_START, ImageIO.read(it)) }
        }
    }
}
