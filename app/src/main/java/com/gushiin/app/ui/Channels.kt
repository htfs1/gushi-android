package com.gushiin.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gushiin.app.data.Api
import com.gushiin.app.data.Forum

/**
 * 网站「菜单」里的入口分两类：
 * - 版块（/forum/<id>）：最好的地方、经验分享、社区共建、纯净水、指标公式……打开原生帖子列表
 * - 独立功能页：Ai 问财、避雷、暗盘、复盘、题材库、量化选股、聊天室、快讯
 */
data class Feature(val name: String, val icon: ImageVector, val color: Color, val open: () -> Unit)

object Channels {
    /** 首页还没加载出版块列表时先用这份（来自网站菜单），加载后以网站实际的为准 */
    val fallbackForums = listOf(Forum(1, "最好的地方", null), Forum(5, "经验分享", null), Forum(6, "社区共建", null),
        Forum(7, "纯净水", null), Forum(8, "指标公式", null))

    fun forums(): List<Forum> = HomeState.forums.ifEmpty { fallbackForums }

    fun features(): List<Feature> = listOf(
        Feature("量化选股", Icons.Default.QueryStats, Color(0xFFE5484D)) { Nav.tab.value = 1 },
        Feature("复盘", Icons.Default.Insights, Color(0xFF3E63DD)) { Nav.push(Screen.SitePage("/market_replay", "复盘")) },
        Feature("题材库", Icons.Default.Category, Color(0xFF8E4EC6)) { Nav.push(Screen.SitePage("/theme_library", "题材库")) },
        Feature("避雷", Icons.Default.GppMaybe, Color(0xFFF76B15)) { Nav.push(Screen.SitePage("/avoid_risk", "避雷")) },
        Feature("暗盘", Icons.Default.DarkMode, Color(0xFF6E56CF)) { Nav.push(Screen.SitePage("/dark_flow", "暗盘")) },
        Feature("Ai 问财", Icons.Default.AutoAwesome, Color(0xFF12A594)) { Nav.push(Screen.SitePage("/ai_wencai_workbench", "Ai 问财")) },
        Feature("聊天室", Icons.Default.Forum, Color(0xFF0090FF)) { Nav.tab.value = 2 },
        Feature("快讯", Icons.Default.Bolt, Color(0xFFFFB224)) { Nav.tab.value = 3 },
    )
}

private val forumColors = listOf(Color(0xFF3E63DD), Color(0xFF12A594), Color(0xFFE5484D), Color(0xFF0090FF), Color(0xFF8E4EC6), Color(0xFFF76B15), Color(0xFF30A46C))

/** 首页顶部：功能宫格 + 版块横条 */
@Composable
fun HomeEntrances() {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).clip(RoundedCornerShape(16.dp)).background(cs.surface).padding(vertical = 10.dp)) {
        val features = Channels.features()
        features.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { f ->
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable(onClick = f.open).padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)).background(f.color.copy(alpha = .14f)), contentAlignment = Alignment.Center) {
                            Icon(f.icon, null, tint = f.color, modifier = Modifier.size(22.dp))
                        }
                        Spacer(Modifier.height(5.dp))
                        Text(f.name, fontSize = 12.sp, color = cs.onSurface, textAlign = TextAlign.Center, maxLines = 1)
                    }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), color = cs.outlineVariant, thickness = 0.5.dp)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("版块", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurfaceVariant)
            Channels.forums().forEachIndexed { i, f ->
                val c = forumColors[i % forumColors.size]
                Row(Modifier.clip(RoundedCornerShape(18.dp)).background(c.copy(alpha = .1f)).clickable { Nav.push(Screen.ForumTopics(f.id, f.name)) }
                    .padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(f.name, fontSize = 13.sp, color = c, fontWeight = FontWeight.Medium)
                    f.count?.let { Text(" $it", fontSize = 11.sp, color = c.copy(alpha = .7f)) }
                }
            }
        }
    }
}
