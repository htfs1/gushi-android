package com.gushiin.app.data

/** 帖子详情翻页、刷新、合并新回复时，决定哪些楼层要加进已显示的列表 */
object TopicMerge {
    /**
     * 返回 incoming 里要新加的楼层：按楼层 id 去重；没有 id 的节点不要；
     * 主楼只要一次（已有主楼时，后面再来的主楼丢掉）。主楼排在返回结果最前面，调用方把它放到列表最上面。
     */
    fun newPosts(existing: List<Post>, incoming: List<Post>): List<Post> {
        val seen = existing.mapTo(HashSet()) { it.domId }
        var hasMain = existing.any { it.isMain }
        val out = ArrayList<Post>()
        for (p in incoming) {
            if (p.domId.isEmpty() || !seen.add(p.domId)) continue
            if (p.isMain) {
                if (hasMain) continue
                hasMain = true
                out.add(0, p)
            } else out.add(p)
        }
        return out
    }

    /** 把 newPosts 的结果放进列表：主楼放最上面，其余接在后面 */
    fun apply(list: MutableList<Post>, add: List<Post>) {
        for (p in add) if (p.isMain) list.add(0, p) else list.add(p)
    }
}
