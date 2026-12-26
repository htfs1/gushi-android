package com.gushiin.app.data

import com.gushiin.app.ui.positionColor
import com.gushiin.app.ui.Down
import com.gushiin.app.ui.Up
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.2.4：仓位控制、上传后复制链接 */
class V224Test {
    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()

    // ---------------------------------------------------------------- 仓位控制

    @Test fun parsesSidebarCardFromHome() {
        val c = PositionMeter.parse("<html><body><div class=side>${res("v224/pm_card.html")}</div></body></html>")
        assertNotNull(c); c!!
        assertEquals("1 成", c.chenText)
        assertEquals(1, c.chen)
        assertEquals(10, c.pct)
        assertEquals("高度谨慎", c.label)
        assertEquals("2026-12-25", c.date)
        assertEquals("09:29 更新", c.time)
        assertEquals("/pm_data", c.dataUrl)
        assertEquals(600, c.gapSec)
    }

    @Test fun parsesPmDataJson() {
        val c = PositionMeter.parseJson(res("v224/pm_data.json"))
        assertNotNull(c); c!!
        assertEquals("1 成", c.chenText); assertEquals(10, c.pct); assertEquals(0.5, c.score!!, 1e-9)
        assertEquals("高度谨慎", c.label); assertEquals("2026-12-25", c.date); assertEquals("09:29 更新", c.time)
        assertFalse(c.stale); assertFalse(c.pending)
    }

    @Test fun jsonUpdatesOnlyGivenFields() {
        val base = PositionMeter.parse(res("v224/pm_card.html"))!!
        val c = PositionMeter.parseJson("""{"ok":1,"pct":50,"chen":5,"chen_text":"5 成","pending":1}""", base)!!
        assertEquals("5 成", c.chenText); assertEquals(50, c.pct)
        assertEquals("高度谨慎", c.label); assertEquals("2026-12-25", c.date); assertEquals(600, c.gapSec)
        assertTrue(c.pending)
    }

    @Test fun rejectsBadJson() {
        assertNull(PositionMeter.parseJson("""{"ok":0}"""))
        assertNull(PositionMeter.parseJson("<html>登录</html>"))
        assertNull(PositionMeter.parseJson("""{"ok":1}"""))
    }

    @Test fun pctClampedAndFromBarWhenNoText() {
        val c = PositionMeter.parse("""<section data-position-meter><b data-pm-chen>3 成</b><div data-pm-bar><i style="width:30%"></i></div></section>""")!!
        assertEquals(30, c.pct); assertNull(c.label)
        assertEquals(100, PositionMeter.parseJson("""{"ok":1,"pct":180,"chen_text":"满仓"}""")!!.pct)
        assertNull(PositionMeter.parse("<div>没有卡片</div>"))
    }

    @Test fun positionColors() {
        assertEquals(Down, positionColor(10)); assertEquals(Up, positionColor(80))
    }

    // ---------------------------------------------------------------- 上传后复制链接

    @Test fun linkFromImageMarkdown() {
        assertEquals("https://www.gushi.in/uploads/2026/12/a.png", UploadLinks.urlOf("![a](https://www.gushi.in/uploads/2026/12/a.png)"))
    }

    @Test fun linkFromAttachmentMarkdownRelative() {
        assertEquals("${Parser.BASE}/attachment?id=12&name=x.zip", UploadLinks.urlOf("[📎 x.zip (35.4 KB)](/attachment?id=12&name=x.zip)"))
        assertEquals("${Parser.BASE}/a/b.rar", UploadLinks.urlOf("""[b.rar](/a/b.rar "b.rar")"""))
    }

    @Test fun linkFromHtmlAndBareUrl() {
        assertEquals("${Parser.BASE}/attachment/9", UploadLinks.urlOf("""<a href="/attachment/9">f</a>"""))
        assertEquals("https://x.cn/f.txt", UploadLinks.urlOf("见 https://x.cn/f.txt"))
        assertNull(UploadLinks.urlOf("没有链接"))
    }

    @Test fun itemKeepsNameAndKind() {
        val i = UploadLinks.item("x.zip", "[x.zip](/attachment?id=1)", false)!!
        assertEquals("x.zip", i.name); assertFalse(i.image); assertEquals("${Parser.BASE}/attachment?id=1", i.url)
        assertEquals("https://cdn.x/y.png", UploadLinks.abs("//cdn.x/y.png"))
    }
}
