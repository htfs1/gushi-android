package com.gushiin.app.chart

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 日线显示哪一段。网页固定显示最近 4 个自然月、不能缩放拖动；
 * App 默认和网页一样，双指缩放时根数在 [MIN_BARS, MAX_BARS] 之间，拖动时左右平移。
 */
data class DailyViewport(val total: Int, val start: Int, val count: Int) {
    val end get() = start + count - 1
    val range get() = if (count <= 0) IntRange.EMPTY else start..end

    /** factor > 1 是放大（根数变少）；anchor 是手指中心在绘图区里的比例 0..1，缩放时这一点不动 */
    fun zoom(factor: Float, anchor: Float = 1f): DailyViewport {
        if (total <= 0 || factor <= 0f) return this
        val hi = min(total, MAX_BARS); val lo = min(hi, MIN_BARS)
        val n = (count / factor).roundToInt().coerceIn(lo, hi)
        if (n == count) return this
        val a = anchor.coerceIn(0f, 1f)
        val pivot = start + a * count
        return copy(count = n).clamp((pivot - a * n).roundToInt())
    }

    /** bars > 0 是往更早的日子拖（手指向右滑） */
    fun pan(bars: Int): DailyViewport = clamp(start - bars)

    private fun clamp(s: Int) = copy(start = s.coerceIn(0, max(0, total - count)))

    companion object {
        const val MIN_BARS = 20
        /** 网页合进的腾讯日线是 160 根，缩小时最多看到这么多 */
        const val MAX_BARS = 160

        fun initial(rows: List<DayRow>): DailyViewport {
            val r = ChartData.defaultWindow(rows)
            if (r.isEmpty()) return DailyViewport(rows.size, 0, 0)
            val n = min(r.last - r.first + 1, MAX_BARS)
            return DailyViewport(rows.size, r.last - n + 1, n)
        }
    }
}
