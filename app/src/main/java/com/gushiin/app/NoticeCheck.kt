package com.gushiin.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.gushiin.app.data.PrivateMsg
import com.gushiin.app.data.Api
import com.gushiin.app.data.Diag
import com.gushiin.app.data.NoticeAlerts
import com.gushiin.app.ui.Session
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit

/**
 * 网站有新通知时弹安卓系统通知。
 * 后台：WorkManager 周期任务（最短 15 分钟）；前台：MainActivity 在可见时每分钟查一次。
 * 只读 GET /ucm_notifications，不标已读。弹过的记在本机，不重复弹。
 * 刚打开开关（或换了账号）时先把当时已有的未读记为「已弹」，只弹之后新来的。
 */
object NoticeCheck {
    const val CHANNEL = "site_notices"
    private const val WORK = "site_notice_poll"
    private const val GROUP = "com.gushiin.app.NOTICES"
    private const val SUMMARY_ID = 0x5151
    private val lock = Mutex()

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("notice_alerts", 0)
    fun enabled(ctx: Context) = prefs(ctx).getBoolean("enabled", false)
    fun interval(ctx: Context) = NoticeAlerts.clampInterval(prefs(ctx).getInt("interval", NoticeAlerts.MIN_INTERVAL))

    fun setEnabled(ctx: Context, on: Boolean) {
        // 重新打开时重新建基线：关着期间攒下的旧通知不一口气全弹出来
        prefs(ctx).edit().putBoolean("enabled", on).apply { if (on) putBoolean("baseline", false) }.apply()
        Diag.log("系统通知：" + if (on) "已开启，每 ${interval(ctx)} 分钟后台查一次" else "已关闭")
        schedule(ctx)
    }

    fun setInterval(ctx: Context, m: Int) {
        prefs(ctx).edit().putInt("interval", NoticeAlerts.clampInterval(m)).apply()
        schedule(ctx)
    }

    /** 按开关和间隔安排或取消后台任务。App 启动时也调一次，间隔不变时 UPDATE 不会打乱已有的周期 */
    fun schedule(ctx: Context) {
        val wm = runCatching { WorkManager.getInstance(ctx.applicationContext) }.getOrNull() ?: return
        if (!enabled(ctx)) { wm.cancelUniqueWork(WORK); return }
        val req = PeriodicWorkRequestBuilder<NoticeWorker>(interval(ctx).toLong(), TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    fun canPost(ctx: Context) = NotificationManagerCompat.from(ctx).areNotificationsEnabled()

    /** 查一次，返回这次弹了几条 */
    suspend fun run(ctx: Context, source: String): Int = lock.withLock {
        val app = ctx.applicationContext
        if (!enabled(app)) return 0
        Api.init(app)
        val n = runNotices(app, source)
        n + runCatching { runPm(app, source) }.getOrElse { Diag.log("私信通知（$source）查询失败：${it.message}"); 0 }
    }

    /**
     * 2.1.14 私信：读「我的私信」会话列表，有未读的会话按「对方 + 条数 + 未读数 + 预览」记一个键。
     * 和网站通知一样：第一次只建基线不弹，之后键变了才弹；只读页面，不会把私信标成已读。
     */
    private suspend fun runPm(app: Context, source: String): Int {
        val p = prefs(app)
        val uid = Session.user.value?.id ?: p.getLong("uid", 0L)
        if (uid <= 0) return 0
        val inbox = PrivateMsg.loadInbox(uid)
        com.gushiin.app.ui.PmState.unread.intValue = inbox.unreadTotal
        val keys = inbox.threads.filter { it.unread > 0 }.associateBy { PrivateMsg.alertKey(it) }
        val seen = NoticeAlerts.decodeSeen(p.getString("pm_seen", null))
        if (!p.getBoolean("pm_baseline", false) || p.getLong("pm_uid", 0L) != uid) {
            p.edit().putString("pm_seen", NoticeAlerts.encodeSeen(NoticeAlerts.remember(emptyList(), keys.keys.toList())))
                .putBoolean("pm_baseline", true).putLong("pm_uid", uid).apply()
            Diag.log("私信通知（$source）：建立基线，现有 ${keys.size} 个未读会话不弹")
            return 0
        }
        val fresh = keys.filterKeys { it !in seen }
        if (fresh.isEmpty()) return 0
        p.edit().putString("pm_seen", NoticeAlerts.encodeSeen(NoticeAlerts.remember(seen, fresh.keys.toList()))).apply()
        val ok = canPost(app)
        Diag.log("私信通知（$source）：新私信 ${fresh.size} 个会话" + if (ok) "，已弹出" else "，但没有通知权限，没弹")
        if (!ok) return 0
        ensureChannel(app)
        try {
            fresh.values.take(5).forEach { t ->
                val n = NotificationCompat.Builder(app, CHANNEL)
                    .setSmallIcon(R.drawable.ic_stat_notice)
                    .setContentTitle("${t.name} 发来私信" + if (t.unread > 1) "（${t.unread} 条未读）" else "")
                    .setContentText(t.preview.ifBlank { "点开查看" })
                    .setStyle(NotificationCompat.BigTextStyle().bigText(t.preview.ifBlank { "点开查看" }))
                    .setSubText(t.time.ifBlank { null })
                    .setAutoCancel(true).setGroup(GROUP).setCategory(NotificationCompat.CATEGORY_MESSAGE)
                    .setContentIntent(open(app, Api.BASE + "/user/$uid?tab=mymsg&peer=${t.peer}", ("pm" + t.peer).hashCode()))
                    .build()
                NotificationManagerCompat.from(app).notify("pm:${t.peer}", 2, n)
            }
        } catch (e: SecurityException) { Diag.log("私信通知：没有通知权限（${e.message}）") }
        return fresh.size.coerceAtMost(5)
    }

    private suspend fun runNotices(app: Context, source: String): Int {
        val body = runCatching { Api.json("/ucm_notifications", "/") }.getOrElse {
            Diag.log("系统通知（$source）查询失败：${it.message}"); return 0
        }
        val feed = NoticeAlerts.parse(body)
        if (!feed.ok) { Diag.log("系统通知（$source）：接口没有返回 ok，可能未登录"); return 0 }
        val p = prefs(app)
        val uid = Session.user.value?.id ?: p.getLong("uid", 0L)
        val seen = NoticeAlerts.decodeSeen(p.getString("seen", null))
        val sameUser = p.getLong("uid", 0L) == uid
        if (!p.getBoolean("baseline", false) || !sameUser) {
            p.edit().putString("seen", NoticeAlerts.encodeSeen(NoticeAlerts.remember(if (sameUser) seen else emptyList(), feed.items.map { it.key })))
                .putBoolean("baseline", true).putLong("uid", uid).apply()
            Diag.log("系统通知（$source）：建立基线，现有 ${feed.items.size} 条未读不弹，之后新来的才弹")
            return 0
        }
        val fresh = NoticeAlerts.fresh(feed, seen)
        if (fresh.isEmpty()) return 0
        // 先记下再弹：就算没有通知权限，之后打开权限也不会把旧的一口气弹出来
        p.edit().putString("seen", NoticeAlerts.encodeSeen(NoticeAlerts.remember(seen, fresh.map { it.key }))).apply()
        val ok = canPost(app)
        Diag.log("系统通知（$source）：新通知 ${fresh.size} 条" + if (ok) "，已弹出" else "，但没有通知权限，没弹")
        if (ok) post(app, fresh, feed.total, uid.takeIf { it > 0 })
        return if (ok) fresh.size else 0
    }

    private fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL) != null) return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "网站通知", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "牛来股市社区有新的回复、点赞、私信等通知时提醒"
        })
    }

    private fun open(ctx: Context, url: String, req: Int): PendingIntent {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(url), ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(ctx, req, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun post(ctx: Context, items: List<NoticeAlerts.Item>, total: Int, uid: Long?) {
        ensureChannel(ctx)
        val nm = NotificationManagerCompat.from(ctx)
        val shown = items.take(8)
        try {
            shown.forEach { it ->
                val n = NotificationCompat.Builder(ctx, CHANNEL)
                    .setSmallIcon(R.drawable.ic_stat_notice)
                    .setContentTitle(NoticeAlerts.titleOf(it))
                    .setContentText(it.text)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(it.text))
                    .setSubText(it.time.ifBlank { null })
                    .setAutoCancel(true)
                    .setGroup(GROUP)
                    .setCategory(NotificationCompat.CATEGORY_SOCIAL)
                    .setContentIntent(open(ctx, NoticeAlerts.linkOf(it, uid), it.key.hashCode()))
                    .build()
                nm.notify(it.key, 1, n)
            }
            if (shown.size > 1) {
                val style = NotificationCompat.InboxStyle().setSummaryText("$total 条未读")
                shown.forEach { style.addLine(NoticeAlerts.titleOf(it) + "：" + it.text) }
                val all = Api.BASE + (if (uid != null) "/user/$uid?tab=notifications" else "/")
                nm.notify(SUMMARY_ID, NotificationCompat.Builder(ctx, CHANNEL)
                    .setSmallIcon(R.drawable.ic_stat_notice)
                    .setContentTitle("牛来股市社区")
                    .setContentText("${shown.size} 条新通知")
                    .setStyle(style).setGroup(GROUP).setGroupSummary(true).setAutoCancel(true)
                    .setContentIntent(open(ctx, all, SUMMARY_ID))
                    .build())
            }
        } catch (e: SecurityException) {
            Diag.log("系统通知：没有通知权限（${e.message}）")
        }
    }
}

class NoticeWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        runCatching { NoticeCheck.run(applicationContext, "后台") }.onFailure { Diag.log("系统通知（后台）出错：${it.message}") }
        return Result.success()
    }
}
