package com.gushiin.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.1.21：发帖必须带 view_level（网站不带就报「请选择有效的查看等级」） */
class V2121Test {
    private fun spec(vararg extra: FormField) = FormSpec("/topic/create", "post", listOf(
        FormField("_csrf", "hidden", "t"),
        FormField("node_id", "select", "1", options = listOf("1" to "最好的地方", "6" to "社区共建")),
        FormField("title", "text", ""),
        FormField("content", "textarea", ""),
    ) + extra)

    @Test fun nodeIdIsForum() {
        assertEquals("node_id", Api.forumField(spec())?.name)
    }

    @Test fun missingViewLevelGetsTabAndDefault() {
        val items = TopicExtras.items(spec())
        val lv = items.single { it.name == "view_level" }
        assertEquals("等级权限", lv.group)
        assertEquals(6, lv.first.options.size)
        val out = TopicExtras.ensureViewLevel(TopicExtras.merge(listOf("_csrf" to "t"), items, TopicExtras.defaults(items)))
        assertEquals(listOf("0"), out.filter { it.first == "view_level" }.map { it.second })
    }

    @Test fun pageViewLevelKeptAndChosenValueSent() {
        val f = FormField("view_level", "select", "0", options = TopicExtras.VIEW_LEVEL_OPTIONS, group = "等级权限")
        val items = TopicExtras.items(spec(f))
        assertEquals(1, items.count { it.name == "view_level" })
        val out = TopicExtras.ensureViewLevel(TopicExtras.merge(listOf("_csrf" to "t"), items, mapOf("view_level" to listOf("3"))))
        assertEquals(listOf("3"), out.filter { it.first == "view_level" }.map { it.second })
    }

    @Test fun blankBecomesZero() {
        val out = TopicExtras.ensureViewLevel(mutableListOf("view_level" to "", "title" to "x"))
        assertTrue(out.contains("view_level" to "0"))
        assertEquals(1, out.count { it.first == "view_level" })
    }
}
