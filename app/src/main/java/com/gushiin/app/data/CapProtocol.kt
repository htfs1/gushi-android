package com.gushiin.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.Inflater

/**
 * Cap 人机验证的协议部分，纯 Kotlin，不依赖 Android，单元测试直接跑。
 * 照网站自带的 cap.js（/app/assets/cap.js?v=20261026b）写：
 *
 * 1. POST {endpoint}challenge，返回
 *    {"challenge":{"c":80,"s":32,"d":4},"token":"…","expires":…,"instrumentation":"<base64 的 deflate-raw 脚本>"}
 * 2. 第 i 题（i 从 1 到 c）：salt = prng(token + i, s)，target = prng(token + i + "d", d)。
 *    prng 用 FNV-1a 把字符串哈希成种子，再用 xorshift32 生成十六进制串。
 * 3. 每题找最小的非负整数 nonce，使 SHA-256(salt + nonce 的十进制) 的十六进制以 target 开头。
 * 4. instrumentation 解压后是一段检测脚本，必须在浏览器里跑，结果通过 postMessage({type:"cap:instr"}) 回来，
 *    这一段没法原生算（脚本每次随机生成，里面查的是浏览器环境）。
 * 5. POST {endpoint}redeem，提交 {"token":…, "solutions":[nonce…], "instr":{检测结果}}，
 *    返回 {"success":true,"token":"…","expires":…}，这个 token 填进表单的 cap-token。
 */
object CapProtocol {
    data class Challenge(val token: String, val c: Int, val s: Int, val d: Int, val expires: Long?, val instrumentation: String?)
    data class Redeem(val success: Boolean, val token: String?, val expires: Long?, val error: String?, val reason: String?)

    /** 和 cap.js 一样的 FNV-1a（按 UTF-16 码元，最后取无符号 32 位） */
    fun fnv1a(s: String): Int {
        var h = 2166136261L.toInt()
        for (ch in s) {
            h = h xor ch.code
            h += (h shl 1) + (h shl 4) + (h shl 7) + (h shl 8) + (h shl 24)
        }
        return h
    }

    /** cap.js 的 prng(seed, length)：xorshift32，每步输出 8 位十六进制，截到 length */
    fun prng(seed: String, length: Int): String {
        var st = fnv1a(seed)
        val sb = StringBuilder(length + 8)
        while (sb.length < length) {
            st = st xor (st shl 13)
            st = st xor (st ushr 17)
            st = st xor (st shl 5)
            val hex = java.lang.Long.toHexString(st.toLong() and 0xffffffffL)
            repeat(8 - hex.length) { sb.append('0') }
            sb.append(hex)
        }
        return sb.substring(0, length)
    }

    fun puzzles(token: String, c: Int, s: Int, d: Int): List<Pair<String, String>> =
        (1..c).map { i -> prng("$token$i", s) to prng("$token${i}d", d) }

    private val HEX = "0123456789abcdef".toCharArray()

    /** 摘要的十六进制是否以 target 开头（target 可以是奇数位） */
    fun matches(digest: ByteArray, target: String): Boolean {
        for (i in target.indices) {
            val b = digest[i shr 1].toInt()
            val nib = if (i and 1 == 0) (b shr 4) and 0xf else b and 0xf
            if (HEX[nib] != target[i]) return false
        }
        return true
    }

    /**
     * 解一道题：从 0 开始数 nonce。nonce 直接以 ASCII 数字写在 salt 后面，逐位进位，不每次新建字符串。
     * cancel 置位就返回 -1。
     */
    fun solveOne(salt: String, target: String, cancel: AtomicBoolean? = null, md: MessageDigest = MessageDigest.getInstance("SHA-256")): Long {
        val target0 = target.lowercase()
        val sb = salt.toByteArray(Charsets.UTF_8)
        val buf = ByteArray(sb.size + 20)
        System.arraycopy(sb, 0, buf, 0, sb.size)
        var len = 1
        buf[sb.size] = '0'.code.toByte()
        var nonce = 0L
        while (true) {
            md.update(buf, 0, sb.size + len)
            if (matches(md.digest(), target0)) return nonce
            nonce++
            if (nonce and 0xffff == 0L && cancel?.get() == true) return -1
            // ASCII 十进制加一
            var i = sb.size + len - 1
            while (true) {
                if (i < sb.size) {
                    // 全是 9：整体右移一位，前面补 1
                    System.arraycopy(buf, sb.size, buf, sb.size + 1, len)
                    buf[sb.size] = '1'.code.toByte()
                    len++
                    break
                }
                if (buf[i] == '9'.code.toByte()) { buf[i] = '0'.code.toByte(); i-- } else { buf[i]++; break }
            }
        }
    }

    /**
     * 多线程解全部题目：各线程从队列里取下一道题，答案按题号放回去。
     * onProgress 在工作线程里调用，参数是已解出的题数。cancel 置位或线程被中断时抛 InterruptedException。
     */
    fun solveAll(puzzles: List<Pair<String, String>>, threads: Int, cancel: AtomicBoolean = AtomicBoolean(false),
                 onProgress: (Int) -> Unit = {}): LongArray {
        val out = LongArray(puzzles.size) { -1 }
        val next = java.util.concurrent.atomic.AtomicInteger(0)
        val done = java.util.concurrent.atomic.AtomicInteger(0)
        val error = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
        val n = threads.coerceIn(1, maxOf(1, puzzles.size))
        val workers = (0 until n).map { idx ->
            Thread({
                try {
                    val md = MessageDigest.getInstance("SHA-256")
                    while (!cancel.get()) {
                        val i = next.getAndIncrement()
                        if (i >= puzzles.size) break
                        val r = solveOne(puzzles[i].first, puzzles[i].second, cancel, md)
                        if (r < 0) break
                        out[i] = r
                        onProgress(done.incrementAndGet())
                    }
                } catch (t: Throwable) { error.compareAndSet(null, t); cancel.set(true) }
            }, "cap-pow-$idx").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 }
        }
        workers.forEach { it.start() }
        try {
            workers.forEach { it.join() }
        } catch (e: InterruptedException) {
            cancel.set(true); throw e
        }
        error.get()?.let { throw it }
        if (out.any { it < 0 }) throw InterruptedException("工作量证明被取消")
        return out
    }

    fun parseChallenge(json: String): Challenge {
        val o = JSONObject(json)
        val token = o.optString("token").ifEmpty { throw IllegalArgumentException("challenge 里没有 token") }
        val ch = o.optJSONObject("challenge") ?: throw IllegalArgumentException("challenge 格式不认识（可能是旧版 Cap）")
        val c = ch.optInt("c", 0); val s = ch.optInt("s", 0); val d = ch.optInt("d", 0)
        require(c in 1..1000 && s in 1..256 && d in 1..16) { "challenge 参数异常 c=$c s=$s d=$d" }
        val exp = if (o.has("expires")) o.optLong("expires") else null
        val instr = o.optString("instrumentation").ifEmpty { null }
        return Challenge(token, c, s, d, exp, instr)
    }

    /** instrumentation 是 base64 编码的 deflate-raw，解成脚本文本（cap.js 用 DecompressionStream 或 pako 解） */
    fun inflateInstr(b64: String): String {
        val raw = base64(b64)
        val inf = Inflater(true)
        inf.setInput(raw)
        val out = java.io.ByteArrayOutputStream(raw.size * 4)
        val buf = ByteArray(8192)
        try {
            while (!inf.finished()) {
                val n = inf.inflate(buf)
                if (n == 0) {
                    if (inf.needsInput()) break
                    if (inf.needsDictionary()) throw IllegalArgumentException("检测脚本需要字典，解不开")
                }
                out.write(buf, 0, n)
            }
        } finally { inf.end() }
        return out.toString("UTF-8")
    }

    /** 标准 base64 解码（minSdk 24 用不了 java.util.Base64），忽略空白，也认 URL 安全字符 */
    fun base64(s: String): ByteArray {
        val out = java.io.ByteArrayOutputStream(s.length * 3 / 4)
        var acc = 0; var bits = 0
        for (ch in s) {
            val v = when (ch) {
                in 'A'..'Z' -> ch - 'A'
                in 'a'..'z' -> ch - 'a' + 26
                in '0'..'9' -> ch - '0' + 52
                '+', '-' -> 62
                '/', '_' -> 63
                '=' -> break
                else -> continue
            }
            acc = (acc shl 6) or v; bits += 6
            if (bits >= 8) { bits -= 8; out.write((acc shr bits) and 0xff) }
        }
        return out.toByteArray()
    }

    /** 检测脚本的结果：cap.js 收到 {type:"cap:instr"} 后，blocked 就算被拦，有 result 就用 result */
    sealed class Instr {
        data class Ok(val result: JSONObject) : Instr()
        data class Blocked(val reason: String) : Instr()
        object Timeout : Instr()
    }

    fun parseInstrMessage(msg: String): Instr {
        val o = runCatching { JSONObject(msg) }.getOrNull() ?: return Instr.Timeout
        if (o.optString("type") != "cap:instr") return Instr.Timeout
        if (o.optBoolean("blocked", false)) return Instr.Blocked(o.optString("blockReason").ifEmpty { "automated_browser" })
        val r = o.optJSONObject("result") ?: return Instr.Timeout
        return Instr.Ok(r)
    }

    /** redeem 的请求体，字段和 cap.js 一致 */
    fun redeemBody(token: String, solutions: List<Long>, instr: Instr?): String {
        val o = JSONObject()
        o.put("token", token)
        o.put("solutions", JSONArray().also { a -> solutions.forEach { a.put(it) } })
        when (instr) {
            is Instr.Ok -> o.put("instr", instr.result)
            is Instr.Blocked -> o.put("instr_blocked", true)
            Instr.Timeout -> o.put("instr_timeout", true)
            null -> {}
        }
        return o.toString()
    }

    fun parseRedeem(json: String): Redeem {
        val o = runCatching { JSONObject(json) }.getOrNull()
            ?: return Redeem(false, null, null, "返回的不是 JSON：" + json.take(80).replace('\n', ' '), null)
        val ok = ChatSend.jsTruthy(o.opt("success"))
        val t = o.optString("token").ifEmpty { null }
        val exp = o.opt("expires")?.let { (it as? Number)?.toLong() ?: it.toString().toLongOrNull() }
        return Redeem(ok && t != null, t, exp, o.optString("error").ifEmpty { null }, o.optString("reason").ifEmpty { null })
    }

    /** 把网站的英文原因翻成一句中文 */
    fun describeReason(r: Redeem): String {
        val reason = r.reason ?: ""
        val zh = when {
            reason == "automated_browser_detected" -> "检测脚本认为这是自动化浏览器"
            reason == "missing_instrumentation_response" -> "没交检测脚本的结果"
            reason == "failed_challenge" -> "检测脚本的结果对不上"
            reason.contains("timeout", true) -> "检测脚本超时"
            (r.error ?: "").contains("expired", true) -> "题目已过期"
            (r.error ?: "").contains("invalid solution", true) -> "答案不对"
            else -> null
        }
        return listOfNotNull(zh, r.error?.let { "网站原话：$it" + (if (reason.isNotEmpty()) "（$reason）" else "") }).joinToString("，").ifEmpty { "网站没说原因" }
    }
}
