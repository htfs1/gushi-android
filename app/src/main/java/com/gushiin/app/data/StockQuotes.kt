package com.gushiin.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request

/**
 * 2.1.19：聊天室里认出来的股票显示行情小卡片用的实时行情（腾讯 qt.gtimg.cn，和个股页合并日线用的是同一家）。
 * 一次最多取 20 只，60 秒内同一只不重复取。取不到就不显示卡片，不影响消息本身。
 */
object StockQuotes {
    private class Entry(val stock: ChatStock?, val at: Long)
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Entry>()
    @Volatile internal var fetcher: (String) -> String = { url ->
        val req = Request.Builder().url(url).header("Referer", "https://gu.qq.com/").build()
        Api.client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw ApiException("行情返回 ${r.code}")
            String(r.body?.bytes() ?: ByteArray(0), charset("GBK"))
        }
    }
    internal fun clear() = cache.clear()

    fun symbol(code: String): String? {
        // 2.2：发帖插入的指数、基金带市场前缀（sh000001），原样用
        Regex("(?i)(sh|sz|bj)(\\d{6})").matchEntire(code)?.let { return it.groupValues[1].lowercase() + it.groupValues[2] }
        if (!code.matches(Regex("\\d{6}"))) return null
        return when (code[0]) { '6', '5', '9' -> if (code.startsWith("92")) "bj" else "sh"; '4', '8' -> "bj"; else -> "sz" } + code
    }

    /** 已缓存的（界面先画出来，不等网络） */
    fun cached(code: String): ChatStock? = cache[code]?.stock

    suspend fun get(codes: List<String>, now: Long = System.currentTimeMillis()): Map<String, ChatStock> = withContext(Dispatchers.IO) {
        val want = codes.distinct().filter { c -> cache[c]?.let { now - it.at > 60_000 } ?: true }.take(20)
        if (want.isNotEmpty()) {
            val syms = want.mapNotNull { symbol(it) }
            runCatching { parseBoth(fetcher("https://qt.gtimg.cn/q=" + syms.joinToString(","))) }
                .onSuccess { (got, pre) -> for (c in want) cache[c] = Entry(if (c.length > 6) pre[c.lowercase()] else got[c], now) }
                .onFailure { Diag.log("聊天室行情没取到：${it.message}") }
        }
        codes.mapNotNull { c -> cache[c]?.stock?.let { c to it } }.toMap()
    }

    /** v_sz002687="51~乔治白~002687~6.80~6.59~…~20261201161500~0.21~3.19~…"; 字段：1 名称、2 代码、3 现价、30 时间、31 涨跌、32 涨跌幅 */
    fun parse(body: String): Map<String, ChatStock> = parseBoth(body).first

    private fun parseBoth(body: String): Pair<Map<String, ChatStock>, Map<String, ChatStock>> {
        val out = HashMap<String, ChatStock>()
        val prefixed = HashMap<String, ChatStock>()
        for (m in Regex("v_[a-z]{2}(\\d{6})=\"([^\"]*)\"").findAll(body)) {
            val f = m.groupValues[2].split('~')
            if (f.size < 33) continue
            val code = f[2].ifBlank { m.groupValues[1] }
            val price = f[3].toDoubleOrNull() ?: continue
            if (price <= 0) continue
            val t = f[30]
            val time = if (t.length >= 14) "${t.substring(0, 4)}-${t.substring(4, 6)}-${t.substring(6, 8)} ${t.substring(8, 10)}:${t.substring(10, 12)}:${t.substring(12, 14)}" else t
            val st = ChatStock(f[1].trim(), code, "%.2f".format(price), f[32].toDoubleOrNull(), f[31].toDoubleOrNull(), time)
            // 2.2：带前缀的代码（指数）另存一份，免得 sh000001 和 sz000001 混；
            // 不是这个代码默认市场的（比如上证指数 sh000001），不记进股票词典，也不顶掉 6 位代码那份
            val sym = m.groupValues[0].substring(2, 4) + code
            val isDefault = symbol(code) == sym
            prefixed[sym] = if (isDefault) st else st.copy(code = sym)
            if (isDefault || code !in out) out[code] = st
            if (isDefault) StockDict.learn(code, f[1].trim())
        }
        return out to prefixed
    }
}
