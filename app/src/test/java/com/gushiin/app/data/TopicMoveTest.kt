package com.gushiin.app.data

import org.junit.Assert.*
import org.junit.Test

/**
 * 2.1.13 第 1 项：帖子正文下的「移动版块」。
 * 盒子结构照网站 plugins.js 的 topic_move_*（[data-topic-move] / -toggle / -dropdown / -search / -list / -option / -empty / -toast）。
 * 四个选项和 2026-11-15 用账号 HTFS 在 /topic/1436 点开下拉看到的一样。只解析，不提交。
 */
class TopicMoveTest {
    private val moveBox = """
      <div class="topic-move" data-topic-move data-endpoint="/topic_move" data-csrf="CSRFTEST" data-topic-id="1436" data-allowed="1">
        <button type="button" data-topic-move-toggle>移动版块</button>
        <div class="topic-move-dropdown" data-topic-move-dropdown hidden>
          <input type="search" data-topic-move-search placeholder="搜索版块">
          <ul data-topic-move-list>
            <li><button data-topic-move-option="5"><span class="topic-move-option-name">经验分享</span></button></li>
            <li><button data-topic-move-option="6"><span class="topic-move-option-name">指标公式</span></button></li>
            <li><button data-topic-move-option="7"><span class="topic-move-option-name">纯净水</span></button></li>
            <li><button data-topic-move-option="8"><span class="topic-move-option-name">社区共建</span></button></li>
            <li><button data-topic-move-option="8"><span class="topic-move-option-name">社区共建</span></button></li>
            <li><button data-topic-move-option="0"><span class="topic-move-option-name">无效</span></button></li>
          </ul>
          <div data-topic-move-empty hidden>没有匹配的版块</div>
        </div>
        <div data-topic-move-toast hidden></div>
      </div>"""

    private fun page(box: String) = """<html><head><title>测试帖 - 牛来股市社区</title></head><body><div class="main-panel">
      <ul class="topic-post-list">
        <li class="post-item post-entry" id="post-1436"><div class="post-author"><a href="/user/167">HTFS</a></div>
          <div class="post-content-body"><p>正文第一段</p>$box</div></li>
        <li class="post-item post-entry" id="post-20001" data-floor="1"><div class="post-author"><a href="/user/5">bob</a></div>
          <div class="post-content-body"><p>回帖</p></div></li>
      </ul></div></body></html>"""

    @Test fun parsesBoxAndOptions() {
        val m = Parser.topicMove(Parser.doc(page(moveBox), "https://www.gushi.in/topic/1436"), 1436)!!
        assertEquals("https://www.gushi.in/topic_move", m.endpoint)
        assertEquals("CSRFTEST", m.csrf)
        assertEquals("1436", m.topicId)
        assertTrue(m.allowed)
        assertEquals(listOf("经验分享", "指标公式", "纯净水", "社区共建"), m.options.map { it.name })
        assertEquals(listOf(5, 6, 7, 8), m.options.map { it.forumId })
    }

    @Test fun dropdownIsNotPartOfPostBody() {
        val t = Parser.topic(page(moveBox), 1436)
        assertNotNull(t.move)
        assertEquals(4, t.move!!.options.size)
        val main = t.posts.first { it.isMain }
        val all = t.posts.joinToString("\n") { it.toString() }
        assertFalse("「没有匹配的版块」不能出现在正文里", all.contains("没有匹配的版块"))
        assertFalse("「移动版块」按钮文字不能出现在正文里", all.contains("移动版块"))
        assertFalse("版块选项不能变成正文里的列表", main.toString().contains("指标公式"))
        assertTrue(main.toString().contains("正文第一段"))
    }

    @Test fun noBoxNoMove() {
        val t = Parser.topic(page(""), 1436)
        assertNull(t.move)
    }

    @Test fun notAllowedKeepsHint() {
        val box = moveBox.replace("data-allowed=\"1\"", "data-allowed=\"0\" data-hint=\"只有作者能移动\"")
        val m = Parser.topicMove(Parser.doc(page(box), "https://www.gushi.in/topic/1436"), 1436)!!
        assertFalse(m.allowed)
        assertEquals("只有作者能移动", m.hint)
        val m2 = Parser.topicMove(Parser.doc(page(moveBox.replace("data-allowed=\"1\"", "data-allowed=\"0\"")), "https://www.gushi.in/topic/1436"), 1436)!!
        assertEquals("你暂时没有移动版块的权限", m2.hint)
    }

    @Test fun topicIdFallsBackToPageId() {
        val m = Parser.topicMove(Parser.doc(page(moveBox.replace("data-topic-id=\"1436\"", "")), "https://www.gushi.in/topic/1436"), 1436)!!
        assertEquals("1436", m.topicId)
    }

    @Test fun searchFilterLikeSite() {
        val opts = listOf(TopicMoveOption(5, "经验分享"), TopicMoveOption(6, "指标公式"), TopicMoveOption(9, "AI Lab"))
        assertEquals(3, TopicMoveFilter.filter(opts, "  ").size)
        assertEquals(listOf(6), TopicMoveFilter.filter(opts, "指标").map { it.forumId })
        assertEquals(listOf(9), TopicMoveFilter.filter(opts, "ai l").map { it.forumId })
        assertTrue(TopicMoveFilter.filter(opts, "不存在").isEmpty())
    }

    @Test fun formFieldsLikeSite() {
        val m = TopicMove("https://www.gushi.in/topic_move", "CSRFTEST", "1436", true, "", emptyList())
        assertEquals(listOf("_csrf" to "CSRFTEST", "topic_id" to "1436", "forum_id" to "7"), Api.moveFields(m, 7))
    }

    @Test fun resultLikeSite() {
        val ok = Api.moveResult(200, """{"ok":true,"message":"已移动到纯净水","redirect":"/topic/1436"}""")
        assertTrue(ok.ok); assertEquals("已移动到纯净水", ok.message)
        val bad = Api.moveResult(200, """{"ok":false,"message":"没有权限"}""")
        assertFalse(bad.ok); assertEquals("没有权限", bad.message)
        val err = Api.moveResult(500, "<html>error</html>")
        assertFalse(err.ok); assertEquals("移动失败，请稍后重试", err.message)
        val noMsg = Api.moveResult(200, """{"ok":1}""")
        assertTrue(noMsg.ok); assertEquals("已移动", noMsg.message)
    }
}
