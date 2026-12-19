package com.gushiin.app.data

import org.junit.Assert.*
import org.junit.Test

/**
 * 2.1.18：聊天室第一条未读。
 * 网站 search?mode=unread 给的 unread_cursor 只有 6 位小数（1794796463.586993），
 * history 里同一条的 cursor 是 1794796463.58699297904968262，按数值比反而更小。
 * 2.1.17 因此跳过真正的第一条未读，分隔线落到下一条。
 */
class ChatUnread2118Test {
    private fun msg(id: String, cursor: String, uid: Long = 1) = ChatMessage(id, uid, "u", "t", 0, cursor, null, null, null, null, false, null, false)

    private val a = "00000000000000a1"; private val b = "00000000000000b2"; private val c = "00000000000000c3"
    private val ms = listOf(
        msg(a, "1794796400.12345697904968262:$a"),
        msg(b, "1794796463.58699297904968262:$b"),
        msg(c, "1794796470.00000012000000000:$c", uid = 167),
    )

    @Test fun serverCursorWithShortDecimalsHitsTheRightMessage() {
        // 2.1.17 这里得到的是 c
        assertEquals(b, ChatUnreadJump.firstUnreadId(ms, "1794796463.586993:$b"))
        // id 被撤回、不在列表里：按 6 位小数比，仍然落在同一条
        assertEquals(b, ChatUnreadJump.firstUnreadId(listOf(ms[0], ms[1]), "1794796463.586993:00000000000000a0"))
    }

    @Test fun localReadMarkStartsAfterItAndSkipsMyOwn() {
        assertEquals(b, ChatUnreadJump.firstAfterRead(ms, ms[0].cursor, 167))
        // 上次读到 b，后面只有自己发的 c：没有未读
        assertNull(ChatUnreadJump.firstAfterRead(ms, ms[1].cursor, 167))
        // 读到最新一条：没有未读
        assertNull(ChatUnreadJump.firstAfterRead(ms, ms[2].cursor, 167))
        // 记的那条不在列表里（被撤回）：按时间找它后面的
        assertEquals(b, ChatUnreadJump.firstAfterRead(ms, "1794796450.5:00000000000000ee", 167))
    }

    @Test fun coversTellsWhetherToLoadOlderPages() {
        assertTrue(ChatUnreadJump.covers(ms, ms[1].cursor))
        assertTrue(ChatUnreadJump.covers(ms, "1794796463.586993:$b"))
        assertFalse(ChatUnreadJump.covers(ms.drop(1), ms[0].cursor))
        assertFalse(ChatUnreadJump.covers(emptyList(), ms[0].cursor))
    }
}
