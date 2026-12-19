package com.gushiin.app.ui

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import com.gushiin.app.data.Api
import com.gushiin.app.data.Quant
import com.gushiin.app.data.SavedLogin
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * 2.1.16：App 里所有能输密码登录的入口（社区登录页、网页登录页、量化平台登录页）都要看得见「记住密码」，默认勾上。
 * 在 360dp 和 412dp 宽度下实际渲染，确认勾选框在屏幕里，并把截图存到 test-results/2.1.16/login。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class V2116LoginShotsTest {
    @get:Rule val rule = androidx.compose.ui.test.junit4.createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val key = javax.crypto.spec.SecretKeySpec(ByteArray(32) { (it * 3).toByte() }, "AES")
    private lateinit var realBox: SavedLogin.Box
    private val guestMe = """{"code":200,"msg":"OK","result":{"username":"游客","group":"guest","role_name":"游客","is_guest":true,"csrf_token":"x","capabilities":{}}}"""

    @Before fun setUp() {
        realBox = SavedLogin.box
        SavedLogin.box = object : SavedLogin.Box {
            override fun seal(plain: ByteArray) = SavedLogin.sealWith(key, plain)
            override fun open(sealed: String) = SavedLogin.openWith(key, sealed)
        }
        ctx.getSharedPreferences("saved_login", 0).edit().clear().commit()
        Api.appCtx = ctx
        QuantUiHarness.resetState()
        QuantUiHarness.install("quant/live1116m", overrides = mapOf("me" to guestMe))
        QuantState.me.value = Quant.parseMe(org.json.JSONObject(guestMe).getJSONObject("result"))
        Nav.stack.clear()
    }
    @After fun tearDown() {
        AppScope.scope.coroutineContext[kotlinx.coroutines.Job]?.children?.forEach { it.cancel() }
        SavedLogin.box = realBox; QuantUiHarness.uninstall(); QuantUiHarness.resetState()
    }

    private fun shot(name: String, widthDp: Int, content: @androidx.compose.runtime.Composable () -> Unit) {
        rule.setContent { GushiTheme { content() } }
        rule.waitUntil(10_000) { rule.waitForIdle(); rule.onAllNodesWithText("记住密码").fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
        // 勾选框在屏幕里（不用滚动就看得见），而且默认勾上
        val dir = File(System.getProperty("user.dir")!!).let { if (it.name == "app") it.parentFile!! else it }.resolve("test-results/2.1.16/login")
        dir.mkdirs()
        // 直接把整个窗口画到位图上（captureToImage 在 Robolectric 里要等系统合成，等不到）
        lateinit var bmp: Bitmap
        rule.runOnUiThread {
            val v = rule.activity.window.decorView
            bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(android.graphics.Canvas(bmp))
        }
        File(dir, "${name}_${widthDp}.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val box = rule.onNode(isToggleable() and hasText("记住密码", substring = true), useUnmergedTree = false)
        val info = "bounds=" + box.fetchSemanticsNode().boundsInRoot + " root=" + rule.onNode(isRoot()).fetchSemanticsNode().boundsInRoot + " img=${bmp.width}x${bmp.height}"
        try { box.assertIsDisplayed() } catch (e: AssertionError) { throw AssertionError(info, e) }
        box.assertIsOn()
        File(dir, "bounds.txt").appendText("${name}_${widthDp}.png 记住密码 $info\n")
        val root = rule.onNode(isRoot()).fetchSemanticsNode().boundsInRoot
        val b = box.fetchSemanticsNode().boundsInRoot
        assertTrue("勾选框超出屏幕：$b / $root", b.left >= root.left && b.right <= root.right + 1 && b.bottom <= root.bottom + 1)
    }

    // 社区登录页（「我的」、回帖、点赞、发帖、通知等 12 处未登录入口都跳这一页）
    @Config(qualifiers = "w360dp-h800dp-xxhdpi") @Test fun community360() = shot("1_community_login", 360) { LoginScreen() }
    @Config(qualifiers = "w412dp-h800dp-xxhdpi") @Test fun community412() = shot("1_community_login", 412) { LoginScreen() }

    // 量化平台登录页：社区存过密码时自动填好
    @Config(qualifiers = "w360dp-h800dp-xxhdpi") @Test fun quant360() { SavedLogin.save(ctx, "HTFS", "pw"); shot("2_quant_login", 360) { QuantLoginScreen() } }
    @Config(qualifiers = "w412dp-h800dp-xxhdpi") @Test fun quant412() { SavedLogin.save(ctx, "HTFS", "pw"); shot("2_quant_login", 412) { QuantLoginScreen() } }

    // 网页登录页（社区登录页里的「网页登录」）：勾选框盖在网页底部。测试里 WebView 不联网，网页部分是空白的
    @Config(qualifiers = "w360dp-h800dp-xxhdpi") @Test fun web360() = shot("3_web_login", 360) { WebLoginScreen() }
    @Config(qualifiers = "w412dp-h800dp-xxhdpi") @Test fun web412() = shot("3_web_login", 412) { WebLoginScreen() }
}
