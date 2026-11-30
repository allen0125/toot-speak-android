package com.allen0125.tootspeak.ui.studio

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.allen0125.tootspeak.model.Lesson
import com.allen0125.tootspeak.model.LessonProgress
import com.allen0125.tootspeak.ui.LocalAppContainer
import com.allen0125.tootspeak.ui.theme.LocalStudyColors
import com.allen0125.tootspeak.ui.theme.StudyType

/** Stage 1: subtitle-free listening, guided by the opening question. */
@Composable
fun ImmersionStage(lesson: Lesson, progress: LessonProgress, modifier: Modifier, onProceed: () -> Unit) {
    val container = LocalAppContainer.current
    val audio = container.audio
    val playback by audio.state.collectAsStateWithLifecycle()
    val study = LocalStudyColors.current
    var peek by rememberSaveable { mutableStateOf(false) }

    val breathing = rememberInfiniteTransition(label = "halo")
    val outer by breathing.animateFloat(0.96f, 1.08f, infiniteRepeatable(tween(2600), RepeatMode.Reverse), label = "outer")
    val inner by breathing.animateFloat(0.98f, 1.04f, infiniteRepeatable(tween(2600), RepeatMode.Reverse), label = "inner")

    Column(
        modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(16.dp))
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(230.dp)) {
            Box(
                Modifier.size(210.dp)
                    .graphicsLayer { val s = if (playback.isPlaying) outer else 1f; scaleX = s; scaleY = s }
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
            )
            Box(
                Modifier.size(164.dp)
                    .graphicsLayer { val s = if (playback.isPlaying) inner else 1f; scaleX = s; scaleY = s }
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), CircleShape),
            )
            Surface(
                onClick = {
                    if (!playback.isPlaying && audio.position.value > lesson.duration - 2) audio.seek(0.0)
                    audio.togglePlayPause()
                },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                shadowElevation = 6.dp,
                modifier = Modifier.size(120.dp),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(if (playback.isPlaying) Icons.Filled.GraphicEq else Icons.Outlined.Headphones, contentDescription = null, modifier = Modifier.size(32.dp))
                    Spacer(Modifier.height(6.dp))
                    Text(if (playback.isPlaying) "盲听中" else "轻触盲听", style = MaterialTheme.typography.labelMedium)
                }
            }
        }

        Spacer(Modifier.height(24.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(3) { i ->
                Box(
                    Modifier.size(8.dp).background(
                        if (i < progress.blindListenPasses) study.mastery else MaterialTheme.colorScheme.outlineVariant,
                        CircleShape,
                    ),
                )
            }
            Text("已完成 ${progress.blindListenPasses}/3 遍无字盲听", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            AssistChip(onClick = { container.activity.recordBlindListenPass(lesson.id, null) }, label = { Text("+1") })
        }

        lesson.guidingQuestion?.let { question ->
            Spacer(Modifier.height(28.dp))
            Text("GUIDING QUESTION", style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.5.sp), color = MaterialTheme.colorScheme.outline)
            Spacer(Modifier.height(8.dp))
            Text(
                "“$question”",
                style = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic, lineHeight = 30.sp),
                textAlign = TextAlign.Center,
            )
        }

        AnimatedVisibility(visible = peek) {
            val position by audio.position.collectAsStateWithLifecycle()
            val current = audio.activeSentence(lesson.contentSentences, position)
            Text(
                current?.text ?: "",
                style = StudyType.passageQuiet,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 16.dp),
            )
        }
        TextButton(onClick = { peek = !peek }) { Text(if (peek) "隐藏字幕" else "短暂透视当前句") }

        Spacer(Modifier.height(24.dp))
        Text("这一遍听懂了多少？", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        val levels = listOf(1 to "模糊", 2 to "大意", 3 to "清晰")
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            levels.forEachIndexed { i, (level, title) ->
                SegmentedButton(
                    selected = progress.comprehensionLevel == level,
                    onClick = { container.activity.updateComprehension(lesson.id, level) },
                    shape = SegmentedButtonDefaults.itemShape(i, levels.size),
                ) { Text(title) }
            }
        }
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = {
                if (progress.blindListenPasses == 0) container.activity.recordBlindListenPass(lesson.id, maxOf(1, progress.comprehensionLevel))
                onProceed()
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("进入听写")
            Spacer(Modifier.width(8.dp))
            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
        }
    }
}
