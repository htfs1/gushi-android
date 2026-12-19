package com.gushiin.app.ui

import android.content.Context
import android.util.Log
import android.widget.Toast
import com.gushiin.app.data.Api
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 打开 App 时自动签到。
 * - 一天只签一次：按北京时间记下当天已签（成功或网站说已签过），同一天再打开不再发请求
 * - 成功弹一个简短提示；失败只记日志，不打扰用户。失败后 20 分钟内不重试
 */
object AutoCheckin {
    private const val TAG = "AutoCheckin"
    private var running = false
    private var lastAttempt = 0L

    fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("Asia/Shanghai") }.format(Date())

    private fun key(userId: Long) = "checkin_day_$userId"

    fun doneToday(ctx: Context, userId: Long) = ctx.getSharedPreferences("app", 0).getString(key(userId), null) == today()

    fun maybeRun(ctx: Context, userId: Long) {
        val app = ctx.applicationContext
        if (doneToday(app, userId) || running) return
        val now = System.currentTimeMillis()
        if (now - lastAttempt < 20 * 60_000L) return
        running = true; lastAttempt = now
        val day = today()
        AppScope.scope.launch {
            try {
                com.gushiin.app.data.Diag.log("自动签到：开始（用户 id $userId）")
                when (val r = Api.checkin(app)) {
                    is Api.Checkin.Done -> {
                        mark(app, userId, day)
                        com.gushiin.app.data.Diag.log("自动签到：成功 · ${r.message}")
                        Toast.makeText(app, r.message, Toast.LENGTH_LONG).show()
                    }
                    Api.Checkin.Already -> { mark(app, userId, day); com.gushiin.app.data.Diag.log("自动签到：今天已签过") }
                    Api.Checkin.NotLoggedIn -> {
                        // 没读到登录状态不算一次尝试，登录好了马上可以再签
                        lastAttempt = 0L
                        com.gushiin.app.data.Diag.log("自动签到：签到页显示未登录，跳过")
                    }
                    is Api.Checkin.Failed -> { Log.w(TAG, "checkin failed: ${r.reason}"); com.gushiin.app.data.Diag.log("自动签到：失败 · ${r.reason}") }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "checkin error", e)
                com.gushiin.app.data.Diag.log("自动签到：出错 · ${e.javaClass.simpleName} ${e.message}")
            } finally {
                running = false
            }
        }
    }

    private fun mark(ctx: Context, userId: Long, day: String) {
        ctx.getSharedPreferences("app", 0).edit().putString(key(userId), day).apply()
    }
}
