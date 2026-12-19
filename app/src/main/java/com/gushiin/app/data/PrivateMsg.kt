package com.gushiin.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * 2.1.14：私信（网站「我的私信」插件 mymsg）。
 *
 * 网站的做法（2026-11-15 看 plugins.js / plugins.css 和登录后的页面文字）：
 * - 会话列表在 /user/{我}?tab=mymsg，每个会话是一个 .mymsg-thread 链接（…&peer={对方}），
 *   里面有头像、.mymsg-thread-name、.mymsg-thread-time、.mymsg-thread-preview、.mymsg-thread-count（「16 条」）、
 *   未读角标 .mymsg-badge；「私信」页签上的 .mymsg-tab-badge 是未读总数。
 * - 对话页是 …&peer={对方}：.mymsg-head-name 是对方，[data-mymsg-stream] 里依次是 .mymsg-day（日期）、
 *   .mymsg-unread-divider、.mymsg-msg（.mymsg-msg-name、时间、.mymsg-bubble、自己发的带 .mymsg-read-status「已读」，
 *   别人发的带「举报」链接 /pmg?message={id}）。第一条未读带 data-mymsg-first-unread，网页打开时停在那里。
 * - 发送：form[data-mymsg-form]，网页脚本 fetch(form.action, POST, FormData(form), X-Requested-With)，
 *   返回 JSON {ok, message|error}；ok 就刷新页面。字数上下限在 textarea 的 data-mymsg-max / data-mymsg-min。
 *
 * 没拿到登录后的原始 HTML，只有 CSS 类名和页面文字，所以解析时每一项都留了按链接和文字的兜底。
 * 发送时表单地址和隐藏字段全部从页面上读，不写死。
 */
object PrivateMsg {
    data class Thread(val peer: Long, val name: String, val avatar: String?, val time: String, val preview: String,
                      val count: Int?, val unread: Int, val link: String)
    data class Inbox(val threads: List<Thread>, val unreadTotal: Int)

    sealed class Item {
        data class Day(val text: String) : Item()
        object UnreadDivider : Item()
        data class Msg(val id: Long?, val author: String, val avatar: String?, val time: String, val mine: Boolean,
                       val read: Boolean?, val blocks: List<Block>, val text: String, val firstUnread: Boolean) : Item()
    }

    data class Form(val action: String, val fields: List<Pair<String, String>>, val textName: String, val max: Int, val min: Int)
    data class Conversation(val peer: Long, val peerName: String, val items: List<Item>, val form: Form?, val disabled: String?,
                            /** 网站说「该用户不存在或已注销」时的原话（没有会话区，只有这一句） */ val missing: String? = null) {
        val messages get() = items.filterIsInstance<Item.Msg>()
        /** 网页 mymsg_scroll_stream：有未读停在第一条未读（含分界线），全部已读停在最新一条 */
        val startIndex: Int get() {
            val d = items.indexOfFirst { it is Item.UnreadDivider }
            if (d >= 0) return d
            val f = items.indexOfFirst { it is Item.Msg && it.firstUnread }
            return if (f >= 0) f else (items.size - 1).coerceAtLeast(0)
        }
    }

    private val peerRe = Regex("[?&]peer=(\\d+)")
    private fun intIn(s: String?) = s?.let { Regex("\\d+").find(it.replace(",", ""))?.value?.toIntOrNull() }
    private fun Element.txt(sel: String) = selectFirst(sel)?.text()?.trim().orEmpty()

    fun peerOf(href: String): Long? = peerRe.find(href)?.groupValues?.get(1)?.toLongOrNull()

    // ------------------------------------------------------------------ 会话列表
    fun inbox(d: Document): Inbox {
        val nodes = d.select(".mymsg-thread").ifEmpty { d.select(".mymsg-list a[href*=peer=]") }
            .ifEmpty { d.select("a[href*=tab=mymsg][href*=peer=]") }
        val threads = nodes.mapNotNull { el ->
            val a = if (el.tagName() == "a") el else el.selectFirst("a[href*=peer=]") ?: return@mapNotNull null
            val href = a.absUrl("href").ifEmpty { a.attr("href") }
            val peer = peerOf(href) ?: return@mapNotNull null
            val name = el.txt(".mymsg-thread-name").ifEmpty { el.selectFirst("strong, b")?.text()?.trim().orEmpty() }
            Thread(
                peer = peer, name = name.ifEmpty { "用户 $peer" },
                avatar = el.selectFirst(".mymsg-thread-avatar img, img")?.absUrl("src")?.ifEmpty { null },
                time = el.txt(".mymsg-thread-time"), preview = el.txt(".mymsg-thread-preview"),
                count = intIn(el.txt(".mymsg-thread-count")),
                unread = intIn(el.txt(".mymsg-badge")) ?: 0,
                link = href,
            )
        }.distinctBy { it.peer }
        val tab = intIn(d.selectFirst(".mymsg-tab-badge")?.text())
        return Inbox(threads, tab ?: threads.sumOf { it.unread })
    }

    // ------------------------------------------------------------------ 对话
    fun conversation(d: Document, peer: Long, myName: String?): Conversation {
        val stream = d.selectFirst("[data-mymsg-stream]") ?: d.selectFirst(".mymsg-stream")
        val peerName = d.txt(".mymsg-head-name").ifEmpty { d.selectFirst(".mymsg-head a[href*=/user/]")?.text()?.trim().orEmpty() }
        val items = ArrayList<Item>()
        stream?.children()?.forEach { el ->
            when {
                el.hasClass("mymsg-day") -> items += Item.Day(el.text().trim())
                el.hasClass("mymsg-unread-divider") -> items += Item.UnreadDivider
                el.hasClass("mymsg-msg") || el.selectFirst(".mymsg-bubble") != null -> {
                    val first = el.hasAttr("data-mymsg-first-unread")
                    if (first && items.none { it is Item.UnreadDivider }) items += Item.UnreadDivider
                    items += msg(el, myName, first)
                }
                el.selectFirst(".mymsg-unread-divider") != null -> items += Item.UnreadDivider
            }
        }
        val f = d.selectFirst("form[data-mymsg-form]")
        val form = f?.let { fm ->
            val area = fm.selectFirst("textarea")
            val skip = setOf("file", "submit", "button", "image")
            val fields = fm.select("input[name]").toList()
                .filter { e -> e.attr("type").lowercase() !in skip }
                .filter { e -> e.attr("type").lowercase() !in setOf("checkbox", "radio") || e.hasAttr("checked") }
                .map { e -> e.attr("name") to e.attr("value") }
            Form(fm.absUrl("action").ifEmpty { d.location() }, fields, area?.attr("name")?.ifEmpty { null } ?: "content",
                area?.attr("data-mymsg-max")?.toIntOrNull() ?: area?.attr("maxlength")?.toIntOrNull() ?: 0,
                area?.attr("data-mymsg-min")?.toIntOrNull() ?: 0)
        }
        val disabled = d.selectFirst(".mymsg-reply-disabled")?.text()?.trim()?.ifEmpty { null }
        // 不存在的用户：.mymsg-wrap 里只有一个 .mymsg-empty（「该用户不存在或已注销」），没有会话头、会话区和表单
        val missing = if (stream == null && form == null && disabled == null && peerName.isEmpty())
            d.selectFirst(".mymsg-wrap > .mymsg-empty p, .mymsg-wrap .mymsg-empty p")?.text()?.trim()?.ifEmpty { null } else null
        return Conversation(peer, peerName.ifEmpty { "私信" }, items, form, disabled, missing)
    }

    private fun msg(el: Element, myName: String?, first: Boolean): Item.Msg {
        val author = el.txt(".mymsg-msg-name")
        val report = el.selectFirst("a[href*=pmg?message=]")
        val id = report?.attr("href")?.let { Regex("message=(\\d+)").find(it)?.groupValues?.get(1)?.toLongOrNull() }
            ?: el.attr("data-id").toLongOrNull() ?: el.attr("data-message-id").toLongOrNull()
        val status = el.selectFirst(".mymsg-read-status")
        val mine = el.hasClass("me") || el.hasClass("mine") || el.hasClass("is-me") || el.hasClass("mymsg-msg-me") || status != null ||
            (report == null && myName != null && author == myName)
        val head = el.selectFirst(".mymsg-msg-head")
        val time = head?.selectFirst("time")?.text()?.trim()
            ?: head?.children()?.firstOrNull { !it.hasClass("mymsg-msg-name") && it.selectFirst("a[href*=pmg]") == null && it.text().isNotBlank() && !it.hasClass("mymsg-read-status") }?.text()?.trim()
            ?: el.selectFirst("time")?.text()?.trim() ?: ""
        val bubble = el.selectFirst(".mymsg-bubble") ?: el
        val blocks = runCatching { Parser.content(bubble) }.getOrDefault(emptyList())
        return Item.Msg(id, author, el.selectFirst(".mymsg-msg-avatar img, img")?.absUrl("src")?.ifEmpty { null }, time, mine,
            status?.text()?.trim()?.let { it.contains("已读") }, blocks, bubble.wholeText().trim(), first)
    }

    // ------------------------------------------------------------------ 字数（网页 mymsg_check_len：按字符计，先 trim）
    fun check(text: String, f: Form): String? {
        val len = text.trim().codePointCount(0, text.trim().length)
        return when {
            len == 0 -> "私信内容不能为空"
            f.max in 1 until len -> "私信内容过长，最多 ${f.max} 个字"
            f.min > 0 && len < f.min -> "字数太少，至少需要 ${f.min} 个字"
            else -> null
        }
    }

    /** 发送时的字段：表单里原有的字段（_csrf、peer 等）+ 正文，和网页 new FormData(form) 一致 */
    fun sendFields(f: Form, text: String): List<Pair<String, String>> =
        f.fields.filter { it.first != f.textName } + (f.textName to text)

    // ------------------------------------------------------------------ 网络
    private fun base(uid: Long) = "/user/$uid?tab=mymsg"

    suspend fun loadInbox(uid: Long): Inbox {
        val (h, u) = Api.html(base(uid))
        return withContext(Dispatchers.Default) { inbox(Parser.doc(h, u)).also { KnownUsers.addThreads(it.threads) } }
    }

    suspend fun loadConversation(uid: Long, peer: Long, myName: String?): Conversation {
        val (h, u) = Api.html(base(uid) + "&peer=$peer")
        return withContext(Dispatchers.Default) {
            conversation(Parser.doc(h, u), peer, myName).also { c -> if (c.missing == null && c.peerName != "私信") KnownUsers.add(peer, c.peerName) }
        }
    }

    /**
     * 照网页私信页的真实脚本（plugins.js 里 mymsg_bind_form，2026-11-16 登录后抓的）：
     * POST form.action（/mymsg_send），X-Requested-With: XMLHttpRequest，body 是 new FormData(form)，
     * 即 multipart 的 _csrf、peer、content 三项（图片走另一个接口 /mymsg_image_upload，App 没做）。
     * 回 JSON：ok 为真算成功；否则显示 data.message || data.error，都没有时网页显示「发送失败，请重试」。
     */
    suspend fun send(uid: Long, c: Conversation, text: String): SubmitResult {
        val f = c.form ?: return SubmitResult(false, c.missing ?: c.disabled ?: "这个会话不能回复", null)
        check(text, f)?.let { return SubmitResult(false, it, null) }
        val r = Api.submit(f.action, sendFields(f, text.trim()), Api.BASE + base(uid) + "&peer=${c.peer}", multipart = true)
        Diag.log("发私信给 ${c.peer}：" + if (r.ok) "成功" else "失败，网站回「${r.message ?: "（没给原因）"}」")
        return if (r.ok || r.message != null) r else r.copy(message = "发送失败，请重试")
    }

    /** 系统通知用：每个有未读的会话一个键，内容变了键就变 */
    fun alertKey(t: Thread) = "pm:${t.peer}:${t.count ?: 0}:${t.unread}:${t.preview.hashCode()}"
}
