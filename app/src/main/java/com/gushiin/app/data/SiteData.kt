package com.gushiin.app.data

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup

/**
 * 靠脚本加载数据的站内页面（暗盘、复盘）和题材库列表的解析。
 * 暗盘：/index.php?a=dark_flow_data（JSON，要登录论坛，未登录 302 到 /login）
 * 复盘：/index.php?a=market_replay_data（JSON）
 * 题材库：/theme_library 服务器渲染的链接卡片（要 TL1 及以上）
 */
object SiteData {
    // ------------------------------------------------------------------ 暗盘
    data class DarkRow(
        val rank: Int, val code: String, val name: String, val price: Double?, val change: Double?,
        val dark: Double, val light: Double, val total: Double, val activity: Double?,
        val industry: String = "", val concept: String = "", val inflowRatio: Double? = null,
        val leader: String = "", val leaderCode: String = "",
    )
    data class DarkPage(
        val ok: Boolean, val empty: Boolean, val message: String, val latest: String,
        val mode: String, val date: String, val requested: String, val total: Int, val page: Int, val pageSize: Int,
        val updatedAt: String, val stale: Boolean, val rows: List<DarkRow>,
    ) {
        val pages get() = if (pageSize <= 0) 1 else maxOf(1, (total + pageSize - 1) / pageSize)
        val darkSum get() = rows.sumOf { it.dark }
        val lightSum get() = rows.sumOf { it.light }
    }

    /** 个股列：排名,代码,名称,价格,涨跌幅,暗盘,明盘,合计,暗盘活跃度,行业,概念；板块列：排名,代码,名称,涨跌幅,暗盘,明盘,合计,活跃度,流入家数比例,领涨股,领涨股代码 */
    fun darkFlow(json: String): DarkPage {
        val j = JSONObject(json)
        val mode = j.optString("mode", "stock")
        val rows = ArrayList<DarkRow>()
        val arr = j.optJSONArray("rows") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val r = arr.optJSONArray(i) ?: continue
            fun d(k: Int) = if (r.isNull(k) || k >= r.length()) null else r.optDouble(k).takeIf { !it.isNaN() }
            fun s(k: Int) = if (k >= r.length() || r.isNull(k)) "" else r.optString(k)
            rows += if (mode == "sector") DarkRow(r.optInt(0), s(1), s(2), null, d(3), d(4) ?: 0.0, d(5) ?: 0.0, d(6) ?: 0.0, d(7),
                inflowRatio = d(8), leader = s(9), leaderCode = s(10))
            else DarkRow(r.optInt(0), s(1), s(2), d(3), d(4), d(5) ?: 0.0, d(6) ?: 0.0, d(7) ?: 0.0, d(8), s(9), s(10))
        }
        val ok = ChatSend.okOf(j)
        return DarkPage(ok, j.optInt("empty") == 1 || j.optBoolean("empty"), j.optString("message"), j.optString("latest"),
            mode, j.optString("date"), j.optString("requested"), j.optInt("total", rows.size), j.optInt("page", 1), j.optInt("page_size", 20),
            j.optString("updated_at"), j.optInt("stale") == 1, rows)
    }

    fun darkFlowPath(date: String, mode: String, sectorType: String, page: Int, size: Int, sort: Int, dir: Int, q: String = "") =
        "/index.php?a=dark_flow_data&date=$date&mode=$mode&sector_type=$sectorType&page=$page&page_size=$size&sort=$sort&direction=$dir" +
            (if (q.isNotBlank()) "&search_all=1&q=" + java.net.URLEncoder.encode(q.trim(), "UTF-8") else "")

    /** 金额（元）→ 亿，4 位小数，和网站一致 */
    fun yi(v: Double) = String.format(java.util.Locale.US, "%.4f", v / 1e8)

    // ------------------------------------------------------------------ 复盘
    data class RStock(val code: String, val name: String, val boards: Int?, val time: Long, val theme: String, val onePrice: Boolean, val reason: String = "", val text: String = "")
    data class RPlate(val id: String, val name: String, val count: Int, val amount: Double?, val codes: Set<String>)
    data class RReason(val name: String, val text: String, val stocks: List<RStock>)
    data class RHighlight(val time: Long, val theme: String, val tag: String, val positive: Boolean, val text: String, val stocks: List<RStock>)
    data class RWithdrawal(val code: String, val name: String, val change: Double?, val drawdown: Double?, val theme: String)
    data class Replay(
        val date: String, val up: Int?, val down: Int?,
        val ladder: List<RStock>, val plates: List<RPlate>, val reasons: List<RReason>,
        val highlights: List<RHighlight>, val withdrawals: List<RWithdrawal>,
        val unavailable: Set<String>, val stale: Set<String>,
    )

    private fun stock(o: JSONObject) = RStock(o.optString("code"), o.optString("name"), if (o.has("boards") && !o.isNull("boards")) o.optInt("boards") else null,
        o.optLong("time"), o.optString("theme"), o.optBoolean("onePrice"), o.optString("reason"), o.optString("text"))
    private fun objs(a: JSONArray?) = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }
    private fun num(o: JSONObject, k: String) = if (!o.has(k) || o.isNull(k)) null else o.optDouble(k).takeIf { !it.isNaN() }

    fun replay(json: String): Replay {
        val root = JSONObject(json)
        if (root.has("ok") && !ChatSend.okOf(root)) throw ApiException(root.optString("message").ifBlank { "接口报错" })
        val d = root.optJSONObject("data") ?: root
        val secs = d.optJSONObject("sections") ?: JSONObject()
        val unavailable = HashSet<String>(); val stale = HashSet<String>()
        fun sec(k: String): Any? {
            val s = secs.optJSONObject(k) ?: return null
            if (!s.optBoolean("available", true)) { unavailable += k; return null }
            if (s.optBoolean("stale")) stale += k
            return s.opt("value")
        }
        val counts = sec("counts") as? JSONObject
        val ladder = sec("ladder") as? JSONObject
        val reasons = objs(sec("reasons") as? JSONArray).map { g -> RReason(g.optString("name"), g.optString("text"), objs(g.optJSONArray("stocks")).map(::stock)) }
        val hl = objs(sec("highlights") as? JSONArray).map { x -> RHighlight(x.optLong("time"), x.optString("theme"), x.optString("tag"), x.optBoolean("positive"), x.optString("text"), objs(x.optJSONArray("stocks")).map(::stock)) }
            .sortedByDescending { it.time }
        val wd = objs(sec("withdrawals") as? JSONArray).map { s -> RWithdrawal(s.optString("code"), s.optString("name"), num(s, "change"), num(s, "drawdown"), s.optString("theme")) }
        val plates = objs(ladder?.optJSONArray("plates")).map { p ->
            val codes = p.optJSONArray("codes").let { a -> (0 until (a?.length() ?: 0)).map { a!!.optString(it) }.toSet() }
            RPlate(p.optString("id"), p.optString("name"), if (p.has("count") && !p.isNull("count")) p.optInt("count") else codes.size, num(p, "amount"), codes)
        }
        return Replay(d.optString("date"), counts?.let { if (it.isNull("up")) null else it.optInt("up") }, counts?.let { if (it.isNull("down")) null else it.optInt("down") },
            objs(ladder?.optJSONArray("stocks")).map(::stock), plates, reasons, hl, wd, unavailable, stale)
    }

    fun replayPath(date: String, parts: String) = "/index.php?a=market_replay_data&date=$date&parts=$parts"

    fun money(v: Double?): String = when {
        v == null -> "—"
        kotlin.math.abs(v) >= 1e8 -> String.format(java.util.Locale.US, "%.2f亿", v / 1e8)
        kotlin.math.abs(v) >= 1e4 -> String.format(java.util.Locale.US, "%.0f万", v / 1e4)
        else -> v.toLong().toString()
    }

    // ------------------------------------------------------------------ 题材库
    data class Theme(val id: Long, val rank: Int?, val name: String, val tags: List<String>, val heat: String, val limitUp: String, val change: Double?, val badge: String)
    data class ThemeList(val title: String, val note: String, val updated: String, val themes: List<Theme>, val gate: String?)

    private val pctRe = Regex("^[+\\-−]?\\d+(\\.\\d+)?%$")

    /** 题材卡片就是指向 /theme_library_detail/ID 的链接，不依赖 class 名：按文字片段认字段 */
    fun themeList(html: String): ThemeList {
        val doc = Jsoup.parse(html, Api.BASE)
        val main = doc.selectFirst("main") ?: doc.selectFirst(".wrap") ?: doc.body()
        val gate = main.text().let { t -> if (t.contains("暂时无法查看") || t.contains("信任等级")) Regex("(本页需要[^。]*)").find(t)?.value ?: "权限不足" else null }
        val seen = HashSet<Long>()
        val themes = main.select("a[href*=/theme_library_detail/]").mapNotNull { a ->
            val id = Regex("/theme_library_detail/(\\d+)").find(a.attr("href"))?.groupValues?.get(1)?.toLongOrNull() ?: return@mapNotNull null
            if (!seen.add(id)) return@mapNotNull null
            // 链接可能只包住名字：往上找到含“热度”的卡片，但不能把别的题材也包进来
            var card: org.jsoup.nodes.Element = a
            var up = 0
            while (!card.text().contains("热度") && up < 4) {
                val p = card.parent() ?: break
                if (p.select("a[href*=/theme_library_detail/]").map { it.attr("href") }.distinct().size > 1) break
                card = p; up++
            }
            val parts = card.select("*").flatMap { it.textNodes() }.map { it.text().trim() }.filter { it.isNotEmpty() && it != "·" }
            if (parts.isEmpty()) return@mapNotNull null
            var rank: Int? = null; var heat = ""; var lim = ""; var chg: Double? = null; var badge = ""
            val names = ArrayList<String>()
            for ((i, p) in parts.withIndex()) when {
                i == 0 && p.matches(Regex("\\d{1,4}")) -> rank = p.toInt()
                p.startsWith("热度") -> heat = p.removePrefix("热度").trim()
                p.startsWith("涨停") -> lim = p.removePrefix("涨停").trim()
                pctRe.matches(p) -> chg = p.replace("−", "-").removeSuffix("%").toDoubleOrNull()
                p.matches(Regex("\\d+[↑↓]")) || p in setOf("持续火爆", "新上榜", "新") || p.length <= 5 && p.endsWith("火爆") -> badge = p
                else -> names += p
            }
            Theme(id, rank, names.firstOrNull() ?: a.text(), names.drop(1), heat, lim, chg, badge)
        }
        val h = main.selectFirst("h1, h2")?.text().orEmpty()
        val note = h.let { main.selectFirst("h1 + p, h2 + p, .lead, .muted")?.text().orEmpty() }
        val updated = Regex("\\d{2}-\\d{2} \\d{2}:\\d{2} 更新").find(main.text())?.value.orEmpty()
        return ThemeList(h.ifBlank { "题材库" }, note, updated, themes, gate)
    }
}
