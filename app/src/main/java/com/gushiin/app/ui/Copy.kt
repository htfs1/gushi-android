package com.gushiin.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import kotlin.math.roundToInt

/**
 * 带链接的文字。ClickableText 一按下就把触摸吃掉，外面的长按（菜单、文字选择）就收不到了，
 * 这正是 2.1.15 里帖子正文、聊天消息按在文字上长按没反应的原因。这里只在短按松手、而且按的是链接时才处理，
 * 按下和长按都不拦，留给外层的长按菜单和 SelectionContainer。
 */
@Composable
fun LinkText(text: AnnotatedString, style: TextStyle, modifier: Modifier = Modifier,
             inlineContent: Map<String, androidx.compose.foundation.text.InlineTextContent> = emptyMap(), onLink: (String) -> Unit) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val hasLinks = remember(text) { text.getStringAnnotations("URL", 0, text.length).isNotEmpty() }
    val tap = if (!hasLinks) Modifier else Modifier.pointerInput(text) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation() } ?: return@awaitEachGesture
            val l = layout ?: return@awaitEachGesture
            if ((up.position - down.position).getDistance() > viewConfiguration.touchSlop) return@awaitEachGesture
            val off = l.getOffsetForPosition(up.position)
            // 按在字的后半边时 offset 落在下一个字前面，所以也看前一个字
            val url = (text.getStringAnnotations("URL", off, off).firstOrNull()
                ?: if (off > 0) text.getStringAnnotations("URL", off - 1, off - 1).firstOrNull() else null)?.item ?: return@awaitEachGesture
            up.consume(); onLink(url)
        }
    }
    BasicText(text, modifier.then(tap), style = style, onTextLayout = { layout = it }, inlineContent = inlineContent)
}

/** 长按菜单里的一项：菜单上显示 label，点了把 text 复制到剪贴板 */
data class CopyItem(val label: String, val text: String)

/** 复制一段文字并弹提示。系统剪贴板服务拿不到时也只是提示失败，不闪退 */
fun copyText(ctx: Context, text: String, what: String = "") {
    val ok = runCatching {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(what.ifBlank { "牛来" }, text))
    }.isSuccess
    Toast.makeText(ctx, if (ok) "已复制$what" else "复制失败", Toast.LENGTH_SHORT).show()
}

/** 股票长按菜单：复制代码、复制名称。打码的（******）不给复制 */
fun stockCopyItems(code: String?, name: String?): List<CopyItem> = listOfNotNull(
    code?.trim()?.takeIf { it.isNotEmpty() && !it.contains('*') }?.let { CopyItem("复制代码", it) },
    name?.trim()?.takeIf { it.isNotEmpty() && !it.contains('*') }?.let { CopyItem("复制名称", it) },
)

/**
 * 全 App 共用一个长按复制菜单：列表行、卡片上用 Modifier.copyMenu 代替 clickable，
 * 点击照旧（跳转、展开），长按在这一行下面弹出「复制…」菜单。菜单由根布局里的 CopyMenuHost 画出来。
 */
object CopyMenu {
    data class Req(val items: List<CopyItem>, val anchor: Rect)
    val state = mutableStateOf<Req?>(null)
    fun dismiss() { state.value = null }
}

@OptIn(ExperimentalFoundationApi::class)
fun Modifier.copyMenu(onClick: (() -> Unit)? = null, clickEnabled: Boolean = true, items: () -> List<CopyItem>): Modifier = composed {
    val haptic = LocalHapticFeedback.current
    var bounds by remember { mutableStateOf(Rect.Zero) }
    onGloballyPositioned { bounds = it.boundsInRoot() }
        .combinedClickable(
            onClickLabel = null,
            onLongClickLabel = "复制",
            onLongClick = {
                val list = runCatching { items() }.getOrDefault(emptyList()).filter { it.text.isNotBlank() }
                if (list.isNotEmpty()) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    CopyMenu.state.value = CopyMenu.Req(list, bounds)
                }
            },
            onClick = { if (clickEnabled) onClick?.invoke() },
        )
}

/** 放在根布局最外层（盖在所有页面上面），长按后在被按的那一行位置弹菜单 */
@Composable
fun CopyMenuHost() {
    val req = CopyMenu.state.value ?: return
    val ctx = LocalContext.current
    val d = LocalDensity.current
    val a = req.anchor
    Box(Modifier.offset { IntOffset(a.left.roundToInt(), a.top.roundToInt()) }
        .size(with(d) { a.width.coerceAtLeast(1f).toDp() }, with(d) { a.height.coerceAtLeast(1f).toDp() })) {
        DropdownMenu(expanded = true, onDismissRequest = { CopyMenu.dismiss() }) {
            req.items.forEach { item ->
                DropdownMenuItem(text = { Text(item.label) }, leadingIcon = { Icon(Icons.Default.ContentCopy, null) },
                    onClick = { CopyMenu.dismiss(); copyText(ctx, item.text, item.label.removePrefix("复制")) })
            }
        }
    }
}

/** 快讯长按：复制整条（时间 + 标题 + 正文）；有标题又有正文时，另给「复制正文」 */
fun flashCopyItems(f: com.gushiin.app.data.Flash): List<CopyItem> {
    val body = listOf(f.title, f.text).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    if (body.isEmpty()) return emptyList()
    val all = (listOfNotNull(f.day, f.time.ifBlank { null }).joinToString(" ") + "\n" + body.joinToString("\n")).trim()
    return listOfNotNull(CopyItem("复制", all), if (body.size > 1) CopyItem("复制正文", body.last()) else null)
}
