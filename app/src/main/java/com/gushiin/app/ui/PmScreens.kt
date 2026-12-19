package com.gushiin.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Mail
import androidx.compose.material.icons.outlined.PersonOff
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gushiin.app.data.*
import kotlinx.coroutines.launch

/** 私信未读总数：「我的」入口角标用，打开会话列表、后台查通知时更新 */
object PmState { val unread = mutableIntStateOf(0) }

@Composable
fun PmInboxScreen() {
    val cs = MaterialTheme.colorScheme
    val uid = Session.user.value?.id
    val l = remember(uid) { Loadable { PrivateMsg.loadInbox(uid ?: error("请先登录")).also { PmState.unread.intValue = it.unreadTotal } } }
    // 从对话页回来时重新取一次，未读数才对
    LaunchedEffect(Nav.stack.size) { if (Nav.stack.lastOrNull() == Screen.PmInbox) l.load() }
    SubScaffold("我的私信", actions = {
        if (uid != null) IconButton(onClick = { Nav.push(Screen.PmNew) }) { Icon(Icons.Default.Edit, "发私信") }
        IconButton(onClick = { l.load() }) { Icon(Icons.Default.Refresh, "刷新") }
    }) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            if (uid == null) { EmptyState("登录后才能看私信", action = "去登录") { Nav.push(Screen.Login) }; return@Box }
            LoadableBox(l) { inbox ->
                if (inbox.threads.isEmpty()) EmptyState("还没有私信", Icons.Outlined.MailOutline, action = "发私信") { Nav.push(Screen.PmNew) }
                else LazyColumn(Modifier.fillMaxSize()) {
                    safeItemsIndexed(inbox.threads, "p:", key = { _, t -> t.peer }) { _, t ->
                        Row(Modifier.fillMaxWidth().clickable { Nav.push(Screen.PmChat(t.peer, t.name)) }.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            BadgedBox(badge = { if (t.unread > 0) Badge { Text(if (t.unread > 99) "99+" else "${t.unread}") } }) { Avatar(t.avatar, t.name, 42) }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(t.name, Modifier.weight(1f), fontSize = 15.sp, fontWeight = if (t.unread > 0) FontWeight.Bold else FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(t.time, fontSize = 11.5.sp, color = cs.onSurfaceVariant)
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(t.preview, Modifier.weight(1f), fontSize = 13.sp, color = if (t.unread > 0) cs.onSurface else cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    t.count?.let { Text("$it 条", Modifier.padding(start = 8.dp), fontSize = 11.sp, color = cs.onSurfaceVariant) }
                                }
                            }
                        }
                        HorizontalDivider(Modifier.padding(start = 68.dp), color = cs.outlineVariant.copy(alpha = .6f), thickness = 0.5.dp)
                    }
                    item { Spacer(Modifier.height(88.dp)) }   // 给右下角「发私信」按钮让位
                }
            }
            // 2.1.17：新建会话入口，一直浮在右下角
            ExtendedFloatingActionButton(onClick = { Nav.push(Screen.PmNew) }, modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(16.dp),
                icon = { Icon(Icons.Default.Edit, null) }, text = { Text("发私信") })
        }
    }
}

@Composable
fun PmChatScreen(s: Screen.PmChat) {
    val cs = MaterialTheme.colorScheme
    val user = Session.user.value
    val l = remember(s.peer) { Loadable { PrivateMsg.loadConversation(user?.id ?: error("请先登录"), s.peer, user?.name) } }
    val state = rememberLazyListState()
    var jumped by remember(s.peer) { mutableStateOf(false) }
    var text by rememberSaveable(s.peer) { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var sendError by remember(s.peer) { mutableStateOf<String?>(null) }
    val say = toast()
    val scope = rememberCoroutineScope()
    val c = l.value
    // 网页 mymsg_scroll_stream：第一次打开停在第一条未读，发完消息回到最底下
    LaunchedEffect(c) {
        if (c == null || c.items.isEmpty()) return@LaunchedEffect
        if (!jumped) { state.scrollToItem(c.startIndex); jumped = true } else state.scrollToItem(c.items.size - 1)
    }
    // 键盘弹起时列表变矮：原来停在最底下的话，继续贴着最后一条
    val imeOpen = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
    var atBottom by remember { mutableStateOf(true) }
    LaunchedEffect(state) { snapshotFlow { !state.canScrollForward }.collect { if (!imeOpen) atBottom = it } }
    LaunchedEffect(imeOpen) {
        val n = c?.items?.size ?: 0
        if (imeOpen && atBottom && n > 0) state.scrollToItem(n - 1)
    }
    SubScaffold(c?.peerName ?: s.name ?: "私信", actions = { IconButton(onClick = { l.load() }) { Icon(Icons.Default.Refresh, "刷新") } }) { pad ->
        // consumeWindowInsets：顶栏和系统栏已经由 pad 让出来；键盘弹起时 imePadding 只再让出键盘多出来的那段
        Column(Modifier.padding(pad).consumeWindowInsets(pad).fillMaxSize().imePadding()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LoadableBox(l) { conv ->
                    if (conv.missing != null) EmptyState(conv.missing, Icons.Outlined.PersonOff)
                    else if (conv.items.isEmpty()) EmptyState("还没有消息，发第一条吧", Icons.Outlined.MailOutline)
                    else LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(vertical = 8.dp)) {
                        itemsIndexed(conv.items) { _, it ->
                            when (it) {
                                is PrivateMsg.Item.Day -> Text(it.text, Modifier.fillMaxWidth().padding(vertical = 6.dp), fontSize = 11.5.sp,
                                    color = cs.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                                PrivateMsg.Item.UnreadDivider -> Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    HorizontalDivider(Modifier.weight(1f), color = cs.primary.copy(alpha = .5f))
                                    Text("以下为新消息", Modifier.padding(horizontal = 8.dp), fontSize = 12.sp, color = cs.primary)
                                    HorizontalDivider(Modifier.weight(1f), color = cs.primary.copy(alpha = .5f))
                                }
                                is PrivateMsg.Item.Msg -> PmBubble(it)
                            }
                        }
                    }
                }
            }
            // 2.1.17：发送栏一直在底部（加载中也在，只是不能点）。网站不让回、用户不存在时，照网站原话显示原因
            HorizontalDivider(color = cs.outlineVariant, thickness = 0.5.dp)
            val f = c?.form
            val blocked = c?.let { it.form == null }
            if (blocked == true) Text(c.missing ?: c.disabled ?: "这个会话暂时不能回复", Modifier.fillMaxWidth().background(cs.surface).navigationBarsPadding().padding(14.dp),
                fontSize = 13.sp, color = cs.onSurfaceVariant)
            else Column(Modifier.fillMaxWidth().background(cs.surface).navigationBarsPadding()) {
                sendError?.let { e ->
                    Text(e, Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 6.dp), fontSize = 12.5.sp, color = cs.error)
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.Bottom) {
                    OutlinedTextField(text, { text = it; sendError = null }, Modifier.weight(1f).heightIn(min = 44.dp, max = 140.dp).testTag("pm-input"),
                        enabled = f != null && !sending,
                        placeholder = { Text(if (f == null) "加载中…" else "写私信…", fontSize = 14.sp) }, shape = RoundedCornerShape(22.dp),
                        supportingText = if (f != null && f.max > 0 && text.length > f.max * 0.8) { { Text("${text.trim().length}/${f.max}") } } else null)
                    Spacer(Modifier.width(6.dp))
                    FilledIconButton(onClick = {
                        val form = f ?: return@FilledIconButton
                        PrivateMsg.check(text, form)?.let { sendError = it; return@FilledIconButton }
                        sending = true
                        scope.launch {
                            attempt { PrivateMsg.send(user!!.id, c!!, text) }.onSuccess { r ->
                                // 失败时原样显示网站返回的原因（网站没给原因时是网页的「发送失败，请重试」）
                                if (r.ok) { text = ""; sendError = null; runCatching { l.load() }.onFailure { com.gushiin.app.data.Diag.log("私信已发出，刷新对话出错：${it.message}") } } else sendError = r.message ?: "发送失败，请重试"
                            }.onFailure { sendError = "发送失败：${it.userMessage()}" }
                            sending = false
                        }
                    }, enabled = f != null && !sending && text.isNotBlank(), modifier = Modifier.padding(bottom = 4.dp).testTag("pm-send")) {
                        if (sending) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(Icons.AutoMirrored.Filled.Send, "发送")
                    }
                }
            }
        }
    }
}

@Composable
private fun PmBubble(m: PrivateMsg.Item.Msg) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = if (m.mine) Arrangement.End else Arrangement.Start) {
        if (!m.mine) { Avatar(m.avatar, m.author, 32); Spacer(Modifier.width(8.dp)) }
        Column(Modifier.widthIn(max = 290.dp), horizontalAlignment = if (m.mine) Alignment.End else Alignment.Start) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!m.mine) { Text(m.author, fontSize = 12.sp, fontWeight = FontWeight.SemiBold); Spacer(Modifier.width(6.dp)) }
                Text(m.time, fontSize = 11.sp, color = cs.onSurfaceVariant)
                m.read?.let { Spacer(Modifier.width(6.dp)); Text(if (it) "已读" else "未读", fontSize = 11.sp, color = if (it) cs.onSurfaceVariant else cs.primary) }
            }
            Spacer(Modifier.height(2.dp))
            Box(Modifier.clip(RoundedCornerShape(14.dp)).background(if (m.mine) cs.primaryContainer else cs.surfaceVariant)
                .copyMenu { listOf(CopyItem("复制", m.text.ifBlank { com.gushiin.app.data.Parser.plainText(m.blocks) })) }
                .padding(horizontal = 12.dp, vertical = 8.dp)) {
                if (m.blocks.isNotEmpty()) BlocksView(m.blocks) else Text(m.text, fontSize = 14.5.sp)
            }
        }
        if (m.mine) { Spacer(Modifier.width(8.dp)); Avatar(m.avatar, m.author, 32) }
    }
}

/**
 * 新建会话（2.1.17）。网站没有按用户名查人的接口，这里搜的是 App 里见过的用户（帖子、楼层、私信、主页，见 [KnownUsers]）；
 * 也可以直接输入对方的用户 ID 或主页链接。选好后进对话页，发不发、能不能发由网站的私信页决定（照网页显示原因）。
 */
@Composable
fun PmNewScreen() {
    val cs = MaterialTheme.colorScheme
    val me = Session.user.value
    var q by rememberSaveable { mutableStateOf("") }
    val matches = remember(q) { KnownUsers.search(q, exclude = me?.id) }
    val id = remember(q) { KnownUsers.idFrom(q)?.takeIf { it != me?.id } }
    fun open(peer: Long, name: String?) = Nav.replaceTop(Screen.PmChat(peer, name))
    SubScaffold("发私信") { pad ->
        Column(Modifier.padding(pad).consumeWindowInsets(pad).fillMaxSize().imePadding()) {
            if (me == null) { EmptyState("登录后才能发私信", action = "去登录") { Nav.push(Screen.Login) }; return@Column }
            OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).testTag("pm-new-search"), singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, null) },
                placeholder = { Text("搜索用户名，或输入用户 ID", fontSize = 14.sp) }, shape = RoundedCornerShape(24.dp))
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                if (id != null) item("id") {
                    val known = KnownUsers.all().firstOrNull { it.id == id }
                    PmUserRow(known?.avatar, known?.name ?: "用户 ID $id", if (known != null) "用户 ID $id" else "按用户 ID 打开对话") { open(id, known?.name) }
                }
                if (q.isBlank() && matches.isNotEmpty()) item("h") {
                    Text("最近见过的用户", Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp), fontSize = 12.sp, color = cs.onSurfaceVariant)
                }
                safeItemsIndexed(matches.filter { it.id != id }, "u:", key = { _, u -> u.id }) { _, u ->
                    PmUserRow(u.avatar, u.name, null) { open(u.id, u.name) }
                }
                item("tip") {
                    Text(
                        if (q.isNotBlank() && matches.isEmpty() && id == null) "没找到「${q.trim()}」。网站没有按用户名找人的接口，这里只能搜到在 App 里见过的用户（看过的帖子、楼层、私信、主页）。也可以输入对方的用户 ID，或粘贴他的主页链接。"
                        else "网站没有按用户名找人的接口，这里列的是在 App 里见过的用户。找不到的话，输入对方的用户 ID 或粘贴主页链接；也可以在他的主页或帖子楼层里点「发私信」。",
                        Modifier.padding(16.dp), fontSize = 12.5.sp, color = cs.onSurfaceVariant, lineHeight = 18.sp)
                }
            }
        }
    }
}

@Composable
private fun PmUserRow(avatar: String?, name: String, sub: String?, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(avatar, name, 38)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            sub?.let { Text(it, fontSize = 12.sp, color = cs.onSurfaceVariant) }
        }
        Icon(Icons.Outlined.MailOutline, "发私信", tint = cs.primary)
    }
}
