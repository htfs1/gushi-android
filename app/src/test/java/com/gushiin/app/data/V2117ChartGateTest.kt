package com.gushiin.app.data

import com.gushiin.app.chart.*
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * 2.1.17：VIP 会员的个股日线还盖着「会员查看最新数据」。
 * 数据是 2026-11-16 用 HTFS 账号登录 i.gushi.in 后抓的日出东方 603366 chart-data（member-*），
 * 和同一时间未登录抓的（guest-*）。会员：access.daily_capital=true、capital_restricted_dates=[]；
 * 游客：daily_capital=false、受限 2026-11-02 ~ 11-13 共 10 天。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class V2117ChartGateTest {
    private fun res(p: String) = javaClass.classLoader!!.getResource("quant/r603366/$p")!!.readText()
    private val memberDaily get() = res("member-daily.json")
    private val guestDaily get() = res("guest-daily.json")
    private val memberMinute get() = res("member-minute.json")
    private val guestMinute get() = res("guest-minute.json")

    private fun me(guest: Boolean) = Quant.parseMe(JSONObject(
        if (guest) """{"username":"游客","group":"guest","role_name":"游客","is_guest":true,"capabilities":{}}"""
        else """{"username":"HTFS","group":"vip","role_name":"VIP会员","is_guest":false,"capabilities":{"vip":true}}"""))

    private lateinit var oldFetcher: (String, Array<out Pair<String, String?>>) -> Pair<Int, String>
    private lateinit var oldTencent: (String) -> JSONObject
    private lateinit var oldMe: suspend () -> QuantMe
    private lateinit var oldRelogin: suspend (Boolean) -> SavedLogin.QuantAuto

    /** 假的量化平台：登录前回游客数据，登录后回会员数据 */
    private val loggedIn = AtomicBoolean(false)
    private val logins = AtomicInteger(0)
    private val meCalls = AtomicInteger(0)
    private val chartCalls = AtomicInteger(0)

    @Before fun setUp() {
        oldFetcher = Quant.fetcher; oldTencent = Quant.tencentFetcher; oldMe = QuantGate.meFetcher; oldRelogin = QuantGate.relogin
        loggedIn.set(false); logins.set(0); meCalls.set(0); chartCalls.set(0)
        QuantGate.reset()
        Quant.fetcher = { action, params ->
            assertEquals("chart-data", action)
            chartCalls.incrementAndGet()
            val minute = params.any { it.first == "view" && it.second == "minute" }
            200 to when {
                loggedIn.get() && minute -> memberMinute
                loggedIn.get() -> memberDaily
                minute -> guestMinute
                else -> guestDaily
            }
        }
        // 测试不联网：腾讯取不到，只用本站数据
        Quant.tencentFetcher = { throw java.io.IOException("测试里不联网") }
        QuantGate.meFetcher = { meCalls.incrementAndGet(); me(!loggedIn.get()) }
        QuantGate.relogin = { _ ->
            logins.incrementAndGet(); Thread.sleep(50); loggedIn.set(true)
            SavedLogin.QuantAuto.Ok(me(false), SavedLogin.Source.COMMUNITY)
        }
    }

    @After fun tearDown() {
        Quant.fetcher = oldFetcher; Quant.tencentFetcher = oldTencent; QuantGate.meFetcher = oldMe; QuantGate.relogin = oldRelogin
        QuantGate.reset()
    }

    @Test fun memberPayloadDrawsNoMask() {
        val r = Quant.result(memberDaily)
        assertTrue(QuantGate.isMemberView(r))
        val d = ChartData.parseDaily(r)
        assertTrue(d.dailyCapital)
        assertTrue(d.capitalRestrictedDates.isEmpty())
        assertEquals(84, d.rows.size)
        assertEquals("2026-11-13", d.rows.last().date)
        assertNotNull(d.rows.last().capital)
        assertNull(DailyRenderer.maskRange(d, d.rows))
        val m = ChartData.parseMinute(Quant.result(memberMinute))
        assertTrue(m.minuteActiveVolume)
        assertNull(MinuteRenderer.maskRange(m))
    }

    @Test fun guestPayloadStillDrawsMask() {
        val r = Quant.result(guestDaily)
        assertFalse(QuantGate.isMemberView(r))
        val d = ChartData.parseDaily(r)
        assertFalse(d.dailyCapital)
        assertEquals(10, d.capitalRestrictedDates.size)
        val range = DailyRenderer.maskRange(d, d.rows)!!
        assertEquals("2026-11-02", d.rows[range.first].date)
        assertEquals("2026-11-13", d.rows[range.last].date)
        val m = ChartData.parseMinute(Quant.result(guestMinute))
        assertFalse(m.minuteActiveVolume)
        assertNotNull(MinuteRenderer.maskRange(m))
    }

    @Test fun guestSessionAutoLogsInAndRefetchesDaily() = runBlocking {
        val gen = QuantGate.generation.intValue
        val (_, d) = Quant.chartDaily("603366")
        assertEquals(1, logins.get())
        assertTrue(d.dailyCapital)
        assertNull(DailyRenderer.maskRange(d, d.rows))
        assertEquals(gen + 1, QuantGate.generation.intValue)
        // 调试文字不再带到界面上
        assertNull(d.directNote)
    }

    @Test fun guestSessionAutoLogsInAndRefetchesMinute() = runBlocking {
        val m = Quant.chartMinute("603366")
        assertEquals(1, logins.get())
        assertNull(MinuteRenderer.maskRange(m))
        assertNull(m.directNote)
    }

    @Test fun dailyAndMinuteTogetherLogInOnlyOnce() = runBlocking {
        coroutineScope {
            val a = async(kotlinx.coroutines.Dispatchers.IO) { Quant.chartDaily("603366").second }
            val b = async(kotlinx.coroutines.Dispatchers.IO) { Quant.chartMinute("603366") }
            val d = a.await(); val m = b.await()
            assertTrue(d.dailyCapital); assertTrue(m.minuteActiveVolume)
        }
        assertEquals(1, logins.get())
    }

    @Test fun memberSessionMakesNoExtraCalls() = runBlocking {
        loggedIn.set(true)
        Quant.chartDaily("603366")
        assertEquals(1, chartCalls.get())
        assertEquals(0, meCalls.get())
        assertEquals(0, logins.get())
    }

    @Test fun loggedInNonVipIsNotLoggedInAgain() = runBlocking {
        // 已登录但不是会员：me 不是游客，图表仍是受限数据 → 不提交登录，遮罩照常
        QuantGate.meFetcher = { meCalls.incrementAndGet(); me(false) }
        val (_, d) = Quant.chartDaily("603366")
        assertEquals(0, logins.get())
        assertEquals(1, chartCalls.get())
        assertNotNull(DailyRenderer.maskRange(d, d.rows))
    }

    @Test fun failedAutoLoginKeepsMaskAndSaysWhy() = runBlocking {
        QuantGate.relogin = { _ -> logins.incrementAndGet(); SavedLogin.QuantAuto.Failed(SavedLogin.QuantFail.REJECTED, "用户名或密码错误") }
        val (_, d) = Quant.chartDaily("603366")
        assertEquals(1, logins.get())
        assertFalse(d.dailyCapital)
        assertNotNull(DailyRenderer.maskRange(d, d.rows))
        assertTrue(QuantGate.note.value!!.contains("网站拒绝了保存的密码"))
    }

    @Test fun noRepeatedLoginRightAfterSuccess() = runBlocking {
        // 登录成功但网站仍回游客数据（比如 Cookie 没存上）：不会因为个股页重新加载而反复登录
        QuantGate.relogin = { _ -> logins.incrementAndGet(); SavedLogin.QuantAuto.Ok(me(false), SavedLogin.Source.COMMUNITY) }
        repeat(3) { Quant.chartDaily("603366") }
        assertEquals(1, logins.get())
    }

    @Test fun noSavedPasswordSkipsQuietly() = runBlocking {
        QuantGate.relogin = { _ -> SavedLogin.QuantAuto.Skipped("没有保存密码") }
        val (_, d) = Quant.chartDaily("603366")
        assertEquals(1, chartCalls.get())
        assertFalse(d.dailyCapital)
        assertNull(QuantGate.note.value)
    }

    /** 录下文字位置的假画布：字宽按一个汉字 = 字号 算（和真实字体接近） */
    private class TextGfx : Gfx {
        val texts = mutableListOf<Triple<String, Float, Float>>()   // 文字, x, 字宽
        override val width = 412f
        override val height = 800f
        override fun save() {}
        override fun restore() {}
        override fun clipRect(l: Float, t: Float, r: Float, b: Float) {}
        override fun setAlpha(a: Float) {}
        override fun fillRect(x: Float, y: Float, w: Float, h: Float, color: Int) {}
        override fun strokeRect(x: Float, y: Float, w: Float, h: Float, color: Int, width: Float) {}
        override fun polyline(points: List<Pt?>, color: Int, width: Float, dash: FloatArray?, dashOffset: Float, roundCap: Boolean) {}
        override fun fillPolygon(points: List<Pt>, color: Int) {}
        override fun strokePolygon(points: List<Pt>, color: Int, width: Float, dash: FloatArray?) {}
        override fun fillCircle(cx: Float, cy: Float, r: Float, color: Int) {}
        override fun strokeCircle(cx: Float, cy: Float, r: Float, color: Int, width: Float) {}
        override fun fillRoundRect(x: Float, y: Float, w: Float, h: Float, r: Float, color: Int) {}
        override fun strokeRoundRect(x: Float, y: Float, w: Float, h: Float, r: Float, color: Int, width: Float) {}
        override fun text(s: String, x: Float, y: Float, color: Int, size: Float, align: Align, bold: Boolean) {
            texts += Triple(s, x, measure(s, size, bold))
        }
        override fun measure(s: String, size: Float, bold: Boolean): Float = s.sumOf { if (it.code > 0x2e80) 1.0 else 0.6 }.toFloat() * size
        override fun image(kind: Marker, x: Float, y: Float, w: Float, h: Float) {}
    }

    @Test fun superPowerLabelFitsInsideCanvas() {
        // 11-12 是「超强资金」（powerLevel=5），倒数第二根，和用户截图一样贴着右边
        val d = ChartData.parseDaily(Quant.result(memberDaily))
        val rows = d.rows.let { r -> val vp = DailyViewport.initial(r); r.subList(vp.start, vp.end + 1) }
        for (w in listOf(320f, 360f, 412f)) {
            val g = TextGfx()
            val layout = DailyLayout.of(w, true)
            DailyRenderer.draw(g, d, rows, layout, dark = true)
            val labels = g.texts.filter { it.first == "超强资金" }
            assertTrue("宽 $w 没画出超强资金", labels.isNotEmpty())
            for ((_, x, tw) in labels) assertTrue("宽 $w：超强资金 x=$x 宽=$tw 超出画布", x >= 0f && x + tw <= layout.width)
            // 全部小旗文字都在画布里
            for ((s, x, tw) in g.texts.filter { it.first == "强资金" }) assertTrue("$s 越界", x + tw <= layout.width)
        }
    }

    @Test fun labelXOnlyMovesWhenItWouldOverflow() {
        assertEquals(100f, DailyRenderer.labelX(100f, 40f, 360f), 0f)
        assertEquals(360f - 2f - 48f, DailyRenderer.labelX(330f, 48f, 360f), 0.001f)
        assertEquals(0f, DailyRenderer.labelX(10f, 500f, 360f), 0f)
    }
}
