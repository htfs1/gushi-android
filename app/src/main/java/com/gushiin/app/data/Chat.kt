package com.gushiin.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject

/*
 * 聊天室（网站右下角悬浮按钮 / 「快捷功能」，页面 /online_chat，要登录）。网站脚本的做法：
 * - 页面上 [data-online-chat] 元素带着 data-history / data-send / data-ticket / data-csrf / data-uid 等接口地址
 * - 历史：GET history?limit=N&direction=latest|before|after&cursor=ts:id
 *   → {ok, messages:[...], has_before, has_after, cutoff, recalls, position}
 * - 实时：POST ticket（_csrf）→ {ticket}；wss://www.gushi.in/online-chat-ws 连上后发 {type:auth,ticket}，
 *   收到 {type:ready} 后开始推 {type:message,message}；message.control = clear / recall 是管理操作。每 45 秒续一次票。
 * - 发送：POST send（multipart）text, _csrf, client_id（32 位小写十六进制）, image_id, mentions[], stock_token, quote_id, quote_ts → {ok, message}，详见 ChatSend
 * - 传图：POST upload（_csrf, image）→ {ok, image:{id,...}}
 */

data class ChatImage(val url: String, val width: Int?, val height: Int?)
/** 行情卡片（网站 appendStock）：名称 · 代码、价格 元  涨跌 (涨跌幅%)、行情时间 */
data class ChatStock(val name: String, val code: String, val price: String, val percent: Double?, val change: Double? = null, val quoteTime: String = "")
/** 引用块：网站历史里 quote 字段是 {id, uid, username, text, image, stock}；id 是被引用消息的 16 位十六进制编号 */
data class ChatQuote(val username: String, val text: String, val id: String = "", val image: Boolean = false, val stock: ChatStock? = null) {
    /** 照网站 quoteSnippet()：文字为空时显示［图片］，带行情卡片时后面加［名称 代码］，都没有就是［消息］ */
    val snippet: String get() {
        var t = text.trim()
        if (t.isEmpty() && image) t = "［图片］"
        if (stock != null && stock.code.isNotEmpty()) t += (if (t.isNotEmpty()) " " else "") + "［${stock.name} ${stock.code}］"
        return t.ifEmpty { "［消息］" }
    }
}

data class ChatMessage(
    val id: String,
    val uid: Long,
    val username: String,
    val text: String,
    val ts: Long,
    val cursor: String,
    val avatar: String?,
    val image: ChatImage?,
    val stock: ChatStock?,
    val quote: ChatQuote?,
    val recalled: Boolean,
    val clientId: String?,
    val vip: Boolean,
    /** 网站给的原始时间戳（带小数的秒），引用时原样放进 quote_ts，和网站脚本 fd.set('quote_ts', m.ts) 一致 */
    val tsRaw: String = ts.toString(),
)

data class ChatPage(val messages: List<ChatMessage>, val hasBefore: Boolean, val hasAfter: Boolean, val recalls: Set<String>)

data class ChatEndpoints(
    val history: String,
    val send: String,
    val ticket: String,
    val upload: String?,
    val csrf: String,
    val uid: Long,
    val username: String,
    /** data-tools 里的 search（未读计数、未读游标）和 seen（标已读） */
    val search: String? = null,
    val seen: String? = null,
    /** 2.1.20：data-tools 里的 stocks（按代码/名称/拼音搜股票）和 quote（取行情、换 stock_token） */
    val stocks: String? = null,
    val quote: String? = null,
)

/** 输入框上方的股票候选（online_chat_stocks 返回的 {code, name}） */
data class ChatStockHit(val code: String, val name: String)
/** 网页 selectedStock：quote 接口给的 token 和行情，发送时 token 填进 stock_token */
data class ChatPickedStock(val token: String, val stock: ChatStock)

/** 网页 refreshReminders：search?mode=all&count_only=1 返回的未读数 */
data class ChatUnread(val all: Int, val mentions: Int, val latestTs: Long)

sealed class ChatEvent {
    object Ready : ChatEvent()
    data class Message(val m: ChatMessage) : ChatEvent()
    data class Recall(val id: String) : ChatEvent()
    data class Clear(val cutoff: Long) : ChatEvent()
    data class Closed(val reason: String) : ChatEvent()
}

object Chat {
    const val PAGE = "/online_chat"
    private const val WS = "wss://www.gushi.in/online-chat-ws"

    private fun abs(u: String?): String? {
        if (u.isNullOrBlank()) return null
        return when {
            u.startsWith("http") -> u
            u.startsWith("//") -> "https:$u"
            u.startsWith("/") -> Api.BASE + u
            else -> "${Api.BASE}/$u"
        }
    }

    // ------------------------------------------------------------------ 解析
    fun endpoints(html: String): ChatEndpoints? {
        val d = Parser.doc(html, Api.BASE + PAGE)
        val root = d.selectFirst("[data-online-chat-page][data-history]") ?: d.selectFirst("[data-online-chat][data-history]") ?: return null
        fun a(k: String) = root.attr("data-$k").trim()
        if (a("history").isEmpty() || a("csrf").isEmpty()) return null
        return ChatEndpoints(
            history = abs(a("history"))!!, send = abs(a("send").ifEmpty { "/online_chat_send" })!!,
            ticket = abs(a("ticket").ifEmpty { "/online_chat_ticket" })!!, upload = abs(runCatching { JSONObject(a("tools").ifEmpty { "{}" }).optString("upload") }.getOrNull()?.ifEmpty { null }),
            csrf = a("csrf"), uid = a("uid").toLongOrNull() ?: 0, username = a("username"),
            search = abs(tool(a("tools"), "search")), seen = abs(tool(a("tools"), "seen")),
            stocks = abs(tool(a("tools"), "stocks")), quote = abs(tool(a("tools"), "quote")),
        )
    }

    fun message(o: JSONObject): ChatMessage {
        val id = o.optString("id")
        val ts = o.optLong("ts")
        val img = o.optJSONObject("image")?.let { i ->
            abs(i.optString("url").ifBlank { i.optString("src") })?.let { ChatImage(it, i.optInt("width").takeIf { w -> w > 0 }, i.optInt("height").takeIf { h -> h > 0 }) }
        }
        val st = o.optJSONObject("stock")?.let { s ->
            ChatStock(s.optString("name"), s.optString("code"), s.optString("price"),
                s.opt("percent").let { p -> when (p) { is Number -> p.toDouble(); is String -> p.removeSuffix("%").toDoubleOrNull(); else -> null } },
                s.opt("change").let { p -> when (p) { is Number -> p.toDouble(); is String -> p.toDoubleOrNull(); else -> null } },
                s.optString("quote_time"))
                .also { runCatching { StockDict.learn(it.code, it.name) } }
        }
        val q = o.optJSONObject("quote")?.let { qo ->
            val qs = qo.optJSONObject("stock")?.let { s -> ChatStock(s.optString("name"), s.optString("code"), s.optString("price"), null) }
            ChatQuote(qo.optString("username"), qo.optString("text"), qo.optString("id"), qo.optBoolean("image", false) || qo.optJSONObject("image") != null, qs)
        }
        return ChatMessage(
            id = id, uid = o.optLong("uid"), username = o.optString("username"), text = o.optString("text"), ts = ts,
            cursor = o.optString("cursor").ifBlank { "$ts:$id" },
            avatar = abs(o.optString("avatar_url").ifBlank { o.optString("avatar") }) ?: if (o.optLong("uid") > 0) "${Api.BASE}/nb_avatar_avatar/${o.optLong("uid")}" else null,
            image = img, stock = st, quote = q,
            recalled = o.optBoolean("recalled", false),
            clientId = o.optString("client_id").ifBlank { null },
            vip = o.optBoolean("vip", false) || o.optJSONObject("vip") != null,
            tsRaw = jsNumber(o.opt("ts")) ?: ts.toString(),
        )
    }

    /** 和 JS 的 String(number) 一样写数字：1794018678.962166 不写成 1.794018678962166E9 */
    fun jsNumber(v: Any?): String? = when (v) {
        null, JSONObject.NULL -> null
        is Number -> runCatching { java.math.BigDecimal(v.toString()).stripTrailingZeros().toPlainString() }.getOrNull()
        is String -> v.trim().ifEmpty { null }
        else -> v.toString()
    }

    /**
     * 网站脚本：选了会员才把 uid 放进 mentions[]，最多 5 个。
     * 调用方（聊天输入框）已经去掉了正文里"@名字"被删掉的人，这里去重、取前 5 个。
     */
    fun mentionIds(text: String, ids: List<Long>): List<String> = ids.filter { it > 0 }.distinct().take(5).map { it.toString() }

    /** 网站：selectedMentions.filter(u => input.value.includes('@' + u.username))，再按 uid 去重、最多 5 个 */
    fun keepMentions(text: String, picked: List<Pair<Long, String>>): List<Long> =
        picked.filter { (uid, name) -> uid > 0 && name.isNotEmpty() && text.contains("@$name") }.map { it.first }.distinct().take(5)

    /** 引用提示条里的一行：照网站 quoteSnippet() */
    fun quoteSnippet(m: ChatMessage): String =
        ChatQuote(m.username, m.text, m.id, m.image != null, m.stock).snippet

    /** 长按"复制"：文字，没有文字时复制图片地址或股票名称代码 */
    fun copyText(m: ChatMessage): String = m.text.trim().ifEmpty { m.image?.url ?: m.stock?.let { "${it.name} ${it.code}" } ?: "" }

    /** 网站引用的条件：没撤回、已经被网站确认（乐观显示的那条还不能引用） */
    fun quotable(m: ChatMessage): Boolean = !m.recalled && m.id.matches(Regex("[a-f0-9]{16}"))

    fun page(body: String): ChatPage {
        val j = parseOk(body)
        val arr = j.optJSONArray("messages") ?: JSONArray()
        val recalls = j.optJSONArray("recalls")?.let { a -> (0 until a.length()).map { a.opt(it).toString() }.toSet() } ?: emptySet()
        val list = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.filter { it.optString("control").isEmpty() }.map { message(it) }
            .filter { it.id !in recalls }.sortedWith(compareBy({ it.ts }, { it.id }))
        return ChatPage(list, j.optBoolean("has_before"), j.optBoolean("has_after"), recalls)
    }

    /** 把一批消息合并进列表：按编号去重、按时间排序；自己发的消息先用临时编号显示，服务器回来后按 client_id 替换 */
    fun merge(cur: List<ChatMessage>, incoming: List<ChatMessage>): List<ChatMessage> {
        val map = LinkedHashMap<String, ChatMessage>()
        cur.forEach { map[it.id] = it }
        incoming.forEach { m ->
            if (m.clientId != null) map.values.firstOrNull { it.clientId == m.clientId && it.id != m.id }?.let { map.remove(it.id) }
            map[m.id] = m
        }
        return map.values.sortedWith(compareBy({ it.ts }, { it.id }))
    }

    /**
     * 把 cur 原地改成 target（两者都按时间排好序）：删掉没了的、插入新的、替换内容变了的。
     * 不清空列表，所以列表 key 和滚动位置都稳定。
     */
    fun patch(cur: MutableList<ChatMessage>, target: List<ChatMessage>) {
        val keep = target.mapTo(HashSet()) { it.id }
        cur.removeAll { it.id !in keep }
        var i = 0
        for (m in target) {
            if (i < cur.size && cur[i].id == m.id) { if (cur[i] != m) cur[i] = m }
            else {
                val j = (i until cur.size).firstOrNull { cur[it].id == m.id }
                if (j != null) { cur.removeAt(j); cur.add(i, m) } else cur.add(i, m)
            }
            i++
        }
        while (cur.size > target.size) cur.removeAt(cur.size - 1)
    }

    /** 消息时间：今天只显示时分，其他日子带日期。ts 可以是秒或毫秒 */
    fun timeLabel(ts: Long, now: Long = System.currentTimeMillis(), tz: java.util.TimeZone = java.util.TimeZone.getDefault()): String {
        val ms = if (ts < 10_000_000_000L) ts * 1000 else ts
        val a = java.util.Calendar.getInstance(tz).apply { timeInMillis = ms }
        val b = java.util.Calendar.getInstance(tz).apply { timeInMillis = now }
        val same = a.get(java.util.Calendar.YEAR) == b.get(java.util.Calendar.YEAR) && a.get(java.util.Calendar.DAY_OF_YEAR) == b.get(java.util.Calendar.DAY_OF_YEAR)
        val f = java.text.SimpleDateFormat(if (same) "HH:mm" else "M月d日 HH:mm", java.util.Locale.CHINA).apply { timeZone = tz }
        return f.format(java.util.Date(ms))
    }

    fun parseOk(body: String): JSONObject {
        val t = body.trimStart()
        if (!t.startsWith("{")) throw ApiException("聊天室返回的不是数据，可能需要重新登录")
        val j = JSONObject(t)
        if (j.has("ok") && !ChatSend.okOf(j)) throw ApiException(j.optString("message").ifBlank { "聊天室服务暂不可用" })
        return j
    }

    fun event(text: String): ChatEvent? {
        val j = runCatching { JSONObject(text) }.getOrNull() ?: return null
        return when (j.optString("type")) {
            "ready" -> ChatEvent.Ready
            "message" -> {
                val m = j.optJSONObject("message") ?: return null
                when (m.optString("control")) {
                    "clear" -> ChatEvent.Clear(m.optLong("cutoff"))
                    "recall" -> ChatEvent.Recall(m.optString("id"))
                    else -> ChatEvent.Message(message(m))
                }
            }
            else -> null
        }
    }

    // ------------------------------------------------------------------ 接口
    private fun check(r: Response): String {
        if (r.code == 401 || r.code == 403) throw ApiException("登录状态已变化，请重新登录")
        if (r.priorResponse != null && r.request.url.encodedPath.startsWith("/login")) throw ApiException("聊天室要登录后才能看")
        return r.body?.string() ?: ""
    }

    private fun tool(json: String, k: String): String? = runCatching { JSONObject(json.ifEmpty { "{}" }).optString(k) }.getOrNull()?.ifEmpty { null }

    fun unreadOf(body: String): ChatUnread {
        val j = parseOk(body)
        val all = j.optInt("all_unread", 0)
        return ChatUnread(all, j.optInt("mentions_unread", 0), jsNumber(j.opt("latest_unread_ts"))?.toDoubleOrNull()?.toLong() ?: 0L)
    }

    /**
     * 网页 jumpToUnread：search?mode=unread 按倒序返回，unread_cursor 是最早的一条未读（ts:id）。
     * 没有 unread_cursor 时，只有 all_unread>0 才拿返回里最旧的一条当分界，否则不跳。返回 null 表示不跳。
     */
    fun unreadCursorOf(body: String): String? {
        val j = parseOk(body)
        var cursor = j.optString("unread_cursor")
        if (cursor.isEmpty() || cursor == "null") {
            if (j.optInt("all_unread", 0) <= 0) return null
            val rows = j.optJSONArray("messages") ?: return null
            val oldest = rows.optJSONObject(rows.length() - 1) ?: return null
            cursor = oldest.optString("cursor").ifEmpty { "${jsNumber(oldest.opt("ts"))}:${oldest.optString("id")}" }
        }
        return cursor.takeIf { it.takeLast(16).matches(Regex("[a-f0-9]{16}")) }
    }

    private fun getJson(url: okhttp3.HttpUrl): String {
        val req = Request.Builder().url(url).header("Accept", "application/json").header("Cache-Control", "no-store").build()
        return Api.client.newCall(req).execute().use { check(it) }
    }

    suspend fun unread(ep: ChatEndpoints): ChatUnread? = withContext(Dispatchers.IO) {
        val s = ep.search ?: return@withContext null
        unreadOf(getJson(s.toHttpUrl().newBuilder().addQueryParameter("mode", "all").addQueryParameter("count_only", "1").build()))
    }

    suspend fun unreadCursor(ep: ChatEndpoints): String? = withContext(Dispatchers.IO) {
        val s = ep.search ?: return@withContext null
        unreadCursorOf(getJson(s.toHttpUrl().newBuilder().addQueryParameter("mode", "unread").build()))
    }

    /** 网页 markSeenThrough：读到最新时 POST _csrf + through（看过的最新一条的时间戳） */
    suspend fun markSeen(ep: ChatEndpoints, through: String) = withContext(Dispatchers.IO) {
        val s = ep.seen ?: return@withContext
        val body = okhttp3.FormBody.Builder().add("_csrf", ep.csrf).add("through", through).build()
        val req = Request.Builder().url(s).post(body).header("Accept", "application/json").header("X-Requested-With", "XMLHttpRequest").build()
        Api.client.newCall(req).execute().use { check(it) }
    }

    suspend fun open(): ChatEndpoints {
        val (h, u) = Api.html(PAGE)
        if (u.contains("/login")) throw ApiException("聊天室要登录后才能看")
        return endpoints(h) ?: throw ApiException("没在聊天室页面上找到接口信息，可能需要重新登录")
    }

    suspend fun history(ep: ChatEndpoints, direction: String, cursor: String? = null, limit: Int = 40): ChatPage = withContext(Dispatchers.IO) {
        val b = ep.history.toHttpUrl().newBuilder().addQueryParameter("limit", limit.toString()).addQueryParameter("direction", direction)
        if (cursor != null) b.addQueryParameter("cursor", cursor)
        val req = Request.Builder().url(b.build()).header("Accept", "application/json").header("Cache-Control", "no-store").build()
        Api.client.newCall(req).execute().use { page(check(it)) }
    }

    private suspend fun ticket(ep: ChatEndpoints): String = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(ep.ticket).post(FormBody.Builder().add("_csrf", ep.csrf).build())
            .header("Accept", "application/json").header("Origin", Api.BASE).header("Referer", Api.BASE + PAGE).build()
        Api.client.newCall(req).execute().use { parseOk(check(it)).optString("ticket").ifBlank { throw ApiException("没拿到实时连接的票") } }
    }

    /** 连上实时推送。返回一个关闭函数。ready 后每 45 秒续票 */
    suspend fun connect(ep: ChatEndpoints, scope: kotlinx.coroutines.CoroutineScope, onEvent: (ChatEvent) -> Unit): () -> Unit {
        val first = ticket(ep)
        var renew: kotlinx.coroutines.Job? = null
        val req = Request.Builder().url(WS).header("Origin", Api.BASE).build()
        val ws = Api.client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send(JSONObject().put("type", "auth").put("ticket", first).toString()) }
            override fun onMessage(webSocket: WebSocket, text: String) {
                val e = event(text) ?: return
                if (e is ChatEvent.Ready) {
                    renew?.cancel()
                    renew = scope.launch2 {
                        while (true) {
                            kotlinx.coroutines.delay(45_000)
                            val t = runCatching { ticket(ep) }.getOrNull()
                            if (t == null) { webSocket.close(1000, null); break }
                            // 和网站脚本一样：续票只是在原连接上再发一次 auth，服务器回 ready，不重连、不重拉列表
                            if (!webSocket.send(JSONObject().put("type", "auth").put("ticket", t).toString())) break
                        }
                    }
                }
                onEvent(e)
            }
            // 断线时停掉这条连接的续票循环，免得重连后旧循环还在后台每 45 秒取一次票
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { renew?.cancel(); onEvent(ChatEvent.Closed(reason.ifBlank { "连接已关闭" })) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { renew?.cancel(); onEvent(ChatEvent.Closed(t.message ?: "连接中断")) }
        })
        return { renew?.cancel(); ws.close(1000, null) }
    }

    private fun kotlinx.coroutines.CoroutineScope.launch2(block: suspend kotlinx.coroutines.CoroutineScope.() -> Unit) =
        this.launch(Dispatchers.IO, block = block)

    /**
     * 发一条消息（可带一张先上传好的图片），格式和网站脚本一致，见 [ChatSend]。
     * 原生请求拿不到数据时：先查最新消息里有没有这个 client_id（有就是其实发出去了），
     * 没有再用看不见的 WebView 照网站脚本原样 fetch 一次。每一步都写进诊断日志（不含 Cookie 值和 token）。
     */
    suspend fun send(ep: ChatEndpoints, text: String, imageId: String? = null, ctx: android.content.Context? = null,
                     clientId: String = ChatSend.clientId(), client: okhttp3.OkHttpClient = ChatSend.noRedirect,
                     quote: ChatMessage? = null, mentions: List<Long> = emptyList(), stockToken: String = ""): ChatMessage? {
        val clean = ChatSend.cleanText(text)
        val fields = ChatSend.sendFields(ep.csrf, clean, clientId, imageId, mentionIds(clean, mentions), stockToken = stockToken,
            quoteId = quote?.id ?: "", quoteTs = quote?.tsRaw ?: "")
        val first = try {
            withContext(Dispatchers.IO) { ChatSend.post(client, ep.send, fields, null, "发送") }
        } catch (e: ChatSend.SendError) {
            Diag.log("聊天室发送：网络出错 · ${e.message}"); throw e
        }
        Diag.log("聊天室发送 " + ChatSend.describe(first))
        val err = try { return ChatSend.classify(first, "发送").optJSONObject("message")?.let { message(it) } } catch (e: ChatSend.SendError) { e }
        Diag.log("聊天室发送失败（${err.kind}）：${err.message}")
        if (!err.retryInWeb) throw err
        // 网站可能其实收下了，只是回的不是数据：按 client_id 在最新消息里找一遍，免得发两次
        val landed = runCatching { history(ep, "latest", limit = 30).messages.lastOrNull { it.clientId == clientId } }.getOrNull()
        if (landed != null) { Diag.log("聊天室发送：最新消息里找到了这条（client_id 对得上），按已发送处理"); return landed }
        if (ctx == null) throw err
        Diag.log("聊天室发送：改用 WebView 照网站脚本再发一次")
        val second = try { ChatSend.webPost(ctx, ep.send, fields, null, "发送") } catch (e: ChatSend.SendError) {
            Diag.log("聊天室发送 [WebView]：${e.message}")
            throw ChatSend.SendError(err.kind, "${err.message}；改用内置网页再发也失败：${e.message}")
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            Diag.log("聊天室发送 [WebView]：超时")
            throw ChatSend.SendError(err.kind, "${err.message}；改用内置网页再发也超时了")
        }
        Diag.log("聊天室发送 " + ChatSend.describe(second))
        return try { ChatSend.classify(second, "发送").optJSONObject("message")?.let { message(it) } } catch (e: ChatSend.SendError) {
            Diag.log("聊天室发送 [WebView] 失败（${e.kind}）：${e.message}")
            throw if (e.kind == ChatSend.Kind.LOGIN || e.kind == ChatSend.Kind.REJECTED) e
            else ChatSend.SendError(err.kind, "${err.message}；改用内置网页再发也失败：${e.message}")
        }
    }

    // ------------------------------------------------------------------ 2.1.20 输入代码出股票
    /** 网页 suggestStock：整个输入框是 3-6 位数字、2-8 个字母（拼音缩写）或 2-8 个汉字时才去搜 */
    private val inlineStockRe = Regex("^(?:\\d{3,6}|[A-Za-z]{2,8}|[\u3400-\u9fff*]{2,8})$")
    fun inlineStockQuery(input: String): String? = input.trim().takeIf { inlineStockRe.matches(it) }

    /** online_chat_stocks?q= 的返回：{ok:1, stocks:[{code, name}]}，只留 6 位代码 */
    fun stockHits(body: String): List<ChatStockHit> {
        val arr = parseOk(body).optJSONArray("stocks") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i) }
            .map { ChatStockHit(it.optString("code").trim(), it.optString("name").trim()) }
            .filter { it.code.matches(Regex("\\d{6}")) }
    }

    /** quote 接口的返回：{ok:1, token, stock:{code,name,price,change,percent,quote_time}} */
    fun pickedStock(body: String): ChatPickedStock {
        val j = parseOk(body)
        val token = j.optString("token")
        val st = j.optJSONObject("stock")
        if (token.isBlank() || st == null) throw ApiException(j.optString("message").ifBlank { "行情暂时取不到，请稍后重试" })
        val wrap = JSONObject().put("id", "").put("stock", st)
        return ChatPickedStock(token, message(wrap).stock ?: throw ApiException("行情暂时取不到，请稍后重试"))
    }

    suspend fun searchStocks(ep: ChatEndpoints, q: String): List<ChatStockHit> = withContext(Dispatchers.IO) {
        val base = ep.stocks?.toHttpUrlOrNull() ?: return@withContext emptyList()
        stockHits(getJson(base.newBuilder().setQueryParameter("q", q.trim()).build()))
    }

    /** 照网页 selectStock：POST multipart {_csrf, code}，拿到 token 和行情。这一步不会发出消息 */
    suspend fun quoteStock(ep: ChatEndpoints, code: String): ChatPickedStock = withContext(Dispatchers.IO) {
        val url = ep.quote ?: throw ApiException("聊天室没有提供行情接口")
        val body = okhttp3.MultipartBody.Builder().setType(okhttp3.MultipartBody.FORM)
            .addFormDataPart("_csrf", ep.csrf).addFormDataPart("code", code).build()
        val req = Request.Builder().url(url).post(body).header("Accept", "application/json").header("Cache-Control", "no-store").build()
        val text = Api.client.newCall(req).execute().use { r ->
            if (r.priorResponse != null || r.code == 401 || r.code == 403) throw ApiException("登录状态或权限已变化，请重新登录")
            r.body?.string() ?: ""
        }
        if (!text.trimStart().startsWith("{")) throw ApiException("服务暂不可用，请稍后重试")
        pickedStock(text)
    }

    /** 传一张图片，返回图片编号。网站只收 jpeg/png/webp、5MB 以内（App 先在 [ChatTab] 里转好） */
    suspend fun uploadImage(ep: ChatEndpoints, bytes: ByteArray, fileName: String, mime: String, ctx: android.content.Context? = null,
                            client: okhttp3.OkHttpClient = ChatSend.noRedirect): String {
        val url = ep.upload ?: "${Api.BASE}/online_chat_upload"
        val fields = listOf("_csrf" to ep.csrf)
        val file = ChatSend.FilePart("image", fileName, mime, bytes)
        fun idOf(j: JSONObject) = j.optJSONObject("image")?.optString("id")?.ifBlank { null } ?: throw ApiException("图片上传后没拿到编号")
        val first = try {
            withContext(Dispatchers.IO) { ChatSend.post(client, url, fields, file, "图片上传") }
        } catch (e: ChatSend.SendError) { Diag.log("聊天室传图：${e.message}"); throw e }
        Diag.log("聊天室传图（${Uploads.sizeText(bytes.size.toLong())}，$mime） " + ChatSend.describe(first))
        val err = try { return idOf(ChatSend.classify(first, "图片上传")) } catch (e: ChatSend.SendError) { e }
        Diag.log("聊天室传图失败（${err.kind}）：${err.message}")
        if (!err.retryInWeb || ctx == null) throw err
        val second = try { ChatSend.webPost(ctx, url, fields, file, "图片上传") } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException && e !is kotlinx.coroutines.TimeoutCancellationException) throw e
            Diag.log("聊天室传图 [WebView]：${e.message}")
            throw ChatSend.SendError(err.kind, "${err.message}；改用内置网页再传也失败：${e.message ?: "超时"}")
        }
        Diag.log("聊天室传图 " + ChatSend.describe(second))
        return try { idOf(ChatSend.classify(second, "图片上传")) } catch (e: ChatSend.SendError) {
            Diag.log("聊天室传图 [WebView] 失败（${e.kind}）：${e.message}")
            throw if (e.kind == ChatSend.Kind.LOGIN || e.kind == ChatSend.Kind.REJECTED) e
            else ChatSend.SendError(err.kind, "${err.message}；改用内置网页再传也失败：${e.message}")
        }
    }
}
