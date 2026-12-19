package com.gushiin.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.unit.em
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import coil.compose.AsyncImage
import coil.compose.SubcomposeAsyncImage
import com.gushiin.app.data.Block
import com.gushiin.app.data.Span

private val avatarPalette = listOf(0xFFE57373, 0xFFF06292, 0xFFBA68C8, 0xFF9575CD, 0xFF7986CB, 0xFF64B5F6, 0xFF4FC3F7,
    0xFF4DB6AC, 0xFF81C784, 0xFFAED581, 0xFFFFB74D, 0xFFFF8A65, 0xFFA1887F, 0xFF90A4AE)

/** 用户名首字的彩色圆形占位，颜色由用户名决定，同一个人每次都一样 */
@Composable
fun InitialAvatar(name: String, size: Int, modifier: Modifier = Modifier) {
    val c = Color(avatarPalette[(name.hashCode() and 0x7fffffff) % avatarPalette.size])
    Box(modifier.size(size.dp).clip(CircleShape).background(c), contentAlignment = Alignment.Center) {
        Text(name.trim().take(1).uppercase().ifEmpty { "?" }, color = Color.White, fontSize = (size / 2.3).sp, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * 头像：网站头像有两种，上传的 /app/upload/avatar_upload/..jpg 和默认生成的 /nb_avatar_avatar/<uid>（SVG）。
 * 先显示首字占位，图片加载成功再盖上去；地址为空或加载失败就一直是首字占位。
 */
@Composable
fun Avatar(url: String?, name: String, size: Int = 36, onClick: (() -> Unit)? = null) {
    val m = Modifier.size(size.dp).clip(CircleShape).let { if (onClick != null) it.clickable(onClick = onClick) else it }
    Box(m) {
        InitialAvatar(name, size)
        if (!url.isNullOrBlank()) {
            var failed by remember(url) { mutableStateOf(false) }
            if (!failed) AsyncImage(model = url, contentDescription = name, contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(), onError = { failed = true })
        }
    }
}

const val EMOJI_KEY = "emoji:"

@Composable
fun annotated(spans: List<Span>): AnnotatedString {
    val link = MaterialTheme.colorScheme.primary
    val codeBg = MaterialTheme.colorScheme.surfaceVariant
    // 2.1.19：普通文字里的股票代码、名称显示成链接（链接、行内代码里的不动）
    val stocks = remember(spans) { spans.map { if (it.link == null && !it.code) com.gushiin.app.data.StockLinks.find(it.text) else emptyList() } }
    return buildAnnotatedString {
        for ((si, s) in spans.withIndex()) {
            val st = SpanStyle(
                fontWeight = if (s.bold) FontWeight.SemiBold else null,
                fontStyle = if (s.italic) FontStyle.Italic else null,
                textDecoration = if (s.strike) TextDecoration.LineThrough else null,
                fontFamily = if (s.code) FontFamily.Monospace else null,
                background = if (s.code) codeBg else Color.Unspecified,
                color = if (s.link != null) link else Color.Unspecified,
            )
            val hits = stocks.getOrNull(si).orEmpty()
            if (hits.isNotEmpty()) {
                withStyle(st) { appendStocks(s.text, hits, SpanStyle(color = link)) }
                continue
            }
            if (s.link != null) pushStringAnnotation("URL", s.link)
            // 2.2.1：网站表情排在文字同一行（RichText 给每个表情地址一张行内小图）
            if (s.emoji != null) appendInlineContent(EMOJI_KEY + s.emoji, s.text.ifEmpty { "[表情]" })
            else withStyle(st) { append(s.text) }
            if (s.link != null) pop()
        }
    }
}

/** 把一段文字接上去，其中认出来的股票做成「URL」链接（点了由 Nav.open → Router 打开个股页） */
fun AnnotatedString.Builder.appendStocks(text: String, hits: List<com.gushiin.app.data.StockLinks.Hit>, linkStyle: SpanStyle) {
    var i = 0
    for (h in hits) {
        if (h.start < i || h.end > text.length) continue
        append(text.substring(i, h.start))
        pushStringAnnotation("URL", com.gushiin.app.data.StockLinks.url(h.code, h.name))
        withStyle(linkStyle) { append(text.substring(h.start, h.end)) }
        pop()
        i = h.end
    }
    append(text.substring(i))
}

@Composable
fun RichText(spans: List<Span>, style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodyLarge.copy(lineHeight = 26.sp)) {
    val ctx = LocalContext.current
    val text = annotated(spans)
    // 2.2.1：网站表情：网页 --dream-emoji-size 是 40px，这里按 1.75 倍字号的方块画在行内
    val inline = remember(spans) {
        spans.mapNotNull { it.emoji }.distinct().associate { u ->
            (EMOJI_KEY + u) to androidx.compose.foundation.text.InlineTextContent(
                androidx.compose.ui.text.Placeholder(1.75.em, 1.75.em, androidx.compose.ui.text.PlaceholderVerticalAlign.TextCenter)
            ) { alt -> AsyncImage(model = u, contentDescription = alt, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
        }
    }
    LinkText(text, style = style.copy(color = MaterialTheme.colorScheme.onSurface), inlineContent = inline) { Nav.open(ctx, it) }
}

@Composable
fun BlocksView(blocks: List<Block>, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (b in blocks) BlockView(b)
    }
}

@Composable
private fun BlockView(b: Block) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    when (b) {
        is Block.Para -> RichText(b.spans)
        is Block.Heading -> RichText(b.spans, when (b.level) {
            1 -> MaterialTheme.typography.titleLarge
            2 -> MaterialTheme.typography.titleMedium.copy(fontSize = 19.sp)
            else -> MaterialTheme.typography.titleMedium
        }.copy(fontWeight = FontWeight.Bold))
        is Block.Image -> SubcomposeAsyncImage(
            model = b.url, contentDescription = b.alt, contentScale = ContentScale.FillWidth,
            loading = { Box(Modifier.fillMaxWidth().height(160.dp).background(cs.surfaceVariant)) },
            error = { Text("[图片加载失败] ${b.alt ?: ""}", color = cs.onSurfaceVariant, fontSize = 13.sp) },
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                .clickable { if (b.link != null && !b.link.matches(Regex(".*\\.(png|jpe?g|gif|webp)(\\?.*)?$", RegexOption.IGNORE_CASE))) Nav.open(ctx, b.link) else Nav.push(Screen.Image(b.url)) },
        )
        is Block.Code -> Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(cs.surfaceVariant)
                .horizontalScroll(rememberScrollState()).padding(12.dp)
        ) { Text(b.text, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp, color = cs.onSurface) }
        is Block.Quote -> Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            Box(Modifier.width(3.dp).fillMaxHeight().background(cs.primary.copy(alpha = .5f)))
            Spacer(Modifier.width(10.dp))
            BlocksView(b.blocks, Modifier.weight(1f))
        }
        is Block.ListItem -> Row(Modifier.padding(start = (b.depth * 16).dp)) {
            Text(b.marker, Modifier.widthIn(min = 22.dp), style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 26.sp), color = cs.onSurfaceVariant)
            BlocksView(b.blocks, Modifier.weight(1f))
        }
        is Block.Table -> Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            Column(Modifier.border(1.dp, cs.outlineVariant, RoundedCornerShape(6.dp))) {
                b.rows.forEachIndexed { i, row ->
                    Row(Modifier.background(if (i == 0) cs.surfaceVariant else Color.Transparent)) {
                        row.forEach { c -> Text(c, Modifier.widthIn(min = 72.dp, max = 220.dp).padding(8.dp), fontSize = 13.sp, fontWeight = if (i == 0) FontWeight.SemiBold else null) }
                    }
                    if (i < b.rows.size - 1) HorizontalDivider(color = cs.outlineVariant)
                }
            }
        }
        Block.Rule -> HorizontalDivider(color = cs.outlineVariant)
        is Block.Hide -> HideCard(b)
        is Block.RedPacket -> RedPacketCard(LocalRedPacketOverride.current[b.id] ?: b)
        is Block.StockEmbed -> StockEmbedCard(b)
    }
}

/** 2.2：发帖插入的股票（span.qe-card），和聊天室一样画成行情卡片，点一下打开个股页（分时、日线都在里面） */
@Composable
private fun StockEmbedCard(b: Block.StockEmbed) {
    val cs = MaterialTheme.colorScheme
    var q by remember(b.code) { mutableStateOf(com.gushiin.app.data.StockQuotes.cached(b.code)) }
    var loaded by remember(b.code) { mutableStateOf(q != null) }
    androidx.compose.runtime.LaunchedEffect(b.code) { q = com.gushiin.app.data.StockQuotes.get(listOf(b.code))[b.code]; loaded = true }
    val period = if (b.day) "日线" else "分时"
    Column {
        val s = q
        if (s != null) ChatStockCard(s, cs.onSurface)
        else Column(Modifier.padding(top = 6.dp).widthIn(min = 180.dp).clip(RoundedCornerShape(8.dp)).background(cs.onSurface.copy(alpha = .08f))
            .clickable { Nav.push(Screen.Stock(b.code)) }
            .semantics { this.contentDescription = "查看 ${b.code} 行情" }
            .padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(b.code, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = cs.onSurface)
            Text(if (loaded) "暂时没取到行情" else "正在获取行情…", fontSize = 12.sp, color = cs.onSurface.copy(alpha = .6f))
        }
        Text("$period · 查看完整行情", fontSize = 12.sp, color = cs.primary,
            modifier = Modifier.padding(top = 2.dp).clickable { Nav.push(Screen.Stock(s?.code ?: b.code, s?.name)) }.padding(vertical = 4.dp))
    }
}


/** 2.1.20：帖子页提供，点红包卡片时调用；别的页面没有就只显示卡片 */
val LocalRedPacket = androidx.compose.runtime.staticCompositionLocalOf<((Block.RedPacket) -> Unit)?> { null }
/** 拆过以后在本地更新卡片（不用整页刷新） */
val LocalRedPacketOverride = androidx.compose.runtime.compositionLocalOf<Map<String, Block.RedPacket>> { emptyMap() }

/** 红包卡片，样式照网站 .pg-card：红底、标题、副标题、总积分、领取进度 */
@Composable
fun RedPacketCard(b: Block.RedPacket) {
    val onTap = LocalRedPacket.current
    val live = b.state == "open"
    val bg = if (live) Color(0xFFE5483B) else Color(0xFFB9837E)
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(bg)
        .clickable(enabled = onTap != null) { onTap?.invoke(b) }
        .androidxSemantics("红包：${b.title}，${b.sub}").padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFFFFD27A)), contentAlignment = Alignment.Center) {
            Text(if (live) "拆" else "红", color = Color(0xFFB3261E), fontWeight = FontWeight.Bold, fontSize = 18.sp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(b.title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            // 2.1.22：照网页，领过的显示「你已领取该红包，可查看领取明细」和「恭喜你拆到 N 积分」
            val sub = b.sub.ifEmpty { if (b.gotAmount != null) "你已领取该红包" else if (live) (if (b.replyOnly) "回帖后自动到账" else "点击拆开") else "" }
            if (sub.isNotEmpty()) Text(sub, color = Color.White.copy(alpha = .9f), fontSize = 13.sp)
            b.gotAmount?.let { Text("恭喜你拆到 ${it.removeSuffix("积分").trim()} 积分", color = Color(0xFFFFE08A), fontWeight = FontWeight.SemiBold, fontSize = 13.sp) }
            if (b.status.isNotEmpty()) Text(b.status, color = Color.White.copy(alpha = .8f), fontSize = 12.sp)
        }
        if (b.total.isNotEmpty()) Column(horizontalAlignment = Alignment.End) {
            Text(b.total, color = Color(0xFFFFE08A), fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("积分", color = Color.White.copy(alpha = .85f), fontSize = 11.sp)
        }
    }
}

private fun Modifier.androidxSemantics(desc: String) = this.then(Modifier.semantics { contentDescription = desc })

/** 2.1.19：帖子页提供，点「支付积分查看」时调用（弹确认框、提交、刷新这一楼）。别的页面没有就不显示支付按钮 */
val LocalHidePay = androidx.compose.runtime.staticCompositionLocalOf<((Block.Hide) -> Unit)?> { null }
/** 正在提交支付的那一块（按钮转圈、不能重复点） */
val LocalHidePaying = androidx.compose.runtime.compositionLocalOf<Block.Hide?> { null }

/** 隐藏内容（网站 e_hide）：没解锁时显示价格、网站的说明和「支付 N 积分查看」；解锁了显示里面的正文 */
@Composable
fun HideCard(b: Block.Hide) {
    val cs = MaterialTheme.colorScheme
    val onPay = LocalHidePay.current
    val paying = LocalHidePaying.current === b
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).border(1.dp, cs.outlineVariant, RoundedCornerShape(10.dp))
        .background(cs.surfaceVariant.copy(alpha = .35f)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Icon(if (b.unlocked) androidx.compose.material.icons.Icons.Filled.LockOpen else androidx.compose.material.icons.Icons.Filled.Lock,
                null, Modifier.size(16.dp), tint = if (b.unlocked) cs.primary else cs.onSurfaceVariant)
            Spacer(Modifier.width(6.dp))
            Text(b.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
            val meta = if (b.unlocked) "已解锁" else b.price?.let { "需 $it 积分" }
            if (meta != null) Text(meta, fontSize = 12.sp, color = if (b.unlocked) cs.primary else Color(0xFFE08A00), fontWeight = FontWeight.Medium)
        }
        if (b.unlocked) {
            if (b.content.isNotEmpty()) BlocksView(b.content) else Text("（内容为空）", fontSize = 13.sp, color = cs.onSurfaceVariant)
            return@Column
        }
        b.tip?.let { Text(it, fontSize = 13.sp, color = cs.onSurfaceVariant) }
        val f = b.form
        when {
            f != null -> {
                val can = onPay != null && com.gushiin.app.data.HidePay.payable(b) && !paying
                androidx.compose.material3.Button(onClick = { onPay?.invoke(b) }, enabled = can) {
                    if (paying) { androidx.compose.material3.CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)) }
                    Text(if (paying) "正在支付…" else f.button)
                }
                if (onPay == null) Text("请在帖子页里支付", fontSize = 12.sp, color = cs.onSurfaceVariant)
            }
            b.loginUrl != null -> androidx.compose.material3.OutlinedButton(onClick = { Nav.push(Screen.Login) }) { Text("登录后查看") }
        }
        b.note?.let { Text(it, fontSize = 12.sp, color = if (Regex("不足|不够|失败|错误|无法|不能").containsMatchIn(it)) cs.error else cs.onSurfaceVariant) }
    }
}
