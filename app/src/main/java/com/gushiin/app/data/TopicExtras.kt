package com.gushiin.app.data

/**
 * 发帖页「下载资源」「点赞设置」「添加投票」「等级权限」这些附加选项。
 *
 * 字段名不写死：每次打开发帖页都从网站当前的 /topic_edit 表单里读出来，按所在页签分组，
 * 原生界面照着画；提交时把用户改过的值和表单里其余字段（_csrf、隐藏字段）一起交回去。
 */
object TopicExtras {
    val TABS = listOf("下载资源", "点赞设置", "添加投票", "等级权限")
    /** 2.1.20：发红包面板，字段名都以 point_gift 开头 */
    const val PACKET = "发红包"
    const val OTHER = "其他选项"

    /** 同名的一组控件：单个输入框、一组单选、一组多选、一串同名输入框（投票选项） */
    data class Item(
        val name: String,
        val kind: String,               // text / number / textarea / select / switch / checks / radio / list
        val label: String,
        val fields: List<FormField>,
        val group: String,
    ) {
        val first get() = fields.first()
    }

    private val skipKinds = setOf("hidden", "file", "submit", "button", "image", "reset")
    private val capNames = setOf("cap-token", "cf-turnstile-response", "_csrf")

    /** 分到哪个页签：先看网站给的分组，再看字段名，最后看标签文字 */
    fun groupOf(f: FormField): String {
        fun pick(s: String?): String? {
            if (s.isNullOrBlank()) return null
            return when {
                s.contains("下载") -> TABS[0]
                s.contains("点赞") -> TABS[1]
                s.contains("投票") -> TABS[2]
                s.contains("等级") || s.contains("权限") -> TABS[3]
                else -> null
            }
        }
        val n = f.name.lowercase()
        if (n.startsWith("point_gift")) return PACKET
        pick(f.group)?.let { return it }
        when {
            n.contains("download") -> return TABS[0]
            n.contains("like") || n.contains("coin") -> return TABS[1]
            n.contains("vote") || n.contains("poll") -> return TABS[2]
            n.contains("level") || n.contains("perm") || n.contains("trust") -> return TABS[3]
        }
        return pick(f.label) ?: pick(f.hint) ?: OTHER
    }

    /** 发帖表单里除了版块、标题、正文之外，需要用户填的附加字段，按同名合并 */
    fun items(form: FormSpec): List<Item> {
        val core = setOfNotNull(Api.forumField(form)?.name, Api.titleField(form)?.name, Api.bodyField(form)?.name)
        val fs = form.fields.filter { it.kind !in skipKinds && it.name !in capNames && it.name !in core }
        val byName = LinkedHashMap<String, MutableList<FormField>>()
        fs.forEach { byName.getOrPut(it.name) { ArrayList() } += it }
        return byName.map { (name, list) ->
            val f = list.first()
            val kind = when {
                f.kind == "radio" -> "radio"
                f.kind == "checkbox" && list.size == 1 -> "switch"
                f.kind == "checkbox" -> "checks"
                f.kind == "select" -> "select"
                f.kind == "textarea" -> "textarea"
                list.size > 1 || name.endsWith("[]") -> "list"
                f.kind in setOf("number", "range") -> "number"
                else -> "text"
            }
            val label = when (kind) {
                "radio", "checks" -> f.hint ?: when {
                    list.any { (it.label ?: "").contains("下载") } -> "下载方式"
                    else -> prettyName(name)
                }
                else -> f.label ?: f.placeholder ?: prettyName(name)
            }
            Item(name, kind, label, list, groupOf(f))
        }.let { found ->
            // 2.2.1：网页的「查看最低等级」下拉框字段名不一定叫 view_level（2.1.21 只认这个名字，
            // 认不出时又补了一个，于是出现两个下拉框，提交时网页那个还被当成别的字段）。
            // 认出网页自己的那个（名字带 level，或标签 / 页签是「查看等级」「等级权限」）就只用它；一个都没有才补 view_level，默认「不限制」(0)
            val lv = found.filter { isLevel(it) }
            if (lv.isNotEmpty()) found.filterNot { it in lv.drop(1) }.map { if (it === lv.first()) it.copy(label = "查看最低等级", group = TABS[3]) else it }
            else found + Item(VIEW_LEVEL, "select", "查看最低等级",
                listOf(FormField(VIEW_LEVEL, "select", "0", label = "查看最低等级", options = VIEW_LEVEL_OPTIONS, group = TABS[3], hint = VIEW_LEVEL_HINT)), TABS[3])
        }
    }

    /** 2.2.1：是不是网页的「查看最低等级」下拉框 */
    fun isLevel(it: Item): Boolean {
        if (it.kind != "select" || it.name.startsWith("point_gift")) return false
        val n = it.name.lowercase()
        val f = it.first
        val txt = listOfNotNull(it.label, f.label, f.hint, f.group).joinToString(" ")
        return n == VIEW_LEVEL || n.contains("level") || txt.contains("查看最低等级") || txt.contains("查看等级") || txt.contains("等级权限") ||
            f.options.any { o -> o.second.contains("不限制") } && f.options.any { o -> o.second.contains("TL") }
    }

    /** 2.2.1：表单里「查看最低等级」的字段名（网页自己的那个；认不出时是 App 补的 view_level） */
    fun levelName(items: List<Item>): String = items.firstOrNull { isLevel(it) }?.name ?: VIEW_LEVEL

    const val VIEW_LEVEL = "view_level"
    const val VIEW_LEVEL_HINT = "设置后，低于该等级的用户只能看到标题和权限提示，正文不会出现在公共数据中。"
    val VIEW_LEVEL_OPTIONS = listOf("0" to "不限制（所有用户可查看）", "1" to "需要 TL0 新访客", "2" to "需要 TL1 见习",
        "3" to "需要 TL2 正式成员", "4" to "需要 TL3 社区骨干", "5" to "需要 TL4 社区领袖")

    /**
     * 提交前兜底：「查看最低等级」只交一个。name 是网页自己的字段名时，照浏览器提交它选中的值，
     * 并去掉 App 以前补的 view_level；字段没带时补成「不限制」(0)。
     */
    fun ensureViewLevel(f: MutableList<Pair<String, String>>, name: String = VIEW_LEVEL, options: List<Pair<String, String>> = emptyList()): MutableList<Pair<String, String>> {
        if (name != VIEW_LEVEL) f.removeAll { it.first == VIEW_LEVEL }
        val cur = f.filter { it.first == name }
        val valid = options.map { it.first }
        val keep = cur.lastOrNull()?.second?.takeIf { v -> if (valid.isEmpty()) v.isNotBlank() else v in valid }
        f.removeAll { it.first == name }
        f += name to (keep ?: valid.firstOrNull { it == "0" } ?: valid.firstOrNull { it.isNotBlank() } ?: "0")
        return f
    }

    private fun prettyName(n: String) = when {
        n.contains("multi", true) -> "允许多选"
        n.contains("level", true) -> "查看最低等级"
        n.contains("mode", true) || n.contains("type", true) -> "方式"
        else -> n
    }

    /** 表单的默认值：名字 → 要提交的值（空列表 = 不提交） */
    fun defaults(items: List<Item>): Map<String, List<String>> = items.associate { it.name to defaultOf(it) }

    fun defaultOf(it: Item): List<String> = when (it.kind) {
        "radio" -> listOfNotNull((it.fields.firstOrNull { f -> f.checked } ?: it.fields.firstOrNull())?.value)
        "switch", "checks" -> it.fields.filter { f -> f.checked }.map { f -> f.value }
        else -> it.fields.map { f -> f.value }
    }

    /** 哪些页签里有和默认值不一样的设置（在页签上打个点） */
    fun changedGroups(items: List<Item>, values: Map<String, List<String>>): Set<String> =
        items.filter { (values[it.name] ?: defaultOf(it)) != defaultOf(it) }.map { it.group }.toSet()

    /**
     * 页签里的显示条件，照网站的交互：
     * - 有「启用…」开关的页签，开关关着时其他选项都收起来（比如「启用投票」）
     * - 下载方式选「积分购买」才显示价格，选「密码下载」才显示密码和提示语
     */
    fun visible(item: Item, all: List<Item>, values: Map<String, List<String>>, packetToggle: String? = null): Boolean {
        val same = all.filter { it.group == item.group }
        if (item.group == PACKET) {
            val g = packetGate(all, packetToggle) ?: return true
            return item == g || !values[g.name].isNullOrEmpty()
        }
        val gate = same.firstOrNull { it.kind == "switch" && it.label.trim().startsWith("启用") }
        if (gate != null && gate != item && values[gate.name].isNullOrEmpty()) return false
        val mode = same.firstOrNull { it.kind == "radio" && it != item && it.fields.any { f -> (f.label ?: "").contains("密码") || (f.label ?: "").contains("积分") } }
        if (mode != null) {
            val sel = values[mode.name]?.firstOrNull()
            val selField = mode.fields.firstOrNull { it.value == sel }
            val selText = ((selField?.label ?: "") + " " + (sel ?: "")).lowercase()
            val n = (item.name + " " + item.label).lowercase()
            val isPrice = n.contains("price") || n.contains("价格") || n.contains("售价") || (n.contains("积分") && !n.contains("下载方式"))
            val isPwd = n.contains("password") || n.contains("密码") || n.contains("hint") || n.contains("提示")
            if (isPrice && !(selText.contains("积分") || selText.contains("point") || selText.contains("coin") || selText.contains("price") || selText.contains("buy"))) return false
            if (isPwd && !(selText.contains("密码") || selText.contains("password") || selText.contains("pwd"))) return false
        }
        return true
    }

    /** 发红包面板的开关：网站标了 data-point-gift-packet-toggle 的那个，没有就是面板里第一个开关 */
    fun packetGate(all: List<Item>, toggleName: String?): Item? {
        val ps = all.filter { it.group == PACKET }
        return ps.firstOrNull { it.name == toggleName } ?: ps.firstOrNull { it.kind == "switch" }
    }

    /** 开关打开时要发的红包；没开就是 null */
    fun packetPlan(all: List<Item>, values: Map<String, List<String>>, pc: PacketCompose?): RedPacket.SendPlan? {
        val ps = all.filter { it.group == PACKET }
        if (ps.isEmpty()) return null
        val gate = packetGate(all, pc?.toggleName)
        if (gate != null && values[gate.name].isNullOrEmpty()) return null
        fun v(it: Item) = (values[it.name] ?: defaultOf(it)).firstOrNull().orEmpty()
        val amountI = ps.firstOrNull { it.name.contains("amount", true) } ?: return null
        val countI = ps.firstOrNull { it.name.contains("count", true) }
        val typeI = ps.firstOrNull { it.name.contains("type", true) }
        val passI = ps.firstOrNull { it.name.contains("pass", true) }
        val replyI = ps.firstOrNull { it != gate && it.kind == "switch" && (it.name.contains("reply", true) || (it.first.label ?: it.label).contains("回帖")) }
        val typeV = typeI?.let { v(it) }.orEmpty()
        val typeLabel = typeI?.let { t -> t.first.options.firstOrNull { it.first == typeV }?.second ?: t.fields.firstOrNull { it.value == typeV }?.label }.orEmpty()
        val lucky = typeV == "lucky" || typeLabel.contains("随机") || typeLabel.contains("拼手气")
        val amount = v(amountI).trim().toIntOrNull() ?: 0
        val count = countI?.let { v(it).trim().toIntOrNull() } ?: 1
        val fee = RedPacket.fee(amount, pc?.rate ?: 0)
        return RedPacket.SendPlan(amount, count, lucky, fee, amount + fee, passI?.let { v(it).trim() }?.ifEmpty { null },
            replyI?.let { !values[it.name].isNullOrEmpty() } ?: false, countI?.first?.max?.toIntOrNull())
    }

    /** 发出去的完整字段：表单里的其他字段（_csrf、隐藏字段）照原样，附加字段换成用户填的值 */
    fun merge(base: List<Pair<String, String>>, items: List<Item>, values: Map<String, List<String>>): MutableList<Pair<String, String>> {
        val names = items.map { it.name }.toSet()
        val out = base.filter { it.first !in names }.toMutableList()
        for (it in items) {
            val v = values[it.name] ?: defaultOf(it)
            val keep = if (it.kind == "list") v.filter { s -> s.isNotBlank() }.ifEmpty { if (v.isEmpty()) v else listOf("") } else v
            keep.forEach { s -> out += it.name to s }
        }
        return out
    }
}
