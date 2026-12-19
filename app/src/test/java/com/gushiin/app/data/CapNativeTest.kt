package com.gushiin.app.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 2.1.11：原生 Cap 求解。真实数据是在电脑上匹名请求 gushi.in 的 Cap 接口抓的：
 * 题目、当时网站认可（redeem 回 success:true）的答案、各种失败的返回。
 */
class CapNativeTest {
    private val real by lazy { JSONObject(javaClass.classLoader!!.getResource("cap/challenge_real.json")!!.readText()) }
    private val chJson get() = real.getJSONObject("challenge_response").toString()
    private fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())

    @Test fun fnvAndPrngMatchCapJs() {
        // 期望值是拿 cap.js 里同一段算法在 node 里跑出来的
        assertEquals(2166136261L, CapProtocol.fnv1a("").toLong() and 0xffffffffL)
        assertEquals(3826002220L, CapProtocol.fnv1a("a").toLong() and 0xffffffffL)
        assertEquals(2294497677L, CapProtocol.fnv1a("测试").toLong() and 0xffffffffL)
        assertEquals("4622a6774f65af21aabfbe41f381afba", CapProtocol.prng("", 32))
        assertEquals("0bb9adb8ffd8e55f8d1de826333f356a", CapProtocol.prng("abc", 32))
        assertEquals("fea0af74828500b370fd4ebafc6627cf", CapProtocol.prng("测试", 32))
        assertEquals("8539570754e5f", CapProtocol.prng("token1", 13))
        assertEquals("4bb7", CapProtocol.prng("token1d", 4))
    }

    @Test fun parsesRealChallenge() {
        val ch = CapProtocol.parseChallenge(chJson)
        assertEquals(80, ch.c); assertEquals(32, ch.s); assertEquals(4, ch.d)
        assertTrue(ch.token.count { it == '.' } == 2)
        assertTrue(ch.instrumentation!!.isNotEmpty())
        val p = CapProtocol.puzzles(ch.token, ch.c, ch.s, ch.d)
        assertEquals(80, p.size)
        val first = real.getJSONArray("puzzles_first2")
        assertEquals(first.getJSONArray(0).getString(0), p[0].first)
        assertEquals(first.getJSONArray(0).getString(1), p[0].second)
        assertEquals(first.getJSONArray(1).getString(0), p[1].first)
        assertEquals("824a", p[0].second)
    }

    @Test fun nativeSolutionsEqualAcceptedOnes() {
        val ch = CapProtocol.parseChallenge(chJson)
        val p = CapProtocol.puzzles(ch.token, ch.c, ch.s, ch.d)
        val t0 = System.nanoTime()
        val got = CapProtocol.solveAll(p, 4)
        val ms = (System.nanoTime() - t0) / 1_000_000
        val want = real.getJSONArray("solutions").let { a -> LongArray(a.length()) { a.getLong(it) } }
        assertEquals(want.toList(), got.toList())
        println("原生求解 80 题，4 线程，用时 $ms ms")
        // 每个答案都真的满足前缀，且是最小的（抓前三题验一下最小性）
        p.forEachIndexed { i, (salt, target) ->
            assertTrue(CapProtocol.matches(sha(salt + got[i]), target))
        }
        for (i in 0 until 3) for (n in 0 until got[i].toInt() step 997) assertFalse(CapProtocol.matches(sha(p[i].first + n), p[i].second))
    }

    @Test fun solveOneHandlesDigitCarryAndOddTarget() {
        // nonce 从 9 进到 10、99 进到 100 时字节拼接要对：用「第一个以 target 开头」反推
        for (salt in listOf("a", "salt", "测")) {
            for (n in listOf(0, 9, 10, 99, 100, 1000, 12345)) {
                val target = java.lang.String.format("%064x", java.math.BigInteger(1, sha(salt + n))).take(3)
                val got = CapProtocol.solveOne(salt, target)
                assertTrue(got <= n)
                assertTrue(CapProtocol.matches(sha(salt + got), target))
            }
        }
        // 取消
        val c = AtomicBoolean(true)
        assertEquals(-1L, CapProtocol.solveOne("x", "00000000", c))
    }

    @Test fun redeemBodyLikeCapJs() {
        val msg = real.getJSONObject("instr_message").toString()
        val instr = CapProtocol.parseInstrMessage(msg)
        assertTrue(instr is CapProtocol.Instr.Ok)
        val b = JSONObject(CapProtocol.redeemBody("T", listOf(1, 22, 333), instr))
        assertEquals("T", b.getString("token"))
        assertEquals("[1,22,333]", b.getJSONArray("solutions").toString())
        assertEquals("c2d3e44862b5bbd7070a85383ae00aed", b.getJSONObject("instr").getString("i"))
        assertEquals(4, b.getJSONObject("instr").getJSONObject("state").length())
        assertTrue(JSONObject(CapProtocol.redeemBody("T", listOf(1), CapProtocol.Instr.Blocked("x"))).getBoolean("instr_blocked"))
        assertTrue(JSONObject(CapProtocol.redeemBody("T", listOf(1), CapProtocol.Instr.Timeout)).getBoolean("instr_timeout"))
        val blocked = CapProtocol.parseInstrMessage("""{"type":"cap:instr","nonce":"n","result":"","blocked":true,"blockReason":"automated_browser"}""")
        assertEquals(CapProtocol.Instr.Blocked("automated_browser"), blocked)
        assertEquals(CapProtocol.Instr.Timeout, CapProtocol.parseInstrMessage("{\"type\":\"other\"}"))
    }

    @Test fun redeemResults() {
        val ok = CapProtocol.parseRedeem(real.getJSONObject("redeem_success").toString())
        assertTrue(ok.success); assertEquals(1794220731880L, ok.expires)
        val fails = real.getJSONArray("redeem_failures")
        val msgs = (0 until fails.length()).map { CapProtocol.parseRedeem(fails.getJSONObject(it).toString()) }
        assertTrue(msgs.none { it.success })
        assertTrue(CapProtocol.describeReason(msgs[0]).contains("没交检测脚本的结果"))
        assertTrue(CapProtocol.describeReason(msgs[1]).contains("对不上"))
        assertTrue(CapProtocol.describeReason(msgs[2]).contains("自动化浏览器"))
        assertTrue(CapProtocol.describeReason(msgs[2]).contains("Blocked by instrumentation"))
        // success 是 1 也算（和其他接口一样按 JS 真值），没有 token 不算
        assertTrue(CapProtocol.parseRedeem("""{"success":1,"token":"x"}""").success)
        assertFalse(CapProtocol.parseRedeem("""{"success":true}""").success)
        assertFalse(CapProtocol.parseRedeem("<html>").success)
    }

    @Test fun inflatesRealInstrumentation() {
        val ch = CapProtocol.parseChallenge(chJson)
        val js = CapProtocol.inflateInstr(ch.instrumentation!!)
        assertTrue(js.startsWith("(function(){window.onload=async function(){"))
        assertEquals(9275, js.length)
        assertTrue(js.contains("cap:instr"))
        // 自己写的 base64 和 JDK 的结果一致
        val b64 = ch.instrumentation!!
        assertTrue(java.util.Base64.getDecoder().decode(b64).contentEquals(CapProtocol.base64(b64)))
        assertTrue("hello".toByteArray().contentEquals(CapProtocol.base64("aGVs\nbG8=")))
    }

    @Test fun instrPageEscapesAndHasNoBridge() {
        val page = CapSolver.instrPage("var a='</script>';parent.postMessage({type:'cap:instr'},'*');")
        assertFalse(page.contains("'</script>'"))
        assertTrue(page.contains("'<\\/script>'"))
        assertTrue(page.contains("CAPINSTR:"))
        assertTrue(page.contains("CAPPROBE:"))
        // 不往 window 上挂原生对象（检测脚本会对 window 上的属性名做哈希比对）
        assertFalse(page.contains("CapBridge"))
        val spec = CapSpec("cap-token", "https://www.gushi.in/cap/2773a7971a/", "https://www.gushi.in/app/assets/cap.js?v=1", null)
        val web = CapSolver.page(spec)
        assertFalse(web.contains("CapBridge")); assertFalse(web.contains("{{"))
        assertTrue(web.contains("CAPPROG:")); assertTrue(web.contains("CAPTOKEN:"))
    }

    @Test fun harmonyDetectionAndAdvice() {
        assertNull(WebEnv.detectHarmony("Google", "google", "Pixel 6", "TQ3A", "google/oriole", "Mozilla/5.0 (Linux; Android 13; Pixel 6; wv) Chrome/120.0", emptyMap()))
        val h = WebEnv.detectHarmony("HUAWEI", "HUAWEI", "ALN-AL00", "ALN-AL00 5.0.0", "HUAWEI/ALN", "Mozilla/5.0 (Linux; Android 12; ALN-AL00; wv) Chrome/99.0.4844.88",
            mapOf("hw_sc.build.platform.version" to "5.0.0", "ro.build.version.emui" to ""))
        assertTrue(h!!, h.contains("鸿蒙"))
        assertTrue(h.contains("hw_sc.build.platform.version=5.0.0"))
        assertEquals("华为/荣耀设备（没看出是不是鸿蒙）", WebEnv.detectHarmony("HONOR", "HONOR", "X", "", "", "Chrome/120", emptyMap()))
        assertEquals(99, WebEnv.chromeMajor("Mozilla/5.0 (Linux; Android 12; wv) Chrome/99.0.4844.88 Mobile"))
        assertNull(WebEnv.chromeMajor("ArkWeb/4.1"))

        val v = ThirdPartyLogin.Verdict.FRAME_SILENT
        val msg = ThirdPartyLogin.explain(v, "hCaptcha", "LINUX DO", h, 99)
        assertTrue(msg, msg.contains("卓易通") && msg.contains("账号密码登录") && msg.contains("Chrome 99"))
        assertTrue(ThirdPartyLogin.explain(v, "hCaptcha", "LINUX DO", null, 90).contains("Android System WebView"))
        assertEquals(ThirdPartyLogin.explain(v, "hCaptcha", "LINUX DO"), ThirdPartyLogin.explain(v, "hCaptcha", "LINUX DO", null, 120))
        assertEquals("", ThirdPartyLogin.envAdvice(ThirdPartyLogin.Verdict.OK, h, 99))
    }

    @Test fun probeDescription() {
        val d = WebEnv.describeProbe("""{"wasm":false,"worker":true,"subtle":false,"ds":false,"secure":true,"modules":true,"cores":8,"vw":412,"vh":915}""")
        assertTrue(d, d.contains("WebAssembly 不支持") && d.contains("Worker 支持") && d.contains("crypto.subtle 不支持") && d.contains("412×915"))
        assertTrue(WebEnv.describeProbe("""{"err":"x"}""").contains("出错"))
        assertTrue(WebEnv.PROBE_JS.startsWith("(function(){"))
    }
}
