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
import androidx.compose.material.icons.filled.AttachFile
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
import kotlinx.coroutines.launch
import androidx.compose.ui.text.drawText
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
        is Block.Attachment -> AttachmentCard(b)
    }
}

/**
 * 2.2.3：正文里的附件卡片（a[href^=/attachment]）。文件名、大小（网页没写时用 HEAD 问网站）、下载次数（网页写了才有）。
 * 点了直接在 App 里下载到「下载/牛来股市」。主楼下面的「下载资源」框（积分购买）由 TopicScreen 的 DownloadBoxCard 画。
 */
@Composable
fun AttachmentCard(b: Block.Attachment) {
    val cs = MaterialTheme.colorScheme
    var size by remember(b.url) { mutableStateOf(b.size) }
    if (size == null && b.url != null) androidx.compose.runtime.LaunchedEffect(b.url) {
        com.gushiin.app.data.Download.headSize(b.url)?.let { size = com.gushiin.app.data.Download.sizeText(it) }
    }
    val name = b.fileName ?: b.title
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).border(1.dp, cs.outlineVariant, RoundedCornerShape(10.dp))
        .background(cs.surfaceVariant.copy(alpha = .35f)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.AttachFile, null, Modifier.size(18.dp), tint = cs.primary)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                val meta = listOfNotNull(size, b.count).joinToString(" · ")
                if (meta.isNotEmpty()) Text(meta, fontSize = 12.sp, color = cs.onSurfaceVariant, maxLines = 1)
            }
            Spacer(Modifier.width(6.dp))
            Text("免费", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = cs.primary)
        }
        if (b.url != null) Row(verticalAlignment = Alignment.Top) {
            AttachmentSaveButton(b.url, b.fileName ?: b.title, "下载")
            Spacer(Modifier.width(8.dp))
            // 2.2.4：复制附件链接
            val ctxCopy = LocalContext.current
            androidx.compose.material3.OutlinedButton(onClick = { copyText(ctxCopy, com.gushiin.app.data.UploadLinks.abs(b.url)) }) { Text("复制链接") }
        }
    }
}

/** 2.2.3：在 App 里下载附件到「下载/牛来股市」，并写出保存位置；失败时原样显示原因。「下载资源」框的「立即下载」也用它 */
@Composable
fun AttachmentSaveButton(url: String, fallbackName: String?, label: String) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var busy by remember(url) { mutableStateOf(false) }
    var result by remember(url) { mutableStateOf<com.gushiin.app.data.Download.Saved?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        androidx.compose.material3.FilledTonalButton(enabled = !busy, onClick = {
            busy = true
            scope.launch {
                try {
                    val r = com.gushiin.app.data.Download.save(ctx, url, fallbackName, Parser0.referer())
                    result = r
                    if (r.ok) android.widget.Toast.makeText(ctx, "已保存到 ${r.where}", android.widget.Toast.LENGTH_LONG).show()
                } finally { busy = false }
            }
        }) {
            if (busy) { androidx.compose.material3.CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)) }
            Text(if (busy) "正在下载…" else label)
        }
        result?.let { r ->
            if (r.ok) Text("已保存到 ${r.where}", fontSize = 12.sp, color = cs.primary)
            else androidx.compose.foundation.text.selection.SelectionContainer { Text(r.error ?: "下载失败", fontSize = 12.sp, color = cs.error) }
        }
    }
}

private object Parser0 { fun referer() = com.gushiin.app.data.Api.BASE + "/" }

/** 2.2：发帖插入的股票（span.qe-card），和聊天室一样画成行情卡片，点一下打开个股页（分时、日线都在里面） */
@Composable
private fun StockEmbedCard(b: Block.StockEmbed) {
    val cs = MaterialTheme.colorScheme
    var q by remember(b.code) { mutableStateOf(com.gushiin.app.data.StockQuotes.cached(b.code)) }
    var loaded by remember(b.code) { mutableStateOf(q != null) }
    androidx.compose.runtime.LaunchedEffect(b.code) { q = com.gushiin.app.data.StockQuotes.get(listOf(b.code))[b.code]; loaded = true }
    // 2.2.3：照网页 qe-card，在帖子里直接画分时 / 日 K 小图（数据也取自网页同一个 /quote_embed_data）
    var chart by remember(b.code, b.day) { mutableStateOf(com.gushiin.app.data.QuoteChart.cached(b.code, b.day)) }
    androidx.compose.runtime.LaunchedEffect(b.code, b.day) { chart = com.gushiin.app.data.QuoteChart.get(b.code, b.day) }
    val period = if (b.day) "日线" else "分时"
    // 点卡片、点图都在 App 里打开个股页，不跳外部浏览器
    val open = { Nav.push(Screen.Stock(q?.code ?: b.code, q?.name)) }
    Column(Modifier.fillMaxWidth()) {
        val s = q
        if (s != null) ChatStockCard(s, cs.onSurface)
        else Column(Modifier.padding(top = 6.dp).widthIn(min = 180.dp).clip(RoundedCornerShape(8.dp)).background(cs.onSurface.copy(alpha = .08f))
            .clickable { open() }
            .semantics { this.contentDescription = "查看 ${b.code} 行情" }
            .padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(b.code, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = cs.onSurface)
            Text(if (loaded) "暂时没取到行情" else "正在获取行情…", fontSize = 12.sp, color = cs.onSurface.copy(alpha = .6f))
        }
        val c = chart
        Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(if (b.day) 180.dp else 168.dp).clip(RoundedCornerShape(8.dp))
            .background(cs.onSurface.copy(alpha = .04f)).clickable { open() }
            .semantics { contentDescription = "${b.code} $period 小图，点开看完整行情" }, contentAlignment = Alignment.Center) {
            when (c) {
                is com.gushiin.app.data.QuoteChart.Result.Ok -> MiniQuoteChart(c.data, cs.onSurface)
                is com.gushiin.app.data.QuoteChart.Result.Fail -> Text(c.message, fontSize = 12.sp, color = cs.onSurface.copy(alpha = .6f))
                null -> Text("正在加载$period…", fontSize = 12.sp, color = cs.onSurface.copy(alpha = .6f))
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            val ok = c as? com.gushiin.app.data.QuoteChart.Result.Ok
            Text(listOfNotNull(period, ok?.data?.date).joinToString(" · "), fontSize = 11.sp, color = cs.onSurface.copy(alpha = .55f), modifier = Modifier.weight(1f))
            Text("查看完整行情", fontSize = 12.sp, color = cs.primary, modifier = Modifier.clickable { open() }.padding(vertical = 4.dp))
        }
    }
}

private val QeUp = Color(0xFFE8413A)
private val QeDown = Color(0xFF12A15C)
private val QeFlat = Color(0xFF8A8A8A)

/** 照网页 plugins.js drawMinute / drawDay：价格区 68%（日线 70%），下面成交量，右侧 48px 刻度，量按 90 分位封顶 */
@Composable
fun MiniQuoteChart(d: com.gushiin.app.data.QuoteChart.Data, ink: Color) {
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val sub = ink.copy(alpha = .6f)
    val line = ink.copy(alpha = .14f)
    val label = androidx.compose.ui.text.TextStyle(fontSize = 9.sp, color = sub)
    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
        val w = size.width; val h = size.height
        val dp1 = 1.dp.toPx()
        val left = 6 * dp1; val right = w - 48 * dp1; val top = 10 * dp1
        val priceBottom = h * (if (d.day) .70f else .68f)
        val volTop = priceBottom + 14 * dp1; val volBottom = h - 20 * dp1
        fun fmt(v: Double) = if (v >= 1000) String.format("%.0f", v) else String.format("%.2f", v)
        fun drawLabel(t: String, y: Float) {
            val r = measurer.measure(t, label)
            drawText(r, topLeft = androidx.compose.ui.geometry.Offset(right + 5 * dp1, (y - r.size.height / 2f).coerceIn(0f, h - r.size.height)))
        }
        fun grid(lo: Double, hi: Double, yOf: (Double) -> Float, avoid: Float?) {
            for (g in 0..3) {
                val p = lo + (hi - lo) * g / 3; val y = yOf(p)
                drawLine(line, androidx.compose.ui.geometry.Offset(left, y), androidx.compose.ui.geometry.Offset(right, y), dp1)
                if (avoid == null || kotlin.math.abs(avoid - y) >= 15 * dp1) drawLabel(fmt(p), y)
            }
        }
        if (!d.day) {
            val pts = d.points
            if (pts.isEmpty()) return@Canvas
            val prev = d.quote?.prevClose?.takeIf { it > 0 } ?: pts[0].price
            var lo = Double.MAX_VALUE; var hi = -Double.MAX_VALUE
            for (p in pts) { if (p.price > 0) { lo = minOf(lo, p.price); hi = maxOf(hi, p.price) }; p.avg?.let { if (it > 0) { lo = minOf(lo, it); hi = maxOf(hi, it) } } }
            lo = minOf(lo, prev); hi = maxOf(hi, prev)
            val (a, bb) = com.gushiin.app.data.QuoteChart.niceRange(lo, hi); val pad = (bb - a) * .08
            val l = a - pad; val hh = bb + pad
            fun x(i: Int) = if (pts.size <= 1) left else left + (right - left) * i / (pts.size - 1)
            fun y(p: Double) = (priceBottom - (p - l) / (hh - l) * (priceBottom - top)).toFloat()
            val yb = y(prev)
            grid(l, hh, ::y, yb)
            drawLine(ink.copy(alpha = .45f), androidx.compose.ui.geometry.Offset(left, yb), androidx.compose.ui.geometry.Offset(right, yb), dp1,
                pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(4 * dp1, 3 * dp1)))
            drawLabel(fmt(prev), yb)
            val last = pts.last().price
            val color = if (last > prev) QeUp else if (last < prev) QeDown else QeFlat
            val area = androidx.compose.ui.graphics.Path().apply {
                moveTo(x(0), priceBottom); pts.forEachIndexed { i, p -> lineTo(x(i), y(p.price)) }; lineTo(x(pts.size - 1), priceBottom); close()
            }
            val tint = if (last >= prev) QeUp else QeDown
            drawPath(area, androidx.compose.ui.graphics.Brush.verticalGradient(listOf(tint.copy(alpha = .22f), tint.copy(alpha = .02f)), top, priceBottom))
            val path = androidx.compose.ui.graphics.Path().apply { pts.forEachIndexed { i, p -> if (i == 0) moveTo(x(i), y(p.price)) else lineTo(x(i), y(p.price)) } }
            drawPath(path, color, style = androidx.compose.ui.graphics.drawscope.Stroke(1.4f * dp1))
            val avgPts = pts.withIndex().filter { (it.value.avg ?: 0.0) > 0 }
            if (avgPts.size > 1) {
                val ap = androidx.compose.ui.graphics.Path().apply { avgPts.forEachIndexed { k, iv -> if (k == 0) moveTo(x(iv.index), y(iv.value.avg!!)) else lineTo(x(iv.index), y(iv.value.avg!!)) } }
                drawPath(ap, Color(0xFFE0A100), style = androidx.compose.ui.graphics.drawscope.Stroke(1f * dp1))
            }
            val vs = com.gushiin.app.data.QuoteChart.volScale(pts.map { it.vol })
            val bw = maxOf(1f, (right - left) / maxOf(1, pts.size) * .7f)
            pts.forEachIndexed { i, p ->
                if (p.vol <= 0) return@forEachIndexed
                val bh = (minOf(p.vol, vs) / vs * (volBottom - volTop)).toFloat()
                val up = i == 0 || p.price >= pts[i - 1].price
                drawRect((if (up) QeUp else QeDown).copy(alpha = .5f), androidx.compose.ui.geometry.Offset(x(i) - bw / 2, volBottom - bh), androidx.compose.ui.geometry.Size(bw, bh))
            }
            val t0 = measurer.measure("09:30", label); drawText(t0, topLeft = androidx.compose.ui.geometry.Offset(left, volBottom + 4 * dp1))
            val t1 = measurer.measure("15:00", label); drawText(t1, topLeft = androidx.compose.ui.geometry.Offset(right - t1.size.width, volBottom + 4 * dp1))
        } else {
            val cs = d.candles
            if (cs.isEmpty()) return@Canvas
            val (a, bb) = com.gushiin.app.data.QuoteChart.niceRange(cs.minOf { it.low }, cs.maxOf { it.high }); val pad = (bb - a) * .06
            val l = a - pad; val hh = bb + pad
            val step = (right - left) / maxOf(1, cs.size)
            val bodyW = maxOf(1.4f * dp1 / 1.5f, minOf(11 * dp1, step * .62f))
            fun x(i: Int) = left + step * (i + .5f)
            fun y(p: Double) = (priceBottom - (p - l) / (hh - l) * (priceBottom - top)).toFloat()
            grid(l, hh, ::y, null)
            val vs = com.gushiin.app.data.QuoteChart.volScale(cs.map { it.vol })
            cs.forEachIndexed { i, c ->
                val col = if (c.close >= c.open) QeUp else QeDown
                if (c.vol > 0) {
                    val bh = (minOf(c.vol, vs) / vs * (volBottom - volTop)).toFloat()
                    drawRect(col.copy(alpha = .5f), androidx.compose.ui.geometry.Offset(x(i) - bodyW / 2, volBottom - bh), androidx.compose.ui.geometry.Size(bodyW, bh))
                }
                drawLine(col, androidx.compose.ui.geometry.Offset(x(i), y(c.high)), androidx.compose.ui.geometry.Offset(x(i), y(c.low)), dp1)
                val yo = y(c.open); val yc = y(c.close)
                drawRect(col, androidx.compose.ui.geometry.Offset(x(i) - bodyW / 2, minOf(yo, yc)), androidx.compose.ui.geometry.Size(bodyW, maxOf(dp1, kotlin.math.abs(yc - yo))))
            }
            // 均线：照网页 MA5 #3f8cff、MA10 #b06bd6
            val closes = cs.map { it.close }
            for ((n, col) in listOf(5 to Color(0xFF3F8CFF), 10 to Color(0xFFB06BD6))) {
                val ma = com.gushiin.app.data.QuoteChart.movingAverage(closes, n)
                if (cs.size < n) continue
                val mp = androidx.compose.ui.graphics.Path(); var started = false
                ma.forEachIndexed { i, v -> if (v != null) { if (!started) { mp.moveTo(x(i), y(v)); started = true } else mp.lineTo(x(i), y(v)) } }
                drawPath(mp, col, style = androidx.compose.ui.graphics.drawscope.Stroke(dp1))
            }
            val t0 = measurer.measure(cs.first().date.drop(5), label); drawText(t0, topLeft = androidx.compose.ui.geometry.Offset(left, volBottom + 4 * dp1))
            val t1 = measurer.measure(cs.last().date.drop(5), label); drawText(t1, topLeft = androidx.compose.ui.geometry.Offset(right - t1.size.width, volBottom + 4 * dp1))
        }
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
