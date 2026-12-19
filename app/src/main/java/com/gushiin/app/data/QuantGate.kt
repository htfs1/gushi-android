package com.gushiin.app.data

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.*
import org.json.JSONObject

/**
 * 量化平台的登录闸门（2.1.17）。
 *
 * 个股页的 chart-data 以前直接取，量化平台的会话不在时（没登录过、会话没了、还没走量化选股页的自动登录），
 * 网站按游客回数据：access.daily_capital=false，capital_restricted_dates 是最近 10 个交易日，App 照网页画「会员查看最新数据」遮罩。
 * 现在：拿到的数据不是会员视角时，先问一次 me；是游客就用保存的密码在后台登录，登录成功后重新取一次。
 * 日线、分时和量化选股页可能同时要登录：同一时间只提交一次，其余的等这一次的结果（不用锁：等的一方被取消不会卡住别人）。
 * 登录最多等 60 秒。自动登录成功后 2 分钟内不会因为图表还是游客数据再登一次，免得反复提交。
 */
object QuantGate {
    private const val LOGIN_TIMEOUT_MS = 60_000L
    private const val RELOGIN_GAP_MS = 120_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private var inflight: Deferred<SavedLogin.QuantAuto>? = null
    @Volatile private var lastOkAt = 0L

    /** 每次量化平台登录成功（自动或手动）加一；个股页拿它做 key，登录后图表自动重新加载 */
    val generation = mutableIntStateOf(0)

    /** 最近一次自动登录失败的原因，显示在个股图下面；登录成功后清空 */
    val note = mutableStateOf<String?>(null)

    /** 测试里替换 */
    @Volatile internal var meFetcher: suspend () -> QuantMe = { Quant.me() }
    @Volatile internal var relogin: suspend (Boolean) -> SavedLogin.QuantAuto = { force ->
        val c = Api.appCtx
        if (c == null) SavedLogin.QuantAuto.Skipped("App 还没初始化") else SavedLogin.reloginQuant(c, force)
    }
    @Volatile internal var now: () -> Long = { System.currentTimeMillis() }

    /** chart-data 的 access：会员（或买了相应权限）能看最新资金数据 */
    fun isMemberView(r: JSONObject): Boolean {
        val a = r.optJSONObject("access") ?: return false
        return a.opt("daily_capital") == true || a.opt("minute_funds") == true || a.opt("minute_active_volume") == true
    }

    /** 量化平台登录成功（任何入口）后调用 */
    fun loggedIn() {
        note.value = null
        generation.intValue++
    }

    /** 测试之间清场：取消正在进行的登录，清掉状态 */
    fun reset() {
        synchronized(lock) { inflight?.cancel(); inflight = null }
        lastOkAt = 0L; note.value = null
    }

    /** 自动登录一次；已有一次在进行就等它的结果。成功时 generation 加一 */
    suspend fun autoLogin(force: Boolean): SavedLogin.QuantAuto {
        val d = synchronized(lock) {
            inflight?.takeIf { it.isActive } ?: scope.async { doLogin(force) }.also { inflight = it }
        }
        return d.await()
    }

    private suspend fun doLogin(force: Boolean): SavedLogin.QuantAuto {
        val r = withTimeoutOrNull(LOGIN_TIMEOUT_MS) { relogin(force) }
            ?: SavedLogin.QuantAuto.Failed(SavedLogin.QuantFail.NETWORK, "登录超过 60 秒没有结果")
        withContext(NonCancellable) {
            when (r) {
                is SavedLogin.QuantAuto.Ok -> { lastOkAt = now(); loggedIn() }
                is SavedLogin.QuantAuto.Failed -> note.value = r.text
                is SavedLogin.QuantAuto.Skipped -> {}
            }
        }
        return r
    }

    /**
     * 会员才看得到的数据：先取；不是会员视角，且量化平台确实没登录，就自动登录后再取一次。
     * 已登录但不是会员的账号不会反复登录（me 显示已登录就停）。
     */
    suspend fun read(fetch: suspend () -> JSONObject): JSONObject {
        val gen = generation.intValue
        val first = fetch()
        if (isMemberView(first)) return first
        if (generation.intValue != gen) return fetch()          // 取的时候别处刚登好
        if (now() - lastOkAt < RELOGIN_GAP_MS) return first      // 刚自动登录过，不再反复提交
        val me = runCatching { meFetcher() }.getOrNull() ?: return first
        if (!me.isGuest) return first
        Diag.log("个股图：量化平台未登录，图表是游客数据，先自动登录")
        val ok = autoLogin(force = false) is SavedLogin.QuantAuto.Ok
        if (!ok && generation.intValue == gen) return first
        val second = fetch()
        Diag.log("个股图：登录后重新取图表，" + if (isMemberView(second)) "已是会员数据" else "仍不是会员数据")
        return second
    }
}
