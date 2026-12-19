package com.gushiin.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.2：发帖插入股票（quote_embed，topic/2064） */
class V22StockEmbedTest {
    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()

    private fun allBlocks(bs: List<Block>): List<Block> = bs.flatMap { b ->
        when (b) {
            is Block.Quote -> listOf(b) + allBlocks(b.blocks)
            is Block.ListItem -> listOf(b) + allBlocks(b.blocks)
            else -> listOf(b)
        }
    }

    @Test fun topic2064CardsBecomeStockBlocks() {
        val page = Parser.topic(res("topic2064.html"), 2064)
        val embeds = page.posts.flatMap { allBlocks(it.blocks) }.filterIsInstance<Block.StockEmbed>()
        assertEquals(listOf(Block.StockEmbed("301226", false), Block.StockEmbed("300520", true)), embeds)
        // 卡片里的「分时 日线 -- 正在获取行情…」不能当成正文文字
        val text = page.posts.flatMap { it.blocks }.filterIsInstance<Block.Para>().joinToString("\n") { p -> p.spans.joinToString("") { it.text } }
        assertFalse(text.contains("正在获取行情"))
    }

    @Test fun displayCodeLikeSite() {
        assertEquals("600519", QuoteEmbed.Hit("600519", "贵州茅台", "sh", "stock").display)
        assertEquals("sh000001", QuoteEmbed.Hit("000001", "上证指数", "sh", "index").display)
        assertEquals("000001", QuoteEmbed.Hit("000001", "平安银行", "sz", "stock").display)
        assertEquals("sz399001", QuoteEmbed.Hit("399001", "深证成指", "sz", "index").display)
        assertEquals("sh510300", QuoteEmbed.Hit("510300", "沪深300ETF", "sh", "fund").display)
    }

    @Test fun markerAndInsertLikeSite() {
        val h = QuoteEmbed.Hit("301226", "祥明智能", "sz", "stock")
        assertEquals("[行情 301226 分时]", QuoteEmbed.marker(h, false))
        assertEquals("[行情 301226 日线]", QuoteEmbed.marker(h, true))
        assertEquals("看这只\n[行情 301226 分时]\n后面" to 19, QuoteEmbed.insert("看这只后面", 3, 3, "[行情 301226 分时]"))
        assertEquals("[行情 301226 分时]" to 14, QuoteEmbed.insert("", 0, 0, "[行情 301226 分时]"))
        assertEquals("a\n[行情 301226 分时]\nb", QuoteEmbed.insert("a\nb", 2, 2, "[行情 301226 分时]").first)
    }

    @Test fun parseSearchResponse() {
        val r = QuoteEmbed.parseSearch("""{"ok":true,"items":[{"code":"600519","name":"贵州茅台","market":"sh","kind":"stock"},{"code":"000001","name":"上证指数","market":"sh","kind":"index"}]}""")
        assertTrue(r.ok)
        assertEquals(listOf("600519", "sh000001"), r.items.map { it.display })
        val no = QuoteEmbed.parseSearch("""{"ok":false,"message":"请先登录","items":[]}""")
        assertFalse(no.ok); assertEquals("请先登录", no.message)
        assertFalse(QuoteEmbed.parseSearch("<html>").ok)
    }

    @Test fun localPreviewRoundTrip() {
        val html = Markdown.toHtml("看看\n[行情 300520 日线]\n[行情 sh000001 分时]")
        val bs = Parser.content(org.jsoup.Jsoup.parseBodyFragment(html).body())
        assertEquals(listOf(Block.StockEmbed("300520", true), Block.StockEmbed("sh000001", false)), bs.filterIsInstance<Block.StockEmbed>())
        assertEquals("[行情 300520 日线]", Parser.plainText(bs.filterIsInstance<Block.StockEmbed>().take(1)))
    }

    @Test fun prefixedQuoteForIndex() {
        StockQuotes.clear()
        assertEquals("sh000001", StockQuotes.symbol("sh000001"))
        assertEquals("sz000001", StockQuotes.symbol("000001"))
        val f = MutableList(40) { "" }
        fun row(sym: String, name: String, code: String, price: String): String {
            val x = f.toMutableList(); x[1] = name; x[2] = code; x[3] = price; x[30] = "20261211150000"; x[31] = "1.00"; x[32] = "0.50"
            return "v_$sym=\"" + x.joinToString("~") + "\";"
        }
        val old = StockQuotes.fetcher
        try {
            StockQuotes.fetcher = { row("sh000001", "上证指数", "000001", "3300.00") + row("sz000001", "平安银行", "000001", "11.00") }
            val got = kotlinx.coroutines.runBlocking { StockQuotes.get(listOf("sh000001", "000001")) }
            assertEquals("上证指数", got["sh000001"]?.name)
            assertEquals("sh000001", got["sh000001"]?.code)
            assertEquals("平安银行", got["000001"]?.name)
        } finally { StockQuotes.fetcher = old; StockQuotes.clear() }
    }
}
