package com.gushiin.app.data

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * 网站是自研论坛程序，没有公开的内容 JSON 接口，页面全部服务端渲染。
 * 这里把服务端输出的 HTML 解析成数据对象，界面全部用原生控件画。
 * 本文件不依赖 Android，可以直接在 JVM 上做单元测试。
 */
object Parser {
    const val BASE = "https://www.gushi.in"

    fun doc(html: String, url: String = "$BASE/"): Document = Jsoup.parse(html, url)

    fun abs(base: Element, url: String?): String? {
        if (url.isNullOrBlank()) return null
        val u = url.trim()
        if (u.startsWith("data:")) return null
        return try {
            java.net.URL(java.net.URL(base.baseUri().ifBlank { "$BASE/" }), u).toString()
        } catch (e: Exception) { null }
    }

    private val numRe = Regex("\\d+")
    /** 头像图片地址：src 为空或是占位图时退回懒加载的 data-src / srcset */
    fun avatarOf(img: Element?, base: Element): String? {
        if (img == null) return null
        val src = img.attr("src").takeIf { it.isNotBlank() && !it.startsWith("data:") }
            ?: img.attr("data-src").ifBlank { null } ?: img.attr("srcset").substringBefore(" ").ifBlank { null }
        return abs(base, src)
    }

    fun idFrom(href: String?, prefix: String): Long? {
        if (href == null) return null
        val i = href.indexOf(prefix)
        if (i < 0) return null
        return numRe.find(href, i + prefix.length)?.takeIf { it.range.first == i + prefix.length }?.value?.toLongOrNull()
    }

    // ------------------------------------------------------------------ 登录态
    /** 签到页上的结果：「今日已获得 24 积分」「连签 30 天」 */
    fun checkinSummary(d: Document): String? {
        val t = (d.selectFirst(".main-panel") ?: d.body()).text()
        val pts = Regex("今日已获得\\s*(\\d+)\\s*积分").find(t)?.groupValues?.get(1)
        val streak = Regex("连签\\s*(\\d+)\\s*天").find(t)?.groupValues?.get(1)
        if (pts == null && streak == null) return null
        return listOfNotNull(pts?.let { "获得 $it 积分" }, streak?.let { "连签 $it 天" }).joinToString("，")
    }

    /** 页面明确是访客状态：导航里有「登录」入口 */
    fun isGuest(d: Document): Boolean = d.selectFirst("a.nav-mine-guest, a[href=/login]") != null

    fun currentUser(d: Document): CurrentUser? {
        val n = d.selectFirst("a[href*=tab=notifications]") ?: return null
        val id = idFrom(n.attr("href"), "/user/") ?: return null
        var name = d.select("a[href=/user/$id]").map { it.text().trim() }.firstOrNull { it.isNotEmpty() }
        if (name == null) name = d.selectFirst(".user-card .user-name")?.text()?.trim()
        val unread = n.select("[class*=badge],[class*=count],[class*=dot],b,sup,span")
            .mapNotNull { it.ownText().trim().toIntOrNull() }.firstOrNull()
            ?: numRe.find(n.text())?.value?.toIntOrNull() ?: 0
        return CurrentUser(id, name ?: "用户$id", unread)
    }

    // ------------------------------------------------------------------ 列表
    /**
     * 是不是网站正常的列表页：有页面主体 main.wrap，而且不是被带到了登录页。
     * 列表解析出 0 条时用它区分"真的没帖子"和"拿到的是别的页面"。
     */
    fun isListPage(d: Document): Boolean {
        val main = d.selectFirst("main.wrap") ?: return false
        if (d.selectFirst("ul.post-list, li.post-item") != null) return true
        return main.selectFirst("form input[type=password]") == null
    }

    fun topicList(html: String, url: String = "$BASE/"): ListPage {
        val d = doc(html, url)
        val items = d.select("li.post-item[data-better-topic-list-id], li.post-item").mapNotNull { li ->
            if (li.hasClass("post-entry")) return@mapNotNull null
            val a = li.selectFirst("a.post-title[href*=/topic/]") ?: li.selectFirst("a[href*=/topic/]") ?: return@mapNotNull null
            val id = li.attr("data-better-topic-list-id").toLongOrNull() ?: idFrom(a.attr("href"), "/topic/") ?: return@mapNotNull null
            val meta = li.selectFirst(".post-meta")
            val metaSpans = meta?.children()?.toList()?.filter { it.tagName() == "span" } ?: emptyList()
            val authorA = meta?.selectFirst("a[href*=/user/]")
            val avatarImg = li.selectFirst(".post-avatar img")
            val forumA = li.selectFirst(".post-forum-meta a, a.post-forum-badge")
            // 不带链接的 span：第一个纯数字是回复数，第一个非数字是最后回复人
            val plain = metaSpans.filter { it.selectFirst("a") == null && !it.hasAttr("data-performance-time") && !it.hasClass("post-forum-meta") }
                .map { it.text().trim() }.filter { it.isNotEmpty() }
            val reply = li.attr("data-better-topic-list-reply-count").toIntOrNull() ?: plain.firstOrNull { it.all(Char::isDigit) }?.toIntOrNull()
            val lastUser = plain.firstOrNull { !it.all(Char::isDigit) }
            val timeEl = meta?.selectFirst("[data-performance-time]")
            // 2.2.2：「新帖子」列表的时间排在作者后面、版块前面，是发帖时间；其他列表排在最后回复人后面，是最后回复时间
            val timeIdx = timeEl?.let { metaSpans.indexOf(it) } ?: -1
            val forumIdx = metaSpans.indexOfFirst { it.hasClass("post-forum-meta") }
            val timeIsPost = timeIdx >= 0 && forumIdx >= 0 && timeIdx < forumIdx
            val badges = li.select(".post-title-row .topic-management-badge, .post-title-row .topic-badge:not(.pinned):not(.hot-topic-badge)")
                .map { it.text().trim() }.filter { it.isNotEmpty() && !it.replace("•", "").trim().equals("未读") }
            // 2.2.1：网页列表的「• 未读」标记：class 带 unread 的元素，或标题行里写着「未读」
            val unread = li.classNames().any { it.contains("unread", true) } ||
                li.select("[class*=unread], [class*=Unread]").any { !it.hasClass("unread-split") } ||
                li.select(".post-title-row *, .topic-meta *, .post-meta *").any { it.ownText().replace("•", "").trim() == "未读" }
            TopicSummary(
                id = id,
                title = a.text().trim(),
                author = li.attr("data-topic-list-filter-user").ifBlank { authorA?.text()?.trim() ?: avatarImg?.attr("alt") ?: "" },
                authorId = idFrom(authorA?.attr("href") ?: li.selectFirst(".post-avatar a")?.attr("href"), "/user/"),
                avatar = avatarOf(avatarImg, li) ?: idFrom(authorA?.attr("href") ?: li.selectFirst(".post-avatar a")?.attr("href"), "/user/")?.let { "$BASE/nb_avatar_avatar/$it" },
                forum = li.attr("data-topic-list-filter-forum").ifBlank { forumA?.text()?.trim() }?.ifBlank { null },
                forumId = li.attr("data-topic-list-filter-forum-id").toLongOrNull() ?: idFrom(forumA?.attr("href"), "/forum/"),
                replyCount = reply,
                lastReplyUser = lastUser,
                timeText = timeEl?.text()?.trim()?.ifBlank { null },
                activityAt = li.attr("data-better-topic-list-activity-at").toLongOrNull() ?: timeEl?.attr("data-performance-time")?.toLongOrNull(),
                pinned = li.hasClass("topic-pinned") || li.selectFirst(".topic-badge.pinned") != null,
                unread = unread,
                badges = badges,
                timeAt = timeEl?.attr("data-performance-time")?.toLongOrNull(),
                timeIsPost = timeIsPost,
                marks = marks(li.selectFirst(".post-title-row")),
            )
        }.distinctBy { it.id }
        val (page, hasNext, last) = pagination(d)
        return ListPage(items, page, hasNext, last)
    }

    /**
     * 2.2.3：标题旁的标记，照网页的 class 认：
     * 精华 / 热 等 .topic-management-badge(-digest/-hot)、查看等级 .user_level-topic-gate-badge（「需 TL1 查看」）、
     * 红包 .point-gift-topic-badge（结束了带 -end，写「红包结束」）。置顶、🔥、未读另有地方显示，这里不收。
     */
    fun marks(row: Element?): List<TopicMark> {
        if (row == null) return emptyList()
        return row.select(".topic-management-badge, .user_level-topic-gate-badge, .point-gift-topic-badge, .topic-badge:not(.pinned):not(.hot-topic-badge)")
            .mapNotNull { e ->
                val t = e.text().replace(Regex("\\s+"), " ").trim()
                if (t.isEmpty() || t.replace("•", "").trim() == "未读") return@mapNotNull null
                val kind = when {
                    e.hasClass("point-gift-topic-badge") -> if (e.hasClass("point-gift-topic-badge-end")) "giftEnd" else "gift"
                    e.hasClass("user_level-topic-gate-badge") -> "gate"
                    e.hasClass("topic-management-badge-digest") -> "digest"
                    e.hasClass("topic-management-badge-hot") -> "hot"
                    e.hasClass("topic-management-badge") -> "manage"
                    else -> "other"
                }
                TopicMark(t, kind, e.attr("title").ifBlank { null })
            }.distinctBy { it.kind to it.text }
    }

    private val GATE_TEXT = Regex("需\\s*TL\\s*\\d+\\s*(?:及以上)?\\s*查看")

    /**
     * 2.2.3：帖子页的标记。标题旁（h1.post-content-title）照列表的认法；设了查看等级的帖子，网页把「需 TL1 查看」
     * 写在主楼（li.post-entry，data-slot="topic.content_after"）里而不在标题旁，所以主楼里再找一遍：
     * 先认和列表同一个 class（user_level-topic-gate-badge），认不出时再按「需 TLn 查看」这几个字认。只看标题和主楼，
     * 不看侧栏和回帖，免得把别的帖子的标记算进来。
     */
    fun topicMarks(d: Document): List<TopicMark> {
        val title = marks(d.selectFirst("h1.post-content-title"))
        if (title.any { it.kind == "gate" }) return title
        val op = d.selectFirst("li.post-entry") ?: d.selectFirst("ul.topic-post-list > li.post-item") ?: return title
        val badge = op.selectFirst(".user_level-topic-gate-badge, [class*=topic-gate-badge]")
        val gate = if (badge != null) {
            val t = badge.text().replace(Regex("\\s+"), " ").trim()
            if (t.isEmpty()) null else TopicMark(t, "gate", badge.attr("title").ifBlank { null })
        } else {
            op.select("span, div, p, em, strong, small, b, a").firstNotNullOfOrNull { e ->
                val own = e.ownText().replace(Regex("\\s+"), " ").trim()
                if (own.length <= 16 && GATE_TEXT.matches(own)) TopicMark(own, "gate", e.attr("title").ifBlank { null }) else null
            }
        }
        return if (gate == null) title else title + gate
    }

    fun pagination(d: Document): Triple<Int, Boolean, Int?> {
        val pag = d.selectFirst(".pagination") ?: return Triple(1, false, null)
        val cur = pag.selectFirst("li.active")?.text()?.trim()?.toIntOrNull() ?: 1
        val nums = pag.select("a").mapNotNull { it.text().trim().toIntOrNull() }
        val hasNext = pag.select("a").any { it.text().contains("下一页") } || nums.any { it > cur }
        return Triple(cur, hasNext, nums.maxOrNull()?.coerceAtLeast(cur))
    }

    fun forums(html: String): List<Forum> {
        val d = doc(html)
        val out = LinkedHashMap<Long, Forum>()
        // 侧栏里带帖子数的版块列表
        for (a in d.select("a[href^=/forum/]")) {
            val id = idFrom(a.attr("href"), "/forum/") ?: continue
            val name = a.ownText().trim().ifBlank { a.text().replace(numRe, "").trim() }
            if (name.isEmpty() || name == "全部") continue
            val count = a.select("span, b, em").map { it.text().trim() }.firstOrNull { it.isNotEmpty() && it.all(Char::isDigit) }
            val old = out[id]
            if (old == null || (old.count == null && count != null)) out[id] = Forum(id, old?.name ?: name, count)
        }
        return out.values.toList()
    }

    // ------------------------------------------------------------------ 帖子详情
    fun topic(html: String, id: Long, url: String = "$BASE/topic/$id"): TopicPage {
        val d = doc(html, url)
        // 「移动版块」下拉嵌在主楼正文后面；先取出来做原生界面，再从文档里拿掉，免得正文里出现空的圆点和「没有匹配的版块」
        val move = topicMove(d, id)
        d.select("[data-topic-move], .topic-move, .topic-move-box").remove()
        val titleA = d.selectFirst("h1.post-content-title > a") ?: d.selectFirst("h1.post-content-title")
        val crumbs = d.select(".breadcrumb a[href^=/forum/]")
        val stats = d.select(".post-content-stats span").map { it.text().trim() }
        // 2.2.3：先认出标题和主楼里的「需 TL1 查看」，再把主楼里那块去掉，免得当成正文再显示一遍
        val topicMarks = topicMarks(d)
        d.select("li.post-entry .user_level-topic-gate-badge, li.post-entry [class*=topic-gate-badge]").remove()
        val rows = topicRows(d, id)
        val posts = rows.posts
        val (page, hasNext, last) = pagination(d)
        val replyPanel = d.selectFirst("#reply, .reply-panel")
        val form = replyPanel?.selectFirst("form:has(textarea)") ?: d.select("form:has(textarea)").firstOrNull { f ->
            !f.attr("action").contains("report") && f.closest(".post-item") == null
        }
        return TopicPage(
            id = id,
            title = titleA?.text()?.trim() ?: d.title().substringBefore(" - "),
            forum = crumbs.lastOrNull()?.text()?.trim(),
            forumId = idFrom(crumbs.lastOrNull()?.attr("href"), "/forum/"),
            views = stats.getOrNull(0),
            replies = stats.getOrNull(1),
            posts = posts,
            page = page,
            hasNext = hasNext,
            lastPage = last,
            replyForm = form?.let { form(it) },
            loginRequiredToReply = form == null && (replyPanel?.selectFirst("a[href=/login]") != null || replyPanel?.selectFirst(".reply-login-box") != null),
            unreadFrom = rows.unreadFrom,
            packetCsrf = d.selectFirst("#pg-overlay[data-pg-csrf]")?.attr("data-pg-csrf")?.trim()?.ifEmpty { null },
            packetClaimsUrl = d.selectFirst("#pg-overlay[data-pg-claims-url]")?.attr("data-pg-claims-url")?.trim()?.ifEmpty { null },
            unreadLabel = rows.unreadLabel,
            skipped = rows.skipped,
            move = move,
            marks = topicMarks,
            downloads = PointsDownload.boxes(d),
            myPoints = Personal.balance(d)?.first?.replace(",", "")?.toIntOrNull()
                ?: d.select(".ucm-meta, .user-rank").firstNotNullOfOrNull { Regex("积分\\s*(\\d+)").find(it.text())?.groupValues?.get(1)?.toIntOrNull() },
        )
    }

    /**
     * 网页 plugins.js 的 topic_move_*：盒子 [data-topic-move] 上有 data-endpoint、data-csrf、data-topic-id、
     * data-allowed、data-hint；每个选项是 [data-topic-move-option="版块id"]，名字在 .topic-move-option-name 里。
     */
    fun topicMove(d: Document, id: Long): TopicMove? {
        val box = d.selectFirst("[data-topic-move]") ?: return null
        val endpoint = abs(box, box.attr("data-endpoint")) ?: return null
        val options = box.select("[data-topic-move-option]").mapNotNull { o ->
            val fid = o.attr("data-topic-move-option").trim().toIntOrNull() ?: return@mapNotNull null
            if (fid <= 0) return@mapNotNull null
            val name = (o.selectFirst(".topic-move-option-name")?.text() ?: o.text()).trim()
            TopicMoveOption(fid, name.removeSuffix("移动").trim())
        }.distinctBy { it.forumId }
        return TopicMove(
            endpoint = endpoint,
            csrf = box.attr("data-csrf"),
            topicId = box.attr("data-topic-id").ifBlank { id.toString() },
            allowed = box.attr("data-allowed") != "0",
            hint = box.attr("data-hint").ifBlank { "你暂时没有移动版块的权限" },
            options = options,
        )
    }

    class TopicRows(val posts: List<Post>, val unreadFrom: String?, val unreadLabel: String?, val skipped: List<String>)

    private val postIdRe = Regex("^post-\\d+$")

    /**
     * 帖子页楼层列表。网站自己的脚本只把 li.post-item.post-entry 当楼层；
     * 同一个列表里还会插别的 li.post-item，比如未读分隔条 <li class="post-item unread-split"><span>以下为新回复</span></li>，
     * 它没有 id、没有作者和正文，以前被当成一楼，画成了一张「?」头像、标着「主楼」的空卡片。
     */
    fun topicRows(d: Document, topicId: Long): TopicRows {
        val list = d.selectFirst("ul.topic-post-list")
        val nodes = LinkedHashSet<Element>()
        list?.children()?.forEach { if (it.tagName() == "li") nodes.add(it) }
        nodes.addAll(d.select("li.post-item.post-entry"))
        val ordered = nodes.sortedBy { it.siblingIndexPath() }
        val posts = ArrayList<Post>()
        val seen = HashSet<String>()
        val skipped = ArrayList<String>()
        var pendingUnread = false
        var unreadFrom: String? = null
        var unreadLabel: String? = null
        for (li in ordered) {
            val isEntry = li.hasClass("post-entry") || postIdRe.matches(li.id())
            if (!isEntry) {
                when {
                    li.hasClass("unread-split") -> {
                        if (unreadFrom == null) { pendingUnread = true; unreadLabel = li.text().trim().ifEmpty { "以下为新回复" } }
                    }
                    // 隐藏的空节点（模板、占位）不算没认出
                    li.text().isBlank() && li.select("img, a, form").isEmpty() -> {}
                    else -> skipped.add(describe(li))
                }
                continue
            }
            if (li.id().isEmpty()) { skipped.add(describe(li) + "（没有楼层 id）"); continue }
            if (!seen.add(li.id())) continue
            var p = post(li)
            val main = li.id() == "post-$topicId" ||
                (posts.isEmpty() && p.floor == null && !li.hasAttr("data-floor") && !li.hasClass("reply-quote-tree-reply"))
            if (main) {
                // 主楼只要最上面那一次
                if (posts.any { it.isMain }) continue
                p = p.copy(isMain = true)
            }
            if (p.author.isEmpty() && p.blocks.isEmpty()) {
                val c = li.clone(); c.select(".post-ops, .post-ops-menu, form, details, script, style, template").remove()
                val words = c.text().trim()
                p = p.copy(notice = words.ifEmpty { "这一楼没有可显示的内容" })
                skipped.add("楼层 ${li.id()} 没有作者和正文，按提示显示：${words.take(40)}")
            }
            if (pendingUnread) { unreadFrom = p.domId; pendingUnread = false }
            if (p.isMain) posts.add(0, p) else posts.add(p)
        }
        return TopicRows(posts, unreadFrom, unreadLabel, skipped)
    }

    private fun Element.siblingIndexPath(): String =
        (listOf(this) + parents()).reversed().joinToString(".") { it.siblingIndex().toString().padStart(6, '0') }

    private fun describe(li: Element): String =
        "<${li.tagName()} class=\"${li.className()}\"${if (li.id().isNotEmpty()) " id=\"${li.id()}\"" else ""}> ${li.text().trim().take(40)}"

    /** 回帖接口返回的 html：一个 <li class="post-item post-entry">，解析成楼层；认不出返回 null */
    fun replyPost(html: String): Post? = runCatching {
        val d = Jsoup.parseBodyFragment(html, BASE)
        d.selectFirst("li.post-item.post-entry, li.post-entry, li[id^=post-], [id^=post-]")?.let { post(it) }?.takeIf { it.domId.isNotEmpty() }
    }.getOrNull()

    fun post(li: Element): Post {
        val authorA = li.selectFirst(".post-info a.post-author, .post-info a[href*=/user/]")
        val floorEl = li.selectFirst(".post-floor")
        val floor = li.attr("data-floor").toIntOrNull() ?: floorEl?.text()?.removePrefix("#")?.trim()?.toIntOrNull()
        val content = li.selectFirst(".post-content")
        return Post(
            domId = li.id(),
            floor = floor,
            author = authorA?.text()?.trim() ?: "",
            authorId = idFrom(authorA?.attr("href"), "/user/"),
            avatar = avatarOf(li.selectFirst(".post-avatar img, img.avatar-img"), li) ?: idFrom(authorA?.attr("href"), "/user/")?.let { "$BASE/nb_avatar_avatar/$it" },
            isOp = li.selectFirst(".topic-op-badge") != null,
            level = li.selectFirst(".user_level-badge")?.text()?.trim(),
            time = li.selectFirst(".post-time")?.text()?.trim(),
            replyTo = li.selectFirst(".quote-threads-reference")?.text()?.trim(),
            depth = li.attr("data-reply-quote-tree-depth").toIntOrNull() ?: 0,
            blocks = if (content != null) content(content) else emptyList(),
            like = like(li),
            replyUser = ownQuoteReply(li)?.attr("data-username")?.trim()?.ifEmpty { null },
            replyFloor = ownQuoteReply(li)?.attr("data-floor")?.trim()?.toIntOrNull()?.takeIf { it > 0 },
            editUrl = editLink(li),
            giftMark = li.select(".point-gift-claim-mark").firstOrNull { !inContent(it, li) }?.text()?.trim()?.ifEmpty { null },
            reward = LikePoints.reward(li)?.first,
            rewardTip = LikePoints.reward(li)?.second,
        )
    }

    /** 2.2.1：网站表情图片：地址在 /dream_emoji/ 下，或 class 带 emoji，或网页写的宽度不超过 32 */
    fun isEmoji(n: Element, src: String): Boolean =
        src.contains("/dream_emoji/") || n.classNames().any { it.contains("emoji", true) } || (n.attr("width").toIntOrNull() ?: 99) <= 32

    /** 元素是不是在这一楼的正文或引用里（正文里贴的链接、引用的别人楼层不算这一楼的按钮） */
    private fun inContent(e: Element, li: Element): Boolean {
        var p: Element? = e.parent()
        while (p != null && p !== li) {
            if (p.hasClass("post-content") || p.tagName() == "blockquote" || p.hasClass("quote-content")) return true
            if (p.tagName() == "li" && p.id().startsWith("post-")) return true  // 嵌套的子楼层
            p = p.parent()
        }
        return false
    }

    /** 2.1.22：网页给自己能编辑的楼层渲染铅笔图标（/topic_edit/ID 或 /reply_edit/ID），只认这一楼自己的 */
    fun editLink(li: Element): String? =
        li.select("a[href*=/topic_edit/], a[href*=/reply_edit/]").firstOrNull { !inContent(it, li) }
            ?.attr("href")?.trim()?.takeIf { Regex("/(topic|reply)_edit/\\d+").containsMatchIn(it) }
            ?.let { h -> Regex("/(topic|reply)_edit/\\d+").find(h)!!.value }

    /** 楼层正文的纯文字（复制、引用、核对刚发的回帖用），引用块里的内容不算 */
    fun plainText(blocks: List<Block>, withQuotes: Boolean = false): String = blocks.mapNotNull { b ->
        when (b) {
            is Block.Para -> b.spans.joinToString("") { it.text }
            is Block.Heading -> b.spans.joinToString("") { it.text }
            is Block.Code -> b.text
            is Block.Quote -> if (withQuotes) plainText(b.blocks, true) else null
            is Block.ListItem -> b.marker + " " + plainText(b.blocks, withQuotes)
            is Block.Table -> b.rows.joinToString("\n") { it.joinToString("\t") }
            is Block.Image -> b.alt?.let { "[$it]" }
            Block.Rule -> null
            is Block.RedPacket -> "[${b.title}]"
            is Block.StockEmbed -> "[行情 ${b.code} ${if (b.day) "日线" else "分时"}]"
            is Block.Hide -> if (b.unlocked && b.content.isNotEmpty()) plainText(b.content, withQuotes) else "[隐藏内容]"
            is Block.Attachment -> if (b.plain) "[附件 ${b.fileName ?: b.title}]" else null
        }
    }.filter { it.isNotBlank() }.joinToString("\n")

    /** 这一楼自己的「回复」按钮（楼中楼嵌在里面时，跳过子楼层的） */
    fun ownQuoteReply(li: Element): Element? =
        li.select(".quote-reply[data-username]").firstOrNull { it.parents().firstOrNull { p -> p.hasClass("post-item") } == li }

    fun like(li: Element): LikeInfo? {
        val action = li.selectFirst("[data-like-coin-action]") ?: return null
        val f = action.closest("form") ?: return null
        val spec = form(f)
        val count = action.attr("data-like-coin-count").toIntOrNull()
            ?: action.select("[data-like-coin-count], .like-coin-count, span, b").mapNotNull { it.ownText().trim().toIntOrNull() }.firstOrNull()
        return LikeInfo(
            formAction = spec.action,
            fields = spec.fields.filter { it.kind != "submit" && it.checked }.map { it.name to it.value },
            liked = action.attr("data-like-coin-liked") == "1",
            count = count,
            self = action.attr("data-like-coin-self") == "1",
            requireCoin = action.attr("data-like-coin-require-coin") == "1",
            options = Regex("\\d+").findAll(action.attr("data-like-coin-options")).mapNotNull { it.value.toIntOrNull() }.filter { it >= 0 }.distinct().toList(),
            isTopic = action.attr("data-like-coin-type") == "topic",
            title = action.attr("data-like-coin-title").trim().ifEmpty { null },
            tipCount = action.attr("data-like-coin-tip-count").toIntOrNull(),
            tipTotal = action.attr("data-like-coin-tip-total").toIntOrNull(),
            myPoints = action.attr("data-like-coin-my-points").toIntOrNull(),
            coined = action.attr("data-like-coin-coined") == "1",
            gate = LikePoints.gate(li),
        )
    }

    // ------------------------------------------------------------------ 表单
    fun form(f: Element): FormSpec {
        val fields = ArrayList<FormField>()
        for (el in f.select("input[name], textarea[name], select[name]")) {
            // <template> 里的是网站脚本按需插入的控件（比如人机验证），不是表单当前的字段
            if (el.parents().any { it.tagName() == "template" }) continue
            val name = el.attr("name")
            val label = labelFor(f, el)
            when (el.tagName()) {
                "textarea" -> fields += FormField(name, "textarea", el.wholeText(), label = label ?: el.attr("placeholder").ifBlank { null }, group = groupFor(f, el), placeholder = el.attr("placeholder").ifBlank { null }, required = el.hasAttr("required"),
                    min = el.attr("minlength").ifBlank { null }, max = el.attr("maxlength").ifBlank { null })
                "select" -> {
                    // 2.2.1：照浏览器：option 写了 value（哪怕是空的）就交 value，没写 value 才交文字
                    fun ov(o: Element) = if (o.hasAttr("value")) o.attr("value") else o.text().trim()
                    val opts = el.select("option").map { ov(it) to it.text().trim() }
                    val sel = el.selectFirst("option[selected]") ?: el.selectFirst("option")
                    fields += FormField(name, "select", sel?.let { ov(it) } ?: "", label = label, options = opts, group = groupFor(f, el), hint = hintFor(el))
                }
                else -> {
                    val type = el.attr("type").lowercase().ifBlank { "text" }
                    val checked = if (type == "checkbox" || type == "radio") el.hasAttr("checked") else true
                    fields += FormField(name, type, el.attr("value").ifEmpty { if (type == "checkbox") "on" else "" }, checked, label ?: el.attr("placeholder").ifBlank { null },
                        group = groupFor(f, el), placeholder = el.attr("placeholder").ifBlank { null }, hint = hintFor(el),
                        min = el.attr("min").ifBlank { null }, max = el.attr("max").ifBlank { null }, required = el.hasAttr("required"))
                }
            }
        }
        val btn = f.select("button[name], input[type=submit][name]").firstOrNull { it.attr("type").lowercase() != "button" }
        return FormSpec(
            abs(f, f.attr("action").ifBlank { f.baseUri() }) ?: f.baseUri(),
            f.attr("method").ifBlank { "get" }.lowercase(),
            fields,
            capSpec(f),
            btn?.let { it.attr("name") to it.attr("value").ifEmpty { "1" } },
            uploadSpec(f),
            f.select("button, input[type=submit]").firstOrNull { it.attr("type").lowercase() !in setOf("button", "reset") }
                ?.let { b -> b.text().ifBlank { b.attr("value") }.replace(Regex("\\s+"), " ").trim().takeIf { it.length in 1..12 } },
        )
    }

    fun uploadSpec(f: Element): UploadSpec? {
        val ed = f.selectFirst("[data-nb-editor]") ?: f.ownerDocument()?.selectFirst("[data-nb-editor]")
        val up = f.selectFirst(".attachment-uploader[data-upload-url], [data-upload-url]")
        val img = ed?.let { it.attr("data-nb-editor-cloud-url").ifBlank { it.attr("data-nb-editor-tg-url") } }?.ifBlank { null }
        val att = up?.attr("data-upload-url")?.ifBlank { null }
        val pv = ed?.attr("data-nb-editor-preview-url")?.ifBlank { null }
        if (img == null && att == null && pv == null) return null
        return UploadSpec(img?.let { abs(f, it) }, att?.let { abs(f, it) }, up?.attr("data-upload-max-mb")?.toIntOrNull() ?: 20,
            up?.selectFirst("input[type=file]")?.attr("accept")?.ifBlank { null }, pv?.let { abs(f, it) }, ed?.attr("data-nb-editor-topic")?.ifBlank { null } ?: "0")
    }

    /** 字段的分组名：所在页签面板对应的页签文字 / fieldset 的 legend / 区块里的第一个小标题 */
    private fun groupFor(f: Element, el: Element): String? {
        for (p in el.parents()) {
            if (p == f) break
            if (p.tagName() == "fieldset") p.selectFirst("> legend")?.text()?.trim()?.ifBlank { null }?.let { return it }
            val labelled = p.attr("aria-labelledby")
            if (labelled.isNotEmpty() && (p.attr("role") == "tabpanel" || p.hasAttr("data-tab-panel") || p.className().contains("panel")))
                f.ownerDocument()?.getElementById(labelled)?.text()?.trim()?.ifBlank { null }?.let { return it }
            val key = p.attr("data-tab-panel").ifBlank { p.attr("data-panel") }.ifBlank { p.attr("data-tab") }
            if (key.isNotEmpty()) {
                val tab = f.selectFirst("[data-tab-target=$key], [data-tab=$key]:not([data-tab-panel]), [aria-controls=${p.id().ifEmpty { "__none" }}]")
                tab?.text()?.trim()?.ifBlank { null }?.let { if (tab != p) return it }
            }
            if (p.id().isNotEmpty()) f.selectFirst("[aria-controls=${p.id()}], [href=#${p.id()}], [data-target=#${p.id()}]")?.text()?.trim()?.ifBlank { null }?.let { return it }
            if (p.tagName() in setOf("section", "details", "fieldset") || p.className().split(" ").any { it.endsWith("-section") || it.endsWith("-panel") || it.endsWith("-group") || it.endsWith("-card") }) {
                p.selectFirst("> summary, > h2, > h3, > h4, > header, > .title, > [class*=title], > [class*=head]")?.text()?.trim()?.take(20)?.ifBlank { null }?.let { return it }
            }
        }
        return null
    }

    private fun hintFor(el: Element): String? {
        val id = el.attr("aria-describedby")
        if (id.isNotEmpty()) el.ownerDocument()?.getElementById(id)?.text()?.trim()?.ifBlank { null }?.let { return it }
        return el.attr("title").ifBlank { null }
    }

    /** 表单里的人机验证：token 字段名、验证接口；脚本和 wasm 的地址取自整页（全站通用），取不到用默认值 */
    fun capSpec(f: Element): CapSpec? {
        val t = f.selectFirst("template[data-user-review-form-captcha]")
        if (t == null) {
            // 有的表单直接放了 <cap-widget>，没有包在模板里
            val w = f.selectFirst("cap-widget[data-cap-api-endpoint]") ?: return null
            val field = w.attr("data-cap-hidden-field-name").ifBlank { "cap-token" }
            return capSpec(f.ownerDocument()?.html() ?: "", field, w.attr("data-cap-api-endpoint"), f)
        }
        val field = t.attr("data-token-field").ifBlank { "cf-turnstile-response" }
        val ep = t.selectFirst("cap-widget[data-cap-api-endpoint]")?.attr("data-cap-api-endpoint")
            ?: Regex("data-cap-api-endpoint=\"([^\"]+)\"").find(t.html())?.groupValues?.get(1)
            ?: return null
        val page = f.ownerDocument()?.html() ?: ""
        return capSpec(page, field, ep, f)
    }

    fun capSpec(pageHtml: String, field: String, endpoint: String, base: Element? = null): CapSpec {
        val src = Regex("<script[^>]+src=\"([^\"]*/cap\\.js[^\"]*)\"").find(pageHtml)?.groupValues?.get(1) ?: "/app/assets/cap.js"
        val wasm = Regex("CAP_CUSTOM_WASM_URL\\s*=\\s*[\"']([^\"']+)[\"']").find(pageHtml)?.groupValues?.get(1)
        fun absolute(u: String) = if (u.startsWith("http")) u else BASE + (if (u.startsWith("/")) u else "/$u")
        return CapSpec(field, absolute(endpoint), absolute(src), wasm?.let { absolute(it) })
    }

    private fun labelFor(f: Element, el: Element): String? {
        val id = el.id()
        if (id.isNotEmpty()) f.selectFirst("label[for=$id]")?.text()?.trim()?.ifBlank { null }?.let { return it }
        el.closest("label")?.text()?.trim()?.ifBlank { null }?.let { return it }
        return null
    }

    /**
     * 通用站内页面：取主内容区（.forum-layout 的第一栏 / main），去掉侧栏、脚本和模板，
     * 剩下的拆成「页签 + 正文块 + 原生表单 + 帖子列表」交给原生界面画。
     */
    fun sitePage(html: String, url: String): SitePage {
        val d = doc(html, url)
        val title = d.selectFirst("main h1, .page-title, .forum-layout h1, h1")?.text()?.trim()?.ifBlank { null }
            ?: d.title().substringBefore(" - ").substringBefore(" | ").trim()
        val layout = d.selectFirst(".forum-layout")
        val main = (layout?.children()?.firstOrNull { !it.tagName().equals("aside") && !it.className().contains("sidebar") }
            ?: d.selectFirst("main.wrap") ?: d.selectFirst("main") ?: d.body()).clone()
        main.select("script, style, template, noscript, aside, .sidebar, nav.breadcrumb, .breadcrumb, [hidden], .sr-only, svg, dialog").remove()
        // 页签：?tab= 链接 / role=tab / .tabs a
        val tabs = main.select("[role=tablist] a[href], .tabs a[href], .tab-nav a[href], .profile-tabs a[href], .user-tabs a[href], nav a[href*=tab=]")
            .mapNotNull { a ->
                val href = abs(a, a.attr("href")) ?: return@mapNotNull null
                if (!href.startsWith(BASE)) return@mapNotNull null
                SiteTab(a.text().trim().ifBlank { return@mapNotNull null }, href.removePrefix(BASE),
                    a.hasClass("active") || a.hasClass("is-active") || a.attr("aria-current").isNotEmpty() || a.attr("aria-selected") == "true")
            }.distinctBy { it.path }
        main.select("[role=tablist], .tabs, .tab-nav, .profile-tabs, .user-tabs").remove()
        // 帖子列表
        val topics = if (main.selectFirst("li.post-item") != null) topicList(main.outerHtml(), url).items else emptyList()
        main.select("ul.post-list, li.post-item").remove()
        // 原生表单：排除搜索框和只有按钮的表单
        val forms = main.select("form").filter { f ->
            f.select("input[name], select[name], textarea[name]").any { it.attr("type") !in setOf("hidden", "submit", "button") }
        }.map { form(it) }
        main.select("form").remove()
        val blocks = content(main)
        val (page, hasNext, _) = pagination(d)
        return SitePage(title, url, tabs, blocks, forms, topics, hasNext, page)
    }

    fun newTopicForm(html: String, url: String = "$BASE/topic_edit"): FormSpec? {
        val d = doc(html, if (url.startsWith("http")) url else BASE + url)
        val f = d.select("form:has(textarea)").firstOrNull { it.selectFirst("input[name], select[name]") != null } ?: return null
        val box = f.selectFirst("[data-point-gift-compose]") ?: d.selectFirst("[data-point-gift-compose]")
        val packet = box?.let { b ->
            PacketCompose(
                balance = b.attr("data-balance").replace(",", "").trim().toIntOrNull(),
                rate = b.attr("data-rate").trim().toIntOrNull() ?: 0,
                toggleName = b.selectFirst("[data-point-gift-packet-toggle]")?.attr("name")?.trim()?.ifEmpty { null },
                note = b.select(".point-gift-compose-note, [data-point-gift-compose-note], small, .form-hint, p").lastOrNull()?.text()?.trim()?.ifEmpty { null },
            )
        }
        return form(f).copy(packet = packet)
    }

    // ------------------------------------------------------------------ 正文
    // ------------------------------------------------------------------ 2.2.3 附件 / 下载资源
    private fun absUrl(u: String): String = if (u.startsWith("http")) u else BASE + (if (u.startsWith("/")) u else "/$u")

    fun isAttachmentHref(href: String?): Boolean {
        if (href.isNullOrBlank()) return false
        val path = href.substringBefore('#').removePrefix(BASE).removePrefix("https://gushi.in")
        return path.startsWith("/attachment?") || path.startsWith("/attachment/")
    }

    /** 链接 name= 参数里的文件名（网站给的是 URL 编码过的） */
    fun attachmentName(href: String?): String? {
        val q = href?.substringAfter('?', "") ?: return null
        val raw = q.split('&').firstOrNull { it.startsWith("name=") }?.substringAfter("name=") ?: return null
        return runCatching { java.net.URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw).trim().ifBlank { null }
    }

    fun inlineAttachment(a: Element): Block.Attachment {
        val size = a.selectFirst(".attachment-size")?.text()?.trim()?.ifBlank { null }
        val name = a.clone().also { it.select(".attachment-size").remove() }.text().trim().ifBlank { null }
        val href = absUrl(a.attr("href"))
        return Block.Attachment(
            title = name ?: attachmentName(href) ?: "附件",
            url = href, fileName = attachmentName(href) ?: name, plain = true, size = size,
            count = a.selectFirst(".attachment-count, [data-attachment-count]")?.let { it.attr("data-attachment-count").ifBlank { it.text() } }?.trim()?.ifBlank { null },
        )
    }

    fun content(root: Element): List<Block> {
        val out = ArrayList<Block>()
        blocks(root, out, 0)
        return out
    }

    private val blockTags = setOf("p", "div", "h1", "h2", "h3", "h4", "h5", "h6", "pre", "blockquote", "ul", "ol", "table", "hr", "figure", "section", "details", "article", "dl")

    private fun blocks(root: Element, out: MutableList<Block>, depth: Int) {
        val inline = ArrayList<Node>()
        fun flush() {
            if (inline.isEmpty()) return
            emitInline(inline.toList(), out, root)
            inline.clear()
        }
        for (n in root.childNodes()) {
            if (n is Element) {
                val tag = n.tagName()
                if (n.hasClass("reply-quote-tree-reference")) {
                    flush()
                    out += Block.Quote(listOf(Block.Para(spans(n, root))))
                    continue
                }
                if (n.hasClass("e-hide")) {
                    flush()
                    out += hide(n, depth)
                    continue
                }
                if (n.hasClass("pg-card") && n.hasAttr("data-pg-id")) {
                    flush()
                    out += redPacket(n)
                    continue
                }
                if (n.hasClass("qe-card") && n.hasAttr("data-code")) {
                    flush()
                    stockEmbed(n)?.let { out += it }
                    continue
                }
                // 2.2.3：正文里的附件链接 <a href="/attachment?…" data-attachment-size>文件名<span class="attachment-size">1.9 MB</span></a>
                if (tag == "a" && isAttachmentHref(n.attr("href"))) {
                    flush()
                    out += inlineAttachment(n)
                    continue
                }
                // 「下载资源」框由 PointsDownload 单独画在主楼下面（topic/2232），正文里不再显示
                if (tag == "section" && n.hasClass("download-resource")) continue
                if (tag == "p" && n.select("a[href]").any { isAttachmentHref(it.attr("href")) }) {
                    flush()
                    blocks(n, out, depth)
                    continue
                }
                // 行情卡片包在段落里时，同样拆开
                if (tag == "p" && n.selectFirst(".qe-card[data-code]") != null) {
                    flush()
                    blocks(n, out, depth)
                    continue
                }
                // 红包卡片包在段落里时，按块拆开，免得被当成一段文字
                if (tag == "p" && n.selectFirst(".pg-card[data-pg-id]") != null) {
                    flush()
                    blocks(n, out, depth)
                    continue
                }
                if (tag == "script" || tag == "style" || tag == "template" || tag == "svg" || tag == "button" || tag == "form") continue
                if (tag in blockTags) {
                    flush()
                    when (tag) {
                        "p" -> emitInline(n.childNodes(), out, root)
                        "h1", "h2", "h3", "h4", "h5", "h6" -> {
                            val s = spans(n, root); if (s.isNotEmpty()) out += Block.Heading(tag[1] - '0', s)
                        }
                        "pre" -> out += Block.Code(n.wholeText().trimEnd('\n'))
                        "blockquote" -> {
                            val inner = ArrayList<Block>(); blocks(n, inner, depth)
                            if (inner.isNotEmpty()) out += Block.Quote(inner)
                        }
                        "ul", "ol" -> {
                            var i = n.attr("start").toIntOrNull() ?: 1
                            for (li in n.children().toList().filter { it.tagName() == "li" }) {
                                val inner = ArrayList<Block>(); blocks(li, inner, depth + 1)
                                out += Block.ListItem(if (tag == "ol") "${i++}." else "•", depth, inner)
                            }
                        }
                        "table" -> {
                            val rows = n.select("tr").map { tr -> tr.select("th, td").map { it.text().trim() } }.filter { it.isNotEmpty() }
                            if (rows.isNotEmpty()) out += Block.Table(rows)
                        }
                        "hr" -> out += Block.Rule
                        else -> blocks(n, out, depth)
                    }
                } else inline += n
            } else inline += n
        }
        flush()
    }

    /** 2.2：span.qe-card 行情卡片（quote_embed 插件），只取代码和分时/日线 */
    fun stockEmbed(el: Element): Block.StockEmbed? {
        val code = el.attr("data-code").trim()
        if (!code.matches(Regex("[A-Za-z]{0,2}\\d{5,6}"))) return null
        return Block.StockEmbed(code, el.attr("data-period").trim() == "day")
    }

    /** 2.1.20：span.pg-card 红包卡片，字段照 point_gift 插件的 HTML */
    fun redPacket(el: Element): Block.RedPacket {
        fun t(q: String) = el.selectFirst(q)?.text()?.trim().orEmpty()
        val result = el.selectFirst(".pg-card-result")
        val got = result?.takeIf { !it.hasAttr("hidden") }?.selectFirst("[data-pg-card-result-amount]")?.ownText()?.trim()?.ifEmpty { null }
        // 2.1.22：登录后网站给领过的人渲染「恭喜你拆到 N 积分」和「你已领取该红包」；
        // 就算 data-pg-state 还写着 open，也按已领取处理，点开看明细，不再提示回帖
        val sub0 = t(".pg-card-sub")
        val st0 = el.attr("data-pg-state").trim().ifEmpty { "open" }
        val st = if (st0 == "open" && (got != null || sub0.contains("你已领取") || el.hasClass("pg-card-claimed"))) "claimed" else st0
        return Block.RedPacket(
            id = el.attr("data-pg-id").trim(),
            state = st,
            title = t(".pg-card-title").ifEmpty { "红包" },
            sub = t(".pg-card-sub"),
            total = el.selectFirst(".pg-card-total strong")?.text()?.trim().orEmpty(),
            status = t("[data-pg-card-status]"),
            gotAmount = got,
            needPass = el.attr("data-pg-need-pass") == "1",
            replyOnly = el.attr("data-pg-reply-only") == "1",
            claimUrl = el.attr("data-pg-claim-url").trim().ifEmpty { "/point_gift_claim_ajax" },
            walletUrl = el.attr("data-pg-url").trim().ifEmpty { "/point_gift_wallet" },
        )
    }

    /**
     * 2.1.19：隐藏内容块。网页结构（e_hide.css）：
     * .e-hide > .e-hide-head(.e-hide-title, .e-hide-meta[-price|-ok]) > .e-hide-locked(.e-hide-tip, .e-hide-actions(form.e-hide-form > button.e-hide-btn, .e-hide-note))
     * 或 .e-hide-content（已解锁）。
     */
    fun hide(el: Element, depth: Int = 0): Block.Hide {
        fun txt(sel: String) = el.selectFirst(sel)?.text()?.replace(Regex("\\s+"), " ")?.trim()?.ifEmpty { null }
        val metaEl = el.selectFirst(".e-hide-meta")
        val meta = metaEl?.text()?.trim().orEmpty()
        // 网站把 e-hide-locked 加在最外层（<div class="e-hide e-hide-locked">）；selectFirst 也会匹配到自己
        val locked = el.selectFirst(".e-hide-locked")
        val contentEl = el.selectFirst(".e-hide-content")
        val unlocked = locked == null && (contentEl != null || metaEl?.hasClass("e-hide-meta-ok") == true)
        val tip = txt(".e-hide-tip")
        val price = Regex("(\\d+)\\s*积分").find(meta)?.groupValues?.get(1)?.toIntOrNull()
            ?: tip?.let { Regex("(\\d+)\\s*积分").find(it)?.groupValues?.get(1)?.toIntOrNull() }
        val f = (locked ?: el).selectFirst("form.e-hide-form") ?: (locked ?: el).selectFirst("form")
        val form = f?.let { fe ->
            val fields = fe.select("input[name], textarea[name], select[name]").filter { i ->
                val t = i.attr("type").lowercase()
                t !in setOf("submit", "button", "reset", "file", "image") && !((t == "checkbox" || t == "radio") && !i.hasAttr("checked"))
            }.map { i -> i.attr("name") to (if (i.tagName() == "textarea") i.text() else if (i.tagName() == "select") (i.selectFirst("option[selected]") ?: i.selectFirst("option"))?.attr("value").orEmpty() else i.attr("value")) }
            val btn = fe.select("button, input[type=submit]").firstOrNull { it.attr("type").lowercase() !in setOf("button", "reset") }
            val extra = btn?.takeIf { it.hasAttr("name") }?.let { listOf(it.attr("name") to it.attr("value")) } ?: emptyList()
            HideForm(
                action = abs(fe, fe.attr("action").ifBlank { fe.baseUri() }) ?: fe.baseUri(),
                method = fe.attr("method").ifBlank { "get" }.lowercase(),
                multipart = fe.attr("enctype").contains("multipart", true),
                fields = fields + extra,
                button = (btn?.text()?.ifBlank { btn.attr("value") } ?: "").replace(Regex("\\s+"), " ").trim().ifEmpty { price?.let { "支付 $it 积分查看" } ?: "支付积分查看" },
                disabled = btn?.hasAttr("disabled") == true || fe.hasAttr("disabled"),
            )
        }
        val login = (locked ?: el).select("a[href]").firstOrNull { a -> a.hasClass("e-hide-btn") || a.attr("href").contains("login") }
            ?.takeIf { form == null }?.let { abs(it, it.attr("href")) }
        val content = ArrayList<Block>()
        // 已解锁：正文在 .e-hide-content；没有这一层时退回 .e-hide-body（去掉说明那行）
        if (unlocked) (contentEl ?: el.selectFirst(".e-hide-body")?.clone()?.also { b -> b.select(".e-hide-tip, .e-hide-actions, .e-hide-note").remove() })
            ?.let { blocks(it, content, depth) }
        return Block.Hide(
            title = txt(".e-hide-title") ?: "隐藏内容",
            price = price,
            unlocked = unlocked,
            tip = tip,
            note = txt(".e-hide-note"),
            form = if (unlocked) null else form,
            loginUrl = if (unlocked) null else login,
            content = content,
        )
    }

    /** 把一串行内节点转成段落；里面的图片单独成块 */
    private fun emitInline(nodes: List<Node>, out: MutableList<Block>, ctx: Element) {
        val cur = ArrayList<Span>()
        fun flushPara() {
            // 去掉首尾空白
            while (cur.isNotEmpty() && cur.first().text.isBlank() && cur.first().link == null) cur.removeAt(0)
            while (cur.isNotEmpty() && cur.last().text.isBlank() && cur.last().link == null) cur.removeAt(cur.size - 1)
            if (cur.isNotEmpty() && cur.any { it.text.isNotBlank() || it.link != null }) out += Block.Para(merge(cur.toList()))
            cur.clear()
        }
        fun walk(n: Node, st: Span) {
            when (n) {
                is TextNode -> {
                    val t = n.wholeText.replace(Regex("[\\t\\r\\n ]+"), " ")
                    if (t.isNotEmpty()) cur += st.copy(text = t)
                }
                is Element -> {
                    when (val tag = n.tagName()) {
                        "br" -> cur += st.copy(text = "\n", link = null)
                        "img" -> {
                            val src = abs(ctx, n.attr("data-src").ifBlank { n.attr("src") })
                            if (src != null) {
                                if (isEmoji(n, src)) {
                                    // 2.2.1：网站表情（/dream_emoji/…）是和文字同一行的小图，复制时是「[名称]」
                                    val alt = n.attr("alt").trim().ifBlank { n.attr("title").trim() }
                                    val dream = src.contains("/dream_emoji/")
                                    cur += st.copy(text = if (!dream) alt else if (alt.isEmpty()) "[表情]" else "[$alt]", emoji = src)
                                } else {
                                    flushPara(); out += Block.Image(src, st.link, n.attr("alt").ifBlank { null })
                                }
                            }
                        }
                        "script", "style", "svg", "template", "button" -> {}
                        "pre" -> { flushPara(); out += Block.Code(n.wholeText().trimEnd('\n')) }
                        else -> {
                            if (tag in blockTags) { flushPara(); blocks(n, out, 0); return }
                            var s = st
                            when (tag) {
                                "b", "strong" -> s = s.copy(bold = true)
                                "i", "em" -> s = s.copy(italic = true)
                                "s", "del", "strike" -> s = s.copy(strike = true)
                                "code", "kbd" -> s = s.copy(code = true)
                                "a" -> s = s.copy(link = abs(ctx, n.attr("href")))
                            }
                            for (c in n.childNodes()) walk(c, s)
                        }
                    }
                }
            }
        }
        for (n in nodes) walk(n, Span(""))
        flushPara()
    }

    fun spans(el: Element, ctx: Element): List<Span> {
        val tmp = ArrayList<Block>()
        emitInline(el.childNodes(), tmp, ctx)
        return tmp.filterIsInstance<Block.Para>().flatMap { it.spans }
    }

    private fun merge(list: List<Span>): List<Span> {
        val out = ArrayList<Span>()
        for (s in list) {
            val last = out.lastOrNull()
            if (last != null && last.copy(text = "") == s.copy(text = "")) out[out.size - 1] = last.copy(text = last.text + s.text)
            else out += s
        }
        return out
    }

    // ------------------------------------------------------------------ 通知
    fun notices(html: String, url: String): List<Notice> {
        val d = doc(html, url)
        val panel = d.selectFirst(".main-panel") ?: d.body()
        // 通知列表没有固定类名：找直接子元素里带帖子链接最多的那个容器
        var best: Element? = null; var bestN = 2
        for (el in panel.select("*")) {
            if (el.closest(".pagination, nav, header, aside, .notice-links") != null) continue
            val n = el.children().count { it.selectFirst("a[href*=/topic/]") != null }
            if (n >= bestN && n >= 2) { best = el; bestN = n }
        }
        val items = best?.children()?.toList()?.filter { it.selectFirst("a[href*=/topic/]") != null } ?: return emptyList()
        return items.mapNotNull { li ->
            val text = li.text().replace(Regex("查看 \\S+ 的个人主页"), "").replace("查看主题", "").trim()
            if (text.isEmpty()) return@mapNotNull null
            val a = li.selectFirst("a[href*=replyid]") ?: li.selectFirst("a[href*=/topic/]")
            val timeEl = li.selectFirst("[data-performance-time], time, .time, [class*=time]")
            val t = timeEl?.text()?.trim()?.ifBlank { null }
            val img = li.selectFirst("img.avatar-img, img[class*=avatar], [class*=avatar] img, img[src*=avatar]")
            val actorA = li.selectFirst("a[href*=/user/]:not(:has(img))")
            Notice(if (t != null) text.replace(t, "").trim() else text, a?.let { abs(li, it.attr("href")) }, t,
                li.className().contains("unread") || li.className().contains("is-new") || li.selectFirst(".unread, .is-unread, .new-dot") != null,
                avatar = abs(li, img?.attr("src")?.ifBlank { null } ?: img?.attr("data-src"))
                    ?: idFrom(li.selectFirst("a[href*=/user/]")?.attr("href"), "/user/")?.let { "$BASE/nb_avatar_avatar/$it" },
                actor = actorA?.text()?.trim()?.ifBlank { null } ?: img?.attr("alt")?.ifBlank { null })
        }
    }

    // ------------------------------------------------------------------ 用户
    fun profile(html: String, id: Long): UserProfile {
        val d = doc(html, "$BASE/user/$id")
        val panel = d.selectFirst(".main-panel") ?: d.body()
        val name = d.title().substringBefore(" - ").substringBefore(" 的").trim().ifBlank { "用户$id" }
        val avatar = avatarOf(panel.selectFirst("img.avatar-img, .user-avatar img, img[class*=avatar]"), panel) ?: "$BASE/nb_avatar_avatar/$id"
        val info = panel.select(".profile-stats > *, .user-stats > *, .profile-meta > *, [class*=profile-stat]")
            .map { it.text().trim() }.filter { it.isNotEmpty() && it.length < 40 }.distinct().take(8)
        return UserProfile(id, name, avatar, info)
    }

    // ------------------------------------------------------------------ 行情
    private val giNames = mapOf(
        "SH000001" to ("上证指数" to "🇨🇳"), "SZ399001" to ("深证成指" to "🇨🇳"), "SZ399006" to ("创业板指" to "🇨🇳"),
        "HSI" to ("恒生指数" to "🇭🇰"), "KS11" to ("韩国KOSPI" to "🇰🇷"), "IXIC" to ("纳斯达克" to "🇺🇸"),
        "SPX" to ("标普500" to "🇺🇸"), "DJI" to ("道琼斯" to "🇺🇸"), "GDAXI" to ("德国DAX30" to "🇩🇪"), "N225" to ("日经225" to "🇯🇵"),
    )

    /** 首页侧栏里的指数名称，用来给接口里的代码配名字 */
    fun indexNames(html: String): Map<String, Pair<String, String>> {
        val d = doc(html)
        return d.select("li[data-gi-key]").associate { li ->
            li.attr("data-gi-key") to ((li.selectFirst(".gi-label")?.text()?.trim() ?: "") to (li.selectFirst(".gi-flag")?.text()?.trim() ?: ""))
        }
    }

    fun quotes(json: org.json.JSONObject, names: Map<String, Pair<String, String>>): Pair<String, List<IndexQuote>> {
        val rows = json.optJSONArray("rows") ?: return "" to emptyList()
        val out = ArrayList<IndexQuote>()
        for (i in 0 until rows.length()) {
            val r = rows.getJSONObject(i)
            val k = r.optString("k")
            val fb = giNames[k]
            val nm0 = names[k]?.takeIf { it.first.isNotBlank() } ?: fb ?: (k to "")
            val nm = nm0.first.trim() to (nm0.second.trim().ifBlank { fb?.second ?: "" })
            val tone = r.optString("tone")
            val last = r.optString("last")
            out += IndexQuote(nm.first + if (last.isNotBlank()) "  $last" else "", nm.second, r.optString("pct"), when { tone.contains("up") -> true; tone.contains("down") -> false; else -> null })
        }
        return json.optString("time") to out
    }

    fun flashes(html: String): List<Flash> {
        val d = Jsoup.parseBodyFragment("<ul>$html</ul>", "$BASE/")
        var day: String? = null
        val out = ArrayList<Flash>()
        for (li in d.select("li")) {
            if (li.hasClass("kf-day")) { day = li.text().trim(); continue }
            if (!li.hasClass("kf-item")) continue
            val title = li.selectFirst(".kf-title")
            title?.select(".kf-badge")?.remove()
            out += Flash(day, li.selectFirst(".kf-time")?.text()?.trim() ?: "", title?.text()?.trim() ?: "",
                li.selectFirst(".kf-text")?.text()?.trim() ?: "", li.hasClass("is-important"))
        }
        return out
    }
}
