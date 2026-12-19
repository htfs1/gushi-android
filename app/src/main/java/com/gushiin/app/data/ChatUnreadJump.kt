package com.gushiin.app.data

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * 聊天室的未读位置。
 *
 * 网站自己有标记：服务器记每个人看到哪一条（seen 接口 POST through=时间戳），
 * search?mode=unread 返回 all_unread 和 unread_cursor（"ts:id"，最早一条未读），网页 jumpToUnread
 * 拿它去 history?direction=around 拉一页，再在 id 等于它的那条前面画「以下是新消息」。
 *
 * 2.1.18：search 返回的 cursor 时间戳只保留 6 位小数（1794796463.586993），history 里同一条的 cursor
 * 是 1794796463.58699297904968262，按数值比它反而更小。2.1.17 按数值找"第一条不早于它的"，
 * 就跳过了真正的第一条未读，分隔线落到下一条。现在先按 id 找，再按 6 位小数比较。
 *
 * 网站接口拿不到时（没有 search 地址、请求失败），App 在本地记"上次读到的最后一条"（见 [ChatReadMark]），
 * 从它后面第一条别人发的开始算未读。
 */
object ChatUnreadJump {
    private val HEX16 = Regex("[a-f0-9]{16}")

    internal fun key(c: String): Pair<BigDecimal, String>? {
        val i = c.lastIndexOf(':'); if (i <= 0) return null
        val ts = c.substring(0, i).toBigDecimalOrNull() ?: return null
        return ts.setScale(6, RoundingMode.HALF_UP) to c.substring(i + 1)
    }

    private fun cmp(a: Pair<BigDecimal, String>, b: Pair<BigDecimal, String>): Int {
        val c = a.first.compareTo(b.first)
        return if (c != 0) c else a.second.compareTo(b.second)
    }

    fun idOf(cursor: String): String? = cursor.substringAfterLast(':', "").takeIf { it.matches(HEX16) }

    private fun real(messages: List<ChatMessage>) = messages.filter { !it.id.startsWith("local-") }

    /** 服务器给的 unread_cursor 就是第一条未读：先按 id 找，找不到（被撤回了）再找第一条不早于它的 */
    fun firstUnreadId(messages: List<ChatMessage>, cursor: String): String? {
        val list = real(messages)
        idOf(cursor)?.let { id -> list.firstOrNull { it.id == id }?.let { return it.id } }
        val k = key(cursor) ?: return null
        return list.firstOrNull { m -> key(m.cursor)?.let { cmp(it, k) >= 0 } ?: false }?.id
    }

    /** 本地记的"上次读到的最后一条"：它后面第一条别人发的就是第一条未读；自己发的不算未读 */
    fun firstAfterRead(messages: List<ChatMessage>, lastRead: String, myUid: Long): String? {
        val list = real(messages)
        val id = idOf(lastRead)
        val i = if (id == null) -1 else list.indexOfFirst { it.id == id }
        val after = if (i >= 0) list.drop(i + 1) else {
            val k = key(lastRead) ?: return null
            list.filter { m -> key(m.cursor)?.let { cmp(it, k) > 0 } ?: false }
        }
        return after.firstOrNull { it.uid != myUid }?.id
    }

    /** 已加载的消息够不够得着 cursor 这一条：它在列表里，或者最早一条已经不晚于它 */
    fun covers(messages: List<ChatMessage>, cursor: String): Boolean {
        val list = real(messages)
        if (list.isEmpty()) return false
        idOf(cursor)?.let { id -> if (list.any { it.id == id }) return true }
        val k = key(cursor) ?: return true
        val oldest = key(list.first().cursor) ?: return true
        return cmp(oldest, k) <= 0
    }
}

/** 本地记的聊天室已读位置：每个账号一条，存最后看到的那条消息的 cursor（"ts:id"） */
object ChatReadMark {
    private const val PREF = "chat_read"
    private fun prefs() = Api.appCtx?.getSharedPreferences(PREF, 0)
    fun get(uid: Long): String? = prefs()?.getString("u$uid", null)?.ifBlank { null }
    fun put(uid: Long, cursor: String) { prefs()?.edit()?.putString("u$uid", cursor)?.apply() }
    internal fun clearForTest() { prefs()?.edit()?.clear()?.commit() }
}
