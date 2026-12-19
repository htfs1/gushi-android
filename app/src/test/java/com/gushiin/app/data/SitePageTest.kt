package com.gushiin.app.data

import org.junit.Assert.*
import org.junit.Test

/** 站内功能页（复盘、题材库、避雷）的通用原生解析，用真实页面做样本 */
class SitePageTest {
    private fun page(name: String) =
        Parser.sitePage(javaClass.classLoader!!.getResource("site/$name.html")!!.readText(), "https://www.gushi.in/$name")

    private fun dump(p: SitePage) = buildString {
        appendLine("title=${p.title} tabs=${p.tabs.map { it.label }} blocks=${p.blocks.size} forms=${p.forms.size} topics=${p.topics.size}")
        p.blocks.take(12).forEach { appendLine("  " + it.toString().take(160)) }
        p.forms.forEach { f -> appendLine("  form ${f.method} ${f.action} " + f.fields.map { "${it.kind}:${it.name}" }) }
    }

    @Test fun themeLibrary() {
        val p = page("theme_library"); println(dump(p))
        assertTrue(p.title.contains("题材"))
        assertTrue(p.blocks.isNotEmpty())
    }

    @Test fun avoidRisk() {
        val p = page("avoid_risk"); println(dump(p))
        assertTrue(p.blocks.any { it is Block.Table } || p.blocks.size > 3)
    }

    @Test fun marketReplay() {
        val p = page("market_replay"); println(dump(p))
        assertTrue(p.blocks.isNotEmpty() || p.topics.isNotEmpty())
    }
}
