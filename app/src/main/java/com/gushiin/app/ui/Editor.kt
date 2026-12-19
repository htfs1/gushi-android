package com.gushiin.app.ui

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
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
)

@Composable
fun rememberUploader(form: FormSpec?, onInsert: (String) -> Unit, onError: (String) -> Unit): Uploader {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val busy = remember { mutableStateOf<String?>(null) }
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
        busy = busy, canImage = spec(true) != null, canFile = spec(false) != null, maxMb = maxMb,
    )
}

private fun TextFieldValue.apply(r: Markdown.Result) = TextFieldValue(r.text, TextRange(r.selStart, r.selEnd))
fun TextFieldValue.insertMd(piece: String): TextFieldValue = apply(Markdown.Edit.insert(text, selection.min, selection.max, piece))

@Composable
private fun ToolBtn(icon: ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(40.dp)) { Icon(icon, label, Modifier.size(20.dp)) }
}

/** 格式工具栏：和网站 topic_edit 的编辑器一致 */
@Composable
fun MarkdownToolbar(value: TextFieldValue, onChange: (TextFieldValue) -> Unit, up: Uploader?, full: Boolean = true, stocks: Boolean = false) {
    var stockDlg by remember { mutableStateOf(false) }
    var headMenu by remember { mutableStateOf(false) }
    var imgMenu by remember { mutableStateOf(false) }
    var emoji by remember { mutableStateOf(false) }
    var linkDlg by remember { mutableStateOf<Boolean?>(null) } // true=图片地址 false=链接
    val t = value.text; val s = value.selection.min; val e = value.selection.max
    fun ap(r: Markdown.Result) = onChange(value.apply(r))
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
        if (full) {
            ToolBtn(Icons.Default.FormatBold, "粗体") { ap(Markdown.Edit.wrap(t, s, e, "**")) }
            ToolBtn(Icons.Default.FormatItalic, "斜体") { ap(Markdown.Edit.wrap(t, s, e, "*")) }
            ToolBtn(Icons.Default.FormatStrikethrough, "删除线") { ap(Markdown.Edit.wrap(t, s, e, "~~")) }
            Box {
                ToolBtn(Icons.Default.Title, "标题") { headMenu = true }
                DropdownMenu(headMenu, { headMenu = false }) {
                    (1..4).forEach { n -> DropdownMenuItem(text = { Text("标题 $n", fontSize = (20 - n * 2).sp) }, onClick = { headMenu = false; ap(Markdown.Edit.prefixLines(t, s, e, "#".repeat(n) + " ")) }) }
                }
            }
            ToolBtn(Icons.Default.FormatQuote, "引用") { ap(Markdown.Edit.prefixLines(t, s, e, "> ")) }
            ToolBtn(Icons.Default.Code, "行内代码") { ap(Markdown.Edit.wrap(t, s, e, "`", placeholder = "code")) }
            ToolBtn(Icons.Default.DataObject, "代码块") { ap(Markdown.Edit.codeBlock(t, s, e)) }
            ToolBtn(Icons.AutoMirrored.Filled.FormatListBulleted, "无序列表") { ap(Markdown.Edit.prefixLines(t, s, e, "- ")) }
            ToolBtn(Icons.Default.FormatListNumbered, "有序列表") { ap(Markdown.Edit.prefixLines(t, s, e, "", numbered = true)) }
            ToolBtn(Icons.Default.Link, "链接") { linkDlg = false }
        }
        Box {
            ToolBtn(Icons.Default.Image, "图片") { imgMenu = true }
            DropdownMenu(imgMenu, { imgMenu = false }) {
                DropdownMenuItem(text = { Text("从相册选图") }, leadingIcon = { Icon(Icons.Default.PhotoLibrary, null) }, enabled = up?.canImage == true && up.busy.value == null, onClick = { imgMenu = false; up?.pickImage?.invoke() })
                DropdownMenuItem(text = { Text("拍照") }, leadingIcon = { Icon(Icons.Default.PhotoCamera, null) }, enabled = up?.canImage == true && up.busy.value == null, onClick = { imgMenu = false; up?.takePhoto?.invoke() })
                DropdownMenuItem(text = { Text("插入图片地址") }, leadingIcon = { Icon(Icons.Default.Link, null) }, onClick = { imgMenu = false; linkDlg = true })
            }
        }
        if (full) {
            ToolBtn(Icons.Default.TableChart, "表格") { ap(Markdown.Edit.insertBlock(t, s, e, "| 列1 | 列2 | 列3 |\n| --- | --- | --- |\n| 内容 | 内容 | 内容 |")) }
            ToolBtn(Icons.Default.HorizontalRule, "分割线") { ap(Markdown.Edit.insertBlock(t, s, e, "---")) }
        }
        ToolBtn(Icons.Default.EmojiEmotions, "表情") { emoji = true }
        if (stocks) ToolBtn(Icons.Default.ShowChart, "插入股票行情") { stockDlg = true }
        if (full) ToolBtn(Icons.Default.AttachFile, "附件", enabled = up?.canFile == true && up.busy.value == null) { up?.pickFile?.invoke() }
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
