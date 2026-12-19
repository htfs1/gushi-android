package com.gushiin.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gushiin.app.data.Api
import com.gushiin.app.data.CurrentUser

data class MeEntry(val key: String, val name: String, val icon: ImageVector, val open: () -> Unit)
data class MeGroup(val title: String, val items: List<MeEntry>)

/**
 * 网站「我的菜单」和「快捷功能」合并去重后的分组。
 * 量化商城、邀请中心在两边都有，只出现一次；复盘、题材库放在首页入口，这里不重复。
 * 只有量化商城（要走第三方支付）用内置网页，其余都是原生页面。
 */
object MeMenu {
    private fun site(path: String, title: String) = Nav.push(Screen.SitePage(path, title))

    fun groups(uid: Long): List<MeGroup> = listOf(
        MeGroup("内容", listOf(
            MeEntry("notices", "我的通知", Icons.Default.Notifications) { Nav.push(Screen.Notices) },
            MeEntry("mymsg", "我的私信", Icons.Default.Mail) { Nav.push(Screen.PmInbox) },
            MeEntry("home", "我的主页", Icons.Default.Person) { Nav.push(Screen.User(uid, null)) },
            MeEntry("topics", "我的主题", Icons.AutoMirrored.Filled.List) { Nav.push(Screen.UserList("我的主题", "/user/$uid?tab=topics")) },
            MeEntry("replies", "我的回帖", Icons.Default.ChatBubbleOutline) { Nav.push(Screen.UserList("我的回帖", "/user/$uid?tab=replies")) },
            MeEntry("favorites", "我的收藏", Icons.Default.Star) { Nav.push(Screen.UserList("我的收藏", "/user/$uid?tab=favorites")) },
            MeEntry("likes", "我的点赞", Icons.Default.ThumbUp) { site("/like_coin_likes", "我的点赞") },
        )),
        MeGroup("成长与资产", listOf(
            MeEntry("points", "我的积分", Icons.Default.Paid) { site("/user/$uid?tab=points_rewards_plus", "我的积分") },
            MeEntry("level", "我的等级", Icons.Default.MilitaryTech) { site("/user_level", "我的等级") },
            MeEntry("activity", "我的动态", Icons.Default.Timeline) { site("/user_level_activity", "我的动态") },
            MeEntry("wallet", "我的钱包", Icons.Default.AccountBalanceWallet) { site("/point_gift_wallet", "我的钱包") },
            MeEntry("shop", "量化商城", Icons.Default.Storefront) { Nav.push(Screen.Web("${Api.BASE}/quant_points_payment", "量化商城")) },
            MeEntry("invite", "邀请中心", Icons.Default.GroupAdd) { site("/invite_plus", "邀请中心") },
        )),
        MeGroup("社区与开发", listOf(
            MeEntry("jury", "评审团", Icons.Default.Gavel) { site("/report_jury", "评审团") },
            MeEntry("apikey", "我的 API Key", Icons.Default.Key) { site("/open_api_my_key", "我的 API Key") },
        )),
        MeGroup("账号设置", listOf(
            MeEntry("profile", "个人设置", Icons.Default.ManageAccounts) { site("/profile", "个人设置") },
            MeEntry("notify", "通知设置", Icons.Default.NotificationsActive) { site("/profile?tab=notify_prefs", "通知设置") },
            MeEntry("privacy", "隐私设置", Icons.Default.Lock) { site("/user_privacy", "隐私设置") },
        )),
    )
}

/** 「我的」顶部快捷功能 */
@Composable
fun MeQuickGrid(user: CurrentUser) {
    val cs = MaterialTheme.colorScheme
    val items = listOf(
        Triple("发帖", Icons.Default.Edit, Color(0xFFE5484D)) to { Nav.push(Screen.NewTopic(null)) },
        Triple("签到积分", Icons.Default.Paid, Color(0xFFFFB224)) to { Nav.push(Screen.SitePage("/user/${user.id}?tab=points_rewards_plus", "我的积分")) },
        Triple("复盘", Icons.Default.Insights, Color(0xFF3E63DD)) to { Nav.push(Screen.SitePage("/market_replay", "复盘")) },
        Triple("题材库", Icons.Default.Category, Color(0xFF8E4EC6)) to { Nav.push(Screen.SitePage("/theme_library", "题材库")) },
    )
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(RoundedCornerShape(16.dp)).background(cs.surface).padding(vertical = 10.dp)) {
        items.forEach { (t, go) ->
            Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable(onClick = go).padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(t.third.copy(alpha = .14f)), contentAlignment = Alignment.Center) {
                    Icon(t.second, null, tint = t.third, modifier = Modifier.size(21.dp))
                }
                Spacer(Modifier.height(4.dp))
                Text(t.first, fontSize = 12.sp)
            }
        }
    }
}
