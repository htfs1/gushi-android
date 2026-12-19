package com.gushiin.app.ui

import android.content.Context
import com.gushiin.app.data.TopicSummary

/**
 * 2.2.1：帖子列表的本地「未读」：网站没标「• 未读」时，用上次从列表点进去时的回复数比一比。
 * 没点开过的帖子不标（以网站为准）。进帖子后停在哪一楼，仍由 TopicJump（网站的「以下为新回复」或本地读到的楼层）决定。
 */
object ReadMarks {
    private fun sp(ctx: Context) = ctx.getSharedPreferences("read_rc", 0)

    fun seen(ctx: Context, t: TopicSummary) {
        val rc = t.replyCount ?: return
        sp(ctx).edit().putInt("t${t.id}", rc).apply()
    }

    fun hasNew(ctx: Context, t: TopicSummary): Boolean {
        val rc = t.replyCount ?: return false
        val last = sp(ctx).getInt("t${t.id}", -1)
        return isNew(last, rc)
    }

    fun isNew(lastSeen: Int, now: Int): Boolean = lastSeen >= 0 && now > lastSeen
}
