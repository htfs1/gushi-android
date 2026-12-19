package com.gushiin.app.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns

data class PickedFile(val bytes: ByteArray, val name: String, val mime: String)

/** 把相册 / 文件选择器给的 Uri 读成字节，先查大小，超过上限直接报错，不白白上传 */
object Uploads {
    const val CHAT_IMAGE_MAX = 10L * 1024 * 1024
    /** 相册原图读进来的上限，读进来以后再按聊天室的要求转 */
    const val CHAT_IMAGE_SOURCE_MAX = 40L * 1024 * 1024

    /**
     * 聊天室图片：网站只收 jpeg/png/webp、5MB 以内（plugins.js 里写死的）。
     * 符合就原样传；GIF、HEIC 这类格式或超过 5MB 的，解码后转成 JPEG，必要时缩小，压到 5MB 以内。
     */
    fun chatImage(ctx: Context, uri: Uri): PickedFile {
        val f = read(ctx, uri, CHAT_IMAGE_SOURCE_MAX)
        if (f.mime.lowercase() in ChatSend.IMAGE_TYPES && f.bytes.size <= ChatSend.IMAGE_MAX) return f
        val bmp = android.graphics.BitmapFactory.decodeByteArray(f.bytes, 0, f.bytes.size)
            ?: throw ApiException("这张图片的格式聊天室不支持，只能发 JPG、PNG、WebP")
        var b = bmp
        val maxSide = 4096
        if (maxOf(b.width, b.height) > maxSide) {
            val k = maxSide.toFloat() / maxOf(b.width, b.height)
            b = android.graphics.Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true)
        }
        var q = 90
        while (true) {
            val out = java.io.ByteArrayOutputStream()
            b.compress(android.graphics.Bitmap.CompressFormat.JPEG, q, out)
            if (out.size() <= ChatSend.IMAGE_MAX) return PickedFile(out.toByteArray(), f.name.substringBeforeLast('.') + ".jpg", "image/jpeg")
            if (q > 60) q -= 10 else {
                if (maxOf(b.width, b.height) < 800) throw ApiException("图片压不到 5MB 以内，聊天室发不了")
                b = android.graphics.Bitmap.createScaledBitmap(b, (b.width * 0.75f).toInt(), (b.height * 0.75f).toInt(), true)
                q = 85
            }
        }
    }
    const val MB = 1024L * 1024

    fun sizeText(bytes: Long): String = when {
        bytes >= MB -> String.format(java.util.Locale.US, "%.1fMB", bytes / MB.toDouble())
        bytes >= 1024 -> "${bytes / 1024}KB"
        else -> "${bytes}B"
    }

    fun checkSize(size: Long, max: Long) {
        if (size > max) throw ApiException("文件 ${sizeText(size)}，超过了 ${sizeText(max)} 的上限")
    }

    fun read(ctx: Context, uri: Uri, max: Long): PickedFile {
        val cr = ctx.contentResolver
        var name = "file"
        var size = -1L
        runCatching {
            cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getString(0)?.let { name = it }
                    if (!c.isNull(1)) size = c.getLong(1)
                }
            }
        }
        if (size >= 0) checkSize(size, max)
        val mime = cr.getType(uri) ?: guessMime(name)
        val bytes = cr.openInputStream(uri)?.use { it.readBytes() } ?: throw ApiException("读不到这个文件")
        checkSize(bytes.size.toLong(), max)
        if (!name.contains('.')) name += extFor(mime)
        return PickedFile(bytes, name, mime)
    }

    fun guessMime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "pdf" -> "application/pdf"
        "zip" -> "application/zip"
        "txt" -> "text/plain"
        else -> "application/octet-stream"
    }

    fun extFor(mime: String): String = when (mime) {
        "image/jpeg" -> ".jpg"
        "image/png" -> ".png"
        "image/gif" -> ".gif"
        "image/webp" -> ".webp"
        else -> ""
    }
}
