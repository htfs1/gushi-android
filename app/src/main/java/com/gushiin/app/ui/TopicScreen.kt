package com.gushiin.app.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import com.gushiin.app.data.TopicJump
import com.gushiin.app.data.TopicMove
import com.gushiin.app.data.TopicMoveOption
import com.gushiin.app.data.TopicMoveFilter
import com.gushiin.app.data.ChatSend
import com.gushiin.app.data.ReplySend
import com.gushiin.app.data.EditorTools
import com.gushiin.app.data.ReplyTarget
import com.gushiin.app.data.Parser
import com.gushiin.app.data.TopicMerge
import com.gushiin.app.data.HidePay
import com.gushiin.app.data.LikePoints
import com.gushiin.app.data.PointsDownload
import com.gushiin.app.data.LikeTip
import com.gushiin.app.data.LikeInfo
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import com.gushiin.app.data.RedPacket
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.graphics.Color
import com.gushiin.app.data.Block
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gushiin.app.data.Api
import com.gushiin.app.data.Post
import com.gushiin.app.data.TopicPage
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TopicScreen(s: Screen.Topic) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val say = toast()
    // 2.2.5：点链接打开别的页面再返回时，帖子页按被盖住时记下的样子原样放回，不重新加载
    val navDepth = LocalNavDepth.current
    val keep = remember(s.id) { TopicKeep.store.take(navDepth, s, Session.user.value?.id, System.currentTimeMillis())?.takeIf { it.topicId == s.id } }
    var first by remember(s.id) { mutableStateOf<TopicPage?>(keep?.first) }
    val posts = remember(s.id) { mutableStateListOf<Post>().apply { keep?.let { addAll(it.posts) } } }
    var page by remember(s.id) { mutableIntStateOf(keep?.page ?: 0) }
    var hasNext by remember(s.id) { mutableStateOf(keep?.hasNext ?: false) }
    var loading by remember(s.id) { mutableStateOf(false) }
    var error by remember(s.id) { mutableStateOf<String?>(null) }
    // 2.2.3 回复工具栏：回复框用 TextFieldValue，工具栏按光标 / 选中的位置插入（输入法正在拼写的那段也保留）
    var replyTfv by remember(s.id) { mutableStateOf(keep?.reply ?: androidx.compose.ui.text.input.TextFieldValue("")) }
    var replyPreview by remember(s.id) { mutableStateOf(keep?.replyPreview ?: false) }
    var replyFull by remember(s.id) { mutableStateOf(keep?.replyFull ?: false) }
    var replyTarget by remember(s.id) { mutableStateOf<ReplyTarget?>(keep?.replyTarget) }
    val replyFocus = remember { FocusRequester() }
    val kb = LocalSoftwareKeyboardController.current
    val clip = LocalClipboardManager.current
    var focusTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(focusTick) { if (focusTick > 0) { kotlinx.coroutines.delay(60); runCatching { replyFocus.requestFocus() }; kb?.show() } }
    fun targetOf(p: Post): ReplyTarget? {
        val name = p.replyUser ?: p.author.takeIf { it.isNotBlank() } ?: return null
        return ReplyTarget(name, if (p.replyUser != null) p.replyFloor else p.floor, p.domId)
    }
    fun startReply(p: Post) { replyTarget = targetOf(p); focusTick++ }
    fun startQuote(p: Post) {
        val q = ReplySend.quoteBlock(Parser.plainText(p.blocks))
        val cur = replyTfv.text
        if (q.isNotEmpty() && !cur.contains(q)) { val nt = q + (if (cur.isBlank()) "" else cur.trimStart()); replyTfv = androidx.compose.ui.text.input.TextFieldValue(nt, androidx.compose.ui.text.TextRange(nt.length)) }
        replyPreview = false
        replyTarget = targetOf(p); focusTick++
    }
    var sending by remember { mutableStateOf(false) }
    val likeBusy = remember { mutableStateMapOf<String, Boolean>() }
    val likeOverride = remember(s.id) { mutableStateMapOf<String, Pair<Boolean, Int?>>().apply { keep?.let { putAll(it.likeOverride) } } }
    var unreadFrom by remember(s.id) { mutableStateOf<String?>(keep?.unreadFrom) }
    var unreadLabel by remember(s.id) { mutableStateOf<String?>(keep?.unreadLabel) }
    val listState = rememberLazyListState(keep?.index ?: 0, keep?.offset ?: 0)
    val pull = rememberPullToRefreshState()
    // 2.1.19：支付积分查看隐藏内容。payAsk：等用户在确认框里点「支付」的那一块；paying：正在提交的那一块
    var payAsk by remember(s.id) { mutableStateOf<Pair<Post, Block.Hide>?>(null) }
    var paying by remember(s.id) { mutableStateOf<Block.Hide?>(null) }
    // 2.1.20 红包：要拆的、正在拆的、拆完的结果、领取明细、本地更新过的卡片
    var packetAsk by remember(s.id) { mutableStateOf<Block.RedPacket?>(null) }
    var packetPass by remember(s.id) { mutableStateOf("") }
    var packetPassMsg by remember(s.id) { mutableStateOf<String?>(null) }
    var packetBusy by remember(s.id) { mutableStateOf(false) }
    var packetGot by remember(s.id) { mutableStateOf<Pair<Block.RedPacket, RedPacket.ClaimResult.Got>?>(null) }
    var packetErr by remember(s.id) { mutableStateOf<String?>(null) }
    var packetClaims by remember(s.id) { mutableStateOf<Pair<Block.RedPacket, RedPacket.Claims?>?>(null) }
    val packetOverride = remember(s.id) { androidx.compose.runtime.mutableStateMapOf<String, Block.RedPacket>().apply { keep?.let { putAll(it.packetOverride) } } }
    var payError by remember(s.id) { mutableStateOf<String?>(null) }
    // 2.2.1：点赞打赏 / 点赞投币框（照网页 like-coin 弹框）；coinedNow：这次打赏 / 投币过的楼层，点赞不能再取消
    var likeDialog by remember(s.id) { mutableStateOf<Post?>(null) }
    val coinedNow = remember(s.id) { mutableStateMapOf<String, Boolean>().apply { keep?.let { putAll(it.coinedNow) } } }
    // 点赞积分（topic/2232）：本页已经打赏掉的积分（网页给的余额是打开页面时的），网站积分规则里被点赞加多少
    var likeSpent by remember(s.id) { mutableStateOf(keep?.likeSpent ?: 0) }
    var likeRules by remember { mutableStateOf(LikePoints.rules) }
    // 积分下载（topic/2232）：等用户确认的那一项、正在提交的那一项
    var dlAsk by remember(s.id) { mutableStateOf<PointsDownload.Unlock?>(null) }
    var dlBusy by remember(s.id) { mutableStateOf<PointsDownload.Unlock?>(null) }
    val user = Session.user.value

    suspend fun load(p: Int) {
        if (loading) return
        loading = true; error = null
        try {
            val t = Api.topic(s.id, p)
            if (p == 1) { first = t; posts.clear(); likeOverride.clear(); unreadFrom = t.unreadFrom; unreadLabel = t.unreadLabel }
            else {
                first = first?.copy(replyForm = t.replyForm ?: first?.replyForm, lastPage = t.lastPage)
                if (unreadFrom == null && t.unreadFrom != null) { unreadFrom = t.unreadFrom; unreadLabel = t.unreadLabel }
            }
            TopicMerge.apply(posts, TopicMerge.newPosts(posts, t.posts))
            page = t.page.coerceAtLeast(p); hasNext = t.hasNext && t.posts.isNotEmpty()
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { error = e.message ?: "网络错误" } finally { loading = false }
    }
    // 2.1.22：重新取第一页，更新红包卡片（领取状态、已领几份）和已加载楼层（「领到 N 积分」标签、编辑入口）
    suspend fun refreshPackets(): Map<String, Block.RedPacket> {
        val t = Api.topic(s.id, 1)
        val got = RedPacket.packetsIn(t.posts)
        packetOverride.putAll(got)
        for (np in t.posts) { val i = posts.indexOfFirst { it.domId == np.domId }; if (i >= 0 && posts[i] != np) posts[i] = np }
        return got
    }
    // 2.1.19：回帖发出去以后要在界面里做的事（插入楼层、滚到新楼层）
    var sentReply by remember(s.id) { mutableStateOf<SentReply?>(null) }
    LaunchedEffect(sentReply) {
        val sr = sentReply ?: return@LaunchedEffect
        val r = sr.r; val target = sr.target
        try {
            val local = if (r.redirect == null) r.html?.let { Parser.replyPost(it) } else null
            val at = if (local != null) ReplySend.insertIndex(posts, target, hasNext) else -1
            val idx = if (local != null && at >= 0) {
                val shown = ReplySend.asChildOf(local, posts.firstOrNull { it.domId == target?.domId }, target)
                if (posts.none { it.domId == shown.domId }) posts.add(at, shown)
                posts.indexOfFirst { it.domId == shown.domId }
            } else {
                // 没拿到新楼层的 HTML，或者对应楼层不在已加载的页里：从头加载到最后一页再找
                load(1)
                var guard = 0
                while (hasNext && guard++ < 50) { val before = page; load(page + 1); if (page == before) break }
                r.postId?.let { id -> posts.indexOfFirst { it.domId == id } } ?: posts.lastIndex
            }
            if (idx >= 0) listState.animateScrollToItem(idx + (if (first != null) 1 else 0))
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            // 回帖已经发出去了，这里只是刷新失败：不说「回复失败」
            com.gushiin.app.data.Diag.log("回帖成功后刷新楼层出错：${e.javaClass.simpleName}: ${e.message}")
            say("回复已发出，下拉刷新可以看到")
        } finally { if (sentReply === sr) sentReply = null }
        // 2.1.22：回帖领红包的帖子，回帖发出后网站自动到账：刷新卡片，显示已领取和领到多少
        if (posts.any { p -> RedPacket.packetsIn(listOf(p)).isNotEmpty() } || packetOverride.isNotEmpty())
            runCatching { refreshPackets() }.onFailure { com.gushiin.app.data.Diag.log("回帖后刷新红包出错：${it.message}") }
    }
    // 2.1.19：跳到某一楼并短暂高亮
    var flashId by remember(s.id) { mutableStateOf<String?>(null) }
    suspend fun flash(id: String) { flashId = id; kotlinx.coroutines.delay(1600); if (flashId == id) flashId = null }
    /** 找到 domId 那一楼（没加载就一页页往后加载，最多到 page 或 50 页），滚过去并高亮；找不到返回 false */
    suspend fun jumpTo(domId: String, pageHint: Int?): Boolean {
        var i = posts.indexOfFirst { it.domId == domId }
        var guard = 0
        while (i < 0 && hasNext && guard++ < maxOf(50, pageHint ?: 0)) {
            val before = page
            load(page + 1)
            if (page == before) break
            i = posts.indexOfFirst { it.domId == domId }
        }
        if (i < 0) return false
        listState.scrollToItem(i + (if (first != null) 1 else 0))
        scope.launch { flash(domId) }
        return true
    }
    // 进帖子时跳到哪里：链接带了楼层就到那一楼（网页 ?floor= 的做法），否则到网站标出的「以下为新回复」
    var jumped by remember(s.id) { mutableStateOf(keep?.jumped ?: false) }
    // 离开帖子时记下读到哪一楼（网页 pagehide 时存 scroll_restore）
    DisposableEffect(s.id) {
        onDispose {
            if (!jumped || posts.isEmpty()) return@onDispose
            val off = if (first != null) 1 else 0
            val info = listState.layoutInfo
            val atEnd = !hasNext && (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 2
            val sv = TopicJump.toSave(listState.firstVisibleItemIndex - off, atEnd, posts, System.currentTimeMillis())
            val sp = ctx.getSharedPreferences("read_pos", 0).edit()
            if (sv == null) sp.remove("t${s.id}") else sp.putString("t${s.id}", TopicJump.encode(sv))
            sp.apply()
        }
    }
    // 2.2.5：被盖住（还在栈里原位，上面多了页面）时记下当前的样子；被返回掉就不记，并清掉旧的
    DisposableEffect(s.id, navDepth) {
        onDispose {
            if (posts.isNotEmpty() && KeepStore.covered(Nav.stack, navDepth, s))
                TopicKeep.store.put(navDepth, s, TopicSnap(s.id, first, posts.toList(), page, hasNext, unreadFrom, unreadLabel, jumped,
                    listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset, likeOverride.toMap(), packetOverride.toMap(),
                    coinedNow.toMap(), likeSpent, replyTfv, replyTarget, replyPreview, replyFull), Session.user.value?.id, System.currentTimeMillis())
            else TopicKeep.store.prune(Nav.stack)
        }
    }
    LaunchedEffect(s.id) {
        if (page == 0) load(1)
        if (!jumped && posts.isNotEmpty()) {
            jumped = true
            // 2.1.19：通知、楼层链接带了 #post-xxx：翻到那一楼所在的页，滚过去并高亮
            if (s.postId != null && jumpTo(s.postId, s.page)) return@LaunchedEffect
            val saved = TopicJump.decode(ctx.getSharedPreferences("read_pos", 0).getString("t${s.id}", null), System.currentTimeMillis())
            val i = TopicJump.targetIndex(posts, s.floor, unreadFrom, saved)
            if (i > 0) listState.scrollToItem(i + (if (first != null) 1 else 0))
            if (s.floor != null && i >= 0) flash(posts[i].domId)
        }
    }
    // 2.1.19：帖子里站内的 #post-xxx 链接：原地跳
    val jumpReq by Nav.topicJump
    LaunchedEffect(jumpReq) {
        val r = jumpReq ?: return@LaunchedEffect
        if (r.topicId != s.id) return@LaunchedEffect
        Nav.topicJump.value = null
        val ok = when {
            r.postId != null -> jumpTo(r.postId, r.page)
            r.floor != null -> posts.indexOfFirst { it.floor == r.floor }.takeIf { it >= 0 }?.let { listState.animateScrollToItem(it + (if (first != null) 1 else 0)); flash(posts[it].domId); true } ?: false
            else -> true
        }
        if (!ok) say("没找到这一楼，可能已被删除")
    }
    if (pull.isRefreshing) LaunchedEffect(true) { try { load(1) } finally { pull.endRefresh() } }
    val nearEnd by remember { derivedStateOf { val l = listState.layoutInfo; (l.visibleItemsInfo.lastOrNull()?.index ?: 0) >= l.totalItemsCount - 3 } }
    LaunchedEffect(nearEnd, page) { if (nearEnd && hasNext && page > 0) load(page + 1) }

    val t = first
    SubScaffold(
        title = t?.title ?: s.title ?: "帖子",
        actions = {
            IconButton(onClick = {
                val i = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(android.content.Intent.EXTRA_TEXT, "${t?.title ?: ""} ${Api.BASE}/topic/${s.id}")
                runCatching { ctx.startActivity(android.content.Intent.createChooser(i, "分享")) }
            }) { Icon(Icons.Default.Share, "分享") }
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp, color = MaterialTheme.colorScheme.surface) {
                // 键盘高度本身已经包含系统导航条，两个取较大的（union），不能 navigationBarsPadding().imePadding() 叠加，
                // 否则键盘弹出时回复框和键盘之间会空出一条导航条的高度
                Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))) {
                replyTarget?.let { rt ->
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Filled.Reply, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(6.dp))
                        Text(rt.label, Modifier.weight(1f).clickable(enabled = rt.domId.isNotEmpty()) {
                            val i = posts.indexOfFirst { it.domId == rt.domId }
                            if (i >= 0) scope.launch { listState.animateScrollToItem(i + (if (first != null) 1 else 0)) }
                        }, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        IconButton(onClick = { replyTarget = null }, Modifier.size(36.dp)) { Icon(Icons.Default.Close, "取消回复这一楼", Modifier.size(18.dp)) }
                    }
                }
                val canWrite = user != null && !(t != null && t.replyForm == null && page > 0)
                val up = rememberUploader(t?.replyForm, onInsert = { md -> replyTfv = replyTfv.insertBlockMd(md) }, onError = { say(it) })
                if (canWrite) {
                    // 回复工具栏：按钮和顺序照网站回复框（EditorTools.REPLY），36dp 一排、可横向滑动，放在输入框上方，不占输入区
                    Box(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                        MarkdownToolbar(replyTfv, { replyTfv = it }, up, full = true, stocks = true, compact = true,
                            preview = replyPreview, onPreview = { replyPreview = !replyPreview },
                            fullscreen = replyFull, onFullscreen = { replyFull = !replyFull })
                    }
                    UploadedLinks(up)
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = if (replyFull) Alignment.Bottom else Alignment.CenterVertically) {
                    if (user == null) {
                        TextButton(onClick = { Nav.push(Screen.Login) }, Modifier.fillMaxWidth()) { Text("登录后参与回复") }
                    } else if (t != null && t.replyForm == null && page > 0) {
                        Text("这个帖子现在不能回复", Modifier.fillMaxWidth().padding(12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
                    } else {
                        val fullDp = EditorTools.fullscreenHeightDp(androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp)
                        val boxMod = Modifier.weight(1f).let { if (replyFull) it.height(fullDp.dp) else it.heightIn(max = 160.dp) }
                        if (replyPreview) {
                            Surface(boxMod.heightIn(min = 48.dp), shape = RoundedCornerShape(20.dp), border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
                                Box(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 10.dp)) {
                                    if (replyTfv.text.isBlank()) Text("还没有内容可以预览", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    else MarkdownPreview(replyTfv.text, t?.replyForm, Modifier.fillMaxWidth())
                                }
                            }
                        } else OutlinedTextField(replyTfv, { replyTfv = it }, boxMod.focusRequester(replyFocus),
                            placeholder = { Text(up.busy.value ?: replyTarget?.let { "回复 ${it.username}…" } ?: "写下你的回复…", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            shape = RoundedCornerShape(20.dp), textStyle = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.width(6.dp))
                        FilledIconButton(enabled = replyTfv.text.isNotBlank() && !sending && t != null, onClick = {
                            val tp = t ?: return@FilledIconButton
                            val typed = replyTfv.text.trim(); val target = replyTarget
                            ReplySend.validate(ReplySend.body(typed, target), tp.replyForm)?.let { say(it); return@FilledIconButton }
                            sending = true
                            AppScope.scope.launch {
                                // 2.1.19：只有发送本身出错（网站拒绝、网络）才算「回复失败」；发出去以后的事出错不再算
                                val r = try { ReplySend.send(tp, typed, target, ctx, me = user?.name) }
                                catch (e: kotlinx.coroutines.CancellationException) { sending = false; throw e }
                                catch (e: Exception) {
                                    sending = false
                                    say(if (e is ChatSend.SendError) e.userMessage() else "回复失败：${e.userMessage()}")
                                    return@launch
                                }
                                try {
                                    // 只清掉发出去的这段
                                    if (replyTfv.text.trim() == typed) { replyTfv = androidx.compose.ui.text.input.TextFieldValue(""); replyPreview = false; replyFull = false }
                                    if (replyTarget == target) replyTarget = null
                                    kb?.hide()
                                    say(r.tip ?: "回复成功")
                                    // 插入新楼层、刷新、滚动交给界面的协程（滚动动画需要帧时钟，AppScope 里没有，
                                    // 以前在这里 animateScrollToItem 会抛 MonotonicFrameClock 异常，被当成「回复失败」）
                                    sentReply = SentReply(r, target)
                                } catch (e: Exception) {
                                    com.gushiin.app.data.Diag.log("回帖已发出，之后更新界面出错：${e.javaClass.simpleName}: ${e.message}")
                                } finally { sending = false }
                            }
                        }) { if (sending) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(Icons.Default.Send, "发送") }
                    }
                }
                }
            }
        },
    ) { pad ->
        val onHidePay: (Block.Hide) -> Unit = { h ->
            val owner = posts.firstOrNull { p -> HidePay.hides(p.blocks).any { it === h } }
            when {
                owner == null -> say("找不到这块隐藏内容，下拉刷新后再试")
                user == null -> Nav.push(Screen.Login)
                paying != null -> say("正在支付，请稍候")
                else -> payAsk = owner to h
            }
        }
        likeDialog?.let { p ->
            val li = p.like
            if (li == null) likeDialog = null else {
                val ov = likeOverride[p.domId]
                val wasLiked = ov?.first ?: li.liked
                val doLike: (Int) -> Unit = { pts ->
                    likeDialog = null
                    likeBusy[p.domId] = true
                    scope.launch {
                        try {
                            val before = LikePoints.balance(li, likeSpent)
                            val r = Api.like(li, s.id, pts)
                            val res = LikePoints.parse(r.json, r.ok)
                            if (r.ok && res?.ok != false) {
                                val c = ov?.second ?: li.count
                                val nowLiked = res?.liked ?: !wasLiked
                                likeOverride[p.domId] = nowLiked to (res?.count ?: c?.let { if (wasLiked) it - 1 else it + 1 })
                                if (pts > 0 || res?.coined == true) coinedNow[p.domId] = true
                                if (pts > 0 && !wasLiked) likeSpent += pts
                                say(LikePoints.after(res, pts, wasLiked, before))
                                // 网页：有「点赞后可见」内容时，给主楼点赞成功后重新加载
                                if (li.isTopic && li.gate && nowLiked) load(1)
                            } else say(res?.message ?: r.message ?: "操作失败")
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { say(e.message ?: "操作失败") } finally { likeBusy[p.domId] = false }
                    }
                }
                if (wasLiked) AlertDialog(
                    onDismissRequest = { likeDialog = null },
                    title = { Text("取消点赞") },
                    text = { Text("确定取消对 ${p.author ?: "这一楼"} 的点赞吗？") },
                    confirmButton = { Button(onClick = { doLike(0) }) { Text("取消点赞") } },
                    dismissButton = { TextButton(onClick = { likeDialog = null }) { Text("保留") } },
                ) else {
                    LaunchedEffect(Unit) { if (likeRules == null) user?.let { likeRules = LikePoints.loadRules(it.id) } }
                    val reward = likeRules?.let { LikePoints.likedReward(it, li.isTopic) }
                    LikeTipDialog(li.copy(myPoints = LikePoints.balance(li, likeSpent)), p.author ?: "楼主", reward = reward,
                        onDismiss = { likeDialog = null }, onConfirm = doLike)
                }
            }
        }
        dlAsk?.let { u ->
            // 积分下载：先写明扣多少、你现在有多少；积分不够不能确认；确认后才提交
            val have = t?.myPoints?.let { (it - likeSpent).coerceAtLeast(0) } ?: posts.firstOrNull { it.isMain }?.like?.let { LikePoints.balance(it, likeSpent) }
            PointsDownloadDialog(u, have, onDismiss = { dlAsk = null }) { pwd ->
                dlAsk = null; dlBusy = u
                scope.launch {
                    try {
                        val r = PointsDownload.unlock(u, pwd, "${Parser.BASE}/topic/${s.id}")
                        say(r.message)
                        if (r.ok) load(1)
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { say(e.message ?: "请求失败，请稍后重试") } finally { dlBusy = null }
                }
            }
        }
        payAsk?.let { (owner, h) ->
            val c = HidePay.confirm(h, owner.author, owner.floor, t?.title)
            HidePayDialog(c, onDismiss = { payAsk = null }) {
                payAsk = null
                val idx = HidePay.hides(owner.blocks).indexOfFirst { it === h }.coerceAtLeast(0)
                paying = h
                scope.launch {
                    try {
                        var out = HidePay.pay(h, owner.domId, idx, s.id, "${Api.BASE}/topic/${s.id}")
                        if (out is HidePay.Outcome.Paid) {
                            // 网站返回的帖子页里有这一楼：直接替换成解锁后的样子
                            val fresh = out.posts.associateBy { it.domId }
                            for (i in posts.indices) fresh[posts[i].domId]?.let { posts[i] = it }
                        } else if (out == HidePay.Outcome.NeedReload) {
                            // 重新取这一楼所在的页，看是不是真解锁了
                            var np: Post? = null
                            for (pn in 1..page.coerceAtLeast(1)) { np = Api.topic(s.id, pn).posts.firstOrNull { it.domId == owner.domId }; if (np != null) break }
                            out = if (np == null) HidePay.Outcome.Failed("提交了，但重新打开帖子没找到这一楼，请下拉刷新看看")
                                  else HidePay.check(np, idx) ?: HidePay.Outcome.Paid(listOf(np))
                            if (np != null) { val i = posts.indexOfFirst { it.domId == np.domId }; if (i >= 0) posts[i] = np }
                        }
                        when (val o = out) {
                            is HidePay.Outcome.Paid -> say("已支付，隐藏内容已显示")
                            is HidePay.Outcome.Failed -> payError = o.message
                            else -> {}
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: Exception) { payError = "网络出错：${e.message ?: e.javaClass.simpleName}" }
                    finally { paying = null }
                }
            }
        }
        val onPacket: (Block.RedPacket) -> Unit = { b0 ->
            val b = packetOverride[b0.id] ?: b0
            when (RedPacket.tap(b)) {
                RedPacket.Tap.GUIDE_REPLY -> {
                    // 照网页 guideToReply：须回帖领取的红包，引导去回帖，回帖后网站自动到账。
                    // 2.1.22：先按网站现在的状态刷新一次卡片，已经领过（比如在网页上回帖领的）就直接看明细
                    if (user == null) Nav.push(Screen.Login)
                    else if (!packetBusy) scope.launch {
                        packetBusy = true
                        val fresh = try { refreshPackets()[b.id] } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null } finally { packetBusy = false }
                        if (fresh != null && RedPacket.tap(fresh) != RedPacket.Tap.GUIDE_REPLY) {
                            if (RedPacket.tap(fresh) == RedPacket.Tap.DETAILS) {
                                packetClaims = fresh to null
                                try { packetClaims = fresh to RedPacket.loadClaims(t?.packetClaimsUrl, fresh.id) }
                                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                                catch (e: Exception) { packetClaims = null; packetErr = e.message ?: "加载失败" }
                            } else say(fresh.sub.ifEmpty { fresh.status })
                        } else { say("这个红包要回帖领取：在下面回帖，发出后自动到账"); focusTick++ }
                    }
                }
                RedPacket.Tap.OPEN -> if (user == null) Nav.push(Screen.Login) else if (!packetBusy) { packetPass = ""; packetPassMsg = null; packetAsk = b }
                else -> {
                    packetClaims = b to null
                    scope.launch {
                        try { packetClaims = b to RedPacket.loadClaims(t?.packetClaimsUrl, b.id) }
                        catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (e: Exception) { packetClaims = null; packetErr = e.message ?: "加载失败" }
                    }
                }
            }
        }
        packetAsk?.let { b ->
            AlertDialog(onDismissRequest = { if (!packetBusy) packetAsk = null },
                title = { Text("拆开${b.title}？") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(RedPacket.claimConfirm(b), fontSize = 14.sp)
                        if (b.needPass || packetPassMsg != null) {
                            OutlinedTextField(packetPass, { packetPass = it.take(20) }, singleLine = true, label = { Text("领取口令") })
                            packetPassMsg?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
                        }
                    }
                },
                confirmButton = { TextButton(enabled = !packetBusy && (!(b.needPass || packetPassMsg != null) || packetPass.isNotBlank()), onClick = {
                    val csrf = t?.packetCsrf ?: t?.replyForm?.fields?.firstOrNull { it.name == "_csrf" }?.value
                    if (csrf.isNullOrBlank()) { packetAsk = null; packetErr = "页面上没找到网站的校验码，下拉刷新后再试"; return@TextButton }
                    packetBusy = true
                    scope.launch {
                        try {
                            when (val r = RedPacket.claim(b, csrf, packetPass, "${Api.BASE}/topic/${s.id}")) {
                                is RedPacket.ClaimResult.Got -> {
                                    packetAsk = null
                                    packetOverride[b.id] = RedPacket.afterClaim(b, r)
                                    packetGot = b to r
                                }
                                is RedPacket.ClaimResult.NeedPass -> packetPassMsg = r.message
                                is RedPacket.ClaimResult.Failed -> { packetAsk = null; packetErr = r.message }
                            }
                        } finally { packetBusy = false }
                    }
                }) { Text(if (packetBusy) "正在拆…" else "拆红包") } },
                dismissButton = { TextButton(enabled = !packetBusy, onClick = { packetAsk = null }) { Text("取消") } })
        }
        packetGot?.let { (b, r) ->
            AlertDialog(onDismissRequest = { packetGot = null }, confirmButton = { TextButton(onClick = { packetGot = null }) { Text("好的") } },
                title = { Text("恭喜你拆到 ${r.amount} 积分") },
                text = { RedPacketClaimList(b.title, r.items, r.people, false) })
        }
        packetClaims?.let { (b, c) ->
            AlertDialog(onDismissRequest = { packetClaims = null }, confirmButton = { TextButton(onClick = { packetClaims = null }) { Text("关闭") } },
                title = { Text("领取明细") },
                text = { if (c == null) CircularProgressIndicator() else RedPacketClaimList(c.summary(b.id), c.items, c.people, c.truncated) })
        }
        packetErr?.let { msg ->
            AlertDialog(onDismissRequest = { packetErr = null }, confirmButton = { TextButton(onClick = { packetErr = null }) { Text("知道了") } },
                title = { Text("红包") }, text = { androidx.compose.foundation.text.selection.SelectionContainer { Text(msg) } })
        }
        payError?.let { msg ->
            AlertDialog(onDismissRequest = { payError = null }, confirmButton = { TextButton(onClick = { payError = null }) { Text("知道了") } },
                title = { Text("没有支付成功") }, text = { androidx.compose.foundation.text.selection.SelectionContainer { Text(msg) } })
        }
        androidx.compose.runtime.CompositionLocalProvider(LocalHidePay provides onHidePay, LocalHidePaying provides paying,
            LocalRedPacket provides onPacket, LocalRedPacketOverride provides packetOverride.toMap()) {
        Box(Modifier.padding(pad).fillMaxSize().clipToBounds().nestedScroll(pull.nestedScrollConnection)) {
            LazyColumn(Modifier.fillMaxSize(), state = listState) {
                if (t != null) item {
                    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(16.dp, 14.dp, 16.dp, 4.dp)) {
                        Text(t.title, style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp, lineHeight = 28.sp), fontWeight = FontWeight.SemiBold)
                        // 2.2.3：网页标题旁的标记（精华、需 TL1 查看、红包……）
                        if (t.marks.isNotEmpty()) { Spacer(Modifier.height(6.dp)); TopicMarks(t.marks) }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            t.forum?.let { f -> Box(Modifier.clickable { t.forumId?.let { Nav.push(Screen.ForumTopics(it, f)) } }) { Chip(f) } }
                            listOfNotNull(t.views, t.replies).forEach { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                }
                safeItems(posts, "p:", key = { it.domId }) { p ->
                    Column {
                    if (unreadFrom != null && p.domId == unreadFrom && !p.isMain) UnreadSplit(unreadLabel ?: "以下为新回复")
                    if (p.notice != null) NoticeRow(p) else {
                    val ov = likeOverride[p.domId]
                    val canReply = user != null && t?.replyForm != null && targetOf(p) != null
                    PostCard(p, ov?.first ?: p.like?.liked ?: false, ov?.second ?: p.like?.count, canLike = user != null && p.like != null && !p.like.self,
                        busy = likeBusy[p.domId] == true,
                        onReply = if (canReply) ({ startReply(p) }) else null,
                        onQuote = if (canReply) ({ startQuote(p) }) else null,
                        onCopy = { val txt = Parser.plainText(p.blocks); if (txt.isNotBlank()) { clip.setText(AnnotatedString(txt)); say("已复制") } else say("这一楼没有可复制的文字") },
                        highlight = replyTarget?.domId == p.domId, flash = flashId == p.domId,
                        onEdit = p.editUrl?.let { u -> { Nav.push(Screen.NewTopic(null, editUrl = u, topicId = s.id)) } }) {
                        val li = p.like ?: return@PostCard
                        val wasLiked = ov?.first ?: li.liked
                        // 2.1.22：照网页：没点赞时，主楼弹「点赞打赏」，回帖弹「点赞投币」；已投币的不能取消；已点赞的确认后取消
                        if (!wasLiked) { likeDialog = p; return@PostCard }
                        if (li.coined || coinedNow[p.domId] == true) { say("这条内容已经投币，点赞无法取消"); return@PostCard }
                        likeDialog = p
                    }
                    }
                    if (p.isMain) t?.downloads?.forEach { b ->
                        DownloadBoxCard(b, busy = dlBusy != null && dlBusy == b.unlock,
                            onUnlock = { u -> if (user == null) say("登录后才能购买下载") else dlAsk = u },
                            onLink = { u -> if (u.contains("/login")) Nav.push(Screen.Login) else Nav.open(ctx, u) })
                    }
                    if (p.isMain) t?.move?.let { mv ->
                        TopicMoveRow(mv, t.forum) { opt: TopicMoveOption ->
                            scope.launch {
                                try {
                                    val r = Api.moveTopic(mv, opt.forumId, "${Parser.BASE}/topic/${s.id}")
                                    say(r.message ?: (if (r.ok) "已移动" else "移动失败，请稍后重试"))
                                    if (r.ok) load(1)
                                } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { say(e.message ?: "移动失败，请稍后重试") }
                            }
                        }
                    }
                    }
                }
                item {
                    when {
                        error != null -> CenterMsg("加载失败：$error", "重试") { scope.launch { load(if (page == 0) 1 else page + 1) } }
                        loading -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.5.dp) }
                        page > 0 && !hasNext -> Text("— 已经到底了 —", Modifier.fillMaxWidth().padding(24.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                }
            }
            PullToRefreshContainer(state = pull, modifier = Modifier.align(Alignment.TopCenter))
        }
        }
    }
}

/** 2.1.19：付积分前的确认框，写清付给谁、付多少、买的是什么 */
@Composable
fun HidePayDialog(c: HidePay.Confirm, onDismiss: () -> Unit, onPay: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("支付积分查看隐藏内容") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ConfirmLine("付给", c.payee)
                ConfirmLine("金额", c.amount)
                ConfirmLine("内容", c.what)
                c.siteText?.let { Text("网站说明：$it", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Text("积分从你的账户扣除，支付后不能退回。", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { Button(onClick = onPay) { Text("支付 ${c.amount}") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 2.2.1：照网页「点赞打赏」（主楼）/「点赞投币」（回帖）框：人次、点赞数、共多少积分、我的积分，快捷金额、自定义金额、确认按钮 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LikeTipDialog(li: LikeInfo, payee: String, reward: Int? = null, onDismiss: () -> Unit, onConfirm: (Int) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val opts = LikeTip.options(li)
    var amount by remember { mutableStateOf(LikeTip.defaultAmount(li)) }
    var custom by remember { mutableStateOf("") }
    val pts = if (custom.isNotBlank()) custom.trim().toIntOrNull() ?: -1 else amount
    val err = LikeTip.check(li, pts)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(li.title ?: if (li.isTopic) "点赞打赏" else "点赞投币") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    li.tipCount?.let { Text("已打赏 $it 人次", fontSize = 13.sp, color = cs.onSurfaceVariant) }
                    li.count?.let { Text("点赞 $it 次", fontSize = 13.sp, color = cs.onSurfaceVariant) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    li.tipTotal?.let { Text("共 $it 积分", fontSize = 13.sp, color = cs.onSurfaceVariant) }
                    li.myPoints?.let { Text("我的积分 $it", fontSize = 13.sp, color = cs.onSurfaceVariant) }
                }
                ConfirmLine("给", payee)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (o in opts) FilterChip(selected = custom.isBlank() && amount == o, onClick = { amount = o; custom = "" },
                        label = { Text(if (o == 0) "只点赞" else "$o 积分") })
                }
                OutlinedTextField(custom, { v -> custom = v.filter { it.isDigit() }.take(6) }, singleLine = true,
                    label = { Text("自定义积分") }, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
                err?.let { Text(it, fontSize = 13.sp, color = cs.error) }
                // 点赞积分：点赞前写清楚积分怎么变
                if (err == null) LikePoints.before(li, pts, payee, li.myPoints, reward).forEach {
                    Text(it, fontSize = 12.5.sp, color = cs.onSurfaceVariant)
                }
            }
        },
        confirmButton = { Button(onClick = { onConfirm(pts) }, enabled = err == null) { Text(if (pts > 0) "确认打赏 $pts 积分" else "点赞") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun ConfirmLine(label: String, value: String) {
    Row {
        Text(label, Modifier.width(44.dp), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PostCard(p: Post, liked: Boolean, count: Int?, canLike: Boolean, busy: Boolean,
             onReply: (() -> Unit)? = null, onQuote: (() -> Unit)? = null, onCopy: (() -> Unit)? = null, highlight: Boolean = false,
             flash: Boolean = false, onEdit: (() -> Unit)? = null, onLike: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val indent = (p.depth.coerceAtMost(3) * 14).dp
    var menu by remember { mutableStateOf(false) }
    Box {
    // 2.1.19：从通知或楼层链接跳过来时，这一楼短暂高亮（渐隐）
    val base = if (highlight) cs.primary.copy(alpha = .07f).compositeOver(cs.surface) else cs.surface
    val bg by androidx.compose.animation.animateColorAsState(if (flash) androidx.compose.ui.graphics.Color(0xFFFFC107).copy(alpha = .28f).compositeOver(cs.surface) else base,
        androidx.compose.animation.core.tween(if (flash) 250 else 900), label = "flash")
    Column(Modifier.fillMaxWidth().background(bg)
        .combinedClickable(onClick = {}, onLongClick = { if (onReply != null || onCopy != null) menu = true }, onLongClickLabel = "回复、引用或复制")) {
        Column(Modifier.padding(start = 14.dp + indent, end = 12.dp, top = 9.dp, bottom = 4.dp)) {
            // 一行：头像、名字、徽章、时间（照网页帖子页的密度）
            Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar(p.avatar, p.author, 26) { p.authorId?.let { Nav.push(Screen.User(it, p.author)) } }
                Spacer(Modifier.width(8.dp))
                Text(p.author, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).clickable { p.authorId?.let { Nav.push(Screen.User(it, p.author)) } })
                if (p.isOp) { Spacer(Modifier.width(5.dp)); MiniBadge("楼主", cs.primary) }
                p.level?.let { Spacer(Modifier.width(5.dp)); MiniBadge(it, cs.secondary) }
                // 2.1.22：照网页楼层头上的「领到 N 积分」（.point-gift-claim-mark）
                p.giftMark?.let { Spacer(Modifier.width(5.dp)); MiniBadge(it, androidx.compose.ui.graphics.Color(0xFFD9363E)) }
                p.reward?.let { Spacer(Modifier.width(5.dp)); MiniBadge(it, androidx.compose.ui.graphics.Color(0xFFE08A00)) }
                p.time?.let {
                    Spacer(Modifier.width(8.dp))
                    Text(it, fontSize = 11.5.sp, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false))
                }
                // 2.1.22：网页给了编辑入口（铅笔图标）的楼层，右上角显示编辑按钮
                if (onEdit != null) {
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = onEdit, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Outlined.Edit, "编辑", Modifier.size(16.dp), tint = cs.onSurfaceVariant)
                    }
                }
            }
            Column(Modifier.padding(start = 34.dp, top = 4.dp)) {
                // 2.1.16：正文可以长按选一段复制；按在正文外（头像行、底栏）长按还是回复、引用、复制整楼的菜单
                SelectionContainer { BlocksView(p.blocks) }
                // 一行：左边「回复 #n」，右边 回复 · 赞 · 楼层号
                Row(Modifier.fillMaxWidth().height(28.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(p.replyTo ?: "", Modifier.weight(1f), fontSize = 11.5.sp, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (onReply != null) PostAction(onClick = onReply) {
                        Icon(Icons.AutoMirrored.Outlined.Reply, "回复这一楼", Modifier.size(15.dp), tint = cs.onSurfaceVariant)
                        Spacer(Modifier.width(3.dp))
                        Text("回复", color = cs.onSurfaceVariant, fontSize = 12.sp)
                    }
                    if (p.like != null) {
                        val tint = if (liked) cs.primary else cs.onSurfaceVariant
                        PostAction(onClick = onLike, enabled = canLike && !busy) {
                            Icon(if (liked) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp, "点赞", Modifier.size(14.dp), tint = tint)
                            Spacer(Modifier.width(3.dp))
                            Text(if ((count ?: 0) > 0) "$count" else "赞", color = tint, fontSize = 12.sp)
                        }
                    }
                    val floor = when { p.isMain -> "主楼"; p.floor != null -> "#${p.floor}"; else -> null }
                    if (floor != null) Text(floor, Modifier.padding(start = 6.dp), fontSize = 11.5.sp, color = cs.onSurfaceVariant.copy(alpha = .8f))
                }
            }
        }
        HorizontalDivider(Modifier.padding(start = 14.dp + indent), color = cs.outlineVariant.copy(alpha = .6f), thickness = 0.5.dp)
    }
    DropdownMenu(menu, { menu = false }, offset = androidx.compose.ui.unit.DpOffset(16.dp + indent, 0.dp)) {
        if (onReply != null) DropdownMenuItem(text = { Text("回复") }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.Reply, null) }, onClick = { menu = false; onReply() })
        if (onQuote != null) DropdownMenuItem(text = { Text("引用") }, leadingIcon = { Icon(Icons.Default.FormatQuote, null) }, onClick = { menu = false; onQuote() })
        if (onCopy != null) DropdownMenuItem(text = { Text("复制") }, leadingIcon = { Icon(Icons.Default.ContentCopy, null) }, onClick = { menu = false; onCopy() })
        // 2.1.17：给楼层作者发私信（自己的楼层不显示）
        val me = Session.user.value
        val aid = p.authorId
        if (aid != null && aid != me?.id) {
            DropdownMenuItem(text = { Text("发私信给 ${p.author}") }, leadingIcon = { Icon(Icons.Default.Mail, null) },
                onClick = { menu = false; if (me == null) Nav.push(Screen.Login) else Nav.push(Screen.PmChat(aid, p.author)) })
            DropdownMenuItem(text = { Text("查看主页") }, leadingIcon = { Icon(Icons.Default.Person, null) }, onClick = { menu = false; Nav.push(Screen.User(aid, p.author)) })
        }
    }
    }
}

/** 帖子楼层里的小徽章：比 Chip 更矮，和名字同一行 */
@Composable
fun MiniBadge(text: String, color: androidx.compose.ui.graphics.Color) {
    Text(text, Modifier.clip(RoundedCornerShape(3.dp)).background(color.copy(alpha = .12f)).padding(horizontal = 4.dp, vertical = 0.5.dp),
        fontSize = 10.sp, lineHeight = 13.sp, color = color, maxLines = 1)
}

/** 楼层底部右侧的小按钮：比 TextButton 矮，点按区域仍有 28dp 高 */
@Composable
private fun PostAction(onClick: () -> Unit, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
    Row(Modifier.height(28.dp).clip(RoundedCornerShape(6.dp)).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 7.dp),
        verticalAlignment = Alignment.CenterVertically, content = content)
}

/** 网站楼层之间的「以下为新回复」分隔条：两边一条细线，中间一行小字 */
@Composable
private fun UnreadSplit(label: String) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().background(cs.surface).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        HorizontalDivider(Modifier.weight(1f).widthIn(max = 160.dp), color = cs.outlineVariant)
        Text(label, Modifier.padding(horizontal = 12.dp), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurfaceVariant)
        HorizontalDivider(Modifier.weight(1f).widthIn(max = 160.dp), color = cs.outlineVariant)
    }
}

/** 楼层在、但网站没给作者和正文时，按网站的字显示一行提示，不画空卡片 */
@Composable
private fun NoticeRow(p: Post) {
    val cs = MaterialTheme.colorScheme
    val indent = (p.depth.coerceAtMost(3) * 14).dp
    Column(Modifier.fillMaxWidth().background(cs.surface)) {
        Row(Modifier.padding(start = 14.dp + indent, end = 12.dp, top = 9.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(p.notice ?: "", Modifier.weight(1f), fontSize = 13.sp, color = cs.onSurfaceVariant)
            if (p.floor != null) Text("#${p.floor}", fontSize = 12.sp, color = cs.onSurfaceVariant)
        }
        HorizontalDivider(color = cs.outlineVariant, thickness = 0.5.dp)
    }
}


/**
 * 「移动版块」：照网页 topic_move 的交互。点开列出版块（可筛选），选一个后确认，再提交。
 * 没有权限（data-allowed="0"）时只提示网站给的 hint。
 */
@Composable
fun TopicMoveRow(m: TopicMove, current: String?, onMove: (TopicMoveOption) -> Unit) {
    val cs = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf<TopicMoveOption?>(null) }
    var busy by remember { mutableStateOf(false) }
    val say = toast()
    Column(Modifier.fillMaxWidth().background(cs.surface).padding(horizontal = 16.dp, vertical = 6.dp)) {
        OutlinedButton(onClick = { if (!m.allowed) say(m.hint) else open = !open }, enabled = !busy,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
            Text(if (busy) "移动中…" else "移动版块", fontSize = 13.sp)
            Icon(if (open) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null, Modifier.size(18.dp))
        }
        if (open) {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(top = 6.dp), singleLine = true,
                placeholder = { Text("搜索版块", fontSize = 13.sp) }, textStyle = LocalTextStyle.current.copy(fontSize = 14.sp))
            val list = TopicMoveFilter.filter(m.options, query)
            if (list.isEmpty()) Text("没有匹配的版块", Modifier.padding(vertical = 10.dp), fontSize = 13.sp, color = cs.onSurfaceVariant)
            list.forEach { o ->
                Row(Modifier.fillMaxWidth().clickable { confirm = o }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(o.name, Modifier.weight(1f), fontSize = 14.sp)
                    Text("移动", fontSize = 12.sp, color = cs.primary)
                }
                HorizontalDivider(color = cs.outlineVariant.copy(alpha = .5f))
            }
        }
    }
    confirm?.let { o ->
        AlertDialog(onDismissRequest = { confirm = null },
            title = { Text("移动版块") },
            text = { Text("把这个帖子${current?.let { "从「$it」" } ?: ""}移动到「${o.name}」？") },
            confirmButton = { TextButton(onClick = { confirm = null; open = false; busy = true; onMove(o); busy = false }) { Text("移动") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("取消") } })
    }
}

/** 2.1.19：发出去的回帖（网站的返回 + 回复的是哪一楼），交给界面协程去插入、滚动 */
class SentReply(val r: com.gushiin.app.data.ReplyResult, val target: ReplyTarget?)


/** 领取明细列表，照网页 pg-claims：用户名、积分、时间 */
@Composable
private fun RedPacketClaimList(head: String, items: List<RedPacket.Claimer>, people: Int, truncated: Boolean) {
    Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(head, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (items.isEmpty()) Text("还没有人领取", fontSize = 14.sp)
        items.forEach { c ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(c.username, Modifier.weight(1f), fontSize = 14.sp)
                Text("${c.amount} 积分", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Color(0xFFE5483B))
                Spacer(Modifier.width(10.dp))
                Text(c.time, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (truncated || people > items.size) Text("共 $people 人领取，只显示前 ${items.size} 位", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}


/** 积分下载：主楼下面的「下载资源」框（照网页 section.download-resource） */
@Composable
fun DownloadBoxCard(b: PointsDownload.Box, busy: Boolean, onUnlock: (PointsDownload.Unlock) -> Unit, onLink: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().background(cs.surface).padding(16.dp, 2.dp, 16.dp, 10.dp)) {
        Column(Modifier.fillMaxWidth().border(1.dp, cs.outlineVariant, RoundedCornerShape(10.dp)).padding(12.dp, 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MiniBadge("下载资源", cs.primary)
                Spacer(Modifier.width(8.dp))
                Text(b.title ?: "附件", fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 2)
            }
            b.notes.forEach { Text(it, fontSize = 12.5.sp, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp)) }
            val u = b.unlock
            if (u != null) {
                if (u.price != null) Text("需 ${u.price} 积分" + (u.income?.let { "，作者预计到账 $it 积分" } ?: "") + (u.fee?.let { "，手续费 $it 积分" } ?: ""),
                    fontSize = 12.5.sp, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                Button(onClick = { onUnlock(u) }, enabled = !busy, modifier = Modifier.padding(top = 6.dp)) { Text(if (busy) "处理中…" else u.button) }
            }
            // 2.2.3：已经解锁 / 免费的「立即下载」指向 /attachment?…：写出文件大小，在 App 里下载到「下载/牛来股市」
            val files = b.links.filter { Parser.isAttachmentHref(it.second) }
            files.forEach { (label, url) ->
                var size by remember(url) { mutableStateOf<String?>(null) }
                LaunchedEffect(url) { com.gushiin.app.data.Download.headSize(url)?.let { size = com.gushiin.app.data.Download.sizeText(it) } }
                val name = Parser.attachmentName(url)
                val meta = listOfNotNull(name?.takeIf { it != b.title }, size).joinToString(" · ")
                if (meta.isNotEmpty()) Text(meta, fontSize = 12.5.sp, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                Box(Modifier.padding(top = 6.dp)) { AttachmentSaveButton(url, name ?: b.title, label) }
            }
            val others = b.links - files.toSet()
            if (others.isNotEmpty()) Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                others.forEach { (label, url) -> OutlinedButton(onClick = { onLink(url) }) { Text(label) } }
            }
        }
    }
}

@Composable
fun PointsDownloadDialog(u: PointsDownload.Unlock, have: Int?, onDismiss: () -> Unit, onConfirm: (String?) -> Unit) {
    val cs = MaterialTheme.colorScheme
    var pwd by remember { mutableStateOf("") }
    val short = PointsDownload.short(u, have)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (u.price != null) "积分购买下载" else "解锁下载") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PointsDownload.confirmText(u)?.let { Text(it, fontSize = 14.sp) }
                if (u.price != null) {
                    Text("要扣你 ${u.price} 积分", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(if (have != null) "你现在有 $have 积分" + (if (!short) "，购买后剩 ${have - u.price} 积分" else "") else "没读到你现在的积分",
                        fontSize = 13.sp, color = cs.onSurfaceVariant)
                }
                if (short) Text("积分不够，不能购买", fontSize = 13.sp, color = cs.error)
                if (u.passwordField != null) OutlinedTextField(pwd, { pwd = it }, singleLine = true, label = { Text("下载密码") }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { Button(onClick = { onConfirm(if (u.passwordField != null) pwd else null) }, enabled = !short) {
            Text(if (u.price != null) "确认支付 ${u.price} 积分" else "确认") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
