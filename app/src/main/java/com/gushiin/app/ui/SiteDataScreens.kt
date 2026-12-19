package com.gushiin.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gushiin.app.data.*
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

private val CN = TimeZone.getTimeZone("Asia/Shanghai")
private fun fmt(p: String) = SimpleDateFormat(p, Locale.US).apply { timeZone = CN }
private fun shiftDay(ymd: String, d: Int): String {
    val f = fmt("yyyyMMdd"); val c = Calendar.getInstance(CN); c.time = f.parse(ymd) ?: Date()
    do { c.add(Calendar.DAY_OF_MONTH, d) } while (c.get(Calendar.DAY_OF_WEEK) == Calendar.SATURDAY || c.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY)
    return f.format(c.time)
}
private fun today() = fmt("yyyyMMdd").format(Date())
private fun iso(ymd: String) = if (ymd.length == 8) "${ymd.substring(0, 4)}-${ymd.substring(4, 6)}-${ymd.substring(6)}" else ymd
private fun clock(t: Long) = if (t > 1_000_000_000L) fmt("HH:mm").format(Date(t * 1000)) else "—"
private fun pct(v: Double?) = v?.let { (if (it > 0) "+" else "") + String.format(Locale.US, "%.2f%%", it) } ?: "—"

@Composable
private fun DateBar(ymd: String, onChange: (String) -> Unit, extra: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onChange(shiftDay(ymd, -1)) }) { Icon(Icons.Default.ChevronLeft, "前一天") }
        Text(iso(ymd), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        IconButton(onClick = { val n = shiftDay(ymd, 1); if (n <= today()) onChange(n) }) { Icon(Icons.Default.ChevronRight, "后一天") }
        TextButton(onClick = { onChange(today()) }) { Text("今天") }
        Spacer(Modifier.weight(1f)); extra()
    }
}

@Composable
internal fun Seg(options: List<Pair<String, String>>, value: String, onPick: (String) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (k, label) -> FilterChip(selected = value == k, onClick = { onPick(k) }, label = { Text(label, fontSize = 13.sp) }) }
    }
}

@Composable
internal fun ErrorBox(msg: String, webPath: String, title: String, retry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Outlined.CloudOff, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.outline)
        Spacer(Modifier.height(8.dp))
        Text(msg, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = retry) { Text("重试") }
            if (msg.contains("登录")) OutlinedButton(onClick = { Nav.push(Screen.Login) }) { Text("去登录") }
            OutlinedButton(onClick = { Nav.push(Screen.Web(Api.BASE + webPath, title)) }) { Text("网页版") }
        }
    }
}

// ====================================================================== 暗盘
@Composable
fun DarkFlowScreen(s: Screen.DarkFlow) {
    var date by remember { mutableStateOf(s.date ?: today()) }
    var mode by remember { mutableStateOf("stock") }
    var sector by remember { mutableStateOf("industry") }
    var sortCol by remember { mutableIntStateOf(5) }
    var dir by remember { mutableIntStateOf(-1) }
    var pageNo by remember { mutableIntStateOf(1) }
    var query by remember { mutableStateOf("") }
    var applied by remember { mutableStateOf("") }
    var data by remember { mutableStateOf<SiteData.DarkPage?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(date, mode, sector, sortCol, dir, pageNo, applied, tick) {
        loading = true; err = null
        val r = attempt { SiteData.darkFlow(Api.json(SiteData.darkFlowPath(date, mode, sector, pageNo, 20, sortCol, dir, applied), "/dark_flow")) }
        r.onSuccess { p ->
            when {
                p.empty && p.latest.isNotBlank() && p.latest != date -> { notice = "${iso(date)}：${p.message.ifBlank { "当天没有数据" }}，已显示最近一个交易日。"; date = p.latest }
                p.empty -> { data = p.copy(rows = emptyList()); err = p.message.ifBlank { "当天没有数据" }; Diag.log("暗盘：$date 无数据（${p.message}）") }
                !p.ok -> { err = "暂时无法获取：${p.message.ifBlank { "接口报错" }}"; Diag.log("暗盘接口 ok=0：${p.message}") }
                p.rows.isEmpty() && p.total > 0 -> { err = "接口有 ${p.total} 条数据却读不出行，接口格式可能变了"; Diag.log("暗盘：解析不出行，total=${p.total}") }
                else -> data = p
            }
        }.onFailure { err = it.userMessage() }
        loading = false
    }
    val cs = MaterialTheme.colorScheme
    SubScaffold("暗盘榜", actions = {
        IconButton(onClick = { tick++ }) { Icon(Icons.Default.Refresh, "刷新") }
        IconButton(onClick = { Nav.push(Screen.Web(Api.BASE + "/dark_flow", "暗盘")) }) { Icon(Icons.Default.OpenInBrowser, "网页版") }
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            DateBar(date, { date = it; pageNo = 1; notice = null }) { if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) }
            Seg(listOf("stock" to "个股", "sector" to "板块"), mode) { mode = it; pageNo = 1; sortCol = if (it == "sector") 4 else 5; dir = -1 }
            if (mode == "sector") Seg(listOf("industry" to "行业板块", "concept" to "概念板块"), sector) { sector = it; pageNo = 1 }
            val sorts = if (mode == "sector") listOf(4 to "暗盘", 5 to "明盘", 6 to "合计", 3 to "涨跌幅", 7 to "活跃度", 8 to "流入家数比")
                else listOf(5 to "暗盘", 6 to "明盘", 7 to "合计", 4 to "涨跌幅", 8 to "活跃度", 3 to "价格")
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("排序", fontSize = 12.sp, color = cs.onSurfaceVariant)
                sorts.forEach { (c, label) ->
                    AssistChip(onClick = { if (sortCol == c) dir = -dir else { sortCol = c; dir = -1 }; pageNo = 1 },
                        label = { Text(label + if (sortCol == c) (if (dir < 0) " ↓" else " ↑") else "", fontSize = 12.sp, color = if (sortCol == c) cs.primary else cs.onSurface) })
                }
            }
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), singleLine = true,
                placeholder = { Text("搜索代码或名称（全部跨页）", fontSize = 13.sp) },
                trailingIcon = { IconButton(onClick = { applied = query; pageNo = 1 }) { Icon(Icons.Default.Search, "搜索") } },
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { applied = query; pageNo = 1 }),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search))
            notice?.let { Text(it, Modifier.fillMaxWidth().background(cs.secondaryContainer).padding(horizontal = 14.dp, vertical = 6.dp), fontSize = 12.sp, color = cs.onSecondaryContainer) }
            val d = data
            when {
                err != null -> ErrorBox(err!!, "/dark_flow", "暗盘") { tick++ }
                d == null -> SkeletonCards(6)
                else -> {
                    Text("数据日期 ${d.date} · 共 ${d.total} ${if (d.mode == "sector") "个板块" else "只股票"} · 本页暗盘 ${SiteData.yi(d.darkSum)} 亿 · 明盘 ${SiteData.yi(d.lightSum)} 亿" +
                        (if (d.updatedAt.isNotBlank()) " · 更新于 ${d.updatedAt}" else "") + if (d.stale) "（缓存）" else "",
                        Modifier.padding(horizontal = 14.dp, vertical = 4.dp), fontSize = 12.sp, color = cs.onSurfaceVariant)
                    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 12.dp)) {
                        if (d.rows.isEmpty()) item { Text("没有匹配的数据", Modifier.padding(24.dp), color = cs.outline) }
                        safeItems(d.rows, "r:", key = { it.rank.toString() + it.code }) { r -> DarkRowCard(r, d.mode == "sector") }
                        item {
                            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                                TextButton(enabled = d.page > 1, onClick = { pageNo = d.page - 1 }) { Text("上一页") }
                                Text("${d.page} / ${d.pages}", fontSize = 13.sp)
                                TextButton(enabled = d.page < d.pages, onClick = { pageNo = d.page + 1 }) { Text("下一页") }
                            }
                        }
                        item { Text("“暗盘资金”由网站用量化模型测算，不构成投资建议。", Modifier.padding(horizontal = 14.dp), fontSize = 11.sp, color = cs.outline) }
                    }
                }
            }
        }
    }
}

@Composable
private fun DarkRowCard(r: SiteData.DarkRow, sector: Boolean) {
    val cs = MaterialTheme.colorScheme
    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).copyMenu(clickEnabled = !sector || r.leaderCode.isNotBlank(), onClick = {
        Nav.push(if (sector) Screen.Stock(r.leaderCode, r.leader) else Screen.Stock(r.code, r.name))
    }) { if (sector) stockCopyItems(r.leaderCode, r.leader) else stockCopyItems(r.code, r.name) }, colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow)) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${r.rank}", Modifier.width(30.dp), fontSize = 13.sp, color = cs.outline, fontWeight = FontWeight.Bold)
                Text(r.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, false))
                Spacer(Modifier.width(6.dp)); Text(r.code, fontSize = 12.sp, color = cs.outline)
                Spacer(Modifier.weight(1f))
                r.price?.let { Text(String.format(Locale.US, "%.2f", it), fontSize = 13.sp); Spacer(Modifier.width(8.dp)) }
                Text(pct(r.change), color = pctColor(r.change, cs.onSurface), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(8.dp))
            Row {
                listOf("暗盘(亿)" to r.dark, "明盘(亿)" to r.light, "合计(亿)" to r.total).forEach { (k, v) ->
                    Column(Modifier.weight(1f)) {
                        Text(k, fontSize = 11.sp, color = cs.onSurfaceVariant)
                        Text(SiteData.yi(v), fontSize = 14.sp, color = pctColor(v, cs.onSurface), fontWeight = FontWeight.Medium)
                    }
                }
                Column(Modifier.weight(0.8f)) {
                    Text("活跃度", fontSize = 11.sp, color = cs.onSurfaceVariant)
                    Text(r.activity?.let { String.format(Locale.US, "%.2f%%", it) } ?: "—", fontSize = 14.sp)
                }
            }
            val foot = if (sector) listOfNotNull(r.inflowRatio?.let { "流入家数 ${String.format(Locale.US, "%.2f%%", it)}" }, r.leader.takeIf { it.isNotBlank() }?.let { "领涨：$it" })
                else listOf(r.industry, r.concept).filter { it.isNotBlank() }
            if (foot.isNotEmpty()) Text(foot.joinToString(" · "), Modifier.padding(top = 6.dp), fontSize = 12.sp, color = cs.onSurfaceVariant)
        }
    }
}

// ====================================================================== 复盘
@Composable
fun ReplayScreen(s: Screen.Replay) {
    var date by remember { mutableStateOf(s.date ?: today()) }
    var view by remember { mutableStateOf("ladder") }
    var plate by remember { mutableStateOf<String?>(null) }
    var data by remember { mutableStateOf<SiteData.Replay?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(date, tick) {
        loading = true; err = null
        attempt { SiteData.replay(Api.json(SiteData.replayPath(iso(date), "counts,ladder,reasons,highlights,withdrawals"), "/market_replay")) }
            .onSuccess { r ->
                data = r
                if (r.ladder.isEmpty() && r.reasons.isEmpty() && r.highlights.isEmpty() && r.withdrawals.isEmpty()) {
                    err = if (r.unavailable.isNotEmpty()) "${iso(date)} 的复盘数据暂未提供，可以换个交易日看看" else "${iso(date)} 没有复盘数据"
                    Diag.log("复盘：${iso(date)} 无数据，不可用的部分 ${r.unavailable}")
                }
            }.onFailure { err = it.userMessage(); data = null }
        loading = false
    }
    val cs = MaterialTheme.colorScheme
    SubScaffold("复盘", actions = {
        IconButton(onClick = { tick++ }) { Icon(Icons.Default.Refresh, "刷新") }
        IconButton(onClick = { Nav.push(Screen.Web(Api.BASE + "/market_replay?date=" + iso(date), "复盘")) }) { Icon(Icons.Default.OpenInBrowser, "网页版") }
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            DateBar(date, { date = it; plate = null }) {
                if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                data?.let { d -> if (d.up != null) { Text("涨停 ", fontSize = 13.sp); Text("${d.up}", color = Up, fontWeight = FontWeight.Bold); Text("  跌停 ", fontSize = 13.sp); Text("${d.down ?: "—"}", color = Down, fontWeight = FontWeight.Bold); Spacer(Modifier.width(8.dp)) } }
            }
            Seg(listOf("ladder" to "涨停天梯", "reasons" to "涨停原因", "highlights" to "盘面亮点", "withdrawals" to "大幅回撤"), view) { view = it }
            val d = data
            when {
                err != null -> ErrorBox(err!!, "/market_replay", "复盘") { tick++ }
                d == null -> SkeletonCards(6)
                else -> LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
                    if (view in d.stale) item { Text("本次数据同步未完成，正在显示该日期上次结果。", Modifier.padding(14.dp, 4.dp), fontSize = 12.sp, color = cs.tertiary) }
                    if (view in d.unavailable) item { Text("这部分数据暂未提供，请稍后刷新或选择其他交易日。", Modifier.padding(14.dp), color = cs.outline) }
                    when (view) {
                        "ladder" -> {
                            if (d.plates.isNotEmpty()) item {
                                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    FilterChip(plate == null, { plate = null }, { Text("全部", fontSize = 12.sp) })
                                    d.plates.forEach { p -> FilterChip(plate == p.id, { plate = if (plate == p.id) null else p.id }, { Text("${p.name} ${p.count}只 · ${SiteData.money(p.amount)}", fontSize = 12.sp) }) }
                                }
                            }
                            val codes = d.plates.firstOrNull { it.id == plate }?.codes
                            val rows = if (codes == null) d.ladder else d.ladder.filter { it.code in codes }
                            val boards = rows.mapNotNull { it.boards }.filter { it >= 1 }.distinct().sortedDescending()
                            if (rows.isEmpty() && view !in d.unavailable) item { Text("当前日期没有涨停天梯数据。", Modifier.padding(14.dp), color = cs.outline) }
                            boards.forEach { n ->
                                val list = rows.filter { it.boards == n }
                                item(key = "b$n") {
                                    Text("${if (n == 1) "首板" else "${n}板"}  ${list.size}只", Modifier.padding(start = 14.dp, top = 12.dp, bottom = 4.dp), fontWeight = FontWeight.Bold, color = Up)
                                }
                                safeItems(list, "l$n:", key = { it.code }) { st ->
                                    ListItem(modifier = Modifier.copyMenu(onClick = { Nav.push(Screen.Stock(st.code, st.name)) }) { stockCopyItems(st.code, st.name) },
                                        headlineContent = { Row(verticalAlignment = Alignment.CenterVertically) { Text(st.name, fontWeight = FontWeight.SemiBold); Spacer(Modifier.width(6.dp)); Text(st.code, fontSize = 12.sp, color = cs.outline); if (st.onePrice) { Spacer(Modifier.width(6.dp)); Badge { Text("一字") } } } },
                                        supportingContent = { Text(st.theme, fontSize = 12.sp) }, trailingContent = { Text(clock(st.time), fontSize = 12.sp, color = cs.onSurfaceVariant) })
                                }
                            }
                        }
                        "reasons" -> {
                            if (d.reasons.isEmpty() && view !in d.unavailable) item { Text("涨停原因正在整理中，可选择其他交易日查看。", Modifier.padding(14.dp), color = cs.outline) }
                            d.reasons.forEachIndexed { gi, g ->
                                item(key = "g$gi") {
                                    Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp)) {
                                        Text("${g.name}  ${g.stocks.size}只", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                        if (g.text.isNotBlank()) Text(g.text, fontSize = 13.sp, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
                                    }
                                }
                                safeItems(g.stocks, "g$gi:", key = { it.code }) { st -> ReasonItem(st) }
                            }
                        }
                        "highlights" -> {
                            if (d.highlights.isEmpty() && view !in d.unavailable) item { Text("当前日期暂无盘面亮点。", Modifier.padding(14.dp), color = cs.outline) }
                            items(d.highlights) { h ->
                                Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow)) {
                                    Column(Modifier.padding(12.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(clock(h.time), fontSize = 12.sp, color = cs.onSurfaceVariant); Spacer(Modifier.width(8.dp))
                                            Text(h.theme, fontWeight = FontWeight.Bold); Spacer(Modifier.width(6.dp))
                                            if (h.tag.isNotBlank()) Text(h.tag, Modifier.clip(RoundedCornerShape(4.dp)).background((if (h.positive) Up else Down).copy(alpha = .12f)).padding(horizontal = 6.dp, vertical = 1.dp), fontSize = 11.sp, color = if (h.positive) Up else Down)
                                        }
                                        if (h.stocks.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            h.stocks.forEach { st -> Text(st.name.ifBlank { st.code }, color = cs.primary, fontSize = 13.sp, modifier = Modifier.copyMenu(onClick = { Nav.push(Screen.Stock(st.code, st.name)) }) { stockCopyItems(st.code, st.name) }) }
                                        }
                                        if (h.text.isNotBlank()) Text(h.text, Modifier.padding(top = 4.dp), fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                        else -> {
                            item { Text("只统计昨日涨停和当日有过涨停或大涨的股票", Modifier.padding(14.dp, 4.dp), fontSize = 12.sp, color = cs.onSurfaceVariant) }
                            if (d.withdrawals.isEmpty() && view !in d.unavailable) item { Text("当前日期无大幅回撤个股。", Modifier.padding(14.dp), color = cs.outline) }
                            safeItems(d.withdrawals, "w:", key = { it.code }) { w ->
                                ListItem(modifier = Modifier.copyMenu(onClick = { Nav.push(Screen.Stock(w.code, w.name)) }) { stockCopyItems(w.code, w.name) },
                                    headlineContent = { Row { Text(w.name, fontWeight = FontWeight.SemiBold); Spacer(Modifier.width(6.dp)); Text(w.code, fontSize = 12.sp, color = cs.outline) } },
                                    supportingContent = { Text(w.theme, fontSize = 12.sp) },
                                    trailingContent = { Column(horizontalAlignment = Alignment.End) { Text(pct(w.change), color = pctColor(w.change, cs.onSurface)); Text("回撤 ${w.drawdown?.let { String.format(Locale.US, "%.2f%%", it) } ?: "—"}", fontSize = 12.sp, color = cs.onSurfaceVariant) } })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReasonItem(st: SiteData.RStock) {
    var open by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 14.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(st.name, fontWeight = FontWeight.SemiBold, color = cs.primary, modifier = Modifier.copyMenu(onClick = { Nav.push(Screen.Stock(st.code, st.name)) }) { stockCopyItems(st.code, st.name) })
            Spacer(Modifier.width(4.dp)); Text(st.code, fontSize = 11.sp, color = cs.outline)
            st.boards?.let { Spacer(Modifier.width(6.dp)); Text("${it}板", fontSize = 12.sp, color = Up) }
            Spacer(Modifier.width(6.dp)); Text(clock(st.time), fontSize = 12.sp, color = cs.onSurfaceVariant)
            Spacer(Modifier.weight(1f)); Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, Modifier.size(18.dp), tint = cs.outline)
        }
        if (st.reason.isNotBlank()) Text(st.reason, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp))
        if (open) Column(Modifier.padding(top = 6.dp).clip(RoundedCornerShape(6.dp)).background(cs.surfaceContainer).padding(10.dp)) {
            if (st.theme.isNotBlank()) Text(st.theme, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Text(st.text.ifBlank { "暂无个股解析" }, fontSize = 13.sp, color = cs.onSurfaceVariant)
        }
    }
}

// ====================================================================== 题材库
@Composable
fun ThemeLibScreen() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var data by remember { mutableStateOf<SiteData.ThemeList?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var onlyLimit by remember { mutableStateOf(false) }
    var sort by remember { mutableStateOf("heat") }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(tick) {
        err = null
        attempt { val (h, u) = Api.html("/theme_library"); u to SiteData.themeList(h) }.onSuccess { (u, t) ->
            when {
                t.gate != null -> { err = t.gate + (if (Session.user.value == null) "（你还没登录）" else ""); Diag.log("题材库：${t.gate}") }
                t.themes.isEmpty() -> { err = "页面里没找到题材列表，页面结构可能变了"; Diag.log("题材库：解析不出题材 · $u") }
                else -> data = t
            }
        }.onFailure { err = it.userMessage() }
    }
    val cs = MaterialTheme.colorScheme
    SubScaffold("题材库", actions = {
        IconButton(onClick = { tick++ }) { Icon(Icons.Default.Refresh, "刷新") }
        IconButton(onClick = { Nav.push(Screen.Web(Api.BASE + "/theme_library", "题材库")) }) { Icon(Icons.Default.OpenInBrowser, "网页版") }
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            val d = data
            when {
                err != null -> ErrorBox(err!!, "/theme_library", "题材库") { tick++ }
                d == null -> SkeletonCards(6)
                else -> {
                    Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Seg(listOf("heat" to "热度", "chg" to "涨幅", "limit" to "涨停"), sort) { sort = it }
                    }
                    Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(onlyLimit, { onlyLimit = it }); Text("只看有涨停", fontSize = 13.sp)
                        Spacer(Modifier.weight(1f)); Text(d.updated, fontSize = 12.sp, color = cs.onSurfaceVariant)
                    }
                    fun lim(t: SiteData.Theme) = Regex("\\d+").find(t.limitUp)?.value?.toIntOrNull() ?: 0
                    val list = d.themes.filter { !onlyLimit || lim(it) > 0 }.let { l ->
                        when (sort) { "chg" -> l.sortedByDescending { it.change ?: -999.0 }; "limit" -> l.sortedByDescending { lim(it) }; else -> l }
                    }
                    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
                        safeItems(list, "t:", key = { it.id }) { t ->
                            Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).clickable { Nav.open(ctx, Api.BASE + "/theme_library_detail/${t.id}") },
                                colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow)) {
                                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("${t.rank ?: ""}", Modifier.width(30.dp), fontWeight = FontWeight.Bold, color = if ((t.rank ?: 99) <= 3) Up else cs.outline)
                                    Column(Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(t.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                            t.tags.forEach { tg -> Spacer(Modifier.width(6.dp)); Text(tg, Modifier.clip(RoundedCornerShape(4.dp)).background(cs.secondaryContainer).padding(horizontal = 5.dp, vertical = 1.dp), fontSize = 11.sp, color = cs.onSecondaryContainer) }
                                            if (t.badge.isNotBlank()) { Spacer(Modifier.width(6.dp)); Text(t.badge, fontSize = 11.sp, color = Up) }
                                        }
                                        Text(listOfNotNull(t.heat.takeIf { it.isNotBlank() }?.let { "热度 $it" }, t.limitUp.takeIf { it.isNotBlank() }?.let { "涨停 $it" }).joinToString(" · "), fontSize = 12.sp, color = cs.onSurfaceVariant)
                                    }
                                    Text(pct(t.change), color = pctColor(t.change, cs.onSurface), fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

