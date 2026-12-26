package com.gushiin.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.gushiin.app.data.Api
import com.gushiin.app.ui.*
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.gushiin.app.data.Api.init(this)
        enableEdgeToEdge()
        themeMode.intValue = getSharedPreferences("app", 0).getInt("theme", 0)
        com.gushiin.app.data.CapSolver.activity = java.lang.ref.WeakReference(this)
        handleLink(intent)
        // 系统通知：按「我的」里的开关安排后台查询；App 在前台时每分钟查一次
        NoticeCheck.schedule(this)
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                while (true) {
                    if (NoticeCheck.enabled(this@MainActivity) && Session.user.value != null) runCatching { NoticeCheck.run(this@MainActivity, "前台") }
                    kotlinx.coroutines.delay(60_000)
                }
            }
        }
        setContent { GushiTheme { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Root() } } }
    }

    override fun onResume() {
        super.onResume()
        com.gushiin.app.data.CapSolver.activity = java.lang.ref.WeakReference(this)
        // 从后台切回来也算"打开 App"：已登录且今天还没签就签一次（同一天不会重复请求）
        Session.user.value?.let { AutoCheckin.maybeRun(this, it.id) }
    }

    override fun onPause() {
        super.onPause()
        com.gushiin.app.data.KnownUsers.save()   // 发私信时找人用的用户名录
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleLink(intent)
    }

    private fun handleLink(i: Intent?) {
        val d = i?.data ?: return
        Nav.open(this, d.toString())
    }
}

class GushiApplication : android.app.Application(), ImageLoaderFactory {
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient(Api.client)
        // 网站的默认头像 /nb_avatar_avatar/<uid> 是 SVG，没有这个解码器就显示不出来
        .components { add(coil.decode.SvgDecoder.Factory()) }
        .crossfade(true)
        .build()
}

@Composable
fun Root() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // 2.1.15：上次闪退了就提示，并能一键复制堆栈发给开发者
    val crashState = androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { com.gushiin.app.data.CrashLog.takePending(ctx)?.let { crashState.value = it } }
    crashState.value?.let { text -> com.gushiin.app.ui.CrashDialog(text) { crashState.value = null } }
    LaunchedEffect(Unit) {
        if (!Session.checked.value) attempt { Api.me() }.onSuccess { u ->
            Session.user.value = u; Session.checked.value = true
            // 2.1.14：Cookie 过期、被登出时，用记住的密码在后台重新登录
            if (u == null) com.gushiin.app.data.SavedLogin.relogin(ctx)?.let { onLoggedIn(ctx, it) }
        }
    }
    // 打开 App 时自动签到：一拿到登录用户就触发
    val uid = Session.user.value?.id
    LaunchedEffect(uid) { if (uid != null) AutoCheckin.maybeRun(ctx, uid) }
    BackHandler(enabled = Nav.stack.isNotEmpty()) { Nav.pop() }
    BackHandler(enabled = Nav.stack.isEmpty() && Nav.tab.value != 0) { Nav.tab.value = 0 }
    val holder = rememberSaveableStateHolder()
    val top = Nav.stack.lastOrNull()
    // 2.1.22：看大图盖在原来的页面上，不把下面的帖子页换掉；返回时帖子停在原位，不重新加载
    val imageTop = top as? Screen.Image
    val baseDepth = if (imageTop != null) Nav.stack.indexOfLast { it !is Screen.Image } + 1 else Nav.stack.size
    val base = if (imageTop != null) Nav.stack.getOrNull(baseDepth - 1) else top
    AnimatedContent(targetState = base to baseDepth, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "nav") { (screen, depth) ->
        holder.SaveableStateProvider("$depth:$screen") { androidx.compose.runtime.CompositionLocalProvider(com.gushiin.app.ui.LocalNavDepth provides depth) {
            when (screen) {
                null -> HomeShell()
                is Screen.Topic -> TopicScreen(screen)
                is Screen.ForumTopics -> ForumScreen(screen)
                is Screen.User -> UserScreen(screen)
                is Screen.UserList -> UserListScreen(screen)
                Screen.Search -> SearchScreen()
                Screen.Notices -> NoticesScreen()
                is Screen.NewTopic -> NewTopicScreen(screen)
                Screen.Login -> LoginScreen()
                Screen.WebLogin -> WebLoginScreen()
                is Screen.Image -> ImageScreen(screen)
                is Screen.Stock -> StockScreen(screen)
                Screen.StockSearch -> StockSearchScreen()
                Screen.QuantLogin -> QuantLoginScreen()
                Screen.PmInbox -> PmInboxScreen()
                Screen.PmNew -> PmNewScreen()
                is Screen.PmChat -> PmChatScreen(screen)
                is Screen.QuantConcept -> QuantConceptScreen(screen)
                is Screen.Web -> WebScreen(screen)
                is Screen.SitePage -> SitePageScreen(screen)
                is Screen.DarkFlow -> DarkFlowScreen(screen)
                is Screen.Replay -> ReplayScreen(screen)
                Screen.ThemeLib -> ThemeLibScreen()
                is Screen.MarketFocusDetail -> com.gushiin.app.ui.MarketFocusDetailScreen(screen)
                is Screen.Personal -> com.gushiin.app.ui.PersonalScreen(screen)
            }
        } }
    }
    // 2.2.5：返回掉、切底栏清空了的帖子页，丢掉记下的样子
    LaunchedEffect(Nav.stack.size, top) { com.gushiin.app.ui.TopicKeep.store.prune(Nav.stack.toList()) }
    if (imageTop != null) androidx.compose.runtime.key(imageTop.url, Nav.stack.size) {
        androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) { ImageScreen(imageTop) }
    }
    // 2.1.16：长按复制的菜单，盖在所有页面上；换页时收起
    LaunchedEffect(top, Nav.stack.size) { com.gushiin.app.ui.CopyMenu.dismiss() }
    com.gushiin.app.ui.CopyMenuHost()
}
