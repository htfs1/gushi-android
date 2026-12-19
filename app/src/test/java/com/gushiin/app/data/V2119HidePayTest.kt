package com.gushiin.app.data

import org.junit.Assert.*
import org.junit.Test

/** 2.1.19：隐藏内容（支付积分查看）的解析和提交结果判断 */
class V2119HidePayTest {
    private fun res(p: String) = javaClass.classLoader!!.getResource(p)!!.readText()
    private fun topic(f: String) = Parser.topic(res(f), 1817, "https://www.gushi.in/topic/1817")

    @Test fun guestRealPage() {
        val t = topic("hide/topic1817_guest.html")
        val h = HidePay.hides(t.posts.first().blocks).single()
        assertEquals(66, h.price)
        assertFalse(h.unlocked)
        assertNull(h.form)
        assertNotNull("游客应该有登录链接", h.loginUrl)
        assertEquals("隐藏内容", h.title)
        assertTrue(h.tip!!.contains("66"))
        assertFalse(HidePay.payable(h))
    }

    @Test fun lockedForm() {
        val h = HidePay.hides(topic("hide/topic1817_locked_TEST.html").posts.first().blocks).single()
        val f = h.form!!
        assertEquals("https://www.gushi.in/e_hide_buy", f.action)
        assertEquals("post", f.method)
        assertEquals(listOf("_csrf" to "CSRFTEST", "pid" to "1817", "hid" to "0"), f.fields)
        assertEquals("支付 66 积分查看", f.button)
        assertEquals("当前积分 1234", h.note)
        assertTrue(HidePay.payable(h))
        val c = HidePay.confirm(h, "niulai", null, "标题")
        assertEquals("niulai", c.payee); assertEquals("66 积分", c.amount); assertTrue(c.what.startsWith("主楼"))
    }

    @Test fun unlockedContent() {
        val h = HidePay.hides(topic("hide/topic1817_unlocked_TEST.html").posts.first().blocks).single()
        assertTrue(h.unlocked)
        assertNull(h.form)
        assertTrue(Parser.plainText(h.content).contains("国风新城"))
    }

    @Test fun verdicts() {
        val dom = topic("hide/topic1817_locked_TEST.html").posts.first().domId
        // 网站拒绝：原话
        val rej = HidePay.verdict(SubmitResult(false, "积分不足", null, null), dom, 0, 1817)
        assertEquals(HidePay.Outcome.Failed("积分不足"), rej)
        // 返回解锁后的页面
        val ok = HidePay.verdict(SubmitResult(true, null, null, res("hide/topic1817_unlocked_TEST.html")), dom, 0, 1817)
        assertTrue(ok is HidePay.Outcome.Paid)
        // 返回的页面还是锁着：不算成功
        val still = HidePay.verdict(SubmitResult(true, null, null, res("hide/topic1817_locked_TEST.html")), dom, 0, 1817)
        assertTrue(still is HidePay.Outcome.Failed)
        // JSON 成功、没有页面：重新取帖子核对
        assertEquals(HidePay.Outcome.NeedReload, HidePay.verdict(SubmitResult(true, "ok", null, null), dom, 0, 1817))
    }
}
