package com.allen0125.tootspeak.ui.studio

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.allen0125.tootspeak.audio.ShadowRecorder
import com.allen0125.tootspeak.model.DictationDiffEngine
import com.allen0125.tootspeak.model.Lesson
import com.allen0125.tootspeak.model.LessonProgress
import com.allen0125.tootspeak.model.LessonSentence
import com.allen0125.tootspeak.ui.LocalAppContainer
import com.allen0125.tootspeak.ui.theme.LocalStudyColors
import com.allen0125.tootspeak.ui.theme.StudyType
import kotlin.math.max
import kotlin.math.min

private enum class ClozeMode(val title: String) { SKELETON("骨架"), INITIALS("首字母"), BLIND("全盲"), FULL("原文") }

/** Stage 4: cloze teleprompter at the native pace, with a recorded self-check. */
@Composable
fun RecitationStage(lesson: Lesson, progress: LessonProgress, modifier: Modifier, onProceed: () -> Unit) {
    val container = LocalAppContainer.current
    val audio = container.audio
    val context = LocalContext.current
    val playback by audio.state.collectAsStateWithLifecycle()
    val study = LocalStudyColors.current
    val sentences = lesson.contentSentences
    val focusedID = playback.focusedSentenceID ?: sentences.firstOrNull()?.id
    var cloze by rememberSaveable { mutableStateOf(ClozeMode.SKELETON) }

    val recorder = remember { ShadowRecorder(context) }
    val rec by recorder.state.collectAsStateWithLifecycle()
    DisposableEffect(Unit) { onDispose { recorder.release() } }

    val span = sentences.firstOrNull()?.let { first -> max(8.0, sentences.last().endTime - first.startTime) } ?: lesson.duration

    fun toggleRecording() {
        if (rec.isRecording) {
            recorder.stop()
            val ratio = min(1.0, span / max(1.0, recorder.state.value.recordedDuration))
            container.activity.recordRecitationPass(lesson.id, ratio)
        } else {
            audio.pause()
            recorder.start()
        }
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) toggleRecording()
    }

    val listState = rememberLazyListState()
    LaunchedEffect(focusedID) {
        val i = sentences.indexOfFirst { it.id == focusedID }
        // Item 0 is the header, so index i shows the previous sentence above the current one
        if (i >= 0) listState.animateScrollToItem(i)
    }

    Column(modifier) {
        LazyColumn(Modifier.weight(1f), state = listState, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item(key = "header") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SingleChoiceSegmentedButtonRow(Modifier.weight(1f)) {
                        ClozeMode.entries.forEachIndexed { i, m ->
                            SegmentedButton(
                                selected = cloze == m,
                                onClick = { cloze = m },
                                shape = SegmentedButtonDefaults.itemShape(i, ClozeMode.entries.size),
                                icon = {},
                            ) { Text(m.title, maxLines = 1) }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("原速 ${lesson.nativeWPM} WPM", style = StudyType.counter, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(sentences, key = { it.id }) { sentence ->
                val active = sentence.id == focusedID
                Column(Modifier.fillMaxWidth().clickable { audio.playSentence(sentence) }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ClozeText(sentence, cloze, active)
                    if (active) SweepBar(sentence)
                }
            }
        }

        // The recorder sits under the passage: one card, one primary action
        ElevatedCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton(onClick = {
                    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                    if (granted || rec.isRecording) toggleRecording() else micPermission.launch(Manifest.permission.RECORD_AUDIO)
                }) {
                    Icon(if (rec.isRecording) Icons.Filled.Stop else Icons.Outlined.Mic, null, Modifier.size(18.dp), tint = if (rec.isRecording) study.missedWeakForm else MaterialTheme.colorScheme.onSecondaryContainer)
                    Spacer(Modifier.width(6.dp))
                    Text(if (rec.isRecording) "录音中 ${rec.recordedDuration.toInt()}s" else "脱稿录音")
                }
                if (rec.isRecording) {
                    Spacer(Modifier.width(8.dp))
                    LevelMeter(rec.liveLevels, Modifier.weight(1f).height(28.dp))
                } else {
                    if (rec.hasRecording) {
                        TextButton(onClick = { audio.pause(); recorder.togglePlayback() }) {
                            Icon(Icons.Outlined.GraphicEq, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (rec.isPlayingRecording) "停止" else "回放")
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Button(onClick = {
                        if (progress.recitationPasses == 0) container.activity.recordRecitationPass(lesson.id, 0.94)
                        onProceed()
                    }) {
                        Text("进入转述")
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(18.dp))
                    }
                }
            }
            rec.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 16.dp, bottom = 8.dp)) }
        }
    }
}

@Composable
private fun ClozeText(sentence: LessonSentence, cloze: ClozeMode, active: Boolean) {
    val style = if (active) StudyType.passageActive.copy(fontSize = StudyType.passage.fontSize) else StudyType.passageQuiet
    val color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    val blurSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val text = when {
        cloze == ClozeMode.BLIND && !blurSupported -> sentence.text.map { if (it.isLetterOrDigit()) '•' else it }.joinToString("")
        else -> masked(sentence.text, cloze)
    }
    Text(
        text,
        style = style,
        color = color,
        modifier = if (cloze == ClozeMode.BLIND && blurSupported) Modifier.blur(6.dp) else Modifier,
    )
}

@Composable
private fun SweepBar(sentence: LessonSentence) {
    val audio = LocalAppContainer.current.audio
    val position by audio.position.collectAsStateWithLifecycle()
    LinearProgressIndicator(
        progress = { audio.sweep(sentence, position) },
        modifier = Modifier.fillMaxWidth().height(3.dp),
        color = LocalStudyColors.current.nearMiss,
        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        drawStopIndicator = {},
    )
}

@Composable
private fun LevelMeter(levels: List<Float>, modifier: Modifier) {
    val color = LocalStudyColors.current.missedWeakForm
    Canvas(modifier) {
        val barWidth = size.width / (levels.size * 1.6f)
        levels.forEachIndexed { i, level ->
            val h = size.height * level
            drawRoundRect(
                color = color,
                topLeft = Offset(i * barWidth * 1.6f, (size.height - h) / 2),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(barWidth / 2),
            )
        }
    }
}

private fun masked(text: String, mode: ClozeMode): String {
    if (mode == ClozeMode.FULL || mode == ClozeMode.BLIND) return text
    val words = text.split(' ')
    return when (mode) {
        ClozeMode.SKELETON -> words.mapIndexed { i, w ->
            val norm = DictationDiffEngine.normalize(w)
            if (norm.length <= 3 || i % 2 == 0) {
                w
            } else {
                "_".repeat(min(5, norm.length)) + w.filter { !it.isLetterOrDigit() && it != '\'' }
            }
        }.joinToString(" ")
        ClozeMode.INITIALS -> words.joinToString(" ") { w ->
            val first = w.firstOrNull() ?: return@joinToString w
            val norm = DictationDiffEngine.normalize(w)
            if (norm.length <= 1) return@joinToString w
            val trailing = w.takeLastWhile { !it.isLetterOrDigit() }
            "$first" + "_".repeat(min(4, norm.length - 1)) + trailing
        }
        else -> text
    }
}
