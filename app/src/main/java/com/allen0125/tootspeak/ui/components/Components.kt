package com.allen0125.tootspeak.ui.components

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.allen0125.tootspeak.ai.AIRecipient
import com.allen0125.tootspeak.ai.AISettingsStore

@Composable
fun BackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
    }
}

/** Small all-caps-style label above a group, Material "list subheader" style. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actions: @Composable () -> Unit = {},
) {
    Column(
        modifier = modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        actions()
    }
}

val ScreenPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)

// MARK: - Consent before lesson text leaves the device

class SharingRequest(val recipient: AIRecipient, val onAllow: (String) -> Unit)

@Stable
class SharingPromptState {
    var pending by mutableStateOf<SharingRequest?>(null)

    /** Runs `onAllow` right away when consent for the current recipient exists, else asks first. */
    fun request(ai: AISettingsStore, onAllow: (String) -> Unit) {
        val recipient = ai.resolved?.recipient ?: return
        val grant = ai.current.sharingGrant
        if (grant != null && grant.recipient == recipient) onAllow(grant.id) else pending = SharingRequest(recipient, onAllow)
    }
}

@Composable
fun rememberSharingPrompt() = remember { SharingPromptState() }

@Composable
fun SharingPromptDialog(state: SharingPromptState, ai: AISettingsStore) {
    val request = state.pending ?: return
    AlertDialog(
        onDismissRequest = { state.pending = null },
        title = { Text("允许向这个 AI 服务发送课程文本？") },
        text = {
            Text(
                "接收方：${request.recipient.name}\n${request.recipient.baseURL}\n\n" +
                    "每次解析会发送课程标题、句子编号和全文（含语音转写），用来生成学习笔记。音频保留在本机。" +
                    "开启自动解析后，新导入的课程也会发送。你可以随时在「AI 解析服务」中撤回授权。",
            )
        },
        confirmButton = {
            TextButton(onClick = {
                ai.allowLessonSharing(request.recipient)?.let(request.onAllow)
                state.pending = null
            }) { Text("允许发送") }
        },
        dismissButton = { TextButton(onClick = { state.pending = null }) { Text("取消") } },
    )
}

// MARK: - Handing text to other apps

object TextActions {
    /**
     * Opens the sentence in an installed translator or dictionary (Google Translate, DeepL, Youdao,
     * Eudic…) through the standard "process text" action, which every vendor's ROM supports.
     */
    fun processText(context: Context, text: String, chooserTitle: String): Boolean {
        val intent = Intent(Intent.ACTION_PROCESS_TEXT)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_PROCESS_TEXT, text)
            .putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
        val handlers = context.packageManager.queryIntentActivities(intent, 0)
        if (handlers.isEmpty()) return shareText(context, text, chooserTitle)
        return try {
            context.startActivity(Intent.createChooser(intent, chooserTitle).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    private fun shareText(context: Context, text: String, title: String): Boolean = try {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        context.startActivity(Intent.createChooser(send, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}

@Composable
fun FullWidthSpacer(height: Int) = Spacer(Modifier.fillMaxWidth().height(height.dp))
