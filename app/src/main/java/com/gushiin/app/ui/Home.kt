@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.gushiin.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gushiin.app.data.Api
import com.gushiin.app.data.Flash
import com.gushiin.app.data.Forum
import com.gushiin.app.data.IndexQuote
import kotlinx.coroutines.launch

object HomeState {
    val sorts = listOf("新评论" to "/?sort=comment", "新帖子" to "/?sort=post", "热门" to "/hot_topic_badge")
    val sort = mutableIntStateOf(0)
    val forums = mutableStateListOf<Forum>()
    val lists = HashMap<Int, Paged<com.gushiin.app.data.TopicSummary>>()
    /** 登录 / 退出后加一，界面读到新值会重新取列表对象并重新加载 */
    val generation = mutableIntStateOf(0)
    fun reset() { lists.clear(); generation.intValue++ }
    fun list(i: Int) = lists.getOrPut(i) {
        topicPaged { p ->
            if (i == 2) Api.list(sorts[i].second, p)
            else {
                val h = Api.home(sorts[i].second.substringAfter("sort="), p)
                if (p == 1) {
                    // 只有页面明确是访客状态才当作已退出，解析不到用户名不算
                    if (h.user != null) Session.user.value = h.user else if (h.guest) Session.user.value = null
                    Session.checked.value = true
                    if (h.forums.isNotEmpty()) { forums.clear(); forums.addAll(h.forums) }
                }
                h.list
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeShell() {
    val tab = Nav.tab
    val user = Session.user.value
    // 不在聊天室时，每分钟查一次聊天室未读数（网页也是定时 refreshReminders）
    LaunchedEffect(user?.id, tab.value) {
        if (user == null) return@LaunchedEffect
        while (tab.value != 2) { ChatState.refreshUnread(); kotlinx.coroutines.delay(60_000) }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(listOf("牛来股市社区", "量化选股", "聊天室", "行情", "我的")[tab.value.coerceIn(0, 4)], fontWeight = FontWeight.SemiBold) },
                actions = {
                    IconButton(onClick = { Nav.push(Screen.Search) }) { Icon(Icons.Default.Search, "搜索") }
                    if (user != null) IconButton(onClick = { Nav.push(Screen.Notices) }) {
                        BadgedBox(badge = { if (user.unread > 0) Badge { Text("${user.unread}") } }) { Icon(Icons.Default.Notifications, "通知") }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
                val tabs = listOf<Pair<String, ImageVector>>("首页" to Icons.Default.Home, "量化选股" to Icons.Default.QueryStats,
                    "聊天室" to Icons.Default.Forum, "行情" to Icons.Default.ShowChart, "我的" to Icons.Default.Person)
                val chatUnread = ChatState.unread.intValue
                tabs.forEachIndexed { i, (label, icon) ->
                    NavigationBarItem(selected = tab.value == i, onClick = { tab.value = i }, icon = {
                        // 网页右下角「聊天室」悬浮按钮上的未读数，App 放在底栏聊天室图标上
                        if (i == 2 && chatUnread > 0) BadgedBox(badge = { Badge { Text(if (chatUnread > 99) "99+" else "$chatUnread") } }) { Icon(icon, label) }
                        else Icon(icon, label)
                    }, label = { Text(label) })
                }
            }
        },
        floatingActionButton = {
            if (tab.value == 0 && user != null) FloatingActionButton(onClick = { Nav.push(Screen.NewTopic(null)) }) { Icon(Icons.Default.Edit, "发帖") }
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { pad ->
        // consumeWindowInsets：底部导航栏 + 系统导航条已经由 pad 让出来了，里面的 imePadding / navigationBarsPadding
        // 只补超出的部分。之前没标记，聊天室键盘弹出时会把底栏高度再加一遍，输入栏和键盘之间空一大块
        Box(Modifier.padding(pad).consumeWindowInsets(pad)) {
            when (tab.value) {
                0 -> FeedTab()
                1 -> QuantTab()
                2 -> ChatTab()
                3 -> MarketTab()
                else -> MeTab()
            }
        }
    }
}

@Composable
fun FeedTab() {
    val sort = HomeState.sort
    val gen = HomeState.generation.intValue
    key(sort.intValue, gen) {
        PagedList(HomeState.list(sort.intValue), Modifier.fillMaxSize(), header = {
            item(key = "entrances") { HomeEntrances() }
            item(key = "sorts") {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HomeState.sorts.forEachIndexed { i, (name, _) ->
                        FilterChip(selected = sort.intValue == i, onClick = { sort.intValue = i }, label = { Text(name) })
                    }
                }
            }
        }) { TopicRow(it) }
    }
}

@Composable
fun ForumsTab() {
    val first = HomeState.list(0)
    LaunchedEffect(first) { if (HomeState.forums.isEmpty() && !first.loading) first.refresh() }
    if (HomeState.forums.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            when {
                first.loading -> CircularProgressIndicator()
                first.error != null -> CenterMsg("加载失败：${first.error}", "重试") { first.refresh() }
                first.page > 0 -> CenterMsg("首页上没找到版块列表，网站页面可能改版了。详情见「我的 → 诊断日志」", "重试") { first.refresh() }
                else -> CircularProgressIndicator()
            }
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(HomeState.forums) { f ->
            Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).clickable { Nav.push(Screen.ForumTopics(f.id, f.name)) }
                .padding(horizontal = 18.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                    Text(f.name.take(1), color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(14.dp))
                Text(f.name, Modifier.weight(1f), fontSize = 16.sp)
                f.count?.let { Text("$it 帖", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp) }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
        }
    }
}

@Composable
fun ForumScreen(s: Screen.ForumTopics) {
    val name = HomeState.forums.firstOrNull { it.id == s.id }?.name ?: s.name
    val paged = remember(s) { topicPaged { p -> Api.list("/forum/${s.id}", p) } }
    SubScaffold(name, bottomBar = {}) { pad ->
        Box(Modifier.padding(pad)) { PagedList(paged, Modifier.fillMaxSize()) { TopicRow(it) } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MarketTab() {
    val cs = MaterialTheme.colorScheme
    var quotes by remember { mutableStateOf<List<IndexQuote>>(emptyList()) }
    var qTime by remember { mutableStateOf("") }
    var flashes by remember { mutableStateOf<List<Flash>>(emptyList()) }
    var err by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var focusReload by remember { mutableIntStateOf(0) }
    val state = rememberPullToRefreshState()
    suspend fun load() {
        loading = true; err = null
        try {
            attempt { Api.quotes() }.onSuccess { qTime = it.first; quotes = it.second }.onFailure { err = it.userMessage() }
            attempt { Api.flashes() }.onSuccess { flashes = it.second }.onFailure { err = err ?: it.userMessage() }
        } finally { loading = false }
    }
    LaunchedEffect(Unit) { load() }
    if (state.isRefreshing) LaunchedEffect(true) { focusReload++; try { load() } finally { state.endRefresh() } }
    Box(Modifier.fillMaxSize().clipToBounds().nestedScroll(state.nestedScrollConnection)) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = cs.surface)) {
                    Column(Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("全球指数", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            if (qTime.isNotBlank()) Text(qTime, fontSize = 12.sp, color = cs.onSurfaceVariant)
                        }
                        Spacer(Modifier.height(8.dp))
                        if (quotes.isEmpty()) Text(if (loading) "加载中…" else (err ?: "暂无数据"), color = cs.onSurfaceVariant, fontSize = 14.sp)
                        quotes.forEach { q ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(q.flag, Modifier.width(28.dp))
                                Text(q.name, Modifier.weight(1f), fontSize = 15.sp)
                                val c = when (q.up) { true -> Up; false -> Down; else -> cs.onSurfaceVariant }
                                Text(q.pct.ifBlank { "--" }, color = c, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            }
                        }
                    }
                }
            }
            item(key = "position_meter") { PositionMeterCard(focusReload) }
            item(key = "market_focus") { MarketFocusCard(focusReload) }
            item(key = "market_sentiment") { MarketSentimentCard(focusReload) }
            item { Text("7×24 快讯", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp, top = 6.dp)) }
            var lastDay: String? = null
            flashes.forEach { f ->
                if (f.day != null && f.day != lastDay) { lastDay = f.day; val d = f.day; item { Text(d, fontSize = 12.sp, color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp)) } }
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = cs.surface)) {
                        Column(Modifier.fillMaxWidth().copyMenu { flashCopyItems(f) }.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(f.time, fontSize = 12.sp, color = if (f.important) Up else cs.primary, fontWeight = FontWeight.SemiBold)
                                if (f.important) { Spacer(Modifier.width(6.dp)); Chip("重要", Up) }
                            }
                            if (f.title.isNotBlank()) Text(f.title, fontWeight = FontWeight.Medium, fontSize = 15.sp, modifier = Modifier.padding(top = 4.dp))
                            if (f.text.isNotBlank() && f.text != f.title) Text(f.text, fontSize = 14.sp, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp), lineHeight = 21.sp)
                        }
                    }
                }
            }
            item { Text("行情和快讯来自牛来网站，仅供参考", fontSize = 11.sp, color = cs.onSurfaceVariant, modifier = Modifier.fillMaxWidth().padding(12.dp)) }
        }
        PullToRefreshContainer(state = state, modifier = Modifier.align(Alignment.TopCenter))
    }
}

@Composable
fun MeTab() {
    val user = Session.user.value
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    var confirmLogout by remember { mutableStateOf(false) }
    var clearSavedToo by remember { mutableStateOf(false) }
    var hasSaved by remember(user) { mutableStateOf(com.gushiin.app.data.SavedLogin.hasAny(ctx)) }
    val say = toast()
    var showDiag by remember { mutableStateOf(false) }
    // 系统通知开关、查询间隔
    var noticeOn by remember { mutableStateOf(com.gushiin.app.NoticeCheck.enabled(ctx)) }
    var noticeEvery by remember { mutableStateOf(com.gushiin.app.NoticeCheck.interval(ctx)) }
    var noticeDenied by remember { mutableStateOf(false) }
    val permLauncher = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) { com.gushiin.app.NoticeCheck.setEnabled(ctx, true); noticeOn = true } else noticeDenied = true
    }
    fun toggleNotice() {
        if (noticeOn) { com.gushiin.app.NoticeCheck.setEnabled(ctx, false); noticeOn = false; return }
        val needAsk = android.os.Build.VERSION.SDK_INT >= 33 && androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        if (needAsk) permLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        else { com.gushiin.app.NoticeCheck.setEnabled(ctx, true); noticeOn = true; if (!com.gushiin.app.NoticeCheck.canPost(ctx)) noticeDenied = true }
    }
    var avatar by remember(user?.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(user?.id) { if (user != null) avatar = attempt { Api.profile(user.id).avatar }.getOrNull() }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Row(Modifier.fillMaxWidth().background(cs.surface).padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(avatar, user?.name ?: "?", 56)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(user?.name ?: "未登录", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Text(if (user != null) "UID ${user.id}" else "登录后可以发帖、回帖、点赞和搜索", fontSize = 13.sp, color = cs.onSurfaceVariant)
                }
                if (user == null) Button(onClick = { Nav.push(Screen.Login) }) { Text("登录") }
            }
            Spacer(Modifier.height(10.dp))
        }
        fun row(label: String, icon: ImageVector, badge: Int = 0, onClick: () -> Unit) {
            item {
                Row(Modifier.fillMaxWidth().background(cs.surface).clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, null, tint = cs.primary)
                    Spacer(Modifier.width(16.dp))
                    Text(label, Modifier.weight(1f), fontSize = 16.sp)
                    if (badge > 0) Badge { Text("$badge") }
                    Icon(Icons.Default.ChevronRight, null, tint = cs.outline, modifier = Modifier.size(18.dp))
                }
                HorizontalDivider(color = cs.outlineVariant, thickness = 0.5.dp)
            }
        }
        fun header(t: String) = item { Text(t, Modifier.padding(start = 20.dp, top = 16.dp, bottom = 6.dp), fontSize = 13.sp, color = cs.onSurfaceVariant, fontWeight = FontWeight.Medium) }
        if (user != null) {
            item { MeQuickGrid(user) }
            MeMenu.groups(user.id).forEach { g ->
                header(g.title)
                g.items.forEach { e -> row(e.name, e.icon, when (e.key) { "notices" -> user.unread; "mymsg" -> PmState.unread.intValue; else -> 0 }) { e.open() } }
            }
        }
        header("设置")
        row("外观：" + listOf("跟随系统", "浅色", "深色")[themeMode.intValue], Icons.Default.Settings) {
            themeMode.intValue = (themeMode.intValue + 1) % 3
            ctx.getSharedPreferences("app", 0).edit().putInt("theme", themeMode.intValue).apply()
        }
        item {
            Row(Modifier.fillMaxWidth().background(cs.surface).clickable { toggleNotice() }.padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Notifications, null, tint = cs.primary)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text("系统通知", fontSize = 16.sp)
                    Text(if (noticeOn) "网站有新通知时在手机通知栏提醒" else "已关闭", fontSize = 12.sp, color = cs.onSurfaceVariant)
                }
                Switch(checked = noticeOn, onCheckedChange = { toggleNotice() })
            }
            HorizontalDivider(color = cs.outlineVariant, thickness = 0.5.dp)
        }
        if (noticeOn) {
            row("后台查询间隔：" + com.gushiin.app.data.NoticeAlerts.intervalLabel(noticeEvery), Icons.Default.Schedule) {
                noticeEvery = com.gushiin.app.data.NoticeAlerts.nextInterval(noticeEvery)
                com.gushiin.app.NoticeCheck.setInterval(ctx, noticeEvery)
            }
            row("允许后台运行、自启动（系统设置）", Icons.Default.Settings) {
                runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + ctx.packageName))) }
            }
            item {
                Text("App 打开时每分钟查一次；切到后台后，按上面的间隔查（安卓最短 15 分钟），系统省电时可能更晚。" +
                    "在鸿蒙卓易通或国产系统里，后台可能被限制：通知不准时，请在系统设置里允许本 App 后台运行、自启动，并关掉电池优化。" +
                    "打开开关时已有的未读不再弹，只提醒之后新来的。",
                    Modifier.padding(horizontal = 20.dp, vertical = 8.dp), fontSize = 12.sp, color = cs.onSurfaceVariant, lineHeight = 17.sp)
            }
        }
        row("在浏览器里打开网站", Icons.Default.Share) {
            runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(Api.BASE))) }
        }
        row("诊断日志（登录出问题时发给开发者）", Icons.Default.Info) { showDiag = true }
        if (hasSaved) row("清除保存的密码（社区和量化平台）", Icons.Default.Key) { com.gushiin.app.data.SavedLogin.clear(ctx); hasSaved = false; QuantState.autoNote.value = null; say("已清除社区和量化平台保存的密码") }
        if (user != null) row("退出登录", Icons.Default.ExitToApp) { clearSavedToo = false; confirmLogout = true }
        item { Text("牛来股市社区 非官方原生客户端 ${com.gushiin.app.BuildConfig.VERSION_NAME}", Modifier.fillMaxWidth().padding(20.dp), fontSize = 12.sp, color = cs.onSurfaceVariant) }
    }
    if (showDiag) DiagDialog { showDiag = false }
    if (noticeDenied) AlertDialog(
        onDismissRequest = { noticeDenied = false },
        title = { Text("没有通知权限") },
        text = { Text("系统没允许本 App 发通知，所以弹不出来。请到系统设置里打开本 App 的通知权限。") },
        confirmButton = { TextButton(onClick = {
            noticeDenied = false
            val i = if (android.os.Build.VERSION.SDK_INT >= 26) android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                else android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + ctx.packageName))
            runCatching { ctx.startActivity(i) }
        }) { Text("去设置") } },
        dismissButton = { TextButton(onClick = { noticeDenied = false }) { Text("取消") } },
    )
    if (confirmLogout) AlertDialog(
        onDismissRequest = { confirmLogout = false },
        title = { Text("退出登录？") },
        text = {
            Column {
                Text("会清除这台手机上保存的登录状态。")
                if (hasSaved) Row(Modifier.padding(top = 8.dp).clickable { clearSavedToo = !clearSavedToo }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(clearSavedToo, { clearSavedToo = it })
                    Text("同时清除保存的密码（社区和量化平台）")
                }
            }
        },
        confirmButton = { TextButton(onClick = {
            confirmLogout = false; Api.logout(); Session.user.value = null
            // 退出后不再自动用保存的密码登回去；不清除的话，下次登录页仍自动填好
            if (clearSavedToo) { com.gushiin.app.data.SavedLogin.clear(ctx); hasSaved = false } else com.gushiin.app.data.SavedLogin.setAuto(ctx, false)
            HomeState.reset()
        }) { Text("退出") } },
        dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text("取消") } },
    )
}

/** 诊断日志：可以直接截图，也可以复制。日志里没有密码，Cookie 只记名字和长度 */
@Composable
fun DiagDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var text by remember { mutableStateOf(com.gushiin.app.data.Diag.report()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("诊断日志") },
        text = {
            androidx.compose.foundation.text.selection.SelectionContainer {
                Text(text, Modifier.heightIn(max = 420.dp).verticalScroll(androidx.compose.foundation.rememberScrollState()),
                    fontSize = 11.sp, lineHeight = 15.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
            }
        },
        confirmButton = { TextButton(onClick = { com.gushiin.app.data.Diag.copy(ctx) }) { Text("复制") } },
        dismissButton = {
            Row {
                TextButton(onClick = { com.gushiin.app.data.Diag.clear(); text = com.gushiin.app.data.Diag.report() }) { Text("清空") }
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
        },
    )
}

/** 2.1.15：上次闪退后再打开 App 时弹出，可以一键复制堆栈发给开发者 */
@Composable
fun CrashDialog(stack: String, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("上次闪退了") },
        text = {
            Column {
                Text("下面是闪退时的出错位置，已经记进诊断日志，不含密码和 Cookie 值。点「复制堆栈」发给开发者就能定位。", fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(stack, Modifier.heightIn(max = 320.dp).verticalScroll(androidx.compose.foundation.rememberScrollState()),
                        fontSize = 10.5.sp, lineHeight = 14.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                }
            }
        },
        confirmButton = { TextButton(onClick = { com.gushiin.app.data.CrashLog.copy(ctx, stack) }) { Text("复制堆栈") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}
