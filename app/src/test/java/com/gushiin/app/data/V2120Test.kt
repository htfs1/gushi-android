package com.gushiin.app.data

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

/** 2.1.20：红包（point_gift）和聊天室输入代码出股票 */
class V2120Test {
    private fun res(p: String) = javaClass.classLoader!!.getResource(p)!!.readText()
    private fun topic(f: String) = Parser.topic(res(f), 1869, "https://www.gushi.in/topic/1869")
    private fun packets(t: TopicPage) = t.posts.flatMap { it.blocks }.filterIsInstance<Block.RedPacket>()

    // ---------------- 红包卡片
    @Test fun realDonePacket() {
        val t = topic("redpacket/topic1869_guest.html")
        val p = packets(t).single()
        assertEquals("31", p.id)
        assertEquals("done", p.state)
        assertEquals("xinye 的红包", p.title)
        assertEquals("红包已被领完", p.sub)
        assertEquals("200", p.total)
        assertTrue(p.status, p.status.startsWith("20/20 已领取"))
        assertNull(p.gotAmount)
        assertEquals("/point_gift_claim_ajax", p.claimUrl)
        assertEquals(RedPacket.Tap.WALLET, RedPacket.tap(p))
        assertEquals("/point_gift_claims_ajax", t.packetClaimsUrl)
        assertFalse(t.packetCsrf.isNullOrBlank())
        // 卡片不能把正文其他文字吞掉
        assertTrue(t.posts.first().blocks.size > 1)
    }

    @Test fun openPacketTaps() {
        val o = packets(topic("redpacket/topic1869_open_TEST.html")).single()
        assertEquals(RedPacket.Tap.OPEN, RedPacket.tap(o)); assertTrue(o.needPass)
        val r = packets(topic("redpacket/topic1869_replyonly_TEST.html")).single()
        assertEquals(RedPacket.Tap.GUIDE_REPLY, RedPacket.tap(r))
        val c = packets(topic("redpacket/topic1869_claimed_TEST.html")).single()
        assertEquals(RedPacket.Tap.DETAILS, RedPacket.tap(c)); assertEquals("16", c.gotAmount)
    }

    @Test fun claimsReal() {
        val c = RedPacket.claims(res("redpacket/claims31.json"))
        assertEquals(20, c.items.size); assertEquals(200, c.items.sumOf { it.amount })
        assertEquals("#31 · xinye 的拼手气红包 · 已领 20/20", c.summary("31"))
        assertEquals(16, c.items.first { it.username == "HTFS" }.amount)
        assertEquals("https://www.gushi.in/point_gift_claims_ajax?id=31", RedPacket.claimsUrl("/point_gift_claims_ajax", "31"))
    }

    @Test fun claimResults() {
        val g = RedPacket.claimResult("""{"ok":1,"amount":7,"packet":{"taken":4,"count":20,"remain":153},"items":[{"username":"HTFS","amount":7,"time":"刚刚"}],"total":4}""")
        assertTrue(g is RedPacket.ClaimResult.Got); g as RedPacket.ClaimResult.Got
        assertEquals(7, g.amount); assertEquals(4, g.people)
        val o = packets(topic("redpacket/topic1869_open_TEST.html")).single()
        val after = RedPacket.afterClaim(o, g)
        assertEquals("claimed", after.state); assertEquals("4/20 已领取 · 剩余 153", after.status)
        assertEquals(RedPacket.ClaimResult.NeedPass("口令错误"), RedPacket.claimResult("""{"ok":0,"need_passcode":true,"message":"口令错误"}"""))
        assertEquals(RedPacket.ClaimResult.Failed("你已经领过这个红包"), RedPacket.claimResult("""{"ok":0,"message":"你已经领过这个红包"}"""))
        assertEquals(RedPacket.ClaimResult.Failed("领取失败"), RedPacket.claimResult("""{"ok":0}"""))
        assertEquals(RedPacket.ClaimResult.Failed("网络错误"), RedPacket.claimResult("<html>"))
    }

    @Test fun claimFieldsLikeSite() {
        assertEquals(listOf("id" to "31", "_csrf" to "C"), RedPacket.claimFields("31", "C", " "))
        assertEquals(listOf("id" to "31", "_csrf" to "C", "passcode" to "abc"), RedPacket.claimFields("31", "C", " abc "))
    }

    /** 拆红包的请求发到本机模拟服务器，不碰网站 */
    @Test fun claimPostsMultipart() = runBlocking {
        val server = MockWebServer(); server.start()
        try {
            val client = OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build()
            server.enqueue(MockResponse().setBody("""{"ok":0,"message":"红包已被领完"}"""))
            val o = packets(topic("redpacket/topic1869_open_TEST.html")).single().copy(claimUrl = server.url("/point_gift_claim_ajax").toString())
            val r = RedPacket.claim(o, "CSRFTEST", "k1", "https://www.gushi.in/topic/1869", client)
            assertEquals(RedPacket.ClaimResult.Failed("红包已被领完"), r)
            val req = server.takeRequest()
            assertEquals("POST", req.method); assertEquals("XMLHttpRequest", req.getHeader("X-Requested-With"))
            assertTrue(req.getHeader("Content-Type")!!.startsWith("multipart/form-data"))
            val b = req.body.readUtf8()
            fun part(n: String) = Regex("name=\"$n\"\r\n(?:[^\r\n]+\r\n)*\r\n([^\r\n]*)\r\n").find(b)?.groupValues?.get(1)
            assertEquals("31", part("id")); assertEquals("CSRFTEST", part("_csrf")); assertEquals("k1", part("passcode"))
        } finally { server.shutdown() }
    }

    // ---------------- 发帖页发红包
    @Test fun composePanel() {
        val f = Parser.newTopicForm(res("redpacket/topic_edit_packet_TEST.html"))!!
        val pc = f.packet!!
        assertEquals(1785, pc.balance); assertEquals(0, pc.rate); assertEquals("point_gift_packet_enable", pc.toggleName)
        val items = TopicExtras.items(f)
        val ps = items.filter { it.group == TopicExtras.PACKET }
        assertTrue(ps.map { it.name }.containsAll(listOf("point_gift_packet_enable", "point_gift_packet_type", "point_gift_packet_amount", "point_gift_packet_count")))
        val v = mutableMapOf<String, List<String>>()
        items.forEach { v[it.name] = TopicExtras.defaultOf(it) }
        // 开关没开：不发红包，只显示开关
        assertNull(TopicExtras.packetPlan(items, v, pc))
        assertEquals(listOf("point_gift_packet_enable"), ps.filter { TopicExtras.visible(it, items, v, pc.toggleName) }.map { it.name })
        v["point_gift_packet_enable"] = listOf("1"); v["point_gift_packet_amount"] = listOf("100"); v["point_gift_packet_type"] = listOf("lucky")
        val p = TopicExtras.packetPlan(items, v, pc)!!
        assertEquals(100, p.amount); assertEquals(5, p.count); assertTrue(p.lucky); assertEquals(100, p.pay); assertTrue(p.replyOnly); assertEquals(200, p.maxCount)
        assertNull(RedPacket.problem(p, pc.balance))
        val txt = RedPacket.confirmText(p, pc.balance)
        assertTrue(txt, txt.contains("扣 100") && txt.contains("发后剩 1685") && txt.contains("回帖"))
        assertEquals("积分不足：需要 2000，余额 1785", RedPacket.problem(p.copy(amount = 2000, pay = 2000), 1785))
        assertNotNull(RedPacket.problem(p.copy(count = 300), 1785))
        assertNotNull(RedPacket.problem(p.copy(amount = 3, pay = 3), 1785))
        assertEquals(3, RedPacket.fee(100, 3)); assertEquals(1, RedPacket.fee(10, 3))
    }

    // ---------------- 聊天室输入代码出股票
    @Test fun chatToolsFromRealPage() {
        val ep = Chat.endpoints(res("live/likes.html"))!!
        assertEquals("https://www.gushi.in/online_chat_stocks", ep.stocks)
        assertEquals("https://www.gushi.in/online_chat_quote", ep.quote)
    }

    @Test fun inlineQueryLikeSite() {
        assertEquals("002687", Chat.inlineStockQuery(" 002687 "))
        assertEquals("qzb", Chat.inlineStockQuery("qzb"))
        assertEquals("乔治白", Chat.inlineStockQuery("乔治白"))
        assertNull(Chat.inlineStockQuery("今天 002687 涨了"))
        assertNull(Chat.inlineStockQuery("12"))
        assertNull(Chat.inlineStockQuery("1234567"))
        assertNull(Chat.inlineStockQuery("a"))
    }

    @Test fun stockHitsAndQuote() {
        assertEquals(listOf(ChatStockHit("002687", "乔治白")), Chat.stockHits(res("redpacket/stocks_002687.json")))
        val q = Chat.pickedStock(res("redpacket/quote_002687_TEST.json"))
        assertEquals("TOKTEST", q.token); assertEquals("002687", q.stock.code); assertEquals("乔治白", q.stock.name)
        assertThrows(ApiException::class.java) { Chat.pickedStock("""{"ok":false,"message":"行情暂不可用"}""") }
    }

    /** 发消息时把 quote 给的 token 放进 stock_token（模拟服务器，没有真发） */
    @Test fun sendCarriesStockToken() = runBlocking {
        val server = MockWebServer(); server.start()
        try {
            val client = OkHttpClient.Builder().followRedirects(false).readTimeout(5, TimeUnit.SECONDS).build()
            val ep = ChatEndpoints(history = server.url("/h").toString(), send = server.url("/online_chat_send").toString(),
                ticket = server.url("/t").toString(), upload = null, csrf = "CSRF123", uid = 1, username = "HTFS")
            val cid = "0123456789abcdef0123456789abcdef"
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"ok":true,"message":{"id":"m9","uid":1,"username":"HTFS","text":"","client_id":"$cid","ts":1764835200000,"stock":{"code":"002687","name":"乔治白","price":"6.80","change":"0.21","percent":"3.19"}}}"""))
            val m = Chat.send(ep, "", null, null, cid, client, stockToken = "TOKTEST")!!
            assertEquals("002687", m.stock!!.code)
            val b = server.takeRequest().body.readUtf8()
            assertTrue(b, b.contains("name=\"stock_token\"\r\n\r\nTOKTEST\r\n"))
        } finally { server.shutdown() }
    }
}
