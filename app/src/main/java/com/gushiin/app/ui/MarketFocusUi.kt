package com.gushiin.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gushiin.app.data.Api
import com.gushiin.app.data.MarketFocus

private fun dirColor(dir: Int, neutral: Color) = when { dir > 0 -> Up; dir < 0 -> Down; else -> neutral }

/** 打开个股：有代码走原生个股页，否则交给站内路由 */
private fun openStock(ctx: android.content.Context, s: MarketFocus.Stock) {
    when {
        s.code != null -> Nav.push(Screen.Stock(s.code, s.name))
        s.url != null -> Nav.open(ctx, s.url)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StockChips(stocks: List<MarketFocus.Stock>) {
    if (stocks.isEmpty()) return
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        stocks.forEach { s ->
            val c = dirColor(s.dir, cs.onSurfaceVariant)
            Row(
                Modifier.clip(RoundedCornerShape(6.dp)).background(c.copy(alpha = .09f))
                    .copyMenu(clickEnabled = s.code != null || s.url != null, onClick = { openStock(ctx, s) }) { stockCopyItems(s.code, s.name) }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(s.name, fontSize = 13.sp, color = cs.onSurface)
                if (!s.rate.isNullOrBlank()) Text(" " + s.rate, fontSize = 13.sp, color = c, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** 行情页里的「炒作风向」卡片 */
@Composable
fun MarketFocusCard(reload: Int) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val uid = Session.user.value?.id
    var card by remember { mutableStateOf<MarketFocus.Card?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var tab by rememberSaveable { mutableStateOf<String?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    var offline by remember { mutableStateOf(false) }
    LaunchedEffect(reload, tick, uid) {
        loading = true; err = null
        attempt { Api.marketFocus() }
            .onSuccess { offline = false }
            .onFailure { offline = it is com.gushiin.app.data.MarketFocusOffline }
            .onSuccess { card = it; if (tab == null || it.tabs.none { t -> t.key == tab }) tab = it.defaultTab.takeIf { k -> it.tabs.any { t -> t.key == k } } ?: it.tabs.firstOrNull()?.key }
            .onFailure { err = it.userMessage(); card = null }
        loading = false
    }
    // 网站下线了这个板块：只留一行小字，不占地方
    if (offline && card == null) {
        Text("炒作风向：网站已暂停这个板块", Modifier.padding(horizontal = 4.dp), fontSize = 12.sp, color = cs.outline)
        return
    }
    Card(colors = CardDefaults.cardColors(containerColor = cs.surface)) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("炒作风向", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                card?.updated?.let { Text(it, fontSize = 12.sp, color = cs.onSurfaceVariant) }
            }
            val c = card
            when {
                c == null && loading -> Text("加载中…", Modifier.padding(top = 8.dp), color = cs.onSurfaceVariant, fontSize = 14.sp)
                c == null -> {
                    Text(err ?: "暂无数据", Modifier.padding(top = 8.dp), color = cs.onSurfaceVariant, fontSize = 14.sp)
                    Row(Modifier.padding(top = 4.dp)) {
                        if (Session.user.value == null) TextButton(onClick = { Nav.push(Screen.Login) }) { Text("去登录") }
                        TextButton(onClick = { tick++ }) { Text("重试") }
                    }
                }
                else -> {
                    if (c.tabs.size > 1) {
                        Row(Modifier.padding(top = 8.dp)) { Seg(c.tabs.map { it.key to it.label }, tab ?: c.defaultTab) { tab = it } }
                    }
                    c.closed?.let { Text(it, Modifier.padding(top = 8.dp), color = cs.onSurfaceVariant, fontSize = 13.sp) }
                    val cur = c.tabs.firstOrNull { it.key == tab } ?: c.tabs.firstOrNull()
                    if (cur == null || cur.items.isEmpty()) {
                        Text(cur?.empty ?: "这一栏暂时没有内容", Modifier.padding(vertical = 12.dp), color = cs.onSurfaceVariant, fontSize = 14.sp)
                    }
                    cur?.items?.forEachIndexed { i, it ->
                        if (i > 0) HorizontalDivider(Modifier.padding(vertical = 2.dp), color = cs.outlineVariant.copy(alpha = .5f))
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = it.url != null) { it.url?.let { u -> Nav.open(ctx, u) } }
                                .padding(vertical = 8.dp),
                        ) {
                            val idx = it.index ?: "${i + 1}"
                            Text(idx, Modifier.width(24.dp), fontWeight = FontWeight.Bold, color = if (i < 3) Up else cs.outline, fontSize = 15.sp)
                            Column(Modifier.weight(1f)) {
                                Text(it.title, fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 21.sp)
                                Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                                    it.theme?.let { th -> Chip(th, Up) ; Spacer(Modifier.width(6.dp)) }
                                    it.time?.let { tm -> Text(tm, fontSize = 12.sp, color = cs.onSurfaceVariant) }
                                }
                                it.summary?.let { s -> Text(s, Modifier.padding(top = 4.dp), fontSize = 13.sp, color = cs.onSurfaceVariant, lineHeight = 19.sp, maxLines = 4, overflow = TextOverflow.Ellipsis) }
                                StockChips(it.stocks)
                            }
                        }
                    }
                    Text("内容来自牛来股市社区，仅供参考，不构成投资建议", Modifier.padding(top = 8.dp), fontSize = 11.sp, color = cs.outline)
                }
            }
        }
    }
}

/** 炒作风向条目详情 */
@Composable
fun MarketFocusDetailScreen(s: Screen.MarketFocusDetail) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var data by remember { mutableStateOf<MarketFocus.Detail?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(tick) {
        err = null
        attempt { Api.marketFocusDetail(s.path) }.onSuccess { data = it }.onFailure { err = it.userMessage() }
    }
    SubScaffold(s.title, actions = {
        IconButton(onClick = { tick++ }) { Icon(Icons.Default.Refresh, "刷新") }
        IconButton(onClick = { Nav.push(Screen.Web(Api.BASE + s.path, s.title)) }) { Icon(Icons.Default.OpenInBrowser, "网页版") }
    }) { pad ->
        val d = data
        Box(Modifier.padding(pad).fillMaxSize()) {
            when {
                err != null -> ErrorBox(err!!, s.path, s.title) { tick++ }
                d == null -> SkeletonCards(4)
                else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                    Text(d.title, fontSize = 20.sp, fontWeight = FontWeight.Bold, lineHeight = 28.sp)
                    d.meta?.let { Text(it, Modifier.padding(top = 6.dp), fontSize = 12.sp, color = cs.onSurfaceVariant) }
                    d.lead?.let {
                        Text(it, Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(cs.surfaceContainerLow).padding(12.dp),
                            fontSize = 14.sp, lineHeight = 22.sp)
                    }
                    if (d.blocks.isNotEmpty()) BlocksView(d.blocks, Modifier.padding(top = 12.dp))
                    if (d.stocks.isNotEmpty()) {
                        Text(d.stocksTitle ?: "相关个股", Modifier.padding(top = 18.dp, bottom = 6.dp), fontWeight = FontWeight.SemiBold)
                        d.stocks.forEach { st ->
                            Card(Modifier.fillMaxWidth().padding(vertical = 4.dp).copyMenu(clickEnabled = st.code != null || st.url != null, onClick = { openStock(ctx, st) }) { stockCopyItems(st.code, st.name) },
                                colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow)) {
                                Column(Modifier.padding(12.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(st.name, Modifier.weight(1f), fontWeight = FontWeight.Medium)
                                        st.code?.let { Text(it, fontSize = 12.sp, color = cs.onSurfaceVariant); Spacer(Modifier.width(8.dp)) }
                                        st.rate?.let { Text(it, color = dirColor(st.dir, cs.onSurfaceVariant), fontWeight = FontWeight.SemiBold) }
                                    }
                                    st.desc?.let { Text(it, Modifier.padding(top = 4.dp), fontSize = 13.sp, color = cs.onSurfaceVariant, lineHeight = 19.sp) }
                                }
                            }
                        }
                    }
                    if (d.identity.isNotEmpty()) {
                        Column(Modifier.padding(top = 16.dp).fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(cs.surfaceContainerLow).padding(12.dp)) {
                            d.identity.forEach { (k, v) ->
                                Row(Modifier.padding(vertical = 2.dp)) { Text(k, Modifier.width(88.dp), fontSize = 13.sp, color = cs.onSurfaceVariant); Text(v, fontSize = 13.sp) }
                            }
                            d.identityTip?.let { Text(it, Modifier.padding(top = 4.dp), fontSize = 12.sp, color = cs.outline) }
                        }
                    }
                    d.note?.let { Text(it, Modifier.padding(top = 16.dp), fontSize = 12.sp, color = cs.outline) }
                    Text("仅供参考，不构成投资建议", Modifier.padding(top = 8.dp, bottom = 24.dp), fontSize = 11.sp, color = cs.outline)
                }
            }
        }
    }
}
