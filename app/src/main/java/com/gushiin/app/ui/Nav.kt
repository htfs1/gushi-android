package com.gushiin.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import com.gushiin.app.data.CurrentUser
import com.gushiin.app.data.Router
import com.gushiin.app.data.Api

sealed class Screen {
    data class Topic(val id: Long, val title: String? = null, val floor: Int? = null, val postId: String? = null, val page: Int? = null) : Screen()
    data class ForumTopics(val id: Long, val name: String) : Screen()
    data class User(val id: Long, val name: String?) : Screen()
    data class UserList(val title: String, val path: String) : Screen()
    object Search : Screen()
    object Notices : Screen()
    /** editUrl：2.1.22 编辑自己的主楼 / 回帖（网页铅笔图标的 /topic_edit/ID、/reply_edit/ID），topicId 用来编辑完回到帖子 */
    data class NewTopic(val forumId: Long?, val editUrl: String? = null, val topicId: Long? = null) : Screen()
    object Login : Screen()
    object WebLogin : Screen()
    data class Image(val url: String) : Screen()
    data class Stock(val code: String, val name: String? = null) : Screen()
    object StockSearch : Screen()
    object QuantLogin : Screen()
    object PmInbox : Screen()
    object PmNew : Screen()
    data class PmChat(val peer: Long, val name: String? = null) : Screen()
    /** 量化平台：某个概念 / 题材下的股票（网页 concept-stocks / chart-theme-stocks） */
    data class QuantConcept(val name: String, val theme: Boolean = false, val date: String? = null) : Screen()
    /** 站内功能页的原生展示 */
    data class SitePage(val path: String, val title: String) : Screen()
    data class Personal(val path: String, val title: String) : Screen()
    /** 靠脚本取数据的页面，按网站接口做的原生页 */
    data class DarkFlow(val date: String? = null) : Screen()
    data class Replay(val date: String? = null) : Screen()
    object ThemeLib : Screen()
    /** 炒作风向条目详情 /mf_detail/{id} */
    data class MarketFocusDetail(val path: String, val title: String = "炒作风向") : Screen()
    /** 内置网页：只用于做不了原生的页面（第三方支付、靠网站脚本的人机验证、LINUX DO 授权等） */
    data class Web(val url: String, val title: String, val mode: Int = 0) : Screen() {
        companion object { const val PLAIN = 0; const val QUANT_LOGIN = 1 }
    }
}

/** 2.1.19：要帖子页跳到某一楼（站内 #post-xxx 链接） */
data class TopicJumpReq(val topicId: Long, val postId: String?, val floor: Int?, val page: Int?, val at: Long = System.nanoTime())

object Nav {
    val stack = mutableStateListOf<Screen>()
    val topicJump = mutableStateOf<TopicJumpReq?>(null)
    val tab = mutableStateOf(0)
    /** 通用站内页如果有专门的原生页，自动换成原生页 */
    fun push(s: Screen) { stack.add(if (s is Screen.SitePage) nativeFor(s.path) ?: s else s) }
    fun pop(): Boolean { if (stack.isEmpty()) return false; stack.removeAt(stack.size - 1); return true }
    fun replaceTop(s: Screen) { if (stack.isNotEmpty()) stack[stack.size - 1] = s else stack.add(s) }

    /** 有专门原生页的站内地址 */
    fun nativeFor(path: String): Screen? {
        if (com.gushiin.app.data.Personal.handles(path)) return Screen.Personal(path, com.gushiin.app.data.Personal.titleFor(path) ?: "我的")
        val p = path.substringBefore('?').trimEnd('/'); val q = path.substringAfter('?', "")
        val date = Regex("(?:^|&)date=([0-9-]{8,10})").find(q)?.groupValues?.get(1)?.replace("-", "")
        if (p.startsWith("/mf_detail/")) return Screen.MarketFocusDetail(path)
        return when (p) {
            "/dark_flow" -> Screen.DarkFlow(date)
            "/market_replay" -> Screen.Replay(date)
            "/theme_library" -> Screen.ThemeLib
            "/ai_wencai_workbench" -> Screen.Web(Api.BASE + path, "Ai 问财")
            else -> null
        }
    }

    /** 站内链接（gushi.in 及所有子域名）一律在 App 里打开，能原生就原生，其余内置网页；只有站外链接交给系统 */
    fun open(ctx: Context, url: String) {
        val r = Router.route(url, Session.user.value?.id)
        com.gushiin.app.data.Diag.log("打开链接 $url → ${r::class.simpleName}")
        when (r) {
            is Router.Route.Topic -> {
                // 2.1.19：正在看的就是这个帖子、链接带楼层：原地跳过去，不再开一层
                val top = stack.lastOrNull()
                if (top is Screen.Topic && top.id == r.id && (r.postId != null || r.floor != null)) topicJump.value = TopicJumpReq(r.id, r.postId, r.floor, r.page)
                else push(Screen.Topic(r.id, floor = r.floor, postId = r.postId, page = r.page))
            }
            is Router.Route.Anchor -> (stack.lastOrNull() as? Screen.Topic)?.let { topicJump.value = TopicJumpReq(it.id, r.postId, null, null) }
            is Router.Route.User -> push(Screen.User(r.id, null))
            is Router.Route.Forum -> push(Screen.ForumTopics(r.id, "版块"))
            is Router.Route.Image -> push(Screen.Image(r.url))
            is Router.Route.Tab -> { stack.clear(); tab.value = r.index }
            is Router.Route.Stock -> push(Screen.Stock(r.code, r.name))
            is Router.Route.SitePage -> push(nativeFor(r.path) ?: Screen.SitePage(r.path, r.title))
            is Router.Route.Web -> push(Screen.Web(r.url, r.title))
            is Router.Route.Download -> push(Screen.Web(r.url, "下载"))
            Router.Route.Login -> push(Screen.Login)
            Router.Route.NewTopic -> push(Screen.NewTopic(null))
            Router.Route.Search -> push(Screen.Search)
            Router.Route.Notices -> push(Screen.Notices)
            is Router.Route.Pm -> push(r.peer?.let { Screen.PmChat(it) } ?: Screen.PmInbox)
            Router.Route.QuantLogin -> push(Screen.QuantLogin)
            is Router.Route.External -> runCatching {
                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            Router.Route.None -> {}
        }
    }
}

object Session {
    val user = mutableStateOf<CurrentUser?>(null)
    val checked = mutableStateOf(false)
}
