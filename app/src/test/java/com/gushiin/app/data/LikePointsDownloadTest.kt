package com.gushiin.app.data

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** topic/2232：点赞积分、积分下载 */
class LikePointsDownloadTest {
    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()
    private fun like(topic: Boolean, my: Int? = 50) =
        LikeInfo("/like_coin", emptyList(), false, 3, false, false, isTopic = topic, myPoints = my)

    // ---------------------------------------------------------------- 点赞积分

    @Test fun rewardBadgeOnMainPost() {
        val t = Parser.topic(res("topic2232_guest.html"), 2232)
        val main = t.posts.first { it.isMain }
        assertEquals("+20", main.reward)
        assertEquals("红包奖励 +20 积分，股神归来", main.rewardTip)
    }

    @Test fun likeResultJson() {
        val r = LikePoints.parse("""{"ok":true,"message":"已打赏 5 积分","liked":true,"coined":true,"count":8}""")!!
        assertTrue(r.ok); assertEquals("已打赏 5 积分", r.message); assertEquals(true, r.liked); assertEquals(true, r.coined); assertEquals(8, r.count)
        val bad = LikePoints.parse("""{"ok":false,"message":"积分不足"}""")!!
        assertFalse(bad.ok); assertEquals("积分不足", bad.message)
        assertFalse(LikePoints.parse("""{"ok":true}""", httpOk = false)!!.ok)
        assertNull(LikePoints.parse("<html>"))
    }

    @Test fun beforeTextSaysWhatChanges() {
        val tip = LikePoints.before(like(true), 5, "sky168", 50, 2)
        assertEquals("你付出 5 积分，给 sky168", tip[0])
        assertEquals("你的积分：50 → 45", tip[1])
        assertEquals("按网站积分规则，主题被点赞，sky168 另得 2 积分", tip[2])
        assertTrue(tip.last().contains("不能取消"))
        val free = LikePoints.before(like(false), 0, "a", 50, null)
        assertEquals(listOf("直接点赞，不扣你的积分"), free)
    }

    @Test fun afterTextAndBalance() {
        assertEquals("已打赏 5 积分，你还剩 45 积分", LikePoints.after(null, 5, false, 50))
        assertEquals("网站说的，你还剩 45 积分", LikePoints.after(LikePoints.Result(true, "网站说的", true, true, 4), 5, false, 50))
        assertEquals("已点赞", LikePoints.after(null, 0, false, 50))
        assertEquals("已取消点赞", LikePoints.after(null, 0, true, 50))
        assertEquals(40, LikePoints.balance(like(true, 50), 10))
        assertNull(LikePoints.balance(like(true, null), 10))
    }

    @Test fun likedRewardFromRules() {
        val rules = listOf(Personal.Rule("主题被点赞", "增加 2 积分"), Personal.Rule("回帖被点赞", "不启用"))
        assertEquals(2, LikePoints.likedReward(rules, true))
        assertNull(LikePoints.likedReward(rules, false))
        assertNull(LikePoints.likedReward(emptyList(), true))
    }

    @Test fun gateNoticeMarksLike() {
        val h = """<ul><li class="post-item" id="post-1"><form action="/like_coin"><input type="hidden" name="_csrf" value="x">
            <button data-like-coin-action data-like-coin-type="topic" data-like-coin-my-points="88">赞</button></form></li></ul>
            <div data-like-coin-gate-notice>点赞后可见</div>"""
        val li = Parser.doc(h).selectFirst("li.post-item")!!
        val info = Parser.like(li)!!
        assertTrue(info.gate); assertEquals(88, info.myPoints); assertTrue(info.isTopic)
        assertFalse(Parser.like(Parser.doc(h.replace("data-like-coin-gate-notice", "x")).selectFirst("li.post-item")!!)!!.gate)
    }

    // ---------------------------------------------------------------- 积分下载

    @Test fun guestBoxIsLockedWithLoginLink() {
        val t = Parser.topic(res("topic2232_guest.html"), 2232)
        assertEquals(1, t.downloads.size)
        val b = t.downloads[0]
        assertEquals(2232L, b.topicId); assertEquals("盯盘精灵.rar 链接:", b.title); assertTrue(b.locked)
        assertNull(b.unlock)
        assertEquals("登录后购买下载", b.links.single().first)
        assertEquals("https://www.gushi.in/login", b.links.single().second)
    }

    private val locked = """<section class="download-resource download-resource-locked" data-download-topic-id="2149">
        <div class="download-resource-head"><span class="download-resource-badge">下载资源</span><strong class="download-resource-title">量化交易接口</strong></div>
        <form class="download-unlock-form" action="/download_unlock" data-download-unlock-url="/download/unlock/2149" data-download-price="1000" data-download-income="900" data-download-fee="100">
        <input type="hidden" name="_csrf" value="tok"><input type="hidden" name="topic_id" value="2149">
        <button type="submit">积分购买</button></form></section>"""

    @Test fun pricedUnlockForm() {
        val b = PointsDownload.boxes(Parser.doc(locked, "https://www.gushi.in/topic/2149")).single()
        val u = b.unlock!!
        assertEquals("https://www.gushi.in/download/unlock/2149", u.url)
        assertEquals(listOf("_csrf" to "tok", "topic_id" to "2149"), u.fields)
        assertEquals(1000, u.price); assertEquals(900, u.income); assertEquals(100, u.fee)
        assertEquals("积分购买", u.button)
        assertNull(u.passwordField)
        assertEquals("确认使用 1000 积分购买下载吗？作者预计到账 900 积分，手续费 100 积分。", PointsDownload.confirmText(u))
        assertTrue(PointsDownload.short(u, 999)); assertFalse(PointsDownload.short(u, 1000)); assertFalse(PointsDownload.short(u, null))
    }

    @Test fun actionFallbackAndPassword() {
        val h = locked.replace(" data-download-unlock-url=\"/download/unlock/2149\"", "").replace(" data-download-price=\"1000\" data-download-income=\"900\" data-download-fee=\"100\"", "")
            .replace("<button", "<input type=\"password\" name=\"download_password\"><button")
        val u = PointsDownload.boxes(Parser.doc(h, "https://www.gushi.in/topic/2149")).single().unlock!!
        assertEquals("https://www.gushi.in/download_unlock", u.url)
        assertNull(u.price); assertNull(PointsDownload.confirmText(u))
        assertEquals("download_password", u.passwordField)
        assertEquals("download_password" to "abc", PointsDownload.fields(u, "abc").last())
    }

    @Test fun unlockResponseShownAsIs() {
        assertEquals(PointsDownload.Result(true, "购买成功，已扣 1000 积分"), PointsDownload.result("""{"ok":true,"tip":"购买成功，已扣 1000 积分"}"""))
        assertEquals(PointsDownload.Result(true, "解锁成功"), PointsDownload.result("""{"ok":1}"""))
        assertEquals(PointsDownload.Result(false, "积分不足，当前 12 积分"), PointsDownload.result("""{"ok":false,"error":"积分不足，当前 12 积分"}"""))
        assertEquals(PointsDownload.Result(false, "操作失败"), PointsDownload.result("{}"))
        assertEquals(PointsDownload.Result(false, "请求失败，请稍后重试"), PointsDownload.result("<html>502</html>"))
    }

    @Test fun unlockedBoxHasDownloadLink() {
        val h = """<section class="download-resource" data-download-topic-id="2141"><strong class="download-resource-title">资料</strong>
            <a class="download-resource-action" href="/download/2141">立即下载</a></section>"""
        val b = PointsDownload.boxes(Parser.doc(h, "https://www.gushi.in/topic/2141")).single()
        assertFalse(b.locked); assertNull(b.unlock)
        assertEquals("立即下载" to "https://www.gushi.in/download/2141", b.links.single())
    }

    @Test fun sidebarBalance() {
        val h = """<div class="user-card"><div class="user-rank">韭菜 · 积分 1,234</div></div>"""
        assertEquals(1234, Parser.topic(h, 1).myPoints)
    }
}
