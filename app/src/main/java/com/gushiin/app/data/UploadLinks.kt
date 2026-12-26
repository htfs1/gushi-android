package com.gushiin.app.data

/** 2.2.4：上传成功后可以复制链接。网站对图片返回 url，对附件返回一段 Markdown，从里面取出链接 */
object UploadLinks {
    data class Item(val name: String, val url: String, val image: Boolean)

    /** 从上传返回的 Markdown（或 HTML）里取链接，补成完整地址；取不到返回 null */
    fun urlOf(md: String): String? {
        val raw = Regex("""\]\(\s*<?([^)\s>]+)>?(?:\s+"[^"]*")?\s*\)""").findAll(md).lastOrNull()?.groupValues?.get(1)
            ?: Regex("""(?:href|src)\s*=\s*["']([^"']+)["']""").find(md)?.groupValues?.get(1)
            ?: Regex("""https?://[^\s)<>"']+""").find(md)?.value
            ?: return null
        return abs(raw.trim())
    }

    fun abs(u: String): String = when {
        u.startsWith("http://") || u.startsWith("https://") -> u
        u.startsWith("//") -> "https:$u"
        u.startsWith("/") -> Parser.BASE + u
        else -> Parser.BASE + "/" + u
    }

    fun item(name: String, md: String, image: Boolean): Item? = urlOf(md)?.let { Item(name, it, image) }
}
