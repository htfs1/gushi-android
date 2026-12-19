package com.gushiin.app.data

import android.content.Context
import android.os.Build
import org.json.JSONObject

/**
 * 手机环境：系统、内置浏览器（WebView）版本和能力，是不是鸿蒙 / 卓易通。
 * 只用来写诊断日志和给提示，不影响流程。
 */
object WebEnv {
    @Volatile private var lines: List<String>? = null
    @Volatile var harmonyHint: String? = null
        private set

    private fun prop(name: String): String = runCatching {
        val c = Class.forName("android.os.SystemProperties")
        (c.getMethod("get", String::class.java).invoke(null, name) as? String).orEmpty()
    }.getOrDefault("")

    /**
     * 猜是不是鸿蒙上的卓易通（或其他华为环境）。纯函数，测试里传入各字段。
     * 返回空表示没看出来。
     */
    fun detectHarmony(manufacturer: String, brand: String, model: String, display: String, fingerprint: String,
                      ua: String, props: Map<String, String>): String? {
        val hits = mutableListOf<String>()
        val all = listOf(manufacturer, brand, model, display, fingerprint).joinToString(" ")
        if (Regex("HarmonyOS|OpenHarmony", RegexOption.IGNORE_CASE).containsMatchIn(all)) hits += "系统信息带 HarmonyOS"
        if (Regex("HarmonyOS|OpenHarmony|ArkWeb", RegexOption.IGNORE_CASE).containsMatchIn(ua)) hits += "UA 带 HarmonyOS/ArkWeb"
        props.filter { it.value.isNotBlank() }.forEach { (k, v) ->
            if (k.contains("ohos", true) || k.contains("harmony", true) || k.startsWith("hw_sc.") || k.contains("easy", true) || k.contains("zyt", true)) hits += "$k=$v"
        }
        val huawei = Regex("HUAWEI|HONOR", RegexOption.IGNORE_CASE).containsMatchIn("$manufacturer $brand")
        if (hits.isEmpty() && !huawei) return null
        if (hits.isEmpty()) return "华为/荣耀设备（没看出是不是鸿蒙）"
        return (if (huawei) "华为/荣耀设备，" else "") + "疑似鸿蒙/卓易通：" + hits.joinToString("；")
    }

    private val PROPS = listOf("hw_sc.build.platform.version", "hw_sc.build.os.version", "ro.build.version.emui",
        "ro.build.ohos.devicetype", "const.ohos.apiversion", "persist.sys.easygo.version", "ro.product.os.dist.name")

    /** 系统和 WebView 的基本信息：只算一次，每次调用都写进当前这段诊断日志 */
    fun logOnce(ctx: Context) {
        val l = lines ?: runCatching {
            val pkg = runCatching { androidx.webkit.WebViewCompat.getCurrentWebViewPackage(ctx) }.getOrNull()
            val ua = Api.UA
            val out = mutableListOf<String>()
            out += "环境：Android ${Build.VERSION.RELEASE}（SDK ${Build.VERSION.SDK_INT}）· ${Build.MANUFACTURER} ${Build.BRAND} ${Build.MODEL} · ${Build.DISPLAY}"
            out += "内置浏览器：${pkg?.packageName ?: "未知"} ${pkg?.versionName ?: ""} · 内核 ${chromeVersion(ua) ?: "未知"} · UA $ua"
            val props = PROPS.associateWith { prop(it) }
            props.filter { it.value.isNotBlank() }.takeIf { it.isNotEmpty() }?.let { out += "系统属性：" + it.entries.joinToString("，") { e -> "${e.key}=${e.value}" } }
            harmonyHint = detectHarmony(Build.MANUFACTURER, Build.BRAND, Build.MODEL, Build.DISPLAY, Build.FINGERPRINT, ua, props)
            out += "环境判断：" + (harmonyHint ?: "没看出是鸿蒙/卓易通")
            out.toList()
        }.getOrElse { listOf("记录环境信息出错：${it.javaClass.simpleName}") }.also { lines = it }
        l.forEach { Diag.log(it) }
    }

    fun chromeVersion(ua: String): String? = Regex("Chrome/([\\d.]+)").find(ua)?.groupValues?.get(1)

    /** 内核主版本号，认不出来返回 null */
    fun chromeMajor(ua: String): Int? = chromeVersion(ua)?.substringBefore('.')?.toIntOrNull()

    /** 在页面里跑的能力探测，只读 typeof，不定义全局变量，结果用 console 传回 */
    const val PROBE_JS = """(function(){try{var r={wasm:typeof WebAssembly==='object'&&typeof WebAssembly.instantiate==='function',worker:typeof Worker==='function',subtle:!!(window.crypto&&crypto.subtle&&crypto.subtle.digest),ds:typeof DecompressionStream==='function',secure:!!window.isSecureContext,bigint:typeof BigInt==='function',modules:'noModule' in document.createElement('script'),cores:navigator.hardwareConcurrency||0,vw:innerWidth,vh:innerHeight};console.log('CAPPROBE:'+JSON.stringify(r));}catch(e){console.log('CAPPROBE:{"err":'+JSON.stringify(String(e))+'}');}})();"""

    fun describeProbe(json: String): String {
        val o = runCatching { JSONObject(json) }.getOrNull() ?: return "探测结果解析不了"
        if (o.has("err")) return "探测出错：${o.optString("err")}"
        fun yn(k: String) = if (o.optBoolean(k)) "支持" else "不支持"
        return "WebAssembly ${yn("wasm")} · Worker ${yn("worker")} · crypto.subtle ${yn("subtle")} · DecompressionStream ${yn("ds")} · 安全上下文 ${yn("secure")} · ES 模块 ${yn("modules")} · 核心数 ${o.optInt("cores")} · 视口 ${o.optInt("vw")}×${o.optInt("vh")}"
    }

    fun logFeatures(json: String) {
        Diag.log("内置浏览器能力：" + describeProbe(json))
    }
}
