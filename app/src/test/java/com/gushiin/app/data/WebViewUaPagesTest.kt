package com.gushiin.app.data

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

/**
 * 2.0.3：用安卓 WebView UA（Android 14，带 "; wv)"）从网站取回的真实页面。
 * 网站的 HTML 不管 Accept-Encoding 都是 br 压缩；*.br 是网站原样发来的字节，*.html 是解压后的。
 */
class WebViewUaPagesTest {
    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()
    private fun bytes(name: String) = javaClass.classLoader!!.getResource(name)!!.readBytes()

    // ---------------------------------------------------------------- 根因：br 解码

    /** 服务器和网站一样：不管请求要什么，都发 br */
    private fun brServer(file: String): MockWebServer {
        val s = MockWebServer()
        s.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=UTF-8").setHeader("Content-Encoding", "br").setBody(Buffer().write(bytes(file))))
        s.start()
        return s
    }

    @Test fun plainOkHttpGetsGarbage() {
        // 2.0.2 及以前的客户端：只会解 gzip，br 原样当文字读，列表解析出 0 条
        val s = brServer("wv_home_comment.br")
        val body = OkHttpClient().newCall(Request.Builder().url(s.url("/?sort=comment")).build()).execute().use { it.body!!.string() }
        s.shutdown()
        assertEquals(0, Parser.topicList(body).items.size)
        assertFalse(Parser.isListPage(Parser.doc(body)))
        assertNotNull("乱码应该被认出来", Net.undecodable(null, body))
        // 和用户 2.0.2 诊断日志一致：标题为空、读不到用户（签到因此判成"未登录"）、找不到登录表单
        assertEquals("", Parser.doc(body).title())
        assertNull(Parser.currentUser(Parser.doc(body)))
        assertNull(Api.findLoginForm(Parser.doc(body)))
    }

    @Test fun decodingClientReadsBrHome() {
        val s = brServer("wv_home_comment.br")
        val client = Net.decoding(OkHttpClient.Builder()).build()
        val (enc, body) = client.newCall(Request.Builder().url(s.url("/?sort=comment")).build()).execute().use { it.header("Content-Encoding") to it.body!!.string() }
        val req = s.takeRequest()
        s.shutdown()
        assertTrue(req.getHeader("Accept-Encoding")!!.contains("br"))
        assertNull("解开后不应再带 Content-Encoding", enc)
        assertNull(Net.undecodable(enc, body))
        assertEquals(res("wv_home_comment.html"), body)
        val p = Parser.topicList(body)
        println("br home items=${p.items.size}")
        assertTrue(p.items.size >= 15)
    }

    @Test fun decodingClientReadsBrLogin() {
        val s = brServer("wv_login.br")
        val body = Net.decoding(OkHttpClient.Builder()).build().newCall(Request.Builder().url(s.url("/login")).build()).execute().use { it.body!!.string() }
        s.shutdown()
        assertNotNull("br 解开后应能找到登录表单", Api.findLoginForm(Parser.doc(body, "https://www.gushi.in/login")))
    }

    @Test fun decodingClientStillReadsGzipJson() {
        val s = MockWebServer()
        val gz = Buffer().also { b -> okio.GzipSink(b).use { g -> g.write(Buffer().writeUtf8(res("flash.json")).let { src -> src }, Buffer().writeUtf8(res("flash.json")).size) } }
        s.enqueue(MockResponse().setHeader("Content-Type", "application/json").setHeader("Content-Encoding", "gzip").setBody(gz))
        s.start()
        val body = Net.decoding(OkHttpClient.Builder()).build().newCall(Request.Builder().url(s.url("/market_flash_feed")).build()).execute().use { it.body!!.string() }
        s.shutdown()
        assertEquals(res("flash.json"), body)
    }

    @Test fun undecodableDetection() {
        assertNull(Net.undecodable(null, res("wv_home_comment.html")))
        assertNull(Net.undecodable("identity", "<html>你好</html>"))
        assertNotNull(Net.undecodable("zstd", ""))
        assertNotNull(Net.undecodable(null, String(bytes("wv_home_comment.br"), Charsets.UTF_8)))
    }

    // ---------------------------------------------------------------- WebView UA 取回的页面

    @Test fun homeThreeLists() {
        for ((file, min) in listOf("wv_home_comment.html" to 15, "wv_home_post.html" to 15, "wv_hot.html" to 1)) {
            val d = Parser.doc(res(file))
            val p = Parser.topicList(res(file))
            println("$file items=${p.items.size} next=${p.hasNext} first=${p.items.firstOrNull()?.title}")
            assertTrue("$file 帖子太少：${p.items.size}", p.items.size >= min)
            assertTrue(p.items.all { it.id > 0 && it.title.isNotBlank() })
            assertTrue(Parser.isListPage(d))
            assertNull(Parser.currentUser(d))
            assertTrue(Parser.isGuest(d))
        }
        assertTrue(Parser.topicList(res("wv_home_comment.html")).hasNext)
    }

    @Test fun forumsFromHome() {
        val f = Parser.forums(res("wv_home_comment.html"))
        println("forums=$f")
        assertTrue(f.size >= 3)
        assertTrue(f.any { it.id == 5L && it.name == "经验分享" })
    }

    @Test fun forumPages() {
        val p1 = Parser.topicList(res("wv_forum5.html"), "https://www.gushi.in/forum/5")
        val p2 = Parser.topicList(res("wv_forum5p2.html"), "https://www.gushi.in/forum/5?p=2")
        println("forum5 p1=${p1.items.size} next=${p1.hasNext} p2=${p2.items.size} page=${p2.page}")
        assertTrue(p1.items.isNotEmpty()); assertTrue(p2.items.isNotEmpty())
        assertTrue(p1.hasNext)
        assertEquals(2, p2.page)
        assertTrue(p1.items.map { it.id }.intersect(p2.items.map { it.id }.toSet()).isEmpty())
        assertTrue(Parser.isListPage(Parser.doc(res("wv_forum5.html"))))
    }

    @Test fun topicDetail() {
        val t = Parser.topic(res("wv_topic1436.html"), 1436)
        println("topic title=${t.title} forum=${t.forum} posts=${t.posts.size}")
        assertTrue(t.title.isNotBlank())
        assertTrue(t.posts.isNotEmpty())
        assertNotNull(t.forumId)
    }

    @Test fun loginAndSearchPages() {
        assertNotNull(Api.findLoginForm(Parser.doc(res("wv_login.html"), "https://www.gushi.in/login")))
        // 未登录时搜索页是「提示」错误页（要求登录），不是列表
        val s = Parser.doc(res("wv_search.html"))
        assertTrue(s.select(".form-error-panel").any { el -> el.parents().none { it.tagName() == "template" } })
    }

    @Test fun notListPages() {
        // 登录页、验证页、空白页都不算列表页：列表为空时要报错，而不是显示空白
        assertFalse(Parser.isListPage(Parser.doc(res("wv_login.html"))))
        assertFalse(Parser.isListPage(Parser.doc("<html><head><title>Just a moment...</title></head><body><script></script></body></html>")))
        assertFalse(Parser.isListPage(Parser.doc("")))
        // 正常页面、只是没有帖子：算列表页（显示“这里还没有内容”）
        assertTrue(Parser.isListPage(Parser.doc("<html><body><main class=\"wrap\"><p>暂无主题</p></main></body></html>")))
    }
}
