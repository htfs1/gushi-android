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
 * 2.1.8：2.1.7 第一次真回帖时提示「网站拒绝了回帖：没有说明原因」，可这条其实已经发上去了（1439 帖 #14）。
 * 网站脚本写的是 if (!data.ok)，服务器的 ok 可以是 1；App 用 optBoolean("ok") 只认 true，把成功当成了拒绝。
 * reply1439_floor14.html 是 2026-11-09 登录后取的帖子页里那一楼（_csrf 已换成 CSRF_REMOVED）。
 */
class ReplyOkTest {
    private val B = "https://www.gushi.in"
    private fun res(n: String) = javaClass.classLoader!!.getResource("live/$n")!!.readText()
    private val topic by lazy { Parser.topic(res("topic1439_reply.html"), 1439) }
    private val floor14 by lazy { res("reply1439_floor14.html") }

    private lateinit var server: MockWebServer
    private val client = OkHttpClient.Builder().followRedirects(false).readTimeout(5, TimeUnit.SECONDS).build()
    @Before fun up() { server = MockWebServer(); server.start() }
    @After fun down() { server.shutdown() }

    private fun reply(body: String, code: Int = 200) = ChatSend.Reply("okhttp", "$B/reply_edit", code, "application/json", null, body)

    @Test fun jsTruthyLikeBrowser() {
        assertTrue(ChatSend.jsTruthy(true)); assertTrue(ChatSend.jsTruthy(1)); assertTrue(ChatSend.jsTruthy(1L)); assertTrue(ChatSend.jsTruthy(2.5))
        assertTrue(ChatSend.jsTruthy("1")); assertTrue(ChatSend.jsTruthy("true")); assertTrue(ChatSend.jsTruthy(JSONObject()))
        assertFalse(ChatSend.jsTruthy(false)); assertFalse(ChatSend.jsTruthy(0)); assertFalse(ChatSend.jsTruthy(0.0)); assertFalse(ChatSend.jsTruthy(Double.NaN))
        assertFalse(ChatSend.jsTruthy("")); assertFalse(ChatSend.jsTruthy(null)); assertFalse(ChatSend.jsTruthy(JSONObject.NULL))
        assertTrue(ChatSend.okOf(JSONObject("""{"ok":1}""")))
        assertFalse(ChatSend.okOf(JSONObject("""{"message":"x"}""")))
    }

    /** 就是这次的情况：ok 是数字 1，html 是新楼层，App 必须当成功 */
    @Test fun okOneIsSuccess() {
        val body = JSONObject(mapOf("ok" to 1, "html" to floor14, "stats_html" to "<span class=\"post-content-stats\">14 回复</span>")).toString()
        val r = ReplySend.parse(reply(body))
        assertEquals("post-10624", r.postId)
        val p = Parser.replyPost(r.html!!)!!
        assertEquals(14, p.floor); assertEquals("HTFS", p.author)
        assertTrue(p.blocks.toString().contains("用账号密码登录吧😂"))
        // 字符串 "1" 也算成功
        assertEquals("post-10624", ReplySend.parse(reply("""{"ok":"1","html":${JSONObject.quote(floor14)}}""")).postId)
    }

    @Test fun classifyAcceptsOkOne() {
        val j = ChatSend.classify(reply("""{"ok":1,"html":""}"""), "回帖")
        assertEquals(1, j.optInt("ok"))
    }

    /** 网站真没收下又没说原因：提示里写状态码和 ok 的原值，标成 unexplained（会先去最后一页核对，不会用网页重发） */
    @Test fun unexplainedRejectionShowsWhatSiteSent() {
        val e = runCatching { ReplySend.parse(reply("""{"ok":0}""")) }.exceptionOrNull() as ChatSend.SendError
        assertEquals(ChatSend.Kind.REJECTED, e.kind)
        assertTrue(e.unexplained); assertFalse(e.retryInWeb)
        assertTrue(e.message!!, e.message!!.contains("状态码 200") && e.message!!.contains("ok=0（数字）"))
        assertFalse(e.message!!.contains("没有说明原因"))
        val missing = runCatching { ReplySend.parse(reply("""{"html":""}""")) }.exceptionOrNull() as ChatSend.SendError
        assertTrue(missing.unexplained); assertTrue(missing.message!!.contains("没有 ok 字段"))
    }

    @Test fun siteWordsStillShown() {
        val e = runCatching { ReplySend.parse(reply("""{"ok":0,"message":"回复内容至少 2 个字"}""")) }.exceptionOrNull() as ChatSend.SendError
        assertFalse(e.unexplained); assertTrue(e.message!!.endsWith("回复内容至少 2 个字"))
        val err = runCatching { ReplySend.parse(reply("""{"ok":false,"error":"操作太频繁"}""")) }.exceptionOrNull() as ChatSend.SendError
        assertTrue(err.message!!.contains("操作太频繁"))
        val login = runCatching { ChatSend.classify(reply("""{"ok":0}""", 403), "回帖") }.exceptionOrNull() as ChatSend.SendError
        assertEquals(ChatSend.Kind.LOGIN, login.kind)
    }

    /** 网站收下了却没认出来时，去最后一页核对能找到这一楼，按已发送处理，不会发第二遍 */
    @Test fun landedCheckFindsRealFloor14() {
        val p = Parser.replyPost(floor14)!!
        val before = topic.posts.map { it.domId }.toSet() - p.domId
        val page = topic.copy(posts = topic.posts.filter { it.domId != p.domId } + p)
        assertEquals("post-10624", ReplySend.findLanded(page, before, "HTFS", "用账号密码登录吧😂")?.domId)
        assertNull(ReplySend.findLanded(page, before, "HTFS", "另一句话"))
    }

    /** 带 emoji 的正文按 UTF-8 原样进表单，前缀和网站回复按钮一样 */
    @Test fun emojiAndMentionGoOutIntact() {
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(JSONObject(mapOf("ok" to 1, "html" to floor14)).toString()))
        val fields = ReplySend.fields(topic.replyForm!!, ReplySend.body("用账号密码登录吧😂", ReplyTarget("arainymorning", 13)))
        val r = ChatSend.post(client, server.url("/reply_edit").toString(), fields, null, "回帖", "$B/topic/1439", ajax = true)
        assertEquals("post-10624", ReplySend.parse(r).postId)
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains("@arainymorning #13 用账号密码登录吧😂"))
    }

    /** 聊天室和其他接口也按 JS 的真假读 ok */
    @Test fun otherEndpointsAcceptOkOne() = runBlocking {
        assertEquals(1, Chat.parseOk("""{"ok":1,"messages":[]}""").optInt("ok"))
        assertTrue(runCatching { Chat.parseOk("""{"ok":0,"message":"维护中"}""") }.exceptionOrNull()!!.message == "维护中")
    }
}
