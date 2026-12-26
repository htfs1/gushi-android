package com.gushiin.app.ui

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.gushiin.app.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 网站编辑器里常用的表情（网站用的是系统 emoji，直接插入字符） */
val EMOJIS = ("😀 😁 😂 🤣 😊 😍 😘 😎 🤔 😏 😒 😔 😭 😡 😱 😴 🤯 🥳 🤑 🤗 🙄 😅 😬 🙃 " +
    "👍 👎 👏 🙏 💪 🤝 ✌️ 👌 🫰 🔥 💯 🎉 ❤️ 💔 ⭐ ⚡ 💰 💸 📈 📉 📊 🚀 💣 🧱 " +
    "🐂 🐻 🍋 🥬 🍵 ☕ 🍺 🎁 🧧 ✅ ❌ ⚠️ ❓ ❗ 👀 💡 📌 🔔 🎯 🏆 🥇 🌈 ☀️ 🌙").split(' ')

/** 选中文件的名字、大小和类型 */
data class PickedFile(val name: String, val size: Long, val mime: String)

fun describe(ctx: android.content.Context, uri: Uri): PickedFile {
    var name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"; var size = -1L
    runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) { c.getString(0)?.let { name = it }; if (!c.isNull(1)) size = c.getLong(1) }
        }
    }
    val mime = ctx.contentResolver.getType(uri) ?: android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
    return PickedFile(name, size, mime)
}

/**
 * 上传器：相册选图、拍照、选附件。图片和附件走网站两个不同的接口，返回的 Markdown 交给 onInsert 插进正文。
 * form 没有上传地址时（比如回帖框），用发帖页的上传地址。
 */
class Uploader(
    val pickImage: () -> Unit, val takePhoto: () -> Unit, val pickFile: () -> Unit,
    val busy: State<String?>, val canImage: Boolean, val canFile: Boolean, val maxMb: Int,
    /** 2.2.4：这次编辑里上传成功的图片和附件，每项旁边能「复制链接」 */
    val done: androidx.compose.runtime.snapshots.SnapshotStateList<com.gushiin.app.data.UploadLinks.Item>,
)

@Composable
fun rememberUploader(form: FormSpec?, onInsert: (String) -> Unit, onError: (String) -> Unit): Uploader {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val busy = remember { mutableStateOf<String?>(null) }
    val done = remember { androidx.compose.runtime.mutableStateListOf<com.gushiin.app.data.UploadLinks.Item>() }
    var fallback by remember { mutableStateOf<FormSpec?>(null) }
    LaunchedEffect(form) {
        if (form != null && (form.upload?.imageUrl == null || form.upload.attachmentUrl == null))
            fallback = attempt { Api.newTopicForm() }.getOrNull()
    }
    fun spec(image: Boolean): FormSpec? = listOfNotNull(form, fallback).firstOrNull { if (image) it.upload?.imageUrl != null else it.upload?.attachmentUrl != null }
    val maxMb = (form?.upload ?: fallback?.upload)?.attachmentMaxMb ?: 20

    fun upload(uri: Uri, image: Boolean) {
        val f = spec(image) ?: run { onError(if (image) "这里不支持传图" else "这里不支持传附件"); return }
        val info = describe(ctx, uri)
        val limit = if (image) 10L else maxMb.toLong()
        if (info.size > limit * 1024 * 1024) { onError("${if (image) "图片" else "附件"}不能超过 ${limit}MB"); return }
        busy.value = "正在上传 ${info.name}…"
        scope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } } ?: throw ApiException("读不到这个文件")
                if (bytes.size > limit * 1024 * 1024) throw ApiException("${if (image) "图片" else "附件"}不能超过 ${limit}MB")
                val md = if (image) {
                    val url = Api.uploadImage(f, bytes, info.name, info.mime)
                    "![${info.name.substringBeforeLast('.').replace("]", "")}]($url)"
                } else Api.uploadAttachment(f, bytes, info.name, info.mime)
                Diag.log("上传成功：${info.name}（${bytes.size} 字节）")
                onInsert(md)
                com.gushiin.app.data.UploadLinks.item(info.name, md, image)?.let { done.add(it) }
                    ?: Diag.log("上传成功但没取到链接：${md.take(120)}")
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: Exception) { Diag.log("上传失败：${info.name} · ${e.userMessage()}"); onError(e.userMessage()) }
            finally { busy.value = null }
        }
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u -> u?.let { upload(it, true) } }
    var photoUri by remember { mutableStateOf<Uri?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) photoUri?.let { upload(it, true) } }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> u?.let { upload(it, false) } }
    return Uploader(
        pickImage = { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        takePhoto = {
            runCatching {
                val dir = File(ctx.cacheDir, "camera").apply { mkdirs() }
                val file = File(dir, "IMG_${System.currentTimeMillis()}.jpg")
                val u = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)
                photoUri = u; camera.launch(u)
            }.onFailure { onError("打不开相机：${it.message}") }
        },
        pickFile = { files.launch(arrayOf("*/*")) },
        busy = busy, canImage = spec(true) != null, canFile = spec(false) != null, maxMb = maxMb, done = done,
    )
}

private fun TextFieldValue.apply(r: Markdown.Result) = TextFieldValue(r.text, TextRange(r.selStart, r.selEnd))
fun TextFieldValue.insertMd(piece: String): TextFieldValue = apply(Markdown.Edit.insert(text, selection.min, selection.max, piece))
/** 在光标处插入一段块级内容（上传返回的图片 / 附件 Markdown），前后自动补换行 */
fun TextFieldValue.insertBlockMd(piece: String): TextFieldValue = apply(Markdown.Edit.insertBlock(text, selection.min, selection.max, piece))

@Composable
private fun ToolBtn(icon: ImageVector, label: String, enabled: Boolean = true, size: Int = 40, active: Boolean = false, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(size.dp)) {
        Icon(icon, label, Modifier.size((size / 2).dp), tint = if (active) MaterialTheme.colorScheme.primary else LocalContentColor.current)
    }
}

/**
 * 格式工具栏：按钮和顺序照网站编辑器（EditorTools）。
 * 回复框用 compact（36dp 的按钮），并传 onPreview / onFullscreen，多出「实时预览」「全屏」两个按钮，和网站回复框一样。
 */
@Composable
fun MarkdownToolbar(value: TextFieldValue, onChange: (TextFieldValue) -> Unit, up: Uploader?, full: Boolean = true, stocks: Boolean = false,
                    compact: Boolean = false, preview: Boolean = false, onPreview: (() -> Unit)? = null,
                    fullscreen: Boolean = false, onFullscreen: (() -> Unit)? = null) {
    var stockDlg by remember { mutableStateOf(false) }
    var headMenu by remember { mutableStateOf(false) }
    var imgMenu by remember { mutableStateOf(false) }
    var emoji by remember { mutableStateOf(false) }
    var linkDlg by remember { mutableStateOf<Boolean?>(null) } // true=图片地址 false=链接
    val t = value.text; val s = value.selection.min; val e = value.selection.max
    fun ap(r: Markdown.Result) = onChange(value.apply(r))
    val sz = if (compact) 36 else 40
    val idle = up?.busy?.value == null
    val tools = EditorTools.tools(full = full, stocks = stocks, preview = onPreview != null, fullscreen = onFullscreen != null)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
        tools.forEach { tool ->
            val L = tool.title
            when (tool) {
                EditorTools.Tool.BOLD -> ToolBtn(Icons.Default.FormatBold, L, size = sz, enabled = !preview) { ap(Markdown.Edit.wrap(t, s, e, "**")) }
                EditorTools.Tool.ITALIC -> ToolBtn(Icons.Default.FormatItalic, L, size = sz, enabled = !preview) { ap(Markdown.Edit.wrap(t, s, e, "*")) }
                EditorTools.Tool.STRIKE -> ToolBtn(Icons.Default.FormatStrikethrough, L, size = sz, enabled = !preview) { ap(Markdown.Edit.wrap(t, s, e, "~~")) }
                EditorTools.Tool.HEADING -> Box {
                    ToolBtn(Icons.Default.Title, L, size = sz, enabled = !preview) { headMenu = true }
                    DropdownMenu(headMenu, { headMenu = false }) {
                        (1..4).forEach { n -> DropdownMenuItem(text = { Text("标题 $n", fontSize = (20 - n * 2).sp) }, onClick = { headMenu = false; ap(Markdown.Edit.prefixLines(t, s, e, "#".repeat(n) + " ")) }) }
                    }
                }
                EditorTools.Tool.QUOTE -> ToolBtn(Icons.Default.FormatQuote, L, size = sz, enabled = !preview) { ap(Markdown.Edit.prefixLines(t, s, e, "> ")) }
                EditorTools.Tool.CODE -> ToolBtn(Icons.Default.Code, L, size = sz, enabled = !preview) { ap(Markdown.Edit.wrap(t, s, e, "`", placeholder = "code")) }
                EditorTools.Tool.CODE_BLOCK -> ToolBtn(Icons.Default.DataObject, L, size = sz, enabled = !preview) { ap(Markdown.Edit.codeBlock(t, s, e)) }
                EditorTools.Tool.UL -> ToolBtn(Icons.AutoMirrored.Filled.FormatListBulleted, L, size = sz, enabled = !preview) { ap(Markdown.Edit.prefixLines(t, s, e, "- ")) }
                EditorTools.Tool.OL -> ToolBtn(Icons.Default.FormatListNumbered, L, size = sz, enabled = !preview) { ap(Markdown.Edit.prefixLines(t, s, e, "", numbered = true)) }
                EditorTools.Tool.LINK -> ToolBtn(Icons.Default.Link, L, size = sz, enabled = !preview) { linkDlg = false }
                EditorTools.Tool.IMAGE -> Box {
                    ToolBtn(Icons.Default.Image, L, size = sz, enabled = !preview) { imgMenu = true }
                    DropdownMenu(imgMenu, { imgMenu = false }) {
                        DropdownMenuItem(text = { Text("从相册选图") }, leadingIcon = { Icon(Icons.Default.PhotoLibrary, null) }, enabled = up?.canImage == true && idle, onClick = { imgMenu = false; up?.pickImage?.invoke() })
                        DropdownMenuItem(text = { Text("拍照") }, leadingIcon = { Icon(Icons.Default.PhotoCamera, null) }, enabled = up?.canImage == true && idle, onClick = { imgMenu = false; up?.takePhoto?.invoke() })
                        DropdownMenuItem(text = { Text("插入图片地址") }, leadingIcon = { Icon(Icons.Default.Link, null) }, onClick = { imgMenu = false; linkDlg = true })
                    }
                }
                EditorTools.Tool.TABLE -> ToolBtn(Icons.Default.TableChart, L, size = sz, enabled = !preview) { ap(Markdown.Edit.insertBlock(t, s, e, "| 列1 | 列2 | 列3 |\n| --- | --- | --- |\n| 内容 | 内容 | 内容 |")) }
                EditorTools.Tool.HR -> ToolBtn(Icons.Default.HorizontalRule, L, size = sz, enabled = !preview) { ap(Markdown.Edit.insertBlock(t, s, e, "---")) }
                EditorTools.Tool.STOCK -> ToolBtn(Icons.Default.ShowChart, L, size = sz, enabled = !preview) { stockDlg = true }
                EditorTools.Tool.EMOJI -> ToolBtn(Icons.Default.EmojiEmotions, L, size = sz, enabled = !preview) { emoji = true }
                EditorTools.Tool.PREVIEW -> ToolBtn(if (preview) Icons.Default.VisibilityOff else Icons.Default.Visibility, if (preview) "返回编辑" else L, size = sz, active = preview) { onPreview?.invoke() }
                EditorTools.Tool.FULLSCREEN -> ToolBtn(if (fullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen, if (fullscreen) "退出全屏" else L, size = sz, active = fullscreen) { onFullscreen?.invoke() }
                EditorTools.Tool.ATTACH -> if (up?.busy?.value != null) Box(Modifier.size(sz.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size((sz / 2).dp), strokeWidth = 2.dp) }
                    else ToolBtn(Icons.Default.UploadFile, if (up?.canFile == true) "$L（${up.maxMb}MB 内）" else L, size = sz, enabled = up?.canFile == true && !preview) { up?.pickFile?.invoke() }
            }
        }
    }
    if (emoji) AlertDialog(onDismissRequest = { emoji = false }, confirmButton = { TextButton({ emoji = false }) { Text("关闭") } }, title = { Text("表情") }, text = {
        LazyVerticalGrid(GridCells.Adaptive(44.dp), Modifier.heightIn(max = 320.dp)) {
            items(EMOJIS) { em -> Box(Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).clickable { onChange(value.insertMd(em)); emoji = false }, contentAlignment = Alignment.Center) { Text(em, fontSize = 24.sp) } }
        }
    })
    if (stockDlg) StockInsertDialog(onDismiss = { stockDlg = false }) { marker ->
        val (nt, pos) = QuoteEmbed.insert(t, s, e, marker)
        onChange(TextFieldValue(nt, TextRange(pos)))
        stockDlg = false
    }
    linkDlg?.let { isImg ->
        var url by remember { mutableStateOf("https://") }
        var label by remember { mutableStateOf(if (e > s) t.substring(s, e) else "") }
        AlertDialog(onDismissRequest = { linkDlg = null }, title = { Text(if (isImg) "插入图片地址" else "插入链接") },
            text = { Column {
                OutlinedTextField(label, { label = it }, label = { Text(if (isImg) "图片说明" else "链接文字") }, singleLine = true)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(url, { url = it }, label = { Text("地址") }, singleLine = true)
            } },
            confirmButton = { TextButton({
                val l = label.ifBlank { if (isImg) "图片" else url }.replace("]", "")
                onChange(TextFieldValue(t, TextRange(s, e)).apply(Markdown.Edit.insert(t, s, e, (if (isImg) "!" else "") + "[$l]($url)")))
                linkDlg = null
            }) { Text("插入") } },
            dismissButton = { TextButton({ linkDlg = null }) { Text("取消") } })
    }
}

/**
 * 2.2：照网页「插入股票行情」：输入代码、名称或简拼，停 300 毫秒去网站搜，
 * 选一只、选分时或日线，插入一行 [行情 代码 分时]，网站会把它显示成行情卡片。
 */
@Composable
fun StockInsertDialog(onDismiss: () -> Unit, onInsert: (String) -> Unit) {
    var q by remember { mutableStateOf("") }
    var res by remember { mutableStateOf<QuoteEmbed.SearchResult?>(null) }
    var busy by remember { mutableStateOf(false) }
    var sel by remember { mutableStateOf<QuoteEmbed.Hit?>(null) }
    var day by remember { mutableStateOf(false) }
    LaunchedEffect(q) {
        if (q.isBlank()) { res = null; busy = false; return@LaunchedEffect }
        kotlinx.coroutines.delay(300)
        busy = true
        res = QuoteEmbed.search(q)
        busy = false
    }
    val cs = MaterialTheme.colorScheme
    AlertDialog(onDismissRequest = onDismiss, title = { Text("插入股票行情") },
        text = { Column {
            OutlinedTextField(q, { q = it; sel = null }, label = { Text("代码、名称或简拼") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(6.dp))
            val r = res
            Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                when {
                    q.isBlank() -> Text("输入代码或名称搜索", fontSize = 13.sp, color = cs.outline)
                    busy && r == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    r == null -> {}
                    !r.ok -> Text(r.message ?: "搜索暂时不可用", fontSize = 13.sp, color = cs.error)
                    r.items.isEmpty() -> Text("没有找到匹配的股票", fontSize = 13.sp, color = cs.outline)
                    else -> r.items.forEach { h ->
                        val on = sel == h
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(if (on) cs.primary.copy(alpha = .12f) else androidx.compose.ui.graphics.Color.Transparent)
                            .clickable { sel = h }.padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(h.name, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            Text(h.display, fontSize = 13.sp, color = cs.outline)
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("显示", fontSize = 13.sp)
                Spacer(Modifier.width(8.dp))
                FilterChip(!day, { day = false }, label = { Text("分时") })
                Spacer(Modifier.width(6.dp))
                FilterChip(day, { day = true }, label = { Text("日线") })
            }
            sel?.let { Text("将插入：${it.name}（${it.display}）", fontSize = 12.sp, color = cs.outline) }
        } },
        confirmButton = { TextButton({ sel?.let { onInsert(QuoteEmbed.marker(it, day)) } }, enabled = sel != null) { Text("插入") } },
        dismissButton = { TextButton(onDismiss) { Text("取消") } })
}

/** 预览：优先用网站自己的渲染接口（和发出去一致），取不到时本地转换 */
@Composable
fun MarkdownPreview(text: String, form: FormSpec?, modifier: Modifier = Modifier) {
    var blocks by remember { mutableStateOf<List<Block>?>(null) }
    var local by remember { mutableStateOf(false) }
    LaunchedEffect(text) {
        blocks = null
        val html = form?.let { f -> attempt { Api.preview(f, text) }.getOrNull() }
        local = html == null
        val doc = org.jsoup.Jsoup.parseBodyFragment(html ?: Markdown.toHtml(text), Api.BASE)
        blocks = withContext(Dispatchers.Default) { Parser.content(doc.body()) }
    }
    Column(modifier) {
        if (text.isBlank()) Text("还没有内容", color = MaterialTheme.colorScheme.outline)
        else if (blocks == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else {
            if (local) Text("本地预览，发出后以网站排版为准", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
            BlocksView(blocks!!)
        }
    }
}


/**
 * 2.2.4：上传成功的图片 / 附件列表，每项旁边一个「复制链接」，点了或长按这一项都复制链接，提示「已复制」。
 * 右边的 × 只是从列表里收起，不动正文。
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun UploadedLinks(up: Uploader, modifier: Modifier = Modifier) {
    if (up.done.isEmpty()) return
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp)) {
        up.done.toList().forEach { it ->
            Row(
                Modifier.fillMaxWidth().combinedClickable(onClick = {}, onLongClick = { copyText(ctx, it.url) }).padding(vertical = 1.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(if (it.image) androidx.compose.material.icons.Icons.Outlined.Image else androidx.compose.material.icons.Icons.Outlined.AttachFile,
                    null, Modifier.size(16.dp), tint = cs.onSurfaceVariant)
                Spacer(Modifier.width(6.dp))
                Text(it.name, Modifier.weight(1f), fontSize = 13.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                TextButton(onClick = { copyText(ctx, it.url) }, contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.height(30.dp)) {
                    Text("复制链接", fontSize = 13.sp)
                }
                IconButton(onClick = { up.done.remove(it) }, modifier = Modifier.size(28.dp)) {
                    Icon(androidx.compose.material.icons.Icons.Outlined.Close, "收起", Modifier.size(14.dp), tint = cs.outline)
                }
            }
        }
    }
}
