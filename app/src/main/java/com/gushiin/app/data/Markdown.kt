package com.gushiin.app.data

/**
 * 发帖页用的 Markdown 工具：
 * - toHtml：本地预览用的简化转换（标题、引用、代码块、列表、表格、分割线、粗斜删、行内代码、链接、图片），再交给 Parser.content 画成原生块。
 *   最终显示以网站为准。
 * - Edit：工具栏按钮对文字和选区的修改，纯函数，方便测试。
 */
object Markdown {
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    fun inline(src: String): String {
        val codes = ArrayList<String>()
        var s = Regex("`([^`]+)`").replace(src) { codes.add(it.groupValues[1]); "\u0000${codes.size - 1}\u0000" }
        s = esc(s)
        s = Regex("!\\[([^\\]]*)]\\(([^)\\s]+)(?:\\s+&quot;[^)]*&quot;)?\\)").replace(s) { "<img alt=\"${it.groupValues[1]}\" src=\"${it.groupValues[2]}\">" }
        s = Regex("\\[([^\\]]+)]\\(([^)\\s]+)\\)").replace(s) { "<a href=\"${it.groupValues[2]}\">${it.groupValues[1]}</a>" }
        s = Regex("\\*\\*(.+?)\\*\\*|__(.+?)__").replace(s) { "<strong>${it.groupValues[1].ifEmpty { it.groupValues[2] }}</strong>" }
        s = Regex("(?<![*\\w])\\*(?!\\s)(.+?)(?<!\\s)\\*(?!\\*)|(?<![\\w_])_(?!\\s)(.+?)(?<!\\s)_(?![\\w_])").replace(s) { "<em>${it.groupValues[1].ifEmpty { it.groupValues[2] }}</em>" }
        s = Regex("~~(.+?)~~").replace(s) { "<del>${it.groupValues[1]}</del>" }
        s = Regex("\u0000(\\d+)\u0000").replace(s) { "<code>${esc(codes[it.groupValues[1].toInt()])}</code>" }
        return s
    }

    private val ulRe = Regex("^(\\s*)[-*+]\\s+(.*)$")
    private val olRe = Regex("^(\\s*)(\\d+)[.)]\\s+(.*)$")

    fun toHtml(md: String): String {
        val lines = md.replace("\r\n", "\n").split("\n")
        val out = StringBuilder()
        var i = 0
        val para = ArrayList<String>()
        fun flushPara() { if (para.isNotEmpty()) { out.append("<p>").append(para.joinToString("<br>") { inline(it) }).append("</p>"); para.clear() } }
        while (i < lines.size) {
            val line = lines[i]
            val t = line.trim()
            when {
                t.startsWith("```") -> {
                    flushPara()
                    val code = ArrayList<String>(); i++
                    while (i < lines.size && !lines[i].trim().startsWith("```")) { code.add(lines[i]); i++ }
                    out.append("<pre><code>").append(esc(code.joinToString("\n"))).append("</code></pre>")
                }
                t.isEmpty() -> flushPara()
                QuoteEmbed.markerRe.matches(t) -> {
                    flushPara()
                    val m = QuoteEmbed.markerRe.find(t)!!
                    out.append("<p>").append(QuoteEmbed.cardHtml(m.groupValues[1], m.groupValues[2] == "日线")).append("</p>")
                }
                Regex("^#{1,6}\\s").containsMatchIn(t) -> {
                    flushPara()
                    val lv = t.takeWhile { it == '#' }.length
                    out.append("<h$lv>").append(inline(t.drop(lv).trim())).append("</h$lv>")
                }
                Regex("^(-{3,}|\\*{3,}|_{3,})$").matches(t) -> { flushPara(); out.append("<hr>") }
                t.startsWith(">") -> {
                    flushPara()
                    val q = ArrayList<String>()
                    while (i < lines.size && lines[i].trim().startsWith(">")) { q.add(lines[i].trim().removePrefix(">").removePrefix(" ")); i++ }
                    out.append("<blockquote>").append(toHtml(q.joinToString("\n"))).append("</blockquote>"); continue
                }
                t.startsWith("|") && i + 1 < lines.size && Regex("^\\|?\\s*:?-{2,}").containsMatchIn(lines[i + 1].trim()) -> {
                    flushPara()
                    fun cells(l: String) = l.trim().trim('|').split("|").map { it.trim() }
                    out.append("<table><tr>").append(cells(line).joinToString("") { "<th>${inline(it)}</th>" }).append("</tr>")
                    i += 2
                    while (i < lines.size && lines[i].trim().startsWith("|")) { out.append("<tr>").append(cells(lines[i]).joinToString("") { "<td>${inline(it)}</td>" }).append("</tr>"); i++ }
                    out.append("</table>"); continue
                }
                ulRe.matches(line) || olRe.matches(line) -> {
                    flushPara()
                    val ordered = olRe.matches(line)
                    out.append(if (ordered) "<ol>" else "<ul>")
                    while (i < lines.size && (if (ordered) olRe.matches(lines[i]) else ulRe.matches(lines[i]))) {
                        val text = if (ordered) olRe.find(lines[i])!!.groupValues[3] else ulRe.find(lines[i])!!.groupValues[2]
                        out.append("<li>").append(inline(text)).append("</li>"); i++
                    }
                    out.append(if (ordered) "</ol>" else "</ul>"); continue
                }
                else -> para.add(line)
            }
            i++
        }
        flushPara()
        return out.toString()
    }

    /** 编辑结果：新文字和新选区 */
    data class Result(val text: String, val selStart: Int, val selEnd: Int)

    object Edit {
        /** 用前后缀包住选区；没选中时插入占位字并选中它 */
        fun wrap(text: String, s: Int, e: Int, pre: String, post: String = pre, placeholder: String = "文字"): Result {
            val a = minOf(s, e).coerceIn(0, text.length); val b = maxOf(s, e).coerceIn(0, text.length)
            val inner = text.substring(a, b).ifEmpty { placeholder }
            val nt = text.substring(0, a) + pre + inner + post + text.substring(b)
            return Result(nt, a + pre.length, a + pre.length + inner.length)
        }

        private fun lineStart(text: String, pos: Int) = text.lastIndexOf('\n', (pos - 1).coerceAtLeast(-1)).let { if (pos == 0) 0 else it + 1 }

        /** 给选中的每一行加前缀（标题、引用、列表）。有序列表按行编号 */
        fun prefixLines(text: String, s: Int, e: Int, prefix: String, numbered: Boolean = false): Result {
            val a = minOf(s, e).coerceIn(0, text.length); val b = maxOf(s, e).coerceIn(0, text.length)
            val ls = lineStart(text, a)
            val le = text.indexOf('\n', b).let { if (it < 0) text.length else it }
            val block = text.substring(ls, le).split("\n")
            val nb = block.mapIndexed { idx, l -> (if (numbered) "${idx + 1}. " else prefix) + l }.joinToString("\n")
            val nt = text.substring(0, ls) + nb + text.substring(le)
            return Result(nt, ls + nb.length, ls + nb.length)
        }

        /** 在光标处插入一段块级内容（代码块、表格、分割线、上传返回的 Markdown），前后自动补空行 */
        fun insertBlock(text: String, s: Int, e: Int, block: String): Result {
            val a = minOf(s, e).coerceIn(0, text.length); val b = maxOf(s, e).coerceIn(0, text.length)
            val before = text.substring(0, a); val after = text.substring(b)
            val lead = when { before.isEmpty() || before.endsWith("\n\n") -> ""; before.endsWith("\n") -> "\n"; else -> "\n\n" }
            val trail = when { after.startsWith("\n") -> ""; else -> "\n" }
            val ins = lead + block.trim('\n') + trail
            return Result(before + ins + after, a + ins.length, a + ins.length)
        }

        fun insert(text: String, s: Int, e: Int, piece: String): Result {
            val a = minOf(s, e).coerceIn(0, text.length); val b = maxOf(s, e).coerceIn(0, text.length)
            return Result(text.substring(0, a) + piece + text.substring(b), a + piece.length, a + piece.length)
        }

        fun codeBlock(text: String, s: Int, e: Int): Result {
            val a = minOf(s, e).coerceIn(0, text.length); val b = maxOf(s, e).coerceIn(0, text.length)
            val inner = text.substring(a, b).ifEmpty { "代码" }
            return insertBlock(text, a, b, "```\n$inner\n```")
        }

        fun link(text: String, s: Int, e: Int, url: String = "https://"): Result {
            val r = wrap(text, s, e, "[", "]($url)", "链接文字")
            return r
        }

        const val TABLE = "| 列 1 | 列 2 | 列 3 |\n| --- | --- | --- |\n|  |  |  |"
        const val RULE = "---"
    }
}
