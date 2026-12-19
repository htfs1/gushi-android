package com.gushiin.app.ui

import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable

/**
 * LazyColumn 里同一个 key 出现两次，Compose 会直接抛 IllegalArgumentException，整个 App 闪退。
 * 2.1.14 的量化选股就摔在这里：游客看到的股票代码和名称全是 ******，key 全都一样。
 *
 * 这里把重复的 key 改成「key#2」「key#3」……，空 key 换成位置号；不重复的 key 原样保留，
 * 滚动位置、动画这些靠 key 的行为不变。ns 是这一组的前缀，免得和同一个列表里别的 item 撞上。
 */
fun <T> uniqueKeys(items: List<T>, ns: String = "", key: (T) -> Any?): List<String> {
    val used = HashSet<String>(items.size * 2)
    return items.mapIndexed { i, t ->
        val base = ns + (runCatching { key(t)?.toString() }.getOrNull()?.takeIf { it.isNotBlank() } ?: "@$i")
        var k = base
        var n = 1
        while (!used.add(k)) { n++; k = "$base#$n" }
        k
    }
}

fun <T> LazyListScope.safeItems(
    items: List<T>,
    ns: String = "",
    key: (T) -> Any?,
    contentType: (T) -> Any? = { null },
    itemContent: @Composable LazyItemScope.(T) -> Unit,
) {
    val snapshot = items.toList()
    val keys = uniqueKeys(snapshot, ns, key)
    items(snapshot.size, key = { keys[it] }, contentType = { contentType(snapshot[it]) }) { itemContent(snapshot[it]) }
}

fun <T> LazyListScope.safeItemsIndexed(
    items: List<T>,
    ns: String = "",
    key: (Int, T) -> Any?,
    itemContent: @Composable LazyItemScope.(Int, T) -> Unit,
) {
    val snapshot = items.toList()
    val keys = uniqueKeys(snapshot.withIndex().toList(), ns) { key(it.index, it.value) }
    items(snapshot.size, key = { keys[it] }) { itemContent(it, snapshot[it]) }
}
