package com.gushiin.app.data

/**
 * 编辑器工具栏的按钮和顺序，照网站编辑器（发帖页 /topic_edit 和帖子底部「发表回复」框是同一个编辑器）。
 * 2026-12-19 用 HTFS 打开 /topic/2064 的回复框看到的按钮，从左到右：
 * 粗体、斜体、删除线、标题、引用、行内代码、代码块、无序列表、有序列表、插入链接、插入图片、插入表格、分割线、
 * 插入股票行情、表情、实时预览、全屏；输入框右下角另有「上传附件」。
 */
object EditorTools {
    enum class Tool(val title: String) {
        BOLD("粗体"), ITALIC("斜体"), STRIKE("删除线"), HEADING("标题"), QUOTE("引用"),
        CODE("行内代码"), CODE_BLOCK("代码块"), UL("无序列表"), OL("有序列表"),
        LINK("插入链接"), IMAGE("插入图片"), TABLE("插入表格"), HR("分割线"),
        STOCK("插入股票行情"), EMOJI("表情"), PREVIEW("实时预览"), FULLSCREEN("全屏"), ATTACH("上传附件"),
    }

    /** 网站回复框工具栏的按钮标题（含右下角的上传附件），测试拿它对照 */
    val WEB_REPLY = listOf("粗体", "斜体", "删除线", "标题", "引用", "行内代码", "代码块", "无序列表", "有序列表",
        "插入链接", "插入图片", "插入表格", "分割线", "插入股票行情", "表情", "实时预览", "全屏", "上传附件")

    /**
     * 要显示的按钮。full=false 只留插图和表情（老的精简模式）；stocks 控制插入股票行情；
     * preview / fullscreen 只有调用方能处理时才放（发帖页自己有「编辑 / 预览」切换，不再放预览按钮）。
     */
    fun tools(full: Boolean = true, stocks: Boolean = true, preview: Boolean = false, fullscreen: Boolean = false): List<Tool> =
        Tool.values().filter { t ->
            when (t) {
                Tool.IMAGE, Tool.EMOJI -> true
                Tool.STOCK -> stocks
                Tool.PREVIEW -> preview
                Tool.FULLSCREEN -> fullscreen
                else -> full
            }
        }

    /** 回复框用的一整排：和网站回复框一模一样 */
    val REPLY: List<Tool> get() = tools(full = true, stocks = true, preview = true, fullscreen = true)

    /** 回复框「全屏」时输入框的高度：屏幕的一半，但不少于 220dp、不超过 520dp */
    fun fullscreenHeightDp(screenDp: Int): Int = (screenDp / 2).coerceIn(220, 520)
}
