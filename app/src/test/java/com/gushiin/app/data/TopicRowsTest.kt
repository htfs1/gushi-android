package com.gushiin.app.data

import org.junit.Assert.*
import org.junit.Test

/**
 * 2.1.7：帖子详情里的「问号空楼」。
 * topic1439_unread.html 是 2026-11-09 用账号 HTFS 登录后取的 /topic/1439（_csrf 已换成 CSRFTEST），
 * 楼层之间有网站的未读分隔条 <li class="post-item unread-split"><span>以下为新回复</span></li>。
 * topic447_live / topic447p2_live 是同一天登录后取的两页长帖，用来测翻页合并。
 */
class TopicRowsTest {
    private fun res(n: String) = javaClass.classLoader!!.getResource("live/$n")!!.readText()
    private val live by lazy { res("topic1439_unread.html") }

    @Test fun unreadSplitIsNotAFloor() {
        val t = Parser.topic(live, 1439)
        t.posts.forEach { println("${it.domId} #${it.floor} ${it.author} main=${it.isMain} notice=${it.notice}") }
        assertTrue("没有 id 的节点不能当楼层", t.posts.none { it.domId.isEmpty() })
        assertTrue("不能有没作者的空楼", t.posts.none { it.author.isBlank() })
        assertEquals(1, t.posts.count { it.isMain })
        assertEquals("post-1439", t.posts.first().domId)
        assertTrue(t.posts.first().isMain)
        assertNull(t.posts.first().floor)
        assertTrue("楼层都有楼号", t.posts.drop(1).all { it.floor != null })
        assertEquals("post-10615", t.unreadFrom)
        assertEquals("以下为新回复", t.unreadLabel)
        assertTrue(t.skipped.isEmpty())
        // 和网站脚本一致：楼层 = li.post-item.post-entry
        val siteFloors = Parser.doc(live).select("li.post-item.post-entry").map { it.id() }.distinct()
        assertEquals(siteFloors.toSet(), t.posts.map { it.domId }.toSet())
    }

    @Test fun splitBetween6And7LikeScreenshot() {
        // 用户截图里分隔条在 #6 和 #7 之间：把它挪到 #7 前面
        val split = """<li class="post-item unread-split" aria-hidden="true"><span>以下为新回复</span></li>"""
        assertTrue(live.contains(split))
        val at = live.indexOf("<li class=\"post-item post-entry reply-quote-tree-reply\" id=\"post-10614\"")
        assertTrue(at > 0)
        val html = live.replace(split, "").let { it.substring(0, it.indexOf("<li class=\"post-item post-entry reply-quote-tree-reply\" id=\"post-10614\"")) + split + it.substring(it.indexOf("<li class=\"post-item post-entry reply-quote-tree-reply\" id=\"post-10614\"")) }
        val t = Parser.topic(html, 1439)
        assertEquals("post-10614", t.unreadFrom)
        val i6 = t.posts.indexOfFirst { it.floor == 6 }
        assertEquals(7, t.posts[i6 + 1].floor)
        assertEquals("abner-hoo", t.posts[i6 + 1].author)
        assertEquals(1, t.posts.count { it.isMain })
    }

    private fun wrap(items: String) = """<html><body><h1 class="post-content-title">T</h1><ul class="topic-post-list">
        <li class="post-item post-entry" id="post-9"><div class="post-info"><a class="post-author" href="/user/1">op</a></div><div class="post-content"><p>主楼</p></div></li>
        $items</ul></body></html>"""

    private fun reply(id: Int, floor: Int, who: String = "u$floor") =
        """<li class="post-item post-entry reply-quote-tree-reply" id="post-$id" data-floor="$floor"><div class="post-info"><a class="post-author" href="/user/$floor">$who</a><span class="post-time">刚刚</span></div><div class="post-content"><p>r$floor</p></div></li>"""

    @Test fun unknownNodesAreSkippedAndLogged() {
        val t = Parser.topic(wrap(reply(10, 1) + """<li class="post-item promo-box"><a href="/x">推荐阅读</a></li><li class="post-item" hidden></li>""" + reply(11, 2)), 9)
        assertEquals(listOf("post-9", "post-10", "post-11"), t.posts.map { it.domId })
        assertEquals(1, t.skipped.size)
        assertTrue(t.skipped.single().contains("promo-box"))
        assertTrue(t.skipped.single().contains("推荐阅读"))
    }

    @Test fun floorWithoutAuthorShowsSiteText() {
        val t = Parser.topic(wrap(reply(10, 1) +
            """<li class="post-item post-entry reply-quote-tree-reply" id="post-12" data-floor="2"><div class="post-body"><p class="post-deleted">该回复已删除</p></div></li>""" +
            """<li class="post-item post-entry reply-quote-tree-reply" id="post-13" data-floor="3"><div class="post-ops"><a class="post-floor">#3</a></div></li>"""), 9)
        val byId = t.posts.associateBy { it.domId }
        assertNull(byId.getValue("post-10").notice)
        assertEquals("该回复已删除", byId.getValue("post-12").notice)
        assertEquals(2, byId.getValue("post-12").floor)
        assertEquals("这一楼没有可显示的内容", byId.getValue("post-13").notice)
        assertEquals(2, t.skipped.size)
        assertFalse(byId.getValue("post-12").isMain)
    }

    @Test fun mainOnlyOnceAndOnTop() {
        // 主楼在页面里重复出现（比如另一个列表里又有一份），只要一次
        val html = wrap(reply(10, 1)).replace("</ul>", "</ul><ul class=\"x\"><li class=\"post-item post-entry\" id=\"post-9\"><div class=\"post-content\"><p>dup</p></div></li></ul>")
        val t = Parser.topic(html, 9)
        assertEquals(listOf("post-9", "post-10"), t.posts.map { it.domId })
        assertTrue(t.posts[0].isMain)
        assertFalse(t.posts[1].isMain)
    }

    // ---------------------------------------------------------------- 合并

    @Test fun refreshDoesNotDuplicate() {
        val t = Parser.topic(live, 1439)
        val list = t.posts.toMutableList()
        val add = TopicMerge.newPosts(list, t.posts)
        assertTrue(add.isEmpty())
        TopicMerge.apply(list, add)
        assertEquals(t.posts.size, list.size)
    }

    @Test fun pagesMergeByFloorId() {
        val p1 = Parser.topic(res("topic447_live.html"), 447)
        val p2 = Parser.topic(res("topic447p2_live.html"), 447)
        println("447 p1=${p1.posts.size} p2=${p2.posts.size} next=${p1.hasNext} unread=${p1.unreadFrom} skipped=${p1.skipped + p2.skipped}")
        assertTrue(p1.posts.first().isMain)
        assertEquals("post-447", p1.posts.first().domId)
        assertTrue(p2.posts.none { it.isMain })
        assertTrue(p1.posts.none { it.domId.isEmpty() || it.author.isBlank() })
        assertTrue(p2.posts.none { it.domId.isEmpty() || it.author.isBlank() })
        val list = p1.posts.toMutableList()
        TopicMerge.apply(list, TopicMerge.newPosts(list, p2.posts))
        TopicMerge.apply(list, TopicMerge.newPosts(list, p2.posts)) // 同一页再来一次
        assertEquals(list.map { it.domId }.distinct().size, list.size)
        assertEquals((p1.posts + p2.posts).map { it.domId }.toSet().size, list.size)
        assertEquals(1, list.count { it.isMain })
        assertTrue(list.first().isMain)
    }

    @Test fun mergeDropsEmptyIdsAndSecondMain() {
        fun p(id: String, main: Boolean = false, floor: Int? = null) =
            Post(id, floor, "a", null, null, false, null, null, null, 0, emptyList(), null, isMain = main)
        val list = mutableListOf(p("post-11", floor = 1))
        val add = TopicMerge.newPosts(list, listOf(p(""), p("post-11", floor = 1), p("post-12", floor = 2), p("post-9", main = true)))
        assertEquals(listOf("post-9", "post-12"), add.map { it.domId })
        TopicMerge.apply(list, add)
        assertEquals(listOf("post-9", "post-11", "post-12"), list.map { it.domId })
        // 再来一个主楼（不同 id 也不要）
        assertTrue(TopicMerge.newPosts(list, listOf(p("post-99", main = true))).isEmpty())
    }

    @Test fun replyFragmentSkipsSplit() {
        val frag = """<li class="post-item unread-split" aria-hidden="true"><span>以下为新回复</span></li>""" + reply(20, 9, "HTFS")
        val p = Parser.replyPost(frag)!!
        assertEquals("post-20", p.domId)
        assertEquals("HTFS", p.author)
    }
}
