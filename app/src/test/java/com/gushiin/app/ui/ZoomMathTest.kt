package com.gushiin.app.ui

import org.junit.Assert.*
import org.junit.Test

/** 看大图双击放大/还原、双指缩放、拖动不出界。容器 1080x2000，图片 1000x500（横图）。 */
class ZoomMathTest {
    private val cw = 1080f; private val ch = 2000f
    private val fit = ZoomMath.fitSize(cw, ch, 1000f, 500f)
    private val fw = fit.first; private val fh = fit.second
    private val e = 0.01f

    @Test fun fitSizeKeepsAspect() {
        assertEquals(1080f, fw, e); assertEquals(540f, fh, e)
        assertEquals(cw to ch, ZoomMath.fitSize(cw, ch, 0f, 0f))
    }

    @Test fun doubleTapCenterZoomsIn() {
        val s = ZoomMath.doubleTap(ZoomMath.IDENTITY, cw / 2, ch / 2, cw, ch, fw, fh)
        assertEquals(ZoomMath.DOUBLE_TAP_SCALE, s.scale, e)
        assertEquals(0f, s.tx, e); assertEquals(0f, s.ty, e)
        assertTrue(s.zoomed)
    }

    @Test fun doubleTapAgainRestores() {
        val z = ZoomMath.doubleTap(ZoomMath.IDENTITY, 300f, 1000f, cw, ch, fw, fh)
        assertEquals(ZoomMath.IDENTITY, ZoomMath.doubleTap(z, 300f, 1000f, cw, ch, fw, fh))
    }

    @Test fun doubleTapKeepsTappedPointUnderFinger() {
        // 点在中心左边 240px，放大 2.5 倍后这一点仍在手指下：tx = -240*(1-2.5) = 360，在可拖范围 (1080*2.5-1080)/2=810 内
        val s = ZoomMath.doubleTap(ZoomMath.IDENTITY, cw / 2 - 240f, ch / 2, cw, ch, fw, fh)
        assertEquals(360f, s.tx, e)
        // 竖直方向图片 540*2.5=1350 < 2000，仍居中
        assertEquals(0f, s.ty, e)
    }

    @Test fun doubleTapNearEdgeIsClamped() {
        val s = ZoomMath.doubleTap(ZoomMath.IDENTITY, 0f, 0f, cw, ch, fw, fh)
        assertEquals(ZoomMath.maxPan(cw, fw, s.scale), s.tx, e)
        assertEquals(0f, s.ty, e)
    }

    @Test fun panCannotLeaveImage() {
        val z = ZoomMath.State(3f, 0f, 0f)
        val s = ZoomMath.transform(z, 1f, 99999f, -99999f, cw / 2, ch / 2, cw, ch, fw, fh)
        assertEquals((1080f * 3 - 1080f) / 2, s.tx, e)
        // 540*3=1620 仍比屏幕 2000 矮，竖直方向保持居中
        assertEquals(0f, s.ty, e)
    }

    @Test fun noPanWhenNotZoomed() {
        val s = ZoomMath.transform(ZoomMath.IDENTITY, 1f, 300f, 300f, cw / 2, ch / 2, cw, ch, fw, fh)
        assertEquals(ZoomMath.IDENTITY, s)
    }

    @Test fun pinchIsBoundedAndCentred() {
        val big = ZoomMath.transform(ZoomMath.State(4f, 0f, 0f), 10f, 0f, 0f, cw / 2, ch / 2, cw, ch, fw, fh)
        assertEquals(ZoomMath.MAX_SCALE, big.scale, e)
        val small = ZoomMath.transform(ZoomMath.State(2f, 500f, 0f), 0.1f, 0f, 0f, 100f, 100f, cw, ch, fw, fh)
        assertEquals(ZoomMath.IDENTITY.scale, small.scale, e)
        assertEquals(0f, small.tx, e); assertEquals(0f, small.ty, e)
    }

    @Test fun pinchAroundFingersKeepsContent() {
        // 在 (cx-100) 处放大 2 倍：tx = -100*(1-2) = 100
        val s = ZoomMath.transform(ZoomMath.IDENTITY, 2f, 0f, 0f, cw / 2 - 100f, ch / 2, cw, ch, fw, fh)
        assertEquals(2f, s.scale, e); assertEquals(100f, s.tx, e)
    }

    @Test fun lerpEnds() {
        val a = ZoomMath.IDENTITY; val b = ZoomMath.State(2.5f, 100f, -50f)
        assertEquals(a, ZoomMath.lerp(a, b, 0f)); assertEquals(b, ZoomMath.lerp(a, b, 1f))
    }
}
