package com.gushiin.app.data

import org.junit.Assert.*
import org.junit.Test

/**
 * 用登录后取到的真实页面（2026-11-09，账号 HTFS，已去掉 _csrf、API Key、邀请码）核对个人页解析。
 * 资源在 test/resources/live/。
 */
class PersonalLiveTest {
    private val B = "https://www.gushi.in"
    private fun res(n: String) = javaClass.classLoader!!.getResource("live/$n.html")!!.readText()
    private fun page(n: String, url: String) = Personal.parse(res(n), url)

    @Test fun pointsPage1() {
        val p = page("points1", "$B/user/167?tab=points_rewards_plus")
        assertTrue(p.recognized)
        assertTrue(p.problems.isEmpty())
        assertEquals("我的积分", p.title)
        assertEquals("632", p.stats.first { it.label == "当前积分" }.value)
        assertEquals(listOf("VIP 标识有效"), p.badges)
        // 兑换码表单
        val f = p.forms.single()
        assertTrue(f.action.endsWith("/points_redeem"))
        assertEquals("立即兑换", f.submitLabel)
        assertTrue(f.fields.any { it.name == "redeem_code" && it.kind == "text" })
        assertEquals("兑换积分", p.formInfo.single().first)
        // 积分记录：不是帖子列表
        assertTrue(p.topics.isEmpty())
        assertEquals(20, p.records.size)
        val r0 = p.records[0]
        assertEquals("2026-11-09 01:46", r0.time)
        assertEquals("每日签到（连续 30 天）", r0.action)
        assertEquals("+24", r0.amount)
        val r1 = p.records[1]
        assertEquals("发表回帖", r1.action)
        assertEquals("懒人促进计划之社区自动签到", r1.title)
        assertEquals("$B/topic/1436?replyid=10595", r1.link)
        assertTrue(p.records.all { it.amount != null && it.time.isNotEmpty() })
        assertTrue(p.records.any { it.negative })
        // 分页
        assertEquals(1, p.page); assertEquals(9, p.lastPage); assertTrue(p.hasNext)
        // 规则
        assertEquals(11, p.rules.size)
        assertEquals(Personal.Rule("发表主题", "增加 10 积分"), p.rules[0])
        assertTrue(p.rules.any { it.action == "下载附件" && it.negative })
        assertTrue(p.notes.any { it.contains("下载自己上传的附件不扣分") })
    }

    @Test fun pointsLaterPages() {
        val u = "$B/user/167?tab=points_rewards_plus"
        assertEquals("$u&p=2", Personal.pageUrl(u, 2))
        val p2 = page("points2", "$u&p=2")
        assertEquals(2, p2.page); assertEquals(20, p2.records.size); assertTrue(p2.hasNext)
        assertEquals("2026-11-04 19:23", p2.records[0].time)
        assertEquals("用户「SuperL0906」点赞了你的回帖", p2.records[0].action)
        assertEquals("+1", p2.records[0].amount)
        val p9 = page("points9", "$u&p=9")
        assertEquals(9, p9.page); assertEquals(17, p9.records.size); assertFalse(p9.hasNext)
        assertTrue(p9.recognized)
    }

    @Test fun walletTab() {
        val p = page("wallet", "$B/user/167?tab=point_gift")
        assertTrue(p.recognized)
        assertEquals("632", p.stats.first().value)
        assertEquals(10, p.records.size)
        assertEquals("+24", p.records[0].amount)
        assertEquals("每日签到（连续 30 天）", p.records[0].action)
        assertEquals(listOf("/user/167?tab=point_gift", "/point_gift_wallet"), p.filters.map { it.path })
        assertTrue(p.filters[0].active)
        assertNull(p.empty)
    }

    @Test fun walletPage() {
        val p = page("walletpage", "$B/point_gift_wallet")
        assertTrue(p.recognized)
        assertEquals("632", p.stats.first { it.label == "当前积分" }.value)
        assertEquals(Personal.Stat("近 1 分钟", "0", "次"), p.stats.first { it.label.startsWith("近") })
        assertEquals(20, p.records.size)
        assertEquals("系统积分变动", p.records[0].note)
        assertEquals("每日签到（连续 30 天）", p.records[0].action)
        assertEquals(9, p.lastPage); assertTrue(p.hasNext)
        assertEquals(listOf("确认转赠", "发出红包"), p.forms.map { it.submitLabel })
        assertEquals("积分转赠", p.formInfo[0].first)
        assertTrue(p.sections.any { it.first == "可领红包" })
        assertTrue(p.filters[1].active)
    }

    @Test fun activity() {
        val p = page("activity", "$B/user_level_activity")
        assertEquals(60, p.records.size)
        assertEquals("浏览了话题", p.records[0].action)
        assertEquals("明天会是什么行情呢", p.records[0].title)
        assertEquals("11月9日 周一", p.records[0].day)
        assertEquals(6, p.lastPage); assertTrue(p.hasNext)
        assertEquals(listOf("全部", "发主题", "回帖", "点赞", "浏览", "签到"), p.filters.map { it.label })
        assertEquals("共 321 条", p.recordsSub)
        assertTrue(p.sections.none { s -> s.second.any { it.startsWith("11月9日") } })
    }

    @Test fun jury() {
        val p = page("jury", "$B/report_jury")
        assertEquals("0", p.stats.first { it.label == "待我审议" }.value)
        assertEquals("6", p.stats.first { it.label == "累计表决" }.value)
        assertEquals(listOf("待我审议", "我已表决", "已结案"), p.filters.map { it.label })
        assertEquals("本届暂无待你审议的案件", p.empty)
    }

    @Test fun level() {
        val p = page("level", "$B/user_level")
        assertTrue(p.badges.any { it.contains("TL2") })
        assertEquals(Personal.Progress("来访天数", 75, "完成 45/60 · 还差 15", false), p.progress[0])
        assertTrue(p.progress.any { it.label == "浏览话题" && it.done })
        assertEquals("能力", p.tables.single().second[0][0])
    }
}
