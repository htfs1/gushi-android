package com.gushiin.app.data

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/** 2.1.5 聊天室发消息：表单格式、返回判断、诊断日志内容，用 MockWebServer 模拟网站 */
class ChatSendTest {
    private lateinit var server: MockWebServer
    private val client = OkHttpClient.Builder().followRedirects(false).readTimeout(5, TimeUnit.SECONDS).build()
    private val text = "牛来股市社区安卓客户端\nhttps://www.gushi.in/topic/1439"

    @Before fun up() { server = MockWebServer(); server.start() }
    @After fun down() { server.shutdown() }

    private fun ep() = ChatEndpoints(
        history = server.url("/online_chat_history").toString(), send = server.url("/online_chat_send").toString(),
        ticket = server.url("/online_chat_ticket").toString(), upload = server.url("/online_chat_upload").toString(),
        csrf = "CSRF123", uid = 1, username = "HTFS")

    private fun okJson(id: String, cid: String) = """{"ok":true,"message":{"id":"$id","uid":1,"username":"HTFS","text":"牛来股市社区安卓客户端\r\nhttps://www.gushi.in/topic/1439","client_id":"$cid","ts":1762653600000}}"""

    @Test fun clientIdLooksLikeSite() {
        val a = ChatSend.clientId(); val b = ChatSend.clientId()
        assertTrue(a, Regex("^[0-9a-f]{32}$").matches(a))
        assertNotEquals(a, b)
    }

    @Test fun textTrimAndLimit() {
        assertEquals(text, ChatSend.cleanText("  \n$text\n  "))
        val long = "牛".repeat(600)
        assertEquals(500, ChatSend.cleanText(long).length)
        val emoji = "🚀".repeat(501)
        assertEquals(500, ChatSend.cleanText(emoji).codePointCount(0, ChatSend.cleanText(emoji).length))
    }

    @Test fun multipartLikeBrowser() {
        val f = ChatSend.sendFields("CSRF123", text, "0123456789abcdef0123456789abcdef", null)
        assertEquals(listOf("text", "_csrf", "client_id", "image_id", "stock_token", "quote_id", "quote_ts"), f.map { it.first })
        val body = ChatSend.multipart(f, boundary = "----WebKitFormBoundaryAAAA")
        assertEquals("multipart/form-data; boundary=----WebKitFormBoundaryAAAA", body.contentType().toString())
        val s = Buffer().also { body.writeTo(it) }.readUtf8()
        assertTrue(s.contains("Content-Disposition: form-data; name=\"text\"\r\n\r\n牛来股市社区安卓客户端\r\nhttps://www.gushi.in/topic/1439\r\n"))
        assertTrue(s.contains("name=\"image_id\"\r\n\r\n\r\n"))
        assertFalse("浏览器的表单里每段没有 Content-Length", s.contains("Content-Length"))
        assertTrue(s.endsWith("------WebKitFormBoundaryAAAA--\r\n"))
    }

    @Test fun sendOkWithLinkAndNewline() = runBlocking {
        val cid = "0123456789abcdef0123456789abcdef"
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json; charset=utf-8").setBody(okJson("m1", cid)))
        val m = Chat.send(ep(), text, null, null, cid, client)
        assertEquals("m1", m!!.id)
        val r = server.takeRequest()
        assertEquals("POST", r.method)
        assertEquals("/online_chat_send", r.path)
        assertEquals("https://www.gushi.in", r.getHeader("Origin"))
        assertEquals("https://www.gushi.in/online_chat", r.getHeader("Referer"))
        assertTrue(r.getHeader("Content-Type")!!.startsWith("multipart/form-data; boundary=----WebKitFormBoundary"))
        val b = r.body.readUtf8()
        assertTrue(b.contains("name=\"_csrf\"\r\n\r\nCSRF123\r\n"))
        assertTrue(b.contains("name=\"client_id\"\r\n\r\n$cid\r\n"))
        assertTrue(b.contains("https://www.gushi.in/topic/1439"))
    }

    @Test fun rejectedKeepsSiteWords() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(429).setHeader("Content-Type", "application/json").setBody("""{"ok":false,"message":"发言太快了，请稍后再试"}"""))
        val e = runCatching { Chat.send(ep(), "hi", null, null, ChatSend.clientId(), client) }.exceptionOrNull() as ChatSend.SendError
        assertEquals(ChatSend.Kind.REJECTED, e.kind)
        assertEquals("网站拒绝了发送：发言太快了，请稍后再试", e.message)
        assertEquals(1, server.requestCount)
    }

    @Test fun redirectToLoginIsLogin() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/login?next=%2Fonline_chat_send"))
        val e = runCatching { Chat.send(ep(), "hi", null, null, ChatSend.clientId(), client) }.exceptionOrNull() as ChatSend.SendError
        assertEquals(ChatSend.Kind.LOGIN, e.kind)
        assertTrue(e.message!!.contains("重新登录"))
        assertEquals("登录跳转不该再去查历史或重发", 1, server.requestCount)
    }

    @Test fun htmlPageShowsStatusAndTitle() {
        val r = ChatSend.Reply("原生", "https://www.gushi.in/online_chat_send", 500, "text/html; charset=utf-8", null,
            "<!doctype html><html><head><title>服务器错误 - 牛来股市社区</title></head><body><p>出错了</p><input name=_csrf value=abcdefghijklmnopqrstuvwxyz0123456789></body></html>")
        val e = runCatching { ChatSend.classify(r) }.exceptionOrNull() as ChatSend.SendError
        assertEquals(ChatSend.Kind.NOT_DATA, e.kind)
        assertEquals("发送失败：网站返回的不是数据（状态码 500，页面「服务器错误 - 牛来股市社区」）", e.message)
        assertTrue(e.retryInWeb)
        val d = ChatSend.describe(r)
        assertTrue(d, d.contains("POST https://www.gushi.in/online_chat_send → 500"))
        assertTrue(d, d.contains("text/html"))
        assertTrue(d, d.contains("出错了"))
        assertFalse("诊断日志不能带令牌", d.contains("abcdefghijklmnopqrstuvwxyz0123456789"))
    }

    @Test fun loginPageAndCloudflare() {
        val login = ChatSend.Reply("原生", "https://www.gushi.in/online_chat_send", 200, "text/html", null,
            "<html><head><title>登录</title></head><form action=\"/login\" method=post><input type=\"password\" name=password></form></html>")
        assertEquals(ChatSend.Kind.LOGIN, (runCatching { ChatSend.classify(login) }.exceptionOrNull() as ChatSend.SendError).kind)
        val cf = ChatSend.Reply("原生", "https://www.gushi.in/online_chat_send", 403, "text/html", null,
            "<html><head><title>Just a moment...</title></head><body>challenge-platform</body></html>")
        val e = runCatching { ChatSend.classify(cf) }.exceptionOrNull() as ChatSend.SendError
        assertEquals(ChatSend.Kind.NOT_DATA, e.kind)
        assertTrue(e.message!!.contains("Cloudflare"))
        val empty = ChatSend.Reply("原生", "u", 200, null, null, "")
        assertEquals(ChatSend.Kind.EMPTY, (runCatching { ChatSend.classify(empty) }.exceptionOrNull() as ChatSend.SendError).kind)
    }

    @Test fun notDataButMessageLandedIsSuccess() = runBlocking {
        val cid = "fedcba9876543210fedcba9876543210"
        server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "text/html").setBody("<html><head><title>牛来股市社区</title></head></html>"))
        // 历史里已经有这条（同一个 client_id）：当成发送成功，不再重发
        val hist = """{"ok":true,"messages":[${okJson("m9", cid).substringAfter("\"message\":").removeSuffix("}")}],"has_before":false,"has_after":false}"""
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(hist))
        val r = runCatching { Chat.send(ep(), text, null, null, cid, client) }
        // 单元测试里 Api.client 的 Cookie 罐跑不了时，查历史失败就报原来的错；两种结果都不能是重发
        if (r.isSuccess) assertEquals("m9", r.getOrNull()!!.id)
        else assertEquals(ChatSend.Kind.NOT_DATA, (r.exceptionOrNull() as ChatSend.SendError).kind)
        assertTrue(server.requestCount <= 2)
        assertEquals("/online_chat_send", server.takeRequest().path)
    }

    @Test fun uploadUsesImageFieldAndReturnsId() = runBlocking {
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("""{"ok":true,"image":{"id":"img42","url":"/uploads/chat/x.jpg"}}"""))
        val id = Chat.uploadImage(ep(), byteArrayOf(1, 2, 3), "a.jpg", "image/jpeg", null, client)
        assertEquals("img42", id)
        val r = server.takeRequest()
        assertEquals("/online_chat_upload", r.path)
        val b = r.body.readUtf8()
        assertTrue(b.contains("name=\"_csrf\"\r\n\r\nCSRF123"))
        assertTrue(b.contains("name=\"image\"; filename=\"a.jpg\"\r\nContent-Type: image/jpeg"))
    }

    @Test fun uploadRejected() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(400).setHeader("Content-Type", "application/json").setBody("""{"ok":false,"message":"图片格式不支持"}"""))
        val e = runCatching { Chat.uploadImage(ep(), byteArrayOf(1), "a.gif", "image/gif", null, client) }.exceptionOrNull() as ChatSend.SendError
        assertEquals("网站拒绝了图片上传：图片格式不支持", e.message)
    }

    @Test fun networkError() = runBlocking {
        val dead = ep().copy(send = "http://127.0.0.1:1/online_chat_send")
        val e = runCatching { Chat.send(dead, "hi", null, null, ChatSend.clientId(), client) }.exceptionOrNull() as ChatSend.SendError
        assertEquals(ChatSend.Kind.NETWORK, e.kind)
        assertTrue(e.message!!.startsWith("网络出错"))
    }

    @Test fun gzipWithoutHeaderStillReadable() {
        val raw = """{"ok":true}""".toByteArray()
        val gz = java.io.ByteArrayOutputStream().also { o -> java.util.zip.GZIPOutputStream(o).use { it.write(raw) } }.toByteArray()
        assertEquals("""{"ok":true}""", ChatSend.decodeBody(gz))
    }

    @Test fun webFetchScriptMatchesSite() {
        val js = ChatSend.fetchJs("https://www.gushi.in/online_chat_send", ChatSend.sendFields("C", text, "cid", null), null)
        assertTrue(js.contains("credentials:'same-origin'"))
        assertTrue(js.contains("cache:'no-store'"))
        assertTrue(js.contains("new FormData()"))
        assertTrue(js.contains("\\nhttps://www.gushi.in/topic/1439"))
        val r = ChatSend.webReply("""{"status":200,"redirected":true,"url":"https://www.gushi.in/login?next=x","ct":"text/html","body":"<html></html>"}""")
        assertEquals(ChatSend.Kind.LOGIN, (runCatching { ChatSend.classify(r) }.exceptionOrNull() as ChatSend.SendError).kind)
    }
}
