package com.gushiin.app.data

import org.junit.Assert.*
import org.junit.Test
import com.gushiin.app.data.Router.Route

/** 链接分流、暗盘/复盘接口解析、题材库列表、聊天列表原地合并 */
class RouterSiteDataTest {
    @Test fun siteLinksStayInApp() {
        assertEquals(Route.SitePage("/theme_library", "题材库"), Router.route("https://www.gushi.in/theme_library"))
        assertEquals(Route.SitePage("/theme_library", "题材库"), Router.route("/theme_library"))
        assertEquals(Route.SitePage("/theme_library_detail/252", "题材详情"), Router.route("https://gushi.in/theme_library_detail/252"))
        assertEquals(Route.SitePage("/dark_flow", "暗盘"), Router.route("//www.gushi.in/dark_flow"))
        assertEquals(Route.SitePage("/market_replay?date=2026-11-06", "复盘"), Router.route("https://www.gushi.in/market_replay?date=2026-11-06"))
        assertTrue(Router.route("https://www.gushi.in/ai_wencai_workbench") is Route.Web)
        assertTrue(Router.route("https://www.gushi.in/quant_points_payment") is Route.Web)
        assertEquals(Route.Topic(123, null), Router.route("https://www.gushi.in/topic/123"))
        assertEquals(Route.Topic(123, 8), Router.route("/topic/123?floor=8"))
        assertEquals(Route.Forum(5), Router.route("https://www.gushi.in/forum/5"))
        assertEquals(Route.Tab(Router.TAB_QUANT), Router.route("https://i.gushi.in/"))
        assertEquals(Route.Stock("600519"), Router.route("https://i.gushi.in/stock?code=600519"))
        assertTrue(Router.route("https://i.gushi.in/some/page") is Route.Web)
        assertTrue(Router.route("https://cdn.gushi.in/x") is Route.Web)
        assertEquals(Route.Tab(Router.TAB_CHAT), Router.route("https://www.gushi.in/online_chat"))
        assertTrue(Router.route("https://www.gushi.in/img/a.png") is Route.Image)
        assertTrue(Router.route("https://www.gushi.in/upload/f.zip") is Route.Download)
        assertEquals(Route.SitePage("/point_gift_wallet", "我的钱包"), Router.route("https://WWW.GUSHI.IN/point_gift_wallet"))
    }

    @Test fun externalLinksGoToSystem() {
        assertTrue(Router.route("https://github.com/x") is Route.External)
        assertTrue(Router.route("https://gushi.in.evil.com/") is Route.External)
        assertTrue(Router.route("https://notgushi.in/") is Route.External)
        assertTrue(Router.route("mailto:a@b.c") is Route.External)
        assertEquals(Route.None, Router.route("#top"))
        assertEquals(Route.None, Router.route("javascript:void(0)"))
    }

    private val darkStock = """{"ok":1,"mode":"stock","date":"2026-11-06","requested":"20261106","total":41,"page":1,"page_size":20,"updated_at":"2026-11-06 15:40","stale":0,
        "rows":[[1,"600519","贵州茅台",1500.5,-1.23,523000000,-120000000,403000000,12.5,"白酒","白酒概念"],
                [2,"000001","平安银行",11.2,0.5,-30000000,10000000,-20000000,null,"银行",""]]}"""
    private val darkSector = """{"ok":1,"mode":"sector","date":"2026-11-06","total":1,"page":1,"page_size":20,
        "rows":[[1,"BK001","光伏设备",2.1,900000000,100000000,1000000000,30.1,55.5,"隆基绿能","601012"]]}"""
    private val darkEmpty = """{"ok":1,"empty":1,"message":"当天暂无数据","latest":"20261106","rows":[]}"""

    @Test fun darkFlowStock() {
        val p = SiteData.darkFlow(darkStock)
        assertTrue(p.ok); assertEquals(2, p.rows.size); assertEquals(3, p.pages)
        val r = p.rows[0]
        assertEquals("贵州茅台", r.name); assertEquals(-1.23, r.change!!, 1e-9); assertEquals("5.2300", SiteData.yi(r.dark))
        assertEquals("白酒", r.industry); assertNull(p.rows[1].activity)
        assertEquals("4.9300", SiteData.yi(p.darkSum))
    }

    @Test fun darkFlowSectorAndEmpty() {
        val s = SiteData.darkFlow(darkSector).rows[0]
        assertEquals("光伏设备", s.name); assertNull(s.price); assertEquals(2.1, s.change!!, 1e-9)
        assertEquals("601012", s.leaderCode); assertEquals(55.5, s.inflowRatio!!, 1e-9)
        val e = SiteData.darkFlow(darkEmpty)
        assertTrue(e.empty); assertEquals("20261106", e.latest); assertTrue(e.rows.isEmpty())
        assertTrue(SiteData.darkFlowPath("20261106", "stock", "industry", 2, 20, 5, -1, "茅台").contains("search_all=1&q=%E8%8C%85%E5%8F%B0"))
    }

    @Test fun replay() {
        val j = """{"ok":true,"data":{"date":"2026-11-06","sections":{
          "counts":{"available":true,"value":{"up":32,"down":15}},
          "ladder":{"available":true,"value":{"stocks":[{"code":"600001","name":"A","boards":3,"time":1762393800,"theme":"光伏","onePrice":true},{"code":"600002","name":"B","boards":1,"time":1762393900,"theme":"电力"}],
                     "plates":[{"id":"p1","name":"光伏","count":1,"amount":250000000,"codes":["600001"]}]}},
          "reasons":{"available":true,"stale":true,"value":[{"name":"光伏","text":"政策","stocks":[{"code":"600001","name":"A","reason":"订单","text":"详细"}]}]},
          "highlights":{"available":false},
          "withdrawals":{"available":true,"value":[{"code":"600003","name":"C","change":-3.2,"drawdown":12.5,"theme":"x"}]}}}}"""
        val r = SiteData.replay(j)
        assertEquals(32, r.up); assertEquals(15, r.down)
        assertEquals(2, r.ladder.size); assertTrue(r.ladder[0].onePrice); assertEquals(3, r.ladder[0].boards)
        assertEquals(setOf("600001"), r.plates[0].codes); assertEquals("2.50亿", SiteData.money(r.plates[0].amount))
        assertEquals("订单", r.reasons[0].stocks[0].reason); assertTrue("reasons" in r.stale)
        assertTrue("highlights" in r.unavailable); assertTrue(r.highlights.isEmpty())
        assertEquals(12.5, r.withdrawals[0].drawdown!!, 1e-9)
    }

    @Test(expected = ApiException::class) fun replayError() { SiteData.replay("""{"ok":false,"message":"日期无效"}""") }

    @Test fun themeListWholeCardLink() {
        val h = """<main><h1>题材库</h1><p>按热度排列</p><span>11-08 00:15 更新</span>
          <a href="/theme_library_detail/252"><span>1</span><b>光伏</b><i>辅材</i><em>热度 16.7万</em><s>·</s><em>涨停 5 家</em><u>-1.14%</u></a>
          <a href="/theme_library_detail/253"><span>2</span><b>短剧产业</b><em>热度 8万</em><em>涨停 3 家</em><small>持续火爆</small><u>+1.61%</u></a></main>"""
        val t = SiteData.themeList(h)
        assertNull(t.gate); assertEquals(2, t.themes.size); assertEquals("11-08 00:15 更新", t.updated)
        val a = t.themes[0]
        assertEquals(252L, a.id); assertEquals(1, a.rank); assertEquals("光伏", a.name); assertEquals(listOf("辅材"), a.tags)
        assertEquals("16.7万", a.heat); assertEquals("5 家", a.limitUp); assertEquals(-1.14, a.change!!, 1e-9)
        assertEquals("持续火爆", t.themes[1].badge); assertEquals(1.61, t.themes[1].change!!, 1e-9)
    }

    @Test fun themeListNameOnlyLink() {
        val h = """<main><div class="c"><span>14</span><a href="/theme_library_detail/9">算力租赁概念</a><em>热度 1万</em><em>涨停 2 家</em><b>9↑</b><u>-2.37%</u></div>
          <div class="c"><span>15</span><a href="/theme_library_detail/10">字节跳动概念</a><em>热度 8975</em><u>-2.33%</u></div></main>"""
        val t = SiteData.themeList(h)
        assertEquals(2, t.themes.size)
        assertEquals(14, t.themes[0].rank); assertEquals("9↑", t.themes[0].badge); assertEquals("1万", t.themes[0].heat)
        assertEquals("8975", t.themes[1].heat)
    }

    @Test fun themeListGateFromRealLoggedOutPage() {
        val html = javaClass.classLoader!!.getResource("site/theme_library.html")!!.readText()
        val t = SiteData.themeList(html)
        assertNotNull(t.gate); assertTrue(t.themes.isEmpty())
    }

    private fun m(id: String, ts: Long) = ChatMessage(id, 1, "u", id, ts, "c$id", null, null, null, null, false, null, false)

    @Test fun chatPatchKeepsListInPlace() {
        val cur = mutableListOf(m("1", 1), m("2", 2), m("3", 3))
        val first = cur[0]
        val target = Chat.merge(cur, listOf(m("4", 4), m("5", 5), m("3", 3)))
        Chat.patch(cur, target)
        assertEquals(listOf("1", "2", "3", "4", "5"), cur.map { it.id })
        assertSame(first, cur[0])
        // 中间插一条、删一条
        Chat.patch(cur, listOf(m("1", 1), m("2", 2), m("2b", 2), m("4", 4), m("5", 5)))
        assertEquals(listOf("1", "2", "2b", "4", "5"), cur.map { it.id })
    }
}
