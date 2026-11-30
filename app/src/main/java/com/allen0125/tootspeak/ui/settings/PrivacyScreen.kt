package com.allen0125.tootspeak.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.allen0125.tootspeak.ui.components.BackButton

private val privacySections = listOf(
    "课程与学习记录" to "Toot Speak 无需注册。你导入的音频和字幕会复制到 App 的课程库。课程、解析笔记、学习进度、听写记录、复述草稿和生词本保存在设备上。开发者没有接收这些内容的服务器，App 也没有广告或行为追踪工具。系统备份是否包含 App 数据取决于你的设备和备份设置；API Key 和离线语音模型不参与备份。",
    "麦克风与语音识别" to "导入课程时，App 在本机用语音识别生成字幕或校准时间轴。默认使用内置的离线模型（Vosk），首次使用需要下载约 40 MB 的英语模型，之后音频完全在设备上处理。你也可以选择 Android 系统的端侧识别；只有在你主动选择「指定的语音服务」时，App 才会把课程音频交给手机厂商或第三方的识别服务，这些服务可能把音频发送到它们的服务器。练习时，只有你开始录音，App 才会使用麦克风。最近一次练习录音保存在缓存中供你回放，下次录音会覆盖它。课程音频和练习录音都不会发送给 AI 解析服务。",
    "可选的 AI 解析" to "你可以自行配置 AI 服务或局域网中的模型。首次向所选服务发送课文前，App 会显示接收方并请求你的同意。导入后自动解析默认关闭。你可以在「设置 › AI 解析服务」中撤回授权，继续使用本地学习功能。解析时，设备直接将课程标题、课文全文和句子编号发送到你配置的服务地址，请求中也包含模型名称、讲解深度和生成笔记所需的指令。练习录音、听写答案、复述草稿和学习统计不随解析请求发送。",
    "API Key" to "API Key 用 Android Keystore 中不可导出的密钥加密后保存在本机。获取模型、测试连接或解析课程时，App 会将已配置的密钥发给对应服务作身份验证。接收服务可以看到 IP 地址等网络连接信息。请在选择服务前了解其数据处理条款。撤回 App 内的授权会停止后续课文发送；对于接收方已经收到的内容，请通过该服务的账户或隐私渠道申请删除。",
    "分享与删除" to "导出课程包时，文件包含合集和课程名称、课程音频、字幕、时间轴及已有的解析笔记。你决定把文件存在哪里，或与谁分享。课程包不包含 API Key、练习录音或个人学习进度。在课程库中删除课程或合集，会删除 App 中相应的课程副本和笔记。要清除所有本地课程和学习记录，请在系统设置中清除 App 数据或卸载 App。",
    "联系开发者" to "如有隐私问题，可以通过项目的 GitHub Issues 联系开发者。该页面公开可见，请勿在留言中附上密钥、私人课文、录音或其他个人信息。",
)

@Composable
fun PrivacyScreen(onBack: () -> Unit) {
    Scaffold(topBar = { TopAppBar(title = { Text("隐私政策") }, navigationIcon = { BackButton(onBack) }) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            privacySections.forEach { (title, body) ->
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private val licenses = listOf(
    "Toot Speak" to "MIT License · Copyright (c) 2026 Allen",
    "ECDICT（离线词典数据）" to "MIT License · Copyright (c) 2025 Linwei",
    "Vosk（离线语音识别）" to "Apache License 2.0 · Alpha Cephei Inc.",
    "vosk-model-small-en-us（英语模型，按需下载）" to "Apache License 2.0 · Alpha Cephei Inc.",
    "JNA" to "Apache License 2.0 / LGPL 2.1",
    "AndroidX、Jetpack Compose、Media3、WorkManager" to "Apache License 2.0 · The Android Open Source Project",
    "Kotlin、kotlinx.coroutines、kotlinx.serialization" to "Apache License 2.0 · JetBrains s.r.o.",
    "OkHttp" to "Apache License 2.0 · Square, Inc.",
    "示例课《A Rainy Morning》" to "原创内容，MIT License；朗读由 CMU Flite 2.2（cmu_us_slt 音色）合成",
)

@Composable
fun LicensesScreen(onBack: () -> Unit) {
    Scaffold(topBar = { TopAppBar(title = { Text("开源许可") }, navigationIcon = { BackButton(onBack) }) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            licenses.forEach { (name, license) ->
                Column {
                    Text(name, style = MaterialTheme.typography.titleSmall)
                    Text(license, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
