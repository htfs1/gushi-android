package com.gushiin.app.data

/** 网页 topic_move_filter：按版块名不分大小写包含筛选，空关键字显示全部 */
object TopicMoveFilter {
    fun filter(options: List<TopicMoveOption>, query: String): List<TopicMoveOption> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return options
        return options.filter { it.name.lowercase().contains(q) }
    }
}
