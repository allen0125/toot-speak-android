package com.allen0125.tootspeak.ui.library

import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.allen0125.tootspeak.importing.CoursePack
import com.allen0125.tootspeak.importing.ImportCoordinator
import com.allen0125.tootspeak.model.LearningStage
import com.allen0125.tootspeak.model.Lesson
import com.allen0125.tootspeak.model.LessonProgress
import com.allen0125.tootspeak.ui.LocalAppContainer
import com.allen0125.tootspeak.ui.components.EmptyState
import com.allen0125.tootspeak.ui.components.SharingPromptDialog
import com.allen0125.tootspeak.ui.components.rememberSharingPrompt
import com.allen0125.tootspeak.ui.theme.LocalStudyColors
import com.allen0125.tootspeak.ui.theme.StudyType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private sealed interface LibraryDialog {
    data class RenameLesson(val lesson: Lesson) : LibraryDialog
    data class MoveLesson(val lesson: Lesson) : LibraryDialog
    data class DeleteLesson(val lesson: Lesson) : LibraryDialog
    data class RenameCollection(val id: String, val name: String) : LibraryDialog
    data class DeleteCollection(val id: String, val name: String) : LibraryDialog
    data class Exported(val file: File) : LibraryDialog
}

@Composable
fun LibraryScreen(
    onOpenLesson: (String) -> Unit,
    onImport: () -> Unit,
    onSettings: () -> Unit,
    onAISettings: () -> Unit,
) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val library by container.library.state.collectAsStateWithLifecycle()
    val activity by container.activity.state.collectAsStateWithLifecycle()
    val phases by container.importer.phases.collectAsStateWithLifecycle()
    val packActivity by container.importer.packActivity.collectAsStateWithLifecycle()
    val settings by container.settings.state.collectAsStateWithLifecycle()
    val aiState by container.ai.state.collectAsStateWithLifecycle()
    val aiConfigured = remember(aiState) { container.ai.isConfigured }

    var selectedCollection by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var dialog by remember { mutableStateOf<LibraryDialog?>(null) }
    var collectionMenu by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val sharing = rememberSharingPrompt()
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    // One-off messages from imports and course packs
    LaunchedEffect(Unit) {
        container.importer.lastMessage.collect { msg -> if (msg != null) { snackbar.showSnackbar(msg); container.importer.lastMessage.value = null } }
    }
    LaunchedEffect(Unit) {
        container.importer.notice.collect { msg -> if (msg != null) { snackbar.showSnackbar(msg); container.importer.notice.value = null } }
    }
    // A collection that was deleted elsewhere
    if (selectedCollection != null && library.collection(selectedCollection!!) == null) selectedCollection = null

    val lessons = library.search(query, selectedCollection)
    val lastLesson = library.lesson(settings.lastActiveLessonID)

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(CoursePack.MIME_TYPE)) { uri ->
        val exported = (dialog as? LibraryDialog.Exported)?.file
        dialog = null
        if (uri != null && exported != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching { context.contentResolver.openOutputStream(uri)?.use { out -> exported.inputStream().use { it.copyTo(out) } } }.isSuccess
                }
                snackbar.showSnackbar(if (ok) "课程包已保存" else "保存失败")
            }
        }
    }

    fun requestAnalysis(lesson: Lesson) {
        if (!aiConfigured) {
            onAISettings()
            return
        }
        sharing.request(container.ai) { grant -> container.importer.analyze(lesson.id, grant) }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text("Toot Speak", style = StudyType.title.copy(fontSize = MaterialTheme.typography.titleLarge.fontSize)) },
                actions = {
                    IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, contentDescription = "设置") }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        floatingActionButton = {
            if (library.lessons.isNotEmpty()) {
                ExtendedFloatingActionButton(
                    onClick = onImport,
                    icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                    text = { Text("导入") },
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            packActivity?.let { label ->
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            }
            if (library.lessons.isEmpty()) {
                EmptyState(
                    icon = Icons.AutoMirrored.Outlined.LibraryBooks,
                    title = "导入你的第一课",
                    message = "选一个装着英语音频的文件夹，或单独挑选音频和 LRC / TXT 字幕。没有字幕的音频会在本机用语音识别生成文本。",
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onImport) {
                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("导入课程")
                        }
                        OutlinedButton(onClick = {
                            scope.launch { container.importer.importPack { context.assets.open("sample/TootSpeak-Sample.${CoursePack.FILE_EXTENSION}") } }
                        }) {
                            Icon(Icons.Outlined.School, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("试一堂示例课")
                        }
                    }
                }
                return@Column
            }

            LazyColumn(contentPadding = PaddingValues(bottom = 96.dp), modifier = Modifier.fillMaxSize()) {
                item(key = "search") {
                    SearchField(query, { query = it }, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                }
                item(key = "collections") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LazyRow(
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            item {
                                FilterChip(selected = selectedCollection == null, onClick = { selectedCollection = null }, label = { Text("全部 ${library.lessons.size}") })
                            }
                            items(library.collections, key = { it.id }) { c ->
                                val count = library.lessons.count { it.collectionID == c.id }
                                FilterChip(
                                    selected = selectedCollection == c.id,
                                    onClick = { selectedCollection = c.id },
                                    label = { Text("${c.name} $count") },
                                )
                            }
                        }
                        val selected = selectedCollection?.let { library.collection(it) }
                        if (selected != null) {
                            Box {
                                IconButton(onClick = { collectionMenu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "合集操作") }
                                DropdownMenu(expanded = collectionMenu, onDismissRequest = { collectionMenu = false }) {
                                    DropdownMenuItem(
                                        text = { Text("重命名合集") },
                                        leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                                        onClick = { collectionMenu = false; dialog = LibraryDialog.RenameCollection(selected.id, selected.name) },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("导出课程包") },
                                        leadingIcon = { Icon(Icons.Outlined.Inventory2, null) },
                                        onClick = {
                                            collectionMenu = false
                                            scope.launch {
                                                runCatching { container.importer.exportPack(selected.id) }
                                                    .onSuccess { dialog = LibraryDialog.Exported(it) }
                                                    .onFailure { snackbar.showSnackbar("导出失败：${it.message}") }
                                            }
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("删除合集") },
                                        leadingIcon = { Icon(Icons.Outlined.Delete, null) },
                                        onClick = { collectionMenu = false; dialog = LibraryDialog.DeleteCollection(selected.id, selected.name) },
                                    )
                                }
                            }
                        }
                    }
                }
                if (lastLesson != null && query.isBlank() && selectedCollection == null) {
                    item(key = "continue") {
                        ContinueCard(
                            lesson = lastLesson,
                            collectionName = library.collection(lastLesson.collectionID)?.name,
                            progress = activity.progress(lastLesson.id),
                            onOpen = { onOpenLesson(lastLesson.id) },
                        )
                    }
                }
                val pending = phases.count { it.value.isActive }
                if (pending > 0) {
                    item(key = "pending") {
                        Text(
                            "$pending 课正在排队处理，离开 App 也会继续",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                }
                if (lessons.isEmpty()) {
                    item(key = "none") {
                        Text(
                            "没有符合「$query」的课程",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(24.dp),
                        )
                    }
                }
                items(lessons, key = { it.id }) { lesson ->
                    LessonRow(
                        lesson = lesson,
                        collectionName = if (selectedCollection == null) library.collection(lesson.collectionID)?.name else null,
                        progress = activity.progress(lesson.id),
                        phase = phases[lesson.id],
                        aiConfigured = aiConfigured,
                        onOpen = { onOpenLesson(lesson.id) },
                        onAnalyze = { requestAnalysis(lesson) },
                        onRealign = { container.importer.realign(lesson.id) },
                        onRename = { dialog = LibraryDialog.RenameLesson(lesson) },
                        onMove = { dialog = LibraryDialog.MoveLesson(lesson) },
                        onDelete = { dialog = LibraryDialog.DeleteLesson(lesson) },
                    )
                }
            }
        }
    }

    SharingPromptDialog(sharing, container.ai)

    when (val d = dialog) {
        is LibraryDialog.RenameLesson -> TextInputDialog("重命名课程", "标题", d.lesson.title, onDismiss = { dialog = null }) {
            container.library.renameLesson(d.lesson.id, it)
            dialog = null
        }
        is LibraryDialog.RenameCollection -> TextInputDialog("重命名合集", "合集名称", d.name, onDismiss = { dialog = null }) {
            container.library.renameCollection(d.id, it)
            dialog = null
        }
        is LibraryDialog.DeleteLesson -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("删除这一课？") },
            text = { Text("学习记录会保留，但音频、文本和 AI 解析会从本机删除。") },
            confirmButton = {
                TextButton(onClick = { container.library.deleteLesson(d.lesson.id); dialog = null }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("取消") } },
        )
        is LibraryDialog.DeleteCollection -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("删除整个合集？") },
            text = { Text("「${d.name}」中的所有课程、音频和 AI 解析都会从本机删除。学习记录会保留。") },
            confirmButton = {
                TextButton(onClick = { container.library.deleteCollection(d.id); selectedCollection = null; dialog = null }) {
                    Text("删除合集", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("取消") } },
        )
        is LibraryDialog.MoveLesson -> {
            var target by remember(d) { mutableStateOf(d.lesson.collectionID) }
            AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text("移到合集") },
                text = {
                    Column {
                        library.collections.forEach { c ->
                            Row(
                                Modifier.fillMaxWidth().selectable(selected = target == c.id, onClick = { target = c.id }, role = Role.RadioButton).padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = target == c.id, onClick = null)
                                Spacer(Modifier.width(12.dp))
                                Text(c.name)
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { container.library.moveLesson(d.lesson.id, target); dialog = null }) { Text("移动") } },
                dismissButton = { TextButton(onClick = { dialog = null }) { Text("取消") } },
            )
        }
        is LibraryDialog.Exported -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("课程包已生成") },
            text = { Text("${d.file.name}\n${"%.1f".format(d.file.length() / 1_048_576.0)} MB · 包含音频、时间轴和精析笔记，不含学习记录和 API Key。可以分享给他人，或保存到文件。") },
            confirmButton = { TextButton(onClick = { shareFile(context, d.file); dialog = null }) { Text("分享") } },
            dismissButton = { TextButton(onClick = { saveLauncher.launch(d.file.name) }) { Text("保存到文件") } },
        )
        null -> Unit
    }
}

private fun shareFile(context: Context, file: File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND)
        .setType(CoursePack.MIME_TYPE)
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, "分享课程包"))
}

@Composable
private fun SearchField(query: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    TextField(
        value = query,
        onValueChange = onChange,
        modifier = modifier.fillMaxWidth(),
        placeholder = { Text("搜索标题或课文内容") },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) IconButton(onClick = { onChange("") }) { Icon(Icons.Filled.Close, contentDescription = "清除") }
        },
        singleLine = true,
        shape = CircleShape,
        colors = TextFieldDefaults.colors(
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
    )
}

@Composable
private fun ContinueCard(lesson: Lesson, collectionName: String?, progress: LessonProgress, onOpen: () -> Unit) {
    val study = LocalStudyColors.current
    ElevatedCard(onClick = onOpen, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Column(Modifier.padding(20.dp)) {
            Text("继续学习", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(6.dp))
            Text(lesson.title, style = StudyType.title.copy(fontSize = MaterialTheme.typography.headlineSmall.fontSize), maxLines = 2, overflow = TextOverflow.Ellipsis)
            val sub = listOfNotNull(lesson.subtitle.ifEmpty { null }, collectionName).joinToString(" · ")
            if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                    LearningStage.entries.forEach { stage ->
                        val done = stage in progress.completedStages
                        Text(
                            stage.tabLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (done) study.mastery else MaterialTheme.colorScheme.outline,
                        )
                    }
                }
                FilledTonalButton(onClick = onOpen) { Text("继续") }
            }
        }
    }
}

@Composable
private fun LessonRow(
    lesson: Lesson,
    collectionName: String?,
    progress: LessonProgress,
    phase: ImportCoordinator.Phase?,
    aiConfigured: Boolean,
    onOpen: () -> Unit,
    onAnalyze: () -> Unit,
    onRealign: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val study = LocalStudyColors.current
    ListItem(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(44.dp)) {
                CircularProgressIndicator(
                    progress = { progress.masteryPercentage.toFloat() },
                    modifier = Modifier.size(44.dp),
                    color = study.mastery,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    strokeWidth = 3.dp,
                )
                Text("${lesson.order}", style = StudyType.counter)
            }
        },
        headlineContent = { Text(lesson.title, style = StudyType.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Column {
                val meta = listOfNotNull(
                    lesson.subtitle.ifEmpty { null },
                    collectionName,
                    lesson.formattedDuration,
                    if (lesson.nativeWPM > 0) "${lesson.nativeWPM} WPM" else null,
                ).joinToString(" · ")
                Text(meta, maxLines = 1, overflow = TextOverflow.Ellipsis)
                when {
                    phase != null && phase.isActive -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(phase.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    phase is ImportCoordinator.Phase.Failed ->
                        Text(phase.message, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error, maxLines = 2)
                    !lesson.hasStudyNotes ->
                        Text("待 AI 解析", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline)
                }
            }
        },
        trailingContent = {
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "课程操作") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(if (aiConfigured) (if (lesson.hasStudyNotes) "重新 AI 解析" else "AI 解析本课") else "配置 AI 解析…") },
                        leadingIcon = { Icon(Icons.Outlined.AutoAwesome, null) },
                        onClick = { menu = false; onAnalyze() },
                    )
                    DropdownMenuItem(text = { Text("重新对齐时间轴") }, leadingIcon = { Icon(Icons.Outlined.Sync, null) }, onClick = { menu = false; onRealign() })
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("重命名") }, leadingIcon = { Icon(Icons.Outlined.Edit, null) }, onClick = { menu = false; onRename() })
                    DropdownMenuItem(text = { Text("移到合集…") }, leadingIcon = { Icon(Icons.AutoMirrored.Outlined.DriveFileMove, null) }, onClick = { menu = false; onMove() })
                    DropdownMenuItem(text = { Text("删除") }, leadingIcon = { Icon(Icons.Outlined.Delete, null) }, onClick = { menu = false; onDelete() })
                }
            }
        },
    )
}

@Composable
fun TextInputDialog(title: String, label: String, initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text(label) }, singleLine = true) },
        confirmButton = { TextButton(onClick = { onConfirm(text) }, enabled = text.isNotBlank()) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
