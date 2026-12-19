package com.gushiin.app.chart

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface

/**
 * [Gfx] 的安卓实现：坐标按网页 CSS 像素（dp）给出，这里统一乘上 density 画到 Canvas。
 */
class AndroidGfx(
    private val c: Canvas,
    private val density: Float,
    override val width: Float,
    override val height: Float,
    private val images: Map<Marker, Bitmap> = emptyMap(),
) : Gfx {
    private val alphaStack = ArrayList<Float>()
    private var alpha = 1f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()
    private val normal = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
    private val bold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)

    init { c.save(); c.scale(density, density) }

    /** 画完调用，恢复 init 里的缩放 */
    fun finish() { c.restore() }

    private fun col(color: Int): Int {
        if (alpha >= 1f) return color
        val a = ((color ushr 24) * alpha + .5f).toInt().coerceIn(0, 255)
        return (a shl 24) or (color and 0xFFFFFF)
    }

    private fun fill(color: Int): Paint { p.reset(); p.isAntiAlias = true; p.style = Paint.Style.FILL; p.color = col(color); return p }
    private fun stroke(color: Int, w: Float, dash: FloatArray? = null, offset: Float = 0f, round: Boolean = true): Paint {
        p.reset(); p.isAntiAlias = true; p.style = Paint.Style.STROKE; p.color = col(color); p.strokeWidth = w
        p.strokeCap = if (round) Paint.Cap.ROUND else Paint.Cap.BUTT
        p.strokeJoin = Paint.Join.ROUND
        if (dash != null && dash.size >= 2) p.pathEffect = DashPathEffect(if (dash.size % 2 == 0) dash else dash + dash, offset)
        return p
    }

    override fun save() { c.save(); alphaStack.add(alpha) }
    override fun restore() { c.restore(); if (alphaStack.isNotEmpty()) alpha = alphaStack.removeAt(alphaStack.lastIndex) }
    override fun clipRect(l: Float, t: Float, r: Float, b: Float) { c.clipRect(l, t, r, b) }
    override fun setAlpha(a: Float) { alpha = a.coerceIn(0f, 1f) }

    override fun fillRect(x: Float, y: Float, w: Float, h: Float, color: Int) { c.drawRect(x, y, x + w, y + h, fill(color)) }
    override fun strokeRect(x: Float, y: Float, w: Float, h: Float, color: Int, width: Float) { c.drawRect(x, y, x + w, y + h, stroke(color, width, round = false)) }

    override fun polyline(points: List<Pt?>, color: Int, width: Float, dash: FloatArray?, dashOffset: Float, roundCap: Boolean) {
        path.reset(); var open = false
        for (pt in points) {
            if (pt == null || !pt.x.isFinite() || !pt.y.isFinite()) { open = false; continue }
            if (!open) { path.moveTo(pt.x, pt.y); open = true } else path.lineTo(pt.x, pt.y)
        }
        c.drawPath(path, stroke(color, width, dash, dashOffset, roundCap))
    }

    private fun poly(points: List<Pt>) { path.reset(); points.forEachIndexed { i, pt -> if (i == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y) }; path.close() }
    override fun fillPolygon(points: List<Pt>, color: Int) { if (points.size < 3) return; poly(points); c.drawPath(path, fill(color)) }
    override fun strokePolygon(points: List<Pt>, color: Int, width: Float, dash: FloatArray?) { if (points.size < 2) return; poly(points); c.drawPath(path, stroke(color, width, dash)) }
    override fun fillCircle(cx: Float, cy: Float, r: Float, color: Int) { c.drawCircle(cx, cy, r, fill(color)) }
    override fun strokeCircle(cx: Float, cy: Float, r: Float, color: Int, width: Float) { c.drawCircle(cx, cy, r, stroke(color, width)) }
    override fun fillRoundRect(x: Float, y: Float, w: Float, h: Float, r: Float, color: Int) { rect.set(x, y, x + w, y + h); c.drawRoundRect(rect, r, r, fill(color)) }
    override fun strokeRoundRect(x: Float, y: Float, w: Float, h: Float, r: Float, color: Int, width: Float) { rect.set(x, y, x + w, y + h); c.drawRoundRect(rect, r, r, stroke(color, width)) }

    private fun textPaint(color: Int, size: Float, b: Boolean): Paint {
        p.reset(); p.isAntiAlias = true; p.color = col(color); p.textSize = size; p.typeface = if (b) bold else normal; return p
    }

    override fun text(s: String, x: Float, y: Float, color: Int, size: Float, align: Align, bold: Boolean) {
        val tp = textPaint(color, size, bold)
        tp.textAlign = when (align) { Align.LEFT -> Paint.Align.LEFT; Align.CENTER -> Paint.Align.CENTER; Align.RIGHT -> Paint.Align.RIGHT }
        c.drawText(s, x, y, tp)
    }

    override fun measure(s: String, size: Float, bold: Boolean): Float = textPaint(0, size, bold).measureText(s)

    override fun image(kind: Marker, x: Float, y: Float, w: Float, h: Float) {
        val b = images[kind] ?: return
        rect.set(x, y, x + w, y + h)
        p.reset(); p.isFilterBitmap = true; p.alpha = (alpha * 255).toInt()
        c.drawBitmap(b, null, rect, p)
    }
}
