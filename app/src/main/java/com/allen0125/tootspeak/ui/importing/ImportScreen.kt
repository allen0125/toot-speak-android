package com.allen0125.tootspeak.ui.importing

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.allen0125.tootspeak.data.LibraryStore
import com.allen0125.tootspeak.importing.ImportItem
import com.allen0125.tootspeak.importing.ImportPlanner
import com.allen0125.tootspeak.importing.LessonTextParser
import com.allen0125.tootspeak.importing.SafFiles
import com.allen0125.tootspeak.importing.SourceFile
import com.allen0125.tootspeak.ui.LocalAppContainer
import com.allen0125.tootspeak.ui.components.SharingPromptDialog
import com.allen0125.tootspeak.ui.components.rememberSharingPrompt
import com.allen0125.tootspeak.ui.library.TextInputDialog
import com.allen0125.tootspeak.ui.theme.StudyType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One folder's worth of lessons, editable before import. */
private class EditableGroup(group: ImportPlanner.Group) {
    val id = group.id
    var name by mutableStateOf(group.name)
    /** null = a new collection named `name` */
    var targetCollectionID by mutableStateOf<String?>(null)
    val items = mutableStateListOf<ImportItem>().apply { addAll(group.items) }
    val orphans = group.orphanTranscripts
    var expanded by mutableStateOf(group.items.size <= 8)
}

@Composable
fun ImportScreen(onDone: () -> Unit, onAISettings: () -> Unit) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val library by container.library.state.collectAsStateWithLifecycle()
    val aiState by container.ai.state.collectAsStateWithLifecycle()
    val aiConfigured = remember(aiState) { container.ai.isConfigured }
    val packActivity by container.importer.packActivity.collectAsStateWithLifecycle()

    val groups = remember { mutableStateListOf<EditableGroup>() }
    var scanning by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var analyzeAfter by remember { mutableStateOf(container.ai.automaticAnalysisGrantID != null) }
    var grantID by remember { mutableStateOf(container.ai.automaticAnalysisGrantID) }
    var renaming by remember { mutableStateOf<Pair<EditableGroup, ImportItem>?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val sharing = rememberSharingPrompt()

    fun titleOf(file: SourceFile): String? =
        SafFiles.readBytes(context, file.ref, 256 * 1024)?.let { LessonTextParser.parseLRC(LessonTextParser.decode(it)).title }

    fun addGroups(newGroups: List<ImportPlanner.Group>) {
        if (newGroups.isEmpty()) {
            message = "没有找到音频文件（支持 MP3、M4A、WAV、AAC、FLAC、OGG 等）"
            return
        }
        message = null
        groups += newGroups.map(::EditableGroup)
    }

    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scanning = true
        scope.launch {
            val planned = withContext(Dispatchers.IO) {
                runCatching {
                    val (rootName, files) = SafFiles.listTree(context, uri)
                    ImportPlanner.scan(rootName, files, ::titleOf)
                }.getOrElse { emptyList() }
            }
            addGroups(planned)
            scanning = false
        }
    }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val group = withContext(Dispatchers.IO) { ImportPlanner.plan(SafFiles.describe(context, uris), ::titleOf) }
            addGroups(if (group.items.isEmpty()) emptyList() else listOf(group))
        }
    }
    val pickPack = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch { if (container.importer.importPack(uri)) onDone() }
    }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    fun startImport() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            // The processing notification shows progress while the app is in the background
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        val total = groups.sumOf { it.items.size }
        importing = 0 to total
        scope.launch {
            var done = 0
            for (g in groups.toList()) {
                if (g.items.isEmpty()) continue
                val collectionID = g.targetCollectionID ?: container.library.createCollection(g.name.ifBlank { LibraryStore.DEFAULT_COLLECTION_NAME }).id
                container.importer.importItems(g.items.toList(), collectionID, if (analyzeAfter) grantID else null) { n ->
                    importing = (done + n) to total
                }
                done += g.items.size
            }
            importing = null
            onDone()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("导入课程") },
                navigationIcon = { IconButton(onClick = onDone) { Icon(Icons.Filled.Close, contentDescription = "关闭") } },
                actions = {
                    if (groups.isNotEmpty()) {
                        TextButton(onClick = ::startImport, enabled = importing == null && groups.any { it.items.isNotEmpty() }) {
                            Text("导入 ${groups.sumOf { it.items.size }} 课")
                        }
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            importing?.let { (done, total) ->
                item {
                    Column {
                        LinearProgressIndicator(progress = { if (total == 0) 0f else done / total.toFloat() }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(4.dp))
                        Text("正在复制 $done / $total", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            if (scanning || packActivity != null) {
                item {
                    Column {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Spacer(Modifier.height(4.dp))
                        Text(packActivity ?: "正在读取文件夹…", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            if (groups.isEmpty()) {
                item {
                    Text(
                        "选一个文件夹，其中每个装有音频的文件夹会成为一个合集，比如「第二册」「第三册」。音频会和同名或同编号的 LRC / TXT 字幕自动配对；没有字幕的用语音识别生成文本。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                item { SourceOption(Icons.Outlined.FolderOpen, "选择文件夹", "整本书或多本书，一次导入") { pickFolder.launch(null) } }
                item {
                    SourceOption(Icons.Outlined.AudioFile, "选择音频和字幕文件", "可多选，音频与 LRC / TXT 自动配对") {
                        pickFiles.launch(arrayOf("audio/*", "video/mp4", "text/*", "application/octet-stream"))
                    }
                }
                item { SourceOption(Icons.Outlined.Inventory2, "导入课程包（.tootpack）", "Toot Speak 导出的合集，含音频、时间轴和笔记") { pickPack.launch(arrayOf("*/*")) } }
            }
            message?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }

            items(groups, key = { it.id }) { group ->
                GroupCard(
                    group = group,
                    collections = library.collections.map { it.id to it.name },
                    onRemoveGroup = { groups.remove(group) },
                    onRename = { renaming = group to it },
                )
            }

            if (groups.isNotEmpty()) {
                item {
                    OutlinedCard(Modifier.fillMaxWidth()) {
                        ListItem(
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            headlineContent = { Text("导入后用 AI 解析") },
                            supportingContent = {
                                Text(if (aiConfigured) container.ai.summary else "先在设置中配置 AI 服务")
                            },
                            trailingContent = {
                                Switch(
                                    checked = analyzeAfter && aiConfigured,
                                    onCheckedChange = { on ->
                                        if (!aiConfigured) {
                                            onAISettings()
                                        } else if (on) {
                                            sharing.request(container.ai) { id -> grantID = id; analyzeAfter = true }
                                        } else {
                                            analyzeAfter = false
                                        }
                                    },
                                )
                            },
                        )
                    }
                }
                item {
                    Text(
                        "时间轴在本机用语音识别校准，音频不会上传；AI 解析只发送课文文本。处理按顺序排队，离开 App 也会继续，关掉后再打开会接着做。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { pickFolder.launch(null) }) { Text("再加一个文件夹") }
                        TextButton(onClick = { pickFiles.launch(arrayOf("audio/*", "video/mp4", "text/*", "application/octet-stream")) }) { Text("再加文件") }
                    }
                }
            }
        }
    }

    SharingPromptDialog(sharing, container.ai)

    renaming?.let { (group, item) ->
        TextInputDialog("课程名称", "标题", item.title, onDismiss = { renaming = null }) { title ->
            val idx = group.items.indexOfFirst { it.id == item.id }
            if (idx >= 0) group.items[idx] = item.copy(title = title.trim())
            renaming = null
        }
    }
}

@Composable
private fun SourceOption(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, detail: String, onClick: () -> Unit) {
    OutlinedCard(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        ListItem(
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            leadingContent = { Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            headlineContent = { Text(title) },
            supportingContent = { Text(detail) },
        )
    }
}

@Composable
private fun GroupCard(
    group: EditableGroup,
    collections: List<Pair<String, String>>,
    onRemoveGroup: () -> Unit,
    onRename: (ImportItem) -> Unit,
) {
    var targetMenu by remember { mutableStateOf(false) }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (group.targetCollectionID == null) {
                    OutlinedTextField(
                        value = group.name,
                        onValueChange = { group.name = it },
                        label = { Text("新合集名称") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Text(
                        "放入「${collections.firstOrNull { it.first == group.targetCollectionID }?.second ?: ""}」",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                }
                Box {
                    IconButton(onClick = { targetMenu = true }) { Icon(Icons.Filled.ArrowDropDown, contentDescription = "合集选项") }
                    DropdownMenu(expanded = targetMenu, onDismissRequest = { targetMenu = false }) {
                        DropdownMenuItem(text = { Text("新建合集") }, onClick = { group.targetCollectionID = null; targetMenu = false })
                        if (collections.isNotEmpty()) HorizontalDivider()
                        collections.forEach { (id, name) ->
                            DropdownMenuItem(text = { Text("放入「$name」") }, onClick = { group.targetCollectionID = id; targetMenu = false })
                        }
                        HorizontalDivider()
                        DropdownMenuItem(text = { Text("不导入这一组") }, onClick = { targetMenu = false; onRemoveGroup() })
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            val shown = if (group.expanded) group.items else group.items.take(6)
            shown.forEach { item ->
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    headlineContent = { Text(item.title, style = StudyType.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = {
                        Text(
                            item.transcript?.let { "${item.audio.name} ＋ ${it.name}" } ?: "${item.audio.name} · 无字幕，用语音识别生成",
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    },
                    trailingContent = {
                        Row {
                            IconButton(onClick = { onRename(item) }) { Icon(Icons.Outlined.Edit, contentDescription = "改名") }
                            IconButton(onClick = { group.items.remove(item) }) { Icon(Icons.Outlined.RemoveCircleOutline, contentDescription = "移除") }
                        }
                    },
                )
            }
            if (!group.expanded && group.items.size > shown.size) {
                TextButton(onClick = { group.expanded = true }) { Text("显示全部 ${group.items.size} 课") }
            }
            if (group.orphans.isNotEmpty()) {
                Spacer(Modifier.width(4.dp))
                Text(
                    "没有配对到音频、已忽略的字幕：${group.orphans.joinToString("、")}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

