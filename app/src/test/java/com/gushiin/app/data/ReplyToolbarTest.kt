package com.gushiin.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.2.3 回复工具栏：按钮和顺序照网站回复框，工具按光标位置插入 */
class ReplyToolbarTest {
    @Test fun replyToolbarMatchesSiteReplyBox() {
        assertEquals(EditorTools.WEB_REPLY, EditorTools.REPLY.map { it.title })
        assertEquals(18, EditorTools.REPLY.size)
    }

    @Test fun stockComesBeforeEmojiLikeSite() {
        val r = EditorTools.REPLY
        assertTrue(r.indexOf(EditorTools.Tool.STOCK) < r.indexOf(EditorTools.Tool.EMOJI))
        assertTrue(r.indexOf(EditorTools.Tool.HR) < r.indexOf(EditorTools.Tool.STOCK))
        assertEquals(EditorTools.Tool.ATTACH, r.last())
    }

    @Test fun newTopicPageKeepsItsOwnPreviewSwitch() {
        // 发帖页有自己的「编辑 / 预览」切换，工具栏里不重复放预览和全屏
        val t = EditorTools.tools(full = true, stocks = true)
        assertFalse(EditorTools.Tool.PREVIEW in t)
        assertFalse(EditorTools.Tool.FULLSCREEN in t)
        assertEquals(16, t.size)
        // 精简模式只留插图和表情
        assertEquals(listOf(EditorTools.Tool.IMAGE, EditorTools.Tool.EMOJI), EditorTools.tools(full = false, stocks = false))
    }

    @Test fun fullscreenHeight() {
        assertEquals(400, EditorTools.fullscreenHeightDp(800))
        assertEquals(220, EditorTools.fullscreenHeightDp(300))
        assertEquals(520, EditorTools.fullscreenHeightDp(1400))
    }

    @Test fun boldWrapsSelectionInsideReply() {
        val text = "今天贵州茅台涨了"
        val r = Markdown.Edit.wrap(text, 2, 6, "**")
        assertEquals("今天**贵州茅台**涨了", r.text)
        assertEquals("贵州茅台", r.text.substring(r.selStart, r.selEnd))
    }

    @Test fun quoteButtonPrefixesCurrentLine() {
        val r = Markdown.Edit.prefixLines("第一行\n第二行", 5, 5, "> ")
        assertEquals("第一行\n> 第二行", r.text)
    }

    @Test fun uploadGoesAtCursorAsBlock() {
        // 以前回复框上传后一律接在末尾；现在插在光标处，前后补空行
        val r = Markdown.Edit.insertBlock("前面后面", 2, 2, "![图](https://www.gushi.in/u/a.png)")
        assertEquals("前面\n\n![图](https://www.gushi.in/u/a.png)\n后面", r.text)
    }

    @Test fun stockMarkerGoesAtCursor() {
        val (nt, pos) = QuoteEmbed.insert("看看这只", 4, 4, "[行情 301226 分时]")
        assertTrue(nt.startsWith("看看这只"))
        assertTrue(nt.contains("[行情 301226 分时]"))
        assertTrue(pos in 0..nt.length)
    }
}
