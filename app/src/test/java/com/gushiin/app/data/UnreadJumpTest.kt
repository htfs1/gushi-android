package com.gushiin.app.data

import org.junit.Assert.*
import org.junit.Test

/**
 * 2.1.13 第 2 项：进帖子跳到「以下为新回复」/ 指定楼层 / 上次读到的位置；聊天室跳到第一条未读。
 * topic1439_unread.html 是登录后取的真实帖子页，未读分隔条在 post-10615 之前。
 */
class UnreadJumpTest {
    private val live by lazy { javaClass.classLoader!!.getResource("live/topic1439_unread.html")!!.readText() }
    private val t by lazy { Parser.topic(live, 1439) }
    private val now = 1_763_200_000_000L

    @Test fun jumpsToServerUnreadSplit() {
        val i = TopicJump.targetIndex(t.posts, null, t.unreadFrom)
        assertTrue(i > 0)
        assertEquals("post-10615", t.posts[i].domId)
    }

    @Test fun floorInLinkWins() {
        val target = t.posts.last { it.floor != null }
        val i = TopicJump.targetIndex(t.posts, target.floor, t.unreadFrom)
        assertEquals(target.domId, t.posts[i].domId)
    }

    @Test fun missingFloorFallsBackToUnread() {
        val i = TopicJump.targetIndex(t.posts, 99999, t.unreadFrom)
        assertEquals("post-10615", t.posts[i].domId)
    }

    @Test fun savedPositionWhenNoUnread() {
        val p = t.posts[3]
        val i = TopicJump.targetIndex(t.posts, null, null, TopicJump.Saved(p.domId, now))
        assertEquals(3, i)
        // 分隔条指向主楼（不该发生）时不跳主楼
        assertEquals(-1, TopicJump.targetIndex(t.posts, null, t.posts[0].domId))
        // 保存的是主楼也不跳
        assertEquals(-1, TopicJump.targetIndex(t.posts, null, null, TopicJump.Saved(t.posts[0].domId, now)))
        assertEquals(-1, TopicJump.targetIndex(t.posts, null, null, TopicJump.Saved("post-0", now)))
    }

    @Test fun savedExpiresAfter30Days() {
        val s = TopicJump.Saved("post-10615", now)
        val enc = TopicJump.encode(s)
        assertEquals(s, TopicJump.decode(enc, now + TopicJump.KEEP_MS - 1))
        assertNull(TopicJump.decode(enc, now + TopicJump.KEEP_MS))
        assertNull(TopicJump.decode(null, now))
        assertNull(TopicJump.decode("abc", now))
        assertNull(TopicJump.decode("|post-1", now))
    }

    @Test fun saveRulesLikeSite() {
        assertNull("在顶上不记", TopicJump.toSave(0, false, t.posts, now))
        assertNull("读到底清掉", TopicJump.toSave(4, true, t.posts, now))
        assertEquals(t.posts[4].domId, TopicJump.toSave(4, false, t.posts, now)!!.domId)
        assertNull(TopicJump.toSave(9999, false, t.posts, now))
    }

    private fun msg(id: String, cursor: String) = ChatMessage(id, 1, "u", "t", 0, cursor, null, null, null, null, false, null, false)

    @Test fun chatFirstUnreadExactAndAfter() {
        val ms = listOf(
            msg("a", "1763200000.100:aaaaaaaaaaaaaaaa"),
            msg("b", "1763200001.500:bbbbbbbbbbbbbbbb"),
            msg("c", "1763200002.000:cccccccccccccccc"),
        )
        assertEquals("b", ChatUnreadJump.firstUnreadId(ms, "1763200001.500:bbbbbbbbbbbbbbbb"))
        // 游标那条不在这一页：取第一条不早于它的
        assertEquals("c", ChatUnreadJump.firstUnreadId(ms, "1763200001.700:dddddddddddddddd"))
        // 时间戳一样按 id 比
        assertEquals("b", ChatUnreadJump.firstUnreadId(ms, "1763200001.5:0000000000000000"))
        assertNull(ChatUnreadJump.firstUnreadId(ms, "1763200009:ffffffffffffffff"))
        assertNull(ChatUnreadJump.firstUnreadId(ms, "bad"))
    }

    @Test fun chatUnreadCursorLikeSite() {
        assertEquals("1763200001.5:bbbbbbbbbbbbbbbb",
            Chat.unreadCursorOf("""{"ok":true,"unread_cursor":"1763200001.5:bbbbbbbbbbbbbbbb","all_unread":3}"""))
        // 没有游标、也没有未读：不跳
        assertNull(Chat.unreadCursorOf("""{"ok":true,"unread_cursor":null,"all_unread":0,"messages":[]}"""))
        // 没有游标但有未读：拿最旧一条
        assertEquals("1763200000.1:aaaaaaaaaaaaaaaa", Chat.unreadCursorOf(
            """{"ok":true,"all_unread":2,"messages":[{"id":"bbbbbbbbbbbbbbbb","ts":1763200001.5},{"id":"aaaaaaaaaaaaaaaa","ts":1763200000.1}]}"""))
    }

    @Test fun chatUnreadCount() {
        val u = Chat.unreadOf("""{"ok":true,"all_unread":4,"mentions_unread":1,"latest_unread_ts":1763200002.25}""")
        assertEquals(4, u.all); assertEquals(1, u.mentions); assertEquals(1763200002L, u.latestTs)
    }
}
