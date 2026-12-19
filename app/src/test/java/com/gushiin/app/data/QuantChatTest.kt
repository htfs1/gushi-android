package com.gushiin.app.data

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.TimeZone

/** 量化选股（i.gushi.in）和聊天室的解析：用真实接口返回做的样本 */
class QuantChatTest {
    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()
    private fun quant(name: String) = Quant.result(res("quant/$name.json"))

    @Test fun factorsAndCounts() {
        val f = Quant.parseFactors(quant("f"))
        assertTrue("策略数 ${f.size}", f.size >= 5)
        assertTrue(f.all { it.id.isNotBlank() && it.name.isNotBlank() })
        val c = Quant.parseCounts(quant("sc"))
        assertTrue(c.isNotEmpty())
        assertTrue(f.any { c.containsKey(it.id) })
    }

    @Test fun maskedStocksForGuest() {
        val l = Quant.parseStocks(quant("fs1"))
        assertEquals(6, l.count)
        val s = l.stocks.first()
        assertTrue(s.masked)
        assertEquals("******", s.name)
        assertEquals(10.01, s.changeRate!!, 1e-6)
        assertEquals(8, s.factorCount)
        assertTrue(s.factorTags.contains("T+1闪电量化"))
        assertTrue(s.blocks.size > 10)
    }

    @Test fun overviewHotChartSearch() {
        val o = Quant.parseOverview(quant("mo"))
        assertTrue(o.bands.isNotEmpty())
        assertTrue(o.focus.isNotEmpty() && o.focus.first().name.isNotBlank())
        val (time, hot) = Quant.parseHot(quant("hot"))
        assertTrue(time.isNotBlank()); assertTrue(hot.isNotEmpty() && hot.first().rank == 1)
        val c = Quant.parseChart(quant("cd"))
        assertTrue("K 线 ${c.rows.size}", c.rows.size > 20)
        assertTrue(c.rows.all { it.high >= it.low })
        assertNotNull(c.price)
        val hits = Quant.parseSearch(quant("ss"))
        assertTrue(hits.isNotEmpty() && hits.all { it.code.length == 6 })
        val (d, dates) = Quant.parseTradingDates(quant("tm"))
        assertTrue(d.isNotBlank() && dates.isNotEmpty())
        assertTrue(dates == dates.sortedDescending())
    }

    @Test fun resonance() {
        assertTrue(Quant.parseFactors(quant("rf")).isNotEmpty())
        val r = Quant.parseStocks(quant("rs"))
        assertEquals(r.count, maxOf(r.count, r.stocks.size))
    }

    @Test fun errorCodeBecomesMessage() {
        try { Quant.result("""{"code":401,"msg":"请先登录"}"""); fail() } catch (e: ApiException) { assertEquals("请先登录", e.message) }
        try { Quant.result("<html>blocked"); fail() } catch (e: ApiException) { assertTrue(e.message!!.contains("不是数据")) }
    }

    @Test fun linuxDoReturnDetection() {
        assertTrue(Quant.isReturnUrl("https://i.gushi.in/"))
        assertTrue(Quant.isReturnUrl("https://i.gushi.in/#/strategy"))
        assertFalse(Quant.isReturnUrl("https://i.gushi.in/api/linuxdo/callback?code=1"))
        assertFalse(Quant.isReturnUrl("https://connect.linux.do/oauth2/authorize?x=1"))
        assertFalse(Quant.isReturnUrl("not a url"))
    }

    private val chatJson = """{"ok":true,"cutoff":0,"recalls":["9"],"has_before":true,"has_after":false,
      "messages":[
        {"id":101,"uid":167,"username":"HTFS","text":"大家好 😀 https://www.gushi.in/topic/1","ts":1762650000,"cursor":"1762650000:101","avatar_url":"/nb_avatar_avatar/167","client_id":"c1"},
        {"id":102,"uid":5,"username":"老牛","text":"","ts":1762650060,"cursor":"1762650060:102","avatar_url":"/app/upload/a.png","vip":true,
         "image":{"url":"/app/upload/chat/x.jpg","width":800,"height":600},
         "stock":{"name":"贵州茅台","code":"600519","price":"1500.00","percent":"-1.25"},
         "quote":{"id":101,"ts":1762650000,"username":"HTFS","text":"大家好"}}
      ]}"""

    @Test fun chatHistoryPage() {
        val p = Chat.page(chatJson)
        assertEquals(2, p.messages.size)
        assertTrue(p.hasBefore)
        assertTrue("9" in p.recalls)
        val a = p.messages[0]
        assertEquals("101", a.id); assertEquals(167, a.uid); assertEquals("1762650000:101", a.cursor)
        assertTrue(a.avatar!!.startsWith("https://www.gushi.in/nb_avatar_avatar/167"))
        val b = p.messages[1]
        assertTrue(b.vip)
        assertTrue(b.image!!.url.startsWith("https://"))
        assertEquals("600519", b.stock!!.code)
        assertEquals(-1.25, b.stock!!.percent!!, 1e-6)
        assertEquals("HTFS", b.quote!!.username)
    }

    @Test fun chatMergeDedupAndReplaceTemp() {
        val p = Chat.page(chatJson).messages
        val temp = p[0].copy(id = "tmp-1", ts = p[0].ts + 500)
        val merged = Chat.merge(listOf(temp, p[1]), listOf(p[0], p[1]))
        assertEquals(listOf("101", "102"), merged.map { it.id })
        val again = Chat.merge(merged, merged.reversed())
        assertEquals(merged.map { it.id }, again.map { it.id })
    }

    @Test fun chatEvents() {
        val m = Chat.event("""{"type":"message","message":{"id":7,"uid":1,"username":"a","text":"hi","ts":1}}""")
        assertTrue(m is ChatEvent.Message && m.m.text == "hi")
        val r = Chat.event("""{"type":"message","message":{"control":"recall","id":7}}""")
        assertTrue(r is ChatEvent.Recall && r.id == "7")
        assertNull(Chat.event("not json"))
    }

    @Test fun chatTimeLabel() {
        val tz = TimeZone.getTimeZone("Asia/Shanghai")
        val now = 1762650000L * 1000 // 2025-11-09 09:00 北京
        assertEquals("09:00", Chat.timeLabel(1762650000L, now, tz))
        assertEquals("11月8日 09:00", Chat.timeLabel(1762650000L - 86400, now, tz))
    }

    @Test fun chatEndpointsFromPage() {
        val html = """<html><body><div data-online-chat-page data-history="/online_chat_history" data-send="/online_chat_send" data-ticket="/online_chat_ticket"
            data-recall="/online_chat_recall" data-csrf="tok" data-uid="167" data-username="HTFS" data-tools='{"upload":"/online_chat_upload"}' ></div></body></html>"""
        val ep = Chat.endpoints(html)
        assertNotNull(ep)
        assertEquals(167, ep!!.uid)
        assertTrue(ep.history.endsWith("/online_chat_history"))
        assertEquals("https://www.gushi.in/online_chat_upload", ep.upload)
        assertNull(Chat.endpoints("<html><body>请登录</body></html>"))
    }

    @Test fun uploadSizeCheck() {
        Uploads.checkSize(20 * Uploads.MB, 20 * Uploads.MB)
        try { Uploads.checkSize(20 * Uploads.MB + 1, 20 * Uploads.MB); fail() } catch (e: ApiException) { assertTrue(e.message!!.contains("20.0MB")) }
        assertEquals("image/png", Uploads.guessMime("a.PNG"))
        assertEquals(".jpg", Uploads.extFor("image/jpeg"))
    }
}
