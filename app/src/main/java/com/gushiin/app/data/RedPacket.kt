package com.gushiin.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MultipartBody
import okhttp3.Request
import org.json.JSONObject

/**
 * 2.1.20：积分红包（网站 point_gift 插件），照 plugins.js 里 point_gift 段的做法：
 *
 * - 发：发帖页「发红包」面板（[data-point-gift-compose]），随帖子一起提交，字段由网站表单给，见 [TopicExtras]。
 * - 拆：点帖子里的 span.pg-card。state=open 才能拆；必须回帖的（data-pg-reply-only=1）网页是引导去回帖，回帖后自动到账。
 *   拆 = POST multipart {id, _csrf[, passcode]} 到 data-pg-claim-url（/point_gift_claim_ajax），带 X-Requested-With。
 *   返回 {ok, amount, items, total, packet:{taken,count,remain}}；要口令时 {need_passcode, message}；失败时 {ok:0, message}。
 * - 明细：GET /point_gift_claims_ajax?id=N → {ok, packet:{id,from,type,status,taken,count,total,remain}, items:[{username,amount,time}], total, truncated}。
 */
object RedPacket {
    data class Claimer(val username: String, val amount: Int, val time: String)
    data class Claims(val from: String, val type: String, val taken: Int, val count: Int, val total: Int, val remain: Int,
                      val items: List<Claimer>, val people: Int, val truncated: Boolean) {
        /** 照网页 pg-claims-sub：「#31 · xinye 的拼手气红包 · 已领 20/20」 */
        fun summary(id: String) = "#$id · $from 的${type}红包 · 已领 $taken/$count"
    }

    sealed class ClaimResult {
        data class Got(val amount: Int, val taken: Int?, val count: Int?, val remain: Int?, val items: List<Claimer>, val people: Int) : ClaimResult()
        /** 网站要口令（或口令不对），message 是网站原话 */
        data class NeedPass(val message: String) : ClaimResult()
        /** 网站拒绝，message 是网站原话 */
        data class Failed(val message: String) : ClaimResult()
    }

    /** 点卡片时做什么，照网页 click 处理 */
    enum class Tap { GUIDE_REPLY, OPEN, DETAILS, WALLET }

    fun tap(p: Block.RedPacket): Tap = when {
        p.state == "open" && p.replyOnly -> Tap.GUIDE_REPLY
        p.state == "open" -> Tap.OPEN
        p.state == "mine" || p.state == "claimed" -> Tap.DETAILS
        else -> Tap.WALLET
    }

    /** 2.1.22：帖子各楼里的红包卡片（包括引用里的），按 id 取最新的一份，用来回帖后、点卡片前刷新卡片 */
    fun packetsIn(posts: List<Post>): Map<String, Block.RedPacket> {
        val out = LinkedHashMap<String, Block.RedPacket>()
        fun walk(bs: List<Block>) {
            for (b in bs) when (b) {
                is Block.RedPacket -> if (b.id.isNotEmpty()) out[b.id] = b
                is Block.Quote -> walk(b.blocks)
                is Block.ListItem -> walk(b.blocks)
                is Block.Hide -> walk(b.content)
                else -> {}
            }
        }
        posts.forEach { walk(it.blocks) }
        return out
    }

    private fun ints(o: JSONObject?, k: String): Int? = o?.opt(k)?.let { (it as? Number)?.toInt() ?: it.toString().toIntOrNull() }

    private fun claimers(j: JSONObject): List<Claimer> {
        val a = j.optJSONArray("items") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { Claimer(it.optString("username"), ints(it, "amount") ?: 0, it.optString("time")) }
    }

    /** 领取接口的返回（纯函数，测试用） */
    fun claimResult(body: String): ClaimResult {
        val j = runCatching { JSONObject(body.trim()) }.getOrNull() ?: return ClaimResult.Failed("网络错误")
        val ok = j.opt("ok").let { it == true || it == 1 || it == "1" || it == "true" }
        if (ok) {
            val pk = j.optJSONObject("packet")
            val items = claimers(j)
            return ClaimResult.Got(ints(j, "amount") ?: 0, ints(pk, "taken"), ints(pk, "count"), ints(pk, "remain"), items, ints(j, "total") ?: items.size)
        }
        val msg = j.optString("message").takeIf { it.isNotBlank() && it != "null" }
        if (j.optBoolean("need_passcode", false) || ints(j, "need_passcode") == 1) return ClaimResult.NeedPass(msg ?: "请输入领取口令")
        return ClaimResult.Failed(msg ?: "领取失败")
    }

    /** 明细接口的返回（纯函数，测试用）；不 ok 时抛出网站原话 */
    fun claims(body: String): Claims {
        val j = runCatching { JSONObject(body.trim()) }.getOrNull() ?: throw ApiException("网络错误")
        val ok = j.opt("ok").let { it == true || it == 1 || it == "1" }
        if (!ok) throw ApiException(j.optString("message").ifBlank { "加载失败" })
        val pk = j.optJSONObject("packet")
        val items = claimers(j)
        return Claims(pk?.optString("from").orEmpty(), pk?.optString("type").orEmpty(), ints(pk, "taken") ?: 0, ints(pk, "count") ?: 0,
            ints(pk, "total") ?: 0, ints(pk, "remain") ?: 0, items, ints(j, "total") ?: items.size, j.optBoolean("truncated", false))
    }

    /** 领取要提交的字段，和网页 FormData 一样：id、_csrf，填了口令才带 passcode */
    fun claimFields(id: String, csrf: String, passcode: String?): List<Pair<String, String>> {
        val f = mutableListOf("id" to id, "_csrf" to csrf)
        passcode?.trim()?.takeIf { it.isNotEmpty() }?.let { f += "passcode" to it.take(20) }
        return f
    }

    fun claimsUrl(base: String?, id: String): String {
        val b = abs(base ?: "/point_gift_claims_ajax")
        return b + (if (b.contains('?')) "&" else "?") + "id=" + java.net.URLEncoder.encode(id, "UTF-8")
    }

    fun abs(u: String): String = when {
        u.startsWith("http") -> u
        u.startsWith("/") -> Api.BASE + u
        else -> "${Api.BASE}/$u"
    }

    suspend fun claim(p: Block.RedPacket, csrf: String, passcode: String?, referer: String, client: okhttp3.OkHttpClient = Api.client): ClaimResult = withContext(Dispatchers.IO) {
        val fields = claimFields(p.id, csrf, passcode)
        Diag.log("拆红包：#${p.id} · 提交到 ${p.claimUrl} · 字段 ${fields.joinToString(",") { it.first }}")
        val mb = MultipartBody.Builder().setType(MultipartBody.FORM)
        fields.forEach { (k, v) -> mb.addFormDataPart(k, v) }
        val req = Request.Builder().url(abs(p.claimUrl)).post(mb.build())
            .header("X-Requested-With", "XMLHttpRequest").header("Accept", "application/json").header("Referer", referer).build()
        val out = try {
            client.newCall(req).execute().use { r ->
                if (r.priorResponse != null && r.request.url.encodedPath.startsWith("/login")) ClaimResult.Failed("登录后才能拆红包")
                else claimResult(r.body?.string().orEmpty())
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { ClaimResult.Failed("网络出错：${e.message ?: e.javaClass.simpleName}") }
        Diag.log("拆红包结果：" + when (out) { is ClaimResult.Got -> "拆到 ${out.amount} 积分"; is ClaimResult.NeedPass -> "要口令：${out.message}"; is ClaimResult.Failed -> "失败：${out.message}" })
        out
    }

    suspend fun loadClaims(base: String?, id: String): Claims = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(claimsUrl(base, id)).header("Accept", "application/json").header("X-Requested-With", "XMLHttpRequest").build()
        Api.client.newCall(req).execute().use { r ->
            if (r.priorResponse != null && r.request.url.encodedPath.startsWith("/login")) throw ApiException("登录后才能看领取明细")
            claims(r.body?.string().orEmpty())
        }
    }

    /** 拆红包确认框：不花积分，写清是谁的、领到多少由网站随机或均分 */
    fun claimConfirm(p: Block.RedPacket): String = buildString {
        append("拆红包不花你的积分。")
        if (p.total.isNotEmpty()) append("这是${p.title}，总共 ${p.total} 积分")
        if (p.status.isNotEmpty()) append("，${p.status}")
        append("。拆到的积分直接进你的账户。")
        if (p.needPass) append("\n这个红包要口令。")
    }

    /** 拆到以后把卡片改成「已领取」，进度照网站返回的 packet 更新 */
    fun afterClaim(p: Block.RedPacket, r: ClaimResult.Got): Block.RedPacket {
        val status = if (r.taken != null && r.count != null) "${r.taken}/${r.count} 已领取 · 剩余 ${r.remain ?: 0}" else p.status
        return p.copy(state = "claimed", gotAmount = r.amount.toString(), status = status)
    }

    // ------------------------------------------------------------------ 发红包（发帖页面板）
    /** 照网页 refreshPacketPreview：手续费 = ceil(金额 × rate / 100)，实付 = 金额 + 手续费 */
    fun fee(amount: Int, rate: Int): Int = if (rate > 0) Math.ceil(amount * rate / 100.0).toInt() else 0

    data class SendPlan(val amount: Int, val count: Int, val lucky: Boolean, val fee: Int, val pay: Int, val passcode: String?, val replyOnly: Boolean, val maxCount: Int? = null)

    /** 网页 refreshPacketPreview 的检查：返回问题（null 表示能发） */
    fun problem(p: SendPlan, balance: Int?): String? = when {
        p.amount < 1 -> "红包积分至少 1"
        p.count < 1 -> "红包个数至少 1"
        p.maxCount != null && p.count > p.maxCount -> "红包个数最多 ${p.maxCount}"
        p.count > p.amount -> "份数不能多于积分数（每份至少 1 积分）"
        balance != null && p.pay > balance -> "积分不足：需要 ${p.pay}，余额 $balance"
        else -> null
    }

    /** 发帖确认框里写清花多少、给谁 */
    fun confirmText(p: SendPlan, balance: Int?): String = buildString {
        append(if (p.lucky) "随机红包" else "固定红包").append("，共 ${p.count} 份，总共 ${p.amount} 积分")
        if (!p.lucky) append("（每份 ${p.amount / p.count.coerceAtLeast(1)}）")
        append("\n发布时从你的积分里扣 ${p.pay}")
        if (p.fee > 0) append("（含手续费 ${p.fee}）")
        balance?.let { append("，当前 $it，发后剩 ${it - p.pay}") }
        append("\n给谁：")
        append(if (p.replyOnly) "在这个帖子下回帖的人，回帖后自动到账，先到先得" else "看到这个帖子、点「拆红包」的人，先到先得")
        if (p.passcode != null && !p.replyOnly) append("\n领取口令：${p.passcode}")
    }

    /** 预览一行，照网页：「拼手气 · 每份 ≥ 1 · 手续费 N · 实付 M」 */
    fun preview(p: SendPlan): String {
        val share = if (p.lucky) "每份 ≥ 1" else "每份 ${p.amount / p.count.coerceAtLeast(1)}"
        return share + " · 共 ${p.count} 份" + (if (p.fee > 0) " · 手续费 ${p.fee}" else "") + " · 实付 ${p.pay}"
    }
}
