package com.gushiin.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 2.1.14：记住密码。
 *
 * 账号和密码用 Android Keystore 里的 AES-256-GCM 密钥加密后存在本机 SharedPreferences（saved_login）。
 * 密钥生成在 Keystore 里，导不出来；卸载 App 就一起没了。这和 EncryptedSharedPreferences 的做法相同，
 * 只是没引入 androidx.security（这个库已经被官方标为弃用）。
 * 不上传、不进诊断日志：这个文件里只写「有没有保存」，从不写账号密码本身。
 * 2.1.16：分两格。社区（gushi.in）一格；量化平台（i.gushi.in）可以单独存一格。量化平台没单独存时，
 * 默认用社区那一组（两边是同一套账号密码）。「清除保存的密码」两格一起清。
 */
object SavedLogin {
    data class Creds(val username: String, val password: String)

    private const val ALIAS = "gushi_saved_login"
    private const val PREFS = "saved_login"
    private const val TAG_BITS = 128

    /** 加解密换成可替换的实现：单元测试里没有 AndroidKeyStore，用普通 AES 密钥代替 */
    interface Box { fun seal(plain: ByteArray): String; fun open(sealed: String): ByteArray }

    class KeystoreBox : Box {
        private fun key(): SecretKey {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
            val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            g.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
            return g.generateKey()
        }
        override fun seal(plain: ByteArray) = sealWith(key(), plain)
        override fun open(sealed: String) = openWith(key(), sealed)
    }

    /** iv(12) + 密文，Base64 */
    fun sealWith(k: SecretKey, plain: ByteArray): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, k)
        return b64(c.iv + c.doFinal(plain))
    }
    fun openWith(k: SecretKey, sealed: String): ByteArray {
        val all = unb64(sealed)
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(TAG_BITS, all, 0, 12))
        return c.doFinal(all, 12, all.size - 12)
    }

    // 单元测试里 android.util.Base64 返回 null，这时退回 JDK 的实现；手机上始终走 android 的
    private fun b64(b: ByteArray): String = Base64.encodeToString(b, Base64.NO_WRAP) ?: java.util.Base64.getEncoder().encodeToString(b)
    private fun unb64(s: String): ByteArray = Base64.decode(s, Base64.NO_WRAP) ?: java.util.Base64.getDecoder().decode(s)

    var box: Box = KeystoreBox()

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, 0)

    private const val K_COMMUNITY = "blob"
    private const val K_QUANT = "q_blob"
    /** 量化平台的自动登录被关掉：在量化平台点了退出、登录时没勾记住密码，或网站拒绝了保存的密码 */
    private const val K_QUANT_OFF = "q_off"

    private fun seal(username: String, password: String): String? {
        val blob = org.json.JSONObject().put("u", username).put("p", password).toString().toByteArray(Charsets.UTF_8)
        return runCatching { box.seal(blob) }.onFailure { Diag.log("记住密码：加密失败（${it.javaClass.simpleName}），没有保存") }.getOrNull()
    }

    private fun open(ctx: Context, key: String): Creds? {
        val s = prefs(ctx).getString(key, null) ?: return null
        return runCatching {
            val j = org.json.JSONObject(String(box.open(s), Charsets.UTF_8))
            Creds(j.getString("u"), j.getString("p"))
        }.getOrElse {
            // 密钥丢了（比如清了系统凭据）就当没存过
            Diag.log("记住密码：解密失败（${it.javaClass.simpleName}），已清除"); clear(ctx); null
        }
    }

    // ------------------------------------------------------------------ 社区 gushi.in

    fun save(ctx: Context, username: String, password: String) {
        val b = seal(username, password) ?: return
        prefs(ctx).edit().putString(K_COMMUNITY, b).putBoolean("auto", true).apply()
        Diag.log("记住密码：社区账号已加密保存在本机")
    }

    fun load(ctx: Context): Creds? = open(ctx, K_COMMUNITY)

    fun has(ctx: Context) = prefs(ctx).contains(K_COMMUNITY)

    /** 本机有没有存任何一组（社区或量化平台）：决定「我的」里显示不显示「清除保存的密码」 */
    fun hasAny(ctx: Context) = prefs(ctx).let { it.contains(K_COMMUNITY) || it.contains(K_QUANT) }

    /** 社区登录时没勾「记住密码」：只清社区这一格，量化平台单独存的那格留着 */
    fun clearCommunity(ctx: Context) {
        prefs(ctx).edit().remove(K_COMMUNITY).remove("auto").apply()
        if (!hasAny(ctx)) deleteKey()
    }

    /** 「我的」里的「清除保存的密码」：社区和量化平台两格一起清，连密钥一起删 */
    fun clear(ctx: Context) {
        prefs(ctx).edit().clear().apply()
        deleteKey()
        Diag.log("记住密码：社区和量化平台保存的密码都已清除")
    }

    private fun deleteKey() { runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS) } }

    /** 自己点了退出登录（但没清密码）时关掉自动重新登录，下次手动登录成功再打开 */
    fun setAuto(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("auto", on).apply()
    fun auto(ctx: Context) = prefs(ctx).getBoolean("auto", false) && has(ctx)

    // ------------------------------------------------------------------ 量化平台 i.gushi.in

    enum class Source(val label: String) { QUANT("量化平台保存的密码"), COMMUNITY("社区保存的密码") }

    fun saveQuant(ctx: Context, username: String, password: String) {
        val b = seal(username, password) ?: return
        prefs(ctx).edit().putString(K_QUANT, b).putBoolean(K_QUANT_OFF, false).apply()
        Diag.log("记住密码：量化平台账号已加密保存在本机")
    }

    /** 量化平台登录时没勾「记住密码」：不存量化这一格，也不再拿社区那组自动登录 */
    fun forgetQuant(ctx: Context) {
        prefs(ctx).edit().remove(K_QUANT).putBoolean(K_QUANT_OFF, true).apply()
        if (!hasAny(ctx)) deleteKey()
    }

    /** 量化平台用哪一组：单独存过就用那组，否则用社区那组（两边账号密码相同） */
    fun quantCreds(ctx: Context): Pair<Creds, Source>? =
        open(ctx, K_QUANT)?.let { it to Source.QUANT } ?: load(ctx)?.let { it to Source.COMMUNITY }

    fun setQuantAuto(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean(K_QUANT_OFF, !on).apply()
    fun quantAuto(ctx: Context) = !prefs(ctx).getBoolean(K_QUANT_OFF, false) &&
        prefs(ctx).let { it.contains(K_QUANT) || it.contains(K_COMMUNITY) }

    /**
     * Cookie 过期、被登出时，用存的密码在后台重新登录一次（走和登录页同一套人机验证流程）。
     * 10 分钟内最多试一次，密码错了就停掉自动登录，免得反复提交触发网站风控。
     */
    private var lastTry = 0L
    suspend fun relogin(ctx: Context): CurrentUser? {
        if (!auto(ctx)) return null
        val now = System.currentTimeMillis()
        if (now - lastTry < 10 * 60_000L) return null
        lastTry = now
        val c = load(ctx) ?: return null
        Diag.log("自动重新登录：登录状态失效，用保存的密码在后台登录")
        return try {
            Api.login(ctx.applicationContext, c.username, c.password) {}
        } catch (e: Api.LoginError) {
            if (e.stage.contains("拒绝")) {
                setAuto(ctx, false); Diag.log("自动重新登录：网站拒绝了保存的密码，已停用自动登录")
            }
            null
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
    }

    // ------------------------------------------------------------------ 量化平台自动登录

    enum class QuantFail(val label: String) {
        REJECTED("网站拒绝了保存的密码"), CAPTCHA("人机验证没通过"), NETWORK("网络问题"), OTHER("登录没有生效")
    }

    sealed class QuantAuto {
        data class Ok(val me: QuantMe, val source: Source) : QuantAuto()
        data class Failed(val reason: QuantFail, val detail: String) : QuantAuto() {
            /** 显示在量化页和登录页上的一句话 */
            val text: String get() = "自动登录量化平台失败：${reason.label}" + (if (detail.isNotBlank()) "（$detail）" else "") +
                when (reason) {
                    QuantFail.REJECTED -> "。已停用自动登录，请手动登录一次"
                    QuantFail.CAPTCHA -> "。请手动登录或用 LINUX DO 登录"
                    QuantFail.NETWORK -> "。网络恢复后会再试"
                    QuantFail.OTHER -> ""
                }
        }
        /** 没试：没存密码、自动登录关着，或刚失败过还在冷却 */
        data class Skipped(val why: String) : QuantAuto()
    }

    /** 量化平台登录失败的原因分类。网站的提示原样带上（不含密码） */
    fun classifyQuant(e: Throwable): Pair<QuantFail, String> {
        val msg = e.message.orEmpty().trim()
        val lower = msg.lowercase()
        return when {
            e is QuantApiException && (lower.contains("captcha") || msg.contains("验证码") || msg.contains("人机")) -> QuantFail.CAPTCHA to msg
            e is QuantApiException && (e.code == 401 || msg.contains("密码") || msg.contains("用户名") || msg.contains("账号") ||
                msg.contains("禁用") || msg.contains("本地登录")) -> QuantFail.REJECTED to msg
            e is QuantApiException -> QuantFail.OTHER to msg
            e is ApiException -> QuantFail.OTHER to msg
            e is java.io.IOException -> QuantFail.NETWORK to (when (e) {
                is java.net.UnknownHostException -> "连不上 i.gushi.in"
                is java.net.SocketTimeoutException -> "连接超时"
                is java.net.ConnectException -> "连接被拒绝"
                is javax.net.ssl.SSLException -> "安全连接失败"
                else -> e.javaClass.simpleName
            })
            else -> QuantFail.OTHER to (msg.ifBlank { e.javaClass.simpleName })
        }
    }

    /** 测试里换成假的登录 */
    @Volatile internal var quantLogin: suspend (String, String) -> QuantMe = { u, p -> Quant.login(u, p) }
    @Volatile internal var now: () -> Long = { System.currentTimeMillis() }
    private var lastQuantFail = 0L
    private const val QUANT_RETRY_MS = 60_000L

    /** 测试用：清掉冷却 */
    internal fun resetQuantCooldown() { lastQuantFail = 0L }

    /**
     * 量化平台显示未登录时，用保存的那组账号密码在后台登录。
     * 失败了说清原因，写诊断日志（只写账号来源和网站的提示，不写账号密码）。
     * 网站拒绝密码后停用自动登录，直到手动登录成功；其他失败 1 分钟内不重试，force（手动点「重试」）除外。
     */
    suspend fun reloginQuant(ctx: Context, force: Boolean = false): QuantAuto {
        if (!force && !quantAuto(ctx)) return QuantAuto.Skipped(if (prefs(ctx).getBoolean(K_QUANT_OFF, false)) "自动登录已停用" else "没有保存密码")
        val (c, src) = quantCreds(ctx) ?: return QuantAuto.Skipped("没有保存密码")
        if (!force && now() - lastQuantFail < QUANT_RETRY_MS) return QuantAuto.Skipped("刚失败过，稍后再试")
        Diag.log("量化平台自动登录：未登录，用${src.label}在后台登录")
        return try {
            val me = quantLogin(c.username, c.password)
            if (me.isGuest) {
                lastQuantFail = now()
                Diag.log("量化平台自动登录失败：提交成功但仍是游客")
                QuantAuto.Failed(QuantFail.OTHER, "提交后网站仍显示未登录")
            } else {
                lastQuantFail = 0L
                setQuantAuto(ctx, true)
                Diag.log("量化平台自动登录成功：${me.roleName}")
                QuantAuto.Ok(me, src)
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Throwable) {
            lastQuantFail = now()
            val (why, detail) = classifyQuant(e)
            if (why == QuantFail.REJECTED) setQuantAuto(ctx, false)
            Diag.log("量化平台自动登录失败：${why.label}" + (if (detail.isNotBlank()) "（$detail）" else "") +
                (if (why == QuantFail.REJECTED) "，已停用自动登录" else ""))
            QuantAuto.Failed(why, detail)
        }
    }
}
