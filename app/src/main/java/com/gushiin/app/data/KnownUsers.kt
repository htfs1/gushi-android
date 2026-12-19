package com.gushiin.app.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * 发私信时找人用的本地用户名录（2.1.17）。
 *
 * 网站没有按用户名查人的接口：顶栏搜索建议 /header_search_suggest 只回帖子，/search 只能搜标题、内容、回帖，
 * /user/<用户名> 是 404。所以 App 把浏览时见过的用户（帖子列表、帖子楼层、私信会话、用户主页）记下来，
 * 新建会话时按名字搜这里；名录里没有的人，可以直接输入用户 ID 或主页链接。
 * 存在本机，最多 400 人，最近见过的排前面。
 */
object KnownUsers {
    data class U(val id: Long, val name: String, val avatar: String?, val seen: Long)

    private const val MAX = 400
    private val map = LinkedHashMap<Long, U>()
    private var prefs: android.content.SharedPreferences? = null
    @Volatile private var dirty = false

    fun init(ctx: android.content.Context) {
        if (prefs != null) return
        val p = ctx.applicationContext.getSharedPreferences("known_users", 0)
        prefs = p
        runCatching {
            val a = JSONArray(p.getString("list", "[]"))
            synchronized(map) {
                for (i in 0 until a.length()) {
                    val o = a.getJSONObject(i)
                    val u = U(o.getLong("id"), o.getString("n"), o.optString("a").ifEmpty { null }, o.optLong("t"))
                    map[u.id] = u
                }
            }
        }
    }

    fun clearForTest() { synchronized(map) { map.clear() }; prefs = null }

    fun add(id: Long?, name: String?, avatar: String? = null, now: Long = System.currentTimeMillis()) {
        if (id == null || id <= 0) return
        val n = name?.trim().orEmpty()
        if (n.isEmpty() || n == "游客" || n.length > 40) return
        synchronized(map) {
            val old = map[id]
            map[id] = U(id, n, avatar ?: old?.avatar, now)
            if (map.size > MAX) map.values.minByOrNull { it.seen }?.let { map.remove(it.id) }
            dirty = true
        }
    }

    fun addTopics(list: List<TopicSummary>) = list.forEach { add(it.authorId, it.author, it.avatar) }
    fun addPosts(list: List<Post>) = list.forEach { add(it.authorId, it.author, it.avatar) }
    fun addThreads(list: List<PrivateMsg.Thread>) = list.forEach { add(it.peer, it.name, it.avatar) }

    fun all(): List<U> = synchronized(map) { map.values.sortedByDescending { it.seen } }

    /** 按名字搜：完全相同 > 开头相同 > 包含；不分大小写 */
    fun search(q: String, exclude: Long? = null, limit: Int = 30): List<U> {
        val k = q.trim().lowercase()
        val src = all().filter { it.id != exclude }
        if (k.isEmpty()) return src.take(limit)
        return src.mapNotNull { u ->
            val n = u.name.lowercase()
            val rank = when { n == k -> 0; n.startsWith(k) -> 1; n.contains(k) -> 2; else -> return@mapNotNull null }
            rank to u
        }.sortedWith(compareBy({ it.first }, { -it.second.seen })).map { it.second }.take(limit)
    }

    /** 输入框里能直接认出的用户 ID：纯数字、「#123」「ID 123」、主页链接 /user/123 */
    fun idFrom(text: String): Long? {
        val t = text.trim()
        Regex("/user/(\\d+)").find(t)?.let { return it.groupValues[1].toLongOrNull() }
        Regex("[?&]peer=(\\d+)").find(t)?.let { return it.groupValues[1].toLongOrNull() }
        Regex("^(?:#|id[:：\\s]*|ID[:：\\s]*|uid[:：\\s]*)?(\\d{1,9})$", RegexOption.IGNORE_CASE).find(t)?.let { return it.groupValues[1].toLongOrNull() }
        return null
    }

    fun save() {
        val p = prefs ?: return
        if (!dirty) return
        val a = JSONArray()
        synchronized(map) {
            for (u in map.values) a.put(JSONObject().put("id", u.id).put("n", u.name).put("a", u.avatar ?: "").put("t", u.seen))
            dirty = false
        }
        p.edit().putString("list", a.toString()).apply()
    }
}
