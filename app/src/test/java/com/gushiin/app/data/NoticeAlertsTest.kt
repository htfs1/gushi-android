package com.gushiin.app.data

import org.junit.Assert.*
import org.junit.Test

/**
 * 2.1.13 第 4 项：系统通知的去重、链接、间隔。
 * JSON 形状照网站铃铛面板 GET /ucm_notifications 的返回（plugins.js user_avatar_menu 的 renderItems）。
 */
class NoticeAlertsTest {
    private val json = """{"ok":true,"total":3,"items":[
      {"id":901,"url":"/topic/1439#post-10615","kind":"reply","label":"回复","text":"bob 回复了你的帖子","time":"3分钟前","unread":true,"sender_id":5},
      {"id":902,"url":"/topic/1436","kind":"like","label":"点赞","text":"amy 赞了你的帖子","time":"1小时前","unread":true,"sender_id":6},
      {"id":0,"url":"/chat","kind":"pm","label":"","text":"你有一条新私信","time":"","unread":true,"sender_id":0},
      {"id":880,"url":"/topic/1000","kind":"reply","label":"回复","text":"旧的已读","time":"昨天","unread":false,"sender_id":5},
      {"id":903,"url":"/x","kind":"reply","label":"回复","text":"  ","unread":true}
    ]}"""

    @Test fun parseLikeBellPanel() {
        val f = NoticeAlerts.parse(json)
        assertTrue(f.ok); assertEquals(3, f.total)
        assertEquals(4, f.items.size) // 空文字的不要
        assertEquals("reply:901", f.items[0].key)
        assertTrue(f.items[2].key.startsWith("pm:~"))
        assertFalse(f.items[3].unread)
        assertFalse(NoticeAlerts.parse("<html>登录</html>").ok)
        assertFalse(NoticeAlerts.parse("""{"ok":false,"error":"login"}""").ok)
    }

    @Test fun onlyUnreadNotSeenBefore() {
        val f = NoticeAlerts.parse(json)
        val first = NoticeAlerts.fresh(f, emptyList())
        assertEquals(listOf("reply:901", "like:902", f.items[2].key), first.map { it.key })
        val seen = NoticeAlerts.remember(emptyList(), first.map { it.key })
        assertTrue("同一批不重复弹", NoticeAlerts.fresh(f, seen).isEmpty())
        val more = NoticeAlerts.parse(json.replace("\"id\":902", "\"id\":904"))
        assertEquals(listOf("like:904"), NoticeAlerts.fresh(more, seen).map { it.key })
    }

    @Test fun seenListIsCappedAndRoundTrips() {
        val l = NoticeAlerts.remember((1..10).map { "r:$it" }, listOf("r:3", "r:11"), cap = 5)
        assertEquals(listOf("r:7", "r:8", "r:9", "r:10", "r:3", "r:11").takeLast(5), l)
        assertEquals(l, NoticeAlerts.decodeSeen(NoticeAlerts.encodeSeen(l)))
        assertTrue(NoticeAlerts.decodeSeen(null).isEmpty())
    }

    @Test fun linkGoesToTopicOrNoticePage() {
        val f = NoticeAlerts.parse(json)
        assertEquals("https://www.gushi.in/topic/1439#post-10615", NoticeAlerts.linkOf(f.items[0], 167))
        val empty = f.items[0].copy(url = "")
        assertEquals("https://www.gushi.in/user/167?tab=notifications", NoticeAlerts.linkOf(empty, 167))
        assertEquals("https://www.gushi.in/user/167?tab=notifications", NoticeAlerts.linkOf(f.items[0].copy(url = "https://evil.example/x"), 167))
        assertEquals("https://www.gushi.in/user/167?tab=notifications", NoticeAlerts.linkOf(f.items[0].copy(url = "//evil.example/x"), 167))
        // 点开后 App 里走的路由
        assertTrue(Router.route(NoticeAlerts.linkOf(empty, 167), 167) is Router.Route.Notices)
        assertFalse(Router.route(NoticeAlerts.linkOf(f.items[0], 167), 167) is Router.Route.Notices)
        assertEquals("牛来股市社区", NoticeAlerts.titleOf(f.items[2]))
        assertEquals("回复", NoticeAlerts.titleOf(f.items[0]))
    }

    @Test fun intervalsAtLeast15Minutes() {
        assertEquals(15, NoticeAlerts.clampInterval(1))
        assertEquals(30, NoticeAlerts.clampInterval(30))
        assertTrue(NoticeAlerts.INTERVALS.all { it >= 15 })
        assertEquals(30, NoticeAlerts.nextInterval(15))
        assertEquals(15, NoticeAlerts.nextInterval(360))
        assertEquals(15, NoticeAlerts.nextInterval(7))
        assertEquals("15 分钟", NoticeAlerts.intervalLabel(15))
        assertEquals("2 小时", NoticeAlerts.intervalLabel(120))
    }
}
