package com.gushiin.app.data

import com.gushiin.app.data.Router.Route
import org.junit.Assert.*
import org.junit.Test

/** 「炒作风向」：首页 market_focus 卡片和 /mf_detail 详情 */
class MarketFocusTest {
    private fun res(name: String) = javaClass.classLoader!!.getResource("mf/$name")!!.readText()

    @Test fun parsesCardTabsAndItems() {
        val c = MarketFocus.parseCard(res("card_logged_in.html"))!!
        assertEquals("炒作风向", c.title)
        assertEquals("08:39 更新", c.updated)
        assertEquals("tomorrow", c.defaultTab)
        assertEquals(listOf("today" to "盘前机会", "tomorrow" to "明天炒什么"), c.tabs.map { it.key to it.label })
        assertEquals(4, c.itemCount)
        assertNull(c.closed)
        val first = c.tabs[0].items[0]
        assertEquals("1", first.index)
        assertEquals("国家发展改革委支持“六网协同”新场景培育打造", first.title)
        assertEquals("08:16", first.time)
        assertEquals("算力", first.theme)
        assertTrue(first.summary!!.startsWith("会议强调"))
        assertEquals("https://www.gushi.in/mf_detail/43329", first.url)
        val topic = c.tabs[1].items[0]
        assertEquals("https://www.gushi.in/mf_detail/2535?kind=topic", topic.url)
        assertEquals("昨天 16:59", topic.time)
        assertNull(topic.summary); assertTrue(topic.stocks.isEmpty())
    }

    @Test fun stocksCarryCodeRateAndRedUpGreenDown() {
        val s = MarketFocus.parseCard(res("card_logged_in.html"))!!.tabs[0].items[0].stocks
        assertEquals(listOf("申万宏源", "贵州茅台", "宁德时代"), s.map { it.name })
        assertEquals(listOf("000166", "600519", "300750"), s.map { it.code })
        assertEquals(listOf("+2.31%", "-0.52%", "0.00%"), s.map { it.rate })
        assertEquals(listOf(1, -1, 0), s.map { it.dir })
        // 个股链接在 App 里打开原生个股页
        assertEquals(Route.Stock("000166"), Router.route(s[0].url!!))
    }

    @Test fun directionFallsBackToSign() {
        assertEquals(-1, MarketFocus.dirOf(null, "-1.20%"))
        assertEquals(1, MarketFocus.dirOf(null, "+0.5%"))
        assertEquals(1, MarketFocus.dirOf(null, "3.1%"))
        assertEquals(0, MarketFocus.dirOf(null, "0.00%"))
        assertEquals(0, MarketFocus.dirOf(null, null))
    }

    @Test fun emptyAndClosedPanels() {
        val c = MarketFocus.parseCard(res("card_empty.html"))!!
        assertEquals("炒作风向", c.title)
        assertEquals("15:02 更新", c.updated)
        assertEquals(0, c.itemCount)
        assertEquals("今天的盘前机会还没更新", c.tabs[0].empty)
        assertEquals("休市中，下个交易日再见", c.tabs[1].empty)
        assertNull(c.closed) // 休市提示在面板里，不是卡片级
    }

    @Test fun guestHomepageHasNoCard() {
        // 2026-11-09 访客取的真实首页：网站只给登录用户渲染这张卡片
        val d = Parser.doc(res("home_guest_20261109.html"))
        assertNull(MarketFocus.parseCard(d))
        assertTrue(Parser.isGuest(d))
    }

    @Test fun parsesDetail() {
        val d = MarketFocus.parseDetail(res("detail_logged_in.html"), "https://www.gushi.in/mf_detail/43329")!!
        assertEquals("国家发展改革委支持“六网协同”新场景培育打造", d.title)
        assertEquals("2026-11-09 08:16", d.meta)
        assertTrue(d.blocks.isNotEmpty())
        assertEquals("相关个股", d.stocksTitle)
        assertEquals(listOf("申万宏源", "中国西电"), d.stocks.map { it.name })
        assertEquals(listOf("000166", "601179"), d.stocks.map { it.code })
        assertEquals(listOf(1, -1), d.stocks.map { it.dir })
        assertEquals("研报建议关注“六张网”主题", d.stocks[0].desc)
        assertEquals(listOf("当前身份" to "HTFS"), d.identity)
        assertEquals("以上内容仅供参考，不构成投资建议", d.note)
    }

    @Test fun guestDetailIsLoginNotice() {
        // 2026-11-09 访客取的真实 /mf_detail/43329：网站回一个「提示」页，没有详情结构
        assertNull(MarketFocus.parseDetail(res("detail_guest_20261109.html"), "https://www.gushi.in/mf_detail/43329"))
    }

    @Test fun detailLinksRouteToNativeScreen() {
        assertEquals(Route.SitePage("/mf_detail/43329", "牛来股市社区"), Router.route("https://www.gushi.in/mf_detail/43329").let { if (it is Route.SitePage) it.copy(title = "牛来股市社区") else it })
        val r = Router.route("/mf_detail/2535?kind=topic")
        assertTrue(r is Route.SitePage && r.path == "/mf_detail/2535?kind=topic")
    }
}
