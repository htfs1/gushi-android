package com.gushiin.app.data

import org.json.JSONObject

/**
 * 系统通知用的纯逻辑（不碰 Android，方便单元测试）。
 * 数据来自网站铃铛面板的接口 GET /ucm_notifications（plugins.js 的 user_avatar_menu）：
 * {"ok":true,"total":N,"items":[{"id","url","kind","label","text","time","unread","sender_id"}]}。只读，不标已读。
 */
object NoticeAlerts {
    data class Item(
        val id: Long, val url: String, val kind: String, val label: String,
        val text: String, val time: String, val unread: Boolean, val senderId: Long,
    ) {
        /** 去重用的键：有 id 用「类型:id」，私信这类没有 id 的用链接加文字 */
        val key: String get() = if (id > 0) "$kind:$id" else "$kind:~" + Integer.toHexString((url + "|" + text).hashCode())
    }

    data class Feed(val ok: Boolean, val total: Int, val items: List<Item>)

    /** 「我的」里可选的查询间隔（分钟）。WorkManager 周期任务最短 15 分钟 */
    val INTERVALS = listOf(15, 30, 60, 120, 360)
    const val MIN_INTERVAL = 15
    const val KEEP_SEEN = 300

    fun clampInterval(m: Int) = if (m < MIN_INTERVAL) MIN_INTERVAL else m

    fun intervalLabel(m: Int) = if (m % 60 == 0) "${m / 60} 小时" else "$m 分钟"

    fun nextInterval(m: Int): Int { val i = INTERVALS.indexOf(m); return INTERVALS[if (i < 0) 0 else (i + 1) % INTERVALS.size] }

    fun parse(json: String): Feed {
        val o = runCatching { JSONObject(json) }.getOrNull() ?: return Feed(false, 0, emptyList())
        val arr = o.optJSONArray("items")
        val items = (0 until (arr?.length() ?: 0)).mapNotNull { i ->
            val it = arr!!.optJSONObject(i) ?: return@mapNotNull null
            val text = it.optString("text").trim()
            if (text.isEmpty()) return@mapNotNull null
            Item(it.optLong("id"), it.optString("url"), it.optString("kind"), it.optString("label").trim(), text,
                it.optString("time").trim(), it.optBoolean("unread", true), it.optLong("sender_id"))
        }
        return Feed(o.optBoolean("ok", false), o.optInt("total", items.count { it.unread }), items)
    }

    /** 这次要弹的：未读、以前没弹过的 */
    fun fresh(feed: Feed, seen: Collection<String>): List<Item> {
        val s = seen.toHashSet()
        return feed.items.filter { it.unread && it.key !in s }.distinctBy { it.key }
    }

    /** 记下弹过的键：去重，新的放最后，只留最近 [cap] 个 */
    fun remember(seen: List<String>, add: List<String>, cap: Int = KEEP_SEEN): List<String> {
        val out = LinkedHashSet<String>()
        (seen + add).forEach { out.remove(it); out.add(it) }
        return out.toList().takeLast(cap)
    }

    fun encodeSeen(l: List<String>) = l.joinToString("\n")
    fun decodeSeen(s: String?) = s?.split('\n')?.filter { it.isNotBlank() } ?: emptyList()

    /** 通知链接补成完整地址；空的或站外的就进通知页 */
    fun linkOf(item: Item, userId: Long?): String {
        val u = item.url.trim()
        val fallback = Parser.BASE + (if (userId != null) "/user/$userId?tab=notifications" else "/")
        return when {
            u.isEmpty() || u == "#" -> fallback
            u.startsWith("/") && !u.startsWith("//") -> Parser.BASE + u
            u.startsWith("https://www.gushi.in/") || u.startsWith("https://gushi.in/") -> u
            else -> fallback
        }
    }

    /** 通知标题：网站给的类型名（回复、点赞、私信……），没有就用 App 名 */
    fun titleOf(item: Item) = item.label.ifBlank { "牛来股市社区" }
}
