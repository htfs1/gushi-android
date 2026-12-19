@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.gushiin.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gushiin.app.data.*
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.Locale

/** 量化选股页的状态放在 App 级：切底栏再回来不用重新加载 */
object QuantState {
    val me = mutableStateOf<QuantMe?>(null)
    val meError = mutableStateOf<String?>(null)
    /** 2.1.16：后台自动登录失败的原因（被拒、人机验证、网络），显示在量化页顶上和量化登录页里；成功或手动登录后清掉 */
    val autoNote = mutableStateOf<String?>(null)
    val autoBusy = mutableStateOf(false)
    val section = mutableIntStateOf(0)
    val dates = mutableStateListOf<String>()
    val date = mutableStateOf<String?>(null)
    val factors = mutableStateListOf<QuantFactor>()
    val counts = mutableStateMapOf<String, Int>()
    val selected = mutableStateOf<String?>(null)
    /** 登录 / 退出 / 换日期后加一，各区块据此重新加载 */
    val generation = mutableIntStateOf(0)
    val loading = mutableStateOf(false)
    val error = mutableStateOf<String?>(null)
    val filter = StockFilter()
    val resonanceFilter = StockFilter(keepOrderDefault = true)
    /** 自选股代码：来自 me.watchlist，点星标后本地跟着改 */
    val watch = mutableStateListOf<String>()

    fun refreshAll() {
        if (loading.value) return
        loading.value = true; error.value = null
        AppScope.scope.launch {
            try {
                coroutineScope {
                    val m = async { attempt { Quant.me() } }
                    val meta = async { attempt { Quant.tradingMeta() } }
                    val f = async { attempt { Quant.factors() } }
                    m.await().mapCatching { v ->
                        // 量化平台没登录时，用保存的账号密码（量化平台单独存的，没有就用社区那组）在后台登录
                        if (v.isGuest) autoLogin(force = false) ?: v else v
                    }.onSuccess { me.value = it; meError.value = null; watch.clear(); watch.addAll(it.watchlist) }.onFailure { meError.value = it.userMessage() }
                    meta.await().onSuccess { (d, list) ->
                        dates.clear(); dates.addAll(list.take(30))
                        if (date.value == null) date.value = d.ifBlank { list.firstOrNull() }
                    }
                    f.await().onSuccess { list -> factors.clear(); factors.addAll(list) }.onFailure { error.value = it.userMessage() }
                }
                attempt { Quant.strategyCounts(date.value) }.onSuccess { counts.clear(); counts.putAll(it) }
                if (selected.value == null) selected.value = factors.firstOrNull()?.id
                generation.intValue++
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: Exception) {
                error.value = "量化平台加载出错：" + e.userMessage()
                com.gushiin.app.data.Diag.log("量化 refreshAll 出错：" + e.javaClass.simpleName + " " + (e.message ?: ""))
            } finally { loading.value = false }
        }
    }

    /** 后台自动登录一次。成功返回登录后的账号；失败把原因写进 autoNote，返回 null */
    suspend fun autoLogin(force: Boolean): QuantMe? {
        autoBusy.value = true
        try {
            // 2.1.17：和个股页的自动登录走同一个入口（QuantGate），同一时间只提交一次
            if (Api.appCtx == null) return null
            return when (val r = com.gushiin.app.data.QuantGate.autoLogin(force)) {
                is SavedLogin.QuantAuto.Ok -> { autoNote.value = null; r.me }
                is SavedLogin.QuantAuto.Failed -> { autoNote.value = r.text; null }
                is SavedLogin.QuantAuto.Skipped -> { if (force) autoNote.value = "没有自动登录：${r.why}"; null }
            }
        } finally { autoBusy.value = false }
    }

    /** 量化页「重试自动登录」：不管冷却，立刻再试一次，成功后整页重新加载 */
    fun retryAutoLogin() {
        if (autoBusy.value) return
        AppScope.scope.launch {
            val m = autoLogin(force = true) ?: return@launch
            me.value = m; watch.clear(); watch.addAll(m.watchlist); refreshAll()
        }
    }

    fun changeDate(d: String) {
        date.value = d
        AppScope.scope.launch { attempt { Quant.strategyCounts(d) }.onSuccess { counts.clear(); counts.putAll(it) } }
        generation.intValue++
    }

    /** 策略列表：网站的策略 + 大市值（接口给出了计数才显示） */
    fun strategies(): List<QuantFactor> =
        factors.map { it.copy(count = counts[it.id] ?: it.count) } +
            (if (counts.containsKey(Quant.BIGCAP)) listOf(QuantFactor(Quant.BIGCAP, "大市值", "🏦", counts[Quant.BIGCAP])) else emptyList())
}

fun pctColor(v: Double?, neutral: Color): Color = when { v == null -> neutral; v > 0 -> Up; v < 0 -> Down; else -> neutral }
fun fmtPct(v: Double?): String = if (v == null) "--" else (if (v > 0) "+" else "") + String.format(Locale.US, "%.2f%%", v)
fun fmtNum(v: Double?, digits: Int = 2): String = if (v == null) "--" else String.format(Locale.US, "%.${digits}f", v)

@Composable
fun QuantTab() {
    val cs = MaterialTheme.colorScheme
    LaunchedEffect(Unit) { if (QuantState.me.value == null && QuantState.factors.isEmpty()) QuantState.refreshAll() }
    val sections = listOf("策略选股", "多策略共振", "帮我选股", "市场情绪", "热门股")
    Column(Modifier.fillMaxSize()) {
        QuantAccountBar()
        ScrollableTabRow(QuantState.section.intValue, containerColor = cs.surface, edgePadding = 8.dp, divider = { HorizontalDivider(color = cs.outlineVariant, thickness = 0.5.dp) }) {
            sections.forEachIndexed { i, s -> Tab(QuantState.section.intValue == i, { QuantState.section.intValue = i }, text = { Text(s) }) }
        }
        val gen = QuantState.generation.intValue
        Box(Modifier.weight(1f)) {
            key(gen) {
                when (QuantState.section.intValue) {
                    0 -> StrategySection()
                    1 -> ResonanceSection()
                    2 -> VipSection()
                    3 -> OverviewSection()
                    else -> HotSection()
                }
            }
        }
    }
}

@Composable
private fun QuantAccountBar() {
    val cs = MaterialTheme.colorScheme
    val me = QuantState.me.value
    Row(Modifier.fillMaxWidth().background(cs.surface).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Surface(Modifier.weight(1f).height(40.dp).clickable { Nav.push(Screen.StockSearch) }, shape = RoundedCornerShape(20.dp), color = cs.surfaceVariant.copy(alpha = .7f)) {
            Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Search, null, Modifier.size(18.dp), tint = cs.onSurfaceVariant)
                Spacer(Modifier.width(8.dp))
                Text("搜股票代码、名称或拼音", color = cs.onSurfaceVariant, fontSize = 14.sp)
            }
        }
        Spacer(Modifier.width(8.dp))
        when {
            me == null -> IconButton(onClick = { QuantState.refreshAll() }) { Icon(Icons.Default.Refresh, "刷新") }
            me.isGuest -> FilledTonalButton(onClick = { Nav.push(Screen.QuantLogin) }, contentPadding = PaddingValues(horizontal = 12.dp)) {
                Icon(Icons.Outlined.Lock, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("登录")
            }
            else -> AssistChip(onClick = { Nav.push(Screen.QuantLogin) }, label = { Text(me.username.ifBlank { me.roleName }, maxLines = 1) },
                leadingIcon = { Icon(Icons.Default.Person, null, Modifier.size(16.dp)) })
        }
    }
    if (me != null && me.isGuest) {
        Row(Modifier.fillMaxWidth().background(cs.tertiaryContainer.copy(alpha = .55f)).clickable { Nav.push(Screen.QuantLogin) }.padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("未登录量化平台：股票代码和名称显示为 ******，登录后显示完整数据", Modifier.weight(1f), fontSize = 12.sp, color = cs.onTertiaryContainer)
            Icon(Icons.Default.ChevronRight, null, Modifier.size(18.dp), tint = cs.onTertiaryContainer)
        }
    }
    QuantState.autoNote.value?.let { note ->
        if (me == null || me.isGuest) Row(Modifier.fillMaxWidth().background(cs.errorContainer).padding(start = 14.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(note, Modifier.weight(1f), fontSize = 12.sp, color = cs.onErrorContainer, lineHeight = 16.sp)
            TextButton(onClick = { QuantState.retryAutoLogin() }, enabled = !QuantState.autoBusy.value) { Text(if (QuantState.autoBusy.value) "登录中…" else "重试", fontSize = 12.sp) }
        }
    }
    QuantState.meError.value?.let { e ->
        if (me == null) Text("连不上量化平台：$e", Modifier.fillMaxWidth().background(cs.errorContainer).padding(horizontal = 14.dp, vertical = 6.dp), fontSize = 12.sp, color = cs.onErrorContainer)
    }
}

@Composable
fun Disclaimer() {
    Text("数据来自牛来量化平台（i.gushi.in），仅供参考，不构成投资建议。股市有风险，投资需谨慎。",
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp), fontSize = 11.sp, lineHeight = 16.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DatePickerRow() {
    val dates = QuantState.dates
    val cur = QuantState.date.value
    var open by remember { mutableStateOf(false) }
    if (dates.isEmpty()) return
    Box {
        AssistChip(onClick = { open = true }, label = { Text(cur ?: "日期") }, leadingIcon = { Icon(Icons.Default.DateRange, null, Modifier.size(16.dp)) },
            trailingIcon = { Icon(Icons.Default.ArrowDropDown, null, Modifier.size(18.dp)) })
        DropdownMenu(open, { open = false }, Modifier.heightIn(max = 360.dp)) {
            dates.forEach { d -> DropdownMenuItem(text = { Text(d, fontWeight = if (d == cur) FontWeight.Bold else null) }, onClick = { open = false; if (d != cur) QuantState.changeDate(d) }) }
        }
    }
}

/** 一个区块的加载状态：结果 / 出错 / 加载中 */
class Loadable<T>(private val loader: suspend () -> T) {
    var value by mutableStateOf<T?>(null)
    var error by mutableStateOf<String?>(null)
    var loading by mutableStateOf(false)
    fun load() {
        if (loading) return
        loading = true; error = null
        AppScope.scope.launch {
            attempt { loader() }.onSuccess { value = it }.onFailure { error = it.userMessage() }
            loading = false
        }
    }
}

@Composable
internal fun <T> LoadableBox(l: Loadable<T>, content: @Composable (T) -> Unit) {
    LaunchedEffect(l) { if (l.value == null) l.load() }
    val v = l.value
    when {
        v != null -> content(v)
        l.error != null -> EmptyState("加载失败：${l.error}", Icons.Outlined.CloudOff, "重试") { l.load() }
        else -> SkeletonCards(4)
    }
}

@Composable
private fun StrategySection() {
    val cs = MaterialTheme.colorScheme
    val strategies = QuantState.strategies()
    val sel = QuantState.selected.value ?: strategies.firstOrNull()?.id
    if (strategies.isEmpty()) {
        if (QuantState.loading.value) SkeletonCards(4)
        else EmptyState(QuantState.error.value?.let { "加载失败：$it" } ?: "没有取到策略列表", action = "重试") { QuantState.refreshAll() }
        return
    }
    val list = remember(sel, QuantState.date.value) { Loadable { Quant.factorStocks(sel ?: "", QuantState.date.value) } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 8.dp)) {
        item {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                strategies.forEach { f ->
                    FilterChip(f.id == sel, { QuantState.selected.value = f.id }, label = {
                        Text("${f.icon} ${f.name}" + (f.count?.let { "  $it" } ?: ""))
                    })
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                DatePickerRow()
                Spacer(Modifier.weight(1f))
                list.value?.let { Text("共 ${it.count} 只", fontSize = 13.sp, color = cs.onSurfaceVariant) }
            }
        }
        item { StockFilterBar(QuantState.filter, list.value?.stocks ?: emptyList()) }
        stockListItems(list, QuantState.filter)
        item { Disclaimer() }
    }
}

internal fun androidx.compose.foundation.lazy.LazyListScope.stockListItems(list: Loadable<QuantList>, filter: StockFilter? = null) {
    val v = list.value
    when {
        v != null -> {
            if (v.stocks.isEmpty()) item { EmptyState(v.message ?: "这一天这个策略没有选出股票") }
            else {
                v.message?.takeIf { it.isNotBlank() }?.let { m -> item { Text(m, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), fontSize = 12.sp, color = Color.Gray) } }
                // 筛选或排序出错时，原地提示并退回未筛选的列表，不让页面崩掉
                val filtered = runCatching { filter?.apply(v.stocks) ?: v.stocks }
                filtered.exceptionOrNull()?.let { e -> item { InlineError("筛选出错，先显示全部：${e.javaClass.simpleName}") } }
                val rows = filtered.getOrElse { v.stocks }
                if (rows.isEmpty()) item { EmptyState("没有符合筛选条件的股票", action = "清除筛选") { filter?.clear() } }
                safeItems(rows, "s:", key = { it.code + it.name }) { QuantStockCard(it) }
            }
        }
        list.error != null -> item { EmptyState("加载失败：${list.error}", Icons.Outlined.CloudOff, "重试") { list.load() } }
        else -> item { LaunchedEffect(list) { list.load() }; SkeletonCards(4) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ResonanceSection() {
    val cs = MaterialTheme.colorScheme
    val date = QuantState.date.value
    val factors = remember(date) { Loadable { Quant.resonanceFactors(date) } }
    val chosen = remember(date) { mutableStateListOf<String>() }
    var run by remember(date) { mutableStateOf<Loadable<QuantList>?>(null) }
    LaunchedEffect(factors) { factors.load() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 8.dp)) {
        item {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("选几个因子，找同时被它们选中的股票", Modifier.weight(1f), fontSize = 13.sp, color = cs.onSurfaceVariant)
                    DatePickerRow()
                }
                Spacer(Modifier.height(8.dp))
                val fl = factors.value
                when {
                    fl != null -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        fl.forEach { f ->
                            FilterChip(f.id in chosen, { if (f.id in chosen) chosen.remove(f.id) else chosen.add(f.id) },
                                label = { Text("${f.icon} ${f.name}" + (f.count?.let { " $it" } ?: "")) })
                        }
                    }
                    factors.error != null -> TextButton(onClick = { factors.load() }) { Text("因子加载失败：${factors.error}，点这里重试") }
                    else -> LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                Spacer(Modifier.height(8.dp))
                Button(onClick = { val ids = chosen.toList(); run = Loadable { Quant.resonanceStocks(ids, date) }.also { it.load() } },
                    enabled = chosen.isNotEmpty(), modifier = Modifier.fillMaxWidth()) { Text(if (chosen.isEmpty()) "先选因子" else "查找共振股票（${chosen.size} 个因子）") }
            }
        }
        run?.let { r ->
            r.value?.let { v -> item { Text("共 ${v.count} 只", Modifier.padding(horizontal = 16.dp, vertical = 4.dp), fontSize = 13.sp, color = cs.onSurfaceVariant) } }
            item { StockFilterBar(QuantState.resonanceFilter, r.value?.stocks ?: emptyList()) }
            stockListItems(r, QuantState.resonanceFilter)
        }
        item { Disclaimer() }
    }
}

private fun hex(c: String, fallback: Color): Color = runCatching { Color(android.graphics.Color.parseColor(c)) }.getOrDefault(fallback)

@Composable
private fun OverviewSection() {
    val cs = MaterialTheme.colorScheme
    val l = remember { Loadable { Quant.overview() } }
    LoadableBox(l) { o ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 6.dp)) {
            item {
                SectionCard("市场情绪", trailing = { Text(o.dataTime, fontSize = 11.sp, color = cs.onSurfaceVariant) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(o.weather, fontSize = 34.sp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("情绪分 ${o.score}", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = if (o.score >= 0) Up else Down)
                            Text(o.suggestion, fontSize = 13.sp, color = cs.onSurfaceVariant)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    val total = (o.rising + o.falling + o.flat).coerceAtLeast(1)
                    Row(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp))) {
                        if (o.rising > 0) Box(Modifier.weight(o.rising.toFloat()).fillMaxHeight().background(Up))
                        if (o.flat > 0) Box(Modifier.weight(o.flat.toFloat()).fillMaxHeight().background(cs.outline))
                        if (o.falling > 0) Box(Modifier.weight(o.falling.toFloat()).fillMaxHeight().background(Down))
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                        Text("上涨 ${o.rising}", color = Up, fontSize = 13.sp)
                        Spacer(Modifier.weight(1f))
                        Text("平盘 ${o.flat}", color = cs.onSurfaceVariant, fontSize = 13.sp)
                        Spacer(Modifier.weight(1f))
                        Text("下跌 ${o.falling}", color = Down, fontSize = 13.sp)
                    }
                    if (total <= 1) Text("暂无涨跌统计", fontSize = 12.sp, color = cs.onSurfaceVariant)
                }
            }
            if (o.bands.isNotEmpty()) item {
                SectionCard("涨跌分布") {
                    val max = o.bands.maxOf { it.count }.coerceAtLeast(1)
                    Row(Modifier.fillMaxWidth().height(130.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        o.bands.forEach { b ->
                            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("${b.count}", fontSize = 10.sp, color = cs.onSurfaceVariant, maxLines = 1)
                                Box(Modifier.fillMaxWidth().height((90f * b.count / max).coerceAtLeast(2f).dp).clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)).background(hex(b.color, cs.primary)))
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        o.bands.forEach { b -> Text(b.label, Modifier.weight(1f), fontSize = 9.sp, maxLines = 2, lineHeight = 11.sp, color = cs.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
                    }
                }
            }
            if (o.focus.isNotEmpty()) item {
                SectionCard("热点题材") {
                    o.focus.take(30).forEach { f ->
                        Row(Modifier.fillMaxWidth().clickable { Nav.push(Screen.QuantConcept(f.name, date = QuantState.date.value)) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("${f.rank}", Modifier.width(28.dp), fontWeight = FontWeight.Bold, color = if (f.rank <= 3) Up else cs.onSurfaceVariant)
                            Column(Modifier.weight(1f)) {
                                Text(f.name, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${f.count} 只", fontSize = 11.sp, color = cs.onSurfaceVariant)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(fmtNum(f.score, 1), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                Text((if (f.delta > 0) "+" else "") + fmtNum(f.delta, 1), fontSize = 11.sp, color = pctColor(f.delta, cs.onSurfaceVariant))
                            }
                        }
                    }
                }
            }
            item { Disclaimer() }
        }
    }
}

@Composable
private fun HotSection() {
    val cs = MaterialTheme.colorScheme
    val l = remember { Loadable { Quant.hot(50) } }
    LoadableBox(l) { (time, rows) ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 6.dp)) {
            item { Text("热度排行 · $time", Modifier.padding(horizontal = 16.dp, vertical = 6.dp), fontSize = 12.sp, color = cs.onSurfaceVariant) }
            if (rows.isEmpty()) item { EmptyState("暂时没有热门股数据") }
            items(rows) { h ->
                Row(Modifier.fillMaxWidth().background(cs.surface).copyMenu(onClick = { Nav.push(Screen.Stock(h.code, h.name)) }) { stockCopyItems(h.code, h.name) }.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(26.dp).clip(RoundedCornerShape(7.dp)).background(if (h.rank <= 3) Up.copy(alpha = .15f) else cs.surfaceVariant), contentAlignment = Alignment.Center) {
                        Text("${h.rank}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (h.rank <= 3) Up else cs.onSurfaceVariant)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(h.name, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Text(h.code + (if (h.theme.isNotBlank()) "  ·  ${h.theme}" else ""), fontSize = 12.sp, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(fmtNum(h.score, 1), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Up)
                }
                HorizontalDivider(color = cs.outlineVariant, thickness = 0.5.dp)
            }
            item { Disclaimer() }
        }
    }
}

// ---------------------------------------------------------------------------- 股票搜索

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StockSearchScreen() {
    var q by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
    var err by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(q) {
        val t = q.trim()
        if (t.isEmpty()) { hits = emptyList(); err = null; return@LaunchedEffect }
        kotlinx.coroutines.delay(300)
        busy = true
        attempt { Quant.search(t) }.onSuccess { hits = it; err = null }.onFailure { err = it.userMessage() }
        busy = false
    }
    Scaffold(topBar = {
        TopAppBar(title = {
            OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(end = 8.dp), placeholder = { Text("代码、名称或拼音首字母") }, singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = { if (q.isNotEmpty()) IconButton(onClick = { q = "" }) { Icon(Icons.Default.Close, "清空") } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search))
        }, navigationIcon = { IconButton(onClick = { Nav.pop() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface))
    }, containerColor = MaterialTheme.colorScheme.background) { pad ->
        Column(Modifier.padding(pad)) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            when {
                err != null -> EmptyState("搜索失败：$err")
                q.isBlank() -> EmptyState("输入代码或名称，比如 600519 或 茅台", Icons.Default.Search)
                hits.isEmpty() && !busy -> EmptyState("没有找到相关股票")
                else -> LazyColumn {
                    items(hits) { h ->
                        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).copyMenu(onClick = { Nav.replaceTop(Screen.Stock(h.code, h.name)) }) { stockCopyItems(h.code, h.name) }.padding(horizontal = 18.dp, vertical = 14.dp)) {
                            Text(h.name, Modifier.weight(1f), fontSize = 16.sp)
                            Text(h.code, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------- 个股日 K

@Composable
fun StockScreen(s: Screen.Stock) {
    val cs = MaterialTheme.colorScheme
    // 2.1.17：量化平台登录成功（自动或手动）后 generation 变了，图表重新取，遮罩随之消失
    val gen = com.gushiin.app.data.QuantGate.generation.intValue
    val l = remember(s.code, gen) { Loadable { Quant.chartDaily(s.code) } }
    val minute = remember(s.code, gen) { Loadable { Quant.chartMinute(s.code) } }
    SubScaffold(s.name ?: s.code, actions = {
        WatchButton(s.code)
        IconButton(onClick = { l.load(); minute.load() }) { Icon(Icons.Default.Refresh, "刷新") }
    }) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            LoadableBox(l) { (c, daily) ->
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    // 2.1.16：长按行情头复制代码、名称（K 线的长按十字光标在下面的图里，互不影响）
                    Column(Modifier.fillMaxWidth().background(cs.surface).copyMenu { stockCopyItems(c.code.ifBlank { s.code }, s.name) }.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(fmtNum(c.price), fontSize = 32.sp, fontWeight = FontWeight.Bold, color = pctColor(c.pct, cs.onSurface))
                            Spacer(Modifier.width(10.dp))
                            Text(fmtPct(c.pct), fontSize = 17.sp, color = pctColor(c.pct, cs.onSurface), modifier = Modifier.padding(bottom = 5.dp))
                            Spacer(Modifier.weight(1f))
                            Text("${c.code} · ${c.date}", fontSize = 12.sp, color = cs.onSurfaceVariant, modifier = Modifier.padding(bottom = 6.dp))
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth()) {
                            Stat("昨收", fmtNum(c.preClose), Modifier.weight(1f))
                            Stat("换手率", c.turnover?.let { fmtNum(it) + "%" } ?: "--", Modifier.weight(1f))
                            Stat("成交额", c.amountYi?.let { fmtNum(it) + "亿" } ?: "--", Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth()) {
                            Stat("流通市值", c.floatCapYi?.let { fmtNum(it, 0) + "亿" } ?: "--", Modifier.weight(1f))
                            Stat("预测区间", if (c.predictLow != null && c.predictHigh != null) "${fmtNum(c.predictLow)} ~ ${fmtNum(c.predictHigh)}" else "--", Modifier.weight(2f))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    StockCharts(l, daily, minute)
                    QuantGateNote(daily)
                    Spacer(Modifier.height(8.dp))
                    StockInfoTabs(s.code)
                    Text("数据时间 ${c.serverTime}", Modifier.padding(horizontal = 16.dp, vertical = 6.dp), fontSize = 11.sp, color = cs.onSurfaceVariant)
                    Disclaimer()
                }
            }
        }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

// ---------------------------------------------------------------------------- 量化平台登录

@Composable
fun QuantLoginScreen() {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val me = QuantState.me.value
    // 2.1.16：量化平台单独存过密码就填那组；没有就填社区保存的那组（两边是同一套账号密码）
    val saved = remember { SavedLogin.quantCreds(ctx) }
    var username by remember { mutableStateOf(saved?.first?.username ?: ctx.getSharedPreferences("app", 0).getString("last_user", "") ?: "") }
    var password by remember { mutableStateOf(saved?.first?.password ?: "") }
    var rememberPwd by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    val say = toast()
    SubScaffold("量化平台账号") { pad ->
        Column(Modifier.padding(pad).consumeWindowInsets(pad).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(20.dp)) {
            Text("牛来量化平台（i.gushi.in）用社区的账号密码就能登录。不登录也能看策略和股池规模，但股票代码和名称会被打码。",
                fontSize = 14.sp, lineHeight = 21.sp, color = cs.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))
            if (me != null && !me.isGuest) {
                SectionCard("当前账号", modifier = Modifier.padding(0.dp)) {
                    SelectionContainer { Text(me.username, fontSize = 18.sp, fontWeight = FontWeight.SemiBold) }
                    Text("会员等级：${me.roleName}", fontSize = 13.sp, color = cs.onSurfaceVariant)
                    me.expiryText?.let { Text("有效期 $it", fontSize = 13.sp, color = if (me.expired) MaterialTheme.colorScheme.error else cs.onSurfaceVariant) }
                    me.createdAt?.let { Text("注册时间 ${QuantTime.dateTime(it)}", fontSize = 13.sp, color = cs.onSurfaceVariant) }
                }
                Spacer(Modifier.height(16.dp))
                OutlinedButton(onClick = {
                    busy = true
                    // 自己退出量化平台后不再自动登回去；下次手动登录成功再打开
                    SavedLogin.setQuantAuto(ctx, false)
                    AppScope.scope.launch { Quant.logout(); QuantState.me.value = null; QuantState.autoNote.value = null; QuantState.refreshAll(); busy = false; say("已退出量化平台") }
                }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("退出量化平台") }
                Text("退出后不会再用保存的密码自动登录量化平台，手动登录一次就恢复。", Modifier.padding(top = 10.dp), fontSize = 12.sp, color = cs.onSurfaceVariant, lineHeight = 18.sp)
                return@Column
            }
            QuantState.autoNote.value?.let {
                Text(it, Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(cs.errorContainer).padding(10.dp), fontSize = 13.sp, color = cs.onErrorContainer, lineHeight = 19.sp)
                Spacer(Modifier.height(14.dp))
            }
            OutlinedTextField(username, { username = it }, Modifier.fillMaxWidth(), label = { Text("账号") }, singleLine = true)
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), label = { Text("密码") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done))
            RememberRow(rememberPwd, enabled = !busy, hint = when (saved?.second) {
                SavedLogin.Source.COMMUNITY -> "已填入社区保存的账号密码。加密存在本机，未登录时自动登录"
                SavedLogin.Source.QUANT -> "已填入保存的账号密码。加密存在本机，未登录时自动登录"
                null -> "加密存在本机，量化平台未登录时自动登录"
            }) { rememberPwd = it }
            Spacer(Modifier.height(8.dp))
            Button(onClick = {
                busy = true; err = null
                val u = username.trim(); val p = password; val keep = rememberPwd
                AppScope.scope.launch {
                    attempt { Quant.login(u, p) }.onSuccess { m ->
                        if (m.isGuest) { err = "登录没有生效，请检查账号密码"; Diag.log("量化平台手动登录：提交后仍是游客") }
                        else {
                            if (keep) SavedLogin.saveQuant(ctx, u, p) else SavedLogin.forgetQuant(ctx)
                            SavedLogin.resetQuantCooldown()
                            Diag.log("量化平台手动登录成功：${m.roleName}" + if (keep) "，已记住密码" else "，没记住密码")
                            QuantState.autoNote.value = null
                            com.gushiin.app.data.QuantGate.loggedIn()
                            QuantState.me.value = m; QuantState.refreshAll(); say("已登录量化平台"); Nav.pop()
                        }
                    }.onFailure {
                        val (why, detail) = SavedLogin.classifyQuant(it)
                        err = if (why == SavedLogin.QuantFail.NETWORK) "网络问题：$detail" else detail.ifBlank { it.userMessage() }
                        Diag.log("量化平台手动登录失败：${why.label}" + if (detail.isNotBlank()) "（$detail）" else "")
                    }
                    busy = false
                }
            }, enabled = !busy && username.isNotBlank() && password.isNotEmpty(), modifier = Modifier.fillMaxWidth().height(48.dp)) {
                Text(if (busy) "登录中…" else "账号密码登录")
            }
            err?.let {
                SelectionContainer { Text(it, Modifier.padding(top = 12.dp), color = cs.error, fontSize = 13.sp) }
                TextButton(onClick = { Diag.copy(ctx) }) { Text("复制诊断日志", fontSize = 12.sp) }
            }
            Spacer(Modifier.height(20.dp))
            OutlinedButton(onClick = {
                busy = true; err = null
                AppScope.scope.launch {
                    attempt { Quant.linuxDoUrl() }.onSuccess { Nav.push(Screen.Web(it, "LINUX DO 授权", Screen.Web.QUANT_LOGIN)) }.onFailure { err = it.userMessage() }
                    busy = false
                }
            }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("用 LINUX DO 登录") }
            Text("勾了「记住密码」，账号密码用系统密钥加密存在本机，不上传；「我的」里的「清除保存的密码」会把社区和量化平台的一起清掉。" +
                "网站只给开通了「本地登录」的账号使用账号密码，其他账号请用 LINUX DO。",
                Modifier.padding(top = 16.dp), fontSize = 12.sp, color = cs.onSurfaceVariant, lineHeight = 18.sp)
        }
    }
}

/** 遮罩还在、且自动登录失败时，在图下面说一句原因，点了去量化平台登录页 */
@Composable
private fun QuantGateNote(d: com.gushiin.app.chart.DailyData) {
    val note = com.gushiin.app.data.QuantGate.note.value ?: return
    if (d.dailyCapital) return
    Text(note + "。点这里登录量化平台", Modifier.fillMaxWidth().clickable { Nav.push(Screen.QuantLogin) }.padding(horizontal = 16.dp, vertical = 6.dp),
        fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
}
