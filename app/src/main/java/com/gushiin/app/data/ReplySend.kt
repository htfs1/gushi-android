package com.gushiin.app.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONObject

/** 回复哪一楼：网站楼层「回复」按钮（.quote-reply）上的 data-username 和 data-floor，主楼没有楼层号 */
data class ReplyTarget(val username: String, val floor: Int?, val domId: String = "") {
    /** 提示条上的字：回复 @guduxuelang #2 */
    val label: String get() = "回复 @$username" + (floor?.let { " #$it" } ?: "")
}

/** 一次回帖的结果：网站返回的 JSON 里 html 是新楼层的 <li class="post-entry">，redirect 有时会给 */
data class ReplyResult(val html: String?, val redirect: String?, val tip: String?, val postId: String?, val verified: Boolean = false)

/**
 * 回帖，照网站 index.js 里 .ajax-reply-form 的提交：
 *   fetch(form.action, {method:"POST", body:new FormData(form), headers:{"X-Requested-With":"XMLHttpRequest"}})
 *   → {ok, message, redirect, html, stats_html, tip}
 * FormData 编成 multipart，字段就是表单里的 _csrf、topic_id、body，按页面上的顺序。
 *
 * 楼层回复不是单独的接口，也没有隐藏字段：网站的「回复」按钮只是往正文里写
 *   "@" + data-username + (data-floor 是正整数 ? " #" + data-floor : "") + " "
 * （quick_reply 插件先清空正文再写），服务器按正文开头的 "@用户 #楼层" 把回复挂到那一楼下面。
 */
object ReplySend {
    const val MIN_LEN = 2
    const val MAX_LEN = 5000

    /** 网站脚本拼的提及："@" + username + " #" + floor + " "，主楼没有 " #楼层" */
    fun mention(t: ReplyTarget): String = "@" + t.username.trim() + (t.floor?.takeIf { it > 0 }?.let { " #$it" } ?: "") + " "

    /**
     * 最终正文。网站：正文里已经有这段提及就不再加；否则（quick_reply 清空后）写在最前面。
     * App 的提示条把提及藏起来，用户输入框里只有自己的话，所以提交时拼在前面。
     */
    fun body(text: String, target: ReplyTarget?): String {
        val t = text.trim()
        if (target == null || target.username.isBlank()) return t
        val m = mention(target)
        if (t.startsWith(m.trim())) return t
        return m + t
    }

    /** 照 textarea 的 minlength/maxlength（网站表单是 2 和 5000）先在本地检查，返回 null 表示没问题 */
    fun validate(body: String, form: FormSpec?): String? {
        val ta = form?.fields?.firstOrNull { it.kind == "textarea" }
        val min = ta?.min?.toIntOrNull() ?: MIN_LEN
        val max = ta?.max?.toIntOrNull() ?: MAX_LEN
        val n = body.codePointCount(0, body.length)
        if (body.isBlank()) return "回复内容不能为空"
        if (n < min) return "回复至少要 $min 个字"
        if (n > max) return "回复最多 $max 个字，现在 $n 个"
        return null
    }

    /** 表单字段，顺序和 new FormData(form) 一样：页面上的顺序，正文替换成要发的内容；文件框没有 name 不带 */
    fun fields(form: FormSpec, body: String): List<Pair<String, String>> {
        val ta = form.fields.firstOrNull { it.kind == "textarea" } ?: throw ApiException("回复框格式变了，没找到正文输入框")
        return form.fields.filter { f -> f.name.isNotEmpty() && f.kind !in setOf("file", "submit", "button", "image", "reset") &&
            (f.checked || f.kind == "textarea") }
            .map { f -> if (f === ta) f.name to body else f.name to f.value }
    }

    /** 新楼层的 DOM id：返回 html 里第一个 id="post-数字" */
    fun postIdOf(html: String?): String? =
        html?.let { Regex("""\bid=["'](post-\d+)["']""").find(it)?.groupValues?.get(1) }

    /** 判断一次返回：成功给出 [ReplyResult]，失败抛 [ChatSend.SendError]（登录过期、网站拒绝附原话、防护、返回的不是数据） */
    fun parse(r: ChatSend.Reply): ReplyResult {
        val j = ChatSend.classify(r, "回帖")
        // 网站：if (!data.ok) throw new Error(data.message || "提交失败")
        // 按 JS 的真假读：网站回帖成功时 ok 可能是 1，不一定是 true
        if (!ChatSend.okOf(j)) {
            val m = j.optString("message").ifBlank { j.optString("error") }
            if (m.isNotBlank()) throw ChatSend.SendError(if (m.contains("登录")) ChatSend.Kind.LOGIN else ChatSend.Kind.REJECTED, "网站拒绝了回帖：$m")
            throw ChatSend.SendError(ChatSend.Kind.REJECTED, "网站没有收下回帖，也没说原因（状态码 ${r.code}，${ChatSend.okRaw(j)}，返回开头：${ChatSend.head(r.body).ifEmpty { "（空）" }}）", unexplained = true)
        }
        val html = j.optString("html").ifBlank { null }
        return ReplyResult(html, j.optString("redirect").ifBlank { null }, j.optString("tip").ifBlank { null }, postIdOf(html))
    }

    /** 「引用」：把这一楼的文字写成 Markdown 引用块放进输入框（网站正文是 Markdown），太长截到 200 字 */
    fun quoteBlock(text: String, limit: Int = 200): String {
        val t = text.trim()
        if (t.isEmpty()) return ""
        val cut = if (t.codePointCount(0, t.length) > limit) t.substring(0, t.offsetByCodePoints(0, limit)).trimEnd() + "…" else t
        return cut.lines().joinToString("\n") { if (it.isBlank()) ">" else "> $it" } + "\n\n"
    }

    /**
     * 新楼层插到哪：回复某一楼时，接在那一楼和它已有的楼中楼后面；普通回帖接在最后，
     * 但只有已经加载到最后一页才行（返回 -1 表示要重新加载）。
     */
    fun insertIndex(posts: List<Post>, target: ReplyTarget?, hasNext: Boolean): Int {
        if (target == null || target.domId.isEmpty()) return if (hasNext) -1 else posts.size
        val i = posts.indexOfFirst { it.domId == target.domId }
        if (i < 0) return -1
        val d = posts[i].depth
        var j = i + 1
        while (j < posts.size && posts[j].depth > d) j++
        // 父楼层是这一页最后一层、后面还有下一页时，楼中楼可能在下一页，交给重新加载
        if (j == posts.size && hasNext) return -1
        return j
    }

    /** 本地插入时照网站的楼中楼样子显示：比父楼层多缩进一级，没有"回复 #N"就补上 */
    fun asChildOf(p: Post, parent: Post?, target: ReplyTarget?): Post {
        if (parent == null || target == null) return p
        return p.copy(
            depth = if (p.depth > parent.depth) p.depth else parent.depth + 1,
            replyTo = p.replyTo ?: target.floor?.let { "回复 #$it" },
        )
    }

    /** 正文比较用：去掉空白和 Markdown 的转义差别，只看文字 */
    fun norm(s: String): String = s.replace(Regex("\\s+"), "")

    /**
     * 网站可能已经收下，只是回的不是数据：在最后一页里找我刚发的那条（不在发之前的楼层里、作者是我、正文对得上）。
     * 网站显示时会把开头的 "@用户 #楼层" 变成引用块，所以只比较用户自己写的那段。
     */
    fun findLanded(page: TopicPage, before: Set<String>, me: String?, typed: String): Post? {
        val want = norm(typed).take(40)
        if (want.isEmpty()) return null
        return page.posts.lastOrNull { p ->
            p.domId.isNotEmpty() && p.domId !in before && (me == null || p.author.equals(me, ignoreCase = true)) &&
                norm(Parser.plainText(p.blocks)).contains(want)
        }
    }

    suspend fun send(topic: TopicPage, text: String, target: ReplyTarget?, ctx: Context? = null,
                     me: String? = null, client: OkHttpClient = ChatSend.noRedirect): ReplyResult {
        val referer = "${Api.BASE}/topic/${topic.id}" + ((topic.lastPage ?: 1).takeIf { it > 1 }?.let { "?page=$it" } ?: "")
        // 每次重新取最后一页：拿最新的 _csrf，也记下发之前已有哪些楼层
        val freshPage = try { Api.topic(topic.id, maxOf(1, topic.lastPage ?: 1)) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            Diag.log("回帖：重新取帖子页失败 · ${e.message}"); null }
        val form = freshPage?.replyForm ?: topic.replyForm
            ?: throw ChatSend.SendError(ChatSend.Kind.LOGIN, if (freshPage?.loginRequiredToReply == true) "登录已过期，帖子页上没有回复框了，请重新登录" else "没找到回复框，可能需要重新登录")
        val body = body(text, target)
        validate(body, form)?.let { throw ChatSend.SendError(ChatSend.Kind.REJECTED, it) }
        val fields = fields(form, body)
        val before = (freshPage ?: topic).posts.map { it.domId }.toSet()
        Diag.log("回帖：帖子 ${topic.id}" + (target?.let { "，${it.label}" } ?: "") + "，正文 ${body.length} 字，字段 ${fields.joinToString("、") { it.first }}")
        val first = withContext(Dispatchers.IO) { ChatSend.post(client, form.action, fields, null, "回帖", referer, ajax = true) }
        Diag.log("回帖 " + ChatSend.describe(first))
        val err = try { return parse(first) } catch (e: ChatSend.SendError) { e }
        Diag.log("回帖失败（${err.kind}）：${err.message}")
        if (!err.retryInWeb && !err.unexplained) throw err
        // 网站可能其实收下了：重新读最后一页找一遍，免得发两次
        val landed = runCatching {
            val pg = Api.topic(topic.id, maxOf(1, freshPage?.lastPage ?: topic.lastPage ?: 1))
            val again = if (pg.lastPage != null && pg.lastPage > pg.page) Api.topic(topic.id, pg.lastPage) else pg
            findLanded(again, before, me, text)
        }.getOrNull()
        if (landed != null) { Diag.log("回帖：最后一页里找到了刚发的这条（${landed.domId}），按已发送处理"); return ReplyResult(null, null, null, landed.domId, verified = true) }
        // 网站明确回了 JSON、只是没说原因：不再用网页重发，免得发两遍
        if (ctx == null || !err.retryInWeb) throw err
        Diag.log("回帖：改用内置网页照网站脚本再发一次")
        val second = try { ChatSend.webPost(ctx, form.action, fields, null, "回帖", ajax = true) } catch (e: ChatSend.SendError) {
            Diag.log("回帖 [WebView]：${e.message}")
            throw ChatSend.SendError(err.kind, "${err.message}；改用内置网页再发也失败：${e.message}")
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            Diag.log("回帖 [WebView]：超时")
            throw ChatSend.SendError(err.kind, "${err.message}；改用内置网页再发也超时了")
        }
        Diag.log("回帖 " + ChatSend.describe(second))
        return try { parse(second) } catch (e: ChatSend.SendError) {
            Diag.log("回帖 [WebView] 失败（${e.kind}）：${e.message}")
            throw if (e.kind == ChatSend.Kind.LOGIN || e.kind == ChatSend.Kind.REJECTED) e
            else ChatSend.SendError(err.kind, "${err.message}；改用内置网页再发也失败：${e.message}")
        }
    }
}
