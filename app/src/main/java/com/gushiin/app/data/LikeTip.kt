package com.gushiin.app.data

/** 2.2.1：点赞打赏 / 点赞投币框的金额规则（照网页 like-coin 弹框） */
object LikeTip {
    /** 快捷金额：网页 data-like-coin-options；没有时主楼用网页默认的 1、5、10、30，回帖多一个「只点赞」(0) */
    fun options(li: LikeInfo): List<Int> {
        val base = li.options.ifEmpty { listOf(1, 5, 10, 30) }
        val o = if (li.isTopic || li.requireCoin) base.filter { it > 0 } else (listOf(0) + base).distinct()
        return o.sorted().ifEmpty { listOf(1) }
    }

    fun defaultAmount(li: LikeInfo): Int = options(li).first()

    /** 不能提交的原因；null 是可以提交 */
    fun check(li: LikeInfo, pts: Int): String? = when {
        pts < 0 -> "请输入整数积分"
        pts == 0 && (li.isTopic || li.requireCoin) -> "至少打赏 1 积分"
        li.myPoints != null && pts > li.myPoints -> "积分不足：你只有 ${li.myPoints} 积分"
        else -> null
    }
}
