package com.gushiin.app.ui

import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gushiin.app.data.*
import kotlinx.coroutines.launch

// ---------------------------------------------------------------------------- 筛选与排序（网页 factor.html 的工具栏）

class StockFilter(private val keepOrderDefault: Boolean = false) {
    var keyword by mutableStateOf("")
    var sort by mutableStateOf(if (keepOrderDefault) "" else QUANT_SORTS.first().first)
    var onlyWatch by mutableStateOf(false)
    val concepts = mutableStateListOf<String>()
    val active get() = keyword.isNotBlank() || onlyWatch || concepts.isNotEmpty()
    fun clear() { keyword = ""; onlyWatch = false; concepts.clear() }
    fun apply(rows: List<QuantStock>) = filterStocks(rows, keyword, concepts.toSet(), onlyWatch, QuantState.watch.toSet(),
        sort.ifBlank { "change_rate:desc" }, keepOrder = sort.isBlank())
}

/** 概念筛选的候选：当前结果里出现最多的概念，照网页只用这一份结果统计 */
fun topConcepts(rows: List<QuantStock>, n: Int = 20): List<Pair<String, Int>> =
    rows.flatMap { it.blocks.distinct() }.groupingBy { it }.eachCount().entries
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).take(n).map { it.key to it.value }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StockFilterBar(f: StockFilter, rows: List<QuantStock>) {
    val cs = MaterialTheme.colorScheme
    var sortOpen by remember { mutableStateOf(false) }
    var showConcepts by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(f.keyword, { f.keyword = it }, Modifier.weight(1f).heightIn(min = 44.dp), singleLine = true,
                placeholder = { Text("筛选代码或名称", fontSize = 13.sp) }, textStyle = LocalTextStyle.current.copy(fontSize = 14.sp),
                leadingIcon = { Icon(Icons.Default.FilterList, null, Modifier.size(18.dp)) },
                trailingIcon = { if (f.keyword.isNotEmpty()) IconButton(onClick = { f.keyword = "" }) { Icon(Icons.Default.Close, "清空") } },
                shape = RoundedCornerShape(22.dp))
            Spacer(Modifier.width(6.dp))
            Box {
                AssistChip(onClick = { sortOpen = true }, label = { Text(QUANT_SORTS.firstOrNull { it.first == f.sort }?.second ?: "默认顺序", fontSize = 12.sp) },
                    trailingIcon = { Icon(Icons.Default.ArrowDropDown, null, Modifier.size(16.dp)) })
                DropdownMenu(sortOpen, { sortOpen = false }) {
                    QUANT_SORTS.forEach { (k, label) ->
                        DropdownMenuItem(text = { Text(label, fontWeight = if (k == f.sort) FontWeight.Bold else null) }, onClick = { f.sort = k; sortOpen = false })
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(f.onlyWatch, { f.onlyWatch = !f.onlyWatch }, label = { Text("仅看自选", fontSize = 12.sp) },
                leadingIcon = { Icon(if (f.onlyWatch) Icons.Default.Star else Icons.Outlined.StarOutline, null, Modifier.size(15.dp)) })
            FilterChip(showConcepts || f.concepts.isNotEmpty(), { showConcepts = !showConcepts },
                label = { Text(if (f.concepts.isEmpty()) "概念筛选" else "概念 ${f.concepts.size}", fontSize = 12.sp) })
            if (f.active) TextButton(onClick = { f.clear() }) { Text("清除筛选", fontSize = 12.sp) }
        }
        if (showConcepts) {
            val tops = remember(rows) { topConcepts(rows) }
            if (tops.isEmpty()) Text("这份结果里没有概念数据", fontSize = 12.sp, color = cs.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                tops.forEach { (name, n) ->
                    FilterChip(name in f.concepts, { if (name in f.concepts) f.concepts.remove(name) else f.concepts.add(name) },
                        label = { Text("$name $n", fontSize = 12.sp) })
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------- 股票卡片（网页 stock-list-ui.js）

private fun yi(v: Double?): String? = v?.let { if (it >= 1e8) fmtNum(it / 1e8, 0) + "亿" else fmtNum(it / 1e4, 0) + "万" }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuantStockCard(s: QuantStock) {
    // 2.1.15：卡片上要显示的文字先在这里算好，算不出来只把这一张换成错误提示，别的卡片照常显示
    val facts = remember(s) { runCatching { stockCardFacts(s) }.onFailure {
        com.gushiin.app.data.Diag.log("量化卡片显示出错：${s.code} ${it.javaClass.simpleName} ${it.message ?: ""}")
    } }
    facts.getOrNull()?.let { StockCardBody(s, it) } ?: InlineError("这只股票的卡片显示出错（${facts.exceptionOrNull()?.javaClass?.simpleName}），其他股票不受影响")
}

/** 卡片上的文字，纯计算，单元测试可以直接跑 */
class StockCardFacts(val pct: String, val price: String?, val stats: List<Pair<String, String>>, val tags: List<String>, val blocks: String?)

fun stockCardFacts(s: QuantStock) = StockCardFacts(
    pct = fmtPct(s.changeRate),
    price = (s.price ?: s.trade)?.let { fmtNum(it) },
    stats = listOfNotNull(
        s.openRise?.let { "开盘涨幅" to fmtPct(it) }, s.trade?.let { "开盘价" to fmtNum(it) },
        s.entityRate?.let { "实体涨幅" to fmtPct(it) }, s.speedCharge?.let { "速涨率" to fmtNum(it) },
        s.turnoverRate?.let { "换手率" to fmtNum(it) + "%" }, s.themeScore?.let { "龙头分" to fmtNum(it, 1) },
        yi(s.marketValue)?.let { "总市值" to it }, s.boardProbability?.let { "连板概率" to it },
    ),
    tags = s.factorTags.take(6),
    blocks = s.blocks.take(8).joinToString(" · ").ifBlank { null },
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StockCardBody(s: QuantStock, f: StockCardFacts) {
    val cs = MaterialTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            .copyMenu(clickEnabled = !s.masked, onClick = { Nav.push(Screen.Stock(s.code, s.name)) }) { stockCopyItems(s.code, s.name) },
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = cs.surface),
        elevation = CardDefaults.cardElevation(0.5.dp),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(s.name, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (s.resonance) { Spacer(Modifier.width(5.dp)); MiniBadge("共振", Up) }
                        s.ranking?.takeIf { it.isNotBlank() }?.let { Spacer(Modifier.width(5.dp)); MiniBadge(it, cs.secondary) }
                    }
                    Text(s.code, fontSize = 12.sp, color = cs.onSurfaceVariant, fontFamily = FontFamily.Monospace)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(f.pct, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = pctColor(s.changeRate, cs.onSurface))
                    f.price?.let { Text(it, fontSize = 12.sp, color = pctColor(s.changeRate, cs.onSurfaceVariant)) }
                }
                if (!s.masked) WatchButton(s.code, small = true)
            }
            if (f.stats.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    f.stats.forEach { (k, v) ->
                        Row { Text(k, fontSize = 11.5.sp, color = cs.onSurfaceVariant); Spacer(Modifier.width(3.dp)); Text(v, fontSize = 11.5.sp, fontWeight = FontWeight.Medium) }
                    }
                }
            }
            if (f.tags.isNotEmpty() || s.factorCount > 0) {
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (s.factorCount > 0) Chip("${s.factorCount} 个策略命中", Up)
                    f.tags.forEach { Chip(it) }
                }
            }
            f.blocks?.let {
                Spacer(Modifier.height(5.dp))
                Text(it, fontSize = 12.sp, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (s.masked) Text("登录量化平台后可查看代码和个股走势", Modifier.padding(top = 6.dp), fontSize = 11.sp, color = cs.tertiary)
        }
    }
}

/** 原地显示的错误条：某一块出错时用它占位，整个 App 不受影响 */
@Composable
fun InlineError(msg: String) {
    val cs = MaterialTheme.colorScheme
    Text(msg, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).background(cs.errorContainer, RoundedCornerShape(10.dp))
        .padding(horizontal = 12.dp, vertical = 8.dp), fontSize = 12.sp, color = cs.onErrorContainer)
}

/** 自选星标：网页 「+ 自选」。只有用户点了才会向网站提交 */
@Composable
fun WatchButton(code: String, small: Boolean = false) {
    val me = QuantState.me.value
    if (me == null || me.isGuest || !Regex("^\\d{6}$").matches(code)) return
    val on = code in QuantState.watch
    var busy by remember { mutableStateOf(false) }
    val say = toast()
    val scope = rememberCoroutineScope()
    IconButton(onClick = {
        if (busy) return@IconButton
        busy = true
        scope.launch {
            attempt { Quant.watch(code, !on) }.onSuccess { added ->
                if (added) { if (code !in QuantState.watch) QuantState.watch.add(code) } else QuantState.watch.remove(code)
                say(if (added) "已加入自选" else "已移出自选")
            }.onFailure { say("自选没改成：${it.userMessage()}") }
            busy = false
        }
    }, modifier = if (small) Modifier.size(36.dp) else Modifier) {
        Icon(if (on) Icons.Default.Star else Icons.Outlined.StarOutline, if (on) "移出自选" else "加入自选",
            Modifier.size(if (small) 20.dp else 24.dp), tint = if (on) Color(0xFFF5A524) else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ---------------------------------------------------------------------------- 帮我选股（网页 select-stock.html）

private val FEATURED = listOf("趋势为王", "慢慢来")

/** 照网页 renderSelections 的顺序排好卡片：普通策略 → 股票池 → 显眼包 → 趋势为王、慢慢来 */
data class VipCard(val name: String, val hint: String? = null, val meta: String? = null, val note: String? = null, val rows: List<VipRow>)

fun vipCards(b: VipBoard, canSeeHoldings: Boolean, tradingDate: String): List<VipCard> {
    val out = mutableListOf<VipCard>()
    b.strategies.filter { it.name !in FEATURED }.forEach { out += VipCard(it.name, rows = it.rows) }
    b.pool.filter { it.name != "持仓" }.forEach { p ->
        out += VipCard(p.name, meta = if (p.star > 0) "★".repeat(p.star) + "☆".repeat(5 - p.star) else null, note = p.content.ifBlank { null },
            rows = if (p.code.isNotBlank()) listOf(VipRow(p.code, p.stockName, p.createTime, p.pct)) else emptyList())
    }
    if (b.holdings.isNotEmpty()) {
        val date = if (b.holdings.any { it.date == tradingDate }) tradingDate else b.holdings.map { it.date }.filter { it.isNotBlank() }.maxOrNull() ?: ""
        out += VipCard("显眼包", rows = b.holdings.filter { date.isBlank() || it.date == date }.map {
            VipRow(if (canSeeHoldings) it.code else "******", if (canSeeHoldings) it.name else "******", it.createTime, it.pct)
        })
    }
    FEATURED.forEach { n -> b.strategies.firstOrNull { it.name == n }?.let { out += VipCard(it.name, hint = "短线不用看", rows = it.rows) } }
    return out
}

/** 网页 timeLabel：2026-11-13 09:31:00 → 11-13 09:31:00 */
fun vipTime(v: String): String = Regex("^\\d{4}-(\\d{2}-\\d{2})[ T](\\d{2}:\\d{2}:\\d{2})$").find(v.trim())?.let { "${it.groupValues[1]} ${it.groupValues[2]}" } ?: v.trim()

@Composable
fun VipSection() {
    val cs = MaterialTheme.colorScheme
    val l = remember { Loadable { Quant.vip() } }
    val me = QuantState.me.value
    val canSee = me?.capabilities?.contains("view_vip_factor") == true
    LoadableBox(l) { b ->
        val cardsR = remember(b, canSee) { runCatching { vipCards(b, canSee, me?.tradingDate ?: QuantState.date.value ?: "") } }
        val cards = cardsR.getOrElse { emptyList() }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 6.dp)) {
            if (!canSee) item {
                Text("查看完整持仓需要 VIP 因子权限。", Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(8.dp)).background(cs.tertiaryContainer.copy(alpha = .55f)).padding(10.dp), fontSize = 12.sp, color = cs.onTertiaryContainer)
            }
            b.updateTime.takeIf { it.isNotBlank() }?.let { item { Text("更新于 $it", Modifier.padding(horizontal = 16.dp, vertical = 4.dp), fontSize = 12.sp, color = cs.onSurfaceVariant) } }
            cardsR.exceptionOrNull()?.let { e -> item { InlineError("帮我选股这页的数据显示出错（${e.javaClass.simpleName}），其他页签不受影响") } }
            if (cards.isEmpty() && cardsR.isSuccess) item { EmptyState("暂无策略数据") }
            items(cards) { c ->
                SectionCard(c.name, trailing = {
                    c.hint?.let { Text(it, fontSize = 11.sp, color = cs.onSurfaceVariant) }
                    c.meta?.let { Text(it, fontSize = 12.sp, color = Color(0xFFF5A524)) }
                }) {
                    c.note?.let { Text(it, fontSize = 12.5.sp, lineHeight = 18.sp, color = cs.onSurfaceVariant, modifier = Modifier.padding(bottom = 4.dp)) }
                    if (c.rows.isEmpty()) Text("该交易日暂无记录", fontSize = 12.sp, color = cs.onSurfaceVariant)
                    c.rows.forEach { r ->
                        val code6 = Regex("^(\\d{6})(?:\\.[A-Z]+)?$", RegexOption.IGNORE_CASE).find(r.code)?.groupValues?.get(1)
                        Row(Modifier.fillMaxWidth().copyMenu(clickEnabled = code6 != null, onClick = { Nav.push(Screen.Stock(code6!!, r.name)) }) { stockCopyItems(code6, r.name) }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(r.code, fontFamily = FontFamily.Monospace, fontSize = 12.5.sp, color = cs.onSurfaceVariant)
                            Spacer(Modifier.width(8.dp))
                            Text(r.name, Modifier.weight(1f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (r.createTime.isNotBlank()) Text(vipTime(r.createTime), fontSize = 11.sp, color = cs.onSurfaceVariant)
                            r.pct?.let { Spacer(Modifier.width(8.dp)); Text(fmtPct(it), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = pctColor(it, cs.onSurface)) }
                            r.tag?.let { Spacer(Modifier.width(6.dp)); MiniBadge(it, cs.primary) }
                        }
                    }
                }
            }
            item { Disclaimer() }
        }
    }
}

// ---------------------------------------------------------------------------- 概念 / 题材下的股票

@Composable
fun QuantConceptScreen(s: Screen.QuantConcept) {
    val cs = MaterialTheme.colorScheme
    val l = remember(s) { Loadable { if (s.theme) Quant.chartThemeStocks(s.name) else Quant.conceptStocks(s.name, s.date) } }
    val f = remember(s) { StockFilter() }
    SubScaffold(s.name, actions = { IconButton(onClick = { l.load() }) { Icon(Icons.Default.Refresh, "刷新") } }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(bottom = 8.dp)) {
            item {
                Text((if (s.theme) "题材" else "概念") + "「${s.name}」" + (l.value?.let { " · 共 ${it.count} 只" } ?: ""),
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp), fontSize = 13.sp, color = cs.onSurfaceVariant)
            }
            item { StockFilterBar(f, l.value?.stocks ?: emptyList()) }
            stockListItems(l, f)
            item { Disclaimer() }
        }
    }
}

// ---------------------------------------------------------------------------- 个股页：题材 / 基本信息 / 新闻 / 董秘问答

@Composable
fun StockInfoTabs(code: String) {
    val cs = MaterialTheme.colorScheme
    var tab by rememberSaveable(code) { mutableIntStateOf(0) }
    val section = StockInfo.Section.entries[tab]
    val l = remember(code, section) { Loadable { StockInfo.load(code, section) } }
    LaunchedEffect(l) { l.load() }
    val uri = LocalUriHandler.current
    Column(Modifier.fillMaxWidth().background(cs.surface)) {
        TabRow(tab, containerColor = cs.surface, divider = { HorizontalDivider(color = cs.outlineVariant, thickness = 0.5.dp) }) {
            StockInfo.Section.entries.forEachIndexed { i, sec -> Tab(tab == i, { tab = i }, text = { Text(sec.label, fontSize = 13.sp) }) }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
            val v = l.value
            when {
                v != null -> when (v) {
                    is StockInfo.Result.Themes -> if (v.list.isEmpty()) InfoEmpty("暂无题材") else v.list.forEach { t ->
                        Column(Modifier.fillMaxWidth().copyMenu(onClick = { Nav.push(Screen.QuantConcept(t.name, theme = true)) }) {
                            listOfNotNull(CopyItem("复制题材名", t.name), t.reason.takeIf { it.isNotBlank() }?.let { CopyItem("复制题材和说明", "${t.name}\n$it") })
                        }.padding(vertical = 6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(t.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = cs.primary)
                                Spacer(Modifier.weight(1f))
                                Icon(Icons.Default.ChevronRight, "看这个题材的股票", Modifier.size(16.dp), tint = cs.onSurfaceVariant)
                            }
                            if (t.reason.isNotBlank()) Text(t.reason, fontSize = 12.5.sp, lineHeight = 18.sp, color = cs.onSurfaceVariant)
                        }
                        HorizontalDivider(color = cs.outlineVariant.copy(alpha = .5f), thickness = 0.5.dp)
                    }
                    // 基本信息没有点击操作，整块可以长按选一段复制
                    is StockInfo.Result.Basic -> SelectionContainer { Column { v.fields.forEach { f ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Text(f.name, Modifier.width(92.dp), fontSize = 12.5.sp, color = cs.onSurfaceVariant)
                            Text(f.value, Modifier.weight(1f), fontSize = 13.sp, lineHeight = 19.sp)
                        }
                    } } }
                    is StockInfo.Result.NewsList -> if (v.list.isEmpty()) InfoEmpty("暂无新闻") else v.list.forEach { n ->
                        Column(Modifier.fillMaxWidth().copyMenu(clickEnabled = n.link.isNotBlank(), onClick = { runCatching { uri.openUri(n.link) } }) {
                            listOfNotNull(CopyItem("复制标题", n.title), n.link.takeIf { it.isNotBlank() }?.let { CopyItem("复制链接", it) })
                        }.padding(vertical = 7.dp)) {
                            Text(n.title, fontSize = 13.5.sp, lineHeight = 19.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(n.date, fontSize = 11.sp, color = cs.onSurfaceVariant)
                        }
                        HorizontalDivider(color = cs.outlineVariant.copy(alpha = .5f), thickness = 0.5.dp)
                    }
                    is StockInfo.Result.QaList -> if (v.list.isEmpty()) InfoEmpty("暂无董秘问答") else v.list.forEach { q ->
                        var open by remember(q) { mutableStateOf(false) }
                        Column(Modifier.fillMaxWidth().copyMenu(onClick = { open = !open }) {
                            listOf(CopyItem("复制问答", "问：${q.question}\n答：${q.answer}"), CopyItem("复制回答", q.answer))
                        }.padding(vertical = 7.dp)) {
                            Text("问：${q.question}", fontSize = 13.5.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium)
                            Text("答：${q.answer}", fontSize = 13.sp, lineHeight = 19.sp, color = cs.onSurfaceVariant,
                                maxLines = if (open) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis)
                            Text(q.time, fontSize = 11.sp, color = cs.onSurfaceVariant)
                        }
                        HorizontalDivider(color = cs.outlineVariant.copy(alpha = .5f), thickness = 0.5.dp)
                    }
                }
                l.error != null -> TextButton(onClick = { l.load() }) { Text("${section.label}加载失败：${l.error}，点这里重试") }
                else -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 12.dp))
            }
            Text("资料来自东方财富公开接口", Modifier.padding(top = 6.dp), fontSize = 10.5.sp, color = cs.onSurfaceVariant)
        }
    }
}

@Composable
private fun InfoEmpty(t: String) = Text(t, Modifier.padding(vertical = 12.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
