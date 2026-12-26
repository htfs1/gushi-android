package com.gushiin.app.ui

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.text.input.TextFieldValue
import com.gushiin.app.data.Block
import com.gushiin.app.data.Post
import com.gushiin.app.data.ReplyTarget
import com.gushiin.app.data.TopicPage

/** 当前页面在 Nav.stack 里是第几层（1 起），HomeShell 是 0；Root 里按页面提供 */
val LocalNavDepth = compositionLocalOf { -1 }

/**
 * 2.2.5：在帖子页点链接（别的帖子、股票、用户、网页、附件、版块……）会盖一个新页面上来，帖子页被拿掉。
 * 以前拿掉时已加载的楼层全丢，返回时重新加载、回到第一条未读或顶部。现在照聊天室（2.2.3）的做法：
 * 帖子页是被盖住（它还在 Nav.stack 的原位，上面多了页面）时，把已加载的楼层、页码、滚动位置、点赞 / 红包的本地状态、
 * 回复框里没发的字记下来；返回时原样放回，不重新加载。被返回掉（不在栈里了）就丢掉。
 * 只有下拉刷新、回帖 / 点赞 / 购买成功后帖子页自己调 load(1)，或编辑成功（invalidate）、换了登录账号、停太久，才重新加载。
 */
class KeepStore<T>(private val maxAgeMs: Long = MAX_AGE_MS) {
    private data class Entry<T>(val value: T, val uid: Long?, val at: Long)
    private val map = LinkedHashMap<String, Entry<T>>()

    companion object {
        const val MAX_AGE_MS = 30 * 60 * 1000L
        fun key(depth: Int, s: Screen) = "$depth:$s"
        /** depth 层的 s 是不是还在栈里的原位、上面盖着别的页面（而不是被返回掉、被换掉） */
        fun covered(stack: List<Screen>, depth: Int, s: Screen): Boolean =
            depth >= 1 && stack.size > depth && stack[depth - 1] == s
    }

    @Synchronized fun put(depth: Int, s: Screen, value: T, uid: Long?, now: Long) { map[key(depth, s)] = Entry(value, uid, now) }

    /** 取出并删掉；停太久或换了账号的不算 */
    @Synchronized fun take(depth: Int, s: Screen, uid: Long?, now: Long): T? {
        val e = map.remove(key(depth, s)) ?: return null
        return if (e.uid == uid && now - e.at in 0..maxAgeMs) e.value else null
    }

    /** 栈里已经没有的层（被返回掉、切底栏清空）丢掉 */
    @Synchronized fun prune(stack: List<Screen>) {
        map.keys.retainAll { k ->
            val d = k.substringBefore(':').toIntOrNull() ?: return@retainAll false
            d in 1..stack.size && key(d, stack[d - 1]) == k
        }
    }

    @Synchronized fun removeIf(pred: (T) -> Boolean) { map.values.removeAll { pred(it.value) } }
    @Synchronized fun size() = map.size
    @Synchronized fun clear() = map.clear()
}

/** 帖子页被盖住时记下的东西 */
data class TopicSnap(
    val topicId: Long,
    val first: TopicPage?,
    val posts: List<Post>,
    val page: Int,
    val hasNext: Boolean,
    val unreadFrom: String?,
    val unreadLabel: String?,
    val jumped: Boolean,
    val index: Int,
    val offset: Int,
    val likeOverride: Map<String, Pair<Boolean, Int?>>,
    val packetOverride: Map<String, Block.RedPacket>,
    val coinedNow: Map<String, Boolean>,
    val likeSpent: Int,
    val reply: TextFieldValue,
    val replyTarget: ReplyTarget?,
    val replyPreview: Boolean,
    val replyFull: Boolean,
)

object TopicKeep {
    val store = KeepStore<TopicSnap>()
    /** 编辑了这个帖子的主楼 / 回帖：返回时要重新加载看到改过的内容 */
    fun invalidate(topicId: Long) = store.removeIf { it.topicId == topicId }
}
