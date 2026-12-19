package com.gushiin.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gushiin.app.data.Api
import com.gushiin.app.data.MarketSentiment

/** plugins.css 里 market-sentiment-card 的颜色 */
private val MsUp = Color(0xFFFB4B42)
private val MsDown = Color(0xFF2FD05F)
private val MsMid = Color(0xFFFF9F0A)
private val MsFlatBar = Color(0xFF636366)
private val MsGray = Color(0xFF9A9AA0)
private val MsNote = Color(0xFFFF7A1A)
private val MsAccent = Color(0xFF3D7DFF)

@Composable
private fun toneColor(t: Int?, fallback: Color): Color = when (t) {
    1 -> MsUp; -1 -> MsDown; 2 -> MsMid; 0 -> MaterialTheme.colorScheme.onSurfaceVariant; else -> fallback
}

/** 行情页的「涨跌统计」「市场量能」「涨停表现」，照网站侧栏 market-sentiment-card 还原 */
@Composable
fun MarketSentimentCard(reload: Int) {
    val cs = MaterialTheme.colorScheme
    var card by remember { mutableStateOf<MarketSentiment.Card?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(reload) {
        loading = true; err = null
        attempt { Api.marketSentiment() }.onSuccess { card = it }.onFailure { err = it.userMessage() }
        loading = false
    }
    Card(colors = CardDefaults.cardColors(containerColor = cs.surface)) {
        Column(Modifier.padding(14.dp)) {
            val c = card
            if (c == null) {
                MsHead("涨跌统计", null, null)
                Text(if (loading) "加载中…" else (err ?: "暂无数据"), Modifier.padding(top = 8.dp), color = cs.onSurfaceVariant, fontSize = 14.sp)
                return@Column
            }
            MsHead(c.title, c.mood, null)
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                c.limitUp?.let { Text(it, color = MsUp, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                c.limitDown?.let { Text(it, color = MsDown, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
            }
            if (c.dist.isNotEmpty()) MsDistribution(c.dist)
            c.split?.let { (u, f, d) ->
                Row(Modifier.fillMaxWidth().padding(top = 14.dp).height(10.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    if (u > 0f) Box(Modifier.weight(u).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(MsUp))
                    if (f > 0f) Box(Modifier.weight(f).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(MsGray))
                    if (d > 0f) Box(Modifier.weight(d).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(MsDown))
                }
            }
            if (c.upTotal != null || c.downTotal != null) Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(c.upTotal ?: "", color = MsUp, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text(c.downTotal ?: "", color = MsDown, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
            c.capacity?.let { MsDivider(); MsCapacityBlock(it) }
            c.limit?.let { MsDivider(); MsLimitBlock(it) }
            c.foot?.let { Text(it, Modifier.fillMaxWidth().padding(top = 10.dp), fontSize = 10.sp, color = cs.outline, textAlign = androidx.compose.ui.text.style.TextAlign.End) }
        }
    }
}

@Composable
private fun MsHead(title: String, note: String?, date: String?) {
    val cs = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Box(Modifier.size(4.dp, 13.dp).clip(RoundedCornerShape(2.dp)).background(MsAccent))
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = cs.onSurface)
        if (note != null) Text(note, color = MsNote, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (date != null) { Spacer(Modifier.weight(1f)); Text(date, fontSize = 12.sp, color = cs.outline, maxLines = 1) }
    }
}

@Composable
private fun MsDivider() {
    Box(Modifier.padding(vertical = 14.dp).fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
}

/** 网页 .ms-dist-band：柱高就是服务器给的 --bar-height（px），偶数位的区间名不显示 */
@Composable
private fun MsDistribution(items: List<MarketSentiment.Dist>) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.padding(top = 12.dp).fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().height(90.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
            items.forEach { d ->
                val col = when (d.tone) { 1 -> MsUp; 0 -> MsFlatBar; else -> MsDown }
                Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                    Text("${d.count}", fontSize = 9.sp, lineHeight = 9.sp, maxLines = 1, softWrap = false,
                        color = when (d.tone) { 1 -> MsUp; -1 -> MsDown; else -> cs.onSurfaceVariant })
                    Spacer(Modifier.height(5.dp))
                    Box(Modifier.fillMaxWidth(0.72f).height(maxOf(2f, d.barPx).dp).clip(RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp)).background(col))
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(cs.outlineVariant))
        Row(Modifier.fillMaxWidth().padding(top = 5.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            items.forEachIndexed { i, d ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    if (i % 2 == 0) Text(d.label, fontSize = 9.sp, lineHeight = 9.sp, maxLines = 1, softWrap = false, color = cs.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun MsCapacityBlock(cap: MarketSentiment.Capacity) {
    val cs = MaterialTheme.colorScheme
    val tone = toneColor(cap.tone, cs.onSurface)
    MsHead("市场量能", null, cap.date)
    Column(Modifier.padding(top = 12.dp).fillMaxWidth().border(1.dp, cs.outlineVariant, RoundedCornerShape(9.dp)).padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(cap.label, fontSize = 12.sp, color = cs.onSurfaceVariant)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.End), verticalAlignment = Alignment.Bottom) {
            Text(cap.main, color = tone, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            cap.extra?.let { Text(it, color = tone, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
        }
    }
    if (cap.line.size >= 2) MsCapacityChart(cap, tone)
    if (cap.axis.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        cap.axis.forEach { Text(it, fontSize = 10.sp, color = cs.outline) }
    }
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        val names = cap.legend.ifEmpty { listOf("今日量能", "昨日总能量") }
        Box(Modifier.size(9.dp).clip(RoundedCornerShape(2.dp)).background(if (cap.tone == 1) MsUp else if (cap.tone == -1) MsDown else MsGray))
        Text(names.getOrElse(0) { "今日量能" }, Modifier.padding(start = 4.dp), fontSize = 11.sp, color = cs.onSurfaceVariant)
        Box(Modifier.padding(start = 10.dp).size(9.dp).clip(RoundedCornerShape(2.dp)).background(MsGray))
        Text(names.getOrElse(1) { "昨日总能量" }, Modifier.padding(start = 4.dp), fontSize = 11.sp, color = cs.onSurfaceVariant)
    }
}

/**
 * 网页 svg.ms-chart（viewBox 0 0 300 100，宽度铺满、高度按比例）：今日量能折线，折线和昨日虚线之间填色，
 * 虚线上方红、下方绿（透明度 0.16）。按住显示竖线和「时间 / 预测量能 / 描述」，和网页鼠标悬停一样。
 */
@Composable
private fun MsCapacityChart(cap: MarketSentiment.Capacity, tone: Color) {
    val cs = MaterialTheme.colorScheme
    var box by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    var touchX by remember { mutableStateOf<Float?>(null) }
    val density = LocalDensity.current
    Box(Modifier.padding(top = 10.dp).fillMaxWidth().aspectRatio(3f).onSizeChanged { box = it }
        .pointerInput(cap) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                touchX = down.position.x
                while (true) {
                    val e = awaitPointerEvent()
                    val ch = e.changes.firstOrNull() ?: break
                    if (!ch.pressed) break
                    touchX = ch.position.x
                }
                touchX = null
            }
        }) {
        val lineColor = if (cap.tone == 1) MsUp else MsDown
        Canvas(Modifier.fillMaxSize()) {
            val sx = size.width / 300f; val sy = size.height / 100f
            fun p(x: Float, y: Float) = Offset(x * sx, y * sy)
            val line = cap.line
            val ref = cap.refY
            if (ref != null) {
                val area = Path().apply {
                    moveTo(p(line.first().first, ref).x, p(0f, ref).y)
                    line.forEach { (x, y) -> lineTo(p(x, y).x, p(x, y).y) }
                    lineTo(p(line.last().first, ref).x, p(0f, ref).y); close()
                }
                clipRect(bottom = ref * sy) { drawPath(area, MsUp.copy(alpha = 0.16f)) }
                clipRect(top = ref * sy) { drawPath(area, MsDown.copy(alpha = 0.16f)) }
                drawLine(MsGray, p(3f, ref), p(297f, ref), strokeWidth = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
            }
            val path = Path().apply { line.forEachIndexed { i, (x, y) -> val o = p(x, y); if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y) } }
            drawPath(path, lineColor, style = Stroke(width = 1.dp.toPx()))
            touchX?.let { tx ->
                val i = MarketSentiment.pointAt(cap.points, tx / box.width)
                if (i >= 0) {
                    val xr = cap.points[i].xr ?: (i.toFloat() / maxOf(1, cap.points.size - 1))
                    val x = size.width * xr
                    drawLine(cs.outlineVariant, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.dp.toPx())
                }
            }
        }
        if (ref(cap) != null && cap.refLabel != null) {
            val topPx = box.height.toFloat() * (cap.refY!! / 100f)
            Text(cap.refLabel, Modifier.align(Alignment.TopEnd).offset { IntOffset(-with(density) { 4.dp.roundToPx() }, (topPx - with(density) { 15.dp.toPx() }).toInt()) },
                fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurfaceVariant, maxLines = 1)
        }
        val tx = touchX
        val idx = if (tx != null && box.width > 0) MarketSentiment.pointAt(cap.points, tx / box.width) else -1
        if (idx >= 0) {
            val pt = cap.points[idx]
            val xr = pt.xr ?: (idx.toFloat() / maxOf(1, cap.points.size - 1))
            val px = box.width.toFloat() * xr
            val tipW = with(density) { 150.dp.toPx() }.toFloat()
            val left = if (px + 8f + tipW > box.width.toFloat()) maxOf(0f, px - tipW - 8f) else px + 8f
            Surface(Modifier.offset { IntOffset(left.toInt(), 0) }, shape = RoundedCornerShape(6.dp), color = cs.surfaceContainerHigh,
                border = androidx.compose.foundation.BorderStroke(1.dp, cs.outlineVariant), shadowElevation = 3.dp) {
                Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                    Text(pt.time, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Text("预测量能", fontSize = 11.sp, color = cs.onSurfaceVariant)
                    Text(MarketSentiment.detailOf(pt), fontSize = 11.sp, fontWeight = FontWeight.Bold,
                        color = if (pt.ratio > 0) MsUp else if (pt.ratio < 0) MsDown else cs.onSurface)
                }
            }
        }
    }
}

private fun ref(cap: MarketSentiment.Capacity) = cap.refY

@Composable
private fun MsLimitBlock(l: MarketSentiment.Limit) {
    val cs = MaterialTheme.colorScheme
    val line = cs.outlineVariant
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Box(Modifier.size(4.dp, 13.dp).clip(RoundedCornerShape(2.dp)).background(MsAccent))
        Text(l.title, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        l.date?.let { Text(it, fontSize = 12.sp, color = cs.outline, maxLines = 1) }
        l.theme?.let { Text(it, color = MsNote, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)) }
    }
    Column(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).border(1.dp, line, RoundedCornerShape(10.dp))) {
        if (l.top.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                l.top.forEachIndexed { i, m ->
                    if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(line))
                    Column(Modifier.weight(1f).heightIn(min = 46.dp).padding(vertical = 6.dp, horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) {
                        Text(m.label, fontSize = 11.sp, color = cs.onSurfaceVariant, maxLines = 1)
                        Text(m.value, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = toneColor(m.tone, cs.onSurface), maxLines = 1)
                    }
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(line))
        }
        if (l.rates.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                Box(Modifier.weight(1f).heightIn(min = 46.dp).padding(start = 10.dp), contentAlignment = Alignment.CenterStart) {
                    Text(l.rateLabel, fontSize = 12.sp, color = cs.onSurfaceVariant)
                }
                l.rates.forEach { r ->
                    Box(Modifier.width(1.dp).fillMaxHeight().background(line))
                    Box(Modifier.weight(1f).heightIn(min = 46.dp).padding(4.dp), contentAlignment = Alignment.Center) {
                        Text(r.value + (r.level?.let { " $it" } ?: ""), fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold, color = toneColor(r.tone, cs.onSurface))
                    }
                }
            }
            if (l.extra.isNotEmpty()) Box(Modifier.fillMaxWidth().height(1.dp).background(line))
        }
        l.extra.forEachIndexed { i, m ->
            if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(line))
            Row(Modifier.fillMaxWidth().heightIn(min = 42.dp).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(m.label, Modifier.weight(1f), fontSize = 11.sp, color = cs.onSurfaceVariant)
                Text(buildAnnotatedString {
                    withStyle(SpanStyle(color = toneColor(m.tone, cs.onSurface), fontWeight = FontWeight.Bold, fontSize = 13.sp)) { append(m.value) }
                    m.level?.let { withStyle(SpanStyle(color = toneColor(m.levelTone, cs.onSurface), fontWeight = FontWeight.Medium, fontSize = 12.sp)) { append(it) } }
                })
            }
        }
    }
}
