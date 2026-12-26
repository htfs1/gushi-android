package com.gushiin.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONObject
import java.io.File

/**
 * 2.2.3：帖子附件 / 下载资源。
 * - 免费附件：App 内用登录 Cookie 直接下载，存到手机的「下载/牛来股市」目录（Android 10 以上走 MediaStore，不用存储权限）。
 * - 要积分的下载资源（积分购买）在 PointsDownload 里。
 */
object Download {

    suspend fun headSize(url: String): Long? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url(url).head().header("Referer", Api.BASE + "/").build()
            Api.client.newCall(req).execute().use { r ->
                if (!r.isSuccessful) null else r.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0 }
            }
        }.getOrNull()
    }

    fun sizeText(n: Long): String = when {
        n >= 1024L * 1024 * 1024 -> String.format("%.1f GB", n / 1024.0 / 1024 / 1024)
        n >= 1024L * 1024 -> String.format("%.1f MB", n / 1024.0 / 1024)
        n >= 1024 -> String.format("%.1f KB", n / 1024.0)
        else -> "$n B"
    }

    /** Content-Disposition 里的文件名（filename*=UTF-8'' 优先） */
    fun dispositionName(h: String?): String? {
        if (h.isNullOrBlank()) return null
        Regex("filename\\*\\s*=\\s*(?:UTF-8|utf-8)''([^;]+)").find(h)?.let {
            return runCatching { java.net.URLDecoder.decode(it.groupValues[1].trim().trim('"'), "UTF-8") }.getOrNull()
        }
        return Regex("filename\\s*=\\s*\"?([^\";]+)\"?").find(h)?.groupValues?.get(1)?.trim()?.ifBlank { null }
    }

    /** 文件名里去掉不能用的字符 */
    fun safeName(n: String): String = n.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), "_").trim().take(120).ifBlank { "附件" }

    data class Saved(val ok: Boolean, val where: String, val error: String? = null)

    const val DIR = "牛来股市"

    /** 下载到手机。网站回 HTML（比如要登录、没权限）时不当文件存，原样取页面上的提示 */
    suspend fun save(ctx: android.content.Context, url: String, fallbackName: String?, referer: String): Saved = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url(url).header("Referer", referer).build()
            Api.client.newCall(req).execute().use { r ->
                val type = r.header("Content-Type") ?: ""
                val body = r.body ?: return@use Saved(false, "", "下载失败：网站没有返回内容")
                if (!r.isSuccessful || (type.startsWith("text/html") && r.header("Content-Disposition") == null)) {
                    val txt = runCatching { body.string() }.getOrDefault("")
                    val msg = runCatching { JSONObject(txt.trim()).let { it.optString("error").ifBlank { it.optString("message") } } }.getOrNull()?.ifBlank { null }
                        ?: org.jsoup.Jsoup.parse(txt).let { d -> d.selectFirst(".flash, .alert, .error, .notice, main p, h1")?.text() }?.ifBlank { null }
                    return@use Saved(false, "", msg ?: "下载失败（HTTP ${r.code}）")
                }
                val name = safeName(dispositionName(r.header("Content-Disposition")) ?: fallbackName ?: url.substringAfterLast('/').substringBefore('?'))
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    val cv = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
                        put(android.provider.MediaStore.MediaColumns.MIME_TYPE, type.substringBefore(';').ifBlank { "application/octet-stream" })
                        put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS + "/" + DIR)
                        put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                    val res = ctx.contentResolver
                    val uri = res.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
                        ?: return@use Saved(false, "", "保存失败：系统不让写入「下载」目录")
                    res.openOutputStream(uri)?.use { o -> body.byteStream().copyTo(o) }
                    cv.clear(); cv.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0)
                    res.update(uri, cv, null, null)
                    // 系统重名时会自己改名，取回实际的名字
                    val real = res.query(uri, arrayOf(android.provider.MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    } ?: name
                    Saved(true, "下载/$DIR/$real")
                } else {
                    // Android 9 以下没有 MediaStore.Downloads，存到 App 自己的下载目录，不用权限
                    val dir = File(ctx.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS), DIR).apply { mkdirs() }
                    var f = File(dir, name); var i = 1
                    while (f.exists()) { f = File(dir, name.substringBeforeLast('.') + "($i)" + (if ('.' in name) "." + name.substringAfterLast('.') else "")); i++ }
                    f.outputStream().use { o -> body.byteStream().copyTo(o) }
                    Saved(true, f.absolutePath)
                }
            }
        }.getOrElse { Saved(false, "", "下载失败：${it.message ?: it.javaClass.simpleName}") }
    }
}
