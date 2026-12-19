package com.gushiin.app.data

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 2.1.16：量化平台记住密码、默认用社区那组自动登录、失败原因、两边一起清 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class V2116SavedLoginTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    /** 测试里 Robolectric 没有 AndroidKeyStore，换成用固定 AES 密钥的同一套加密 */
    private val key = javax.crypto.spec.SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
    private val fakeBox = object : SavedLogin.Box {
        override fun seal(plain: ByteArray) = SavedLogin.sealWith(key, plain)
        override fun open(sealed: String) = SavedLogin.openWith(key, sealed)
    }
    private lateinit var realBox: SavedLogin.Box
    private val tried = mutableListOf<Pair<String, String>>()

    private fun me(guest: Boolean) = Quant.parseMe(org.json.JSONObject(
        if (guest) """{"username":"游客","group":"guest","role_name":"游客","is_guest":true,"capabilities":{}}"""
        else """{"username":"HTFS","group":"vip","role_name":"VIP会员","is_guest":false,"expires_at":1795453459,"capabilities":{"vip":true}}"""))

    @Before fun setUp() {
        realBox = SavedLogin.box; SavedLogin.box = fakeBox
        ctx.getSharedPreferences("saved_login", 0).edit().clear().commit()
        SavedLogin.clear(ctx)
        SavedLogin.resetQuantCooldown()
        tried.clear()
        SavedLogin.quantLogin = { u, p -> tried += u to p; me(false) }
    }
    @After fun tearDown() {
        SavedLogin.box = realBox
        SavedLogin.quantLogin = { u, p -> Quant.login(u, p) }
        SavedLogin.now = { System.currentTimeMillis() }
        Api.testResponder = null
    }

    @Test fun quantDefaultsToCommunityPassword() = runBlocking {
        SavedLogin.save(ctx, "HTFS", "社区密码")
        val (c, src) = SavedLogin.quantCreds(ctx)!!
        assertEquals("HTFS", c.username); assertEquals("社区密码", c.password); assertEquals(SavedLogin.Source.COMMUNITY, src)
        val r = SavedLogin.reloginQuant(ctx)
        assertTrue(r is SavedLogin.QuantAuto.Ok)
        assertEquals(listOf("HTFS" to "社区密码"), tried)
    }

    @Test fun quantOwnPasswordWins() = runBlocking {
        SavedLogin.save(ctx, "HTFS", "社区密码")
        SavedLogin.saveQuant(ctx, "HTFS", "量化密码")
        assertEquals(SavedLogin.Source.QUANT, SavedLogin.quantCreds(ctx)!!.second)
        SavedLogin.reloginQuant(ctx)
        assertEquals("量化密码", tried.single().second)
        // 社区那边没勾记住密码：只清社区一格，量化的留着
        SavedLogin.clearCommunity(ctx)
        assertNull(SavedLogin.load(ctx))
        assertEquals("量化密码", SavedLogin.quantCreds(ctx)!!.first.password)
    }

    @Test fun clearRemovesBoth() {
        SavedLogin.save(ctx, "HTFS", "a"); SavedLogin.saveQuant(ctx, "HTFS", "b")
        assertTrue(SavedLogin.hasAny(ctx))
        SavedLogin.clear(ctx)
        assertFalse(SavedLogin.hasAny(ctx)); assertNull(SavedLogin.load(ctx)); assertNull(SavedLogin.quantCreds(ctx))
    }

    @Test fun nothingSavedSkips() = runBlocking {
        assertTrue(SavedLogin.reloginQuant(ctx) is SavedLogin.QuantAuto.Skipped)
        assertTrue(tried.isEmpty())
    }

    @Test fun rejectedStopsAutoLoginAndLogsWithoutPassword() = runBlocking {
        SavedLogin.save(ctx, "HTFS", "Secret#987")
        SavedLogin.quantLogin = { _, _ -> throw QuantApiException(401, "用户名或密码错误") }
        val r = SavedLogin.reloginQuant(ctx) as SavedLogin.QuantAuto.Failed
        assertEquals(SavedLogin.QuantFail.REJECTED, r.reason)
        assertTrue(r.text, r.text.contains("网站拒绝了保存的密码") && r.text.contains("用户名或密码错误"))
        assertFalse(SavedLogin.quantAuto(ctx))
        // 停用后不再自动提交（免得触发风控），手动点重试才试
        SavedLogin.resetQuantCooldown()
        assertTrue(SavedLogin.reloginQuant(ctx) is SavedLogin.QuantAuto.Skipped)
        val log = Diag.text()
        assertTrue(log.contains("量化平台自动登录失败：网站拒绝了保存的密码"))
        assertFalse("日志里不能有密码", log.contains("Secret#987"))
        // 手动登录成功后恢复
        SavedLogin.quantLogin = { _, _ -> me(false) }
        assertTrue(SavedLogin.reloginQuant(ctx, force = true) is SavedLogin.QuantAuto.Ok)
        assertTrue(SavedLogin.quantAuto(ctx))
    }

    @Test fun failureReasons() {
        fun c(e: Throwable) = SavedLogin.classifyQuant(e).first
        assertEquals(SavedLogin.QuantFail.REJECTED, c(QuantApiException(401, "用户名或密码错误")))
        assertEquals(SavedLogin.QuantFail.REJECTED, c(QuantApiException(403, "本地账号登录已关闭")))
        assertEquals(SavedLogin.QuantFail.CAPTCHA, c(QuantApiException(400, "请先完成人机验证")))
        assertEquals(SavedLogin.QuantFail.CAPTCHA, c(QuantApiException(400, "captcha required")))
        assertEquals(SavedLogin.QuantFail.NETWORK, c(java.net.UnknownHostException("i.gushi.in")))
        assertEquals(SavedLogin.QuantFail.NETWORK, c(java.net.SocketTimeoutException()))
        assertEquals("连接超时", SavedLogin.classifyQuant(java.net.SocketTimeoutException()).second)
        assertEquals(SavedLogin.QuantFail.OTHER, c(QuantApiException(500, "服务器开小差")))
    }

    @Test fun networkFailureCoolsDownThenRetries() = runBlocking {
        var t = 1_000_000L; SavedLogin.now = { t }
        SavedLogin.save(ctx, "HTFS", "p")
        SavedLogin.quantLogin = { _, _ -> throw java.net.UnknownHostException("i.gushi.in") }
        val r = SavedLogin.reloginQuant(ctx) as SavedLogin.QuantAuto.Failed
        assertEquals(SavedLogin.QuantFail.NETWORK, r.reason)
        assertTrue(SavedLogin.quantAuto(ctx))                         // 网络问题不停用
        assertTrue(SavedLogin.reloginQuant(ctx) is SavedLogin.QuantAuto.Skipped)   // 1 分钟内不重试
        t += 61_000
        SavedLogin.quantLogin = { _, _ -> me(false) }
        assertTrue(SavedLogin.reloginQuant(ctx) is SavedLogin.QuantAuto.Ok)
    }

    @Test fun stillGuestAfterSubmitIsReported() = runBlocking {
        SavedLogin.save(ctx, "HTFS", "p")
        SavedLogin.quantLogin = { _, _ -> me(true) }
        val r = SavedLogin.reloginQuant(ctx) as SavedLogin.QuantAuto.Failed
        assertTrue(r.text.contains("仍显示未登录"))
    }

    @Test fun quantLogoutDisablesAutoUntilManualLogin() {
        SavedLogin.save(ctx, "HTFS", "p")
        SavedLogin.setQuantAuto(ctx, false); assertFalse(SavedLogin.quantAuto(ctx))
        SavedLogin.saveQuant(ctx, "HTFS", "p"); assertTrue(SavedLogin.quantAuto(ctx))
        SavedLogin.forgetQuant(ctx); assertFalse(SavedLogin.quantAuto(ctx))
        assertTrue(SavedLogin.has(ctx))                               // 社区那组不动
    }

    /**
     * 照网页：登录会轮换 quant_session，CSRF 跟着换。App 拿旧 token 提交会被 403「请求校验失败」，
     * 这时刷新一次 me 再交一次。登录请求的字段和网页 api.js 一致：username、password，头里带 X-CSRF-Token。
     */
    @Test fun loginRequestShapeAndCsrfRetry() = runBlocking {
        var token = "t1"; var posts = 0; var loggedIn = false
        val bodies = mutableListOf<String>()
        Api.testResponder = { req ->
            val action = req.url.queryParameter("action")
            val body = when {
                action == "me" -> """{"code":200,"msg":"OK","result":{"username":"${if (loggedIn) "HTFS" else "游客"}","group":"${if (loggedIn) "vip" else "guest"}","is_guest":${!loggedIn},"csrf_token":"$token","capabilities":{}}}"""
                action == "login" -> {
                    posts++
                    val buf = okio.Buffer(); req.body!!.writeTo(buf); bodies += buf.readUtf8()
                    if (req.header("X-CSRF-Token") != "t2") """{"code":403,"msg":"请求校验失败，请刷新后重试","result":null}"""
                    else { loggedIn = true; """{"code":200,"msg":"OK","result":{"username":"HTFS"}}""" }
                }
                else -> "{}"
            }
            if (action == "me" && posts == 0) token = "t1"
            if (action == "login" && posts == 1) token = "t2"     // 第一次被拒后网站发了新 token
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }
        val m = Quant.login("HTFS", "pw")
        assertFalse(m.isGuest)
        assertEquals(2, posts)
        val j = org.json.JSONObject(bodies.first())
        assertEquals("HTFS", j.getString("username")); assertEquals("pw", j.getString("password"))
    }
}
