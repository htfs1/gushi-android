package com.gushiin.app.ui

import android.content.Context
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.asAndroidBitmap
import com.gushiin.app.data.Api
import com.gushiin.app.data.CurrentUser
import com.gushiin.app.data.Diag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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
import org.robolectric.shadows.ShadowToast
import java.io.File

/**
 * 2.1.19：回帖成功后不再报「回复失败：A MonotonicFrameClock…」、支付积分查看隐藏内容、
 * 点通知跳到楼层并高亮、聊天室股票链接。网站都用 QuantUiHarness 在本机模拟，不联网、不提交任何东西。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w360dp-h780dp-xxhdpi")
class V2119UiTest {
    @get:Rule val rule = androidx.compose.ui.test.junit4.createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val posted = java.util.concurrent.CopyOnWriteArrayList<String>()

    @Before fun setUp() {
        Api.appCtx = ctx
        QuantUiHarness.resetState()
        Session.user.value = null
        Nav.stack.clear(); Nav.topicJump.value = null
        AppScope.scope.coroutineContext[kotlinx.coroutines.Job]?.children?.forEach { it.cancel() }
        posted.clear()
    }
    @After fun tearDown() {
        AppScope.scope.coroutineContext[kotlinx.coroutines.Job]?.children?.forEach { it.cancel() }
        QuantUiHarness.uninstall(); Session.user.value = null; Nav.stack.clear(); Nav.topicJump.value = null
    }

    private fun res(p: String) = javaClass.classLoader!!.getResource(p)!!.readText()
    private fun has(t: String) = rule.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun waitText(t: String, ms: Long = 20_000) {
        try { rule.waitUntil(ms) { has(t) } } catch (e: Throwable) { dump(); throw AssertionError("等不到「$t」", e) }
    }
    private fun dump() {
        val texts = rule.onAllNodes(androidx.compose.ui.test.isRoot().not().or(androidx.compose.ui.test.isRoot()), useUnmergedTree = true).fetchSemanticsNodes()
            .flatMap { n -> n.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }.map { it.text } +
                n.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription) { emptyList() } }
        System.err.println("屏幕上：" + texts.joinToString(" | ").take(3000))
        System.err.println("POST：$posted")
    }
    private fun tap(t: String) { rule.onAllNodesWithText(t, substring = true).onFirst().performClick(); rule.waitForIdle() }
    private fun shot(name: String) {
        rule.waitForIdle()
        val dir = File(System.getProperty("user.dir")!!).let { if (it.name == "app") it.parentFile!! else it }.resolve("test-results/2.1.19")
        dir.mkdirs()
        lateinit var bmp: android.graphics.Bitmap
        rule.runOnUiThread {
            val v = rule.activity.window.decorView
            bmp = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(bmp)
            v.draw(c)
            // 确认框是单独的窗口：盖一层遮罩，再把它画在屏幕中间
            val d = org.robolectric.shadows.ShadowDialog.getLatestDialog()
            if (d != null && d.isShowing) {
                c.drawColor(0x99000000.toInt())
                val dv = d.window!!.decorView
                c.save(); c.translate(((v.width - dv.width) / 2f), ((v.height - dv.height) / 2f)); dv.draw(c); c.restore()
            }
        }
        File(dir, "${name}_360.png").outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** 模拟网站：GET 走 QuantUiHarness.pages；POST 记下来，按 posts 里的规则返回 */
    private fun installSite(onPost: (okhttp3.Request) -> String) {
        QuantUiHarness.install()
        val inner = Api.testResponder!!
        Api.testResponder = { req ->
            if (req.method == "POST") {
                val buf = okio.Buffer(); req.body?.writeTo(buf)
                posted += req.url.encodedPath + " " + buf.readUtf8()
                okhttp3.Response.Builder().request(req).protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("OK")
                    .body(okhttp3.ResponseBody.Companion.run { onPost(req).toResponseBody("application/json; charset=utf-8".toMediaType()) }).build()
            } else inner(req)
        }
    }
    private fun String.toMediaType() = okhttp3.MediaType.Companion.run { this@toMediaType.toMediaType() }

    // ---------- 1. 回帖成功后的 MonotonicFrameClock ----------

    /** 复现异常本身：在 AppScope（没有帧时钟）里调 animateScrollToItem，就是用户看到的那句报错 */
    @Test fun animateScrollOutsideCompositionThrowsFrameClockError() {
        val st = LazyListState()
        val err = runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            var e: Throwable? = null
            scope.launch { try { st.animateScrollToItem(3) } catch (t: Throwable) { e = t } }.join()
            e
        }
        assertNotNull(err)
        assertTrue("报错应该是帧时钟：$err", err!!.message.orEmpty().contains("MonotonicFrameClock"))
    }

    /** 回帖网站收下了：不再弹「回复失败」，新楼层插进列表 */
    @Test fun replySuccessNoFrameClockFailure() {
        val floor = res("live/reply1439_floor14.html")
        QuantUiHarness.pages["/topic/1439"] = res("live/topic1439_reply.html")
        installSite { org.json.JSONObject(mapOf("ok" to 1, "html" to floor)).toString() }
        QuantUiHarness.pages["/topic/1439"] = res("live/topic1439_reply.html")
        Session.user.value = CurrentUser(1, "HTFS", 0)
        val errs = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> errs += e }
        try {
            rule.setContent { MaterialTheme { TopicScreen(Screen.Topic(1439)) } }
            rule.waitUntil(20_000) { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
            rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("测试回帖内容不会发出")
            rule.waitForIdle()
            rule.onAllNodes(androidx.compose.ui.test.hasContentDescription("发送").and(androidx.compose.ui.test.hasClickAction())).onFirst().performClick()
            rule.waitForIdle(); Thread.sleep(500); rule.waitForIdle()
            try { rule.waitUntil(20_000) { posted.isNotEmpty() && ShadowToast.getLatestToast() != null } }
            catch (e: Throwable) { dump(); System.err.println("TOAST：" + ShadowToast.getTextOfLatestToast()); throw e }
            Thread.sleep(800); rule.waitForIdle()
            val last = ShadowToast.getTextOfLatestToast()
            assertFalse("不该提示回复失败：$last", last.orEmpty().contains("失败"))
            assertFalse("不该出现帧时钟报错：$last", last.orEmpty().contains("MonotonicFrameClock"))
            assertTrue("只提交到 /reply_edit：$posted", posted.all { it.startsWith("/reply_edit") })
            assertTrue("诊断日志里不该有发送后出错", !Diag.text().contains("MonotonicFrameClock"))
            assertTrue(errs.isEmpty())
        } finally { Thread.setDefaultUncaughtExceptionHandler(old) }
    }

    // ---------- 2. 支付积分 ----------

    @Test fun hidePayEntryConfirmAndUnlock() {
        installSite { req ->
            // 网站收下后返回解锁后的帖子页
            res("hide/topic1817_unlocked_TEST.html")
        }
        QuantUiHarness.pages["/topic/1817"] = res("hide/topic1817_locked_TEST.html")
        Session.user.value = CurrentUser(1, "HTFS", 0)
        rule.setContent { MaterialTheme { TopicScreen(Screen.Topic(1817)) } }
        waitText("支付 66 积分查看")
        assertTrue(has("需 66 积分"))
        shot("hide_entry")
        tap("支付 66 积分查看")
        waitText("支付积分查看隐藏内容")
        assertTrue(has("66 积分")); assertTrue(has("付给")); assertTrue(has("主楼"))
        assertTrue("弹确认框时不该已经提交", posted.isEmpty())
        shot("hide_confirm")
        // 取消：什么都不发
        tap("取消")
        assertTrue(posted.isEmpty())
        // 再点、确认：照网页表单提交
        tap("支付 66 积分查看")
        waitText("支付积分查看隐藏内容")
        rule.onAllNodesWithText("支付 66 积分", substring = false).onFirst().performClick()
        rule.waitUntil(20_000) { has("已解锁") }
        assertEquals(1, posted.size)
        val p = posted.single()
        assertTrue(p, p.startsWith("/e_hide_buy "))
        assertTrue(p, p.contains("_csrf=CSRFTEST") && p.contains("pid=1817") && p.contains("hid=0"))
        waitText("熔市主力要在进场后等合力".replace("熔", "熊"))
    }

    @Test fun hidePayRejectedShowsSiteMessage() {
        installSite { """{"ok":false,"message":"积分不足，当前 12 积分"}""" }
        QuantUiHarness.pages["/topic/1817"] = res("hide/topic1817_locked_TEST.html")
        Session.user.value = CurrentUser(1, "HTFS", 0)
        rule.setContent { MaterialTheme { TopicScreen(Screen.Topic(1817)) } }
        waitText("支付 66 积分查看")
        tap("支付 66 积分查看")
        waitText("支付积分查看隐藏内容")
        rule.onAllNodesWithText("支付 66 积分", substring = false).onFirst().performClick()
        waitText("积分不足，当前 12 积分")
        assertTrue(has("没有支付成功"))
        assertFalse(has("已解锁"))
    }

    @Test fun hideGuestShowsLogin() {
        QuantUiHarness.install()
        QuantUiHarness.pages["/topic/1817"] = res("hide/topic1817_guest.html")
        rule.setContent { MaterialTheme { TopicScreen(Screen.Topic(1817)) } }
        waitText("需 66 积分")
        assertTrue(has("登录后查看"))
        assertFalse(has("支付 66 积分查看"))
    }

    // ---------- 3. 点通知跳到楼层 ----------

    @Test fun notificationJumpsToPostOnLaterPage() {
        QuantUiHarness.install()
        QuantUiHarness.pages["/topic/447"] = res("live/topic447_live.html")
        QuantUiHarness.pages["/topic/447?p=2"] = res("live/topic447p2_live.html")
        val p2 = com.gushiin.app.data.Parser.topic(res("live/topic447p2_live.html"), 447, "${Api.BASE}/topic/447?p=2")
        val target = p2.posts.last { it.notice == null }
        val r = com.gushiin.app.data.Router.route("/topic/447?p=2#${target.domId}")
        assertTrue(r is com.gushiin.app.data.Router.Route.Topic)
        r as com.gushiin.app.data.Router.Route.Topic
        assertEquals(target.domId, r.postId); assertEquals(2, r.page)
        Nav.stack.clear()
        Nav.open(ctx, "/topic/447?p=2#${target.domId}")
        val scr = Nav.stack.last() as Screen.Topic
        rule.setContent { MaterialTheme { TopicScreen(scr) } }
        rule.waitUntil(20_000) { has("#${target.floor}") }
        Thread.sleep(300); rule.waitForIdle()
        assertTrue("跳过去后屏幕上要有 #${target.floor}", rule.onAllNodesWithText("#${target.floor}", substring = false).fetchSemanticsNodes().any { n ->
            n.boundsInRoot.top >= 0 && n.boundsInRoot.top < 780 * 3 })
    }

    @Test fun replyIdAndAnchorRoutes() {
        val r = com.gushiin.app.data.Router.route("/topic/1817?replyid=15881")
        assertEquals(com.gushiin.app.data.Router.Route.Topic(1817, null, "post-15881", null), r)
        assertEquals(com.gushiin.app.data.Router.Route.Anchor("post-15881"), com.gushiin.app.data.Router.route("#post-15881"))
        // 正在看这个帖子：原地跳，不再开一层
        Nav.stack.clear(); Nav.push(Screen.Topic(1817))
        Nav.open(ctx, "https://www.gushi.in/topic/1817?p=1#post-15881")
        assertEquals(1, Nav.stack.size)
        assertEquals("post-15881", Nav.topicJump.value?.postId)
        Nav.topicJump.value = null
        Nav.open(ctx, "#post-15000")
        assertEquals("post-15000", Nav.topicJump.value?.postId)
    }

    // ---------- 4. 聊天室股票链接 ----------

    @Test fun chatStockLinksAndCards() {
        // 行情在本机模拟（腾讯 qt.gtimg.cn 的真实返回格式，2026-12-01 收盘数据）
        com.gushiin.app.data.StockQuotes.clear()
        val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
        com.gushiin.app.data.StockQuotes.fetcher = { url -> asked += url; res("hide/qt_quotes.txt") }
        fun msg(id: String, uid: Long, name: String, text: String, stock: com.gushiin.app.data.ChatStock? = null) =
            com.gushiin.app.data.ChatMessage(id, uid, name, text, 1764600000, id, null, null, stock, null, false, null, false)
        val site = com.gushiin.app.data.ChatStock("乔治白", "002687", "6.80", 3.19, 0.21, "2026-12-01 16:15:00")
        Nav.stack.clear()
        rule.setContent {
            MaterialTheme {
                androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant).padding(top = 8.dp)) {
                    ChatBubble(msg("a1", 2, "niulai", "日出东方今天跌了，603366 还能拿吗？SZ000001 也看看"), mine = false)
                    ChatBubble(msg("a2", 3, "价值投资", "价格 12.50 元，电话 13800138000，详情 https://www.gushi.in/topic/600519"), mine = false)
                    ChatBubble(msg("a3", 1, "HTFS", "", site), mine = true)
                }
            }
        }
        waitText("日出东方 · 603366", 15_000); waitText("平安银行 · 000001", 5_000)
        // 网站发来的卡片：照网站样式
        assertTrue(has("乔治白 · 002687")); assertTrue(has("6.80 元  +0.21 (+3.19%)")); assertTrue(has("行情时间 2026-12-01 16:15:00"))
        assertTrue(has("8.93 元  -0.64 (-6.69%)"))
        // 第二条：价格、电话、链接里的数字都不认
        assertTrue(asked.none { it.contains("600519") || it.contains("138001") })
        rule.waitForIdle()
        shot("chat_stock_links")
        // 点文字里的代码：打开个股页
        val before = Nav.stack.size
        rule.onAllNodesWithText("603366", substring = true).fetchSemanticsNodes()
        Nav.open(ctx, com.gushiin.app.data.StockLinks.url("603366", "日出东方"))
        assertEquals(Screen.Stock("603366", "日出东方"), Nav.stack.last())
        assertEquals(before + 1, Nav.stack.size)
        Nav.pop()
        // 点卡片：打开个股页
        rule.onAllNodes(androidx.compose.ui.test.hasContentDescription("查看 平安银行 行情")).onFirst().performClick()
        rule.waitForIdle()
        assertEquals(Screen.Stock("000001", "平安银行"), Nav.stack.last())
    }
}
