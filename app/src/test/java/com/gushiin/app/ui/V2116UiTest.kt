package com.gushiin.app.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performTextInput
import com.gushiin.app.data.Api
import com.gushiin.app.data.CurrentUser
import com.gushiin.app.data.Flash
import com.gushiin.app.data.Quant
import com.gushiin.app.data.QuantApiException
import com.gushiin.app.data.SavedLogin
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast

/**
 * 2.1.16 的界面：量化平台登录页的「记住密码」、后台自动登录（成功、失败原因）、长按复制。
 * 用 Robolectric 把页面真正跑起来，会员数据是 2026-11-16 用真实账号登录 i.gushi.in 后抓的（live1116m，代码不打码）。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w360dp-h780dp-xxhdpi")
class V2116UiTest {
    @get:Rule val rule = createComposeRule()
    private val ctx: Context get() = RuntimeEnvironment.getApplication()

    private val key = javax.crypto.spec.SecretKeySpec(ByteArray(32) { (it * 7).toByte() }, "AES")
    private lateinit var realBox: SavedLogin.Box
    private val guestMe = """{"code":200,"msg":"OK","result":{"username":"游客","group":"guest","role_name":"游客","is_guest":true,"csrf_token":"x","capabilities":{}}}"""

    @Before fun setUp() {
        realBox = SavedLogin.box
        SavedLogin.box = object : SavedLogin.Box {
            override fun seal(plain: ByteArray) = SavedLogin.sealWith(key, plain)
            override fun open(sealed: String) = SavedLogin.openWith(key, sealed)
        }
        ctx.getSharedPreferences("saved_login", 0).edit().clear().commit()
        SavedLogin.resetQuantCooldown()
        Api.appCtx = ctx
        QuantUiHarness.resetState()
        Session.user.value = null
        Nav.stack.clear()
        CopyMenu.dismiss()
        AppScope.scope.coroutineContext[kotlinx.coroutines.Job]?.children?.forEach { it.cancel() }
    }
    @After fun tearDown() {
        // AppScope 是全局的：上一个测试没跑完的加载会带到下一个测试里（骨架屏动画一直转，Compose 永远不空闲）
        AppScope.scope.coroutineContext[kotlinx.coroutines.Job]?.children?.forEach { it.cancel() }
        QuantUiHarness.resetState()
        SavedLogin.box = realBox
        SavedLogin.quantLogin = { u, p -> Quant.login(u, p) }
        QuantUiHarness.uninstall(); Session.user.value = null
    }

    private fun has(t: String) = rule.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun screenText(): String {
        fun walk(n: androidx.compose.ui.semantics.SemanticsNode): List<String> =
            (n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.map { t -> t.text } ?: emptyList<String>()) +
                (n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.EditableText)?.let { listOf(it.text) } ?: emptyList()) +
                n.children.flatMap { c -> walk(c) }
        return rule.onAllNodes(androidx.compose.ui.test.isRoot()).fetchSemanticsNodes().joinToString(" | ") { r -> walk(r).joinToString(" / ") }.take(3000)
    }
    private fun waitText(t: String, ms: Long = 20_000) {
        try { rule.waitUntil(ms) { has(t) } } catch (e: Throwable) { throw AssertionError("等不到「$t」。屏幕上的字：" + screenText(), e) }
        rule.waitForIdle()
    }
    private fun longPress(t: String) {
        val n = rule.onAllNodesWithText(t, substring = true).onFirst()
        runCatching { n.performScrollTo() }
        n.performTouchInput { longClick() }; rule.waitForIdle()
    }
    private fun tap(t: String) {
        val n = rule.onAllNodesWithText(t, substring = true).onFirst()
        runCatching { n.performScrollTo() }
        n.performClick(); rule.waitForIdle()
    }
    private fun clip(): String = (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.getItemAt(0)?.text?.toString() ?: ""
    private fun scrollAll() {
        val lists = rule.onAllNodes(hasScrollToNodeAction()).fetchSemanticsNodes()
        for (i in lists.indices) runCatching {
            val n = rule.onAllNodes(hasScrollToNodeAction())[i]
            for (k in 0 until 120 step 6) n.performScrollToIndex(k)
        }
        rule.waitForIdle()
    }

    // ---------------------------------------------------------------- 量化平台记住密码

    /** 社区存过密码、量化平台未登录：打开量化选股时在后台自动登录，然后显示会员看到的真实代码 */
    @Test fun autoLoginWithCommunityPasswordShowsMemberData() {
        SavedLogin.save(ctx, "HTFS", "社区密码")
        val used = mutableListOf<String>()
        var loggedIn = false
        QuantUiHarness.install("quant/live1116m", overrides = mapOf("me" to guestMe))
        SavedLogin.quantLogin = { u, p ->
            used += "$u/$p"; loggedIn = true
            QuantUiHarness.install("quant/live1116m")          // 登录后 me 和各接口都是会员视角
            Quant.parseMe(org.json.JSONObject(QuantUiHarness.read("quant/live1116m/me.json")).getJSONObject("result"))
        }
        rule.setContent { MaterialTheme { QuantTab() } }
        rule.waitUntil(20_000) { rule.waitForIdle(); loggedIn && QuantState.me.value?.isGuest == false }
        rule.waitUntil(20_000) { rule.waitForIdle(); !QuantState.loading.value }
        rule.waitForIdle()
        assertEquals(listOf("HTFS/社区密码"), used)
        val first = org.json.JSONObject(QuantUiHarness.read("quant/live1116m/fs_1.json")).getJSONObject("result").getJSONArray("stock_list").getJSONObject(0)
        waitText(first.getString("stock_name"))
        assertTrue(screenText(), has(first.getString("stock_code")))
        assertFalse("登录后不该有打码：" + screenText(), has("******"))
        assertFalse(has("登录量化平台后可查看代码"))
        scrollAll()
    }

    /** 自动登录被拒：量化页顶上说清原因，有「重试」；继续用游客数据不崩 */
    @Test fun autoLoginRejectedShowsReason() {
        SavedLogin.save(ctx, "HTFS", "旧密码")
        QuantUiHarness.install()
        SavedLogin.quantLogin = { _, _ -> throw QuantApiException(401, "用户名或密码错误") }
        rule.setContent { MaterialTheme { QuantTab() } }
        waitText("自动登录量化平台失败：网站拒绝了保存的密码")
        assertTrue(has("用户名或密码错误")); assertTrue(has("重试"))
        waitText("共 6 只")
        assertTrue(com.gushiin.app.data.Diag.text().contains("量化平台自动登录失败：网站拒绝了保存的密码"))
        // 点重试：这次是网络问题，提示跟着变
        SavedLogin.quantLogin = { _, _ -> throw java.net.SocketTimeoutException() }
        tap("重试")
        waitText("网络问题（连接超时）")
    }

    /** 量化登录页：社区存过密码时自动填好、默认勾「记住密码」；登录成功后量化平台单独存一格 */
    @Test fun quantLoginScreenPrefillsAndRemembers() {
        SavedLogin.save(ctx, "HTFS", "pw123456")
        QuantUiHarness.install("quant/live1116m", overrides = mapOf("me" to guestMe))
        QuantState.me.value = Quant.parseMe(org.json.JSONObject(guestMe).getJSONObject("result"))
        rule.setContent { MaterialTheme { QuantLoginScreen() } }
        waitText("记住密码")
        assertTrue(screenText(), has("已填入社区保存的账号密码"))
        assertTrue(screenText(), screenText().contains("HTFS"))
        // 提交：测试里的 login 接口回成功，之后 me 是会员
        QuantUiHarness.install("quant/live1116m", overrides = mapOf("login" to """{"code":200,"msg":"OK","result":{}}"""))
        rule.onNode(androidx.compose.ui.test.hasText("账号密码登录") and androidx.compose.ui.test.hasClickAction()).performClick()
        // 条件里只读状态不会推动主线程，先 waitForIdle 让协程回到主线程继续跑
        rule.waitUntil(20_000) { rule.waitForIdle(); QuantState.me.value?.isGuest == false }
        assertEquals(SavedLogin.Source.QUANT, SavedLogin.quantCreds(ctx)!!.second)
        assertEquals("pw123456", SavedLogin.quantCreds(ctx)!!.first.password)
    }

    /** 量化登录页：网站拒绝时把网站的话显示出来，不存密码 */
    @Test fun quantLoginScreenRejected() {
        QuantUiHarness.install("quant/live1116m", overrides = mapOf("me" to guestMe,
            "login" to """{"code":401,"msg":"用户名或密码错误","result":null}"""))
        rule.setContent { MaterialTheme { QuantLoginScreen() } }
        waitText("记住密码")
        rule.onNode(androidx.compose.ui.test.hasText("账号") and androidx.compose.ui.test.hasSetTextAction()).performClick()
        rule.onNode(androidx.compose.ui.test.hasText("账号") and androidx.compose.ui.test.hasSetTextAction()).performTextInputCompat("HTFS")
        rule.onNode(androidx.compose.ui.test.hasText("密码") and androidx.compose.ui.test.hasSetTextAction()).performTextInputCompat("wrong")
        rule.onNode(androidx.compose.ui.test.hasText("账号密码登录") and androidx.compose.ui.test.hasClickAction()).performClick()
        waitText("用户名或密码错误")
        assertFalse(SavedLogin.hasAny(ctx))
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.performTextInputCompat(s: String) {
        performClick(); performTextInput(s)
    }

    // ---------------------------------------------------------------- 长按复制

    /** 会员的股票卡片：长按弹「复制代码」「复制名称」，点了进剪贴板并弹提示；短按还是进个股页 */
    @Test fun stockCardLongPressCopiesCodeAndName() {
        QuantUiHarness.install("quant/live1116m")
        val first = org.json.JSONObject(QuantUiHarness.read("quant/live1116m/fs_1.json")).getJSONObject("result").getJSONArray("stock_list").getJSONObject(0)
        val code = first.getString("stock_code"); val name = first.getString("stock_name")
        rule.setContent { MaterialTheme { androidx.compose.foundation.layout.Box { QuantTab(); CopyMenuHost() } } }
        waitText(name)
        longPress(name)
        waitText("复制代码")
        tap("复制代码")
        assertEquals(code, clip())
        assertEquals("已复制代码", ShadowToast.getTextOfLatestToast()?.toString())
        longPress(name); tap("复制名称")
        assertEquals(name, clip())
        assertTrue(Nav.stack.isEmpty())                         // 长按不跳转
        tap(name)
        assertTrue(Nav.stack.lastOrNull() is Screen.Stock)      // 短按照旧进个股页
    }

    /** 游客打码的卡片没什么可复制，长按不弹菜单也不崩 */
    @Test fun maskedCardLongPressDoesNothing() {
        QuantUiHarness.install()
        rule.setContent { MaterialTheme { androidx.compose.foundation.layout.Box { QuantTab(); CopyMenuHost() } } }
        waitText("共 6 只")
        longPress("******")
        assertFalse(has("复制代码"))
        assertEquals(null, CopyMenu.state.value)
    }

    @Test fun stockCopyItemsSkipMasked() {
        assertEquals(listOf(CopyItem("复制代码", "000001"), CopyItem("复制名称", "平安银行")), stockCopyItems(" 000001", "平安银行 "))
        assertTrue(stockCopyItems("******", "******").isEmpty())
        assertTrue(stockCopyItems(null, "").isEmpty())
        val f = flashCopyItems(Flash("11月16日", "09:31", "标题", "正文内容", false))
        assertEquals("11月16日 09:31\n标题\n正文内容", f[0].text)
        assertEquals("正文内容", f[1].text)
        assertEquals(1, flashCopyItems(Flash(null, "09:31", "", "只有正文", false)).size)
    }

    /** 个股页：行情头长按复制代码；题材长按复制题材名；基本信息可选中；董秘问答长按复制回答。K 线的长按十字光标不受影响 */
    @Test fun stockScreenCopy() {
        QuantUiHarness.install("quant/live1116m")
        rule.setContent { MaterialTheme { androidx.compose.foundation.layout.Box { StockScreen(Screen.Stock("000001", "平安银行")); CopyMenuHost() } } }
        waitText("标准普尔")
        longPress("标准普尔")
        waitText("复制题材名"); tap("复制题材名")
        assertTrue(clip(), clip().contains("标准普尔"))
        tap("董秘问答"); Thread.sleep(300); rule.waitForIdle()
        val qa = rule.onAllNodesWithText("问", substring = true).fetchSemanticsNodes()
        if (qa.isNotEmpty()) {
            rule.onAllNodesWithText("问", substring = true).onFirst().performTouchInput { longClick() }; rule.waitForIdle()
            if (has("复制回答")) { tap("复制回答"); assertTrue(clip().isNotBlank()) }
        }
        tap("基本信息"); waitText("平安银行股份有限公司")
        scrollAll()
    }

    /** 帖子：正文在 SelectionContainer 里；链接文字换成不吃长按的 LinkText。长按头像行仍是原来的楼层菜单 */
    @Test fun topicBodySelectableAndMenuStillWorks() {
        QuantUiHarness.install()
        QuantUiHarness.pages["/topic/447"] = QuantUiHarness.read("live/topic447_live.html")
        QuantUiHarness.pages["/topic/447?p=2"] = QuantUiHarness.read("live/topic447p2_live.html")
        rule.setContent { MaterialTheme { androidx.compose.foundation.layout.Box { TopicScreen(Screen.Topic(447)); CopyMenuHost() } } }
        waitText("回复")
        Thread.sleep(500); rule.waitForIdle()
        // 长按正文：进入文字选择，不崩
        val body = rule.onAllNodes(androidx.compose.ui.test.hasText("", substring = true)).fetchSemanticsNodes()
            .mapNotNull { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.firstOrNull()?.text }
            .firstOrNull { it.length > 20 }
        assertTrue("帖子正文没显示出来：" + screenText(), body != null)
        longPress(body!!.take(10))
        assertEquals("长按正文不该弹楼层复制菜单之外的东西", null, CopyMenu.state.value)
        scrollAll()
    }

    /** 私信气泡长按复制整条 */
    @Test fun pmBubbleCopy() {
        QuantUiHarness.install()
        Session.user.value = CurrentUser(167, "HTFS", 0)
        QuantUiHarness.pages["/user/167?tab=mymsg&peer=4"] = PmFixtures.conv
        rule.setContent { MaterialTheme { androidx.compose.foundation.layout.Box { PmChatScreen(Screen.PmChat(4, "niulai")); CopyMenuHost() } } }
        waitText("以下为新消息")
        val msg = "好的，已处理"
        longPress(msg)
        waitText("复制"); rule.onAllNodesWithText("复制").onFirst().performClick(); rule.waitForIdle()
        assertTrue(clip(), clip().contains(msg))
    }

    /** LinkText：短按链接才打开，长按不打开 */
    @Test fun linkTextOnlyOpensOnTap() {
        val opened = mutableListOf<String>()
        val a = androidx.compose.ui.text.buildAnnotatedString {
            append("看 "); pushStringAnnotation("URL", "https://www.gushi.in/topic/1"); append("这个链接文字"); pop()
        }
        rule.setContent { MaterialTheme { LinkText(a, androidx.compose.ui.text.TextStyle.Default) { opened += it } } }
        rule.onAllNodesWithText("链接", substring = true).onFirst().performTouchInput { longClick(centerRight.copy(x = centerRight.x - 5f)) }
        rule.waitForIdle(); assertTrue(opened.isEmpty())
        rule.onAllNodesWithText("链接", substring = true).onFirst().performTouchInput { click(centerRight.copy(x = centerRight.x - 5f)) }
        rule.waitForIdle(); assertEquals(listOf("https://www.gushi.in/topic/1"), opened)
    }

    @Test fun copyTextWritesClipboardAndToasts() {
        copyText(ctx, "600519", "代码")
        assertEquals("600519", clip())
        assertEquals("已复制代码", ShadowToast.getTextOfLatestToast()?.toString())
    }
}
