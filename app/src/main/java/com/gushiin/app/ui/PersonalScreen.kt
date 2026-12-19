package com.gushiin.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gushiin.app.data.Api
import com.gushiin.app.data.FormSpec
import com.gushiin.app.data.Personal
import com.gushiin.app.data.SitePage
import kotlinx.coroutines.launch

private val Gain = Color(0xFF2E9E5B)
private val Loss = Color(0xFFE5484D)

/** 积分 / 钱包 / 动态 / 评审团 / 等级 / 点赞 / 邀请 / API Key 的原生页 */
@Composable
fun PersonalScreen(s: Screen.Personal) {
    val ctx = LocalContext.current
    var path by remember(s.path) { mutableStateOf(s.path) }
    var head by remember(s.path) { mutableStateOf<Personal.Page?>(null) }
    var fallback by remember(s.path) { mutableStateOf<SitePage?>(null) }
    val records = remember(s.path) { mutableStateListOf<Personal.Rec>() }
    var err by remember(s.path) { mutableStateOf<String?>(null) }
    var page by remember(s.path) { mutableStateOf(0) }
    var loading by remember(s.path) { mutableStateOf(false) }
    var moreErr by remember(s.path) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    fun load(p: Int) {
        if (loading) return
        loading = true
        if (p == 1) err = null else moreErr = null
        scope.launch {
            attempt { Api.personal(path, p) }.onSuccess { (pg, fb) ->
                if (p == 1) { head = pg; fallback = fb; records.clear() }
                else head = head?.copy(hasNext = pg.hasNext, lastPage = pg.lastPage ?: head?.lastPage)
                val seen = records.map { it.time + it.action + it.note + it.amount }.toHashSet()
                records.addAll(pg.records.filter { (it.time + it.action + it.note + it.amount) !in seen })
                page = p
                if (p > 1 && pg.records.isEmpty()) head = head?.copy(hasNext = false)
            }.onFailure { e -> if (p == 1) err = e.userMessage() else moreErr = e.userMessage() }
            loading = false
        }
    }
    LaunchedEffect(path) { page = 0; load(1) }
    val h = head
    val nearEnd by remember { derivedStateOf { val l = listState.layoutInfo; (l.visibleItemsInfo.lastOrNull()?.index ?: 0) >= l.totalItemsCount - 4 } }
    LaunchedEffect(nearEnd, page, h?.hasNext) { if (nearEnd && h?.hasNext == true && page > 0 && moreErr == null) load(page + 1) }

    SubScaffold(s.title.ifBlank { h?.title ?: "我的" }, actions = {
        IconButton(onClick = { page = 0; load(1) }) { Icon(Icons.Default.Refresh, "刷新") }
        IconButton(onClick = { Nav.push(Screen.Web(Api.BASE + path, s.title)) }) { Icon(Icons.Default.OpenInBrowser, "用网页打开") }
    }) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when {
                h == null && err != null -> EmptyState("加载失败：$err", Icons.Outlined.CloudOff, "重试") { load(1) }
                h == null -> SkeletonCards(5)
                // 没认出来：只显示通用解析的网页内容，不和原生块混在一起
                fallback != null -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp)) {
                    item {
                        Text("这一页的结构没认出来，下面是网页原始内容；显示不对可以点右上角用网页打开，详细原因在诊断日志里。",
                            Modifier.padding(16.dp, 12.dp), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    item { Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp), shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface) { BlocksView(fallback!!.blocks, Modifier.padding(14.dp)) } }
                }
                else -> LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 28.dp)) {
                    if (h.stats.isNotEmpty() || h.badges.isNotEmpty()) item { StatsHeader(h) }
                    if (h.filters.isNotEmpty()) item {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            h.filters.forEach { f -> FilterChip(selected = f.active, onClick = { if (!f.active) path = f.path }, label = { Text(f.label) }) }
                        }
                    }
                    if (h.progress.isNotEmpty()) item { ProgressCard(h.progress) }
                    h.forms.forEachIndexed { i, f -> item(key = "form$i") { FormSection(f, h.formInfo.getOrNull(i), path) { page = 0; load(1) } } }
                    if (h.topics.isNotEmpty()) safeItems(h.topics, "t", key = { it.id }) { t -> TopicRow(t) }
                    if (records.isNotEmpty() || h.recordsTitle != null) item {
                        SectionTitle(h.recordsTitle ?: when {
                            path.contains("activity") -> "动态"
                            path.contains("wallet") || path.contains("point_gift") -> "收支流水"
                            path.contains("points") -> "积分记录"
                            else -> "记录"
                        }, h.lastPage?.let { if (it > 1) "共 $it 页" else null } ?: h.recordsSub)
                    }
                    var lastDay: String? = null
                    records.forEachIndexed { i, r ->
                        if (r.day != null && r.day != lastDay) {
                            lastDay = r.day
                            item(key = "day$i") { Text(r.day, Modifier.padding(start = 18.dp, top = 12.dp, bottom = 4.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary) }
                        }
                        item(key = "r$i") { RecordRow(r, ctx) }
                    }
                    if (records.isNotEmpty()) item {
                        when {
                            moreErr != null -> CenterMsg("加载失败：$moreErr", "重试") { load(page + 1) }
                            loading -> Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp) }
                            !h.hasNext -> Text("— 已经到底了 —", Modifier.fillMaxWidth().padding(20.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                        }
                    }
                    h.tables.forEachIndexed { i, (cap, rows) -> item(key = "tb$i") { TableCard(cap, rows) } }
                    if (records.isEmpty() && h.topics.isEmpty() && h.empty != null) item { Text(h.empty, Modifier.fillMaxWidth().padding(24.dp), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    if (h.rules.isNotEmpty()) item { RulesCard(h) }
                    if (h.rules.isEmpty() && h.notes.isNotEmpty()) item { NotesCard("说明", h.notes) }
                    items(h.sections) { (t, ps) -> if (ps.isNotEmpty()) NotesCard(t, ps) }
                    if (records.isEmpty() && h.topics.isEmpty() && h.progress.isEmpty() && h.tables.isEmpty() && h.stats.isEmpty() && h.rules.isEmpty() && h.forms.isEmpty() && h.sections.isEmpty() && h.empty == null) item {
                        EmptyState("这一页没有内容")
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(t: String, sub: String? = null) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
        Text(t, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        Spacer(Modifier.weight(1f))
        sub?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun StatsHeader(h: Personal.Page) {
    val cs = MaterialTheme.colorScheme
    val main = h.stats.firstOrNull { it.label.contains("积分") || it.label.contains("余额") || it.label.contains("等级") || it.label.contains("经验") } ?: h.stats.firstOrNull()
    val rest = h.stats.filter { it != main }
    Surface(Modifier.fillMaxWidth().padding(12.dp), shape = RoundedCornerShape(18.dp), color = Color.Transparent) {
        Column(Modifier.background(Brush.linearGradient(listOf(cs.primaryContainer, cs.tertiaryContainer.copy(alpha = .7f)))).padding(18.dp)) {
            if (main != null) {
                Text(main.label, fontSize = 13.sp, color = cs.onPrimaryContainer.copy(alpha = .75f))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(main.value, fontSize = 34.sp, fontWeight = FontWeight.Bold, color = cs.onPrimaryContainer)
                    main.sub?.let { Text(" $it", fontSize = 14.sp, color = cs.onPrimaryContainer, modifier = Modifier.padding(bottom = 6.dp)) }
                }
            }
            if (h.badges.isNotEmpty()) Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                h.badges.forEach { b -> Badge(b) }
            }
            if (rest.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                rest.chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        row.forEach { st ->
                            Column(Modifier.weight(1f)) {
                                Text(st.value + (st.sub?.let { " $it" } ?: ""), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = cs.onPrimaryContainer, maxLines = 1)
                                Text(st.label, fontSize = 12.sp, color = cs.onPrimaryContainer.copy(alpha = .7f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Badge(text: String) {
    val vip = text.contains("VIP")
    val label = if (vip) text.replace(Regex("^VIP\\s*"), "").trim() else text
    Row(Modifier.clip(RoundedCornerShape(20.dp)).background(if (vip) Color(0xFFFFB224) else MaterialTheme.colorScheme.surface.copy(alpha = .6f))
        .padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (vip) { Icon(Icons.Default.WorkspacePremium, null, Modifier.size(14.dp), tint = Color(0xFF3B2600)); Spacer(Modifier.width(4.dp)); Text("VIP", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFF3B2600)) }
        if (label.isNotEmpty()) Text(if (vip) " · $label" else label, fontSize = 12.sp, color = if (vip) Color(0xFF3B2600) else MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun RecordRow(r: Personal.Rec, ctx: android.content.Context) {
    val cs = MaterialTheme.colorScheme
    // 「系统积分变动 · 每日签到」这种，把具体动作放到前面
    val generic = r.action.endsWith("变动") && r.note != null
    val main = if (generic) r.note!! else r.action
    val sub = listOfNotNull(if (generic) r.action else r.note, r.title).joinToString(" · ").ifBlank { null }
    Row(Modifier.fillMaxWidth().clickable(enabled = r.link != null) { r.link?.let { Nav.open(ctx, it) } }.background(cs.surface)
        .padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        val dot = when { r.positive -> Gain; r.negative -> Loss; else -> cs.primary }
        Box(Modifier.size(8.dp).clip(CircleShape).background(dot.copy(alpha = .8f)))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(main, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (sub != null) Text(sub, fontSize = 12.sp, color = if (r.link != null) cs.primary else cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(r.time, fontSize = 11.sp, color = cs.onSurfaceVariant)
        }
        if (r.amount != null) {
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(r.amount, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = if (r.positive) Gain else if (r.negative) Loss else cs.onSurface)
                r.unit?.let { Text(it, fontSize = 11.sp, color = cs.onSurfaceVariant) }
            }
        }
    }
    HorizontalDivider(Modifier.padding(start = 36.dp), color = cs.outlineVariant, thickness = 0.5.dp)
}

@Composable
private fun RulesCard(h: Personal.Page) {
    val cs = MaterialTheme.colorScheme
    SectionTitle(h.rulesTitle ?: "规则")
    Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp), shape = RoundedCornerShape(14.dp), color = cs.surface) {
        Column(Modifier.padding(vertical = 6.dp)) {
            h.rules.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
                    row.forEach { r ->
                        Row(Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(r.action, Modifier.weight(1f), fontSize = 13.sp, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val v = r.value.replace("增加 ", "+").replace("增加", "+").replace("扣减 ", "-").replace("扣减", "-").replace(" 积分", "").replace("积分", "")
                            Text(v, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = when { r.off -> cs.outline; r.positive -> Gain; r.negative -> Loss; else -> cs.onSurface })
                        }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            if (h.notes.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(vertical = 6.dp), color = cs.outlineVariant)
                h.notes.forEach { Text("· $it", Modifier.padding(horizontal = 14.dp, vertical = 3.dp), fontSize = 12.sp, color = cs.onSurfaceVariant, lineHeight = 18.sp) }
            }
        }
    }
}

@Composable
private fun NotesCard(title: String, ps: List<String>) {
    val cs = MaterialTheme.colorScheme
    if (title.isNotBlank()) SectionTitle(title) else Spacer(Modifier.height(8.dp))
    Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp), shape = RoundedCornerShape(14.dp), color = cs.surface) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ps.forEach { Text(it, fontSize = 13.sp, lineHeight = 19.sp) }
        }
    }
}

/** 兑换码、转赠、发红包这类表单：标题取提交按钮的字，点开再填 */
@Composable
private fun FormSection(f: FormSpec, info: Pair<String, String>?, referer: String, onDone: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val submit = f.fields.firstOrNull { it.kind == "submit" || it.kind == "button" }?.let { it.label ?: it.value.ifBlank { null } }
    val title = info?.first?.ifBlank { null } ?: f.fields.firstNotNullOfOrNull { it.group } ?: submit ?: "表单"
    val short = f.fields.count { it.kind !in setOf("hidden", "submit", "button") } <= 2
    var open by remember(f) { mutableStateOf(short) }
    Column {
        Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(start = 16.dp, end = 10.dp, top = 12.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, tint = cs.onSurfaceVariant)
        }
        info?.second?.ifBlank { null }?.let { Text(it, Modifier.padding(horizontal = 16.dp), fontSize = 12.sp, color = cs.onSurfaceVariant, lineHeight = 17.sp) }
        if (open) NativeFormCard(f, Api.BASE + referer, onDone = onDone)
    }
}

@Composable
private fun ProgressCard(ps: List<Personal.Progress>) {
    val cs = MaterialTheme.colorScheme
    SectionTitle("升级进度")
    Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp), shape = RoundedCornerShape(14.dp), color = cs.surface) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ps.forEach { p ->
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(p.label, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        Text(if (p.done) "已达标" else "${p.pct}%", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (p.done) Gain else cs.primary)
                    }
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(progress = { p.pct / 100f }, modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                        color = if (p.done) Gain else cs.primary, trackColor = cs.surfaceVariant)
                    if (p.detail.isNotBlank()) Text(p.detail, fontSize = 11.sp, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
                }
            }
        }
    }
}

@Composable
private fun TableCard(cap: String, rows: List<List<String>>) {
    val cs = MaterialTheme.colorScheme
    SectionTitle(cap.ifBlank { "明细" })
    val cols = rows.maxOf { it.size }
    Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp), shape = RoundedCornerShape(14.dp), color = cs.surface) {
        Column(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp)) {
            rows.forEachIndexed { i, r ->
                Row(Modifier.background(if (i == 0) cs.surfaceVariant.copy(alpha = .6f) else Color.Transparent).padding(vertical = 8.dp)) {
                    (0 until cols).forEach { c ->
                        Text(r.getOrElse(c) { "" }, Modifier.widthIn(min = 72.dp, max = 180.dp).padding(horizontal = 10.dp), fontSize = 12.sp,
                            fontWeight = if (i == 0) FontWeight.SemiBold else FontWeight.Normal, color = if (i == 0) cs.onSurfaceVariant else cs.onSurface)
                    }
                }
                if (i < rows.size - 1) HorizontalDivider(color = cs.outlineVariant, thickness = 0.5.dp)
            }
        }
    }
}
