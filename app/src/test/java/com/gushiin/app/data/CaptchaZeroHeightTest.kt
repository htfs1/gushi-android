package com.gushiin.app.data

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * 2.1.10：hCaptcha 验证框高度为 0（手机诊断日志里的 302x0）。
 * captcha/linuxdo_zero*.json、linuxdo_reopen.json 是 test/captcha_probe.js 在真实 linux.do/login 上跑出来的：
 * zero 把 linux.do 的 `iframe{max-height:min(1000px,200vh)}` 写成 vh=0 时的结果（0），模拟手机上 WebView 高度 WRAP_CONTENT；
 * zero_fixed 再跑一遍 App 的 CAPTCHA_FIX_JS；reopen 关掉验证弹窗再弹一次。都没填账号、没提交。
 */
class CaptchaZeroHeightTest {
    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()
    private fun probe(name: String) = ThirdPartyLogin.parseProbe(res("captcha/$name.json"))!!

    @Test fun liveZeroHeightLooksLikeThePhone() {
        val p = probe("linuxdo_zero")
        println(p.describe())
        val f = p.frames.single()
        assertEquals("newassets.hcaptcha.com", f.host)
        assertEquals(302, f.w); assertEquals(0, f.h)
        // hCaptcha 自己设的是 76px，是页面的 max-height 压成了 0
        assertEquals("76px", f.styleH); assertEquals("0px", f.maxH)
        assertTrue(f.squashed); assertFalse(f.shown)
        // 框里的内容照样加载、照样发消息
        assertTrue(p.providerMessages > 0)
        assertTrue(ThirdPartyLogin.needsFix(p))
        assertEquals(ThirdPartyLogin.Verdict.LOADING, ThirdPartyLogin.verdict(p, 1_000))
        assertEquals(ThirdPartyLogin.Verdict.ZERO_HEIGHT, ThirdPartyLogin.verdict(p, ThirdPartyLogin.ZERO_LIMIT_MS))
        val d = p.describe()
        assertTrue(d, d.contains("实际 302x0") && d.contains("样式 302px×76px") && d.contains("max-height 0px"))
        val msg = ThirdPartyLogin.explain(ThirdPartyLogin.Verdict.ZERO_HEIGHT, p.provider, "LINUX DO")
        assertTrue(msg, msg.contains("0 高度") && msg.contains("hCaptcha"))
    }

    @Test fun liveFixRestoresHeight() {
        val p = probe("linuxdo_zero_fixed")
        println(p.describe())
        val f = p.frames.single()
        assertEquals(302, f.w); assertEquals(76, f.h)
        assertEquals("none", f.maxH)
        assertTrue(p.fixApplied)
        assertFalse(ThirdPartyLogin.needsFix(p))
        assertEquals(81, p.containerH)
        assertEquals(0, p.rebuilds.count) // 撑开不重建验证框
        assertEquals(ThirdPartyLogin.Verdict.OK, ThirdPartyLogin.verdict(p, 60_000))
        assertTrue(p.describe().contains("已加撑开样式"))
    }

    @Test fun liveOkHasLabelsAndNoRebuild() {
        val p = probe("linuxdo_ok")
        assertEquals(1, p.rebuilds.added)
        assertEquals(0, p.rebuilds.count)
        assertEquals(1, p.labels["checkbox-loaded"])
        assertEquals("1000px", p.frames.single().maxH) // 正常时 min(1000px, 200vh) = 1000px
        val d = p.describe()
        assertTrue(d, d.contains("checkbox-loaded×1"))
        assertFalse(d.contains("重建"))
        assertFalse(ThirdPartyLogin.needsFix(p))
    }

    @Test fun liveReopenCountsRebuildWithReason() {
        val p = probe("linuxdo_reopen")
        println(p.describe())
        assertEquals(1, p.rebuilds.count)
        assertEquals(listOf("m"), p.rebuilds.reasons)
        assertTrue(p.describe().contains("验证框重建 1 次（弹窗被关掉）"))
        assertEquals(ThirdPartyLogin.Verdict.OK, ThirdPartyLogin.verdict(p, 30_000))
    }

    @Test fun frameBlockedIsNotZeroHeight() {
        val p = probe("linuxdo_frame_blocked")
        assertFalse(ThirdPartyLogin.needsFix(p))
        assertEquals(ThirdPartyLogin.Verdict.FRAME_SILENT, ThirdPartyLogin.verdict(p, 60_000))
    }

    @Test fun oldFormatPhoneLineStillParses() {
        // 2.1.9 的探测结果没有新字段：按手机日志里的 302x0、24 条消息还原
        val p = ThirdPartyLogin.parseProbe("""{"c":true,"k":"h","l":false,"e":"","f":[{"h":"newassets.hcaptcha.com","w":302,"ht":0,"v":true}],"n":{"h":24,"t":9},"a":{"h":true,"t":true},"m":true}""")!!
        assertEquals(24, p.providerMessages)
        assertEquals(-1, p.vh)
        assertEquals(ThirdPartyLogin.Verdict.ZERO_HEIGHT, ThirdPartyLogin.verdict(p, 10_000))
        assertFalse(p.describe().contains("100vh"))
    }

    @Test fun zeroVhAndResizesShowInLog() {
        val p = ThirdPartyLogin.parseProbe("""{"c":true,"k":"h","l":false,"cw":364,"ch":22,"e":"","f":[{"h":"newassets.hcaptcha.com","w":302,"ht":0,"v":true,"sw":"302px","sh":"76px","mh":"0px"}],"n":{"h":30},"lb":{"checkbox-loaded":2},"rb":{"a":3,"r":2,"y":["cr","m"]},"rs":4,"vh":0,"ih":640,"fx":false,"a":{"h":true},"m":true}""")!!
        val d = p.describe()
        println(d)
        assertTrue(d, d.contains("100vh=0px") && d.contains("vh 为 0") && d.contains("窗口高 640"))
        assertTrue(d, d.contains("重建 2 次（验证容器被换掉，之前窗口尺寸刚变过、弹窗被关掉）"))
        assertTrue(d, d.contains("窗口尺寸变过 4 次") && d.contains("容器 364x22"))
    }

    @Test fun reasonAndLabelText() {
        assertEquals("验证框被换掉", ThirdPartyLogin.reasonText("f"))
        assertEquals("弹窗被关掉，之前窗口尺寸刚变过", ThirdPartyLogin.reasonText("mr"))
        assertEquals("原因不明", ThirdPartyLogin.reasonText(""))
        val many = (1..10).associate { "l$it" to it }
        val s = ThirdPartyLogin.labelSummary(many, 3)
        assertEquals("l10×10 l9×9 l8×8 等 10 种", s)
    }

    @Test fun knownHarmlessConsoleIsNotAnError() {
        val ts = "Fetch API cannot load data:,. Refused to connect because it violates the document's Content Security Policy."
        val tsSrc = "https://challenges.cloudflare.com/cdn-cgi/challenge-platform/h/b/turnstile/f/av0/rch/zrbwq/0x4AAAAAAAc2BQjPEms9tKlM/auto/fbE/new/normal?lang=auto"
        assertEquals(ThirdPartyLogin.ConsoleNote.HARMLESS, ThirdPartyLogin.classifyConsole(ts, tsSrc))
        // 同样的话不是 Turnstile 说的，照旧记
        assertEquals(ThirdPartyLogin.ConsoleNote.LOG, ThirdPartyLogin.classifyConsole(ts, "https://linux.do/login"))
        val aria = "Blocked aria-hidden on a <body> element because it would hide the entire accessibility tree from assistive technology users."
        assertEquals(ThirdPartyLogin.ConsoleNote.HARMLESS, ThirdPartyLogin.classifyConsole(aria, "https://newassets.hcaptcha.com/captcha/v1/x/static/hcaptcha.html"))
        assertEquals(ThirdPartyLogin.ConsoleNote.LOG, ThirdPartyLogin.classifyConsole("[hCaptcha] error: network", "https://js.hcaptcha.com/1/api.js"))
        assertEquals(ThirdPartyLogin.ConsoleNote.SKIP, ThirdPartyLogin.classifyConsole("Ember Inspector", "https://linux.do/"))
        assertNotEquals(ThirdPartyLogin.harmlessNote(ts), ThirdPartyLogin.harmlessNote(aria))
    }

    @Test fun injectedScriptsDoNotTouchCaptchaMessagesOrFrames() {
        val probe = ThirdPartyLogin.PROBE_JS
        for (bad in listOf("stopPropagation", "stopImmediatePropagation", "preventDefault", "postMessage", ".reset(", ".render(", "reload", ".src="))
            assertFalse("PROBE_JS 不该有 $bad", probe.contains(bad))
        // 不改写消息内容（只读 e.data，不给它赋值）
        assertFalse(Regex("""\.data\s*=(?!=)""").containsMatchIn(probe))
        assertTrue(probe.contains("passive:true"))
        assertFalse(probe.contains("\${'\$'}"))
        val fix = ThirdPartyLogin.CAPTCHA_FIX_JS
        for (bad in listOf(".src=", ".remove(", "removeChild", "reload", ".reset(", ".render(", "postMessage"))
            assertFalse("CAPTCHA_FIX_JS 不该有 $bad", fix.contains(bad))
        assertTrue(fix.contains("max-height:none !important"))
    }

    @Test fun webViewIsMatchParentAndNoAutoSoftwareLayer() {
        // 源码级检查（单元测试里没有真的 WebView）：布局参数 MATCH_PARENT，验证出现时不再自动切软件绘制，提示条盖在网页上
        val src = File("src/main/java/com/gushiin/app/ui/Login.kt").readText()
        val mk = src.substringAfter("fun makeWebView(").substringBefore("\n}")
        assertTrue(mk, mk.contains("LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT"))
        assertTrue(src.contains("var softwareChoice by remember { mutableStateOf(false) }"))
        assertFalse(src.contains("probe?.container == true)) applyLayer()"))
        val screen = src.substringAfter("SubScaffold(\"网页登录\")").substringBefore("/** 人机验证加载不出来时")
        assertTrue(screen.indexOf("AndroidView({ web }") < screen.indexOf("CaptchaHelp("))
        assertTrue(screen.contains("Box("))
    }
}
