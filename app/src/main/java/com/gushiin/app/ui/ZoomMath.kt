package com.gushiin.app.ui

import kotlin.math.max
import kotlin.math.min

/**
 * 看大图的缩放计算，和界面分开，好写单元测试。
 * 坐标约定：图片按 ContentScale.Fit 居中放在容器里，graphicsLayer 以容器中心为缩放原点，
 * 先缩放再平移 (tx, ty)。所有点都是相对容器左上角的像素。
 */
object ZoomMath {
    const val MIN_SCALE = 1f
    const val MAX_SCALE = 5f
    const val DOUBLE_TAP_SCALE = 2.5f

    data class State(val scale: Float, val tx: Float, val ty: Float) {
        val zoomed: Boolean get() = scale > MIN_SCALE + 0.01f
    }

    val IDENTITY = State(1f, 0f, 0f)

    /** 图片按 Fit 放进容器后的显示大小；图片大小不知道时按铺满容器算。 */
    fun fitSize(cw: Float, ch: Float, iw: Float, ih: Float): Pair<Float, Float> {
        if (iw <= 0f || ih <= 0f || cw <= 0f || ch <= 0f) return cw to ch
        val k = min(cw / iw, ch / ih)
        return iw * k to ih * k
    }

    /** 某一方向上最多能平移多少：放大后超出容器的那一半；没超出就是 0（居中，不能拖）。 */
    fun maxPan(container: Float, fitted: Float, scale: Float): Float = max(0f, (fitted * scale - container) / 2f)

    /** 把平移限制在图片范围内，拖不出图片的边。 */
    fun clamp(s: State, cw: Float, ch: Float, fw: Float, fh: Float): State {
        val sc = s.scale.coerceIn(MIN_SCALE, MAX_SCALE)
        val mx = maxPan(cw, fw, sc); val my = maxPan(ch, fh, sc)
        return State(sc, s.tx.coerceIn(-mx, mx), s.ty.coerceIn(-my, my))
    }

    /** 以 (px, py) 为中心把缩放改成 newScale：手指下那一点的图片内容不动，再限制在范围内。 */
    fun zoomAround(s: State, newScale: Float, px: Float, py: Float, cw: Float, ch: Float, fw: Float, fh: Float): State {
        val target = newScale.coerceIn(MIN_SCALE, MAX_SCALE)
        val k = target / s.scale
        val dx = px - cw / 2f; val dy = py - ch / 2f
        return clamp(State(target, dx - (dx - s.tx) * k, dy - (dy - s.ty) * k), cw, ch, fw, fh)
    }

    /** 双指手势一帧：围绕双指中心缩放 zoom 倍，再加上平移 pan。 */
    fun transform(s: State, zoom: Float, panX: Float, panY: Float, cx: Float, cy: Float, cw: Float, ch: Float, fw: Float, fh: Float): State {
        val z = zoomAround(s, s.scale * zoom, cx, cy, cw, ch, fw, fh)
        return clamp(State(z.scale, z.tx + panX, z.ty + panY), cw, ch, fw, fh)
    }

    /** 双击：没放大时以点的位置放大到 2.5 倍，已放大时还原。 */
    fun doubleTap(s: State, px: Float, py: Float, cw: Float, ch: Float, fw: Float, fh: Float): State =
        if (s.zoomed) IDENTITY else zoomAround(s, DOUBLE_TAP_SCALE, px, py, cw, ch, fw, fh)

    /** 动画中间值。 */
    fun lerp(a: State, b: State, t: Float) = State(a.scale + (b.scale - a.scale) * t, a.tx + (b.tx - a.tx) * t, a.ty + (b.ty - a.ty) * t)

}
