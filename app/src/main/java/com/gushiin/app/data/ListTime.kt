package com.gushiin.app.data

import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * 2.2.2：帖子列表的时间，照网页的写法：
 * 不到 1 分钟「刚刚」，不到 1 小时「N分钟前」，不到 24 小时「N小时前」，不到 48 小时「昨天」，
 * 不到 7 天「N天前」，再早就是「2026-12-10」（北京时间）。
 * 规则是拿 2026-12-19 网页上 200 多个时间和它们的 data-performance-time 对出来的。
 */
object ListTime {
    private val tz: TimeZone = TimeZone.getTimeZone("Asia/Shanghai")

    fun format(ts: Long, nowSec: Long = System.currentTimeMillis() / 1000): String {
        val d = (nowSec - ts).coerceAtLeast(0)
        return when {
            d < 60 -> "刚刚"
            d < 3600 -> "${d / 60}分钟前"
            d < 86400 -> "${d / 3600}小时前"
            d < 2 * 86400 -> "昨天"
            d < 7 * 86400 -> "${d / 86400}天前"
            else -> SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = tz }.format(java.util.Date(ts * 1000))
        }
    }

    /** 列表上显示的文字：有时间戳就按现在重算（列表放久了也不会停在「22分钟前」），没有就用网页原文 */
    fun of(t: TopicSummary, nowSec: Long = System.currentTimeMillis() / 1000): String? =
        t.timeAt?.takeIf { it > 1_000_000_000L }?.let { format(it, nowSec) } ?: t.timeText
}
