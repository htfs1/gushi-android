package com.gushiin.app.data

import org.junit.Assert.*
import org.junit.Test

/** 2.1.13 第 3 项：行情页三块。live/market_flash.html 是 2026-11-15 保存的真实 /market_flash 页面（数据日期 2026-11-13）。 */
class MarketSentimentTest {
    private val c by lazy { MarketSentiment.parse(javaClass.classLoader!!.getResource("live/market_flash.html")!!.readText())!! }

    @Test fun header() {
        assertEquals("涨跌统计", c.title)
        assertEquals("市场人气低迷", c.mood)
        assertEquals("实际涨停 37家", c.limitUp)
        assertEquals("实际跌停 33家", c.limitDown)
        assertEquals("涨765家", c.upTotal)
        assertEquals("跌4,748家", c.downTotal)
    }

    @Test fun distribution() {
        assertEquals(11, c.dist.size)
        assertEquals(listOf(1, 1, 1, 1, 1, 0, -1, -1, -1, -1, -1), c.dist.map { it.tone })
        assertEquals("涨停", c.dist.first().label)
        assertEquals(38, c.dist.first().count)
        assertEquals(2.0f, c.dist.first().barPx)
        assertTrue("柱高不超过网页上限 64px", c.dist.all { it.barPx in 0f..64f })
        val s = c.split!!
        assertEquals(100f, s.first + s.second + s.third, 0.6f)
        assertTrue(s.third > s.first)
    }

    @Test fun capacity() {
        val cap = c.capacity!!
        assertEquals("2026-11-13", cap.date)
        assertEquals("量能预测", cap.label)
        assertEquals("16672亿(-14.33%)", cap.main)
        assertEquals("缩量2788亿", cap.extra)
        assertEquals(-1, cap.tone)
        assertEquals(10.0f, cap.refY!!, 0.001f)
        assertEquals("昨日总能量 19,460亿", cap.refLabel)
        assertEquals(listOf("09:30", "11:30", "15:00"), cap.axis)
        assertEquals(listOf("今日量能", "昨日总能量"), cap.legend)
        assertTrue(cap.line.size > 100)
        assertTrue(cap.line.all { it.first in 0f..300f && it.second in 0f..100f })
        assertEquals(cap.line.size, cap.points.size)
        val p0 = cap.points.first()
        assertEquals("09:30", p0.time); assertEquals(-24.85, p0.ratio, 1e-9)
        assertEquals("14623亿(-24.85%,缩量4836亿)", p0.detail); assertEquals(0.01f, p0.xr!!, 1e-6f)
    }

    @Test fun tooltipLookupLikeSite() {
        val pts = c.capacity!!.points
        assertEquals(0, MarketSentiment.pointAt(pts, 0f))
        assertEquals(1, MarketSentiment.pointAt(pts, 0.0141f))
        assertEquals(pts.size - 1, MarketSentiment.pointAt(pts, pts.last().xr!! + 0.01f))
        assertEquals(-1, MarketSentiment.pointAt(pts, pts.last().xr!! + 0.03f))
        assertEquals(-1, MarketSentiment.pointAt(emptyList(), 0.5f))
        assertEquals("+1.20%", MarketSentiment.detailOf(MarketSentiment.Point("10:00", 1.2, null, null)))
        assertEquals("-0.50%", MarketSentiment.detailOf(MarketSentiment.Point("10:00", -0.5, null, null)))
    }

    @Test fun limitBoard() {
        val l = c.limit!!
        assertEquals("涨停表现", l.title)
        assertEquals("2026-11-13", l.date)
        assertEquals("题材存在炒作机会", l.theme)
        assertEquals(listOf("一板" to "30", "二板" to "4", "三板" to "2", "高度板" to "1"), l.top.map { it.label to it.value })
        assertEquals("连板率", l.rateLabel)
        assertEquals(3, l.rates.size)
        assertEquals("15%", l.rates[0].value); assertEquals("中", l.rates[0].level); assertEquals(2, l.rates[0].tone)
        assertEquals("40%", l.rates[1].value); assertEquals(2, l.rates[1].tone)
        assertEquals(-1, l.rates[2].tone)
        assertTrue(l.rates[0].title!!.startsWith("一板→二板"))
        val ex = l.extra.associateBy { it.label }
        assertEquals("36.21%", ex["今日涨停破板率"]!!.value)
        assertEquals("（中）", ex["今日涨停破板率"]!!.level)
        assertNull(ex["今日涨停破板率"]!!.tone)
        assertEquals(2, ex["今日涨停破板率"]!!.levelTone)
        assertEquals("-1.53%", ex["昨日涨停今表现"]!!.value); assertEquals(-1, ex["昨日涨停今表现"]!!.tone)
        assertEquals("-0.37%", ex["昨日连板今表现"]!!.value)
        assertTrue(ex.containsKey("昨日破板今表现"))
    }

    @Test fun missingCardIsNull() {
        assertNull(MarketSentiment.parse("<html><body><div class='card'>x</div></body></html>"))
    }
}
