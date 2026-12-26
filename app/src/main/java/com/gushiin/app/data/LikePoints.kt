package com.gushiin.app.data

import org.json.JSONObject
import org.jsoup.nodes.Element

/**
 * 点赞积分（topic/2232）：点赞前写清楚积分怎么变，点赞后照网站回的结果显示。
 *
 * 照网页 like_coin 插件：
 * - 提交 POST /like_coin，带 like_coin_coin_points；回应 JSON {ok, message, liked, coined, count}。
 *   !response.ok || !ok 算失败，原样显示 message（没有就是「操作失败」）；成功时显示 message（没有就是「操作完成」）。
 * - 页面上有 [data-like-coin-gate-notice]（点赞后才能看的内容）时，给主楼点赞成功后重新加载帖子。
 * - 打赏 / 投币的积分从自己账户扣，给这一楼的作者；直接点赞（0）不扣积分。
 * 被点赞时作者另得的积分来自网站积分规则（我的积分页 .points-rewards-rule-card「主题被点赞」「回帖被点赞」）。
 */
object LikePoints {

    data class Result(val ok: Boolean, val message: String?, val liked: Boolean?, val coined: Boolean?, val count: Int?)

    /** 网站回的 JSON；不是 JSON 时 null */
    fun parse(json: String?, httpOk: Boolean = true): Result? {
        val j = runCatching { JSONObject(json?.trim() ?: return null) }.getOrNull() ?: return null
        fun bool(k: String) = if (j.has(k) && !j.isNull(k)) ChatSend.jsTruthy(j.opt(k)) else null
        val count = if (j.has("count") && !j.isNull("count")) j.optString("count").toDoubleOrNull()?.toInt()?.coerceAtLeast(0) else null
        return Result(httpOk && ChatSend.jsTruthy(j.opt("ok")), j.optString("message").trim().ifEmpty { null }, bool("liked"), bool("coined"), count)
    }

    /** 网站积分规则里「主题被点赞 / 回帖被点赞」加多少；不启用或没找到是 null */
    fun likedReward(rules: List<Personal.Rule>, isTopic: Boolean): Int? {
        val name = if (isTopic) "主题被点赞" else "回帖被点赞"
        val r = rules.firstOrNull { it.action.trim() == name } ?: return null
        if (r.off || !r.positive) return null
        return Regex("\\d+").find(r.value)?.value?.toIntOrNull()?.takeIf { it > 0 }
    }

    /** 网页一次性取的积分规则（本次打开 App 内缓存）；取不到就不写作者另得多少 */
    @Volatile var rules: List<Personal.Rule>? = null

    suspend fun loadRules(uid: Long): List<Personal.Rule>? {
        rules?.let { return it }
        return runCatching {
            val (h, _) = Api.html("/user/$uid?tab=points_rewards_plus")
            Personal.pointsRules(Parser.doc(h))?.second
        }.getOrNull()?.also { rules = it }
    }

    /** 本页已经打赏掉的积分算进去后的余额（网页的 data-like-coin-my-points 是打开页面时的） */
    fun balance(li: LikeInfo, spent: Int): Int? = li.myPoints?.let { (it - spent).coerceAtLeast(0) }

    /** 点赞前给用户看的积分变化，一行一句 */
    fun before(li: LikeInfo, pts: Int, payee: String, myPoints: Int?, reward: Int?): List<String> {
        val out = ArrayList<String>()
        if (pts > 0) {
            out += "你付出 $pts 积分，给 $payee"
            if (myPoints != null) out += "你的积分：$myPoints → ${myPoints - pts}"
        } else {
            out += "直接点赞，不扣你的积分"
        }
        if (reward != null) out += "按网站积分规则，${if (li.isTopic) "主题" else "回帖"}被点赞，$payee 另得 $reward 积分"
        if (pts > 0) out += "打赏 / 投币后，点赞不能取消"
        return out
    }

    /** 点赞成功后的提示：网站的话优先，打赏时补上剩余积分 */
    fun after(r: Result?, pts: Int, wasLiked: Boolean, balanceBefore: Int?): String {
        val base = r?.message ?: when {
            wasLiked -> "已取消点赞"
            pts > 0 -> "已打赏 $pts 积分"
            else -> "已点赞"
        }
        if (pts <= 0 || wasLiked || balanceBefore == null) return base
        return "$base，你还剩 ${balanceBefore - pts} 积分"
    }

    /** 这一楼所在页面有「点赞后可见」提示 */
    fun gate(li: Element): Boolean = li.ownerDocument()?.selectFirst("[data-like-coin-gate-notice]") != null

    /** 楼层头上的「红包奖励 +20 积分」（reply_recommend 插件 .reply-recommend-reward）：(+20, 提示原话) */
    fun reward(li: Element): Pair<String, String?>? {
        val el = li.select(".reply-recommend-reward").firstOrNull { e ->
            e.parents().firstOrNull { it.hasClass("post-item") } == li || e.parents().none { it.hasClass("post-item") }
        } ?: return null
        val txt = el.selectFirst("b")?.text()?.trim()?.ifEmpty { null } ?: el.text().trim().ifEmpty { null } ?: return null
        return txt to el.attr("data-tooltip").trim().ifEmpty { null }
    }
}
