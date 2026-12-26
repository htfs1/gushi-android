package com.gushiin.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONObject
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * 积分下载（topic/2232 的「下载资源」）。照网页 download_assets.js：
 * - 主楼下面的 section.download-resource；锁着的带 .download-resource-locked。
 * - 要积分的是 form.download-unlock-form：data-download-price / data-download-income / data-download-fee，
 *   网页先 confirm("确认使用 N 积分购买下载吗？作者预计到账 M 积分，手续费 F 积分。")，
 *   再 POST data-download-unlock-url（没有就 form.action），内容是表单里所有字段，
 *   头 X-Requested-With: XMLHttpRequest、Accept: application/json。
 * - 回应 JSON：ok 为真时显示 tip（没有就「解锁成功」）并重新加载；否则原样显示 error（没有就「操作失败」）；
 *   请求本身失败时是「请求失败，请稍后重试」。
 * App 不会自动提交：只有用户在确认框里点了确认才发。
 */
object PointsDownload {

    data class Unlock(
        val url: String,
        val fields: List<Pair<String, String>>,
        val price: Int?,
        val income: Int?,
        val fee: Int?,
        /** 表单里有密码栏（网页 data-download-password-field / input[type=password]）：要用户填 */
        val passwordField: String?,
        val button: String,
    )

    data class Box(
        val topicId: Long?,
        val title: String?,
        /** 盒子里除按钮外的说明，比如「需 1000 积分」「作者预计到账 900 积分，手续费 100 积分」 */
        val notes: List<String>,
        val locked: Boolean,
        val unlock: Unlock?,
        /** 不用解锁就能点的链接：(文字, 地址)，比如「立即下载」「登录后购买下载」 */
        val links: List<Pair<String, String>>,
    )

    data class Result(val ok: Boolean, val message: String)

    private fun int(s: String?) = s?.replace(",", "")?.trim()?.toDoubleOrNull()?.toInt()

    fun boxes(d: Document): List<Box> = d.select("section.download-resource, .download-resource[data-download-topic-id]").toList().distinct().map { box(it) }

    fun box(s: Element): Box {
        val form = s.selectFirst("form.download-unlock-form")
        val unlock = form?.let { f ->
            val spec = Parser.form(f)
            val pwd = f.selectFirst("[data-download-password-field] input[name], input[data-download-password-field][name], input[type=password][name]")?.attr("name")
            Unlock(
                url = Parser.abs(f, f.attr("data-download-unlock-url").ifBlank { f.attr("action") }) ?: f.baseUri(),
                fields = spec.fields.filter { it.kind != "submit" && it.checked && it.name != pwd }.map { it.name to it.value },
                price = int(f.attr("data-download-price").ifBlank { null }),
                income = int(f.attr("data-download-income").ifBlank { null }),
                fee = int(f.attr("data-download-fee").ifBlank { null }),
                passwordField = pwd,
                button = f.selectFirst("button[type=submit], button:not([type]), input[type=submit]")?.let { it.text().ifBlank { it.attr("value") } }?.trim()?.ifEmpty { null } ?: "积分购买",
            )
        }
        val notes = s.select(".download-resource-price, .download-resource-meta, .download-resource-note, .download-resource-desc, .download-resource-tip, .download-unlock-hint")
            .map { it.text().trim() }.filter { it.isNotEmpty() }.distinct()
        val links = s.select("a[href]").toList().filter { it.closest("form") == null }
            .mapNotNull { a -> val t = a.text().trim(); val u = Parser.abs(a, a.attr("href")); if (t.isEmpty() || u == null) null else t to u }
        return Box(
            topicId = s.attr("data-download-topic-id").toLongOrNull(),
            title = s.selectFirst(".download-resource-title")?.text()?.trim()?.ifEmpty { null },
            notes = notes,
            locked = s.hasClass("download-resource-locked"),
            unlock = unlock,
            links = links,
        )
    }

    /** 网页 confirm 的原话；不要积分（没有 data-download-price）时网页不弹框，这里返回 null */
    fun confirmText(u: Unlock): String? = u.price?.let {
        "确认使用 $it 积分购买下载吗？" + (u.income?.let { i -> "作者预计到账 $i 积分" } ?: "") +
            (u.fee?.let { f -> (if (u.income != null) "，" else "") + "手续费 $f 积分" } ?: "") + (if (u.income != null || u.fee != null) "。" else "")
    }

    /** 积分不够：知道余额且少于价格 */
    fun short(u: Unlock, have: Int?): Boolean = u.price != null && have != null && have < u.price

    fun fields(u: Unlock, password: String?): List<Pair<String, String>> =
        u.fields + (u.passwordField?.let { listOf(it to (password ?: "")) } ?: emptyList())

    fun result(body: String?, httpOk: Boolean = true): Result {
        val j = runCatching { JSONObject(body!!.trim()) }.getOrNull() ?: return Result(false, "请求失败，请稍后重试")
        return if (ChatSend.jsTruthy(j.opt("ok"))) Result(true, j.optString("tip").trim().ifEmpty { "解锁成功" })
        else Result(false, j.optString("error").trim().ifEmpty { if (httpOk) "操作失败" else "操作失败" })
    }

    suspend fun unlock(u: Unlock, password: String?, referer: String): Result = withContext(Dispatchers.IO) {
        val fb = FormBody.Builder()
        for ((k, v) in fields(u, password)) fb.add(k, v)
        val req = Request.Builder().url(u.url).post(fb.build())
            .header("X-Requested-With", "XMLHttpRequest").header("Accept", "application/json").header("Referer", referer).build()
        runCatching { Api.client.newCall(req).execute().use { r -> result(r.body?.string(), r.isSuccessful) } }
            .getOrElse { Result(false, "请求失败，请稍后重试") }
    }
}
