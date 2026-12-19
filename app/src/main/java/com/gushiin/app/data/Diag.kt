package com.gushiin.app.data

import android.content.Context
import android.webkit.CookieManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 登录诊断日志：只记阶段、地址、状态码、页面标题、Cookie 的名字和长度。
 * 不记密码，不记任何 Cookie 的值，也不记 _csrf / 验证 token 的值。
 * 存在 SharedPreferences 里，App 重启后还在，「我的」页可以复制出来。
 */
object Diag {
    private const val MAX = 400
    private val lines = ArrayList<String>()
    private var prefs: android.content.SharedPreferences? = null
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)

    fun init(ctx: Context) {
        if (prefs != null) return
        val p = ctx.applicationContext.getSharedPreferences("diag", 0)
        prefs = p
        synchronized(lines) {
            lines.clear()
            p.getString("log", null)?.split('\n')?.filter { it.isNotEmpty() }?.let { lines.addAll(it.takeLast(MAX)) }
        }
    }

    fun log(msg: String) {
        val one = msg.replace('\n', ' ').take(600)
        synchronized(lines) {
            lines.add("[${fmt.format(Date())}] $one")
            while (lines.size > MAX) lines.removeAt(0)
            prefs?.edit()?.putString("log", lines.joinToString("\n"))?.apply()
        }
        android.util.Log.i("GushiDiag", one)
    }

    fun section(title: String) = log("===== $title =====")

    fun text(): String = synchronized(lines) { lines.joinToString("\n") }

    /** 复制出去的完整内容：环境信息 + 日志。没有密码，Cookie 只有名字和长度 */
    fun report(): String = buildString {
        append("牛来股市社区 App ").append(com.gushiin.app.BuildConfig.VERSION_NAME)
        append(" · Android ").append(android.os.Build.VERSION.RELEASE).append(" · ").append(android.os.Build.MODEL).append('\n')
        append("UA: ").append(Api.UA).append('\n')
        append("当前 Cookie（名字和长度）：").append(cookieNames()).append('\n')
        append("------\n").append(text().ifEmpty { "（还没有日志）" })
    }

    fun copy(ctx: Context) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("诊断日志", report()))
        android.widget.Toast.makeText(ctx, "诊断日志已复制，不含密码和 Cookie 值", android.widget.Toast.LENGTH_SHORT).show()
    }

    fun clear() = synchronized(lines) { lines.clear(); prefs?.edit()?.remove("log")?.apply() }

    /** 只给名字和值的长度，例如 bbs_csrf(64)，用来判断登录 Cookie 有没有、有几份 */
    fun cookieNames(url: String = Parser.BASE + "/"): String {
        val raw = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull() ?: return "（无）"
        val names = raw.split(';').map { it.trim() }.filter { it.isNotEmpty() }.map {
            val i = it.indexOf('=')
            if (i < 0) it else it.substring(0, i) + "(" + (it.length - i - 1) + ")"
        }
        return if (names.isEmpty()) "（无）" else names.joinToString(", ")
    }

    /** 页面摘要：标题 + 可见文字开头，去掉表单里的值 */
    fun pageSummary(d: org.jsoup.nodes.Document): String {
        val title = d.title().trim().ifEmpty { "（无标题）" }
        val body = d.body()?.clone()
        body?.select("script,style,template,noscript,input,textarea,select")?.remove()
        val text = body?.text()?.trim()?.take(120) ?: ""
        return "标题「$title」 内容开头「$text」"
    }
}
