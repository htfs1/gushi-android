package com.gushiin.app.data

import org.junit.Assert.*
import org.junit.Test

class PersonalTest {
    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()
    private val B = "https://www.gushi.in"

    private fun shell(main: String) = """<html><head><title>HTFS - 牛来股市社区</title></head><body><main class="wrap"><div class="forum-layout"><div class="forum-main"><div class="main-panel">
<div class="profile-toolbar"><div class="tab-bar"><a class="tab" href="/user/167?tab=topics">主题</a><a class="tab" href="/user/167?tab=replies">回帖</a><a class="tab" href="/user/167?tab=favorites">收藏</a><a class="tab" href="/user/167?tab=messages">私信</a><a class="tab active" href="/user/167?tab=points_rewards_plus">积分</a><a class="tab" href="/user/167?tab=notifications">通知</a><a class="tab" href="/user/167?tab=point_gift">钱包</a><a class="tab" href="/user/167?tab=settings">设置</a></div></div>
$main</div></div><aside class="sidebar"><div class="card"><h3>涨跌统计</h3><div>上涨 3000</div></div></aside></div></main></body></html>"""

    @Test fun walletPublicPageRealHtml() {
        val p = Personal.parse(res("site/user_wallet_tab_public.html"), "$B/user/167?tab=point_gift")
        assertTrue(p.stats.toString(), p.stats.any { it.value == "632" })
        // 用户页导航不再拼成一行文字
        assertTrue(p.sections.flatMap { it.second }.none { it.contains("主题回帖") || it == "主题" })
        assertEquals(listOf("VIP 标识有效"), p.badges)
        assertEquals(1, p.forms.size)
        assertTrue(p.forms[0].fields.any { it.name == "amount" })
        assertEquals("转赠", p.formInfo[0].first)
    }

    @Test fun pointsPage() {
        val html = shell("""
<div class="quant-vip-profile-status"><span class="quant-vip-badge">VIP</span><span>VIP 标识有效</span></div>
<div class="points-summary"><div class="stat"><span>当前积分</span><strong>632</strong></div><div class="stat"><span>累计获得</span><strong>820</strong></div></div>
<section class="redeem"><h3>兑换积分</h3><p>输入兑换码，积分会加入当前账户。每个兑换码只能使用一次。</p>
<form method="post" action="/points_redeem"><input type="hidden" name="_csrf" value="x"><input type="text" name="code" placeholder="兑换码"><button>兑换</button></form></section>
<h3>积分记录</h3>
<ul class="points-log">
<li><span class="act">每日签到</span><span class="num">+5</span><span>余额 632</span><time>2026-11-09 07:30</time></li>
<li><span class="act">发表回帖</span><a href="/topic/123">今天大盘怎么看</a><span class="num">+3</span><time>2026-11-08 21:10</time></li>
<li><span class="act">下载附件</span><span class="num">-1</span><time>2026-11-08 20:00</time></li>
</ul>
<nav class="pagination"><a href="?tab=points_rewards_plus&p=1">1</a><a href="?tab=points_rewards_plus&p=2">2</a><a href="?tab=points_rewards_plus&p=9">9</a><a href="?tab=points_rewards_plus&p=2">下一页</a></nav>
<div class="rules"><h3>积分规则</h3><dl><dt>发表主题</dt><dd>增加 10 积分</dd><dt>发送私信</dt><dd>不启用</dd><dt>下载附件</dt><dd>扣减 1 积分</dd><dt>主题被删除</dt><dd>扣减 12 积分</dd></dl><p>积分不足时无法下载附件。</p></div>
""")
        val p = Personal.parse(html, "$B/user/167?tab=points_rewards_plus")
        assertEquals(3, p.records.size)
        val r0 = p.records[0]
        assertEquals("每日签到", r0.action); assertEquals("+5", r0.amount); assertEquals("2026-11-09 07:30", r0.time); assertEquals("余额 632", r0.note)
        assertEquals("今天大盘怎么看", p.records[1].title); assertTrue(p.records[1].link!!.endsWith("/topic/123"))
        assertTrue(p.records[2].negative)
        assertEquals(4, p.rules.size); assertTrue(p.rules[0].positive); assertTrue(p.rules[1].off); assertTrue(p.rules[2].negative)
        assertTrue(p.notes.any { it.contains("积分不足") })
        assertEquals("632", p.stats.first { it.label == "当前积分" }.value)
        assertEquals(9, p.lastPage); assertTrue(p.hasNext)
        assertEquals("兑换积分", p.formInfo[0].first); assertTrue(p.formInfo[0].second.contains("兑换码"))
        assertEquals(listOf("VIP 标识有效"), p.badges)
        val all = p.sections.flatMap { listOf(it.first) + it.second }
        assertTrue(all.toString(), all.none { it.contains("涨跌统计") || it == "1" || it == "下一页" || it.contains("输入兑换码") })
        assertEquals("$B/user/167?tab=points_rewards_plus&p=3", Personal.pageUrl("$B/user/167?tab=points_rewards_plus&p=2", 3))
    }

    @Test fun activityGroupedByDay() {
        val html = shell("""<h2>我的动态</h2>
<div class="filters tabs"><a class="active" href="/user_level_activity">全部</a><a href="/user_level_activity?type=view">浏览</a><a href="/user_level_activity?type=reply">回帖</a></div>
<div class="day"><div class="day-head">11月9日 周一</div>
<div class="row"><span>浏览了话题</span><a href="/topic/9">暗盘怎么看</a><span>07:40</span></div>
<div class="row"><span>点赞了</span><a href="/topic/8">复盘 11.8</a><span>07:12</span></div></div>
<div class="day"><div class="day-head">11月8日 周日</div>
<div class="row"><span>发表了回帖</span><a href="/topic/7">题材库</a><span>22:01</span></div></div>""")
        val p = Personal.parse(html, "$B/user_level_activity")
        assertEquals(3, p.records.size)
        assertEquals("浏览了话题", p.records[0].action); assertEquals("暗盘怎么看", p.records[0].title)
        assertEquals("11月9日 周一", p.records[0].day); assertEquals("11月8日 周日", p.records[2].day)
        assertEquals(3, p.filters.size); assertTrue(p.filters[0].active)
    }

    @Test fun juryStatsAndLevelProgress() {
        val jury = Personal.parse(shell("""<h2>评审团</h2><div class="stats"><div><b>0</b><span>待我审议</span></div><div><b>3</b><span>我已投票</span></div><div><b>12</b><span>评审团成员</span></div></div>
<div class="tabs"><a class="active" href="/report_jury">待审议</a><a href="/report_jury?view=voted">已投票</a></div><p class="empty">暂无待审议的举报</p>"""), "$B/report_jury")
        assertEquals(listOf("待我审议", "我已投票", "评审团成员"), jury.stats.map { it.label })
        assertEquals("暂无待审议的举报", jury.empty)
        assertEquals(2, jury.filters.size)
        val lv = Personal.parse(shell("""<h2>我的等级</h2><div class="prog"><div><span>来访天数</span><span>75%</span><span>完成 45/60</span><span>还差 15</span></div><div><span>发帖数</span><span>100%</span><span>已达标</span></div></div>
<h3>等级能力</h3><table><tr><th>等级</th><th>发帖</th></tr><tr><td>TL0</td><td>不可</td></tr><tr><td>TL1</td><td>可以</td></tr></table>"""), "$B/user_level")
        assertEquals(2, lv.progress.size); assertEquals(75, lv.progress[0].pct); assertFalse(lv.progress[0].done); assertTrue(lv.progress[1].done)
        assertEquals(1, lv.tables.size); assertEquals(3, lv.tables[0].second.size)
    }

    @Test fun vipDedupeAndRouting() {
        assertEquals("VIP 标识有效", Personal.dedupeVip("VIPVIP 标识有效"))
        assertTrue(Personal.handles("/user/167?tab=points_rewards_plus"))
        assertTrue(Personal.handles("/report_jury"))
        assertTrue(Personal.handles("/user_level_activity"))
        assertFalse(Personal.handles("/user/167?tab=topics"))
        assertTrue(Router.route("https://www.gushi.in/user/167?tab=points_rewards_plus", 167) is Router.Route.SitePage)
    }
}
