package com.gushiin.app.data

import org.junit.Assert.*
import org.junit.Test

/** 用今天从网站取回的真实 /login 和首页，验证 2.0.2 的表单查找和「验证页」判断 */
class LoginPageTest {
    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()

    @Test fun liveLoginForm() {
        val d = Parser.doc(res("login_live.html"), "https://www.gushi.in/login")
        val form = Api.findLoginForm(d)
        assertNotNull("没找到登录表单", form)
        val spec = Parser.form(form!!)
        println("action=${spec.action} fields=${spec.fields.map { it.name + ":" + it.kind }} cap=${spec.cap}")
        assertTrue(spec.action.endsWith("/login"))
        val names = spec.fields.map { it.name }
        assertTrue("_csrf" in names); assertTrue("username" in names); assertTrue("password" in names)
        assertEquals("cap-token", spec.cap?.tokenField)
        assertNull(Parser.currentUser(d))
    }

    @Test fun liveLoginNotChallenge() {
        val body = res("login_live.html")
        val f = Api.Fetched("https://www.gushi.in/login", 200, body, listOf("200 /login"), null)
        assertEquals("登录 - 牛来股市社区".take(2), f.title.take(2))
        println(f.describe())
        assertFalse(Api.looksLikeChallenge(f))
        val h = Api.Fetched("https://www.gushi.in/", 200, res("home_live.html"), listOf("200 /"), null)
        assertFalse(Api.looksLikeChallenge(h))
    }

    @Test fun challengePages() {
        val cf = "<!DOCTYPE html><html><head><title>Just a moment...</title></head><body><script src=\"/cdn-cgi/challenge-platform/h/b/orchestrate/chl_page/v1\"></script></body></html>"
        assertTrue(Api.looksLikeChallenge(Api.Fetched("https://www.gushi.in/login", 403, cf, emptyList(), "challenge")))
        val acw = "<html><script>var arg1='ABCDEF';document.cookie='acw_sc__v2='+x;location.reload();</script></html>"
        assertTrue(Api.looksLikeChallenge(Api.Fetched("https://www.gushi.in/login", 200, acw, emptyList(), null)))
        // 被跳到了一个没有 wrap 的小脚本页
        val js = "<html><head><title></title></head><body><script>window.location='/login?x=1'</script></body></html>"
        assertTrue(Api.looksLikeChallenge(Api.Fetched("https://www.gushi.in/login", 200, js, emptyList(), null)))
    }

    @Test fun formFoundWithoutFormTag() {
        // jsoup 丢掉 <form> 标签时（嵌套表单），退到 action 含 login 的表单或带 _csrf 的容器
        val html = "<main class=wrap><form action=/search><div><form method=post action=/login><input type=hidden name=_csrf value=abc><input name=username><input type=password name=password><button>登录</button></form></div></form></main>"
        val d = Parser.doc(html, "https://www.gushi.in/login")
        val form = Api.findLoginForm(d)
        assertNotNull(form)
        assertTrue(form!!.select("input[name=_csrf]").isNotEmpty())
    }
}
