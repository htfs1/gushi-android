package com.gushiin.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import com.gushiin.app.data.CurrentUser
import com.gushiin.app.data.QUANT_SORTS
import androidx.compose.ui.test.onLast
import org.junit.After
import androidx.compose.ui.semantics.getOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 2.1.14 打开量化选股闪退。在电脑上用 Robolectric 把界面真正跑起来（组合、测量、绘制都走一遍），
 * 数据是 2026-11-16 从 i.gushi.in 抓的真实返回。任何一个异常都会让测试失败，等于手机上闪退。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w360dp-h780dp-xxhdpi")
class QuantCrashReproTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() {
        AppScope.scope.coroutineContext[kotlinx.coroutines.Job]?.children?.forEach { it.cancel() }
        QuantUiHarness.resetState(); QuantUiHarness.install()
        Session.user.value = null
        Nav.stack.clear()
    }
    @After fun tearDown() {
        // AppScope 是全局的：没跑完的加载会带到下一个测试（2.1.17 整套一起跑时 topicScreenCompact 因此失败）
        AppScope.scope.coroutineContext[kotlinx.coroutines.Job]?.children?.forEach { it.cancel() }
        QuantUiHarness.uninstall(); Session.user.value = null
    }

    private fun waitText(t: String, ms: Long = 20_000) {
        try { rule.waitUntil(ms) { rule.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty() } }
        catch (e: Throwable) { throw AssertionError("等不到「$t」。屏幕上的字：" + screenText() + "\n请求：" + QuantUiHarness.seen.takeLast(12), e) }
        rule.waitForIdle()
    }
    private fun screenText(): String {
        fun walk(n: androidx.compose.ui.semantics.SemanticsNode): List<String> =
            (n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.map { t -> t.text } ?: emptyList<String>()) + n.children.flatMap { c -> walk(c) }
        return rule.onAllNodes(androidx.compose.ui.test.isRoot()).fetchSemanticsNodes().joinToString(" | ") { r -> walk(r).joinToString(" / ") }.take(3000)
    }
    private fun has(t: String) = rule.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun tap(t: String) {
        val n = rule.onAllNodesWithText(t, substring = true).onFirst()
        runCatching { n.performScrollTo() }
        n.performClick(); rule.waitForIdle()
    }
    private fun scrollAll() {
        val lists = rule.onAllNodes(hasScrollToNodeAction()).fetchSemanticsNodes()
        for (i in lists.indices) runCatching {
            val n = rule.onAllNodes(hasScrollToNodeAction())[i]
            for (k in 0 until 200 step 5) n.performScrollToIndex(k)
        }
        rule.waitForIdle()
    }

    private fun openSortMenu() {
        val label = (listOf("默认顺序") + QUANT_SORTS.map { it.second }).first { rule.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithText(label).onFirst().performClick(); rule.waitForIdle()
    }
    private fun openQuant() { rule.setContent { MaterialTheme { QuantTab() } } }

    // ---------------------------------------------------------------- 这次的闪退
    /** 复现：游客看到的 6 只股票代码和名称都是 ******，2.1.14 用「代码+名称」做 key，LazyColumn 直接抛异常 */
    @Test fun guestOpensStrategyList() {
        openQuant()
        waitText("共 6 只")
        waitText("登录量化平台后可查看代码和个股走势")
        scrollAll()
        // 每个策略都点一遍：有的有返回，有的测试里没数据（原地显示错误），都不能崩
        val names = org.json.JSONObject(QuantUiHarness.read("quant/live1116/factors.json")).getJSONObject("result").getJSONArray("factor_list")
        for (i in 0 until names.length()) {
            QuantState.selected.value = names.getJSONObject(i).get("factor_id").toString()
            rule.waitUntil(15_000) { !has("加载中") }
            rule.waitForIdle(); scrollAll()
        }
    }

    /** 会员视角：代码不打码，工具栏每个控件都点一遍 */
    @Test fun memberStrategyListAndToolbar() {
        QuantUiHarness.install(overrides = mapOf("factor-stocks:1" to QuantUiHarness.unmasked(QuantUiHarness.read("quant/live1116/fs_1.json"))))
        openQuant()
        waitText("测试股0")
        QUANT_SORTS.forEach { (_, label) -> openSortMenu(); rule.onAllNodesWithText(label).onLast().performClick(); rule.waitForIdle() }
        tap("概念筛选"); rule.waitForIdle()
        tap("仅看自选")
        tap("清除筛选")
        rule.onAllNodesWithText("筛选代码或名称", substring = true).onFirst().performTextInput("6000")
        rule.waitForIdle(); scrollAll()
        assertTrue(has("测试股"))
    }

    @Test fun everySectionOpens() {
        openQuant()
        waitText("共 6 只")
        for (sec in listOf("多策略共振", "帮我选股", "市场情绪", "热门股", "策略选股")) {
            tap(sec)
            rule.waitUntil(20_000) { !QuantState.loading.value }
            Thread.sleep(300); rule.waitForIdle()
            scrollAll()
        }
        tap("帮我选股"); waitText("查看完整持仓需要 VIP 因子权限"); scrollAll()
    }

    /** 共振列表里也是打码的代码；自己选两个策略再取一遍 */
    @Test fun resonanceSectionWithMaskedRows() {
        openQuant(); waitText("共 6 只")
        tap("多策略共振")
        Thread.sleep(500); rule.waitForIdle(); scrollAll()
    }

    /** 单张卡片的数据坏了（字段类型不对、空值），其他卡片照常显示，不崩 */
    @Test fun brokenRowsDoNotCrash() {
        val broken = """{"code":200,"msg":"OK","result":{"role":"member","stock_count":5,"stock_list":[
            {"stock_code":"600001","stock_name":"好的","change_rate":1.5,"blocks":"人工智能,芯片"},
            {"stock_code":null,"stock_name":null,"change_rate":"abc","blocks":123,"factor_tags":{"x":1},"market_value":"NaN"},
            {"stock_code":"","stock_name":"","change_rate":null,"trade":"--","price":"Infinity","turnover_rate":[]},
            {"stock_code":"600001","stock_name":"好的","change_rate":1e308,"theme_score":-1e308},
            "不是对象", null, 42 ]}}"""
        QuantUiHarness.install(overrides = mapOf("factor-stocks:1" to broken))
        openQuant()
        waitText("好的")
        openSortMenu(); rule.onAllNodesWithText(QUANT_SORTS[1].second).onLast().performClick(); rule.waitForIdle()
        tap("概念筛选"); scrollAll()
    }

    @Test fun conceptAndThemeLists() {
        rule.setContent { MaterialTheme {
            androidx.compose.foundation.layout.Column {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.weight(1f)) { QuantConceptScreen(Screen.QuantConcept("人工智能", date = "2026-11-13")) }
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.weight(1f)) { QuantConceptScreen(Screen.QuantConcept("光伏概念", theme = true)) }
            }
        } }
        waitText("登录量化平台后可查看代码和个股走势")
        scrollAll()
    }

    // ---------------------------------------------------------------- 2.1.14 新加的其他界面
    @Test fun stockScreenWithInfoTabs() {
        rule.setContent { MaterialTheme { StockScreen(Screen.Stock("000001", "平安银行")) } }
        waitText("平安银行")
        waitText("标准普尔")              // 题材
        scrollAll()
        for (t in listOf("基本信息", "新闻", "董秘问答", "题材")) { tap(t); Thread.sleep(300); rule.waitForIdle(); scrollAll() }
        tap("基本信息"); waitText("平安银行股份有限公司")
    }

    @Test fun pmInboxAndChat() {
        Session.user.value = CurrentUser(167, "HTFS", 0)
        // 同一个人出现两次（网站分页、置顶时可能发生），2.1.14 的 key 也会撞
        QuantUiHarness.pages["/user/167?tab=mymsg"] = PmFixtures.inbox + PmFixtures.inbox.replace("<html><body>", "")
        QuantUiHarness.pages["/user/167?tab=mymsg&peer=4"] = PmFixtures.conv
        rule.setContent { MaterialTheme {
            androidx.compose.foundation.layout.Column {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.weight(1f)) { PmInboxScreen() }
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.weight(1f)) { PmChatScreen(Screen.PmChat(4, "niulai")) }
            }
        } }
        waitText("老张")
        waitText("以下为新消息")
        scrollAll()
    }

    @Test fun topicScreenCompact() {
        QuantUiHarness.pages["/topic/447"] = QuantUiHarness.read("live/topic447_live.html")
        QuantUiHarness.pages["/topic/447?p=2"] = QuantUiHarness.read("live/topic447p2_live.html")
        QuantUiHarness.pages["/topic/1439"] = QuantUiHarness.read("live/topic1439_unread.html")
        rule.setContent { MaterialTheme {
            androidx.compose.foundation.layout.Column {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.weight(1f)) { TopicScreen(Screen.Topic(447)) }
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.weight(1f)) { TopicScreen(Screen.Topic(1439)) }
            }
        } }
        waitText("回复")
        Thread.sleep(800); rule.waitForIdle()
        scrollAll()
    }

    // ---------------------------------------------------------------- 防护
    @Test fun uniqueKeysKeepOrderAndNeverRepeat() {
        val k = uniqueKeys(listOf("******", "******", "600001", null, "", "******"), "s:") { it }
        assertEquals(listOf("s:******", "s:******#2", "s:600001", "s:@3", "s:@4", "s:******#3"), k)
        assertEquals(k.size, k.toSet().size)
        val boom = uniqueKeys(listOf(1, 2)) { if (it == 2) error("x") else it }
        assertEquals(listOf("1", "@1"), boom)
    }
}

object PmFixtures {
    val inbox = """<html><body>
        <a class="user-tab" href="/user/167?tab=mymsg">私信 <span class="mymsg-tab-badge">3</span></a>
        <div class="mymsg-list">
          <a class="mymsg-thread" href="/user/167?tab=mymsg&amp;peer=4"><span class="mymsg-thread-avatar"><img src="/avatar/4.png"></span>
            <span class="mymsg-thread-main"><span class="mymsg-thread-top"><strong class="mymsg-thread-name">niulai</strong>
            <span class="mymsg-thread-time">2026-11-14 10:30</span></span>
            <span class="mymsg-thread-preview">好的，已处理</span><span class="mymsg-thread-count">16 条</span></span>
            <span class="mymsg-badge">3</span></a>
          <a class="mymsg-thread" href="/user/167?tab=mymsg&amp;peer=88"><strong class="mymsg-thread-name">老张</strong>
            <span class="mymsg-thread-preview">收到</span><span class="mymsg-thread-count">2 条</span></a>
        </div></body></html>"""
    val conv = """<html><body><div class="mymsg-head"><a class="mymsg-head-name" href="/user/4">niulai</a></div>
        <div class="mymsg-stream" data-mymsg-stream>
          <div class="mymsg-day">2026-11-13</div>
          <div class="mymsg-msg me"><div class="mymsg-msg-head"><span class="mymsg-msg-name">HTFS</span><span>10:01</span>
            <span class="mymsg-read-status">已读</span></div><div class="mymsg-bubble"><p>请问怎么签到</p></div></div>
          <div class="mymsg-unread-divider"><span>以下为新消息</span></div>
          <div class="mymsg-msg" data-mymsg-first-unread><div class="mymsg-msg-head"><span class="mymsg-msg-name">niulai</span><span>10:30</span>
            <a href="/pmg?message=912">举报</a></div><div class="mymsg-bubble"><p>好的，已处理</p></div></div>
        </div>
        <form data-mymsg-form action="/user/167?tab=mymsg&amp;peer=4" method="post">
          <input type="hidden" name="_csrf" value="tok"><input type="hidden" name="peer" value="4">
          <textarea name="content" data-mymsg-max="2000" data-mymsg-min="1" placeholder="写私信"></textarea>
          <button type="submit">发送</button></form></body></html>"""
}
