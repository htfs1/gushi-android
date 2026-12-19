package com.gushiin.app.data

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * 「炒作风向」：网站 market_focus 插件。
 *
 * 数据来源（2026-11-09 核对）：没有单独的数据接口。卡片由服务器直接渲染在首页 `/` 的帖子列表最前面，
 * 只有登录论坛后才渲染（访客取首页没有这张卡片）。插件脚本 plugins.js 里的 market_focus 只负责切页签，
 * 默认页签由卡片上的 data-mf-default 决定（盘前 today / 盘后 tomorrow）。
 *
 * 结构：[data-mf-card] > .mf-head(.mf-title, .mf-updated) + .mf-tabs > [data-mf-tab]，
 * 每个页签一个 [data-mf-panel]，里面是 .mf-item（.mf-idx 序号、.mf-item-tit 里的 a.mf-item-link 标题和 .mf-time 时间、
 * .mf-theme 题材、.mf-item-sum 摘要、.mf-stocks 相关个股），空时是 .mf-empty / .mf-empty-title，休市是 .mf-closed。
 * 条目详情是 /mf_detail/{id}（盘前机会）或 /mf_detail/{id}?kind=topic（明天炒什么），同样要登录。
 * 个股链接指向 i.gushi.in/chart.html?code=xxxxxx，App 里会打开原生个股页。
 */
object MarketFocus {
    data class Stock(val name: String, val code: String?, val url: String?, val rate: String?, val dir: Int, val desc: String? = null)
    data class Item(
        val index: String?, val title: String, val url: String?, val time: String?,
        val theme: String?, val summary: String?, val stocks: List<Stock>,
    )
    data class Tab(val key: String, val label: String, val items: List<Item>, val empty: String?)
    data class Card(val title: String, val updated: String?, val defaultTab: String, val tabs: List<Tab>, val closed: String?) {
        val itemCount get() = tabs.sumOf { it.items.size }
    }
    data class Detail(
        val title: String, val meta: String?, val lead: String?, val blocks: List<Block>,
        val stocksTitle: String?, val stocks: List<Stock>, val note: String?,
        val identity: List<Pair<String, String>>, val identityTip: String?,
    )

    private val codeRe = Regex("[?&](?:code|symbol|stock)=([A-Za-z]{0,2}\\d{5,6}(?:\\.[A-Za-z]{2})?)")
    private val rateRe = Regex("[+-]?\\d+(?:\\.\\d+)?%")

    fun codeOf(url: String?): String? = url?.let { codeRe.find(it)?.groupValues?.get(1) }

    private fun Element.t(): String = text().replace('\u00a0', ' ').trim()
    private fun Element?.tOrNull(): String? = this?.t()?.ifEmpty { null }

    /** 涨跌方向：先看网站给的类名（mf-up / mf-down / mf-flat），没有再看符号 */
    fun dirOf(el: Element?, text: String?): Int {
        if (el != null) {
            val cls = (el.className() + " " + el.parents().take(2).joinToString(" ") { it.className() })
            if (cls.contains("mf-up") || cls.contains("is-up")) return 1
            if (cls.contains("mf-down") || cls.contains("is-down")) return -1
            if (cls.contains("mf-flat")) return 0
        }
        val s = text?.trim().orEmpty()
        return when {
            s.startsWith("-") || s.startsWith("−") -> -1
            s.startsWith("+") -> 1
            s.isNotEmpty() && rateRe.matches(s) && s.trimEnd('%').toDoubleOrNull()?.let { it > 0 } == true -> 1
            else -> 0
        }
    }

    private fun stockFrom(el: Element, base: String): Stock? {
        val link = el.selectFirst("a.mf-stock-link, a[href*=code=], a[href]")
        val rateEl = el.selectFirst(".mf-rate")
        val rate = rateEl.tOrNull() ?: rateRe.find(el.t())?.value
        var name = (el.selectFirst(".mf-detail-stock-name, .mf-stock-name") ?: link)?.let { n ->
            val c = n.clone(); c.select(".mf-rate").remove(); c.t()
        }.orEmpty()
        if (name.isEmpty()) name = el.clone().also { it.select(".mf-rate, .mf-detail-stock-desn").remove() }.t()
        if (rate != null) name = name.replace(rate, "").trim()
        if (name.isEmpty()) return null
        val url = link?.absUrl("href")?.ifEmpty { null } ?: link?.attr("href")?.ifEmpty { null }?.let { abs(it, base) }
        val code = codeOf(url) ?: el.attr("data-code").ifEmpty { null } ?: link?.attr("data-code")?.ifEmpty { null }
        return Stock(name, code, url, rate, dirOf(rateEl, rate), el.selectFirst(".mf-detail-stock-desn").tOrNull())
    }

    private fun abs(href: String, base: String): String = when {
        href.startsWith("http") -> href
        href.startsWith("//") -> "https:$href"
        href.startsWith("/") -> base.trimEnd('/') + href
        else -> href
    }

    private fun itemFrom(el: Element, base: String): Item? {
        val link = el.selectFirst("a.mf-item-link") ?: el.selectFirst(".mf-item-tit a[href]") ?: el.selectFirst("a[href*=mf_detail]")
        val time = el.selectFirst(".mf-time").tOrNull()
        val title = (link ?: el.selectFirst(".mf-item-tit"))?.let { n ->
            val c = n.clone(); c.select(".mf-time, .mf-theme").remove(); c.t()
        }.orEmpty()
        if (title.isEmpty()) return null
        val url = link?.absUrl("href")?.ifEmpty { null } ?: link?.attr("href")?.ifEmpty { null }?.let { abs(it, base) }
        val stocks = el.select(".mf-stock").mapNotNull { stockFrom(it, base) }
        return Item(
            index = el.selectFirst(".mf-idx").tOrNull()?.trimEnd('.', '、'),
            title = title, url = url, time = time,
            theme = el.select(".mf-theme").map { it.t() }.filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { null },
            summary = el.selectFirst(".mf-item-sum").tOrNull(),
            stocks = stocks,
        )
    }

    /** 从首页 HTML 里取卡片；页面上没有卡片返回 null */
    fun parseCard(html: String, url: String = Api.BASE + "/"): Card? = parseCard(Parser.doc(html, url))

    fun parseCard(d: Document): Card? {
        val card = d.select("[data-mf-card]").firstOrNull { el -> el.parents().none { it.tagName() == "template" } } ?: return null
        val base = Api.BASE
        val head = card.selectFirst(".mf-head")
        val title = card.selectFirst(".mf-title").tOrNull()?.let { t ->
            val upd = card.selectFirst(".mf-title .mf-updated").tOrNull()
            if (upd != null) t.replace(upd, "").trim() else t
        } ?: head?.clone()?.also { it.select(".mf-updated, .mf-tabs, [data-mf-tab]").remove() }.tOrNull() ?: "炒作风向"
        val updated = card.selectFirst(".mf-updated").tOrNull()
        val tabEls = card.select("[data-mf-tab]")
        val panelEls = card.select("[data-mf-panel]")
        val labels = tabEls.associate { it.attr("data-mf-tab") to it.t() }
        val tabs = ArrayList<Tab>()
        if (panelEls.isNotEmpty()) {
            for (p in panelEls) {
                val key = p.attr("data-mf-panel")
                val items = p.select(".mf-item").mapNotNull { itemFrom(it, base) }
                val empty = if (items.isEmpty()) (p.selectFirst(".mf-empty-title") ?: p.selectFirst(".mf-empty") ?: p.selectFirst(".mf-closed")).tOrNull() ?: p.t().ifEmpty { null } else null
                tabs += Tab(key, labels[key]?.ifEmpty { null } ?: defaultLabel(key), items, empty)
            }
        } else {
            // 没有页签结构（网站以后可能改成单栏）：整张卡片当成一栏
            val items = card.select(".mf-item").mapNotNull { itemFrom(it, base) }
            tabs += Tab("all", title, items, if (items.isEmpty()) card.selectFirst(".mf-empty-title, .mf-empty").tOrNull() else null)
        }
        val def = card.attr("data-mf-default").ifEmpty { tabs.firstOrNull()?.key ?: "today" }
        val closed = card.select(".mf-closed").firstOrNull { c -> c.parents().none { it.hasAttr("data-mf-panel") } }.tOrNull()
        return Card(title, updated, def, tabs, closed)
    }

    private fun defaultLabel(key: String) = when (key) {
        "today" -> "盘前机会"
        "tomorrow" -> "明天炒什么"
        else -> key
    }

    /** 条目详情页 /mf_detail/{id}；认不出结构返回 null */
    fun parseDetail(html: String, url: String): Detail? {
        val d = Parser.doc(html, url)
        val root = d.selectFirst(".mf-detail") ?: d.selectFirst(".mf-detail-title")?.parent() ?: return null
        val title = root.selectFirst(".mf-detail-title").tOrNull() ?: return null
        val body = root.selectFirst(".mf-detail-body")
        val blocks = if (body != null) {
            val c = body.clone()
            // 小节标题（【今日导读】【政策】…）当成标题显示
            c.select(".mf-detail-sub").forEach { if (!it.tagName().matches(Regex("h[1-6]"))) it.tagName("h4") }
            Parser.content(c)
        } else emptyList()
        val stocksBox = root.selectFirst(".mf-detail-stocks")
        val stocks = stocksBox?.select(".mf-detail-stock")?.mapNotNull { stockFrom(it, Api.BASE) }.orEmpty()
        val idBox = root.selectFirst(".mf-identity") ?: d.selectFirst(".mf-identity")
        val identity = idBox?.select(".mf-identity-tit")?.mapNotNull { tit ->
            val v = tit.nextElementSibling()?.takeIf { it.hasClass("mf-identity-val") } ?: tit.parent()?.selectFirst(".mf-identity-val")
            val k = tit.t(); val vv = v.tOrNull()
            if (k.isEmpty() || vv == null) null else k to vv
        }.orEmpty()
        return Detail(
            title = title,
            meta = root.selectFirst(".mf-detail-meta").tOrNull(),
            lead = root.selectFirst(".mf-detail-lead").tOrNull(),
            blocks = blocks,
            stocksTitle = stocksBox?.selectFirst(".mf-detail-stocks-tit").tOrNull(),
            stocks = stocks,
            note = root.selectFirst(".mf-detail-note").tOrNull(),
            identity = identity,
            identityTip = idBox?.selectFirst(".mf-identity-tip").tOrNull(),
        )
    }

    /** 详情地址只留站内路径，方便路由和缓存 */
    fun pathOf(url: String): String = url.removePrefix(Api.BASE).removePrefix("https://gushi.in").ifEmpty { "/" }
}
