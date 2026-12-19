package com.gushiin.app.data

import okhttp3.OkHttpClient
import okhttp3.brotli.BrotliInterceptor

/**
 * 网络层里和 Android 无关的部分，可以直接在 JVM 上测试。
 *
 * 网站的网页（HTML）不管请求里写了什么 Accept-Encoding，都用 Brotli（br）压缩发回来；
 * JSON 接口则是 gzip。OkHttp 自己只会解 gzip，br 原样交上来就是一堆乱码，
 * 解析器在乱码里找不到帖子，列表就成了空的，登录页也找不到表单。
 * BrotliInterceptor 主动声明 br,gzip，并按响应头把 br 和 gzip 都解开。
 */
object Net {
    fun decoding(b: OkHttpClient.Builder): OkHttpClient.Builder = b.addInterceptor(okhttp3.Interceptor { ch ->
        testResponder?.invoke(ch.request())?.let { (code, body) ->
            okhttp3.Response.Builder().request(ch.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(code).message("test")
                .body(okhttp3.ResponseBody.create(null, body)).build()
        } ?: ch.proceed(ch.request())
    }).addInterceptor(BrotliInterceptor)

    /** 只给单元测试用：返回 (状态码, 内容) 就不联网；返回 null 照常请求 */
    @Volatile internal var testResponder: ((okhttp3.Request) -> Pair<Int, String>?)? = null

    /**
     * 解码后还是二进制：说明网站换了一种 App 解不了的压缩（比如 zstd），或者内容本身坏了。
     * 返回原因；正常文本返回 null。
     */
    fun undecodable(contentEncoding: String?, body: String): String? {
        val enc = contentEncoding?.trim()?.lowercase()
        if (!enc.isNullOrEmpty() && enc != "identity") return "网站用了 App 解不开的压缩格式（Content-Encoding: $enc）"
        if (body.isEmpty()) return null
        val sample = body.take(2000)
        val bad = sample.count { it == '\uFFFD' || (it < ' ' && it != '\n' && it != '\r' && it != '\t') }
        return if (bad * 10 > sample.length) "网站返回的内容是乱码，App 解不开（可能换了压缩格式）" else null
    }
}
