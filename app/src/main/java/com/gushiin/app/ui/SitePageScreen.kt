package com.gushiin.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gushiin.app.data.*
import kotlinx.coroutines.launch

/**
 * 站内功能页的原生展示（我的积分、等级、动态、邀请中心、复盘、题材库、个人设置……）：
 * 页签 + 正文块 + 帖子列表 + 原生表单。页面内容完全读不出来时才提供「用网页打开」。
 */
@Composable
fun SitePageScreen(s: Screen.SitePage) {
    var path by remember { mutableStateOf(s.path) }
    var page by remember { mutableStateOf<SitePage?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    val topics = remember { mutableStateListOf<TopicSummary>() }
    fun load(p: Int = 1) {
        if (p == 1) loading = true else more = true
        err = null
        AppScope.scope.launch {
            attempt { Api.sitePage(path, p) }.onSuccess { sp ->
                if (p == 1) { page = sp; topics.clear() } else page = page?.copy(hasNext = sp.hasNext, page = sp.page)
                topics.addAll(sp.topics.filter { t -> topics.none { it.id == t.id } })
            }.onFailure { err = it.userMessage() }
            loading = false; more = false
        }
    }
    LaunchedEffect(path) { load() }
    val pg = page
    SubScaffold(pg?.title?.ifBlank { null } ?: s.title, actions = {
        IconButton(onClick = { load() }) { Icon(Icons.Default.Refresh, "刷新") }
        IconButton(onClick = { Nav.push(Screen.Web(Api.BASE + path, s.title)) }) { Icon(Icons.Default.OpenInBrowser, "用网页打开") }
    }) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when {
                pg == null && err != null -> EmptyState("加载失败：$err", Icons.Outlined.CloudOff, "重试") { load() }
                pg == null -> SkeletonCards(5)
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                    if (pg.tabs.size > 1) item {
                        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pg.tabs.forEach { t -> FilterChip(t.active || t.path == path, { if (t.path != path) path = t.path }, label = { Text(t.label) }) }
                        }
                    }
                    if (loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    err?.let { e -> item { Text(e, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) } }
                    if (pg.blocks.isNotEmpty()) item {
                        Surface(Modifier.fillMaxWidth().padding(12.dp), shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface) {
                            BlocksView(pg.blocks, Modifier.padding(14.dp))
                        }
                    }
                    pg.forms.filter { f -> f.fields.any { it.kind !in setOf("hidden", "submit", "button") } }.forEachIndexed { i, f ->
                        item(key = "form$i$path") { NativeFormCard(f, Api.BASE + path, onGet = { q -> path = q }) { load() } }
                    }
                    safeItems(topics, "t:", key = { it.id }) { TopicRow(it) }
                    if (pg.hasNext) item {
                        Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                            if (more) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                            else OutlinedButton(onClick = { load(pg.page + 1) }) { Text("加载更多") }
                        }
                    }
                    if (pg.blocks.isEmpty() && topics.isEmpty() && pg.forms.isEmpty()) item {
                        EmptyState("这个页面没有读到可显示的内容", action = "用网页打开") { Nav.push(Screen.Web(Api.BASE + path, s.title)) }
                    }
                }
            }
        }
    }
}

/** 通用原生表单：文字、多行、下拉、勾选、单选。文件字段和人机验证表单做不了原生，提示用网页 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NativeFormCard(form: FormSpec, referer: String, onGet: ((String) -> Unit)? = null, onDone: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val say = toast()
    val values = remember(form) { mutableStateMapOf<String, String?>() }
    var busy by remember { mutableStateOf(false) }
    val visible = form.fields.filter { it.kind !in setOf("hidden", "submit", "button", "image", "reset") }
    val needsWeb = form.cap != null || visible.any { it.kind == "file" }
    Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), shape = RoundedCornerShape(14.dp), color = cs.surface) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            var lastGroup: String? = null
            val radios = visible.filter { it.kind == "radio" }.groupBy { it.name }
            val shownRadio = HashSet<String>()
            visible.forEach { f ->
                if (f.group != null && f.group != lastGroup) { lastGroup = f.group; Text(f.group, fontWeight = FontWeight.SemiBold, fontSize = 14.sp) }
                val label = f.label ?: f.placeholder ?: f.name
                when (f.kind) {
                    "textarea" -> OutlinedTextField(values[f.name] ?: f.value, { values[f.name] = it }, Modifier.fillMaxWidth().heightIn(min = 96.dp), label = { Text(label) })
                    "select" -> {
                        var open by remember { mutableStateOf(false) }
                        val cur = values[f.name] ?: f.value
                        ExposedDropdownMenuBox(open, { open = it }) {
                            OutlinedTextField(f.options.firstOrNull { it.first == cur }?.second ?: cur, {}, Modifier.fillMaxWidth().menuAnchor(), readOnly = true, label = { Text(label) },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) })
                            ExposedDropdownMenu(open, { open = false }) {
                                f.options.forEach { (v, t) -> DropdownMenuItem(text = { Text(t) }, onClick = { values[f.name] = v; open = false }) }
                            }
                        }
                    }
                    "checkbox" -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable {
                        val on = values.containsKey(f.name).let { has -> if (has) values[f.name] != null else f.checked }
                        values[f.name] = if (on) null else f.value
                    }) {
                        val on = if (values.containsKey(f.name)) values[f.name] != null else f.checked
                        Checkbox(on, { values[f.name] = if (it) f.value else null })
                        Text(label, fontSize = 14.sp)
                    }
                    "radio" -> if (shownRadio.add(f.name)) {
                        val opts = radios[f.name].orEmpty()
                        val cur = values[f.name] ?: opts.firstOrNull { it.checked }?.value
                        Column {
                            opts.forEach { o ->
                                Row(Modifier.fillMaxWidth().clickable { values[f.name] = o.value }, verticalAlignment = Alignment.CenterVertically) {
                                    RadioButton(cur == o.value, { values[f.name] = o.value }); Text(o.label ?: o.value, fontSize = 14.sp)
                                }
                            }
                        }
                    }
                    "file" -> Text("$label：请用网页上传", fontSize = 13.sp, color = cs.onSurfaceVariant)
                    else -> OutlinedTextField(values[f.name] ?: f.value, { values[f.name] = it }, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
                        visualTransformation = if (f.kind == "password") PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                        supportingText = f.hint?.let { h -> { Text(h, fontSize = 11.sp) } })
                }
            }
            if (needsWeb) {
                OutlinedButton(onClick = { Nav.push(Screen.Web(referer, "网页")) }, Modifier.fillMaxWidth()) { Text("这个表单要人机验证或上传文件，用网页提交") }
            } else if (form.method == "get" && onGet != null) {
                Button(onClick = {
                    val q = form.fields.filter { it.kind !in setOf("submit", "button", "radio", "checkbox") }.mapNotNull { f ->
                        val v = values[f.name] ?: f.value
                        if (f.name.isBlank() || v.isBlank()) null else f.name to v
                    } + form.fields.filter { it.kind == "radio" || it.kind == "checkbox" }.mapNotNull { f ->
                        val v = if (values.containsKey(f.name)) values[f.name] else if (f.checked) f.value else null
                        if (v == null || (f.kind == "radio" && v != f.value)) null else f.name to v
                    }.distinct()
                    onGet(SiteForms.getPath(form.action, q))
                }, modifier = Modifier.fillMaxWidth()) { Text("筛选") }
            } else if (form.method == "post" && visible.isNotEmpty()) {
                Button(onClick = {
                    busy = true
                    AppScope.scope.launch {
                        attempt { Api.submitNative(form, values.toMap(), referer) }.onSuccess { r ->
                            say(r.message ?: if (r.ok) "已保存" else "提交失败")
                            if (r.ok) onDone()
                        }.onFailure { say("提交失败：${it.userMessage()}") }
                        busy = false
                    }
                }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "提交中…" else form.submitLabel ?: form.submitter?.second?.takeIf { it.length in 2..8 && it != "1" } ?: "保存") }
            }
        }
    }
}

object SiteForms {
    /** GET 表单：把字段拼成站内路径，比如 /avoid_risk?date=2026-11-08&kind=退市预警 */
    fun getPath(action: String, q: List<Pair<String, String>>): String {
        val base = runCatching { java.net.URI(action) }.getOrNull()?.let { (it.rawPath ?: "/").ifBlank { "/" } } ?: "/"
        if (q.isEmpty()) return base
        return base + "?" + q.joinToString("&") { (k, v) -> java.net.URLEncoder.encode(k, "UTF-8") + "=" + java.net.URLEncoder.encode(v, "UTF-8") }
    }
}
