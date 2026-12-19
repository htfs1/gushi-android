package com.gushiin.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.gushiin.app.data.Api
import com.gushiin.app.data.Chat
import com.gushiin.app.data.ChatEvent
import com.gushiin.app.data.ChatReadMark
import com.gushiin.app.data.CurrentUser
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Collections

/**
 * 2.1.18：打开聊天室停在第一条未读，上面画「以下为新消息」。
 * 聊天室服务器是本地假的：接口和字段照 2026-11-16 登录后抓的网站脚本（history 的 latest/before/after/around、
 * search?mode=unread 的 unread_cursor 只给 6 位小数）。不连网、不开实时连接，不发任何消息。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w360dp-h800dp-xxhdpi")
class V2118ChatUnreadTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val me = 167L

    // ------------------------------------------------------------ 假服务器
    private val names = listOf("niulai", "稳健慢牛", "龙头猎手", "低吸小王", "右侧交易")
    private val lines = listOf(
        "今天大盘缩量，先看看尾盘", "机器人板块又起来了", "日出东方主力资金连续流入三天",
        "半导体高位震荡，别追", "量化里那个共振策略今天选出来 6 只", "午后大概率还是磨", "有人看光伏吗？",
        "周五又是期权交割日", "换手率上来了，资金开始关注", "止损线设好了就不慌",
    )
    data class M(val id: String, val uid: Long, val name: String, var text: String, val ts: Long, val frac: Int) {
        // history 给 17 位小数，search 只给 6 位（四舍五入后比 history 的大）
        val histCursor get() = "$ts.${"%06d".format(frac - 1)}97904968262:$id"
        val searchCursor get() = "$ts.${"%06d".format(frac)}:$id"
        fun json() = JSONObject().put("id", id).put("uid", uid).put("username", name).put("text", text)
            .put("ts", "$ts.${"%06d".format(frac - 1)}97904968262".toDouble()).put("cursor", histCursor).put("avatar_url", "")
    }
    private val msgs = Collections.synchronizedList(mutableListOf<M>())
    private var firstUnread: Int? = null
    private var searchFails = false
    private val posts = Collections.synchronizedList(mutableListOf<String>())
    private val historyCalls = Collections.synchronizedList(mutableListOf<String>())

    private fun mk(i: Int, uid: Long? = null): M {
        val u = uid ?: if (i % 7 == 3) me else (1000L + i % names.size)
        val name = if (u == me) "HTFS" else names[(u % names.size).toInt()]
        return M("%016x".format(0x5000000L + i), u, name, "#$i ${lines[i % lines.size]}", 1794790000L + i * 37L, 100001 + (i * 7919) % 800000)
    }
    private fun seed(n: Int) { msgs.clear(); repeat(n) { msgs.add(mk(it)) } }

    private fun page(list: List<M>, before: Boolean, after: Boolean) =
        JSONObject().put("ok", true).put("messages", JSONArray(list.map { it.json() })).put("has_before", before).put("has_after", after).toString()

    private fun history(u: okhttp3.HttpUrl): String {
        val limit = u.queryParameter("limit")?.toInt() ?: 40
        val dir = u.queryParameter("direction") ?: "latest"
        historyCalls.add(dir)
        val all = synchronized(msgs) { msgs.toList() }
        val id = u.queryParameter("cursor")?.substringAfterLast(':')
        val at = all.indexOfFirst { it.id == id }
        return when (dir) {
            "before" -> { val to = at.coerceAtLeast(0); val from = (to - limit).coerceAtLeast(0); page(all.subList(from, to), from > 0, true) }
            "after" -> { val from = at + 1; val to = (from + limit).coerceAtMost(all.size); page(all.subList(from, to), true, to < all.size) }
            "around" -> { val from = (at - limit / 2).coerceAtLeast(0); val to = (from + limit).coerceAtMost(all.size); page(all.subList(from, to), from > 0, to < all.size) }
            else -> { val from = (all.size - limit).coerceAtLeast(0); page(all.subList(from, all.size), from > 0, false) }
        }
    }

    private fun search(): String {
        val all = synchronized(msgs) { msgs.toList() }
        val i = firstUnread ?: return JSONObject().put("ok", true).put("messages", JSONArray()).put("all_unread", 0).put("mentions_unread", 0).toString()
        val unread = all.drop(i).filter { it.uid != me }
        return JSONObject().put("ok", true).put("messages", JSONArray(unread.reversed().take(30).map { it.json() }))
            .put("all_unread", unread.size).put("mentions_unread", 0).put("unread_cursor", all[i].searchCursor).toString()
    }

    private val pageHtml = """<html><body><div data-online-chat-page data-history="/online_chat_history" data-send="/online_chat_send"
        data-ticket="/online_chat_ticket" data-csrf="CSRFTEST" data-uid="167" data-username="HTFS"
        data-tools="{&quot;search&quot;:&quot;\/online_chat_search&quot;,&quot;seen&quot;:&quot;\/online_chat_seen&quot;}"></div></body></html>"""

    @Before fun setUp() {
        Api.appCtx = ctx
        Nav.stack.clear()
        ChatState.reset()
        ChatReadMark.clearForTest()
        Session.user.value = CurrentUser(me, "HTFS", 0)
        ChatState.connector = { _, _, _ -> {} }
        Api.testResponder = { req ->
            val u = req.url
            val path = u.encodedPath
            if (req.method != "GET") {
                posts.add(path)
                // 只允许标已读（假服务器，不联网）；发消息、上传一律当作错误
                if (path != "/online_chat_seen") throw AssertionError("测试不该提交：$u")
            }
            val (code, body, type) = when {
                path == "/online_chat" -> Triple(200, pageHtml, "text/html; charset=utf-8")
                path == "/online_chat_history" -> Triple(200, history(u), "application/json")
                path == "/online_chat_search" -> if (searchFails) Triple(500, "oops", "text/plain")
                    else if (u.queryParameter("mode") == "unread") Triple(200, search(), "application/json")
                    else Triple(200, """{"ok":true,"all_unread":0,"mentions_unread":0}""", "application/json")
                path == "/online_chat_seen" -> Triple(200, """{"ok":true}""", "application/json")
                else -> Triple(404, "", "text/plain")
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("x")
                .body(body.toResponseBody(type.toMediaType())).build()
        }
    }

    @After fun tearDown() {
        ChatState.reset()
        ChatState.connector = { e, s, cb -> Chat.connect(e, s, cb) }
        AppScope.scope.coroutineContext[kotlinx.coroutines.Job]?.children?.forEach { it.cancel() }
        Api.testResponder = null; Session.user.value = null; Nav.stack.clear(); ChatReadMark.clearForTest()
    }

    // ------------------------------------------------------------ 工具
    private fun open() {
        rule.setContent { GushiTheme { Box(Modifier.fillMaxSize()) { ChatTab() } } }
        try { rule.waitUntil(15_000) { pump(); !ChatState.loading.value && ChatState.live.value && ChatState.pendingOpen.value == null && ChatState.messages.isNotEmpty() } }
        catch (e: Throwable) { throw AssertionError("聊天室没打开：error=${ChatState.error.value} loading=${ChatState.loading.value} live=${ChatState.live.value} pending=${ChatState.pendingOpen.value} n=${ChatState.messages.size} calls=$historyCalls posts=$posts\n" + Thread.getAllStackTraces().entries.filter { en -> en.value.any { it.className.contains("gushiin") } }.joinToString("\n\n") { en -> en.key.name + "\n" + en.value.take(40).joinToString("\n") }, e) }
        settle()
    }
    /** Robolectric 的主线程消息队列默认不自己跑：IO 线程回来的协程要靠它推一下 */
    private fun pump() { Thread.sleep(5); org.robolectric.shadows.ShadowLooper.idleMainLooper() }
    private fun settle() { repeat(4) { pump(); rule.mainClock.advanceTimeBy(300); rule.waitForIdle() } }
    private fun shown(text: String) = rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun listBounds(): Rect = rule.onNodeWithTag("chatList").getBoundsInRoot().let { Rect(it.left.value, it.top.value, it.right.value, it.bottom.value) }
    private fun topOf(text: String): Float = rule.onNodeWithText(text, substring = true).getBoundsInRoot().top.value
    private fun bottomOf(text: String): Float = rule.onNodeWithText(text, substring = true).getBoundsInRoot().bottom.value

    /** 分隔线贴在列表顶上（内边距 8dp，留 12dp 余量），第一条未读紧跟在它下面 */
    private fun assertDividerAtTop(firstUnreadText: String) {
        assertTrue("应该有「以下为新消息」", shown("以下为新消息"))
        val top = listBounds().top
        val d = topOf("以下为新消息")
        assertTrue("分隔线在 $d dp，列表顶在 $top dp", d >= top - 1 && d <= top + 30)
        val m = topOf(firstUnreadText)
        assertTrue("第一条未读应在分隔线下面：分隔线 $d，消息 $m", m > d && m < d + 90)
    }

    // ------------------------------------------------------------ 情况
    @Test fun hasUnread_scrollsToFirstUnreadWithDivider() {
        seed(120); firstUnread = 100
        open()
        val first = msgs[100]
        assertEquals("分隔线要在真正的第一条未读（search 的 6 位小数 cursor）", first.id, ChatState.unreadFrom.value)
        assertDividerAtTop(first.text)
        assertFalse("最新一条不该在屏幕里", shown(msgs[119].text))
        assertFalse("没读到底不该标已读", posts.contains("/online_chat_seen"))
        assertTrue("应该用 around 拉第一条未读附近一页", historyCalls.contains("around"))
        // 打开之后这条下面的消息变高（相当于图片加载出来），分隔线不能跳走
        val i = ChatState.messages.indexOfFirst { it.id == msgs[101].id }
        rule.runOnUiThread { ChatState.messages[i] = ChatState.messages[i].copy(text = (1..12).joinToString("\n") { "长图占位第 $it 行" }) }
        settle()
        assertDividerAtTop(first.text)
    }

    @Test fun noUnread_staysAtNewest() {
        seed(120); firstUnread = null
        open()
        assertNull(ChatState.unreadFrom.value)
        assertFalse(shown("以下为新消息"))
        assertTrue("应该停在最新一条", shown(msgs[119].text))
        assertTrue("最新一条贴在底部", bottomOf(msgs[119].text) > listBounds().bottom - 60)
        assertFalse(shown("条新消息"))
    }

    @Test fun firstUnreadNotInFirstPage_serverCursor_loadsOlderPages() {
        // 第一次打开：没未读，列表里只有最新 40 条
        seed(200); firstUnread = null
        open()
        assertEquals(40, ChatState.messages.size)
        // 离开聊天室时又来了很多消息：第一条未读在已加载那页之前很远
        rule.runOnUiThread { ChatState.stop() }
        val target = 90
        firstUnread = target; historyCalls.clear()
        rule.runOnUiThread { ChatState.start() }
        rule.waitUntil(15_000) { pump(); !ChatState.loading.value && ChatState.live.value && ChatState.pendingOpen.value == null }
        settle()
        assertTrue("应该往前多加载几页", historyCalls.count { it == "before" } >= 2)
        assertEquals(msgs[target].id, ChatState.unreadFrom.value)
        assertTrue(ChatState.messages.any { it.id == msgs[target].id })
        assertDividerAtTop(msgs[target].text)
    }

    @Test fun firstUnreadNotInFirstPage_localReadMark() {
        // 网站的未读接口拿不到：用本地记的上次读到的最后一条，它在最新 40 条之前 4 页
        seed(200); searchFails = true
        val read = 30
        ChatReadMark.put(me, msgs[read].histCursor)
        open()
        val expect = msgs.drop(read + 1).first { it.uid != me }
        assertTrue("应该往前多加载几页", historyCalls.count { it == "before" } >= 3)
        assertEquals(expect.id, ChatState.unreadFrom.value)
        assertDividerAtTop(expect.text)
    }

    @Test fun newMessageWhileScrolledUp_showsCounterNotJump() {
        seed(120); firstUnread = 95
        open()
        assertDividerAtTop(msgs[95].text)
        // 人在往上翻，来了 3 条别人的新消息
        val fresh = (120 until 123).map { mk(it, uid = 1001L) }
        rule.runOnUiThread { fresh.forEach { m -> ChatState.onEvent(ChatEvent.Message(Chat.message(m.json()))) } }
        settle()
        assertTrue("应该显示「3 条新消息」", shown("3 条新消息"))
        assertDividerAtTop(msgs[95].text)
        assertFalse("不该被拉回底部", shown(fresh.last().text))
        // 点一下回到底部
        rule.onNodeWithText("3 条新消息").performClick()
        settle()
        val vis = rule.onAllNodesWithText("#", substring = true).fetchSemanticsNodes().mapNotNull { n -> n.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }?.firstOrNull()?.text?.take(5) }
        assertFalse("点了之后不该还有计数：$vis", shown("条新消息"))
        assertTrue("点了应回到最新：$vis", shown(fresh.last().text))
    }

    @Test fun newMessageAtBottom_followsToNewest() {
        seed(120); firstUnread = null
        open()
        val m = mk(120, uid = 1002L)
        rule.runOnUiThread { ChatState.onEvent(ChatEvent.Message(Chat.message(m.json()))) }
        settle()
        assertTrue("人在底部应自动跟到最新", shown(m.text))
        assertTrue(bottomOf(m.text) > listBounds().bottom - 60)
        assertFalse(shown("条新消息"))
    }

    /** 360 宽度下打开聊天室的截图：停在第一条未读，看得到分隔线 */
    @Test fun screenshot() {
        seed(120); firstUnread = 104
        open()
        assertDividerAtTop(msgs[104].text)
        val dir = File(System.getProperty("user.dir")!!).let { if (it.name == "app") it.parentFile!! else it }.resolve("test-results/2.1.18/chat")
        dir.mkdirs()
        lateinit var bmp: Bitmap
        rule.runOnUiThread {
            val v = rule.activity.window.decorView
            bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(android.graphics.Canvas(bmp))
        }
        File(dir, "chat_open_unread_360.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
