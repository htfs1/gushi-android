package com.gushiin.app.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gushiin.app.data.ListPage
import com.gushiin.app.data.TopicSummary
import androidx.compose.ui.draw.clipToBounds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

@Composable
fun toast(): (String) -> Unit {
    val ctx = LocalContext.current
    return { msg -> Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubScaffold(
    title: String,
    actions: @Composable RowScope.() -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 18.sp) },
                navigationIcon = { IconButton(onClick = { Nav.pop() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
                actions = actions,
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
        bottomBar = bottomBar,
        containerColor = MaterialTheme.colorScheme.background,
        content = content,
    )
}

@Composable
fun CenterMsg(text: String, action: String? = null, onAction: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        if (action != null && onAction != null) {
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = onAction) { Text(action) }
        }
    }
}

/**
 * App 级协程作用域。列表加载这类"数据属于对象、不属于某个界面"的工作放在这里跑，
 * 切标签、页面来回切、界面重组都不会把正在进行的请求取消掉。
 */
object AppScope {
    /** 2.1.15：后台协程里漏掉的异常只记进诊断日志，不再让整个 App 崩掉 */
    val guard = kotlinx.coroutines.CoroutineExceptionHandler { _, e ->
        runCatching { com.gushiin.app.data.Diag.log("后台任务出错（已拦下，没有闪退）：" + com.gushiin.app.data.CrashLog.redact(e.stackTraceToString().take(500))) }
    }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + guard)
}

/** 和 runCatching 一样，但不吞掉协程取消：取消必须继续往上抛，不能当成"加载失败" */
suspend fun <T> attempt(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}

fun Throwable.userMessage(): String = message?.takeIf { it.isNotBlank() } ?: "网络错误"

class Paged<T>(private val loader: suspend (Int) -> Pair<List<T>, Boolean>, private val key: (T) -> Any) {
    val items = mutableStateListOf<T>()
    var page by mutableIntStateOf(0)
    var hasNext by mutableStateOf(true)
    var loading by mutableStateOf(false)
    var refreshing by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    private var job: Job? = null
    private var gen = 0

    /** 重新拉第一页。请求跑在 AppScope 里，返回的 Job 可以 join 等它结束（下拉刷新用），取消等待不会取消请求 */
    fun refresh(): Job {
        if (refreshing) job?.let { if (it.isActive) return it }
        job?.cancel()
        val my = ++gen
        loading = true; refreshing = true; error = null
        val j = AppScope.scope.launch {
            try {
                val (list, next) = loader(1)
                if (my != gen) return@launch
                items.clear(); items.addAll(list.distinctBy(key)); page = 1; hasNext = next && list.isNotEmpty()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (my == gen) error = e.userMessage()
            } finally {
                if (my == gen) { loading = false; refreshing = false }
            }
        }
        job = j
        return j
    }

    fun more() {
        if (loading || !hasNext || page == 0 || error != null) return
        val my = ++gen
        loading = true
        job = AppScope.scope.launch {
            try {
                val (list, next) = loader(page + 1)
                if (my != gen) return@launch
                val seen = items.map(key).toHashSet()
                val fresh = list.filter { key(it) !in seen }
                items.addAll(fresh); page += 1; hasNext = next && fresh.isNotEmpty()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (my == gen) error = e.userMessage()
            } finally {
                if (my == gen) loading = false
            }
        }
    }

    /** 首次进入时加载；已经加载过或正在加载就什么都不做 */
    fun ensureLoaded() { if (page == 0 && !loading) refresh() }

    fun retry() { error = null; if (page == 0 || items.isEmpty()) refresh() else more() }
}

fun topicPaged(loader: suspend (Int) -> ListPage) = Paged<TopicSummary>({ p -> loader(p).let { it.items to it.hasNext } }, { it.id })

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> PagedList(
    paged: Paged<T>,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    header: (LazyListScope.() -> Unit)? = null,
    empty: String = "这里还没有内容",
    skeleton: Boolean = true,
    item: @Composable (T) -> Unit,
) {
    val state = rememberPullToRefreshState()
    val listState = rememberLazyListState()
    LaunchedEffect(paged) { paged.ensureLoaded() }
    if (state.isRefreshing) LaunchedEffect(true) {
        // 只等待，不持有请求：界面离开时这里被取消，请求本身照常完成
        try { paged.refresh().join() } finally { state.endRefresh() }
    }
    val nearEnd by remember { derivedStateOf { val l = listState.layoutInfo; (l.visibleItemsInfo.lastOrNull()?.index ?: 0) >= l.totalItemsCount - 4 } }
    LaunchedEffect(nearEnd, paged.page) { if (nearEnd && paged.items.isNotEmpty()) paged.more() }

    // clipToBounds：下拉刷新的圆形指示器平时藏在列表上沿外面，不裁剪就会盖住上面的标签栏
    Box(modifier.clipToBounds().nestedScroll(state.nestedScrollConnection)) {
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(top = contentPadding.calculateTopPadding() + 6.dp, bottom = contentPadding.calculateBottomPadding() + 6.dp)) {
            header?.invoke(this)
            items(paged.items) { item(it) }
            item {
                when {
                    paged.error != null -> EmptyState("加载失败：${paged.error}", androidx.compose.material.icons.Icons.Outlined.CloudOff, "重试") { paged.retry() }
                    paged.loading && !state.isRefreshing && paged.items.isEmpty() -> if (skeleton) SkeletonCards() else Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.5.dp) }
                    paged.loading && !state.isRefreshing -> Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.5.dp) }
                    paged.items.isEmpty() && paged.page > 0 -> EmptyState(empty)
                    !paged.hasNext && paged.items.isNotEmpty() -> Text("没有更多了", Modifier.fillMaxWidth().padding(20.dp), textAlign = TextAlign.Center, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        PullToRefreshContainer(state = state, modifier = Modifier.align(Alignment.TopCenter))
    }
}

@Composable
fun Chip(text: String, color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.primary) {
    Text(text, Modifier.clip(RoundedCornerShape(4.dp)).background(color.copy(alpha = .12f)).padding(horizontal = 6.dp, vertical = 1.dp),
        color = color, fontSize = 11.sp, maxLines = 1)
}

@Composable
fun TopicRow(t: TopicSummary) {
    val cs = MaterialTheme.colorScheme
    val ctxRow = androidx.compose.ui.platform.LocalContext.current
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = cs.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        onClick = { ReadMarks.seen(ctxRow, t); Nav.push(Screen.Topic(t.id, t.title)) },
    ) {
        // 2.2.2：时间按网页的位置放——发帖时间跟在作者下面，最后回复时间跟在「最后回复 某人」后面
        val timeStr = com.gushiin.app.data.ListTime.of(t)
        val timeWithReply = timeStr != null && !t.timeIsPost && t.lastReplyUser != null
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar(t.avatar, t.author, 34) { t.authorId?.let { Nav.push(Screen.User(it, t.author)) } }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(t.author, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!timeWithReply) timeStr?.let { Text(it, fontSize = 12.sp, color = cs.onSurfaceVariant, maxLines = 1) }
                }
                if (t.pinned) { Chip("置顶", Up); Spacer(Modifier.width(6.dp)) }
                if (t.unread || ReadMarks.hasNew(ctxRow, t)) { Text("• 未读", color = MaterialTheme.colorScheme.primary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold); Spacer(Modifier.width(6.dp)) }
                // 2.2.4：标记挪到版块旁边，实色底白字更醒目；放在头像这一行里，卡片不变高
                if (t.marks.isNotEmpty()) t.marks.take(3).forEach { MarkChip(it, strong = true); Spacer(Modifier.width(4.dp)) }
                t.forum?.let { Chip(it) }
            }
            Spacer(Modifier.height(9.dp))
            Text(t.title, style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, lineHeight = 23.sp), fontWeight = FontWeight.SemiBold,
                maxLines = 3, overflow = TextOverflow.Ellipsis, color = cs.onSurface)
            if (t.badges.isNotEmpty() || (t.replyCount ?: 0) > 0 || t.lastReplyUser != null || timeWithReply) {
                Spacer(Modifier.height(9.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // 2.2.3：照网页的标记（精华 / 需 TL1 查看 / 随机红包 / 红包结束），小号、不挤掉回复人和时间
                    if (t.marks.isEmpty()) t.badges.take(2).forEach { Chip(it, cs.secondary); Spacer(Modifier.width(6.dp)) }
                    t.lastReplyUser?.let {
                        Text("最后回复 $it", fontSize = 12.sp, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    }
                    // 名字太长时只省略名字，时间始终完整显示
                    if (timeWithReply) Text(" · $timeStr", fontSize = 12.sp, color = cs.onSurfaceVariant, maxLines = 1, softWrap = false)
                    Spacer(Modifier.weight(1f))
                    Icon(androidx.compose.material.icons.Icons.Outlined.ChatBubbleOutline, null, Modifier.size(14.dp), tint = cs.onSurfaceVariant)
                    Spacer(Modifier.width(4.dp))
                    Text("${t.replyCount ?: 0}", fontSize = 12.sp, color = cs.onSurfaceVariant)
                }
            }
        }
    }
}

/** 2.2.3：标题标记的颜色照网页：精华 / 热用强调色，查看等级灰蓝，红包红色，红包结束灰色 */
fun markColor(kind: String): Color = when (kind) {
    "digest" -> Color(0xFFE08A00)
    "hot" -> Color(0xFFE5483B)
    "gate" -> Color(0xFF5B7FA6)
    "gift" -> Color(0xFFE5483B)
    "giftEnd" -> Color(0xFF9E9E9E)
    else -> Color(0xFF7A869A)
}

@Composable
fun MarkChip(m: com.gushiin.app.data.TopicMark, strong: Boolean = false, big: Boolean = false) {
    val c = markColor(m.kind)
    val fs = if (big) 13.sp else if (strong) 11.5.sp else 11.sp
    if (strong) Text(m.text, fontSize = fs, lineHeight = fs * 1.25f, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, softWrap = false,
        modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(c).padding(horizontal = if (big) 7.dp else 5.dp, vertical = if (big) 2.dp else 1.dp))
    else Text(m.text, fontSize = fs, lineHeight = 14.sp, fontWeight = FontWeight.Medium, color = c, maxLines = 1, softWrap = false,
        modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(c.copy(alpha = .12f)).padding(horizontal = 5.dp, vertical = 1.dp))
}

/** 帖子页标题下面的一排标记 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun TopicMarks(marks: List<com.gushiin.app.data.TopicMark>) {
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        marks.forEach { MarkChip(it, strong = true, big = true) }
    }
}

/** 加载骨架：灰色块按列表卡片的版式排开，带一点呼吸动画 */
@Composable
fun SkeletonCards(count: Int = 5) {
    val tr = androidx.compose.animation.core.rememberInfiniteTransition(label = "sk")
    val alpha by tr.animateFloat(.45f, .9f, androidx.compose.animation.core.infiniteRepeatable(
        androidx.compose.animation.core.tween(800), androidx.compose.animation.core.RepeatMode.Reverse), label = "a")
    val cs = MaterialTheme.colorScheme
    val c = cs.onSurface.copy(alpha = .08f * alpha)
    Column {
        repeat(count) {
            Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp), shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = cs.surface)) {
                Column(Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(34.dp).clip(androidx.compose.foundation.shape.CircleShape).background(c))
                        Spacer(Modifier.width(10.dp))
                        Column { Box(Modifier.width(90.dp).height(12.dp).clip(RoundedCornerShape(4.dp)).background(c)); Spacer(Modifier.height(6.dp)); Box(Modifier.width(56.dp).height(10.dp).clip(RoundedCornerShape(4.dp)).background(c)) }
                    }
                    Spacer(Modifier.height(12.dp))
                    Box(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(4.dp)).background(c))
                    Spacer(Modifier.height(7.dp))
                    Box(Modifier.fillMaxWidth(.6f).height(14.dp).clip(RoundedCornerShape(4.dp)).background(c))
                }
            }
        }
    }
}

/** 空状态：图标 + 一句话 + 可选按钮 */
@Composable
fun EmptyState(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector = androidx.compose.material.icons.Icons.Outlined.Inbox, action: String? = null, onAction: (() -> Unit)? = null) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(vertical = 56.dp, horizontal = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(64.dp).clip(androidx.compose.foundation.shape.CircleShape).background(cs.primary.copy(alpha = .08f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(30.dp), tint = cs.primary.copy(alpha = .7f))
        }
        Spacer(Modifier.height(14.dp))
        Text(text, color = cs.onSurfaceVariant, textAlign = TextAlign.Center, fontSize = 14.sp)
        if (action != null && onAction != null) { Spacer(Modifier.height(14.dp)); FilledTonalButton(onClick = onAction) { Text(action) } }
    }
}

/** 分组卡片：小标题 + 圆角白底 */
@Composable
fun SectionCard(title: String? = null, modifier: Modifier = Modifier, trailing: @Composable (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        if (title != null) Row(Modifier.padding(start = 4.dp, bottom = 6.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f))
            trailing?.invoke()
        }
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = cs.surface)) { Column(content = content) }
    }
}
