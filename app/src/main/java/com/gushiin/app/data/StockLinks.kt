package com.gushiin.app.data

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * 2.1.19：认出文字里的 A 股代码和股票名称，显示成链接，点了打开 App 里的个股页。
 *
 * 代码：603366、sh603366、SZ000001、sh.603366、603366.SH 这几种写法。
 * - 光秃秃 6 位数字要在股票表里真有这只股票才算；带了 sh/sz/bj 的要和交易所的代码段对得上。
 * - 不算：更长数字里的一段、小数/价格（603366.5、¥600000、600000元）、百分比、时间，
 *   前面是字母、#、@、/ 的（编号、账号、链接片段），以及调用方传进来的链接范围。
 * 名称：股票表里 3 个字以上的名称（写成「万科A」「万科Ａ」都认），和普通词重名的（机器人、太阳能……）不认。
 */
object StockLinks {
    const val SCHEME = "gushi-stock:"

    data class Hit(val start: Int, val end: Int, val code: String, val name: String?)

    fun url(code: String, name: String?): String = SCHEME + code + (name?.let { "?name=" + URLEncoder.encode(it, "UTF-8") } ?: "")

    /** gushi-stock:603366?name=日出东方 → (603366, 日出东方)；不是这种链接返回 null */
    fun parse(url: String): Pair<String, String?>? {
        if (!url.startsWith(SCHEME)) return null
        val rest = url.removePrefix(SCHEME)
        val code = rest.substringBefore('?')
        if (!code.matches(Regex("\\d{6}"))) return null
        val name = rest.substringAfter("?name=", "").takeIf { it.isNotEmpty() }?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }
        return code to name
    }

    // 前面不能是：数字字母、_ . / : % # @ ¥ ￥ $ & = + （编号、账号、金额、链接参数）
    private val codeRe = Regex(
        "(?<![0-9A-Za-z０-９_./:%#@¥￥$&=+\\\\])" +
            "(?:(sh|sz|bj)[.:]?)?" +
            "(\\d{6})" +
            "(?:\\.(sh|sz|bj|ss))?" +
            // 后面不能是：数字字母、%‰、小数点/千分位/冒号接数字、金额单位
            "(?![0-9A-Za-z０-９_%‰％]|[.,:：][0-9]|\\s?(?:元|块|万|亿|角|美元|港元|rmb|RMB))",
        RegexOption.IGNORE_CASE,
    )

    private fun board(code: String, ex: String?): Boolean = when (ex?.lowercase()) {
        "sh", "ss" -> code[0] == '6' || code[0] == '9'
        "sz" -> code[0] == '0' || code[0] == '3' || code[0] == '2'
        "bj" -> code[0] == '4' || code[0] == '8' || code[0] == '9'
        else -> code.matches(Regex("(60[0-5]|688|689|00[0-3]|30[0-2]|920)\\d{3}"))
    }

    /** 文字里的股票（按位置排好、互不重叠）。skip：不要碰的范围（已有的链接） */
    fun find(text: String, skip: List<IntRange> = emptyList()): List<Hit> {
        if (text.length < 3) return emptyList()
        val dict = StockDict.get()
        val hits = ArrayList<Hit>()
        fun blocked(s: Int, e: Int) = skip.any { s <= it.last && e - 1 >= it.first } || hits.any { s < it.end && e > it.start }
        for (m in codeRe.findAll(text)) {
            val pre = m.groupValues[1].ifEmpty { null }
            val suf = m.groupValues[3].ifEmpty { null }
            val code = m.groupValues[2]
            if (pre != null && suf != null) continue
            if (code.all { it == code[0] }) continue
            val ex = pre ?: suf
            val known = dict.codes[code]
            val ok = if (ex == null) {
                // 光秃秃 6 位数字：股票表里有才算（表没加载出来时退回代码段判断）
                if (dict.codes.isEmpty()) board(code, null) else known != null
            } else board(code, ex)
            if (!ok) continue
            // 前面是「数字或字母 + , 或 -」的是数字串、编号里的一段（1-603366、1,603366、post-603366）
            val s = m.range.first
            if (s >= 2 && (text[s - 1] == ',' || text[s - 1] == '-') && (text[s - 2] in '0'..'9' || text[s - 2] in 'a'..'z' || text[s - 2] in 'A'..'Z')) continue
            if (blocked(s, m.range.last + 1)) continue
            hits += Hit(s, m.range.last + 1, code, known)
        }
        if (dict.names.isNotEmpty()) {
            val norm = normalize(text)
            var i = 0
            while (i < norm.length) {
                var matched = 0
                if (i == 0 || norm[i - 1] != '@') {
                    for (len in minOf(dict.maxLen, norm.length - i) downTo 3) {
                        val code = dict.names[norm.substring(i, i + len)] ?: continue
                        if (!blocked(i, i + len)) { hits += Hit(i, i + len, code, dict.codes[code] ?: text.substring(i, i + len)); matched = len }
                        break
                    }
                }
                i += if (matched > 0) matched else 1
            }
        }
        return hits.sortedBy { it.start }
    }

    /** 逐字归一（长度不变，位置和原文对得上）：全角字母数字变半角、小写变大写 */
    fun normalize(s: String): String = buildString(s.length) {
        for (c in s) append(
            when (c) {
                in '\uFF01'..'\uFF5E' -> (c - 0xFEE0).uppercaseChar()
                else -> c.uppercaseChar()
            }
        )
    }
}

/** A 股代码表（打包在 App 里的 stocks/a_shares.tsv，运行时见到的新股票也补进来） */
object StockDict {
    class Dict(val codes: Map<String, String>, val names: Map<String, String>, val maxLen: Int)

    /** 和普通词、地名重名的股票名称：聊天里多半不是说股票，不认 */
    val COMMON_WORDS = setOf(
        "机器人", "数字人", "太阳能", "农产品", "新世界", "太平洋", "大西洋", "向日葵", "指南针", "火星人",
        "孩子王", "人民网", "新华网", "值得买", "新希望", "新产业", "新经典", "金太阳", "中关村", "陆家嘴",
        "外高桥", "张家界", "长白山", "王府井", "黑芝麻", "新天地", "新城市", "好想你", "步步高", "红太阳",
        "新里程", "创世纪", "天下秀", "生物谷", "电子城", "新大陆", "七一二", "三六零", "二六三", "欢乐家",
        "好太太", "动力源", "驱动力", "智动力", "名家汇", "日月明", "夜光明", "百合花", "金银河", "新风光",
        "三人行", "万年青", "大智慧", "新中港", "大东方", "大东南", "大名城", "大悦城", "金融街", "徐家汇",
        "西上海", "西大门", "新黄浦", "万里马", "三棵树", "一心堂", "同仁堂", "康比特", "高新兴", "九州通",
        "天津港", "青岛港", "广州港", "南京港", "唐山港", "宁波港", "日照港", "珠海港", "重庆港", "连云港", "盐田港",
        "南极光", "金龙鱼", "新乳业", "新五丰", "汤姆猫", "老百姓", "新华都", "中青旅", "全聚德", "美凯龙",
    )

    @Volatile private var dict: Dict? = null
    private val extra = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun get(): Dict = dict ?: synchronized(this) { dict ?: build(loadBundled()).also { dict = it } }

    /** 测试或冷启动时可以直接换一份 */
    fun load(tsv: String) { synchronized(this) { dict = build(parse(tsv)) } }

    /** 运行时见到的股票（量化列表、聊天室股票卡片）：表里没有的代码补进来，不改已有名称 */
    fun learn(code: String?, name: String?) {
        val c = code?.trim()?.takeLast(6) ?: return
        val n = name?.trim()?.takeIf { it.isNotEmpty() && (!it.contains('*') || it.startsWith("*ST")) } ?: return
        if (!c.matches(Regex("\\d{6}")) || c.all { it == '0' }) return
        val d = get()
        if (d.codes.containsKey(c)) return
        if (extra.put(c, n) == null) synchronized(this) { dict = build(d.codes + (c to n)) }
    }

    private fun loadBundled(): Map<String, String> = runCatching {
        StockDict::class.java.classLoader!!.getResourceAsStream("stocks/a_shares.tsv")!!.use { parse(it.readBytes().toString(Charsets.UTF_8)) }
    }.getOrElse { Diag.log("股票代码表没读出来：${it.message}"); emptyMap() }

    private fun parse(tsv: String): Map<String, String> {
        val m = LinkedHashMap<String, String>()
        for (line in tsv.lineSequence()) {
            if (line.isBlank() || line.startsWith("#")) continue
            val parts = line.split('\t')
            if (parts.size < 2) continue
            val code = parts[0].trim().takeLast(6)
            if (code.matches(Regex("\\d{6}"))) m[code] = parts[1].trim()
        }
        return m
    }

    private fun build(codes: Map<String, String>): Dict {
        val names = HashMap<String, String>()
        for ((code, name) in codes) {
            val n = StockLinks.normalize(name.replace(Regex("\\s+"), ""))
            for (alias in listOf(n, n.removePrefix("*"))) {
                if (alias.length < 3 || alias in COMMON_WORDS) continue
                names.putIfAbsent(alias, code)
            }
        }
        return Dict(codes, names, names.keys.maxOfOrNull { it.length } ?: 0)
    }
}
