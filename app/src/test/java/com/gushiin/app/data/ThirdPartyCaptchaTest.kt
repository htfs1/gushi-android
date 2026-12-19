package com.gushiin.app.data

import org.junit.Assert.*
import org.junit.Test

/**
 * 2.1.9：网页登录里三方登录的人机验证。
 * captcha 目录下的 json 是把 App 的检测脚本（ThirdPartyLogin.PROBE_JS）放到真实的 linux.do/login 上跑出来的结果（test/captcha_probe.js），
 * 验证弹窗是用网站自己的组件弹出来的，没有填账号、没有提交。
 */
class ThirdPartyCaptchaTest {
    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()
    private fun probe(name: String) = ThirdPartyLogin.parseProbe(res("captcha/$name.json"))!!

    @Test fun routeKeepsCaptchaAndOauthInWebView() {
        val keep = listOf(
            "https://linux.do/login", "https://connect.linux.do/oauth2/authorize?client_id=x",
            "https://github.com/login/oauth/authorize?client_id=x", "https://github.com/sessions/two-factor",
            "https://js.hcaptcha.com/1/api.js", "https://newassets.hcaptcha.com/captcha/v1/abc/static/hcaptcha.html#frame=checkbox",
            "https://challenges.cloudflare.com/cdn-cgi/challenge-platform/h/b/turnstile/if/ov2/av0/rcv/x",
            "https://www.google.com/recaptcha/api2/anchor?k=x", "https://octocaptcha.com/",
            "https://www.gushi.in/oauth/linuxdo/callback?code=x&state=y",
        )
        for (u in keep) {
            assertEquals(u, ThirdPartyLogin.Route.WEBVIEW, ThirdPartyLogin.route(u, true))
            assertEquals(u, ThirdPartyLogin.Route.WEBVIEW, ThirdPartyLogin.route(u, false))
        }
    }

    @Test fun routeSubframeNeverBlocked() {
        // 2.1.8 把子框架里的非 http(s) 导航也拦掉了；现在交给 WebView
        for (u in listOf("about:blank", "about:srcdoc", "blob:https://newassets.hcaptcha.com/1", "data:text/html,x", "intent://x#Intent;end", "weird:x"))
            assertEquals(u, ThirdPartyLogin.Route.WEBVIEW, ThirdPartyLogin.route(u, false))
        assertEquals(ThirdPartyLogin.Route.WEBVIEW, ThirdPartyLogin.route("about:blank", true))
        assertEquals(ThirdPartyLogin.Route.EXTERNAL, ThirdPartyLogin.route("intent://scan#Intent;scheme=x;end", true))
        assertEquals(ThirdPartyLogin.Route.EXTERNAL, ThirdPartyLogin.route("mailto:a@b.c", true))
        assertEquals(ThirdPartyLogin.Route.BLOCK, ThirdPartyLogin.route("weird:x", true))
    }

    @Test fun hostKinds() {
        assertEquals(ThirdPartyLogin.Kind.SITE, ThirdPartyLogin.kind("https://www.gushi.in/login"))
        assertEquals(ThirdPartyLogin.Kind.LOGIN_PROVIDER, ThirdPartyLogin.kind("https://linux.do/login"))
        assertEquals(ThirdPartyLogin.Kind.LOGIN_PROVIDER, ThirdPartyLogin.kind("https://connect.linux.do/oauth2/authorize"))
        assertEquals(ThirdPartyLogin.Kind.LOGIN_PROVIDER, ThirdPartyLogin.kind("https://github.com/login"))
        assertEquals(ThirdPartyLogin.Kind.CAPTCHA, ThirdPartyLogin.kind("https://api.hcaptcha.com/checksiteconfig"))
        assertEquals(ThirdPartyLogin.Kind.OTHER, ThirdPartyLogin.kind("https://notlinux.do.evil.com/"))
        assertEquals(ThirdPartyLogin.Kind.OTHER, ThirdPartyLogin.kind("https://evilgushi.in/"))
        assertEquals("LINUX DO", ThirdPartyLogin.providerName("https://linux.do/login"))
        assertEquals("GitHub", ThirdPartyLogin.providerName("https://github.com/login"))
        assertEquals("hCaptcha", ThirdPartyLogin.captchaName("https://abc123.w.hcaptcha.com/x"))
        assertEquals("reCAPTCHA", ThirdPartyLogin.captchaName("https://www.google.com/recaptcha/api.js"))
        assertNull(ThirdPartyLogin.captchaName("https://www.google.com/search?q=x"))
        assertTrue(ThirdPartyLogin.isProviderInfoLink("https://www.hcaptcha.com/privacy"))
        assertFalse(ThirdPartyLogin.isProviderInfoLink("https://linux.do/login"))
    }

    @Test fun logLinesCarryNoSecrets() {
        val u = ThirdPartyLogin.safeUrl("https://www.gushi.in/oauth/linuxdo/callback?code=SECRETCODE&state=STATE#token=T")
        assertEquals("https://www.gushi.in/oauth/linuxdo/callback?…", u)
        assertFalse(u.contains("SECRET") || u.contains("STATE"))
        val c = ThirdPartyLogin.sanitizeConsole("Refused to frame 'https://newassets.hcaptcha.com/x?sitekey=abc&token=zzz' token eyJhbGciOiJIUzI1NiJ9abcdefghijklmnopqrstuvwxyz0123456789")
        assertFalse(c.contains("zzz")); assertFalse(c.contains("eyJhbGci"))
        assertTrue(c.contains("https://newassets.hcaptcha.com/x?…"))
        assertTrue(ThirdPartyLogin.consoleWorthLogging("[hCaptcha] error"))
        assertTrue(ThirdPartyLogin.consoleWorthLogging("Refused to display in a frame"))
        assertFalse(ThirdPartyLogin.consoleWorthLogging("Ember Inspector"))
    }

    @Test fun liveLoginPageHasNoVisibleCaptcha() {
        // linux.do 登录页上本来就有一个看不见的 Cloudflare Turnstile（高度 0），不能当成验证框
        val p = probe("linuxdo_page")
        assertFalse(p.container)
        assertEquals(true, p.apiLoaded["t"])
        assertEquals(ThirdPartyLogin.Verdict.NONE, ThirdPartyLogin.verdict(p, 60_000))
    }

    @Test fun liveCaptchaOk() {
        val p = probe("linuxdo_ok")
        println(p.describe())
        assertTrue(p.container); assertTrue(p.modal)
        assertEquals("hCaptcha", p.provider)
        assertEquals(listOf("newassets.hcaptcha.com"), p.frames.map { it.host })
        assertTrue(p.frames[0].shown)
        assertTrue(p.providerMessages > 0)
        assertEquals(ThirdPartyLogin.Verdict.OK, ThirdPartyLogin.verdict(p, 1_000))
        assertEquals(ThirdPartyLogin.Verdict.OK, ThirdPartyLogin.verdict(p, 60_000))
        assertFalse(p.describe().contains("null"))
    }

    @Test fun liveCaptchaFrameBlankIsDetected() {
        // 拦掉 newassets.hcaptcha.com：框在、302x76、但里面是空的，就是用户截图的样子
        val p = probe("linuxdo_frame_blocked")
        println(p.describe())
        assertEquals("hCaptcha", p.provider)
        assertTrue(p.frames.single().shown)
        assertEquals(0, p.providerMessages) // Turnstile 的消息不算
        assertEquals(ThirdPartyLogin.Verdict.LOADING, ThirdPartyLogin.verdict(p, 3_000))
        val v = ThirdPartyLogin.verdict(p, ThirdPartyLogin.SILENT_LIMIT_MS)
        assertEquals(ThirdPartyLogin.Verdict.FRAME_SILENT, v)
        assertTrue(v.problem)
        val msg = ThirdPartyLogin.explain(v, ThirdPartyLogin.providerFor(p, "LINUX DO"), "LINUX DO")
        assertTrue(msg, msg.contains("hcaptcha.com") && msg.contains("LINUX DO"))
    }

    @Test fun liveCaptchaScriptStuck() {
        val p = probe("linuxdo_script_blocked")
        println(p.describe())
        assertTrue(p.loading)
        assertNull(p.provider) // 还看不出是哪家；不能因为页上有 Turnstile 就当成 Turnstile
        assertEquals("hCaptcha", ThirdPartyLogin.providerFor(p, "LINUX DO"))
        assertEquals(ThirdPartyLogin.Verdict.LOADING, ThirdPartyLogin.verdict(p, 5_000))
        assertEquals(ThirdPartyLogin.Verdict.STUCK_LOADING, ThirdPartyLogin.verdict(p, ThirdPartyLogin.LOADING_LIMIT_MS))
    }

    @Test fun probeEdgeCases() {
        assertNull(ThirdPartyLogin.parseProbe(null))
        assertNull(ThirdPartyLogin.parseProbe("null"))
        assertNull(ThirdPartyLogin.parseProbe("不是 JSON"))
        val err = ThirdPartyLogin.parseProbe("""{"x":"TypeError: boom"}""")!!
        assertEquals(ThirdPartyLogin.Verdict.NONE, ThirdPartyLogin.verdict(err, 60_000))
        assertTrue(err.describe().contains("boom"))
        val siteErr = ThirdPartyLogin.parseProbe("""{"c":true,"k":"h","l":false,"e":"验证失败，请重试","f":[],"n":{},"a":{"h":true},"m":true}""")!!
        assertEquals(ThirdPartyLogin.Verdict.ERROR, ThirdPartyLogin.verdict(siteErr, 0))
        val hidden = ThirdPartyLogin.parseProbe("""{"c":true,"k":"h","l":false,"e":"","f":[{"h":"newassets.hcaptcha.com","w":0,"ht":0,"v":true}],"n":{},"a":{"h":true},"m":true}""")!!
        assertEquals(ThirdPartyLogin.Verdict.NO_FRAME, ThirdPartyLogin.verdict(hidden, ThirdPartyLogin.FRAME_LIMIT_MS))
        val ts = ThirdPartyLogin.parseProbe("""{"c":true,"k":"t","l":false,"e":"","f":[{"h":"challenges.cloudflare.com","w":300,"ht":65,"v":true}],"n":{"t":3},"a":{"t":true},"m":false}""")!!
        assertEquals("Cloudflare Turnstile", ts.provider)
        assertEquals(ThirdPartyLogin.Verdict.OK, ThirdPartyLogin.verdict(ts, 30_000))
    }
}
