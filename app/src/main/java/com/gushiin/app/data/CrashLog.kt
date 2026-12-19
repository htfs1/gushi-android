package com.gushiin.app.data

import android.content.Context
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 全局崩溃记录：没被捕获的异常先把堆栈同步写进本地，再交给系统原来的处理（系统照常结束进程）。
 * 下次启动时把堆栈补进诊断日志，并弹「上次闪退了」，可以一键复制。
 * 堆栈里不应该有密码和 Cookie；保险起见，类似 password=…、Cookie: … 的片段一律打码。
 */
object CrashLog {
    private const val FILE = "last_crash.txt"
    private const val PREF = "crash"
    @Volatile private var installed = false

    fun install(ctx: Context) {
        if (installed) return
        installed = true
        val app = ctx.applicationContext
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { record(app, t, e) }
            if (prev != null) prev.uncaughtException(t, e) else {
                android.os.Process.killProcess(android.os.Process.myPid()); System.exit(10)
            }
        }
    }

    /** 堆栈文字（已打码），单独拿出来便于测试 */
    fun format(t: Thread?, e: Throwable, now: Date = Date()): String {
        val sw = StringWriter()
        e.printStackTrace(PrintWriter(sw))
        val head = buildString {
            append("闪退时间：").append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(now)).append('\n')
            append("App ").append(runCatching { com.gushiin.app.BuildConfig.VERSION_NAME }.getOrDefault("?"))
            append(" · Android ").append(android.os.Build.VERSION.RELEASE ?: "?").append(" · ").append(android.os.Build.MODEL ?: "?").append('\n')
            append("线程：").append(t?.name ?: "?").append('\n')
        }
        return redact(head + sw.toString().take(60_000))
    }

    private val secretPairs = Regex("(?i)\\b(password|passwd|pwd|pass|cookie|set-cookie|token|cap-token|_csrf|csrf|session|sid|auth[a-z_]*)(\\s*[=:]\\s*)([^\\s&;,\"')]+)")

    fun redact(s: String): String = secretPairs.replace(s) { m -> m.groupValues[1] + m.groupValues[2] + "***" }

    private fun record(app: Context, t: Thread, e: Throwable) {
        val text = format(t, e)
        java.io.File(app.filesDir, FILE).writeText(text)
        app.getSharedPreferences(PREF, 0).edit().putBoolean("pending", true).commit()
    }

    /** 启动时调用：上次闪退的堆栈补进诊断日志，返回堆栈（没闪退过就是 null） */
    fun takePending(ctx: Context): String? {
        val p = ctx.applicationContext.getSharedPreferences(PREF, 0)
        if (!p.getBoolean("pending", false)) return null
        p.edit().putBoolean("pending", false).apply()
        val text = last(ctx) ?: return null
        Diag.section("上次闪退")
        text.lineSequence().filter { it.isNotBlank() }.take(80).forEach { Diag.log(it.trimEnd()) }
        return text
    }

    fun last(ctx: Context): String? =
        runCatching { java.io.File(ctx.applicationContext.filesDir, FILE).takeIf { it.exists() }?.readText() }.getOrNull()

    fun copy(ctx: Context, text: String) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("闪退堆栈", text))
        android.widget.Toast.makeText(ctx, "闪退堆栈已复制，不含密码和 Cookie 值", android.widget.Toast.LENGTH_SHORT).show()
    }
}
