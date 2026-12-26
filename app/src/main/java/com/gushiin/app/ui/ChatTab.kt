package com.gushiin.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.*
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.gushiin.app.data.*
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.*

/** 打开聊天室后要停在哪：target 是第一条未读的 id，null 表示停在最新一条。界面消费后置回 null */
data class ChatOpen(val target: String?)

/** 聊天室状态放在 App 级：切底栏、断线重连都不丢消息，也不重建列表 */
object ChatState {
    val messages = mutableStateListOf<ChatMessage>()
    val ep = mutableStateOf<ChatEndpoints?>(null)
    val error = mutableStateOf<String?>(null)
    val loading = mutableStateOf(false)
    val loadingOlder = mutableStateOf(false)
    val hasBefore = mutableStateOf(true)
    val live = mutableStateOf(false)
    /** 自己发出一条消息时加一：列表据此回到底部 */
    val sentTick = mutableIntStateOf(0)
    /** 聊天室未读数（底栏角标），网页 refreshReminders 的 all_unread */
    val unread = mutableIntStateOf(0)
    /** 这次打开时第一条未读的消息 id：列表在它前面画「以下为新消息」 */
    val unreadFrom = mutableStateOf<String?>(null)
    /** 每次打开聊天室加载完设一次，列表据此滚到第一条未读或最新一条 */
    val pendingOpen = mutableStateOf<ChatOpen?>(null)
    /**
     * 2.2.3：在聊天室点链接（帖子、股票、网页）会盖一个新页面上来，聊天室这一页被拿掉。
     * 以前拿掉时就断开、回来重新按未读定位加载，于是跳回最开始的位置。现在拿掉时如果是被盖住（Nav.stack 不空），
     * 连接不断、已加载的消息不动，只记下当时看的那条和偏移；回来时停在原位，不重新加载。超过 PARK_MAX_MS 才按原来的方式重开。
     */
    data class Park(val anchorId: String?, val offset: Int, val follow: Boolean, val unseen: Int, val at: Long)
    @Volatile var park: Park? = null
    const val PARK_MAX_MS = 30 * 60 * 1000L

    /** 回来时能不能直接接着看：停的时间不长，消息还在 */
    fun resumable(p: Park?, now: Long, hasMessages: Boolean): Boolean = p != null && now - p.at in 0..PARK_MAX_MS && hasMessages

    /** 倒序列表里记下的那条现在在第几项；跟随最新或找不到时回到第 0 项（最新） */
    fun parkIndex(p: Park, ids: List<String>): Int {
        if (p.follow || p.anchorId == null) return 0
        val i = ids.indexOf(p.anchorId)
        return if (i < 0) 0 else ids.size - 1 - i
    }

    /** 第一条未读不在已加载的页里时，最多往前多加载几页 */
    const val MAX_BACK_PAGES = 10
    private var lastSeen: String? = null
    private var disconnect: (() -> Unit)? = null
    /** 每次连接一个编号：旧连接晚到的 Closed 不影响新连接 */
    private var gen = 0
    private var wanted = false
    private var retries = 0
    private var job: kotlinx.coroutines.Job? = null
    /** 测试替身：Robolectric 里不开真的实时连接 */
    internal var connector: suspend (ChatEndpoints, kotlinx.coroutines.CoroutineScope, (ChatEvent) -> Unit) -> (() -> Unit) =
        { e, s, cb -> Chat.connect(e, s, cb) }

    fun merge(cur: List<ChatMessage>, incoming: List<ChatMessage>) = Chat.merge(cur, incoming)

    /** 原地合并：只插入新消息、替换变了的，不清空列表，滚动位置和 key 都保持 */
    fun apply(incoming: List<ChatMessage>, recalls: Set<String> = emptySet()) {
        if (recalls.isNotEmpty()) messages.removeAll { it.id in recalls }
        val target = Chat.merge(messages, incoming).filter { it.id !in recalls }
        Chat.patch(messages, target)
    }

    private fun realNewest() = messages.lastOrNull { !it.id.startsWith("local-") }

    /** 从本地最新一条往后补拉；拉太多页（断线太久）就清掉重拉最新一页，不留中间的空洞 */
    private suspend fun catchUp(e: ChatEndpoints) {
        val newest = realNewest()
        if (newest == null) {
            val p = Chat.history(e, "latest"); apply(p.messages, p.recalls); hasBefore.value = p.hasBefore; return
        }
        var cursor = newest.cursor; var pages = 0
        while (pages < 20) {
            val p = Chat.history(e, "after", cursor)
            apply(p.messages, p.recalls); pages++
            if (!p.hasAfter || p.messages.isEmpty()) return
            cursor = p.messages.last().cursor
        }
        messages.clear()
        val p = Chat.history(e, "latest"); apply(p.messages, p.recalls); hasBefore.value = p.hasBefore
    }

    /** 往前一页页加载，直到够得着 cursor 这一条，或者没有更早的了 */
    private suspend fun backTo(e: ChatEndpoints, cursor: String, maxPages: Int): Boolean {
        var pages = 0
        while (!ChatUnreadJump.covers(messages, cursor) && hasBefore.value && pages < maxPages) {
            val first = messages.firstOrNull { !it.id.startsWith("local-") } ?: break
            val p = Chat.history(e, "before", first.cursor); pages++
            val older = p.messages.filter { m -> messages.none { it.id == m.id } }
            messages.addAll(0, older)
            hasBefore.value = p.hasBefore && p.messages.isNotEmpty()
        }
        return ChatUnreadJump.covers(messages, cursor)
    }

    /** 网页 jumpToUnread：direction=around 拉第一条未读附近一页，再补到最新，和实时推送接上 */
    private suspend fun around(e: ChatEndpoints, cursor: String) {
        messages.clear()
        val p = Chat.history(e, "around", cursor)
        apply(p.messages, p.recalls); hasBefore.value = p.hasBefore
        var after = p.hasAfter; var c = realNewest()?.cursor; var n = 0
        while (after && c != null && n < 20) {
            val q = Chat.history(e, "after", c); apply(q.messages, q.recalls); n++
            after = q.hasAfter && q.messages.isNotEmpty(); c = realNewest()?.cursor
        }
    }

    /** 打开聊天室：算出第一条未读，把它和它之后的消息都加载进来。返回第一条未读的 id，没有未读返回 null */
    private suspend fun openAtUnread(e: ChatEndpoints, me: Long): String? {
        // 1. 网站自己的标记：search?mode=unread 的 unread_cursor。返回 null 就是网站说没有未读
        val server = if (e.search != null) attempt { Chat.unreadCursor(e) } else null
        if (server != null && server.isSuccess) {
            val cursor = server.getOrNull()
            if (cursor == null) { catchUp(e); return null }
            if (realNewest() == null) around(e, cursor)
            else {
                catchUp(e)
                if (!backTo(e, cursor, 3)) around(e, cursor)
            }
            backTo(e, cursor, MAX_BACK_PAGES)
            return ChatUnreadJump.firstUnreadId(messages, cursor)
        }
        server?.exceptionOrNull()?.let { Diag.log("聊天室未读位置没拿到，改用本地记录：${it.userMessage()}") }
        // 2. 网站接口拿不到：用本地记的上次读到的最后一条
        catchUp(e)
        val read = ChatReadMark.get(me) ?: return null
        if (!backTo(e, read, MAX_BACK_PAGES)) {
            // 往前加载了很多页还没碰到上次读到的位置：已加载的全是未读，分隔线放在最早一条别人发的前面
            return messages.firstOrNull { !it.id.startsWith("local-") && it.uid != me }?.id
        }
        return ChatUnreadJump.firstAfterRead(messages, read, me)
    }

    /** open=true：用户打开聊天室（要按未读定位）；false：断线自动重连（只补拉，不动位置） */
    fun start(open: Boolean = true) {
        wanted = true
        if (loading.value || live.value) return
        loading.value = true; error.value = null
        val myGen = ++gen
        job = AppScope.scope.launch {
            try {
                val e = ep.value ?: Chat.open().also { ep.value = it }
                if (open) {
                    val me = e.uid.takeIf { it > 0 } ?: Session.user.value?.id ?: 0L
                    val target = openAtUnread(e, me)
                    if (myGen != gen) return@launch
                    unreadFrom.value = target
                    pendingOpen.value = ChatOpen(target)
                } else catchUp(e)
                if (myGen != gen || !wanted) return@launch
                disconnect?.invoke()
                disconnect = connector(e, AppScope.scope) { ev -> AppScope.scope.launch { onEvent(ev, myGen) } }
                live.value = true; retries = 0
            } catch (ex: kotlinx.coroutines.CancellationException) { throw ex
            } catch (ex: Exception) {
                error.value = ex.userMessage(); ep.value = null
                Diag.log("聊天室连接失败：${ex.userMessage()}")
            } finally { if (myGen == gen) loading.value = false }
        }
    }

    internal fun onEvent(ev: ChatEvent, g: Int = gen) {
        when (ev) {
            is ChatEvent.Message -> apply(listOf(ev.m))
            is ChatEvent.Recall -> messages.removeAll { it.id == ev.id }
            is ChatEvent.Clear -> messages.removeAll { it.ts <= ev.cutoff }
            is ChatEvent.Closed -> if (g == gen) {
                live.value = false; disconnect = null
                Diag.log("聊天室连接断开：${ev.reason}")
                // 意外断线：自动重连几次（只补拉新消息，不动列表位置）
                if (wanted && retries < 5) {
                    retries++
                    AppScope.scope.launch { kotlinx.coroutines.delay(2000L * retries); if (wanted && !live.value && g == gen) start(open = false) }
                }
            }
            else -> {}
        }
    }

    /** 刷新底栏未读数；失败不报错 */
    fun refreshUnread() {
        AppScope.scope.launch {
            runCatching {
                val e = ep.value ?: Chat.open().also { ep.value = it }
                Chat.unread(e)?.let { unread.intValue = it.all }
            }
        }
    }

    /** 看到了最新一条：本地记下读到哪，再照网页 markSeenThrough 把网站上的已读推到这条，角标清零 */
    fun seenLatest() {
        val e = ep.value ?: return
        val last = realNewest() ?: return
        val me = e.uid.takeIf { it > 0 } ?: Session.user.value?.id
        if (me != null && last.cursor.isNotEmpty()) ChatReadMark.put(me, last.cursor)
        val through = last.cursor.substringBefore(':').ifEmpty { last.ts.toString() }
        if (through == lastSeen) return
        lastSeen = through; unread.intValue = 0
        AppScope.scope.launch { runCatching { Chat.markSeen(e, through) }.onFailure { lastSeen = null; Diag.log("聊天室标已读失败：${it.message}") } }
    }

    fun stop() { wanted = false; gen++; job?.cancel(); job = null; loading.value = false; disconnect?.invoke(); disconnect = null; live.value = false }

    fun reset() { stop(); ep.value = null; unreadFrom.value = null; pendingOpen.value = null; unread.intValue = 0; lastSeen = null; messages.clear(); hasBefore.value = true; error.value = null }

    fun loadOlder() {
        val e = ep.value ?: return
        val first = messages.firstOrNull() ?: return
        if (loadingOlder.value || !hasBefore.value) return
        loadingOlder.value = true
        AppScope.scope.launch {
            attempt { Chat.history(e, "before", first.cursor) }.onSuccess { p ->
                val older = p.messages.filter { m -> messages.none { it.id == m.id } }
                messages.addAll(0, older)
                hasBefore.value = p.hasBefore && p.messages.isNotEmpty()
            }.onFailure { error.value = it.userMessage() }
            loadingOlder.value = false
        }
    }
}

fun chatTime(ts: Long) = Chat.timeLabel(ts)

/** 聊天输入框的草稿：切页签回来还在。引用、@ 谁都跟着网站脚本的 quoted / selectedMentions 走 */
object ChatDraft {
    val text = mutableStateOf(TextFieldValue(""))
    val quote = mutableStateOf<ChatMessage?>(null)
    /** 选中的会员 (uid, 用户名)，网站最多 5 个 */
    val mentions = mutableStateListOf<Pair<Long, String>>()
    val focusTick = mutableIntStateOf(0)
    /** 2.1.20：选中的行情卡片（网页 selectedStock），发送时带上 stock_token */
    val stock = mutableStateOf<com.gushiin.app.data.ChatPickedStock?>(null)

    fun quote(m: ChatMessage) { quote.value = m; focusTick.intValue++ }

    /** 插入"@用户名 "，照网站：同一个人只记一次，满 5 人就不再加 */
    fun mention(uid: Long, name: String): String? {
        if (mentions.none { it.first == uid }) {
            if (mentions.size >= 5) return "每条消息最多提醒 5 人"
            mentions += uid to name
        }
        val v = text.value
        val sep = if (v.text.isEmpty() || v.text.endsWith(" ") || v.text.endsWith("\n")) "" else " "
        val t = v.text + sep + "@" + name + " "
        text.value = TextFieldValue(t, TextRange(t.length))
        focusTick.intValue++
        return null
    }

    /** 网站：selectedMentions = selectedMentions.filter(u => input.value.includes('@' + u.username)) */
    fun liveMentions(t: String): List<Long> = Chat.keepMentions(t, mentions.toList())
}

@Composable
fun ChatTab() {
    val cs = MaterialTheme.colorScheme
    val user = Session.user.value
    if (user == null) {
        EmptyState("聊天室要登录后才能看", Icons.Outlined.Forum, "去登录") { Nav.push(Screen.Login) }
        return
    }
    val list = ChatState.messages
    // 2.2.3：从链接打开的页面返回时，接着看原来的位置
    val resume = remember {
        ChatState.park?.takeIf { ChatState.resumable(it, System.currentTimeMillis(), list.isNotEmpty()) && ChatState.ep.value?.uid.let { u -> u == null || u == user.id } }
    }
    val initIdx = remember { resume?.let { ChatState.parkIndex(it, list.map { m -> m.id }) } ?: 0 }
    // 倒序布局：第 0 项是最新一条，贴在底部。图片撑高、键盘弹出都以底部为锚
    val state = rememberLazyListState(initIdx, if (resume != null && !resume.follow && initIdx > 0) resume.offset else 0)
    // follow：用户是否“停在底部看最新”。人在底部为真，往上翻为假
    var follow by remember { mutableStateOf(resume?.follow ?: true) }
    DisposableEffect(user.id) {
        if (ChatState.ep.value?.uid != null && ChatState.ep.value?.uid != user.id) ChatState.reset()
        val parked = ChatState.park
        ChatState.park = null
        if (resume != null) {
            // 连接还在就什么都不做；断了只补拉新消息，不动位置
            if (!ChatState.live.value && !ChatState.loading.value) ChatState.start(open = false)
        } else {
            if (parked != null) ChatState.stop()
            ChatState.start()
        }
        onDispose {
            if (Nav.stack.isNotEmpty() && list.isNotEmpty()) {
                val rev = list.asReversed()
                ChatState.park = ChatState.Park(rev.getOrNull(state.firstVisibleItemIndex)?.id, state.firstVisibleItemScrollOffset,
                    follow, 0, System.currentTimeMillis())
            } else ChatState.stop()
        }
    }
    val scope = rememberCoroutineScope()
    val atBottom by remember { derivedStateOf { state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset < 48 } }
    var unseen by remember { mutableIntStateOf(0) }
    // pin：打开时定位到的第一条未读，把它钉在列表顶上，直到用户自己拖动。
    // 倒序列表以最底下那条为锚，下面的图片加载出来会把它往上顶，所以布局一变就重新对齐，不会跳走
    var pin by remember { mutableStateOf<String?>(null) }
    // 打开时的定位做完之前，不标已读（列表刚建好时默认停在底部，不能算"看过了"）
    var settled by remember { mutableStateOf(resume != null) }
    LaunchedEffect(state) {
        snapshotFlow { state.isScrollInProgress to atBottom }.collect { (moving, bottom) ->
            if (moving || bottom) follow = bottom
            if (bottom) unseen = 0
        }
    }
    LaunchedEffect(state) {
        state.interactionSource.interactions.collect { if (it is androidx.compose.foundation.interaction.DragInteraction.Start) pin = null }
    }
    // 最新一条变了：跟随中就回到底部，在往上翻就只计数（右下角「N 条新消息」）。打开时的加载不算新消息
    var newestId by remember { mutableStateOf(list.lastOrNull()?.id) }
    LaunchedEffect(Unit) {
        snapshotFlow { list.lastOrNull()?.id }.collect { id ->
            val prev = newestId; newestId = id
            if (id == null || id == prev) return@collect
            if (ChatState.loading.value || ChatState.pendingOpen.value != null || !settled) return@collect
            val idx = if (prev == null) -1 else list.indexOfLast { it.id == prev }
            val added = if (idx < 0) 0 else list.size - 1 - idx
            if (follow) { pin = null; state.scrollToItem(0) }
            else unseen += list.takeLast(added).count { it.uid != user.id }
        }
    }
    // 打开聊天室加载完：有未读就滚到第一条未读，没有就停在最新一条
    LaunchedEffect(ChatState.pendingOpen.value) {
        val o = ChatState.pendingOpen.value ?: return@LaunchedEffect
        newestId = list.lastOrNull()?.id; unseen = 0
        val idx = o.target?.let { t -> list.asReversed().indexOfFirst { it.id == t } } ?: -1
        if (list.isNotEmpty()) {
            if (idx >= 0) { follow = false; pin = o.target; state.scrollToItem(idx) }
            else { pin = null; follow = true; state.scrollToItem(0) }
        }
        settled = true
        ChatState.pendingOpen.value = null
    }
    // 钉住第一条未读：等列表真正布局出来再对齐，之后布局每变一次（图片加载、新消息插进来）就再对齐一次
    LaunchedEffect(pin) {
        val id = pin ?: return@LaunchedEffect
        snapshotFlow {
            val i = list.indexOfFirst { it.id == id }
            if (i < 0) return@snapshotFlow null
            val idx = list.size - 1 - i
            val info = state.layoutInfo
            if (info.totalItemsCount == 0) return@snapshotFlow null
            val item = info.visibleItemsInfo.firstOrNull { it.index == idx } ?: return@snapshotFlow idx to null
            // 倒序布局里 offset 从底部算起：这一项的上沿要贴到可见区域的上沿
            val top = info.viewportEndOffset - info.afterContentPadding
            idx to (top - (item.offset + item.size))
        }.collect { step ->
            // 用户点了回到底部、发了消息等已经解除钉住：旧的这次收集还没被取消前，不能再把列表拉回去
            if (pin != id) return@collect
            val (idx, delta) = step ?: return@collect
            if (delta == null) state.scrollToItem(idx)
            else if (kotlin.math.abs(delta) > 1) state.scrollBy(-delta.toFloat())
        }
    }
    // 读到底：标已读
    LaunchedEffect(atBottom, list.size, settled) {
        if (settled && atBottom && list.isNotEmpty() && !ChatState.loading.value && ChatState.pendingOpen.value == null) ChatState.seenLatest()
    }
    LaunchedEffect(ChatState.sentTick.intValue) {
        if (ChatState.sentTick.intValue > 0) { pin = null; follow = true; unseen = 0; state.animateScrollToItem(0) }
    }
    var flash by remember { mutableStateOf<String?>(null) }
    val say = toast()
    // 键盘弹出时如果在底部，保持贴底
    val imeBottom = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current)
    LaunchedEffect(imeBottom) { if (follow && list.isNotEmpty()) { pin = null; state.scrollToItem(0) } }
    // 滑到最上面（倒序里的最后几项）加载更早的消息：追加在列表尾部，当前看的那条不动
    val nearTop by remember { derivedStateOf { val info = state.layoutInfo; (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 3 && info.totalItemsCount > 3 } }
    LaunchedEffect(nearTop, list.size) {
        if (nearTop && list.isNotEmpty() && ChatState.hasBefore.value && !ChatState.loadingOlder.value) ChatState.loadOlder()
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().background(cs.surface).padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(if (ChatState.live.value) Down else cs.outline))
            Spacer(Modifier.width(6.dp))
            Text(if (ChatState.live.value) "实时连接中" else if (ChatState.loading.value) "连接中…" else "未连接", fontSize = 12.sp, color = cs.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            if (!ChatState.live.value && !ChatState.loading.value) TextButton(onClick = { ChatState.start() }) { Text("重新连接") }
        }
        ChatState.error.value?.let { Text(it, Modifier.fillMaxWidth().background(cs.errorContainer).padding(horizontal = 14.dp, vertical = 6.dp), fontSize = 12.sp, color = cs.onErrorContainer) }
        Box(Modifier.weight(1f)) {
            if (list.isEmpty() && ChatState.loading.value) SkeletonCards(5)
            else if (list.isEmpty()) EmptyState("还没有消息", Icons.Outlined.Forum)
            else {
                val rev = list.asReversed()
                LazyColumn(state = state, modifier = Modifier.fillMaxSize().testTag("chatList"), reverseLayout = true, contentPadding = PaddingValues(vertical = 8.dp)) {
                    safeItems(rev, "m:", key = { it.id }, contentType = { "msg" }) { m ->
                        // 分隔线和消息放在同一个 Column 里：倒序布局下一项里的多个子项会倒着排，分隔线会跑到消息下面
                        Column(Modifier.fillMaxWidth()) {
                            if (m.id == ChatState.unreadFrom.value) ChatUnreadDivider()
                            ChatBubble(m, mine = m.uid == user.id, highlight = flash == m.id, onQuoteClick = { qid ->
                                val idx = rev.indexOfFirst { it.id == qid }
                                if (idx < 0) say("原消息不在已加载的记录里，往上翻能找到更早的")
                                else scope.launch { pin = null; follow = false; state.animateScrollToItem(idx); flash = qid; kotlinx.coroutines.delay(1600); if (flash == qid) flash = null }
                            })
                        }
                    }
                    item(key = "__top", contentType = "top") {
                        Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                            when {
                                ChatState.loadingOlder.value -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                !ChatState.hasBefore.value -> Text("没有更早的消息了", fontSize = 12.sp, color = cs.outline)
                                else -> Text("上滑加载更早的消息", fontSize = 12.sp, color = cs.outline)
                            }
                        }
                    }
                }
                if (!atBottom) {
                    // 往上翻时来了新消息：右下角显示「N 条新消息」，点一下回到底部
                    val label = if (unseen > 0) "$unseen 条新消息" else "回到最新"
                    Surface(onClick = { pin = null; follow = true; unseen = 0; scope.launch { state.scrollToItem(0) } },
                        modifier = Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 10.dp), shape = RoundedCornerShape(18.dp),
                        color = if (unseen > 0) cs.primary else cs.surfaceVariant, shadowElevation = 3.dp) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(18.dp), tint = if (unseen > 0) cs.onPrimary else cs.onSurfaceVariant)
                            Spacer(Modifier.width(4.dp))
                            Text(label, fontSize = 13.sp, color = if (unseen > 0) cs.onPrimary else cs.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        ChatInput()
    }
}

private suspend fun snapshotFlowWait(cond: () -> Boolean) {
    snapshotFlow { cond() }.first { it }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatBubble(m: ChatMessage, mine: Boolean, highlight: Boolean = false, onQuoteClick: (String) -> Unit = {}) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    val say = toast()
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().background(if (highlight) cs.primary.copy(alpha = .12f) else androidx.compose.ui.graphics.Color.Transparent)
        .padding(horizontal = 10.dp, vertical = 5.dp), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        if (!mine) { Avatar(m.avatar, m.username, 36) { Nav.push(Screen.User(m.uid, m.username)) }; Spacer(Modifier.width(8.dp)) }
        Column(Modifier.widthIn(max = 290.dp), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!mine) Text(m.username, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = if (m.vip) Color(0xFFE0A100) else cs.onSurfaceVariant)
                if (m.vip && !mine) Text(" VIP", fontSize = 10.sp, color = Color(0xFFE0A100), fontWeight = FontWeight.Bold)
                Text("  " + chatTime(m.ts), fontSize = 11.sp, color = cs.outline)
            }
            Spacer(Modifier.height(3.dp))
            val bg = if (mine) cs.primary else cs.surface
            val fg = if (mine) cs.onPrimary else cs.onSurface
            val bubbleShape = RoundedCornerShape(topStart = if (mine) 14.dp else 4.dp, topEnd = if (mine) 4.dp else 14.dp, bottomStart = 14.dp, bottomEnd = 14.dp)
            Box {
            Surface(shape = bubbleShape, color = bg, tonalElevation = 0.dp, shadowElevation = 0.5.dp,
                modifier = Modifier.clip(bubbleShape).combinedClickable(onClick = {}, onLongClick = { menu = true }, onLongClickLabel = "引用、复制或提醒")) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    m.quote?.let { q ->
                        Text("${q.username}：${q.snippet}", Modifier.clip(RoundedCornerShape(6.dp)).background(fg.copy(alpha = .1f))
                            .clickable(enabled = q.id.isNotEmpty()) { onQuoteClick(q.id) }.padding(6.dp),
                            fontSize = 12.sp, color = fg.copy(alpha = .8f), maxLines = 3, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(4.dp))
                    }
                    if (m.text.isNotBlank()) ChatText(m.text, fg)
                    m.image?.let { img ->
                        val ratio = if ((img.width ?: 0) > 0 && (img.height ?: 0) > 0) (img.width!!.toFloat() / img.height!!).coerceIn(0.4f, 2.5f) else 1.3f
                        AsyncImage(img.url, "图片", Modifier.padding(top = if (m.text.isBlank()) 0.dp else 6.dp).width(200.dp).aspectRatio(ratio).clip(RoundedCornerShape(8.dp))
                            .clickable { Nav.push(Screen.Image(img.url)) }, contentScale = ContentScale.Crop)
                    }
                    m.stock?.let { s -> ChatStockCard(s, fg) }
                    // 2.1.19：文字里认出来的股票（最多 3 只，和网站发来的卡片重复的不再画），照网站的样式显示行情
                    if (m.text.isNotBlank()) {
                        val codes = remember(m.text) {
                            val urls = urlRe.findAll(m.text).map { it.range }.toList()
                            com.gushiin.app.data.StockLinks.find(m.text, urls).map { it.code }.distinct().filter { it != m.stock?.code }.take(3)
                        }
                        if (codes.isNotEmpty()) {
                            var quotes by remember(m.id) { mutableStateOf(codes.mapNotNull { c -> com.gushiin.app.data.StockQuotes.cached(c)?.let { c to it } }.toMap()) }
                            LaunchedEffect(codes) { quotes = com.gushiin.app.data.StockQuotes.get(codes) }
                            codes.forEach { c -> quotes[c]?.let { ChatStockCard(it, fg) } }
                        }
                    }
                }
            }
            DropdownMenu(menu, { menu = false }) {
                if (Chat.quotable(m)) DropdownMenuItem(text = { Text("引用") }, leadingIcon = { Icon(Icons.Default.FormatQuote, null) },
                    onClick = { menu = false; ChatDraft.quote(m) })
                val copyText = Chat.copyText(m)
                if (copyText.isNotEmpty()) DropdownMenuItem(text = { Text("复制") }, leadingIcon = { Icon(Icons.Default.ContentCopy, null) },
                    onClick = { menu = false; clip.setText(AnnotatedString(copyText)); say("已复制") })
                if (!mine && m.uid > 0) DropdownMenuItem(text = { Text("@他") }, leadingIcon = { Icon(Icons.Default.AlternateEmail, null) },
                    onClick = { menu = false; ChatDraft.mention(m.uid, m.username)?.let(say) })
            }
            }
        }
    }
}

/** 行情卡片，照网站 appendStock：「名称 · 代码」「价格 元  涨跌 (涨跌幅%)」「行情时间 …」，点一下打开个股页，长按复制代码或名称 */
@Composable
fun ChatStockCard(s: ChatStock, fg: androidx.compose.ui.graphics.Color) {
    val signed = { v: Double? -> if (v == null) "--" else (if (v > 0) "+" else "") + String.format(java.util.Locale.US, "%.2f", v) }
    val priceText = (s.price.toDoubleOrNull()?.let { String.format(java.util.Locale.US, "%.2f", it) } ?: s.price.ifBlank { "--" }) + " 元  " +
        signed(s.change) + " (" + signed(s.percent) + "%)"
    Column(Modifier.padding(top = 6.dp).widthIn(min = 180.dp).clip(RoundedCornerShape(8.dp)).background(fg.copy(alpha = .08f))
        .copyMenu(onClick = { Nav.push(Screen.Stock(s.code, s.name)) }) { stockCopyItems(s.code, s.name) }
        .semantics { this.contentDescription = "查看 ${s.name} 行情" }
        .padding(horizontal = 10.dp, vertical = 8.dp)) {
        Text("${s.name} · ${s.code}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = fg)
        Text(priceText, fontSize = 13.sp, color = pctColor(s.percent ?: s.change, fg))
        if (s.quoteTime.isNotBlank()) Text("行情时间 ${s.quoteTime}", fontSize = 11.sp, color = fg.copy(alpha = .6f))
    }
}

private val urlRe = Regex("https?://[^\\s<>\"（）]+")

/** 聊天文字：链接可点，表情就是 Unicode 字符直接显示 */
@Composable
private fun ChatText(text: String, color: androidx.compose.ui.graphics.Color) {
    val ctx = LocalContext.current
    val linkColor = if (color == MaterialTheme.colorScheme.onPrimary) color else MaterialTheme.colorScheme.primary
    // 2.1.19：网址照旧做成链接；网址以外认出来的股票代码、名称也做成链接，点了打开个股页
    val urls = remember(text) { urlRe.findAll(text).toList() }
    val stocks = remember(text) { com.gushiin.app.data.StockLinks.find(text, urls.map { it.range }) }
    val a = androidx.compose.ui.text.buildAnnotatedString {
        var i = 0
        val linkStyle = androidx.compose.ui.text.SpanStyle(color = linkColor, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline)
        for (m in urls) {
            appendStocks(text.substring(i, m.range.first), stocks.filter { it.start >= i && it.end <= m.range.first }.map { it.copy(start = it.start - i, end = it.end - i) }, linkStyle)
            pushStringAnnotation("URL", m.value)
            pushStyle(linkStyle)
            append(m.value); pop(); pop()
            i = m.range.last + 1
        }
        appendStocks(text.substring(i), stocks.filter { it.start >= i }.map { it.copy(start = it.start - i, end = it.end - i) }, linkStyle)
    }
    LinkText(a, style = MaterialTheme.typography.bodyMedium.copy(color = color, fontSize = 15.sp, lineHeight = 21.sp)) { Nav.open(ctx, it) }
}

private val Color = androidx.compose.ui.graphics.Color.Companion
private fun Color(v: Long) = androidx.compose.ui.graphics.Color(v)

private val quickEmoji = listOf("😀", "😂", "🤣", "😊", "😍", "🤔", "😅", "😭", "😡", "👍", "👎", "🙏", "💪", "🎉", "🔥", "💰", "📈", "📉", "🚀", "🐂", "🐻", "🤯", "😴", "👀")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChatInput() {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val say = toast()
    var tfv by ChatDraft.text
    val quote = ChatDraft.quote.value
    val focus = remember { FocusRequester() }
    val kb = LocalSoftwareKeyboardController.current
    LaunchedEffect(ChatDraft.focusTick.intValue) { if (ChatDraft.focusTick.intValue > 0) { runCatching { focus.requestFocus() }; kb?.show() } }
    var sending by remember { mutableStateOf(false) }
    var emoji by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Uri?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u -> if (u != null) pending = u }
    val ep = ChatState.ep.value
    // 2.1.20 输入代码出股票：照网页 suggestStock，整个输入框像代码/拼音/名称时去搜，候选列在输入框上方
    var stockLoading by remember { mutableStateOf(false) }
    var hits by remember { mutableStateOf<List<com.gushiin.app.data.ChatStockHit>>(emptyList()) }
    var hitsFor by remember { mutableStateOf("") }
    var dismissedFor by remember { mutableStateOf("") }
    val stockQuery = Chat.inlineStockQuery(tfv.text)
    LaunchedEffect(stockQuery, ep) {
        val e = ep
        if (stockQuery == null || e?.stocks == null) { hits = emptyList(); hitsFor = ""; return@LaunchedEffect }
        kotlinx.coroutines.delay(220)
        val r = runCatching { Chat.searchStocks(e, stockQuery) }
        if (r.isFailure) Diag.log("聊天室搜股票失败：${r.exceptionOrNull()?.message}")
        hits = r.getOrDefault(emptyList()).take(8); hitsFor = stockQuery
    }
    fun pickStock(code: String) {
        val e = ep ?: return
        if (stockLoading) return
        val original = tfv.text.trim(); val query = hitsFor
        stockLoading = true; hits = emptyList()
        AppScope.scope.launch {
            attempt { Chat.quoteStock(e, code) }.onSuccess { p ->
                ChatDraft.stock.value = p
                // 网页：输入框里只有这次搜的词时，选中后把它清掉，换成行情卡片
                if (query.isNotEmpty() && tfv.text.trim() == original && original == query) tfv = TextFieldValue("")
                runCatching { focus.requestFocus() }
            }.onFailure { say(it.userMessage()) }
            stockLoading = false
        }
    }
    fun setText(t: String) { tfv = TextFieldValue(t, TextRange(t.length)) }
    fun send() {
        val e = ep ?: return
        val t = tfv.text.trim(); val img = pending
        val picked = ChatDraft.stock.value
        if (t.isEmpty() && img == null && picked == null) return
        if (stockLoading) return
        val q = quote
        val mentionIds = ChatDraft.liveMentions(t)
        sending = true
        AppScope.scope.launch {
            attempt {
                val imageId = img?.let { u ->
                    val f = withContext(Dispatchers.IO) { Uploads.chatImage(ctx, u) }
                    Chat.uploadImage(e, f.bytes, f.name, f.mime, ctx)
                }
                Chat.send(e, t, imageId, ctx, quote = q, mentions = mentionIds, stockToken = picked?.token ?: "")
            }.onSuccess { m ->
                // 只清掉发出去的这段；发送途中又打的字留着。引用和@ 跟网站一样发完就清
                if (tfv.text.trim() == t) setText("")
                pending = null; emoji = false
                if (ChatDraft.quote.value === q) ChatDraft.quote.value = null
                ChatDraft.mentions.clear()
                if (ChatDraft.stock.value === picked) ChatDraft.stock.value = null
                if (m != null) ChatState.apply(listOf(m))
                ChatState.sentTick.intValue++
            }.onFailure {
                // 失败时输入框里的文字、待发图片、引用都不动
                say(if (it is ChatSend.SendError) it.userMessage() else "发送失败：${it.userMessage()}")
            }
            sending = false
        }
    }
    Surface(color = cs.surface, shadowElevation = 4.dp) {
        // 外层页面已经把底部导航栏和系统导航条的高度算进去并标记为已用（Home 里 consumeWindowInsets），
        // 这里再 navigationBarsPadding() 就是 0；键盘的高度由 ChatTab 外层 imePadding() 只补"超出底栏"的那部分
        Column(Modifier.navigationBarsPadding()) {
            quote?.let { q ->
                Row(Modifier.fillMaxWidth().padding(start = 12.dp, top = 6.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(3.dp).height(32.dp).clip(RoundedCornerShape(2.dp)).background(cs.primary))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text("引用 ${q.username}", fontSize = 12.sp, color = cs.primary, fontWeight = FontWeight.Medium)
                        Text(Chat.quoteSnippet(q), fontSize = 12.sp, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { ChatDraft.quote.value = null; runCatching { focus.requestFocus() } }) { Icon(Icons.Default.Close, "取消引用") }
                }
            }
            val showHits = stockQuery != null && hitsFor == stockQuery && hits.isNotEmpty() && dismissedFor != stockQuery && !stockLoading
            if (showHits) {
                Column(Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("股票", fontSize = 12.sp, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f).padding(start = 4.dp))
                        Text("关闭", fontSize = 12.sp, color = cs.primary, modifier = Modifier.clickable { dismissedFor = stockQuery ?: "" }.padding(6.dp))
                    }
                    hits.forEach { h ->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { pickStock(h.code) }
                            .semantics { contentDescription = "插入行情 ${h.name} ${h.code}" }.padding(horizontal = 8.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(h.name, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = cs.onSurface)
                            Text("  ${h.code}", fontSize = 13.sp, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f))
                            Text("插入行情", fontSize = 12.sp, color = cs.primary)
                        }
                    }
                }
            }
            if (stockLoading) Text("行情查询中…", fontSize = 12.sp, color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 14.dp, top = 6.dp))
            ChatDraft.stock.value?.let { p ->
                Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { ChatStockCard(p.stock, cs.onSurface) }
                    TextButton(onClick = { pickStock(p.stock.code) }, enabled = !stockLoading) { Text("刷新") }
                    IconButton(onClick = { if (!stockLoading) ChatDraft.stock.value = null }) { Icon(Icons.Default.Close, "移除行情卡片") }
                }
            }
            pending?.let { u ->
                Row(Modifier.padding(start = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    AsyncImage(u, null, Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
                    Text("  将随消息发送", fontSize = 12.sp, color = cs.onSurfaceVariant)
                    IconButton(onClick = { pending = null }) { Icon(Icons.Default.Close, "取消图片") }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { emoji = !emoji }) { Icon(Icons.Default.EmojiEmotions, "表情", tint = if (emoji) cs.primary else cs.onSurfaceVariant) }
                IconButton(onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, enabled = ep != null) {
                    Icon(Icons.Outlined.Image, "发图片", tint = cs.onSurfaceVariant)
                }
                OutlinedTextField(tfv, { tfv = it }, Modifier.weight(1f).heightIn(min = 44.dp, max = 140.dp).focusRequester(focus),
                    placeholder = { Text(if (quote != null) "回复 ${quote.username}…" else "说点什么…") },
                    shape = RoundedCornerShape(22.dp), maxLines = 5, textStyle = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.width(4.dp))
                FilledIconButton(onClick = { send() }, enabled = ep != null && !sending && !stockLoading && (tfv.text.isNotBlank() || pending != null || ChatDraft.stock.value != null)) {
                    if (sending) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(Icons.AutoMirrored.Filled.Send, "发送")
                }
            }
            if (emoji) FlowRow(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)) {
                quickEmoji.forEach { e -> Text(e, Modifier.clickable { val v = tfv; val st = v.selection.min; val en = v.selection.max
                    val t = v.text.substring(0, st) + e + v.text.substring(en); tfv = TextFieldValue(t, TextRange(st + e.length)) }.padding(8.dp), fontSize = 24.sp) }
            }
        }
    }
}


/** 第一条未读前的分界「以下为新消息」 */
@Composable
private fun ChatUnreadDivider() {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        HorizontalDivider(Modifier.weight(1f), color = cs.primary.copy(alpha = .5f))
        Text("以下为新消息", Modifier.padding(horizontal = 8.dp), fontSize = 12.sp, color = cs.primary)
        HorizontalDivider(Modifier.weight(1f), color = cs.primary.copy(alpha = .5f))
    }
}
