package com.gushiin.app.data

import com.gushiin.app.ui.ReadMarks
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.2.1：打赏框、表情、查看等级只一个、列表未读 */
class V221Test {
    private fun like(topic: Boolean, my: Int? = 20, opts: List<Int> = emptyList()) =
        LikeInfo("/like", emptyList(), false, 3, false, false, options = opts, isTopic = topic, myPoints = my)

    @Test fun tipOptions() {
        assertEquals(listOf(1, 5, 10, 30), LikeTip.options(like(true)))
        assertEquals(listOf(0, 1, 5, 10, 30), LikeTip.options(like(false)))
        assertNull(LikeTip.check(like(true), 10))
        assertEquals("至少打赏 1 积分", LikeTip.check(like(true), 0))
        assertTrue(LikeTip.check(like(true), 30)!!.startsWith("积分不足"))
        assertNull(LikeTip.check(like(false), 0))
    }

    @Test fun dreamEmojiIsInline() {
        val img = Jsoup.parse("<img src=\"https://www.gushi.in/static/dream_emoji/majiang/fa.png\" alt=\"發\">").selectFirst("img")!!
        assertTrue(Parser.isEmoji(img, img.attr("src")))
        val pic = Jsoup.parse("<img src=\"https://www.gushi.in/upload/a.png\">").selectFirst("img")!!
        assertFalse(Parser.isEmoji(pic, pic.attr("src")))
    }

    private fun spec(vararg extra: FormField) = FormSpec("/topic/create", "post", listOf(
        FormField("_csrf", "hidden", "t"),
        FormField("node_id", "select", "1", options = listOf("1" to "最好的地方", "9" to "纯净水")),
        FormField("title", "text", ""),
        FormField("content", "textarea", ""),
    ) + extra)

    /** 网页自己的下拉框不叫 view_level：只留它一个，不再补 view_level，提交它的值 */
    @Test fun pageLevelUnderOtherNameIsTheOnlyOne() {
        val f = FormField("min_trust_level", "select", "", label = "查看最低等级",
            options = listOf("" to "不限制", "0" to "TL0", "1" to "TL1"))
        val items = TopicExtras.items(spec(f))
        assertEquals(0, items.count { it.name == "view_level" })
        assertEquals(1, items.count { TopicExtras.isLevel(it) })
        val ln = TopicExtras.levelName(items)
        assertEquals("min_trust_level", ln)
        val out = TopicExtras.ensureViewLevel(TopicExtras.merge(listOf("_csrf" to "t"), items, mapOf(ln to listOf("1"))), ln, f.options)
        assertEquals(listOf("1"), out.filter { it.first == ln }.map { it.second })
        assertFalse(out.any { it.first == "view_level" })
    }

    @Test fun unreadMarkInList() {
        val li = """<ul><li class="post-item"><div class="post-title-row"><a href="/topic/12">t</a><span class="topic-unread">• 未读</span></div></li></ul>"""
        val d = Jsoup.parse(li).selectFirst("li")!!
        assertTrue(d.select("[class*=unread]").isNotEmpty())
        assertTrue(ReadMarks.isNew(3, 5))
        assertFalse(ReadMarks.isNew(-1, 5))
        assertFalse(ReadMarks.isNew(5, 5))
    }
}
