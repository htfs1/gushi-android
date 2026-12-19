package com.gushiin.app.data

import com.gushiin.app.ui.topConcepts
import com.gushiin.app.ui.vipCards
import com.gushiin.app.ui.vipTime
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import javax.crypto.KeyGenerator

/** 2.1.14：会员时间、量化选股筛选/帮我选股、个股资料、私信、记住密码 */
class V2114Test {
    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()

    // ------------------------------------------------------------------ 会员到期时间
    @Test fun expiryIsBeijingDateTimeLikeWeb() {
        // 用户截图里的原始值；网页同一账号显示「有效期 2026-11-18 01:04:19」
        assertEquals("2026-11-18 01:04:19", QuantTime.dateTime(1794935059))
        assertEquals("2026-11-18", QuantTime.date(1794935059))
        val now = 1794935059L * 1000 - 2 * 86400_000L - 3600_000L   // 还剩 2 天多
        assertEquals("2026-11-18 01:04:19（3天后到期）", QuantTime.expiryDisplay(1794935059, false, now))
        assertEquals("2026-11-18 01:04:19", QuantTime.expiryDisplay(1794935059, false, now - 30 * 86400_000L))
        assertEquals("2026-11-18 01:04:19（已过期）", QuantTime.expiryDisplay(1794935059, true, now))
        assertEquals("永久有效", QuantTime.expiryDisplay(null, false))
    }

    @Test fun meParsesSecondsAndOnlyVipShowsExpiry() {
        val vip = Quant.parseMe(JSONObject("""{"role":"vip","assigned_group":"vip","assigned_group_name":"VIP 会员",
            "username":"HTFS","is_guest":false,"expires_at":1794935059,"expired":false,"created_at":"1762000000",
            "watchlist":["000001","600519"],"capabilities":["view_vip_factor"],"trading_date":"2026-11-13"}"""))
        assertEquals(1794935059L, vip.expiresAt)
        assertEquals("VIP 会员", vip.roleName)
        assertTrue(vip.expiryText!!.startsWith("2026-11-18 01:04:19"))
        assertFalse(vip.expiryText!!.contains("1794935059"))
        assertEquals(listOf("000001", "600519"), vip.watchlist)
        assertEquals(1762000000L, vip.createdAt)
        val user = Quant.parseMe(JSONObject("""{"role":"user","username":"a","is_guest":false,"expires_at":null}"""))
        assertNull(user.expiryText)
    }

    // ------------------------------------------------------------------ 策略列表：字段、筛选、排序
    private val listJson = """{"trading_date":"2026-11-13","stock_count":3,"stock_list":[
        {"stock_code":"000001","stock_name":"平安银行","change_rate":1.2,"open_rise":0.5,"trade":11.2,"price":11.35,"turnover_rate":0.8,
         "market_value":220000000000,"entity_rate":0.7,"total_score":61,"block_names":["银行","金融科技"],"joined":0,"resonance":1,"create_time":1763000000},
        {"stock_code":"600519","stock_name":"贵州茅台","change_rate":-0.4,"open_rise":-0.1,"market_value":1800000000000,"total_score":80,
         "block_names":["白酒"],"joined":true,"theme_score":12.5,"speed_charge":3},
        {"stock_code":"300750","stock_name":"宁德时代","change_rate":3.1,"block_names":["锂电池","金融科技"],"ranking":"龙一"}]}"""

    @Test fun stockCardFieldsFromWeb() {
        val l = Quant.parseStocks(JSONObject(listJson))
        val a = l.stocks.first { it.code == "000001" }
        assertEquals(11.35, a.price!!, 1e-9); assertEquals(11.2, a.trade!!, 1e-9)
        assertEquals(0.8, a.turnoverRate!!, 1e-9); assertEquals(2.2e11, a.marketValue!!, 1.0)
        assertTrue(a.resonance); assertFalse(a.joined)
        val b = l.stocks.first { it.code == "600519" }
        assertTrue(b.joined); assertEquals(12.5, b.themeScore!!, 1e-9); assertEquals(3.0, b.speedCharge!!, 1e-9)
        assertEquals("龙一", l.stocks.first { it.code == "300750" }.ranking)
    }

    @Test fun filterAndSortLikeWebVisibleStocks() {
        val rows = Quant.parseStocks(JSONObject(listJson)).stocks
        assertEquals(listOf("300750", "000001", "600519"), filterStocks(rows, "", emptySet(), false, emptySet(), "change_rate:desc").map { it.code })
        assertEquals(listOf("600519", "000001", "300750"), filterStocks(rows, "", emptySet(), false, emptySet(), "total_score:desc").map { it.code })
        assertEquals(listOf("600519", "000001", "300750"), filterStocks(rows, "", emptySet(), false, emptySet(), "change_rate:asc").map { it.code })
        // 取不到字段的排最后
        assertEquals("300750", filterStocks(rows, "", emptySet(), false, emptySet(), "market_value:desc").last().code)
        assertEquals(listOf("600519"), filterStocks(rows, "茅台", emptySet(), false, emptySet(), "change_rate:desc").map { it.code })
        assertEquals(listOf("000001"), filterStocks(rows, "0000", emptySet(), false, emptySet(), "change_rate:desc").map { it.code })
        assertEquals(setOf("000001", "300750"), filterStocks(rows, "", setOf("金融科技"), false, emptySet(), "change_rate:desc").map { it.code }.toSet())
        // 仅看自选：接口的 joined 和本地自选表都算
        assertEquals(setOf("600519", "300750"), filterStocks(rows, "", emptySet(), true, setOf("300750"), "change_rate:desc").map { it.code }.toSet())
        assertEquals(listOf("000001", "600519", "300750"), filterStocks(rows, "", emptySet(), false, emptySet(), "", keepOrder = true).map { it.code })
    }

    @Test fun conceptChoicesCountedFromCurrentResult() {
        val rows = Quant.parseStocks(JSONObject(listJson)).stocks
        val t = topConcepts(rows)
        assertEquals("金融科技" to 2, t.first())
        assertEquals(4, t.size)   // 银行、金融科技、白酒、锂电池
    }

    // ------------------------------------------------------------------ 帮我选股
    @Test fun vipCardsOrderedLikeWeb() {
        val b = Quant.parseVip(JSONObject("""{"update_time":"2026-11-13 15:00",
            "strategy_list":[{"strategy_name":"趋势为王","hold_stock_code":"600519","hold_stock_name":"贵州茅台","create_time":"2026-11-13 09:31:00"},
                {"strategy_name":"稳健组合","recent":[{"code":"000001.SZ","name":"平安银行","create_time":"2026-11-12 10:00:00","change_pct":1.5}]}],
            "stock_pool":[{"name":"今日关注","stock_code":"300750","stock_name":"宁德时代","star":4,"content":"突破平台"},{"name":"持仓","stock_code":"1"}],
            "holdings":[{"stock_code":"002594","stock_name":"比亚迪","data_date":"2026-11-13","price_change_pct":2.0},
                {"stock_code":"601318","stock_name":"中国平安","data_date":"2026-11-12"}]}"""))
        val cards = vipCards(b, canSeeHoldings = false, tradingDate = "2026-11-13")
        assertEquals(listOf("稳健组合", "今日关注", "显眼包", "趋势为王"), cards.map { it.name })
        assertEquals("★★★★☆", cards[1].meta)
        assertEquals("突破平台", cards[1].note)
        // 没有 VIP 因子权限：显眼包只显示当天，且代码名称打码
        assertEquals(listOf("******"), cards[2].rows.map { it.code })
        assertEquals("短线不用看", cards[3].hint)
        assertEquals("持仓", cards[3].rows.single().tag)
        assertEquals(listOf("002594"), vipCards(b, true, "2026-11-13")[2].rows.map { it.code })
        assertEquals("11-13 09:31:00", vipTime("2026-11-13 09:31:00"))
    }

    // ------------------------------------------------------------------ 个股资料（东方财富公开接口的真实返回，2026-11-15 平安银行）
    @Test fun stockInfoThemesAndBasic() {
        val themes = StockInfo.parseThemes(JSONObject(res("stockinfo/themes.json")), "000001")
        assertEquals(30, themes.size)
        assertEquals("标准普尔", themes[0].name); assertEquals("BK0879", themes[0].boardCode)
        assertTrue(themes.first { it.name == "区块链" }.reason.startsWith("SAS 区块链平台"))
        assertThrows(IllegalStateException::class.java) { StockInfo.parseThemes(JSONObject(res("stockinfo/themes.json")), "600519") }
        val basic = StockInfo.parseBasic(JSONObject(res("stockinfo/basic.json")), "000001").associate { it.name to it.value }
        assertEquals("平安银行股份有限公司", basic["公司名称"])
        assertEquals("金融-银行-股份制与城商行", basic["所属行业"])
        assertEquals("1991-04-03", basic["上市日期"])
        assertEquals("谢永林", basic["董事长"]); assertEquals("周强", basic["董秘"])
    }

    @Test fun stockInfoNewsAndQa() {
        val news = StockInfo.parseNews(JSONObject(res("stockinfo/news.json")))
        assertEquals(10, news.size)
        assertEquals("2026-11-15 20:16:00", news[0].date)
        assertEquals("https://bank.eastmoney.com/a/202611153931483441.html", news[0].link)
        assertEquals("", StockInfo.publicNewsLink("https://evil.example.com/a.html"))
        assertEquals("", StockInfo.publicNewsLink("javascript:alert(1)"))
        val qa = StockInfo.parseQa(StockInfo.parseJsonp(res("stockinfo/qa.txt")), "000001")
        assertTrue(qa.isNotEmpty() && qa.size <= 15)
        assertTrue(qa.all { it.question.isNotBlank() && it.answer.isNotBlank() && !it.question.contains("<") })
        assertTrue(StockInfo.qaUrl("000001").contains("cb=chartInfoQa"))
    }

    // ------------------------------------------------------------------ 私信
    // 类名来自网站 plugins.css / plugins.js，文字来自登录后的「我的私信」页面
    private val inboxHtml = """<html><body>
        <a class="user-tab" href="/user/167?tab=mymsg">私信 <span class="mymsg-tab-badge">3</span></a>
        <div class="mymsg-list">
          <a class="mymsg-thread" href="/user/167?tab=mymsg&amp;peer=4"><span class="mymsg-thread-avatar"><img src="/avatar/4.png"></span>
            <span class="mymsg-thread-main"><span class="mymsg-thread-top"><strong class="mymsg-thread-name">niulai</strong>
            <span class="mymsg-thread-time">2026-11-14 10:30</span></span>
            <span class="mymsg-thread-preview">好的，已处理</span><span class="mymsg-thread-count">16 条</span></span>
            <span class="mymsg-badge">3</span></a>
          <a class="mymsg-thread" href="/user/167?tab=mymsg&amp;peer=88"><strong class="mymsg-thread-name">老张</strong>
            <span class="mymsg-thread-preview">收到</span><span class="mymsg-thread-count">2 条</span></a>
        </div></body></html>"""

    @Test fun pmInboxWithUnread() {
        val i = PrivateMsg.inbox(Parser.doc(inboxHtml, "https://www.gushi.in/user/167?tab=mymsg"))
        assertEquals(3, i.unreadTotal)
        assertEquals(listOf(4L, 88L), i.threads.map { it.peer })
        val t = i.threads[0]
        assertEquals("niulai", t.name); assertEquals("2026-11-14 10:30", t.time); assertEquals("好的，已处理", t.preview)
        assertEquals(16, t.count); assertEquals(3, t.unread)
        assertEquals("https://www.gushi.in/avatar/4.png", t.avatar)
        assertEquals(0, i.threads[1].unread)
        assertNotEquals(PrivateMsg.alertKey(t), PrivateMsg.alertKey(t.copy(unread = 4)))
    }

    private val convHtml = """<html><body><div class="mymsg-head"><a class="mymsg-head-name" href="/user/4">niulai</a></div>
        <div class="mymsg-stream" data-mymsg-stream>
          <div class="mymsg-day">2026-11-13</div>
          <div class="mymsg-msg me"><div class="mymsg-msg-head"><span class="mymsg-msg-name">HTFS</span><span>10:01</span>
            <span class="mymsg-read-status">已读</span></div><div class="mymsg-bubble"><p>请问怎么签到</p></div></div>
          <div class="mymsg-unread-divider"><span>以下为新消息</span></div>
          <div class="mymsg-msg" data-mymsg-first-unread><div class="mymsg-msg-head"><span class="mymsg-msg-name">niulai</span><span>10:30</span>
            <a href="/pmg?message=912">举报</a></div><div class="mymsg-bubble"><p>好的，已处理</p></div></div>
        </div>
        <form data-mymsg-form action="/user/167?tab=mymsg&amp;peer=4" method="post">
          <input type="hidden" name="_csrf" value="tok"><input type="hidden" name="peer" value="4">
          <textarea name="content" data-mymsg-max="2000" data-mymsg-min="1" placeholder="写私信"></textarea>
          <input type="file" name="image"><button type="submit">发送</button></form></body></html>"""

    @Test fun pmConversationJumpsToFirstUnread() {
        val c = PrivateMsg.conversation(Parser.doc(convHtml, "https://www.gushi.in/user/167?tab=mymsg&peer=4"), 4, "HTFS")
        assertEquals("niulai", c.peerName)
        assertEquals(4, c.items.size)
        assertEquals(2, c.startIndex)   // 分界线那一行
        val (mine, theirs) = c.messages
        assertTrue(mine.mine); assertEquals(true, mine.read); assertEquals("10:01", mine.time); assertEquals("请问怎么签到", mine.text)
        assertFalse(theirs.mine); assertEquals(912L, theirs.id); assertTrue(theirs.firstUnread)
        val f = c.form!!
        assertEquals("https://www.gushi.in/user/167?tab=mymsg&peer=4", f.action)
        assertEquals(2000, f.max); assertEquals(1, f.min)
        assertEquals(listOf("_csrf" to "tok", "peer" to "4", "content" to "你好"), PrivateMsg.sendFields(f, "你好"))
        assertEquals("私信内容不能为空", PrivateMsg.check("  ", f))
        assertNotNull(PrivateMsg.check("x".repeat(2001), f))
        assertNull(PrivateMsg.check("你好", f))
    }

    @Test fun pmAllReadStartsAtLatestAndDividerFromAttr() {
        val noDivider = convHtml.replace(Regex("<div class=\"mymsg-unread-divider\">.*?</div>", RegexOption.DOT_MATCHES_ALL), "")
        val c = PrivateMsg.conversation(Parser.doc(noDivider), 4, "HTFS")
        assertEquals(2, c.items.indexOfFirst { it is PrivateMsg.Item.UnreadDivider })  // 从 data-mymsg-first-unread 补出来
        val allRead = noDivider.replace(" data-mymsg-first-unread", "")
        val r = PrivateMsg.conversation(Parser.doc(allRead), 4, "HTFS")
        assertEquals(r.items.size - 1, r.startIndex)
        assertNull(PrivateMsg.conversation(Parser.doc("<div data-mymsg-stream></div>"), 4, null).form)
    }

    @Test fun routerOpensPm() {
        assertEquals(Router.Route.Pm(4), Router.route("https://www.gushi.in/user/167?tab=mymsg&peer=4", 167))
        assertEquals(Router.Route.Pm(null), Router.route("https://www.gushi.in/user/167?tab=mymsg", 167))
    }

    // ------------------------------------------------------------------ 记住密码：AES-GCM 加密往返（手机上密钥在 Keystore）
    @Test fun savedLoginSealRoundTrip() {
        val k = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val sealed = SavedLogin.sealWith(k, """{"u":"HTFS","p":"密码"}""".toByteArray())
        assertFalse(sealed.contains("HTFS"))
        assertEquals("""{"u":"HTFS","p":"密码"}""", String(SavedLogin.openWith(k, sealed)))
        val other = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        assertThrows(Exception::class.java) { SavedLogin.openWith(other, sealed) }
        // 两次加密 iv 不同
        assertNotEquals(sealed, SavedLogin.sealWith(k, """{"u":"HTFS","p":"密码"}""".toByteArray()))
    }
}
