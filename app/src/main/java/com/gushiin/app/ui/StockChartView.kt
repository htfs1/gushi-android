package com.gushiin.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gushiin.app.R
import com.gushiin.app.chart.*
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/*
 * 量化选股个股页的「分时」「日线」两张图。画法在 chart 包里，和网页 chart-native-*.js 逐行对应；
 * 这里只管切换、双指缩放、拖动和长按十字光标。
 */

private var markerCache: Map<Marker, Bitmap>? = null

@Composable
private fun markerImages(): Map<Marker, Bitmap> {
    val ctx = LocalContext.current
    return remember {
        markerCache ?: runCatching {
            mapOf(
                Marker.FLAG to BitmapFactory.decodeResource(ctx.resources, R.drawable.chart_flag),
                Marker.STRONG_START to BitmapFactory.decodeResource(ctx.resources, R.drawable.chart_strong_start),
            ).filterValues { it != null }
        }.getOrDefault(emptyMap()).also { markerCache = it }
    }
}

/** 网页两个视图：分时、日线，打开默认分时 */
enum class ChartView(val label: String) { MINUTE("分时"), DAILY("日线") }

@Composable
fun StockCharts(daily: Loadable<*>, dailyData: DailyData?, minute: Loadable<MinuteData>) {
    val cs = MaterialTheme.colorScheme
    var view by rememberSaveable { mutableStateOf(ChartView.MINUTE) }
    Column(Modifier.fillMaxWidth().background(cs.surface).padding(vertical = 8.dp)) {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            ChartView.entries.forEach { v ->
                FilterChip(selected = view == v, onClick = { view = v }, label = { Text(v.label) }, modifier = Modifier.padding(end = 8.dp))
            }
        }
        when (view) {
            ChartView.MINUTE -> {
                LaunchedEffect(minute) { if (minute.value == null && !minute.loading) minute.load() }
                val m = minute.value
                when {
                    m != null -> if (m.rows.isEmpty()) ChartMessage("今天还没有分时数据") else MinuteChart(m)
                    minute.error != null -> ChartMessage("分时加载失败：${minute.error}") { minute.load() }
                    else -> ChartMessage("正在加载分时…")
                }
            }
            ChartView.DAILY -> when {
                dailyData != null -> if (dailyData.rows.isEmpty()) ChartMessage("没有取到日线数据") else DailyChart(dailyData)
                daily.error != null -> ChartMessage("日线加载失败：${daily.error}") { daily.load() }
                else -> ChartMessage("正在加载日线…")
            }
        }
    }
}

@Composable
private fun ChartMessage(text: String, retry: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().height(200.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
        if (retry != null) TextButton(onClick = retry) { Text("重试") }
    }
}

@Composable
private fun HoverLine(text: String) {
    Text(text, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), fontSize = 11.sp, lineHeight = 15.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/**
 * 一套手势：长按出十字光标并跟手；点按在那一点放下或收起光标；两指缩放；横向拖动平移。
 * 竖向滑动不消费，交给外层页面滚动。
 */
private fun Modifier.chartGestures(
    key: Any,
    onCross: (Offset) -> Unit,
    onTap: (Offset) -> Unit,
    onPan: ((Float) -> Unit)? = null,
    onZoom: ((Float, Float) -> Unit)? = null,
) = pointerInput(key) {
    val slop = viewConfiguration.touchSlop
    val longPress = viewConfiguration.longPressTimeoutMillis
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        var mode = 0 // 0 未定 1 拖动 2 缩放 3 光标
        var acc = Offset.Zero
        var now = down.uptimeMillis
        var last = down.position
        while (true) {
            val ev = if (mode == 0) withTimeoutOrNull(max(1L, down.uptimeMillis + longPress - now)) { awaitPointerEvent() } else awaitPointerEvent()
            if (ev == null) { mode = 3; onCross(last); continue }
            now = ev.changes.maxOf { it.uptimeMillis }
            val pressed = ev.changes.filter { it.pressed }
            if (pressed.isEmpty()) { if (mode == 0) onTap(down.position); break }
            if (pressed.size >= 2 && mode != 3 && onZoom != null) {
                mode = 2
                val z = ev.calculateZoom(); val c = ev.calculateCentroid(useCurrent = true)
                if (z != 1f && c != Offset.Unspecified) onZoom(z, c.x)
                ev.changes.forEach { it.consume() }
                continue
            }
            val ch = pressed.first()
            last = ch.position
            when (mode) {
                0 -> {
                    acc += ch.positionChange()
                    if (acc.getDistance() > slop) {
                        if (abs(acc.x) > abs(acc.y) && onPan != null) { mode = 1; onPan(acc.x); ch.consume() } else if (abs(acc.x) > abs(acc.y)) { mode = 3; onCross(ch.position); ch.consume() } else break
                    }
                }
                1 -> { onPan?.invoke(ch.positionChange().x); ch.consume() }
                2 -> ch.consume()
                3 -> { onCross(ch.position); ch.consume() }
            }
        }
    }
}

@Composable
fun DailyChart(d: DailyData) {
    val dark = isDark()
    val images = markerImages()
    var vp by remember(d) { mutableStateOf(DailyViewport.initial(d.rows)) }
    var cross by remember(d) { mutableStateOf<Int?>(null) }   // 在可见段里的下标
    var crossY by remember(d) { mutableStateOf<Float?>(null) }
    var panRest by remember(d) { mutableFloatStateOf(0f) }
    val rows = remember(d, vp) { d.rows.subList(vp.start, vp.end + 1) }
    val hasCapital = remember(d) { d.rows.any { it.capital != null } }
    val shown = cross?.let { rows.getOrNull(it) } ?: rows.lastOrNull()
    if (shown != null) HoverLine(DailyRenderer.hoverText(shown))
    val density = LocalDensity.current.density
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val widthDp = maxWidth.value
        val layout = DailyLayout.of(widthDp, hasCapital)
        val plotW = layout.width - DailyRenderer.PAD_L - DailyRenderer.PAD_R
        Canvas(Modifier.width(layout.width.dp).height(layout.height.dp).chartGestures(d,
            onCross = { o -> cross = DailyRenderer.hoverIndex(o.x / density, layout.width, rows.size); crossY = o.y / density },
            onTap = { o -> cross = if (cross != null) null else DailyRenderer.hoverIndex(o.x / density, layout.width, rows.size); crossY = null },
            onPan = { dx ->
                val step = plotW / max(1, vp.count) * density
                panRest += dx
                val bars = (panRest / step).toInt()
                if (bars != 0) { panRest -= bars * step; vp = vp.pan(bars); cross = null }
            },
            onZoom = { z, cx -> vp = vp.zoom(z, (cx / density - DailyRenderer.PAD_L) / plotW); cross = null },
        )) {
            drawIntoCanvas { c ->
                val g = AndroidGfx(c.nativeCanvas, this.density, layout.width, layout.height, images)
                DailyRenderer.draw(g, d, rows, layout, dark)
                cross?.let { DailyRenderer.drawCrosshair(g, d, rows, layout, it, crossY, dark) }
                g.finish()
            }
        }
    }
    val cs = MaterialTheme.colorScheme
    Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("${rows.firstOrNull()?.date ?: ""} ~ ${rows.lastOrNull()?.date ?: ""} · ${rows.size} 根", fontSize = 11.sp, color = cs.outline)
        Spacer(Modifier.weight(1f))
        if (vp != DailyViewport.initial(d.rows)) TextButton(onClick = { vp = DailyViewport.initial(d.rows); cross = null }) { Text("还原", fontSize = 12.sp) }
    }
    Text("双指缩放、左右拖动，长按看十字光标", Modifier.padding(horizontal = 12.dp), fontSize = 11.sp, color = cs.outline)
}

@Composable
fun MinuteChart(m: MinuteData) {
    val dark = isDark()
    var cross by remember(m) { mutableStateOf<Int?>(null) }
    var crossY by remember(m) { mutableStateOf<Float?>(null) }
    val idx = cross ?: m.rows.lastIndex
    if (idx in m.rows.indices) HoverLine(MinuteRenderer.hoverText(m, idx))
    val density = LocalDensity.current.density
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val w = max(300f, maxWidth.value)
        Canvas(Modifier.width(w.dp).height(MinuteRenderer.HEIGHT.dp).chartGestures(m,
            onCross = { o -> cross = MinuteRenderer.hoverIndex(o.x / density, w, m); crossY = o.y / density },
            onTap = { o -> cross = if (cross != null) null else MinuteRenderer.hoverIndex(o.x / density, w, m); crossY = null },
        )) {
            drawIntoCanvas { c ->
                val g = AndroidGfx(c.nativeCanvas, this.density, w, MinuteRenderer.HEIGHT)
                MinuteRenderer.draw(g, m, w, dark)
                cross?.let { if (it >= 0) MinuteRenderer.drawCrosshair(g, m, w, it, crossY, dark) }
                g.finish()
            }
        }
    }
    val cs = MaterialTheme.colorScheme
    Text("${m.date} · 长按看十字光标", Modifier.padding(horizontal = 12.dp), fontSize = 11.sp, color = cs.outline)
}
