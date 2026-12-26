package com.gushiin.app.ui

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performScrollToIndex
import com.gushiin.app.Root
import com.gushiin.app.data.Api
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 2.2.5：在帖子页点链接打开别的页面（股票、用户、内置网页、别的帖子……）再返回：不重新加载，停在原来的位置。
 * 网站用 QuantUiHarness 在本机模拟，不联网。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w360dp-h780dp-xxhdpi")
class V225TopicReturnTest {
    @get:Rule val rule = androidx.compose.ui.test.junit4.createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    /** 取了几次 447 帖第一页 */
    private val topicGets = object { fun get() = QuantUiHarness.seen.toList().count { it.substringBefore('?').endsWith("/topic/447") && !it.contains("?p=") } }

    @Before fun setUp() {
        Api.appCtx = ctx
        QuantUiHarness.resetState()
        Session.user.value = null; Session.checked.value = true
        Nav.stack.clear(); Nav.topicJump.value = null
        TopicKeep.store.clear()
        ctx.getSharedPreferences("read_pos", 0).edit().clear().commit()
        QuantUiHarness.install()
        QuantUiHarness.pages["/topic/447"] = QuantUiHarness.read("live/topic447_live.html")
        QuantUiHarness.pages["/topic/447?p=2"] = QuantUiHarness.read("live/topic447p2_live.html")
        QuantUiHarness.pages["/topic/1439"] = QuantUiHarness.read("live/topic1439_reply.html")
    }
    @After fun tearDown() {
        QuantUiHarness.uninstall(); Session.user.value = null; Nav.stack.clear(); Nav.topicJump.value = null; TopicKeep.store.clear()
    }

    private fun has(t: String) = rule.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun list() = rule.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes()
    /** 帖子列表往下滚了多少（惰性列表按项估算的值，0 就是在顶上） */
    private fun scrolled(): Float = list().maxOf { it.config.getOrElseNullable(SemanticsProperties.VerticalScrollAxisRange) { null }?.value?.invoke() ?: 0f }
    private fun openTopic() {
        rule.runOnUiThread { Nav.stack.add(Screen.Search); Nav.stack.add(Screen.Topic(447)) }  // 下面垫一层，模拟从列表点进来
        rule.setContent { MaterialTheme { Root() } }
        rule.waitUntil(20_000) { list().isNotEmpty() && topicGets.get() >= 1 && has("回复") }
        Thread.sleep(300); rule.waitForIdle()
        rule.onAllNodes(hasScrollToIndexAction())[0].performScrollToIndex(8)
        rule.waitForIdle()
    }
    private fun cover(s: Screen) { rule.runOnUiThread { Nav.push(s) }; rule.waitForIdle(); Thread.sleep(200); rule.waitForIdle() }
    private fun back() { rule.runOnUiThread { Nav.pop() }; rule.waitForIdle(); Thread.sleep(300); rule.waitForIdle() }

    private fun returnsInPlace(s: Screen) {
        openTopic()
        val before = scrolled(); val gets = topicGets.get()
        assertTrue("应该已经往下滚了：$before", before > 0f)
        cover(s)
        assertEquals("被盖住时记下了帖子页", 1, TopicKeep.store.size())
        back()
        assertTrue(has("回复"))
        assertEquals("返回时不该重新取帖子", gets, topicGets.get())
        val after = scrolled()
        assertTrue("返回后应该停在原位：之前 $before，现在 $after", after > 0f && kotlin.math.abs(after - before) < 2f)
        assertEquals("放回去以后记下的就清掉", 0, TopicKeep.store.size())
    }

    @Test fun backFromSearchKeepsPlace() = returnsInPlace(Screen.Search)
    @Test fun backFromStockKeepsPlace() = returnsInPlace(Screen.Stock("600519", "贵州茅台"))
    @Test fun backFromOtherTopicKeepsPlace() = returnsInPlace(Screen.Topic(1439))
    @Test fun backFromUserKeepsPlace() = returnsInPlace(Screen.User(4, "niulai"))

    /** 从帖子页返回到列表后再点进来：还是重新加载（不用上次记下的） */
    @Test fun leavingTopicDropsSnapshotAndReopenReloads() {
        openTopic()
        cover(Screen.Search)
        assertEquals(1, TopicKeep.store.size())
        back(); back()
        assertEquals(listOf<Screen>(Screen.Search), Nav.stack.toList())
        assertEquals(0, TopicKeep.store.size())
        val gets = topicGets.get()
        rule.runOnUiThread { Nav.push(Screen.Topic(447)) }
        var n = 0
        while (topicGets.get() <= gets && n++ < 100) { rule.waitForIdle(); Thread.sleep(200) }
        assertTrue("从列表重新点进来应该重新加载", topicGets.get() > gets)
    }
}
