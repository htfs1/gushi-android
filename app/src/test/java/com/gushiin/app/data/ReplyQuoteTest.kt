package com.gushiin.app.data

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * 2.1.6：楼层回复和聊天室引用。
 * topic1439_reply.html 是 2026-11-09 用账号 HTFS 登录后取的帖子页（_csrf 已换成 CSRFTEST）；
 * chat_history_quote.json 是同一天聊天室历史接口的真实返回，只留了带引用的几条和被引用的原消息。
 * 发送部分用 MockWebServer，不碰真网站。
 */
class ReplyQuoteTest {
    private val B = "https://www.gushi.in"
    private fun res(n: String) = javaClass.classLoader!!.getResource("live/$n")!!.readText()
    private val topic by lazy { Parser.topic(res("topic1439_reply.html"), 1439) }

    private lateinit var server: MockWebServer
    private val client = OkHttpClient.Builder().followRedirects(false).readTimeout(5, TimeUnit.SECONDS).build()
    @Before fun up() { server = MockWebServer(); server.start() }
    @After fun down() { server.shutdown() }

    // ---------------------------------------------------------------- 楼层回复

    @Test fun everyFloorHasSiteReplyButton() {
        val byId = topic.posts.associateBy { it.domId }
        assertEquals("HTFS", byId["post-1439"]?.replyUser)
        assertNull(byId["post-1439"]?.replyFloor)
        assertEquals("useradmin" to 1, byId.getValue("post-10604").let { it.replyUser to it.replyFloor })
        assertEquals("guduxuelang" to 2, byId.getValue("post-10605").let { it.replyUser to it.replyFloor })
        assertEquals("清水漂流" to 3, byId.getValue("post-10607").let { it.replyUser to it.replyFloor })
        assertEquals("HTFS" to 4, byId.getValue("post-10608").let { it.replyUser to it.replyFloor })
        // #4 是回复 #2 的楼中楼：它自己的回复按钮不能拿成父楼层的
        assertEquals("回复 #2", byId.getValue("post-10608").replyTo)
    }

    @Test fun replyFormMatchesSite() {
        val f = topic.replyForm!!
        assertEquals("$B/reply_edit", f.action)
        val ta = f.fields.single { it.kind == "textarea" }
        assertEquals("body", ta.name)
        assertEquals("2", ta.min); assertEquals("5000", ta.max)
        // new FormData(form)：隐藏字段 _csrf、topic_id，再是 body；没有 name 的文件框不带
        val fields = ReplySend.fields(f, "@guduxuelang #2 谢谢")
        assertEquals(listOf("_csrf" to "CSRFTEST", "topic_id" to "1439", "body" to "@guduxuelang #2 谢谢"), fields)
    }

    @Test fun mentionFormatLikeSiteScript() {
        // quick_reply："@" + username + (floor>0 ? " #" + floor : "") + " "
        assertEquals("@guduxuelang #2 ", ReplySend.mention(ReplyTarget("guduxuelang", 2)))
        assertEquals("@HTFS ", ReplySend.mention(ReplyTarget("HTFS", null)))
        assertEquals("@HTFS ", ReplySend.mention(ReplyTarget("HTFS", 0)))
        assertEquals("@guduxuelang #2 支持", ReplySend.body("  支持 ", ReplyTarget("guduxuelang", 2)))
        // 用户自己已经写了提及就不重复
        assertEquals("@guduxuelang #2 支持", ReplySend.body("@guduxuelang #2 支持", ReplyTarget("guduxuelang", 2)))
        assertEquals("普通回帖", ReplySend.body("普通回帖", null))
        assertEquals("回复 @guduxuelang #2", ReplyTarget("guduxuelang", 2).label)
        assertEquals("回复 @HTFS", ReplyTarget("HTFS", null).label)
    }

    @Test fun localLengthCheck() {
        val f = topic.replyForm
        assertNotNull(ReplySend.validate("", f))
        assertNotNull(ReplySend.validate("好", f))
        assertNull(ReplySend.validate("好的", f))
        assertNotNull(ReplySend.validate("字".repeat(5001), f))
        // 楼层回复时提及也算字数，一个字也能发（和网站一样，输入框里本来就带着 @用户 #楼层）
        assertNull(ReplySend.validate(ReplySend.body("好", ReplyTarget("guduxuelang", 2)), f))
    }

    @Test fun insertUnderParentFloor() {
        val posts = topic.posts
        val i2 = posts.indexOfFirst { it.domId == "post-10605" }
        val t2 = ReplyTarget("guduxuelang", 2, "post-10605")
        val at = ReplySend.insertIndex(posts, t2, hasNext = false)
        // 插在 #2 和它已有的楼中楼（#4）后面
        val sub = posts.drop(i2 + 1).takeWhile { it.depth > posts[i2].depth }
        assertEquals(i2 + 1 + sub.size, at)
        assertEquals(posts.size, ReplySend.insertIndex(posts, null, hasNext = false))
        assertEquals(-1, ReplySend.insertIndex(posts, null, hasNext = true))
        assertEquals(-1, ReplySend.insertIndex(posts, ReplyTarget("x", 9, "post-999"), hasNext = false))
    }

    private val newFloorHtml = """<li class="post-item post-entry" id="post-10700" data-floor="5"><div class="post-info"><a class="post-author" href="/user/167">HTFS</a>
        <span class="post-floor">#5</span><span class="post-time">刚刚</span></div><div class="post-content"><blockquote><p>@guduxuelang #2</p></blockquote><p>谢谢支持</p></div>
        <a class="icon-action icon-quote quote-reply" href="#reply" data-username="HTFS" data-floor="5" title="回复">回复</a></li>"""

    @Test fun parseSiteJsonAndNewFloor() {
        val r = ReplySend.parse(ChatSend.Reply("okhttp", "$B/reply_edit", 200, "application/json", null, JSONObject(mapOf("ok" to true, "message" to "回复成功",
            "html" to newFloorHtml, "tip" to "回帖 +2 积分")).toString()))
        assertEquals("post-10700", r.postId)
        assertEquals("回帖 +2 积分", r.tip)
        val p = Parser.replyPost(r.html!!)!!
        assertEquals("post-10700", p.domId); assertEquals(5, p.floor); assertEquals("HTFS", p.author)
        val parent = topic.posts.first { it.domId == "post-10605" }
        val shown = ReplySend.asChildOf(p, parent, ReplyTarget("guduxuelang", 2, parent.domId))
        assertEquals(parent.depth + 1, shown.depth)
        assertEquals("回复 #2", shown.replyTo)
        // 核对"是不是已经发出去"时只看用户自己写的那段
        val page = topic.copy(posts = topic.posts + p)
        assertEquals("post-10700", ReplySend.findLanded(page, topic.posts.map { it.domId }.toSet(), "HTFS", "谢谢支持")?.domId)
        assertNull(ReplySend.findLanded(topic, topic.posts.map { it.domId }.toSet(), "HTFS", "谢谢支持"))
    }

    @Test fun siteRejectionKeepsWords() {
        val e = runCatching { ReplySend.parse(ChatSend.Reply("okhttp", "$B/reply_edit", 200, "application/json", null, """{"ok":false,"message":"回复太频繁，请稍后再试"}""")) }.exceptionOrNull()
        assertTrue(e is ChatSend.SendError)
        assertEquals(ChatSend.Kind.REJECTED, (e as ChatSend.SendError).kind)
        assertTrue(e.message!!.contains("回复太频繁，请稍后再试"))
        // 被跳到登录页 = 登录过期；返回整页网页 = 不是数据，可以换内置网页再发
        val login = runCatching { ReplySend.parse(ChatSend.Reply("okhttp", "$B/reply_edit", 302, "", "/login?next=/topic/1439", "")) }.exceptionOrNull() as ChatSend.SendError
        assertEquals(ChatSend.Kind.LOGIN, login.kind)
        val html = runCatching { ReplySend.parse(ChatSend.Reply("okhttp", "$B/topic/1439", 200, "text/html", null, "<html><title>牛来股市社区</title></html>")) }.exceptionOrNull() as ChatSend.SendError
        assertTrue(html.retryInWeb)
    }

    @Test fun replyPostIsBrowserLikeMultipart() {
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("""{"ok":true,"html":""}"""))
        val f = topic.replyForm!!
        val fields = ReplySend.fields(f, ReplySend.body("谢谢\n支持", ReplyTarget("guduxuelang", 2)))
        val r = ChatSend.post(client, server.url("/reply_edit").toString(), fields, null, "回帖", "$B/topic/1439", ajax = true)
        ReplySend.parse(r)
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("XMLHttpRequest", req.getHeader("X-Requested-With"))
        assertEquals("$B/topic/1439", req.getHeader("Referer"))
        assertTrue(req.getHeader("Content-Type")!!.startsWith("multipart/form-data; boundary=----WebKitFormBoundary"))
        val body = req.body.readUtf8()
        val names = Regex("name=\"([^\"]+)\"").findAll(body).map { it.groupValues[1] }.toList()
        assertEquals(listOf("_csrf", "topic_id", "body"), names)
        // 换行按浏览器改成 CRLF，提及在最前面
        assertTrue(body.contains("@guduxuelang #2 谢谢\r\n支持"))
    }

    @Test fun quoteBlockForPostQuote() {
        assertEquals("> 第一行\n> 第二行\n\n", ReplySend.quoteBlock("第一行\n第二行"))
        assertEquals("", ReplySend.quoteBlock("  "))
        assertTrue(ReplySend.quoteBlock("字".repeat(300)).trimEnd().endsWith("…"))
    }

    // ---------------------------------------------------------------- 聊天室引用

    private val history by lazy { JSONObject(res("chat_history_quote.json")).getJSONArray("messages").let { a -> (0 until a.length()).map { Chat.message(a.getJSONObject(it)) } } }

    @Test fun realQuoteParsedWithOriginalId() {
        val q = history.first { it.id == "61e8a3a8ea0c5c06" }.quote!!
        assertEquals("8d742ebdd5971480", q.id)
        assertTrue(history.any { it.id == q.id })
        assertTrue(q.snippet.isNotBlank())
    }

    @Test fun tsKeptLikeJsString() {
        val m = history.first { it.id == "8d742ebdd5971480" }
        assertEquals("1794188853.258664", m.tsRaw)
        assertEquals("1794188853.5", Chat.jsNumber(1794188853.5))
        assertEquals("1794188853", Chat.jsNumber(1794188853.0))
        assertTrue(Chat.quotable(m))
        assertFalse(Chat.quotable(m.copy(id = "0123456789abcdef0123456789abcdef")))
        assertFalse(Chat.quotable(m.copy(recalled = true)))
    }

    @Test fun snippetLikeSite() {
        assertEquals("［图片］", ChatQuote("a", "", image = true).snippet)
        assertEquals("看看 ［贵州茅台 600519］", ChatQuote("a", "看看", stock = ChatStock("贵州茅台", "600519", "", null)).snippet)
        assertEquals("［消息］", ChatQuote("a", "").snippet)
    }

    @Test fun mentionsOnlyKeptWhileStillInText() {
        val picked = listOf(5L to "guduxuelang", 7L to "清水漂流")
        assertEquals(listOf(5L), Chat.keepMentions("@guduxuelang 你好", picked))
        assertEquals(listOf(5L, 7L), Chat.keepMentions("@guduxuelang @清水漂流 ", picked))
        assertEquals(5, Chat.mentionIds("", (1L..8L).toList()).size)
    }

    @Test fun chatSendCarriesQuoteFields() = runBlocking {
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(
            """{"ok":true,"message":{"id":"aaaaaaaaaaaaaaaa","uid":167,"username":"HTFS","text":"同意","client_id":"c1","ts":1794191300.1,
               "quote":{"id":"8d742ebdd5971480","uid":1,"username":"x","text":"原文"}}}"""))
        val ep = ChatEndpoints(history = server.url("/h").toString(), send = server.url("/online_chat_send").toString(),
            ticket = server.url("/t").toString(), upload = server.url("/u").toString(), csrf = "CSRF123", uid = 167, username = "HTFS")
        val orig = history.first { it.id == "8d742ebdd5971480" }
        val m = Chat.send(ep, "@guduxuelang 同意", null, null, clientId = "c1", client = client, quote = orig, mentions = listOf(5L))
        val body = server.takeRequest().body.readUtf8()
        fun field(n: String) = Regex("name=\"" + Regex.escape(n) + "\"\r\n\r\n([^\r]*)\r\n").findAll(body).map { it.groupValues[1] }.toList()
        assertEquals(listOf("8d742ebdd5971480"), field("quote_id"))
        assertEquals(listOf("1794188853.258664"), field("quote_ts"))
        assertEquals(listOf("5"), field("mentions[]"))
        assertEquals("8d742ebdd5971480", m?.quote?.id)
    }
}
