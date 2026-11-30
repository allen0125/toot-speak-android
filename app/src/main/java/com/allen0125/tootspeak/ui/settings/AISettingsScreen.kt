package com.allen0125.tootspeak.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.allen0125.tootspeak.ai.AIClient
import com.allen0125.tootspeak.ai.AIProviderConfig
import com.allen0125.tootspeak.ai.AIProviderPreset
import com.allen0125.tootspeak.ai.AIWireProtocol
import com.allen0125.tootspeak.ai.OkHttpTransport
import com.allen0125.tootspeak.ai.ResolvedAIConfig
import com.allen0125.tootspeak.ui.LocalAppContainer
import com.allen0125.tootspeak.ui.components.BackButton
import com.allen0125.tootspeak.ui.components.SectionLabel
import com.allen0125.tootspeak.ui.components.SharingPromptDialog
import com.allen0125.tootspeak.ui.components.rememberSharingPrompt
import com.allen0125.tootspeak.ui.theme.LocalStudyColors
import kotlinx.coroutines.launch

/** Editable copy of one provider's settings, saved when switching provider or leaving the screen. */
private class Draft(
    val providerID: String,
    baseURL: String,
    model: String,
    wire: AIWireProtocol,
    jsonMode: Boolean,
    apiKey: String,
) {
    var baseURL by mutableStateOf(baseURL)
    var model by mutableStateOf(model)
    var wire by mutableStateOf(wire)
    var jsonMode by mutableStateOf(jsonMode)
    var apiKey by mutableStateOf(apiKey)
}

@Composable
fun AISettingsScreen(onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val ai = container.ai
    val state by ai.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val study = LocalStudyColors.current
    val sharing = rememberSharingPrompt()

    fun load(id: String): Draft {
        val cfg = ai.config(id)
        return Draft(id, cfg.baseURL, cfg.model, cfg.wire, cfg.jsonMode, ai.apiKey(id))
    }
    var draft by remember { mutableStateOf(load(state.providerID)) }
    var revealKey by remember { mutableStateOf(false) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var modelMenu by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    fun save() {
        val d = draft
        ai.setConfig(AIProviderConfig(d.baseURL.trim(), d.model.trim(), d.wire, d.jsonMode), d.providerID)
        if (d.apiKey != ai.apiKey(d.providerID)) ai.setAPIKey(d.apiKey, d.providerID)
    }
    val saveOnExit by rememberUpdatedState(::save)
    DisposableEffect(Unit) { onDispose { saveOnExit() } }

    val preset = AIProviderPreset.preset(draft.providerID)
    val wire = if (draft.providerID == "custom") draft.wire else preset.wire

    /** Lets "获取模型" work before a model has been chosen. */
    fun draftConfig(): ResolvedAIConfig? {
        if (!com.allen0125.tootspeak.ai.AISettingsStore.isUsableBaseURL(draft.baseURL.trim())) return null
        return ResolvedAIConfig(draft.providerID, preset.name, wire, draft.baseURL.trim(), draft.model.ifBlank { "-" }, draft.apiKey.trim(), draft.jsonMode)
    }

    Scaffold(topBar = { TopAppBar(title = { Text("AI 解析服务") }, navigationIcon = { BackButton(onBack) }) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item { SectionLabel("服务商") }
            items(AIProviderPreset.all, key = { it.id }) { p ->
                val selected = state.providerID == p.id
                val ready = remember(state) { ai.resolve(p.id) != null }
                ListItem(
                    modifier = Modifier.clickable {
                        save()
                        ai.selectProvider(p.id)
                        draft = load(p.id)
                        models = emptyList()
                        result = null
                        revealKey = false
                    },
                    leadingContent = { RadioButton(selected = selected, onClick = null) },
                    headlineContent = { Text(p.name) },
                    supportingContent = {
                        val cfg = ai.config(p.id)
                        val region = if (p.endpoints.size > 1) p.endpoint(cfg.baseURL)?.name else null
                        Text(
                            if (ready) listOfNotNull(cfg.model, region).joinToString(" · ") else if (p.wire == AIWireProtocol.ANTHROPIC) "Anthropic 接口" else "OpenAI 兼容接口",
                            fontFamily = if (ready) FontFamily.Monospace else null,
                        )
                    },
                    trailingContent = { if (ready && !selected) Text("已配置", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline) },
                )
            }

            item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
            item { SectionLabel(preset.name) }
            item {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val endpoint = preset.endpoint(draft.baseURL)
                    val hint = endpoint?.keyHint ?: preset.note.ifEmpty { preset.defaultEndpoint?.keyHint ?: "" }
                    if (hint.isNotEmpty()) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                    if (preset.endpoints.size > 1) {
                        Text(preset.endpointLabel, style = MaterialTheme.typography.labelLarge)
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            preset.endpoints.forEachIndexed { i, e ->
                                SegmentedButton(
                                    selected = endpoint?.id == e.id,
                                    onClick = { draft.baseURL = e.baseURL; models = emptyList(); result = null },
                                    shape = SegmentedButtonDefaults.itemShape(i, preset.endpoints.size),
                                    icon = {},
                                ) { Text(e.name) }
                            }
                        }
                        if (preset.endpointLabel == "区域") {
                            Text("不同区域是两套独立的平台，账号和 API Key 不能混用。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                        }
                    }

                    OutlinedTextField(
                        value = draft.apiKey,
                        onValueChange = { draft.apiKey = it },
                        label = { Text(if (preset.keyRequired) "API Key" else "API Key（可选）") },
                        singleLine = true,
                        visualTransformation = if (revealKey) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                        trailingIcon = {
                            IconButton(onClick = { revealKey = !revealKey }) {
                                Icon(if (revealKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, contentDescription = if (revealKey) "隐藏" else "显示")
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    state.keyError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

                    OutlinedTextField(
                        value = draft.baseURL,
                        onValueChange = { draft.baseURL = it },
                        label = { Text("Base URL") },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    if (draft.providerID == "custom") {
                        Text("接口类型", style = MaterialTheme.typography.labelLarge)
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            AIWireProtocol.entries.forEachIndexed { i, w ->
                                SegmentedButton(
                                    selected = draft.wire == w,
                                    onClick = { draft.wire = w },
                                    shape = SegmentedButtonDefaults.itemShape(i, AIWireProtocol.entries.size),
                                    icon = {},
                                ) { Text(w.title) }
                            }
                        }
                    }

                    Box {
                        OutlinedTextField(
                            value = draft.model,
                            onValueChange = { draft.model = it },
                            label = { Text("模型") },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                            trailingIcon = {
                                TextButton(enabled = busy == null, onClick = {
                                    save()
                                    val config = ai.resolve(draft.providerID) ?: draftConfig()
                                    if (config == null) {
                                        result = false to "请先填写 Base URL 和 API Key"
                                        return@TextButton
                                    }
                                    busy = "models"
                                    scope.launch {
                                        runCatching { AIClient(config, OkHttpTransport(container.http)).listModels() }
                                            .onSuccess {
                                                models = it
                                                if (it.isEmpty()) result = false to "服务没有返回模型列表，请手动填写模型 ID" else modelMenu = true
                                            }
                                            .onFailure { result = false to "获取模型失败：${it.message}" }
                                        busy = null
                                    }
                                }) { Text(if (busy == "models") "获取中…" else if (models.isEmpty()) "获取" else "选择") }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        DropdownMenu(expanded = modelMenu, onDismissRequest = { modelMenu = false }, modifier = Modifier.heightIn(max = 360.dp)) {
                            models.forEach { m ->
                                DropdownMenuItem(text = { Text(m, fontFamily = FontFamily.Monospace) }, onClick = { draft.model = m; modelMenu = false })
                            }
                        }
                    }

                    if (wire == AIWireProtocol.OPENAI_COMPATIBLE) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("JSON 模式", style = MaterialTheme.typography.bodyLarge)
                                Text("请求 response_format: json_object；服务不支持时会自动关闭重试", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(checked = draft.jsonMode, onCheckedChange = { draft.jsonMode = it })
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Button(enabled = busy == null, onClick = {
                            save()
                            val config = ai.resolve(draft.providerID)
                            if (config == null) {
                                result = false to "请填写完整：${if (preset.keyRequired) "API Key、" else ""}Base URL 和模型"
                                return@Button
                            }
                            busy = "test"
                            scope.launch {
                                runCatching { AIClient(config, OkHttpTransport(container.http)).ping() }
                                    .onSuccess { result = true to "连接正常 · ${config.model} 回复：${it.take(60)}" }
                                    .onFailure { result = false to (it.message ?: "连接失败") }
                                busy = null
                            }
                        }) {
                            if (busy == "test") CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) else Icon(Icons.Outlined.Bolt, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("测试连接")
                        }
                    }
                    result?.let { (ok, text) ->
                        Text(text, style = MaterialTheme.typography.bodySmall, color = if (ok) study.mastery else MaterialTheme.colorScheme.error)
                    }
                }
            }

            item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
            item { SectionLabel("解析方式") }
            item {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("讲解深度", style = MaterialTheme.typography.bodyLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(0 to "自动", 1 to "初学", 2 to "初中级", 3 to "中高级", 4 to "高级").forEach { (level, title) ->
                            FilterChip(selected = state.explanationLevel == level, onClick = { ai.setExplanationLevel(level) }, label = { Text(title) })
                        }
                    }
                    Text("自动：由 AI 按材料难度判断", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                }
            }
            item {
                ListItem(
                    headlineContent = { Text("导入后自动解析") },
                    supportingContent = { Text("新导入的课程对齐后自动发送给 AI 解析") },
                    trailingContent = {
                        Switch(
                            checked = ai.automaticAnalysisGrantID != null,
                            onCheckedChange = { on ->
                                save()
                                if (!on) {
                                    ai.setAutomaticAnalysis(false)
                                } else if (!ai.isConfigured) {
                                    result = false to "请先填写有效的服务地址、模型和所需的 API Key。"
                                } else {
                                    sharing.request(ai) { ai.setAutomaticAnalysis(true) }
                                }
                            },
                        )
                    },
                )
            }
            state.sharingGrant?.let { grant ->
                item {
                    OutlinedCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                        Column(Modifier.padding(16.dp)) {
                            Text("已允许向 ${grant.recipient.name}（${grant.recipient.baseURL}）发送要解析的课程标题和全文。", style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { ai.revokeLessonSharing() }) { Text("撤回课程文本共享授权", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
            item {
                Column(Modifier.padding(16.dp)) {
                    Text("并发请求 ${state.maxConcurrency}", style = MaterialTheme.typography.bodyLarge)
                    Text("越高越快，但更容易触发服务商限流", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Slider(
                        value = state.maxConcurrency.toFloat(),
                        onValueChange = { ai.setMaxConcurrency(it.toInt()) },
                        valueRange = 1f..4f,
                        steps = 2,
                    )
                }
            }
            item {
                Text(
                    "时间轴对齐在本机完成。API Key 用 Android Keystore 加密保存在本机，只在连接服务时用于身份验证。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
    }
    SharingPromptDialog(sharing, ai)
}
