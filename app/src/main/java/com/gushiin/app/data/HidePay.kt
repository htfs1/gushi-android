package com.gushiin.app.data

/**
 * 2.1.19：支付积分查看隐藏内容（网站 e_hide 插件）。
 *
 * 网页上这是一个普通 <form class="e-hide-form">，插件脚本（e_hide.js）只管「插入隐藏内容」编辑器按钮，
 * 不接管这个表单，所以 App 照表单原样提交：地址、编码、全部字段（含 _csrf）都来自网站的 HTML。
 * 提交后再看网站返回的页面（或重新取帖子）：这块变成「已解锁」才算成功，网站拒绝时原样显示它的话。
 */
object HidePay {
    sealed class Outcome {
        /** 已解锁。posts：网站返回的是帖子页时，里面解析出来的楼层（拿来替换屏幕上的） */
        data class Paid(val posts: List<Post>) : Outcome()
        /** 网站拒绝或没解锁：message 是网站原话，没有原话时是 App 的说明 */
        data class Failed(val message: String) : Outcome()
        /** 网站说成功了，但返回的不是帖子页，要重新取帖子核对 */
        object NeedReload : Outcome()
    }

    /** 确认框上的内容：付给谁、付多少、买的是什么 */
    data class Confirm(val payee: String, val amount: String, val what: String, val siteText: String?)

    fun confirm(h: Block.Hide, author: String, floor: Int?, topicTitle: String?): Confirm = Confirm(
        payee = author.ifBlank { "发布者" },
        amount = h.price?.let { "$it 积分" } ?: (Regex("\\d+\\s*积分").find(h.form?.button.orEmpty())?.value ?: "网站没写明积分数"),
        what = (if (floor == null) "主楼" else "#$floor 楼") + "的「${h.title}」" + (topicTitle?.takeIf { it.isNotBlank() }?.let { "（$it）" } ?: ""),
        siteText = h.tip,
    )

    /** 能不能付：有表单、按钮没禁用、是 POST */
    fun payable(h: Block.Hide): Boolean = !h.unlocked && h.form != null && !h.form.disabled && h.form.method == "post"

    suspend fun pay(h: Block.Hide, postDomId: String, hideIndex: Int, topicId: Long, referer: String): Outcome {
        val f = h.form ?: return Outcome.Failed("这块隐藏内容没有支付表单（可能没登录）")
        if (f.disabled) return Outcome.Failed(h.note ?: "网站把支付按钮禁用了")
        Diag.log("支付积分查看隐藏内容：帖子 $topicId · $postDomId · 第 ${hideIndex + 1} 块 · ${h.price ?: "?"} 积分 · 提交到 ${f.action} · 字段 ${f.fields.joinToString(",") { it.first }}")
        val r = try { Api.submit(f.action, f.fields, referer, multipart = f.multipart) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { return Outcome.Failed("网络出错：${e.message ?: e.javaClass.simpleName}") }
        val out = verdict(r, postDomId, hideIndex, topicId)
        Diag.log("支付积分结果：" + when (out) { is Outcome.Paid -> "已解锁"; is Outcome.Failed -> "失败：${out.message}"; Outcome.NeedReload -> "网站没返回帖子页，重新取帖子核对" })
        return out
    }

    /** 看提交结果（纯函数，测试用） */
    fun verdict(r: SubmitResult, postDomId: String, hideIndex: Int, topicId: Long): Outcome {
        if (!r.ok) return Outcome.Failed(r.message ?: "网站拒绝了，没说原因")
        // JSON 成功（没页面）：要重新取帖子核对
        val page = r.page ?: return Outcome.NeedReload
        val t = runCatching { Parser.topic(page, topicId, r.redirect ?: "${Api.BASE}/topic/$topicId") }.getOrNull()
        val post = t?.posts?.firstOrNull { it.domId == postDomId }
        if (post == null) {
            // 不是帖子页：页面上要是有网站的提示就原样给出来
            flash(page)?.let { return Outcome.Failed(it) }
            return Outcome.NeedReload
        }
        // 还锁着：先用页面上网站的提示，再用表单旁的说明
        val still = check(post, hideIndex) ?: return Outcome.Paid(t.posts)
        return flash(page)?.let { Outcome.Failed(it) } ?: still
    }

    /** 重新取到的楼层里，这块是不是解锁了；解锁了返回 null */
    fun check(post: Post, hideIndex: Int): Outcome.Failed? {
        val hs = hides(post.blocks)
        val h = hs.getOrNull(hideIndex) ?: hs.firstOrNull() ?: return null
        if (h.unlocked) return null
        return Outcome.Failed(h.note ?: "提交后这块还是没解锁，网站没说原因")
    }

    /** 一楼里的全部隐藏块（按出现顺序，含引用、列表里的） */
    fun hides(blocks: List<Block>): List<Block.Hide> = blocks.flatMap { b ->
        when (b) {
            is Block.Hide -> listOf(b)
            is Block.Quote -> hides(b.blocks)
            is Block.ListItem -> hides(b.blocks)
            else -> emptyList()
        }
    }

    /** 网站页面上的提示（错误面板、flash、alert） */
    fun flash(page: String): String? {
        val d = Parser.doc(page)
        return d.select(".form-error-panel p, .form-error-panel, .flash, .alert, .notice-error, .error-message, [role=alert]")
            .firstOrNull { el -> el.parents().none { it.tagName() == "template" } && el.text().isNotBlank() }
            ?.text()?.trim()?.take(200)
    }
}
