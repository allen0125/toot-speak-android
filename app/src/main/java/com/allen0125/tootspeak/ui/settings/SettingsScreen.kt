package com.allen0125.tootspeak.ui.settings

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ColorLens
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.allen0125.tootspeak.BuildConfig
import com.allen0125.tootspeak.data.ThemeMode
import com.allen0125.tootspeak.ui.LocalAppContainer
import com.allen0125.tootspeak.ui.components.BackButton
import com.allen0125.tootspeak.ui.components.SectionLabel
import java.util.Locale

@Composable
fun SettingsScreen(onBack: () -> Unit, onAI: () -> Unit, onSpeech: () -> Unit, onPrivacy: () -> Unit, onLicenses: () -> Unit) {
    val container = LocalAppContainer.current
    val settings by container.settings.state.collectAsStateWithLifecycle()
    val aiState by container.ai.state.collectAsStateWithLifecycle()
    val library by container.library.state.collectAsStateWithLifecycle()
    val aiSummary = remember(aiState) { container.ai.summary }
    val diskMB = remember(library.lessons.size) { container.library.diskUsageMB() }

    Scaffold(topBar = { TopAppBar(title = { Text("设置") }, navigationIcon = { BackButton(onBack) }) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item { SectionLabel("服务") }
            item { NavRow(Icons.Outlined.AutoAwesome, "AI 解析服务", aiSummary, onAI) }
            item { NavRow(Icons.Outlined.GraphicEq, "语音识别与对齐", "${settings.speechEngine.title} · 朗读引擎与厂商兼容", onSpeech) }

            item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
            item { SectionLabel("学习") }
            item {
                ListItem(
                    leadingContent = { Icon(Icons.Outlined.Flag, null) },
                    headlineContent = { Text("每日专注目标") },
                    supportingContent = {
                        val goals = listOf(15, 25, 40, 60)
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                            goals.forEachIndexed { i, mins ->
                                SegmentedButton(
                                    selected = settings.dailyGoalMinutes == mins,
                                    onClick = { container.settings.update { it.copy(dailyGoalMinutes = mins) } },
                                    shape = SegmentedButtonDefaults.itemShape(i, goals.size),
                                    icon = {},
                                ) { Text("${mins}m") }
                            }
                        }
                    },
                )
            }
            item {
                var pause by remember { mutableDoubleStateOf(settings.loopPauseSeconds) }
                ListItem(
                    leadingContent = { Icon(Icons.Outlined.Repeat, null) },
                    headlineContent = { Text("单句循环留白 ${String.format(Locale.US, "%.1f", pause)} 秒") },
                    supportingContent = {
                        Column {
                            Text("听写循环时，每遍之间留给你默写的时间；打字时会自动延后")
                            Slider(
                                value = pause.toFloat(),
                                onValueChange = { pause = (it * 10).toInt() / 10.0 },
                                onValueChangeFinished = { container.settings.update { it.copy(loopPauseSeconds = pause) } },
                                valueRange = 0.5f..4f,
                            )
                        }
                    },
                )
            }

            item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
            item { SectionLabel("外观") }
            item {
                ListItem(
                    leadingContent = { Icon(Icons.Outlined.DarkMode, null) },
                    headlineContent = { Text("主题") },
                    supportingContent = {
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                            ThemeMode.entries.forEachIndexed { i, mode ->
                                SegmentedButton(
                                    selected = settings.themeMode == mode,
                                    onClick = { container.settings.update { it.copy(themeMode = mode) } },
                                    shape = SegmentedButtonDefaults.itemShape(i, ThemeMode.entries.size),
                                    icon = {},
                                ) { Text(mode.title) }
                            }
                        }
                    },
                )
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                item {
                    ListItem(
                        modifier = Modifier.clickable { container.settings.update { it.copy(dynamicColor = !it.dynamicColor) } },
                        leadingContent = { Icon(Icons.Outlined.ColorLens, null) },
                        headlineContent = { Text("动态取色") },
                        supportingContent = { Text("跟随壁纸配色（Material You）") },
                        trailingContent = {
                            Switch(checked = settings.dynamicColor, onCheckedChange = { on -> container.settings.update { it.copy(dynamicColor = on) } })
                        },
                    )
                }
            }

            item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
            item { SectionLabel("课程库") }
            item {
                ListItem(
                    leadingContent = { Icon(Icons.Outlined.Storage, null) },
                    headlineContent = { Text("${library.collections.size} 个合集 · ${library.lessons.size} 课") },
                    supportingContent = { Text("占用 ${String.format(Locale.US, "%.1f", diskMB)} MB，全部保存在本机") },
                )
            }

            item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
            item { SectionLabel("关于") }
            item { NavRow(Icons.Outlined.PrivacyTip, "隐私政策", "课程、录音和学习记录都留在设备上", onPrivacy) }
            item { NavRow(Icons.Outlined.Code, "开源许可", "Toot Speak 以 MIT 许可证开源", onLicenses) }
            item {
                Text(
                    "Toot Speak for Android ${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
    }
}

@Composable
fun NavRow(icon: ImageVector, title: String, detail: String, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = { Icon(icon, null) },
        headlineContent = { Text(title) },
        supportingContent = { Text(detail) },
        trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null) },
    )
}
