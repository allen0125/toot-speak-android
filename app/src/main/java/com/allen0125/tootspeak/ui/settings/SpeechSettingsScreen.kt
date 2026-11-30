package com.allen0125.tootspeak.ui.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatteryAlert
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.allen0125.tootspeak.data.AppSettingsState
import com.allen0125.tootspeak.data.SpeechEnginePreference
import com.allen0125.tootspeak.speech.RecognitionServiceCatalog
import com.allen0125.tootspeak.speech.SpeechDiagnostics
import com.allen0125.tootspeak.speech.SystemSpeechEngine
import com.allen0125.tootspeak.speech.VoskModelManager
import com.allen0125.tootspeak.ui.LocalAppContainer
import com.allen0125.tootspeak.ui.components.BackButton
import com.allen0125.tootspeak.ui.components.SectionLabel
import com.allen0125.tootspeak.ui.theme.LocalStudyColors
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun SpeechSettingsScreen(onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by container.settings.state.collectAsStateWithLifecycle()
    val model by container.vosk.state.collectAsStateWithLifecycle()
    val tts by container.speaker.status.collectAsStateWithLifecycle()
    val study = LocalStudyColors.current
    val profile = remember { RecognitionServiceCatalog.profile(context) }

    var englishPack by remember { mutableStateOf<String?>(null) }
    var diagnostics by remember { mutableStateOf<List<SpeechDiagnostics.Report>?>(null) }
    var diagnosticsStatus by remember { mutableStateOf<String?>(null) }
    var showMirror by remember { mutableStateOf(false) }
    var mirror by remember { mutableStateOf(settings.voskModelURL) }

    val importModel = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch { container.vosk.importZip(uri) }
    }
    LaunchedEffect(Unit) {
        container.vosk.refresh()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && profile.onDeviceAvailable) {
            val support = SystemSpeechEngine.checkOnDeviceSupport(context, settings.speechLanguage)
            englishPack = when {
                support == null -> "无法查询语音包状态"
                support.hasEnglish -> "已安装英语离线语音包：${support.installed.filter { it.startsWith("en") }.joinToString()}"
                support.pending.any { it.startsWith("en") } -> "英语离线语音包正在下载"
                support.downloadable.any { it.startsWith("en") } -> "可以下载英语离线语音包"
                else -> "系统端侧识别不支持英语"
            }
        }
    }

    fun update(transform: (AppSettingsState) -> AppSettingsState) = container.settings.update(transform)

    Scaffold(topBar = { TopAppBar(title = { Text("语音识别与对齐") }, navigationIcon = { BackButton(onBack) }) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item {
                Text(
                    "导入时，Toot Speak 用语音识别把每一句重新对准音频，修正 LRC 的时间偏差；没有字幕的音频也靠它生成文本。不同品牌手机的语音服务差别很大，这里可以选择用哪一种。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }

            // Device and vendor advice
            item { SectionLabel("本机") }
            item {
                ListItem(
                    leadingContent = { Icon(Icons.Outlined.PhoneAndroid, null) },
                    headlineContent = { Text(profile.model) },
                    supportingContent = { Text("${profile.vendor.display} · Android ${Build.VERSION.RELEASE}（API ${profile.sdkInt}）") },
                )
            }
            item {
                OutlinedCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    Text(RecognitionServiceCatalog.advice(profile.vendor), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp))
                }
            }
            item {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Capability("系统端侧识别", profile.onDeviceAvailable, if (profile.onDeviceAvailable) englishPack else "此设备没有提供")
                    Capability("识别音频文件", profile.fileInputSupported, if (profile.fileInputSupported) "Android 13+ 可把音频直接交给系统识别" else "需要 Android 13 或更高版本")
                    Capability("逐词时间戳", profile.wordTimingSupported, if (profile.wordTimingSupported) "Android 14+ 返回每个词的时间" else "按句内静音估算词的位置")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && profile.onDeviceAvailable && englishPack?.startsWith("已安装") != true) {
                        TextButton(onClick = { SystemSpeechEngine.downloadOnDeviceModel(context, settings.speechLanguage) }) { Text("下载英语离线语音包") }
                    }
                }
            }

            // Engine choice
            item { HorizontalDivider() }
            item { SectionLabel("识别引擎") }
            items(SpeechEnginePreference.entries, key = { it.name }) { pref ->
                val enabled = when (pref) {
                    SpeechEnginePreference.SYSTEM_ON_DEVICE -> profile.onDeviceAvailable && profile.fileInputSupported
                    SpeechEnginePreference.VENDOR_SERVICE -> profile.fileInputSupported && profile.services.isNotEmpty()
                    else -> true
                }
                ListItem(
                    modifier = Modifier.selectable(selected = settings.speechEngine == pref, enabled = enabled, role = Role.RadioButton) {
                        update { it.copy(speechEngine = pref) }
                    },
                    leadingContent = { RadioButton(selected = settings.speechEngine == pref, onClick = null, enabled = enabled) },
                    headlineContent = { Text(pref.title, color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline) },
                    supportingContent = { Text(pref.detail) },
                )
            }
            if (settings.speechEngine == SpeechEnginePreference.VENDOR_SERVICE) {
                item {
                    Text(
                        "请选择要使用的语音服务。厂商服务可能把音频上传到它的服务器，部分服务会忽略音频文件而打开麦克风；识别结果和字幕差异太大时，会自动改用内置离线模型或保留原时间轴。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
                items(profile.services, key = { it.flattened }) { service ->
                    ListItem(
                        modifier = Modifier.selectable(selected = settings.speechService == service.flattened, role = Role.RadioButton) {
                            update { it.copy(speechService = service.flattened) }
                        },
                        leadingContent = { RadioButton(selected = settings.speechService == service.flattened, onClick = null) },
                        headlineContent = { Text(service.label) },
                        supportingContent = { Text(listOfNotNull(service.vendorLabel, if (service.isDefault) "系统默认" else null, service.component.packageName).joinToString(" · ")) },
                    )
                }
            }
            if (profile.services.isNotEmpty() && settings.speechEngine != SpeechEnginePreference.VENDOR_SERVICE) {
                item {
                    Text(
                        "本机检测到的语音服务：" + profile.services.joinToString("、") { "${it.label}（${it.vendorLabel}）" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
            }

            // Offline model
            item { HorizontalDivider(Modifier.padding(top = 8.dp)) }
            item { SectionLabel("内置离线模型（Vosk 英语）") }
            item {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (val s = model) {
                        VoskModelManager.State.NotInstalled -> Text("未下载 · 约 40 MB，下载一次即可离线使用", style = MaterialTheme.typography.bodyMedium)
                        is VoskModelManager.State.Downloading -> {
                            Text("正在下载 ${String.format(Locale.US, "%.1f", s.receivedMB)} MB", style = MaterialTheme.typography.bodyMedium)
                            if (s.fraction != null) LinearProgressIndicator(progress = { s.fraction.toFloat() }, modifier = Modifier.fillMaxWidth())
                            else LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                        VoskModelManager.State.Installing -> {
                            Text("正在解压…", style = MaterialTheme.typography.bodyMedium)
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                        is VoskModelManager.State.Installed -> Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.CheckCircle, null, tint = study.mastery, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("已安装 · ${String.format(Locale.US, "%.0f", s.sizeMB)} MB", style = MaterialTheme.typography.bodyMedium)
                        }
                        is VoskModelManager.State.Failed -> Text(s.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    }
                    val busy = model is VoskModelManager.State.Downloading || model is VoskModelManager.State.Installing
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (model !is VoskModelManager.State.Installed) {
                            Button(enabled = !busy, onClick = { scope.launch { container.vosk.download(settings.voskModelURL) } }) {
                                Icon(Icons.Outlined.Download, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("下载模型")
                            }
                        }
                        OutlinedButton(enabled = !busy, onClick = { importModel.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) }) {
                            Icon(Icons.Outlined.FileOpen, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("从 zip 导入")
                        }
                        if (model is VoskModelManager.State.Installed) {
                            TextButton(onClick = { container.vosk.delete() }) { Text("删除模型", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                    TextButton(onClick = { showMirror = !showMirror }) { Text(if (showMirror) "收起下载地址" else "更换下载地址（镜像）") }
                    if (showMirror) {
                        OutlinedTextField(
                            value = mirror,
                            onValueChange = { mirror = it },
                            label = { Text("模型 zip 地址") },
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row {
                            TextButton(onClick = { update { it.copy(voskModelURL = mirror.trim()) } }) { Text("保存") }
                            TextButton(onClick = {
                                mirror = AppSettingsState.DEFAULT_VOSK_MODEL_URL
                                update { it.copy(voskModelURL = AppSettingsState.DEFAULT_VOSK_MODEL_URL) }
                            }) { Text("恢复默认") }
                        }
                    }
                    Text(
                        "模型来自 alphacephei.com 的 vosk-model-small-en-us（Apache 2.0）。也可以在电脑上下载同一个 zip，再从文件导入。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
            }

            // Language
            item { HorizontalDivider(Modifier.padding(top = 8.dp)) }
            item { SectionLabel("系统识别语言") }
            item {
                val langs = listOf("en-GB" to "英式英语", "en-US" to "美式英语")
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    langs.forEachIndexed { i, (tag, title) ->
                        SegmentedButton(
                            selected = settings.speechLanguage == tag,
                            onClick = { update { it.copy(speechLanguage = tag) } },
                            shape = SegmentedButtonDefaults.itemShape(i, langs.size),
                            icon = {},
                        ) { Text(title) }
                    }
                }
            }

            // Test on the sample lesson
            item { HorizontalDivider(Modifier.padding(top = 16.dp)) }
            item { SectionLabel("测试") }
            item {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(enabled = diagnosticsStatus == null, onClick = {
                        diagnostics = null
                        scope.launch {
                            diagnosticsStatus = "准备中…"
                            val plan = container.speech.plan(settings)
                            diagnostics = if (plan.engines.isEmpty()) {
                                listOf(SpeechDiagnostics.Report("无可用引擎", 0, null, 0.0, "", plan.unavailableReason))
                            } else {
                                runCatching { SpeechDiagnostics.run(context, plan) { diagnosticsStatus = it } }
                                    .getOrElse { listOf(SpeechDiagnostics.Report("测试失败", 0, null, 0.0, "", it.message)) }
                            }
                            diagnosticsStatus = null
                        }
                    }) {
                        Icon(Icons.Outlined.Science, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("用示例课测试识别")
                    }
                    diagnosticsStatus?.let {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(it, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    diagnostics?.forEach { r ->
                        OutlinedCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(r.engine, style = MaterialTheme.typography.titleSmall)
                                if (r.error != null) {
                                    Text(r.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                                } else {
                                    val pct = ((r.coverage ?: 0.0) * 100).toInt()
                                    Text(
                                        "识别 ${r.words} 个词 · 与原文匹配 $pct% · 用时 ${String.format(Locale.US, "%.1f", r.seconds)} 秒",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (pct >= 50) study.mastery else MaterialTheme.colorScheme.error,
                                    )
                                    if (r.sample.isNotEmpty()) Text("“${r.sample}…”", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }

            // Text to speech
            item { HorizontalDivider(Modifier.padding(top = 16.dp)) }
            item { SectionLabel("单词朗读（TTS）") }
            item {
                ListItem(
                    leadingContent = { Icon(Icons.Outlined.RecordVoiceOver, null) },
                    headlineContent = { Text(if (tts.ready) "${tts.engineLabel} · ${tts.locale?.displayName}" else tts.engineLabel) },
                    supportingContent = if (tts.note != null) { { Text(tts.note.orEmpty()) } } else null,
                    trailingContent = { if (tts.ready) TextButton(onClick = { container.speaker.speak("Good morning. Shall we begin?") }) { Text("试听") } },
                )
            }
            item {
                TextButton(onClick = { openSettings(context, Intent("com.android.settings.TTS_SETTINGS")) }, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text("打开系统文字转语音设置")
                }
            }

            // Background processing on aggressive ROMs
            item { HorizontalDivider(Modifier.padding(top = 8.dp)) }
            item { SectionLabel("后台处理") }
            item {
                val pm = context.getSystemService(PowerManager::class.java)
                val exempt = pm?.isIgnoringBatteryOptimizations(context.packageName) == true
                ListItem(
                    leadingContent = { Icon(if (exempt) Icons.Outlined.CheckCircle else Icons.Outlined.BatteryAlert, null) },
                    headlineContent = { Text(if (exempt) "已允许后台运行" else "系统可能暂停后台处理") },
                    supportingContent = {
                        Text("批量导入时，对齐和 AI 解析在后台排队进行。小米、华为、荣耀、OPPO、vivo 等系统会积极清理后台任务，建议在电池设置中把 Toot Speak 设为「无限制 / 允许后台活动」。被暂停的任务会在下次打开 App 时继续。")
                    },
                )
            }
            item {
                Row(Modifier.padding(horizontal = 8.dp)) {
                    TextButton(onClick = { openSettings(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }) { Text("电池优化设置") }
                    TextButton(onClick = {
                        openSettings(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()))
                    }) { Text("应用信息") }
                }
            }
            item { Spacer(Modifier.padding(24.dp)) }
        }
    }
}

@Composable
private fun Capability(title: String, available: Boolean, detail: String?) {
    val study = LocalStudyColors.current
    Row(verticalAlignment = Alignment.Top) {
        Icon(
            if (available) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
            contentDescription = if (available) "可用" else "不可用",
            tint = if (available) study.mastery else MaterialTheme.colorScheme.outline,
            modifier = Modifier.size(18.dp).padding(top = 2.dp),
        )
        Spacer(Modifier.width(8.dp))
        Column {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

private fun openSettings(context: android.content.Context, intent: Intent) {
    try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        // Some ROMs remove these screens; fall back to the app's own settings page
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
}

