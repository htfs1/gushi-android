package com.gushiin.app.data

import com.gushiin.app.ui.ChatState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.2.3：标记、附件卡片和积分判断、聊天室返回位置、行情小图数据 */
class V223Test {
    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()

    private fun allBlocks(bs: List<Block>): List<Block> = bs.flatMap { b ->
        when (b) {
            is Block.Quote -> listOf(b) + allBlocks(b.blocks)
            else -> listOf(b)
        }
    }

    // ---------------------------------------------------------------- 标记

    @Test fun listMarksGateFromSavedForum() {
        val page = Parser.topicList(res("wv_forum5.html"), "${Api.BASE}/forum/5")
        val gated = page.items.filter { t -> t.marks.any { it.kind == "gate" } }
        assertTrue("列表里应认出「需 TL1 查看」", gated.isNotEmpty())
        val m = gated.first().marks.first { it.kind == "gate" }
        assertEquals("需 TL1 查看", m.text)
        assertEquals("查看此主题需要 TL1", m.title)
        // 「🔥」和未读不算标记
        assertTrue(page.items.all { t -> t.marks.none { it.text == "🔥" || it.text.contains("未读") } })
    }

    @Test fun marksKinds() {
        val row = Parser.doc("""<div class="post-title-row"><a class="post-title" href="/topic/1">t</a>
            <span class="topic-management-badge topic-management-badge-digest">精华</span>
            <span class="topic-badge hot-topic-badge">🔥</span>
            <span class="user_level-topic-gate-badge" title="查看此主题需要 TL2">需 TL2 查看</span>
            <span class="point-gift-topic-badge point-gift-topic-badge-end">红包结束</span>
            <span class="topic-badge pinned">置顶</span></div>""").selectFirst(".post-title-row")
        val marks = Parser.marks(row)
        assertEquals(listOf("digest", "gate", "giftEnd"), marks.map { it.kind })
        assertEquals(listOf("精华", "需 TL2 查看", "红包结束"), marks.map { it.text })
    }

    private fun topicHtml(opExtra: String, title: String = "") = """<html><body><main><div class="topic-header"><div class="breadcrumb"><a href="/">首页</a><a href="/forum/1">最好的地方</a></div>
        <h1 class="post-content-title"><a href="/topic/2196">不知道自己的紫点选股是否和大家一样</a>$title</h1></div>
        <ul class="post-list topic-post-list"><li class="post-item post-entry" id="post-2196"><div class="post-body"><div class="post-head"><div class="post-info">
        <a class="post-title post-author" href="/user/153">aistxx</a><span class="topic-op-badge">楼主</span><span class="post-time">2026-12-15</span></div>
        <div class="post-ops"><span class="post-floor">主楼</span></div></div><div class="post-content"><p>正文</p></div>$opExtra</div></li>
        <li class="post-item" id="reply-20744"><div class="post-body"><div class="post-content"><p>回帖 <span class="user_level-topic-gate-badge">需 TL3 查看</span></p></div></div></li></ul></main>
        <aside class="sidebar"><span class="user_level-topic-gate-badge">需 TL9 查看</span></aside></body></html>"""

    @Test fun topicGateInMainPostByClass() {
        val p = Parser.topic(topicHtml("""<span class="user_level-topic-gate-badge" title="查看此主题需要 TL1">需 TL1 查看</span>"""), 2196)
        assertEquals(listOf("需 TL1 查看"), p.marks.map { it.text })
        assertEquals("gate", p.marks.single().kind)
        // 主楼里那块去掉了，不会再当正文显示
        val op = p.posts.first()
        assertFalse(Parser.plainText(op.blocks).contains("需 TL1 查看"))
    }

    @Test fun topicGateInMainPostByText() {
        val p = Parser.topic(topicHtml("""<div class="tl-topic-note"><svg></svg><span>需 TL1 查看</span></div>"""), 2196)
        assertEquals(listOf("需 TL1 查看"), p.marks.filter { it.kind == "gate" }.map { it.text })
    }

    @Test fun topicGateNotFromSidebarOrReplies() {
        val p = Parser.topic(topicHtml(""), 2196)
        assertTrue(p.marks.none { it.kind == "gate" })
    }

    @Test fun topicTitleMarksKeptWithGate() {
        val p = Parser.topic(topicHtml("""<span class="user_level-topic-gate-badge">需 TL1 查看</span>""",
            """<span class="topic-management-badge topic-management-badge-digest">精华</span><span class="topic-badge hot-topic-badge">🔥</span>"""), 2196)
        assertEquals(listOf("digest", "gate"), p.marks.map { it.kind })
    }

    @Test fun topic2064HasNoGate() {
        val p = Parser.topic(res("topic2064.html"), 2064)
        assertTrue(p.marks.none { it.kind == "gate" })
    }

    // ---------------------------------------------------------------- 附件

    @Test fun inlineAttachmentWithSize() {
        val p = Parser.topic(res("v223/topic2059.html"), 2059)
        val a = p.posts.flatMap { allBlocks(it.blocks) }.filterIsInstance<Block.Attachment>().first { it.plain }
        assertEquals("niulai-signal.user.js.zip", a.fileName)
        assertEquals("35.4 KB", a.size)
        assertTrue(a.url!!.startsWith("${Api.BASE}/attachment?f="))
        assertFalse(a.locked)
    }

    @Test fun downloadBoxNotInContentButBoxed() {
        val p = Parser.topic(res("v223/topic2149_guest.html"), 2149)
        assertTrue("「下载资源」框不再当正文卡片", p.posts.flatMap { allBlocks(it.blocks) }.filterIsInstance<Block.Attachment>().none { !it.plain })
        val box = p.downloads.single()
        assertTrue(box.locked)
        assertEquals("量化交易接口，烘托一波双十二的气氛 哈哈", box.title)
        assertTrue(box.links.any { it.first == "登录后购买下载" && it.second.endsWith("/login") })
        val b2 = Parser.topic(res("v223/topic2141_guest.html"), 2141).downloads.single()
        assertTrue(b2.links.any { it.first == "登录后回复并下载" })
    }

    @Test fun downloadNamesAndSizes() {
        assertEquals("niulai-signal.user.js.zip", Parser.attachmentName("/attachment?f=abc.zip1&name=niulai-signal.user.js.zip"))
        assertEquals("资料.png", Parser.attachmentName("/attachment?f=x&name=%E8%B5%84%E6%96%99.png"))
        assertEquals("a.zip", Download.dispositionName("attachment; filename=\"a.zip\""))
        assertEquals("a_b.txt", Download.safeName("a/b.txt"))
        assertEquals("349.5 KB", Download.sizeText(357_908))
    }

    // ---------------------------------------------------------------- 聊天室返回位置

    @Test fun chatParkIndexAndResume() {
        val ids = listOf("1", "2", "3", "4", "5")   // 时间正序，倒序列表第 0 项是 5
        val now = 10_000_000L
        val p = ChatState.Park("2", 37, false, 0, now)
        assertEquals(3, ChatState.parkIndex(p, ids))
        assertEquals(0, ChatState.parkIndex(p.copy(follow = true), ids))
        assertEquals(0, ChatState.parkIndex(p.copy(anchorId = "x"), ids))
        assertTrue(ChatState.resumable(p, now + 60_000, true))
        assertFalse("超过 30 分钟重新打开", ChatState.resumable(p, now + ChatState.PARK_MAX_MS + 1, true))
        assertFalse(ChatState.resumable(p, now + 1000, false))
        assertFalse(ChatState.resumable(null, now, true))
    }

    // ---------------------------------------------------------------- 行情小图

    @Test fun quoteMinuteData() {
        val r = QuoteChart.parse(res("v223/qe_301226_minute.json"))
        val d = (r as QuoteChart.Result.Ok).data
        assertFalse(d.day)
        assertEquals("301226", d.code); assertEquals("祥明智能", d.name)
        assertEquals(242, d.points.size)
        assertEquals(QuoteChart.Point("09:30", 30.21, 30.21, 48.0), d.points.first())
        assertEquals(29.99, d.quote!!.prevClose!!, 1e-9)
        assertEquals(30.39, d.quote!!.price!!, 1e-9)
    }

    @Test fun quoteDayData() {
        val d = (QuoteChart.parse(res("v223/qe_300520_day.json")) as QuoteChart.Result.Ok).data
        assertTrue(d.day)
        assertEquals(50, d.candles.size)
        assertEquals(QuoteChart.Candle("2026-10-12", 22.2, 22.35, 22.74, 21.84, 91726.0), d.candles.first())
        val ma5 = QuoteChart.movingAverage(d.candles.map { it.close }, 5)
        assertNull(ma5[3]); assertNotNull(ma5[4])
        assertEquals(d.candles.take(5).map { it.close }.average(), ma5[4]!!, 1e-9)
    }

    @Test fun quoteFailuresAndHelpers() {
        assertEquals(QuoteChart.Result.Fail("行情加载失败"), QuoteChart.parse("oops"))
        assertEquals(QuoteChart.Result.Fail("代码无效"), QuoteChart.parse("""{"ok":false,"message":"代码无效"}"""))
        assertEquals(QuoteChart.Result.Fail("暂无行情数据"), QuoteChart.parse("""{"ok":true,"points":[],"candles":[]}"""))
        val (lo, hi) = QuoteChart.niceRange(10.0, 10.0)
        assertTrue(lo < 10.0 && hi > 10.0)
        assertEquals(1.0, QuoteChart.volScale(emptyList()), 1e-9)
    }
}
