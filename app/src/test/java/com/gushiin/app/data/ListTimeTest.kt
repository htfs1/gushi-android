package com.gushiin.app.data

import org.junit.Assert.*
import org.junit.Test

/**
 * 2.2.2：列表时间。listtime/ 下是 2026-12-19 约 20:10（北京时间）未登录取的首页「新评论」「新帖子」和 /forum/1?p=3，
 * _csrf 已换成 0。取页时间用 NOW 近似，网页原文是服务端当时算的。
 */
class ListTimeTest {
    private fun res(n: String) = javaClass.classLoader!!.getResource("listtime/$n")!!.readText()
    private val NOW = 1797682000L

    @Test fun formatRules() {
        assertEquals("刚刚", ListTime.format(NOW - 30, NOW))
        assertEquals("7分钟前", ListTime.format(NOW - 7 * 60 - 5, NOW))
        assertEquals("9小时前", ListTime.format(NOW - 9 * 3600 - 100, NOW))
        assertEquals("23小时前", ListTime.format(NOW - 86399, NOW))
        assertEquals("昨天", ListTime.format(NOW - 86400, NOW))
        assertEquals("昨天", ListTime.format(NOW - 47 * 3600, NOW))
        assertEquals("2天前", ListTime.format(NOW - 48 * 3600, NOW))
        assertEquals("6天前", ListTime.format(NOW - 7 * 86400 + 60, NOW))
        assertEquals("2026-12-12", ListTime.format(1797077032, NOW))
        assertEquals("2026-12-10", ListTime.format(1796881961, NOW))
        // 未来时间（手机时钟慢）不出负数
        assertEquals("刚刚", ListTime.format(NOW + 500, NOW))
    }

    /** 每个时间都拿网页原文比对：取页到 NOW 之间只隔了几分钟，小时以上的写法应当一样 */
    @Test fun sameAsSiteText() {
        var n = 0
        // 各页的取页时间（文件保存时刻，秒）
        for ((f, now) in listOf("home_comment_20261219.html" to 1797682127L, "home_post_20261219.html" to 1797682208L, "forum1p3_20261219.html" to 1797682211L)) {
            val items = Parser.topicList(res(f)).items
            assertTrue(f, items.size >= 20)
            for (t in items) {
                assertNotNull("$f ${t.id} 没有时间戳", t.timeAt)
                assertNotNull(t.timeText)
                if (t.timeText!!.contains("分钟")) continue
                val e = now - t.timeAt!!
                if (e % 3600 in 0..30 || e % 3600 > 3570) continue // 刚好在进位边上
                assertEquals("$f 帖子 ${t.id}", t.timeText, ListTime.of(t, now))
                n++
            }
        }
        assertTrue(n > 50)
    }

    @Test fun postTimeVsReplyTime() {
        val comment = Parser.topicList(res("home_comment_20261219.html")).items
        val c = comment.first { it.id == 2260L }
        assertFalse("新评论列表的时间是最后回复时间", c.timeIsPost)
        assertEquals(1797680766L, c.timeAt)
        assertEquals("22分钟前", c.timeText)
        assertEquals("niulai", c.lastReplyUser)
        assertEquals(6, c.replyCount)
        assertEquals("最好的地方", c.forum)
        assertEquals("ssoo", c.author)
        assertTrue(comment.none { it.timeIsPost })

        val post = Parser.topicList(res("home_post_20261219.html")).items
        val p = post.first { it.id == 2260L }
        assertTrue("新帖子列表的时间是发帖时间", p.timeIsPost)
        assertEquals(1797659778L, p.timeAt)
        assertEquals("6小时前", p.timeText)
        assertEquals(1797680766L, p.activityAt) // 未读判断用的活动时间不变
        assertEquals("niulai", p.lastReplyUser)
        assertEquals(6, p.replyCount)
        assertTrue(post.all { it.timeIsPost })

        val forum = Parser.topicList(res("forum1p3_20261219.html")).items
        assertTrue(forum.none { it.timeIsPost })
        assertTrue(forum.all { it.forum == "最好的地方" && it.replyCount != null && it.lastReplyUser != null })
    }

    @Test fun fallsBackToSiteText() {
        val t = TopicSummary(1, "t", "a", null, null, null, null, 0, null, "12-03 22:55", null, false, badges = emptyList())
        assertEquals("12-03 22:55", ListTime.of(t, NOW))
        assertEquals("3小时前", ListTime.of(t.copy(timeAt = NOW - 3 * 3600 - 10), NOW))
    }
}
