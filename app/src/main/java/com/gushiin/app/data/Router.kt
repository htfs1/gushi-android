package com.gushiin.app.data

import java.net.URI
import java.net.URLDecoder

/**
 * 链接分流：gushi.in 和它的所有子域名一律留在 App 里（能原生的走原生，其余走内置网页），
 * 只有真正的站外链接才交给系统。纯函数，方便单元测试。
 */
object Router {
    sealed class Route {
        data class Topic(val id: Long, val floor: Int?, val postId: String? = null, val page: Int? = null) : Route()
        /** 当前帖子里的楼层锚点（#post-123） */
        data class Anchor(val postId: String) : Route()
        data class User(val id: Long, val tab: String?) : Route()
        /** 2.1.14 私信：会话列表 / 和某人的对话 */
        data class Pm(val peer: Long?) : Route()
        data class Forum(val id: Long) : Route()
        data class Image(val url: String) : Route()
        data class Tab(val index: Int) : Route()
        data class Stock(val code: String, val name: String? = null) : Route()
        data class SitePage(val path: String, val title: String) : Route()
        data class Web(val url: String, val title: String) : Route()
        data class Download(val url: String) : Route()
        object Login : Route()
        object NewTopic : Route()
        object Search : Route()
        object Notices : Route()
        object QuantLogin : Route()
        data class External(val url: String) : Route()
        object None : Route()
    }

    const val TAB_HOME = 0
    const val TAB_QUANT = 1
    const val TAB_CHAT = 2
    const val TAB_MARKET = 3

    /** 已知站内页面的中文名，原生页打开时先用它当标题 */
    val titles = mapOf(
        "theme_library" to "题材库", "theme_library_detail" to "题材详情", "market_replay" to "复盘", "avoid_risk" to "避雷",
        "dark_flow" to "暗盘", "ai_wencai_workbench" to "Ai 问财", "profile" to "个人设置", "user_privacy" to "隐私设置",
        "like_coin_likes" to "我的点赞", "user_level" to "我的等级", "user_level_activity" to "我的动态", "invite_plus" to "邀请中心",
        "open_api_my_key" to "我的 API Key", "report_jury" to "评审团", "point_gift_wallet" to "我的钱包", "color_scheme" to "切换色系",
        "quant_points_payment" to "量化商城", "online_chat" to "聊天室",
    )

    /** 必须用内置网页的：第三方支付、靠网站脚本的授权/人机验证 */
    private val webOnly = setOf("quant_points_payment", "ai_wencai_workbench", "oauth", "auth", "linuxdo", "github", "register", "logout", "pay", "payment", "checkout")
    private val fileExt = Regex(".*\\.(zip|rar|7z|tar|gz|pdf|docx?|xlsx?|pptx?|csv|txt|apk|exe|mp4|mov|mp3|wav|json|ex4|ex5|mq4|mq5|py|ipynb)$", RegexOption.IGNORE_CASE)
    private val imgExt = Regex(".*\\.(png|jpe?g|gif|webp|bmp|svg)$", RegexOption.IGNORE_CASE)

    fun isSiteHost(host: String?): Boolean {
        val h = host?.lowercase()?.trimEnd('.') ?: return false
        return h == "gushi.in" || h.endsWith(".gushi.in")
    }

    private fun query(q: String?): Map<String, String> = q.orEmpty().split('&').filter { it.isNotEmpty() }.associate {
        val k = it.substringBefore('='); val v = it.substringAfter('=', "")
        k to runCatching { URLDecoder.decode(v, "UTF-8") }.getOrDefault(v)
    }

    /** post-123 / post123 → post-123，不是楼层锚点返回 null */
    fun postAnchor(frag: String?): String? = frag?.let { Regex("^post-?(\\d+)$").find(it.trim())?.groupValues?.get(1) }?.let { "post-$it" }

    fun route(raw: String, myId: Long? = null): Route {
        val url = raw.trim()
        // 2.1.19：只有锚点的楼层链接（#post-123）：在当前帖子里跳，由 Nav.open 处理
        postAnchor(url.removePrefix("#").takeIf { url.startsWith("#") })?.let { return Route.Anchor(it) }
        if (url.isEmpty() || url.startsWith("#") || url.startsWith("javascript:", true)) return Route.None
        // 2.1.19：聊天室、帖子里认出来的股票（StockLinks）
        StockLinks.parse(url)?.let { (code, name) -> return Route.Stock(code, name) }
        val full = when {
            url.startsWith("//") -> "https:$url"
            url.startsWith("/") -> Api.BASE + url
            else -> url
        }
        val u = runCatching { URI(full.replace(" ", "%20").replace("|", "%7C")) }.getOrNull() ?: return Route.External(url)
        val scheme = u.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return Route.External(url)
        val host = u.host?.lowercase() ?: return Route.External(url)
        if (!isSiteHost(host)) return Route.External(full)
        val path = (u.rawPath ?: "/").ifEmpty { "/" }
        val q = query(u.rawQuery)
        val seg = path.trim('/').split('/').map { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
        val first = seg.getOrNull(0).orEmpty()
        val id = seg.getOrNull(1)?.toLongOrNull()

        if (imgExt.matches(path) || (first == "img" && host.startsWith("www") ) || first == "nb_avatar_avatar") return Route.Image(full)
        if (fileExt.matches(path) || first in setOf("attachment", "attachments", "download", "downloads", "file_download")) return Route.Download(full)

        // 量化平台 i.gushi.in：首页→量化选股页签，K 线页→原生个股页，其余内置网页
        if (host == "i.gushi.in") {
            val code = q["code"] ?: q["symbol"] ?: q["stock"]
            if (!code.isNullOrBlank() && code.matches(Regex("[A-Za-z]{0,2}\\d{5,6}(\\.[A-Za-z]{2})?"))) return Route.Stock(code)
            if (first.isEmpty() || first == "index.html") return Route.Tab(TAB_QUANT)
            if (first.contains("login")) return Route.QuantLogin
            return Route.Web(full, "量化选股")
        }
        // 其他子域名（静态资源、接口等）：内置网页
        if (host != "www.gushi.in" && host != "gushi.in" && host != "m.gushi.in") return Route.Web(full, "牛来股市社区")

        return when {
            first.isEmpty() -> Route.Tab(TAB_HOME)
            // 2.1.19：通知、站内链接带的楼层：#post-123、?replyid=123（网站会跳到 ?p=页码#post-123）、?p=页码
            first == "topic" && id != null -> Route.Topic(id, q["floor"]?.toIntOrNull(),
                postId = postAnchor(u.rawFragment) ?: q["replyid"]?.toLongOrNull()?.let { "post-$it" },
                page = q["p"]?.toIntOrNull()?.takeIf { it > 1 })
            first == "topic_edit" && id == null && q["id"] == null -> Route.NewTopic
            first == "user" && id != null -> when {
                q["tab"] == "notifications" && (myId == null || myId == id) -> Route.Notices
                q["tab"] == "mymsg" && (myId == null || myId == id) -> Route.Pm(q["peer"]?.toLongOrNull())
                (q["tab"] ?: "").let { it.startsWith("points_rewards") || it.startsWith("point_gift") } ->
                    Route.SitePage(path + (u.rawQuery?.let { "?$it" } ?: ""), Personal.titleFor(q["tab"] ?: "") ?: "我的积分")
                else -> Route.User(id, q["tab"])
            }
            first == "forum" && id != null -> Route.Forum(id)
            first == "online_chat" -> Route.Tab(TAB_CHAT)
            first == "flash" || first == "news_flash" || first == "market" -> Route.Tab(TAB_MARKET)
            first == "login" -> Route.Login
            first == "search" && q.isEmpty() -> Route.Search
            webOnly.any { first == it || first.startsWith("${it}_") || first.endsWith("_$it") } -> Route.Web(full, titles[first] ?: "牛来股市社区")
            else -> {
                val p = path + (u.rawQuery?.let { "?$it" } ?: "")
                Route.SitePage(p, titles[first] ?: "牛来股市社区")
            }
        }
    }
}
