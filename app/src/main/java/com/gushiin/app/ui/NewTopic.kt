@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.gushiin.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gushiin.app.data.Api
import com.gushiin.app.data.FormSpec
import com.gushiin.app.data.TopicExtras
import kotlinx.coroutines.launch

/** 原生发帖页，对齐网站 /topic_edit：版块、标题、格式工具栏、插图/附件、预览、四个附加选项 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun NewTopicScreen(s: Screen.NewTopic) {
    val scope = rememberCoroutineScope()
    val say = toast()
    val cs = MaterialTheme.colorScheme
    var form by remember { mutableStateOf<FormSpec?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var forum by remember { mutableStateOf<String?>(s.forumId?.toString()) }
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf(TextFieldValue("")) }
    var sending by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(0) }          // 0 编辑 1 预览
    var extraTab by remember { mutableStateOf<String?>(null) }
    val values = remember { mutableStateMapOf<String, List<String>>() }
    LaunchedEffect(Unit) {
        attempt { if (s.editUrl != null) Api.editForm(s.editUrl) else Api.newTopicForm() }.onSuccess { f ->
            form = f
            val ff = Api.forumField(f)
            if (s.editUrl != null) {
                // 2.1.22：编辑时带入原内容；查看等级、附件等附加选项照表单里原来的值（defaults 取的就是表单值）
                title = Api.titleField(f)?.value.orEmpty()
                val b0 = Api.bodyField(f)?.value.orEmpty()
                body = TextFieldValue(b0, TextRange(b0.length))
                forum = ff?.value?.ifBlank { null } ?: forum
            }
            if (ff != null && (forum == null || ff.options.none { it.first == forum })) forum = ff.value.ifBlank { null }
            values.putAll(TopicExtras.defaults(TopicExtras.items(f)))
            com.gushiin.app.data.Diag.log("发帖表单：${f.fields.size} 个字段，附加选项 " +
                TopicExtras.items(f).groupBy { it.group }.map { (g, l) -> "$g ${l.size}" }.joinToString("，"))
        }.onFailure { err = it.message }
    }
    val f = form
    val items = remember(f) { f?.let { TopicExtras.items(it) } ?: emptyList() }
    val groups = remember(items) { (TopicExtras.TABS + TopicExtras.PACKET + TopicExtras.OTHER).filter { g -> items.any { it.group == g } } }
    val forumField = f?.let { Api.forumField(it) }
    val options = forumField?.options?.filter { it.first.isNotBlank() } ?: emptyList()
    val up = rememberUploader(f, onInsert = { md ->
        val v = body
        val ins = (if (v.selection.start > 0 && v.text.getOrNull(v.selection.start - 1) != '\n') "\n" else "") + md + "\n"
        val t = v.text.replaceRange(v.selection.start, v.selection.end, ins)
        body = TextFieldValue(t, TextRange(v.selection.start + ins.length))
    }, onError = { say(it) })
    val editing = s.editUrl != null
    val hasTitle = f == null || Api.titleField(f) != null
    val ok = f != null && (title.isNotBlank() || !hasTitle) && body.text.isNotBlank() && !sending && (forumField == null || !forum.isNullOrBlank())
    SubScaffold(if (editing) (if (hasTitle) "编辑主题" else "编辑回帖") else "发表主题", actions = {
        TextButton(enabled = ok, onClick = { confirm = true }) { Text(if (sending) "发送中…" else if (editing) "保存" else "发布") }
    }) { pad ->
        Column(Modifier.padding(pad).consumeWindowInsets(pad).fillMaxSize().imePadding()) {
            if (Session.user.value == null) { CenterMsg("登录后才能发帖", "去登录") { Nav.replaceTop(Screen.Login) }; return@Column }
            if (f == null) { if (err != null) CenterMsg("发帖页打不开：$err") else LinearProgressIndicator(Modifier.fillMaxWidth()); return@Column }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (forumField != null) {
                    ExposedDropdownMenuBox(menu, { menu = it }) {
                        OutlinedTextField(options.firstOrNull { it.first == forum }?.second ?: "选择版块", {}, readOnly = true, label = { Text("版块") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(menu) }, modifier = Modifier.menuAnchor().fillMaxWidth(), shape = RoundedCornerShape(12.dp))
                        ExposedDropdownMenu(menu, { menu = false }) {
                            options.forEach { (v, n) -> DropdownMenuItem(text = { Text(n) }, onClick = { forum = v; menu = false }) }
                        }
                    }
                }
                if (hasTitle) OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text("标题") }, singleLine = true, shape = RoundedCornerShape(12.dp),
                    supportingText = { Text("${title.length}", fontSize = 11.sp) })
                Surface(shape = RoundedCornerShape(14.dp), color = cs.surface, border = BorderStroke(1.dp, cs.outlineVariant)) {
                    Column {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            SegChip("编辑", mode == 0) { mode = 0 }
                            SegChip("预览", mode == 1) { mode = 1 }
                            Spacer(Modifier.weight(1f))
                            up.busy.value?.let { Text(it, fontSize = 12.sp, color = cs.primary, modifier = Modifier.padding(end = 8.dp)) }
                        }
                        HorizontalDivider(color = cs.outlineVariant)
                        if (mode == 0) {
                            MarkdownToolbar(body, { body = it }, up, stocks = true)
                            UploadedLinks(up)
                            HorizontalDivider(color = cs.outlineVariant)
                            TextField(body, { body = it }, Modifier.fillMaxWidth().heightIn(min = 260.dp),
                                placeholder = { Text("正文支持 Markdown；图片和附件用上面的按钮插入") },
                                colors = TextFieldDefaults.colors(focusedContainerColor = cs.surface, unfocusedContainerColor = cs.surface,
                                    focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent, unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent))
                        } else {
                            MarkdownPreview(body.text, f, Modifier.fillMaxWidth().heightIn(min = 260.dp).padding(12.dp))
                        }
                    }
                }
                val hints = buildList {
                    if (up.canImage) add("图片：相册或拍照")
                    if (up.canFile) add("附件不超过 ${up.maxMb}MB")
                }
                if (hints.isNotEmpty()) Text(hints.joinToString(" · "), fontSize = 12.sp, color = cs.onSurfaceVariant)

                if (groups.isNotEmpty()) {
                    val changed = TopicExtras.changedGroups(items, values)
                    Text("附加选项", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.padding(top = 6.dp))
                    // 2.2.1：照网页一排页签按钮：下载资源、点赞设置、添加投票、等级权限、发红包；一行放不下就换行，不横向挤、不被挡住
                    androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        groups.forEach { g ->
                            FilterChip(selected = extraTab == g, onClick = { extraTab = if (extraTab == g) null else g },
                                label = { Text(if (g in changed) "$g ·" else g, maxLines = 1, softWrap = false, fontSize = 13.5.sp) })
                        }
                    }
                    val g = extraTab
                    if (g != null) Surface(shape = RoundedCornerShape(14.dp), color = cs.surfaceVariant.copy(alpha = .45f)) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (g == TopicExtras.PACKET) f.packet?.balance?.let { b -> Text("当前积分 $b", fontSize = 13.sp, color = cs.onSurfaceVariant) }
                            items.filter { it.group == g && TopicExtras.visible(it, items, values, f.packet?.toggleName) }.forEach { ExtraField(it, values) }
                            if (g == TopicExtras.PACKET) TopicExtras.packetPlan(items, values, f.packet)?.let { p ->
                                val bad = com.gushiin.app.data.RedPacket.problem(p, f.packet?.balance)
                                Text(bad ?: com.gushiin.app.data.RedPacket.preview(p), fontSize = 13.sp, color = if (bad != null) cs.error else cs.primary)
                            }
                            if (g == TopicExtras.PACKET) f.packet?.note?.let { n -> Text(n, fontSize = 12.sp, color = cs.onSurfaceVariant) }
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
    if (confirm && f != null) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(if (editing) "保存修改？" else "发布这个帖子？") },
        text = {
            val changed = TopicExtras.changedGroups(items, values) - TopicExtras.PACKET
            val pk = TopicExtras.packetPlan(items, values, f.packet)
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text((if (hasTitle) title else body.text.take(80)) + (if (changed.isNotEmpty()) "\n\n附加选项：" + changed.joinToString("、") else ""))
                if (pk != null) {
                    Spacer(Modifier.height(10.dp))
                    Text("同时发红包", fontWeight = FontWeight.SemiBold)
                    Text(com.gushiin.app.data.RedPacket.confirmText(pk, f.packet?.balance), fontSize = 14.sp)
                    com.gushiin.app.data.RedPacket.problem(pk, f.packet?.balance)?.let { Text(it, color = cs.error, fontSize = 14.sp) }
                }
            }
        },
        confirmButton = { TextButton(enabled = TopicExtras.packetPlan(items, values, f.packet)?.let { com.gushiin.app.data.RedPacket.problem(it, f.packet?.balance) } == null, onClick = {
            confirm = false; sending = true
            scope.launch {
                try {
                    if (editing) {
                        val r = Api.submitEdit(f, s.editUrl!!, forum, title.trim(), body.text.trim(), items, values.toMap())
                        com.gushiin.app.data.Diag.log("编辑结果 ok=${r.ok} ${r.message ?: ""}")
                        if (r.ok) {
                            say(r.message ?: "已保存")
                            s.topicId?.let { TopicKeep.invalidate(it) }  // 2.2.5：编辑过的帖子返回时要重新加载，不用记下的旧楼层
                            runCatching { Nav.pop() }  // 帖子页回到前台时重新加载，能看到改过的内容
                                .onFailure { com.gushiin.app.data.Diag.log("编辑成功后返回出错：${it.message}") }
                        } else say(r.message ?: "保存失败")
                        return@launch
                    }
                    val r = Api.postTopicFull(f, forum, title.trim(), body.text.trim(), items, values.toMap())
                    com.gushiin.app.data.Diag.log("发帖结果 ok=${r.ok} ${r.message ?: ""}")
                    if (r.ok) {
                        say(r.message ?: "发布成功")
                        // 2.1.19：帖子已经发出去了，之后跳转出错只记日志，不再提示「发布失败」
                        runCatching {
                            val id = com.gushiin.app.data.Parser.idFrom(r.redirect, "/topic/")
                            HomeState.lists.clear()
                            if (id != null) Nav.replaceTop(Screen.Topic(id, title.trim())) else Nav.pop()
                        }.onFailure { com.gushiin.app.data.Diag.log("发帖成功后跳转出错：${it.javaClass.simpleName}: ${it.message}") }
                    } else say(r.message ?: "发布失败")
                } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { say(e.message ?: "发布失败") } finally { sending = false }
            }
        }) { Text(if (editing) "保存" else "发布") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("再改改") } },
    )
}

@Composable
private fun SegChip(text: String, on: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Box(Modifier.padding(2.dp).clip(RoundedCornerShape(8.dp)).background(if (on) cs.primaryContainer else cs.surface).clickable(onClick = onClick)
        .padding(horizontal = 14.dp, vertical = 6.dp)) {
        Text(text, fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, color = if (on) cs.onPrimaryContainer else cs.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExtraField(it: TopicExtras.Item, values: MutableMap<String, List<String>>) {
    val cs = MaterialTheme.colorScheme
    val cur = values[it.name] ?: TopicExtras.defaultOf(it)
    val hint = it.first.hint?.takeIf { h -> h != it.label }
    when (it.kind) {
        "switch" -> Row(Modifier.fillMaxWidth().clickable { values[it.name] = if (cur.isEmpty()) listOf(it.first.value) else emptyList() }, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(it.first.label ?: it.label, fontSize = 14.sp)
                hint?.let { h -> Text(h, fontSize = 12.sp, color = cs.onSurfaceVariant) }
            }
            Switch(cur.isNotEmpty(), { on -> values[it.name] = if (on) listOf(it.first.value) else emptyList() })
        }
        "radio" -> Column {
            Text(it.label, fontSize = 13.sp, color = cs.onSurfaceVariant)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                it.fields.forEach { f -> FilterChip(selected = cur.firstOrNull() == f.value, onClick = { values[it.name] = listOf(f.value) }, label = { Text(f.label ?: f.value) }) }
            }
        }
        "checks" -> Column {
            Text(it.label, fontSize = 13.sp, color = cs.onSurfaceVariant)
            it.fields.forEach { f ->
                Row(Modifier.fillMaxWidth().clickable { values[it.name] = if (f.value in cur) cur - f.value else cur + f.value }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(f.value in cur, { on -> values[it.name] = if (on) cur + f.value else cur - f.value })
                    Text(f.label ?: f.value, fontSize = 14.sp)
                }
            }
        }
        "select" -> {
            var open by remember { mutableStateOf(false) }
            val v = cur.firstOrNull() ?: ""
            ExposedDropdownMenuBox(open, { open = it }) {
                OutlinedTextField(it.first.options.firstOrNull { o -> o.first == v }?.second ?: v, {}, Modifier.fillMaxWidth().menuAnchor(), readOnly = true,
                    label = { Text(it.label) }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) }, shape = RoundedCornerShape(12.dp),
                    supportingText = hint?.let { h -> { Text(h) } })
                ExposedDropdownMenu(open, { open = false }) {
                    it.first.options.forEach { (ov, t) -> DropdownMenuItem(text = { Text(t) }, onClick = { values[it.name] = listOf(ov); open = false }) }
                }
            }
        }
        "list" -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(it.label, fontSize = 13.sp, color = cs.onSurfaceVariant)
            val list = cur.ifEmpty { listOf("", "") }
            list.forEachIndexed { i, s ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(s, { t -> values[it.name] = list.toMutableList().also { l -> l[i] = t } }, Modifier.weight(1f), singleLine = true,
                        placeholder = { Text(it.fields.getOrNull(i)?.placeholder ?: "选项 ${i + 1}") }, shape = RoundedCornerShape(12.dp))
                    if (list.size > 2) IconButton({ values[it.name] = list.toMutableList().also { l -> l.removeAt(i) } }) { Icon(Icons.Default.Close, "删除") }
                }
            }
            TextButton({ values[it.name] = list + "" }) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(4.dp)); Text("添加选项") }
        }
        else -> OutlinedTextField(cur.firstOrNull() ?: "", { t -> values[it.name] = listOf(t) }, Modifier.fillMaxWidth().let { m -> if (it.kind == "textarea") m.heightIn(min = 96.dp) else m },
            label = { Text(it.label) }, singleLine = it.kind != "textarea", shape = RoundedCornerShape(12.dp),
            placeholder = it.first.placeholder?.takeIf { p -> p != it.label }?.let { p -> { Text(p) } },
            supportingText = hint?.let { h -> { Text(h) } },
            keyboardOptions = if (it.kind == "number") KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default)
    }
}
