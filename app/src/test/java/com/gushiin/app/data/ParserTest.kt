package com.gushiin.app.data

import org.junit.Assert.*
import org.junit.Test

class ParserTest {
    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()

    private fun dump(blocks: List<Block>, ind: String = ""): String = blocks.joinToString("\n") { b ->
        when (b) {
            is Block.Para -> ind + "P: " + b.spans.joinToString("") { s -> (if (s.link != null) "[${s.text}](${s.link})" else s.text).let { if (s.code) "`$it`" else it } }
            is Block.Heading -> ind + "H${b.level}: " + b.spans.joinToString("") { it.text }
            is Block.Image -> ind + "IMG ${b.url}"
            is Block.Code -> ind + "CODE ${b.text.take(60).replace("\n", "⏎")}"
            is Block.Quote -> ind + "QUOTE\n" + dump(b.blocks, "$ind  > ")
            is Block.ListItem -> ind + "LI ${b.marker}\n" + dump(b.blocks, "$ind    ")
            is Block.Table -> ind + "TABLE ${b.rows.size}x${b.rows.first().size}"
            Block.Rule -> ind + "HR"
            is Block.Hide -> ind + "HIDE ${b.price} unlocked=${b.unlocked}"
            is Block.RedPacket -> ind + "PACKET #${b.id} ${b.state}"
            is Block.StockEmbed -> ind + "STOCK ${b.code} day=${b.day}"
            is Block.Attachment -> ind + "ATTACH ${b.title} ${b.url} locked=${b.locked}"
        }
    }

    @Test fun homeList() {
        val p = Parser.topicList(res("home.html"))
        println("home items=${p.items.size} page=${p.page} next=${p.hasNext} last=${p.lastPage}")
        p.items.take(4).forEach { println(it) }
        assertTrue(p.items.size >= 15)
        val first = p.items.first()
        assertTrue(first.title.isNotBlank())
        assertNotNull(first.forum)
        assertNotNull(first.replyCount)
        assertTrue(first.avatar!!.startsWith("https://www.gushi.in/"))
        assertTrue(p.hasNext)
        assertNull(Parser.currentUser(Parser.doc(res("home.html"))))
    }

    @Test fun forumsAndHot() {
        val f = Parser.forums(res("home.html"))
        println("forums=$f")
        assertTrue(f.any { it.id == 5L && it.name == "经验分享" })
        val hot = Parser.topicList(res("hot.html"))
        println("hot=${hot.items.size}")
        assertTrue(hot.items.isNotEmpty())
        val f8 = Parser.topicList(res("forum8.html"), "https://www.gushi.in/forum/8")
        println("forum8=${f8.items.size} next=${f8.hasNext}")
        assertTrue(f8.items.isNotEmpty())
        val names = Parser.indexNames(res("home.html"))
        println("indexNames=$names")
        assertEquals("上证指数", names["SH000001"]?.first)
    }

    @Test fun topic() {
        val t = Parser.topic(res("topic447.html"), 447)
        println("title=${t.title} forum=${t.forum}/${t.forumId} views=${t.views} replies=${t.replies} posts=${t.posts.size} page=${t.page} next=${t.hasNext} last=${t.lastPage} loginToReply=${t.loginRequiredToReply}")
        assertTrue(t.title.contains("插件"))
        assertEquals(5L, t.forumId)
        assertNull(t.posts.first().floor)
        assertEquals("Greenmood", t.posts.first().author)
        assertTrue(t.posts.first().isOp)
        assertTrue(t.posts.size >= 15)
        assertTrue(t.loginRequiredToReply)
        println(dump(t.posts.first().blocks))
        t.posts.drop(1).take(6).forEach { println("#${it.floor} ${it.author} d=${it.depth} ${it.replyTo} ${it.time}\n" + dump(it.blocks, "   ")) }
        val r20 = t.posts.first { it.floor == 20 }
        assertEquals("回复 #8", r20.replyTo)
        assertTrue(dump(r20.blocks).contains("attachment?f="))
    }

    @Test fun topicCodeAndImages() {
        val t = Parser.topic(res("topic435p7.html"), 435)
        println("p7 posts=${t.posts.size} page=${t.page} next=${t.hasNext}")
        t.posts.forEach { println("#${it.floor} ${it.author}\n" + dump(it.blocks, "   ")) }
        assertEquals(7, t.page)
    }

    @Test fun flash() {
        val j = org.json.JSONObject(res("flash.json"))
        val f = Parser.flashes(j.getString("html"))
        println("flash=${f.size}"); f.take(3).forEach { println(it) }
        assertTrue(f.isNotEmpty())
        assertTrue(f.first().title.isNotBlank())
    }

    @Test fun contentEdgeCases() {
        val html = """<div class="post-content"><p>前文 <b>加粗</b> <code>x=1</code><br>第二行 <a href="/topic/9">链接</a></p>
            <pre><code>SELECT 1;
SELECT 2;</code></pre><blockquote><p>引用</p></blockquote><ul><li>一</li><li>二 <img src="/a.png"></li></ul>
            <p><img src="https://x.com/b.jpg" alt="b"></p><table><tr><th>a</th><th>b</th></tr><tr><td>1</td><td>2</td></tr></table><hr><h2>标题</h2></div>"""
        val d = Parser.doc(html, "https://www.gushi.in/topic/1")
        val b = Parser.content(d.selectFirst(".post-content")!!)
        val s = dump(b); println(s)
        assertTrue(s.contains("[链接](https://www.gushi.in/topic/9)"))
        assertTrue(s.contains("CODE SELECT 1;⏎SELECT 2;"))
        assertTrue(s.contains("QUOTE"))
        assertTrue(s.contains("IMG https://www.gushi.in/a.png"))
        assertTrue(s.contains("IMG https://x.com/b.jpg"))
        assertTrue(s.contains("TABLE 2x2"))
        assertTrue(s.contains("H2: 标题"))
    }

    @Test fun formsAndLoggedIn() {
        val html = """<html><head><title>x - 牛来</title></head><body><div class="bar-right"><a href="/user/167?tab=notifications">通知<span class="badge">3</span></a><a href="/user/167">HTFS</a></div>
          <ul class="post-list topic-post-list"><li class="post-item post-entry" id="post-1"><div class="post-info"><a class="post-author" href="/user/2">bob</a></div>
            <div class="post-ops"><form method="post" action="/like_coin_toggle"><input type="hidden" name="_csrf" value="abc"><input type="hidden" name="type" value="topic"><input type="hidden" name="id" value="1">
            <button type="button" data-like-coin-action data-like-coin-liked="0" data-like-coin-type="topic" data-like-coin-id="1"><span>5</span></button></form></div>
            <div class="post-content"><p>hi</p></div></li></ul>
          <div class="reply-panel" id="reply"><form method="post" action="/reply"><input type="hidden" name="_csrf" value="abc"><input type="hidden" name="tid" value="1"><textarea name="content" placeholder="写点什么"></textarea><input type="checkbox" name="anon"></form></div></body></html>"""
        val d = Parser.doc(html, "https://www.gushi.in/topic/1")
        val u = Parser.currentUser(d)!!
        assertEquals(167L, u.id); assertEquals("HTFS", u.name); assertEquals(3, u.unread)
        val t = Parser.topic(html, 1)
        assertNotNull(t.replyForm)
        assertEquals("https://www.gushi.in/reply", t.replyForm!!.action)
        assertEquals("textarea", t.replyForm!!.fields.first { it.name == "content" }.kind)
        assertFalse(t.replyForm!!.fields.first { it.name == "anon" }.checked)
        val like = t.posts.first().like!!
        assertEquals("https://www.gushi.in/like_coin_toggle", like.formAction)
        assertEquals(5, like.count)
        assertTrue(like.fields.contains("_csrf" to "abc"))
    }

    @Test fun loginFormWithCaptcha() {
        val html = res("login.html")
        val d = Parser.doc(html, "https://www.gushi.in/login")
        assertTrue(Parser.isGuest(d)); assertNull(Parser.currentUser(d))
        val pw = d.select("form input[type=password]").first { el -> el.parents().none { it.tagName() == "template" } }
        val f = Parser.form(pw.parents().first { it.tagName() == "form" })
        assertEquals("https://www.gushi.in/login", f.action)
        assertEquals("post", f.method)
        assertEquals(listOf("_csrf", "username", "password"), f.fields.map { it.name })
        val cap = f.cap!!
        assertEquals("cap-token", cap.tokenField)
        assertEquals("https://www.gushi.in/cap/2773a7971a/", cap.endpoint)
        assertTrue(cap.scriptSrc, cap.scriptSrc.startsWith("https://www.gushi.in/app/assets/cap.js"))
        assertEquals("https://www.gushi.in/app/assets/cap_wasm_bg.wasm", cap.wasmUrl)
        // 页面模板拼出来不能带未替换的占位符
        val page = CapSolver.page(cap)
        assertFalse(page.contains("{{")); assertTrue(page.contains("data-cap-api-endpoint=\"https://www.gushi.in/cap/2773a7971a/\""))
    }

    @Test fun checkinPage() {
        val done = Parser.doc("""<html><body><div class="main-panel"><h2>每日签到</h2><p>今日已领取签到奖励</p><p>今日已获得 24 积分。明天领取可得 10～30 积分起，连签越长奖励越高。</p><b>连签 30 天</b></div></body></html>""", "https://www.gushi.in/user_level_checkin")
        assertEquals("获得 24 积分，连签 30 天", Parser.checkinSummary(done))
        val todo = Parser.doc("""<html><body><div class="main-panel"><form method="post" action="/user_level_checkin"><input type="hidden" name="_csrf" value="abc">
          <template data-user-review-form-captcha data-token-field="cap-token"><cap-widget data-cap-api-endpoint="/cap/2773a7971a/"></cap-widget><input type="hidden" name="tpl_only" value="1"></template>
          <button>领取今日签到奖励</button></form></div></body></html>""", "https://www.gushi.in/user_level_checkin")
        val f = Parser.form(todo.selectFirst("form")!!)
        assertEquals(listOf("_csrf"), f.fields.map { it.name })
        assertEquals("cap-token", f.cap!!.tokenField)
        assertEquals("https://www.gushi.in/user_level_checkin", f.action)
    }

    @Test fun noticesList() {
        val html = """<html><body><div class="main-panel"><div class="tabs"><a href="/user/167?tab=notifications">通知</a><a href="/mymsg">私信</a></div>
          <div class="notice-links"><a href="/topic/997">公告</a></div>
          <div class="list"><div class="row"><a href="/user/5">查看 bob 的个人主页</a> bob 回复了你的帖子 <a href="/topic/447?replyid=10594">插件</a><span data-performance-time="1">3分钟前</span></div>
          <div class="row"><a href="/user/6">查看 amy 的个人主页</a> amy 赞了你的回复 <a href="/topic/1436">查看主题</a></div></div>
          <ul class="pagination"><li class="active"><a>1</a></li><li><a href="?p=2">2</a></li></ul></div></body></html>"""
        val n = Parser.notices(html, "https://www.gushi.in/user/167?tab=notifications")
        println(n)
        assertEquals(2, n.size)
        assertEquals("https://www.gushi.in/topic/447?replyid=10594", n[0].link)
        assertEquals("3分钟前", n[0].time)
        assertTrue(n[0].text.startsWith("bob 回复了你的帖子"))
    }
}
