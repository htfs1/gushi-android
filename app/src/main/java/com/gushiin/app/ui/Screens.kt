package com.gushiin.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mail
import androidx.compose.ui.platform.testTag
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.gushiin.app.data.Api
import com.gushiin.app.data.FormSpec
import com.gushiin.app.data.Notice
import com.gushiin.app.data.UserProfile
import kotlinx.coroutines.launch

@Composable
fun NoticesScreen() {
    val user = Session.user.value
    val ctx = LocalContext.current
    val paged = remember(user?.id) {
        Paged<Notice>({ p -> if (user == null) emptyList<Notice>() to false else Api.notices(user.id, p) }, { it.text + it.link + it.time })
    }
    SubScaffold("通知") { pad ->
        if (user == null) { Box(Modifier.padding(pad)) { CenterMsg("登录后才能看通知", "去登录") { Nav.replaceTop(Screen.Login) } }; return@SubScaffold }
        Box(Modifier.padding(pad)) {
            PagedList(paged, Modifier.fillMaxSize(), empty = "暂时没有通知") { n ->
                val cs = MaterialTheme.colorScheme
                Column(Modifier.fillMaxWidth().background(if (n.unread) cs.primaryContainer.copy(alpha = .35f) else cs.surface)
                    .clickable(enabled = n.link != null) { n.link?.let { Nav.open(ctx, it) } }) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        if (n.avatar != null || n.actor != null) { Avatar(n.avatar, n.actor ?: "?", 36); Spacer(Modifier.width(12.dp)) }
                        Column(Modifier.weight(1f)) {
                            Text(n.text, fontSize = 15.sp, lineHeight = 22.sp, maxLines = 6)
                            n.time?.let { Text(it, fontSize = 12.sp, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp)) }
                        }
                    }
                    HorizontalDivider(color = cs.outlineVariant, thickness = 0.5.dp)
                }
            }
        }
    }
    LaunchedEffect(Unit) { attempt { Api.me() }.getOrNull()?.let { Session.user.value = it } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen() {
    val user = Session.user.value
    var q by remember { mutableStateOf("") }
    var scope by remember { mutableIntStateOf(0) }
    val scopes = listOf("标题", "内容", "回帖")
    var active by remember { mutableStateOf<Pair<String, Int>?>(null) }
    Scaffold(topBar = {
        TopAppBar(title = {
            OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(end = 8.dp), placeholder = { Text("搜索帖子") }, singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = { if (q.isNotEmpty()) IconButton(onClick = { q = "" }) { Icon(Icons.Default.Close, "清空") } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { if (q.isNotBlank()) active = q.trim() to scope }))
        }, navigationIcon = { IconButton(onClick = { Nav.pop() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface))
    }, containerColor = MaterialTheme.colorScheme.background) { pad ->
        Column(Modifier.padding(pad)) {
            Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                scopes.forEachIndexed { i, s -> FilterChip(scope == i, { scope = i; if (q.isNotBlank()) active = q.trim() to i }, { Text(s) }) }
            }
            if (user == null) { CenterMsg("网站的搜索要登录后才能用", "去登录") { Nav.push(Screen.Login) }; return@Column }
            val a = active
            if (a == null) { CenterMsg("输入关键词，按键盘上的搜索"); return@Column }
            key(a) {
                val paged = remember { topicPaged { p -> if (p > 1) com.gushiin.app.data.ListPage(emptyList(), p, false, null) else Api.search(a.first, scopes[a.second]) } }
                PagedList(paged, Modifier.fillMaxSize(), empty = "没有找到相关帖子") { TopicRow(it) }
            }
        }
    }
}

@Composable
fun UserScreen(s: Screen.User) {
    var prof by remember(s.id) { mutableStateOf<UserProfile?>(null) }
    var tab by remember(s.id) { mutableIntStateOf(0) }
    LaunchedEffect(s.id) { prof = attempt { Api.profile(s.id) }.getOrNull() }
    val tabs = listOf("主题" to "topics", "回帖" to "replies")
    SubScaffold(prof?.name ?: s.name ?: "用户") { pad ->
        Column(Modifier.padding(pad)) {
            Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(prof?.avatar, prof?.name ?: s.name ?: "?", 56)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(prof?.name ?: s.name ?: "", fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                    prof?.info?.takeIf { it.isNotEmpty() }?.let { Text(it.joinToString("  ·  "), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3) }
                }
                // 2.1.17：和网页用户主页的「私信」按钮一样，进和他的会话（自己的主页不显示）
                val me = Session.user.value
                if (s.id != me?.id) {
                    FilledTonalButton(onClick = { if (me == null) Nav.push(Screen.Login) else Nav.push(Screen.PmChat(s.id, prof?.name ?: s.name)) },
                        Modifier.testTag("user-pm"), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
                        Icon(Icons.Default.Mail, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("发私信", fontSize = 13.sp)
                    }
                }
            }
            TabRow(tab, containerColor = MaterialTheme.colorScheme.surface) {
                tabs.forEachIndexed { i, (n, _) -> Tab(tab == i, { tab = i }, text = { Text(n) }) }
            }
            key(tab) {
                val paged = remember { topicPaged { p -> Api.list("/user/${s.id}?tab=${tabs[tab].second}", p) } }
                PagedList(paged, Modifier.fillMaxSize()) { TopicRow(it) }
            }
        }
    }
}

@Composable
fun UserListScreen(s: Screen.UserList) {
    val paged = remember(s) { topicPaged { p -> Api.list(s.path, p) } }
    SubScaffold(s.title) { pad -> Box(Modifier.padding(pad)) { PagedList(paged, Modifier.fillMaxSize()) { TopicRow(it) } } }
}

@OptIn(ExperimentalMaterial3Api::class)

@Composable
fun ImageScreen(s: Screen.Image) {
    // 2.2.3：双击放大/还原、双指缩放、放大后拖动，拖不出图片范围；单击关闭
    var zs by remember(s.url) { mutableStateOf(ZoomMath.IDENTITY) }
    var box by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    var img by remember(s.url) { mutableStateOf(androidx.compose.ui.geometry.Size.Unspecified) }
    val scope = rememberCoroutineScope()
    var anim by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun fit(): Pair<Float, Float> {
        val iw = if (img.isSpecified) img.width else 0f
        val ih = if (img.isSpecified) img.height else 0f
        return ZoomMath.fitSize(box.width.toFloat(), box.height.toFloat(), iw, ih)
    }
    // 2.1.22：大图盖在帖子页上面，返回键先关大图
    androidx.activity.compose.BackHandler { Nav.pop() }
    Box(Modifier.fillMaxSize().background(Color.Black)
        .onSizeChanged { box = it }
        .pointerInput(s.url) {
            detectTapGestures(
                onTap = { Nav.pop() },
                onDoubleTap = { p ->
                    val (fw, fh) = fit()
                    val from = zs
                    val to = ZoomMath.doubleTap(from, p.x, p.y, box.width.toFloat(), box.height.toFloat(), fw, fh)
                    anim?.cancel()
                    anim = scope.launch {
                        androidx.compose.animation.core.animate(0f, 1f, animationSpec = androidx.compose.animation.core.tween(220)) { t, _ ->
                            zs = ZoomMath.lerp(from, to, t)
                        }
                    }
                })
        }
        .pointerInput(s.url) {
            detectTransformGestures { centroid, pan, zoom, _ ->
                anim?.cancel()
                val (fw, fh) = fit()
                zs = ZoomMath.transform(zs, zoom, pan.x, pan.y, centroid.x, centroid.y, box.width.toFloat(), box.height.toFloat(), fw, fh)
            }
        }) {
        AsyncImage(s.url, null,
            Modifier.fillMaxSize().testTag("image_viewer").graphicsLayer(scaleX = zs.scale, scaleY = zs.scale, translationX = zs.tx, translationY = zs.ty),
            contentScale = ContentScale.Fit,
            onSuccess = { st -> img = st.painter.intrinsicSize })
        IconButton(onClick = { Nav.pop() }, Modifier.statusBarsPadding().padding(8.dp)) { Icon(Icons.Default.Close, "关闭", tint = Color.White) }
    }
}
