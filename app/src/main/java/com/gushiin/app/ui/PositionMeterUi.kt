package com.gushiin.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gushiin.app.data.Api
import com.gushiin.app.data.PositionMeter
import kotlinx.coroutines.delay

/** 仓位越低越谨慎：三成以内绿色，六成以内橙色，再往上红色（和行情红涨绿跌的读法一致） */
internal fun positionColor(pct: Int): Color = when {
    pct <= 30 -> Down
    pct <= 60 -> Color(0xFFF59E0B)
    else -> Up
}

/** 行情页的「仓位控制」卡片，照网站侧栏 position-meter-card：建议仓位、百分比、进度条、档位 · 交易日 */
@Composable
fun PositionMeterCard(reload: Int) {
    val cs = MaterialTheme.colorScheme
    var card by remember { mutableStateOf<PositionMeter.Card?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(reload, tick) {
        while (true) {
            attempt { Api.positionMeter() }.onSuccess { card = it; err = null }.onFailure { if (card == null) err = it.userMessage() }
            // 网页每 data-pm-gap 秒（600）轮询一次，App 照做
            delay(((card?.gapSec ?: 600).coerceIn(60, 3600)) * 1000L)
        }
    }
    Card(colors = CardDefaults.cardColors(containerColor = cs.surface)) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("仓位控制", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                card?.time?.let { Text(it, fontSize = 12.sp, color = cs.onSurfaceVariant) }
            }
            val c = card
            if (c == null) {
                Text(err ?: "加载中…", Modifier.padding(top = 8.dp), color = cs.onSurfaceVariant, fontSize = 14.sp)
                if (err != null) TextButton(onClick = { err = null; tick++ }) { Text("重试") }
                return@Column
            }
            val col = positionColor(c.pct)
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.Bottom) {
                Text("建议仓位", fontSize = 13.sp, color = cs.onSurfaceVariant)
                Spacer(Modifier.width(8.dp))
                Text(c.chenText, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = col)
                Spacer(Modifier.width(6.dp))
                Text("${c.pct}%", fontSize = 14.sp, color = col, modifier = Modifier.padding(bottom = 3.dp))
            }
            Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(cs.outlineVariant.copy(alpha = .4f))) {
                Box(Modifier.fillMaxWidth(c.pct / 100f).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(col))
            }
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                c.label?.let { Text(it, fontSize = 13.sp, color = col, fontWeight = FontWeight.Medium) }
                if (c.label != null && c.date != null) Text(" · ", fontSize = 13.sp, color = cs.outline)
                c.date?.let { Text(it, fontSize = 13.sp, color = cs.onSurfaceVariant) }
                if (c.pending) Text("  当日值未发布", fontSize = 12.sp, color = cs.outline)
                else if (c.stale) Text("  数据未更新", fontSize = 12.sp, color = cs.outline)
            }
            Text("内容来自牛来股市社区，仅供参考，不构成投资建议", Modifier.padding(top = 8.dp), fontSize = 11.sp, color = cs.outline)
        }
    }
}
