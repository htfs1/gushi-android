package com.gushiin.app.data

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import java.util.IdentityHashMap

/**
 * 「我的」里的个人页：积分、钱包、动态、评审团、等级、点赞、邀请、API Key。
 *
 * 这些页都是服务器直接生成的网页（没有单独的 JSON 接口），样式类名不稳定，
 * 所以按内容特征拆：一条记录 = 包含且只包含一个时间戳的最大元素；统计 = 「标题 + 数字」的小块；
 * 规则 = 「动作 + 增加/扣减 N 积分」成对的文字。页面导航、侧栏行情小组件一律去掉。
 */
object Personal {

    data class Rec(
        val time: String,
        val action: String,
        val title: String? = null,
        val link: String? = null,
        val amount: String? = null,     // "+5" / "-1"，带符号
        val unit: String? = null,       // 积分 / 经验 …
        val note: String? = null,
        val day: String? = null,        // 动态页的日期分组，如「11月9日 周一」
    ) {
        val positive get() = amount?.startsWith("+") == true
        val negative get() = amount?.let { it.startsWith("-") || it.startsWith("−") } == true
    }

    data class Stat(val label: String, val value: String, val sub: String? = null)
    data class Progress(val label: String, val pct: Int, val detail: String, val done: Boolean)
    data class Rule(val action: String, val value: String) {
        val positive get() = value.contains("增加") || value.startsWith("+")
        val negative get() = value.contains("扣") || value.contains("减") || value.startsWith("-")
        val off get() = value.contains("不启用")
    }

    data class Page(
        val title: String,
        val url: String,
        val stats: List<Stat>,
        val badges: List<String>,           // VIP 标识等，已去重
        val records: List<Rec>,
        val recordsTitle: String?,
        val rules: List<Rule>,
        val rulesTitle: String?,
        val notes: List<String>,            // 规则下面的说明、页面上的提示
        val forms: List<FormSpec>,          // 兑换码、转赠等
        val filters: List<SiteTab>,         // 页内筛选（全部 / 发帖 / 回帖…），不含用户页导航
        val sections: List<Pair<String, List<String>>>, // 其余内容块：标题 + 段落
        val empty: String?,                 // 「暂无记录」之类
        val page: Int,
        val lastPage: Int?,
        val hasNext: Boolean,
        val progress: List<Progress> = emptyList(),   // 等级页：来访天数 75% 完成 45/60 还差 15
        val tables: List<Pair<String, List<List<String>>>> = emptyList(),
        val topics: List<TopicSummary> = emptyList(), // 我的点赞这类，本身就是帖子列表
        val formInfo: List<Pair<String, String>> = emptyList(), // 每个表单的标题和说明
        /** 按网站真实结构（积分明细 li.points-rewards-detail、钱包流水 .point-gift-ledger-item）认出来了：只显示原生，不用通用兜底 */
        val recognized: Boolean = false,
        /** 结构上该有、却没认出来的东西，写进诊断日志 */
        val problems: List<String> = emptyList(),
        val recordsSub: String? = null,
    )

    // ------------------------------------------------------------ 时间戳
    private val timeRe = Regex(
        "^(\\d{4}[-/.]\\d{1,2}[-/.]\\d{1,2}([ T]\\d{1,2}:\\d{2}(:\\d{2})?)?|\\d{1,2}-\\d{1,2} \\d{1,2}:\\d{2}|\\d{1,2}:\\d{2}(:\\d{2})?|" +
            "刚刚|\\d+\\s*(秒|分钟|小时|天|周|个月|月|年)前|(今天|昨天|前天)( ?\\d{1,2}:\\d{2})?)$"
    )
    private val amountRe = Regex("^[+\\-−]\\s*\\d[\\d,.]*$")
    private val dayRe = Regex("^\\d{1,2}月\\d{1,2}日(\\s*(周|星期)[一二三四五六日天])?$|^(今天|昨天|前天)$|^\\d{4}年\\d{1,2}月\\d{1,2}日.*$")
    private val unitWords = setOf("积分", "经验", "经验值", "分", "金币", "活跃度", "点")
    private val sideHeads = setOf("涨跌统计", "市场量能", "涨停表现", "热门主题", "最新回复", "公告")

    fun isTime(s: String) = timeRe.matches(s.trim())

    // ------------------------------------------------------------ 主体
    fun main(d: Document): Element {
        val layout = d.selectFirst(".forum-layout")
        val main = (layout?.children()?.firstOrNull { !it.tagName().equals("aside") && !it.className().contains("sidebar") }
            ?: d.selectFirst("main.wrap") ?: d.selectFirst("main") ?: d.body()).clone()
        main.select("script, style, template, noscript, aside, .sidebar, nav.breadcrumb, .breadcrumb, [hidden], .sr-only, svg, dialog, header.site-header, footer").remove()
        // 站务公告横条
        main.getAllElements().filter { e -> e.ownText().trim() == "站务公告" }.forEach { h ->
            var box: Element = h
            while (box.parent() != null && box.parent() !== main && box.parent()!!.text().length < 260) box = box.parent()!!
            box.remove()
        }
        // 侧栏行情小组件（有的页面没放在 aside 里）
        for (h in main.select("h2, h3, h4, .widget-title, .card-title, .panel-title, strong, b, div")) {
            if (h.ownText().trim() in sideHeads && h.parent() != null) {
                var box: Element = h.parent()!!
                while (box.parent() != null && box.parent() !== main && box.text().length < 60) box = box.parent()!!
                if (box !== main) box.remove()
            }
        }
        return main
    }

    private fun leaves(e: Element): List<String> {
        val out = ArrayList<String>()
        e.traverse { n, _ ->
            if (n is TextNode) {
                val t = n.text().replace('\u00a0', ' ').trim()
                if (t.isNotEmpty()) out += t
            }
        }
        return out
    }

    private fun ownTimeText(e: Element): String? {
        if (e.tagName() == "time") return e.text().trim().ifBlank { e.attr("datetime").take(16).replace('T', ' ') }.takeIf { it.isNotBlank() }
        val own = e.ownText().trim()
        if (own.isNotEmpty() && isTime(own) && e.children().none { it.text().isNotBlank() }) return own
        if (e.children().isEmpty() && isTime(e.text())) return e.text().trim()
        return null
    }

    /** 每个时间戳往上爬到「只含这一个时间戳」的最大祖先，就是一条记录 */
    fun records(main: Element): List<Rec> {
        val times = ArrayList<Pair<Element, String>>()
        for (e in main.getAllElements()) {
            if (e.closest("form, .pagination, nav, table.rules") != null) continue
            val t = ownTimeText(e) ?: continue
            // 嵌套的 <time><span>…</span></time> 只算一次
            if (times.any { (p, _) -> e.parents().any { it === p } }) continue
            times += e to t
        }
        if (times.isEmpty()) return emptyList()
        val count = IdentityHashMap<Element, Int>()
        for ((e, _) in times) for (p in e.parents()) { count[p] = (count[p] ?: 0) + 1; if (p === main) break }
        val roots = ArrayList<Triple<Element, Element, String>>()
        for ((e, t) in times) {
            var cur = e
            while (true) {
                val p = cur.parent() ?: break
                if (p === main || (count[p] ?: 0) > 1) break
                cur = p
            }
            roots += Triple(cur, e, t)
        }
        // 日期分组标题（动态页）：按文档顺序记住最近一个
        val dayOf = IdentityHashMap<Element, String>()
        val rootSet = IdentityHashMap<Element, Boolean>().apply { roots.forEach { put(it.first, true) } }
        var curDay: String? = null
        for (e in main.getAllElements()) {
            if (rootSet.containsKey(e)) {
                e.getAllElements().firstOrNull { x -> val o = x.ownText().trim(); o.isNotEmpty() && dayRe.matches(o) && x.children().size <= 2 }?.let { x ->
                    curDay = (x.ownText().trim() + " " + x.children().joinToString(" ") { it.text() }).trim()
                }
                curDay?.let { dayOf[e] = it }; continue
            }
            if (e.parents().any { rootSet.containsKey(it) }) continue
            val own = e.ownText().trim()
            if (own.isNotEmpty() && dayRe.matches(own) && e.children().size <= 2) curDay = (own + " " + e.children().joinToString(" ") { it.text() }).trim()
        }
        return roots.map { (root, timeEl, t) -> rec(root, timeEl, t, dayOf[root]) }
            .filter { it.action.isNotBlank() || it.title != null || it.amount != null }
    }

    private fun rec(root: Element, timeEl: Element, t: String, day: String?): Rec {
        val timeTexts = leaves(timeEl).toSet()
        val a = root.select("a[href]").firstOrNull { val h = it.attr("href"); (h.contains("/topic/") || h.contains("/forum/") || h.contains("/user/")) && it.text().isNotBlank() }
        val topicA = root.select("a[href*=/topic/]").firstOrNull { it.text().isNotBlank() } ?: a
        val title = topicA?.text()?.trim()
        val link = topicA?.absUrl("href")?.ifBlank { null }
        var amount: String? = null
        var unit: String? = null
        val rest = ArrayList<String>()
        val ls = leaves(root)
        var i = 0
        while (i < ls.size) {
            val s = ls[i]
            when {
                s in timeTexts || s == t || (day != null && (s == day || day.startsWith(s))) -> {}
                amount == null && amountRe.matches(s) -> amount = s.replace(" ", "").replace('−', '-')
                amount == null && Regex("^([+\\-−]\\s*\\d[\\d,.]*)\\s*(积分|经验值?|分|金币)$").matches(s) -> {
                    val m = Regex("^([+\\-−]\\s*\\d[\\d,.]*)\\s*(\\S+)$").find(s)!!
                    amount = m.groupValues[1].replace(" ", "").replace('−', '-'); unit = m.groupValues[2]
                }
                amount != null && unit == null && s in unitWords -> unit = s
                s == title -> {}
                s == "·" || s == "|" || s == "/" -> {}
                else -> rest += s
            }
            i++
        }
        val users = root.select("a[href*=/user/]").map { it.text().trim() }.toSet()
        if (title != null && amount == null && (rest.isEmpty() || rest.first() in users)) {
            // 帖子行：标题当主文字，其余（作者、版块）放到下面
            val meta = rest.filter { it.toIntOrNull() == null }.distinct().joinToString(" · ").ifBlank { null }
            return Rec(t, title, null, link, null, null, meta, day)
        }
        val action = rest.firstOrNull() ?: ""
        val note = rest.drop(1).filter { it != action }.joinToString(" · ").ifBlank { null }
        return Rec(t, action, title?.takeIf { it != action }, link, amount, unit, note, day)
    }

    // ------------------------------------------------------------ 规则、统计、徽章
    private val ruleValRe = Regex("^((增加|扣减|扣除|减少|奖励|获得)\\s*\\d+.*|不启用|关闭|[+\\-]\\s*\\d+.*|最近\\s*\\d+.*|\\d+\\s*(积分|分|次|天|小时|经验值?))$")

    fun rules(main: Element): Triple<String?, List<Rule>, List<String>> {
        val head = main.getAllElements().firstOrNull { val o = it.ownText().trim(); o.endsWith("规则") && o.length <= 12 && it.children().none { c -> c.text().length > 20 } }
            ?: return Triple(null, emptyList(), emptyList())
        var box: Element = head.parent() ?: return Triple(null, emptyList(), emptyList())
        while (leaves(box).size < 6 && box.parent() != null && box !== main) box = box.parent()!!
        val ls = leaves(box)
        val start = ls.indexOf(head.ownText().trim()).coerceAtLeast(0) + 1
        val rules = ArrayList<Rule>()
        val notes = ArrayList<String>()
        var i = start
        while (i < ls.size) {
            val s = ls[i]
            val n = ls.getOrNull(i + 1)
            if (n != null && s.length <= 16 && !ruleValRe.matches(s) && ruleValRe.matches(n)) { rules += Rule(s, n); i += 2; continue }
            if (s.length >= 6) notes += s
            i++
        }
        return Triple(head.ownText().trim(), rules, notes)
    }

    /** VIP、勋章之类的小标识；「VIPVIP 标识有效」这种重复文字合并成一个 */
    fun badges(main: Element): List<String> {
        val out = LinkedHashSet<String>()
        for (e in main.select("[class*=vip], [class*=badge], [class*=medal]")) {
            if (e.parents().any { p -> out.isNotEmpty() && p.className().contains("vip") }) continue
            var t = e.text().replace(Regex("\\s+"), " ").trim()
            if (t.isEmpty() || t.length > 40) continue
            t = dedupeVip(t)
            out += t
        }
        // 没有类名的情况：直接在文字里找
        if (out.none { it.contains("VIP") }) {
            leaves(main).firstOrNull { it.contains("VIP") && it.length <= 40 }?.let { out += dedupeVip(it) }
        }
        return out.toList().filter { b -> out.none { o -> o != b && o.contains(b) } }
    }

    fun dedupeVip(s: String): String {
        var t = s.replace(Regex("(VIP)\\s*(VIP)+"), "VIP")
        t = t.replace(Regex("^VIP\\s*(?=VIP)"), "")
        t = t.replace(Regex("(\\S{2,6})\\s*\\1"), "$1")
        return t.replace("VIP 标识", "VIP 标识").trim()
    }

    /** 「标题 + 数值」的统计块：一个小元素里只有两三段文字，其中一段是数字 */
    fun stats(main: Element, skip: (Element) -> Boolean = { false }): List<Stat> {
        val numRe = Regex("^[+\\-]?[\\d,]+(\\.\\d+)?\\s*(积分|分|个|人|次|天|条|元|%|级)?$|^Lv\\.?\\s*\\d+$|^LV\\s*\\d+$")
        val out = ArrayList<Stat>()
        val used = IdentityHashMap<Element, Boolean>()
        for (e in main.getAllElements()) {
            if (e === main || skip(e) || e.closest("form, .pagination, nav, table") != null) continue
            if (e.parents().any { used.containsKey(it) }) continue
            val ls = leaves(e)
            if (ls.size !in 2..3 || e.select("a[href*=/topic/]").isNotEmpty()) continue
            if (ls.any { isTime(it) }) continue
            val ni = ls.indexOfFirst { numRe.matches(it) }
            if (ni < 0) continue
            val labels = ls.filterIndexed { i, _ -> i != ni }
            val label = labels.firstOrNull() ?: continue
            if (label.length > 14 || numRe.matches(label) || amountRe.matches(ls[ni]) && label in unitWords) continue
            used[e] = true
            out += Stat(label, ls[ni], labels.getOrNull(1))
        }
        return out.distinctBy { it.label + it.value }.take(12)
    }

    private fun lastPage(d: Document, main: Element): Pair<Int, Int?> {
        val (cur, _, last) = Parser.pagination(d)
        val nums = main.select("a[href*=p=], a[href*=page=]").mapNotNull { a ->
            Regex("[?&](p|page)=(\\d+)").find(a.attr("href"))?.groupValues?.get(2)?.toIntOrNull()
        }
        val curFromUrl = Regex("[?&](p|page)=(\\d+)").find(d.location())?.groupValues?.get(2)?.toIntOrNull()
        val c = curFromUrl ?: cur
        return c to listOfNotNull(last, nums.maxOrNull()).maxOrNull()?.coerceAtLeast(c)
    }

    // 用户页顶上那一排「主题 回帖 收藏 私信 积分 通知 钱包 设置」，App 里各有入口，去掉
    private val userNav = setOf("主题", "回帖", "收藏", "私信", "积分", "通知", "钱包", "设置", "我的主题", "我的回帖", "我的收藏", "个人设置", "动态", "等级")

    private fun stripUserNav(main: Element) {
        for (box in main.select("nav, .tabs, .nav, .user-tabs, .profile-tabs, ul, div")) {
            val links = box.select("a[href]")
            if (links.size < 4) continue
            val texts = links.map { it.text().trim() }
            val hit = texts.count { it in userNav }
            val other = box.text().replace(Regex("\\s+"), "").length - texts.sumOf { it.replace(Regex("\\s+"), "").length }
            if (hit >= 4 && hit * 2 >= texts.size && other <= 6) { box.remove() }
        }
    }

    private fun filters(main: Element, url: String): List<SiteTab> {
        val box = main.select(".tab-bar, .tabs, .filter, .filters, [role=tablist], .segmented, .chips, .nav-pills").firstOrNull { it.select("a[href]").size >= 2 }
            ?: return emptyList()
        val out = box.select("a[href]").map { a ->
            SiteTab(a.text().trim(), a.attr("href"), a.hasClass("active") || a.hasClass("on") || a.hasClass("current") || a.attr("aria-selected") == "true" || a.attr("aria-current").isNotEmpty() || a.absUrl("href") == url)
        }.filter { it.label.isNotEmpty() && it.label.length <= 10 }
        box.remove()
        return out
    }

    private val emptyRe = Regex("(暂无|还没有|没有任何|没有更多|空空如也).{0,20}")

    private val pctRe = Regex("^(\\d{1,3})(\\.\\d+)?%$")

    /** 进度条：第一段是名称，有一段是百分比，其余是「完成 45/60」「还差 15」「已达标」 */
    fun progress(main: Element): List<Progress> {
        val out = ArrayList<Progress>()
        val used = IdentityHashMap<Element, Boolean>()
        for (e in main.getAllElements()) {
            if (e === main || e.parents().any { used.containsKey(it) }) continue
            val ls = leaves(e)
            if (ls.size !in 2..5) continue
            val pi = ls.indexOfFirst { pctRe.matches(it) }
            if (pi <= 0) continue
            val label = ls[0]
            if (label.length > 12 || pctRe.matches(label)) continue
            val rest = ls.drop(1).filterIndexed { i, _ -> i + 1 != pi }
            if (rest.isNotEmpty() && rest.none { it.contains("完成") || it.contains("还差") || it.contains("达标") || it.contains("/") }) continue
            used[e] = true
            val pct = pctRe.find(ls[pi])!!.groupValues[1].toInt().coerceIn(0, 100)
            out += Progress(label, pct, rest.joinToString(" · "), pct >= 100 || rest.any { it.contains("已达标") || it.contains("已完成") })
        }
        return out
    }


    // ------------------------------------------------------------ 按网站真实结构认的块（2026-11 登录后页面）
    /** 当前登录用户的积分：右上角用户菜单「会员 · 积分 632」，其次是侧栏用户卡 */
    fun balance(d: Document): Pair<String, String?>? {
        for (sel in listOf(".ucm-meta", ".user-card .user-rank", ".user-rank")) {
            val t = d.selectFirst(sel)?.text()?.trim() ?: continue
            val m = Regex("积分\\s*([\\d,]+)").find(t) ?: continue
            val group = t.substringBefore("·").trim().takeIf { it.isNotEmpty() && it.length <= 8 && !it.contains("积分") }
            return m.groupValues[1] to group
        }
        return null
    }

    /** 积分页：每条积分明细 = li.points-rewards-detail（原因、关联帖子、时间、增减） */
    fun pointsRecords(d: Document): List<Rec> = d.select("li.points-rewards-detail").mapNotNull { li ->
        val reason = li.selectFirst(".points-rewards-reason")?.text()?.trim().orEmpty()
        val time = li.selectFirst("time, .points-rewards-time")?.let { t -> t.text().trim().ifBlank { t.attr("datetime") } }.orEmpty()
        val v = li.selectFirst(".points-rewards-change-value")
        var amt = v?.selectFirst("b")?.text()?.trim() ?: v?.ownText()?.trim()
        val unit = v?.selectFirst("small")?.text()?.trim()?.ifBlank { null }
        if (amt != null && amt.isNotEmpty() && amt[0].isDigit() && amt != "0") {
            amt = (if (li.hasClass("negative") || v?.hasClass("negative") == true) "-" else "+") + amt
        }
        val topic = li.selectFirst("a.points-rewards-topic, .points-rewards-detail-meta a[href*=/topic/]")
        val extra = li.select(".points-rewards-detail-meta > :not(a):not(time)").map { it.text().trim() }.filter { it.isNotEmpty() }
        if (reason.isEmpty() && amt == null) null
        else Rec(time, reason.ifEmpty { "积分变动" }, topic?.text()?.trim()?.ifBlank { null }, topic?.absUrl("href")?.ifBlank { null },
            amt?.replace('−', '-')?.ifBlank { null }, unit, extra.joinToString(" · ").ifBlank { null })
    }

    /** 钱包：收支流水 = .point-gift-ledger-item（+N / -N、说明、时间） */
    fun ledgerRecords(d: Document): List<Rec> = d.select("li.point-gift-ledger-item").mapNotNull { li ->
        val amtEl = li.selectFirst(".point-gift-in, .point-gift-out, [class*=point-gift-in], [class*=point-gift-out]")
        var amt = amtEl?.text()?.trim()
        if (amt != null && amt.isNotEmpty() && amt[0].isDigit()) amt = (if (amtEl!!.className().contains("out")) "-" else "+") + amt
        val text = li.selectFirst(".point-gift-ledger-text")?.text()?.trim().orEmpty()
        val time = li.selectFirst(".point-gift-ledger-time, time")?.text()?.trim().orEmpty()
        val topic = li.selectFirst("a[href*=/topic/]")
        val (note, action) = if (text.contains(" · ")) text.substringBefore(" · ").trim() to text.substringAfter(" · ").trim() else null to text
        if (action.isEmpty() && amt == null) null
        else Rec(time, action.ifEmpty { "积分变动" }, topic?.text()?.trim()?.ifBlank { null }, topic?.absUrl("href")?.ifBlank { null },
            amt?.replace('−', '-')?.ifBlank { null }, "积分", note)
    }

    /** 积分规则卡片：.points-rewards-rule-card（动作 + 「增加 10 积分 / 扣减 1 积分 / 不启用」） */
    fun pointsRules(d: Document): Triple<String?, List<Rule>, List<String>>? {
        val box = d.selectFirst(".points-rewards-rules") ?: return null
        val rules = box.select(".points-rewards-rule-card").mapNotNull { c ->
            val a = c.selectFirst("span")?.text()?.trim() ?: return@mapNotNull null
            val v = c.selectFirst(".points-rewards-rule-value, strong")?.text()?.trim() ?: return@mapNotNull null
            Rule(a, v)
        }
        if (rules.isEmpty()) return null
        val title = box.selectFirst("h2, h3")?.text()?.trim() ?: "积分规则"
        val notes = box.select("p, li").map { it.text().trim() }.filter { it.isNotEmpty() && rules.none { r -> it == r.action } }.distinct()
        return Triple(title, rules, notes)
    }

    private fun structured(d: Document, url: String, html: String): Page? {
        val isPoints = d.selectFirst("li.points-rewards-detail, .points-rewards-rules, .points-redeem-inline") != null && url.contains("points_rewards")
        val isWallet = d.selectFirst(".point-gift-profile, .point-gift-ledger, .point-gift-transfer-form, .point-gift-profile-ledger") != null &&
            (url.contains("point_gift") || url.contains("wallet"))
        if (!isPoints && !isWallet) return null
        val problems = ArrayList<String>()
        val title = titleFor(url) ?: (if (isPoints) "我的积分" else "钱包")
        val main = main(d)
        // 余额
        val stats = ArrayList<Stat>()
        val walletBal = d.selectFirst(".point-gift-profile-balance strong, .point-gift-balance strong, .point-gift-balance-value")?.text()?.trim()
        val bal = walletBal?.let { it to null } ?: balance(d)
        if (bal != null) stats += Stat("当前积分", bal.first)
        else problems += "没找到积分余额（.ucm-meta / .point-gift-profile-balance）"
        bal?.second?.let { stats += Stat("用户组", it) }
        // 钱包页顶上的其他数字（今日转出额度之类）
        val walletNotes = ArrayList<String>()
        if (isWallet) d.select(".point-gift-chip").forEach { e ->
            val b = e.selectFirst("b")
            if (b != null) {
                val before = b.previousSibling()?.toString()?.let { org.jsoup.parser.Parser.unescapeEntities(it, false) }?.trim().orEmpty()
                val after = b.nextSibling()?.toString()?.let { org.jsoup.parser.Parser.unescapeEntities(it, false) }?.trim().orEmpty()
                stats += Stat(before.ifEmpty { e.text().replace(b.text(), "").trim() }, b.text().trim(), after.ifEmpty { null })
            }
            else e.text().trim().takeIf { it.isNotEmpty() }?.let { walletNotes += it }
        }
        // VIP
        val badges = d.select(".quant-vip-profile-status").map { b ->
            val txt = b.children().lastOrNull { !it.hasClass("quant-vip-badge") }?.text()?.trim() ?: b.text().trim()
            dedupeVip(if (txt.contains("VIP")) txt else "VIP $txt")
        }.filter { it.isNotBlank() }.distinct()
        // 表单（兑换码、转赠、发红包）
        val formEls = main.select("form").filter { f -> f.attr("method").lowercase() == "post" || f.select("input:not([type=hidden])").isNotEmpty() }
            .filter { !it.attr("action").contains("search") }
        val forms = ArrayList<FormSpec>(); val info = ArrayList<Pair<String, String>>()
        for (fe in formEls) {
            val spec = Parser.form(fe)
            if (spec.fields.none { it.kind !in setOf("hidden", "submit", "button") }) continue
            val panel = fe.closest(".points-redeem-inline, .point-gift-panel, section, .card") ?: fe.parent()
            val head = panel?.selectFirst(".points-redeem-inline-head strong, .admin-plugin-summary strong, h2, h3")?.text()?.trim()
            val desc = panel?.selectFirst(".points-redeem-inline-head span, .admin-plugin-summary span, p.muted, p")?.text()?.trim()
            val fromBtn = spec.submitLabel?.let { it.removePrefix("确认").removePrefix("提交").ifBlank { it } }
            forms += spec; info += (head ?: fromBtn ?: "表单") to (desc ?: "")
        }
        if (isPoints && forms.none { f -> f.action.contains("redeem") }) problems += "没找到兑换码表单（form[action=/points_redeem]）"
        // 记录
        val records = if (isPoints) pointsRecords(d) else ledgerRecords(d)
        val (page, last0) = lastPage(d, main)
        val nextLink = d.select(".pagination a").any { it.text().trim() == "下一页" }
        val last = last0
        if (records.isEmpty() && (last ?: 1) > 1) problems += "有分页（共 $last 页）但第 $page 页没认出记录"
        val recordsTitle = if (isPoints) "积分记录" else d.select(".admin-plugin-summary strong").map { it.text().trim() }.firstOrNull { it.contains("流水") } ?: "收支流水"
        val recordsSub = if (isWallet) d.select(".admin-plugin-summary").firstOrNull { it.text().contains("流水") }?.selectFirst("span")?.text()?.trim() else null
        val empty = if (records.isEmpty()) d.select(".point-gift-ledger .empty-state, .point-gift-profile-ledger .empty-state, ul.post-list .empty-state").map { it.text().trim() }
            .firstOrNull { !it.contains("主题") } ?: (if (isPoints && page <= 1) "还没有积分记录" else null) else null
        // 规则
        val pr = pointsRules(d)
        // 钱包页其余小块：可领红包、我发出的红包（标题 + 说明/空状态）
        val sections = ArrayList<Pair<String, List<String>>>()
        if (isWallet) for (panel in d.select(".point-gift-panel")) {
            if (panel.selectFirst("form") != null || panel.selectFirst(".point-gift-ledger") != null) continue
            val h = panel.selectFirst(".admin-plugin-summary strong")?.text()?.trim() ?: continue
            val ps = listOfNotNull(panel.selectFirst(".admin-plugin-summary span")?.text()?.trim()) +
                panel.select(".point-gift-packet, li, .empty-state").map { it.text().replace(Regex("\\s+"), " ").trim() }.filter { it.isNotEmpty() }.distinct().take(20)
            if (ps.isNotEmpty()) sections += h to ps
        }
        // 用户页「钱包」页签只有流水，转赠和红包在 /point_gift_wallet：两边互相切换
        val filters = if (!isWallet) emptyList() else {
            val onWalletPage = url.contains("/point_gift_wallet")
            val uid = Regex("/user/(\\d+)").find(url)?.groupValues?.get(1)
                ?: d.selectFirst("a.ucm-name[href^=/user/], .user-card a.user-name[href^=/user/], .ucm-face[href^=/user/]")?.attr("href")?.let { Regex("/user/(\\d+)").find(it)?.groupValues?.get(1) }
            listOfNotNull(
                uid?.let { SiteTab("收支流水", "/user/$it?tab=point_gift", !onWalletPage) },
                SiteTab("转赠和红包", "/point_gift_wallet", onWalletPage),
            ).takeIf { it.size == 2 } ?: emptyList()
        }
        return Page(
            title, d.location().ifBlank { url }, stats, badges, records, recordsTitle,
            pr?.second ?: emptyList(), pr?.first, (pr?.third ?: emptyList()) + walletNotes, forms, filters, sections,
            empty, page, last, nextLink || (last != null && last > page),
            formInfo = info, recognized = records.isNotEmpty() || page <= 1 && (forms.isNotEmpty() || pr != null || stats.isNotEmpty()),
            problems = problems, recordsSub = recordsSub,
        )
    }

    // ------------------------------------------------------------ 入口
    fun parse(html: String, url: String): Page {
        val d = Parser.doc(html, url)
        structured(d, d.location().ifBlank { url }, html)?.let { return it }
        val title = d.selectFirst("main h1, .page-title, h1")?.text()?.trim()?.takeIf { it.isNotBlank() && it != "HTFS" }
            ?: titleFor(url) ?: d.title().substringBefore(" - ").trim()
        val main = main(d)
        stripUserNav(main)
        val formEls = main.select("form").filter { f ->
            val m = f.attr("method").lowercase()
            !f.attr("action").contains("search") && (m == "post" || f.select("input:not([type=hidden]), textarea, select").isNotEmpty())
        }
        val formBoxes = formEls.map { fe ->
            // 表单的标题和说明：表单所在小块里、表单前面的标题和段落
            var box: Element = fe
            while (box.parent() != null && box.parent() !== main && box.parent()!!.select("form").size == 1 && box.parent()!!.text().length < fe.text().length + 240) box = box.parent()!!
            val inForm = fe.getAllElements().toHashSet()
            val prior = if (box === fe) emptyList() else box.getAllElements().toList().takeWhile { it !== fe }.filter { it !in inForm }
            val head = prior.firstOrNull { e -> (e.tagName() in setOf("h1", "h2", "h3", "h4", "h5", "legend") || e.hasClass("title") || e.className().contains("-title")) && e.text().isNotBlank() }?.text()?.trim()
            val submitText = fe.select("button, input[type=submit]").firstNotNullOfOrNull { b -> (b.text().ifBlank { b.attr("value") }).trim().ifBlank { null } }
            val t = head ?: submitText?.removePrefix("确认")?.removePrefix("提交")?.ifBlank { submitText } ?: ""
            val desc = prior.filter { e -> e.tagName() == "p" || e.hasClass("muted") || e.hasClass("hint") || e.hasClass("desc") }.joinToString(" ") { it.text().trim() }
            Triple(t, desc, Parser.form(fe))
        }.filter { it.third.fields.any { f -> f.kind !in setOf("hidden", "submit", "button") } }
        val forms = formBoxes.map { it.third }
        val filters = filters(main, d.location())
        val badges = badges(main)
        val (rulesTitle, rules, ruleNotes) = rules(main)
        // 规则块、表单、分页拿掉再找记录和统计
        val work = main.clone()
        work.select("form, .pagination").remove()
        if (rulesTitle != null) work.getAllElements().firstOrNull { it.ownText().trim() == rulesTitle }?.let { h ->
            var box: Element = h.parent() ?: h
            while (leaves(box).size < 6 && box.parent() != null && box.parent() !== work) box = box.parent()!!
            if (box !== work) box.remove()
        }
        val progress = progress(work)
        val tables = work.select("table").toList().filter { t0 -> t0.select("tr").size >= 2 }.map { tb ->
            val cap = tb.selectFirst("caption")?.text()?.trim()
                ?: tb.parents().firstNotNullOfOrNull { p -> p.previousElementSiblings().firstOrNull { it.tagName() in setOf("h2", "h3", "h4") }?.text()?.trim() } ?: ""
            val rows = tb.select("tr").map { tr -> tr.select("th, td").map { it.text().trim() } }.filter { r -> r.any { it.isNotEmpty() } }
            tb.remove(); cap to rows
        }
        val topics = if (d.select("li.post-item:not(.points-rewards-detail):not(.empty-state)").isNotEmpty()) runCatching { Parser.topicList(html, url).items }.getOrDefault(emptyList()) else emptyList()
        if (topics.isNotEmpty()) work.select("li.post-item").remove()
        for (pr in progress) {
            val hit = work.getAllElements().filter { e -> val l = leaves(e); l.firstOrNull() == pr.label && l.size <= 5 && l.any { x -> x.startsWith("${pr.pct}") && x.endsWith("%") } }
            hit.forEach { e -> e.remove() }
        }
        val records = records(work)
        val recRoots = IdentityHashMap<Element, Boolean>()
        // 统计不从记录里取
        val recTexts = records.map { it.action }.toSet()
        val stats0 = stats(work) { e -> leaves(e).any { it in recTexts } }
            .filter { s -> s.label !in setOf("下一页", "上一页") && !s.label.contains("VIP") }
        // 当前积分：页面主体里没有时，从侧栏用户卡（.user-rank-value）拿
        val bal = d.selectFirst(".user-rank-value")?.text()?.trim()
        val stats = if (bal != null && (url.contains("points") || url.contains("point_gift") || url.contains("wallet")) && stats0.none { it.label.contains("积分") && it.label.length <= 6 })
            listOf(Stat("当前积分", bal)) + stats0 else stats0
        val recordsTitle = work.select("h2, h3, h4, .section-title, .card-title").map { it.text().trim() }
            .firstOrNull { it.contains("记录") || it.contains("明细") || it.contains("流水") || it.contains("动态") }
        val all = leaves(work)
        val empty = if (records.isEmpty()) all.firstOrNull { emptyRe.containsMatchIn(it) && it.length <= 40 } else null
        // 其余说明块：标题 + 段落（不含记录、统计已经拿走的文字）
        val usedTexts = HashSet<String>().apply {
            records.forEach { r -> add(r.time); add(r.action); r.title?.let(::add); r.amount?.let(::add); r.note?.split(" · ")?.forEach(::add); r.day?.let(::add); r.unit?.let(::add) }
            stats.forEach { add(it.label); add(it.value); it.sub?.let(::add) }
            badges.forEach(::add); add(title); recordsTitle?.let(::add); empty?.let(::add)
            filters.forEach { add(it.label) }
            formBoxes.forEach { add(it.first); add(it.second); it.second.split(" ").forEach(::add) }
            progress.forEach { add(it.label) }
        }
        val sections = ArrayList<Pair<String, MutableList<String>>>()
        val recRootEls = work.getAllElements().filter { e -> e.select("time").size == 1 }
        for (e in work.select("h2, h3, h4, p, li, .desc, .hint, .tip, .muted, .alert")) {
            if (e.parents().any { it.tagName() in setOf("p", "li") }) continue
            val t = e.text().replace(Regex("\\s+"), " ").trim()
            if (t.isEmpty() || t in usedTexts || t.toIntOrNull() != null || t == "下一页" || t == "上一页" || t == "...") continue
            if (records.any { r -> t.contains(r.time) }) continue
            if (records.any { r -> r.day != null && r.day.replace(" ", "") == t.replace(" ", "") }) continue
            if (e.tagName() in setOf("h2", "h3", "h4")) sections += t to ArrayList()
            else {
                if (sections.isEmpty()) sections += "" to ArrayList()
                if (sections.last().second.none { it == t }) sections.last().second += t
            }
        }
        val (page, last) = lastPage(d, main)
        val (_, hasNext, _) = Parser.pagination(d)
        return Page(
            title, d.location().ifBlank { url }, stats, badges, records, recordsTitle,
            rules, rulesTitle, ruleNotes, forms, filters,
            sections.filter { it.second.isNotEmpty() }.filter { s -> s.first != recordsTitle }.map { it.first to it.second.toList() },
            empty, page, last, hasNext || (last != null && last > page),
            progress, tables, topics, formBoxes.map { it.first to it.second },
            recordsSub = d.selectFirst(".user_level-act-total")?.text()?.trim()?.ifBlank { null },
        )
    }

    fun titleFor(url: String): String? = when {
        url.contains("points_rewards") -> "我的积分"
        url.contains("point_gift_wallet") -> "钱包"
        url.contains("point_gift") -> "钱包"
        url.contains("report_jury") -> "评审团"
        url.contains("user_level_activity") -> "我的动态"
        url.contains("user_level") -> "我的等级"
        url.contains("like_coin_likes") -> "我的点赞"
        url.contains("invite_plus") -> "邀请中心"
        url.contains("open_api_my_key") -> "我的 API Key"
        else -> null
    }

    /** 哪些地址用这个原生个人页 */
    fun handles(url: String): Boolean {
        val u = url.substringAfter("gushi.in", url)
        return u.contains("tab=points_rewards") || u.contains("tab=point_gift") || u.startsWith("/point_gift_wallet") ||
            u.startsWith("/report_jury") || u.startsWith("/user_level") || u.startsWith("/like_coin_likes") ||
            u.startsWith("/invite_plus") || u.startsWith("/open_api_my_key")
    }

    /** 翻页地址：网站用 ?p=N（保留其余参数） */
    fun pageUrl(url: String, p: Int): String {
        val base = url.replace(Regex("([?&])p=\\d+&?"), "$1").trimEnd('?', '&')
        return if (p <= 1) base else base + (if (base.contains('?')) "&" else "?") + "p=$p"
    }
}
