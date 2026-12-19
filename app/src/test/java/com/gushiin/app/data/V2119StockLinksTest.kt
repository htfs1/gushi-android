package com.gushiin.app.data

import org.junit.Assert.*
import org.junit.Test

/** 2.1.19：聊天室（和帖子、私信）里的股票代码、名称识别成链接 */
class V2119StockLinksTest {
    private fun codes(s: String, skip: List<IntRange> = emptyList()) = StockLinks.find(s, skip).map { s.substring(it.start, it.end) to it.code }

    @Test fun bundledTableLoaded() {
        val d = StockDict.get()
        assertTrue("代码表应该有 5000 只以上，实际 ${d.codes.size}", d.codes.size > 5000)
        assertEquals("日出东方", d.codes["603366"])
        assertEquals("600519", d.names["贵州茅台"])
    }

    @Test fun codeForms() {
        assertEquals(listOf("603366" to "603366"), codes("看好603366明天"))
        assertEquals(listOf("sh603366" to "603366"), codes("sh603366今天放量"))
        assertEquals(listOf("SZ000001" to "000001"), codes("关注 SZ000001"))
        assertEquals(listOf("603366.SH" to "603366"), codes("603366.SH 主力流入"))
        assertEquals(listOf("sh.600519" to "600519"), codes("sh.600519"))
        assertEquals(listOf("300750" to "300750", "600519" to "600519"), codes("300750、600519两只"))
        assertEquals(listOf("日出东方" to "603366", "603366" to "603366"), codes("日出东方(603366)"))
        // 名称跟在链接里
        val h = StockLinks.find("603366").single()
        assertEquals("日出东方", h.name)
    }

    @Test fun notStocks() {
        for (s in listOf(
            "电话13800138000", "订单号1234567890", "价格600000元", "成交额 600519 万", "603366.5", "现价 600519.00",
            "2026-12-02", "20261202", "https://www.gushi.in/topic/603366", "/stock/600519", "#603366", "@600519",
            "¥600519", "600519%", "1,600,519", "000000", "123456", "sz603366", "sh000001x", "a600519", "600519abc", "12:30:00",
            "post-600519", "id=600519",
        )) assertEquals("「$s」不该认成股票", emptyList<Pair<String, String>>(), codes(s).filter { it.first.any(Char::isDigit) })
    }

    @Test fun names() {
        assertEquals(listOf("日出东方" to "603366"), codes("日出东方今天涨停了"))
        assertEquals(listOf("贵州茅台" to "600519", "宁德时代" to "300750"), codes("贵州茅台和宁德时代谁强"))
        // 名称后面紧跟代码：两个各自是链接，不重叠
        val both = codes("日出东方603366")
        assertEquals(listOf("日出东方" to "603366", "603366" to "603366"), both)
        // 和普通词重名的不认
        assertTrue(codes("机器人板块又起来了，太阳能也跟").isEmpty())
        // @后面是用户名，不认
        assertTrue(codes("@贵州茅台 你好").none { it.first == "贵州茅台" })
        // 两个字的名称太容易撞词，不认
        assertTrue(StockDict.get().names.keys.all { it.length >= 3 })
    }

    @Test fun skipsLinkRanges() {
        val s = "看 https://x.com/q?code=600519 和 603366"
        val url = Regex("https?://\\S+").find(s)!!.range
        assertEquals(listOf("603366" to "603366"), codes(s, listOf(url)))
    }

    @Test fun urlRoundTripAndRouter() {
        val u = StockLinks.url("603366", "日出东方")
        assertEquals("603366" to "日出东方", StockLinks.parse(u))
        val r = Router.route(u, null)
        assertEquals(Router.Route.Stock("603366", "日出东方"), r)
        assertNull(StockLinks.parse("gushi-stock:abc"))
    }

    @Test fun learnAddsUnknownOnly() {
        StockDict.learn("920999", "测试新股份")
        assertEquals("920999", StockDict.get().names["测试新股份"])
        StockDict.learn("603366", "别的名字")
        assertEquals("日出东方", StockDict.get().codes["603366"])
        StockDict.learn("******", "******")
    }
}
