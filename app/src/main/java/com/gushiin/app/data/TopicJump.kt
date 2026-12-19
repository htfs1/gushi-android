package com.gushiin.app.data

/**
 * 打开帖子时滚到哪一楼。
 * 网站在服务器端记已读：渲染帖子页时，在第一条没读过的回帖前插一个 `li.post-item.unread-split`（「以下为新回复」），
 * App 解析成 [TopicPage.unreadFrom]（那一楼的 domId）。链接里带 `?floor=` 时网页滚到那一楼，优先级更高。
 * 都没有时，用本机记下的上次阅读位置（网页 scroll_restore 存在 localStorage，30 天内有效；网页弹「继续阅读」，App 直接跳）。
 * 返回 posts 里的下标；找不到返回 -1，不滚。
 */
object TopicJump {
    /** 网页 scroll_restore：只留 30 天 */
    const val KEEP_MS = 30L * 24 * 60 * 60 * 1000

    /** 本机记的「上次读到哪一楼」，对应网页 localStorage 的 scroll_restore:v1:<topicId> */
    data class Saved(val domId: String, val at: Long)

    fun encode(s: Saved) = "${s.at}|${s.domId}"
    fun decode(v: String?, now: Long): Saved? {
        val i = v?.indexOf('|') ?: return null; if (i <= 0) return null
        val at = v.substring(0, i).toLongOrNull() ?: return null
        if (now - at >= KEEP_MS) return null
        return Saved(v.substring(i + 1), at)
    }

    /** 网页离开时：在顶上（前 120px）或读到底，就清掉；否则记下当前位置 */
    fun toSave(firstVisible: Int, atEnd: Boolean, posts: List<Post>, now: Long): Saved? {
        if (atEnd || firstVisible <= 0) return null
        val p = posts.getOrNull(firstVisible) ?: return null
        return Saved(p.domId, now)
    }

    fun targetIndex(posts: List<Post>, floor: Int?, unreadFrom: String?, saved: Saved? = null): Int {
        if (floor != null) {
            val i = posts.indexOfFirst { it.floor == floor }
            if (i >= 0) return i
        }
        if (!unreadFrom.isNullOrEmpty()) {
            val i = posts.indexOfFirst { it.domId == unreadFrom }
            if (i >= 0 && !posts[i].isMain) return i
        }
        if (saved != null) {
            val i = posts.indexOfFirst { it.domId == saved.domId }
            if (i > 0) return i
        }
        return -1
    }
}
