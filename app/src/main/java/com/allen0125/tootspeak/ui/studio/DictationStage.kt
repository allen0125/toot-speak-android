package com.allen0125.tootspeak.ui.studio

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.allen0125.tootspeak.model.DictationDiffEngine
import com.allen0125.tootspeak.model.DictationEvaluation
import com.allen0125.tootspeak.model.DictationToken
import com.allen0125.tootspeak.model.Lesson
import com.allen0125.tootspeak.model.LessonProgress
import com.allen0125.tootspeak.ui.LocalAppContainer
import com.allen0125.tootspeak.ui.theme.LocalStudyColors
import com.allen0125.tootspeak.ui.theme.StudyType
import java.util.Locale
import java.util.UUID

private enum class InputMode(val title: String) { TYPEWRITER("拼写"), BLOCKS("词块") }

private data class WordChip(val text: String, val id: String = UUID.randomUUID().toString())

/** Stage 2: sentence-by-sentence dictation against an A–B loop, checked word by word. */
@Composable
fun DictationStage(lesson: Lesson, progress: LessonProgress, modifier: Modifier, onProceed: () -> Unit) {
    val container = LocalAppContainer.current
    val audio = container.audio
    val playback by audio.state.collectAsStateWithLifecycle()
    val study = LocalStudyColors.current
    val sentences = lesson.contentSentences
    if (sentences.isEmpty()) {
        Text("这一课还没有文本。", modifier = modifier.padding(24.dp))
        return
    }

    // Continue on the sentence the learner was last on in another stage, else the first one not yet dictated
    var index by rememberSaveable(lesson.id) {
        mutableIntStateOf(
            sentences.indexOfFirst { it.id == audio.state.value.focusedSentenceID }.takeIf { it >= 0 }
                ?: sentences.indexOfFirst { it.id !in progress.dictatedSentenceIDs }.takeIf { it >= 0 }
                ?: 0,
        )
    }
    val current = sentences[index.coerceIn(0, sentences.size - 1)]
    var mode by rememberSaveable { mutableStateOf(InputMode.TYPEWRITER) }
    var typed by rememberSaveable { mutableStateOf("") }
    var evaluation by remember { mutableStateOf<DictationEvaluation?>(null) }
    val pool = remember { mutableStateListOf<WordChip>() }
    val picked = remember { mutableStateListOf<WordChip>() }

    fun prepareChips() {
        val words = current.text.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val distractors = listOf("the", "a", "to", "of", "had").filter { c -> words.none { it.lowercase() == c } }.take(2)
        picked.clear()
        pool.clear()
        pool.addAll((words + distractors).map { WordChip(it) }.shuffled())
    }

    fun resetWorkspace(play: Boolean) {
        typed = ""
        evaluation = null
        prepareChips()
        val s = audio.state.value
        if (play && (s.focusedSentenceID != current.id || !s.isPlayingOrLooping)) audio.playSentence(current)
    }

    fun move(delta: Int) {
        val next = (index + delta).coerceIn(0, sentences.size - 1)
        if (next == index) return
        index = next
    }

    // First run: start on the current sentence (the studio has configured this stage's play mode by now).
    // Later runs: moving to another sentence resets the workspace and plays it.
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(index) {
        if (!started) {
            started = true
            prepareChips()
            val s = audio.state.value
            if (s.focusedSentenceID != current.id || !s.isPlayingOrLooping) audio.playSentence(current)
        } else {
            resetWorkspace(play = true)
        }
    }
    // The transport's previous / next buttons move the shared current sentence
    LaunchedEffect(playback.focusedSentenceID) {
        val i = sentences.indexOfFirst { it.id == playback.focusedSentenceID }
        if (i >= 0 && i != index) index = i
    }
    // Typing holds the loop; it repeats once the learner pauses
    LaunchedEffect(typed, picked.size) { audio.deferLoopReplay() }

    Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { move(-1) }, enabled = index > 0) { Icon(Icons.Filled.ChevronLeft, contentDescription = "上一句") }
            Text(String.format(Locale.US, "%02d / %02d", index + 1, sentences.size), style = StudyType.counter.copy(fontSize = 14.sp))
            IconButton(onClick = { move(1) }, enabled = index < sentences.size - 1) { Icon(Icons.Filled.ChevronRight, contentDescription = "下一句") }
            Spacer(Modifier.weight(1f))
            SingleChoiceSegmentedButtonRow {
                InputMode.entries.forEachIndexed { i, m ->
                    SegmentedButton(
                        selected = mode == m,
                        onClick = { mode = m; evaluation = null },
                        shape = SegmentedButtonDefaults.itemShape(i, InputMode.entries.size),
                        icon = {},
                    ) { Text(m.title) }
                }
            }
        }

        ElevatedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                AnimatedContent(targetState = evaluation, label = "dictation") { eval ->
                    when {
                        eval != null -> DiffView(eval, current.liaisonHints)
                        mode == InputMode.TYPEWRITER -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedTextField(
                                value = typed,
                                onValueChange = { typed = it },
                                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 140.dp),
                                placeholder = { Text("凭听觉输入听到的英文原句…", style = StudyType.passage) },
                                textStyle = StudyType.passage,
                                minLines = 4,
                                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, autoCorrectEnabled = false),
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("'s", "n't", "'re", "'ve", "'d", ",", "?").forEach { token ->
                                    SuggestionChip(onClick = { typed += token }, label = { Text(token, fontFamily = FontFamily.Monospace) })
                                }
                            }
                        }
                        else -> Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            if (picked.isEmpty()) {
                                Text("轻触下方词块，重组听到的句子…", style = StudyType.passageQuiet, color = MaterialTheme.colorScheme.outline)
                            } else {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    picked.forEach { chip ->
                                        InputChip(
                                            selected = true,
                                            onClick = { picked.remove(chip); pool.add(chip) },
                                            label = { Text(chip.text, style = StudyType.passageQuiet) },
                                        )
                                    }
                                }
                            }
                            HorizontalDivider()
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                pool.forEach { chip ->
                                    AssistChip(onClick = { pool.remove(chip); picked.add(chip) }, label = { Text(chip.text, fontFamily = FontFamily.Serif) })
                                }
                            }
                        }
                    }
                }

                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { audio.playSentence(current) }) {
                        Icon(Icons.AutoMirrored.Outlined.VolumeUp, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("重听此句")
                    }
                    if (evaluation != null) TextButton(onClick = { resetWorkspace(play = true) }) { Text("重写") }
                    Spacer(Modifier.weight(1f))
                    when {
                        evaluation == null -> Button(onClick = {
                            val candidate = if (mode == InputMode.TYPEWRITER) typed else picked.joinToString(" ") { it.text }
                            val result = DictationDiffEngine.evaluate(current.text, candidate)
                            evaluation = result
                            // Hear it once more against the answer, then stay quiet while reading the diff
                            audio.playSentence(current, once = true)
                            container.activity.recordSentenceDictated(lesson.id, current.id, sentences.size, result)
                        }) {
                            Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("核对批改")
                        }
                        index < sentences.size - 1 -> Button(onClick = { move(1) }) {
                            Text("下一句")
                            Spacer(Modifier.width(6.dp))
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        else -> Button(onClick = onProceed) {
                            Text("进入精析")
                            Spacer(Modifier.width(6.dp))
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }

        if (playback.currentSentenceLoopCount >= 6 && evaluation == null) {
            Text(
                "已复听 ${playback.currentSentenceLoopCount} 次 · 听不出的连读虚词，建议直接「核对批改」定位盲区。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            "完成本课 60% 的句子即算完成听写阶段 · 已写 ${progress.dictatedSentenceIDs.count { id -> sentences.any { it.id == id } }} 句",
            style = MaterialTheme.typography.bodySmall,
            color = study.mastery,
        )
    }
}

@Composable
private fun DiffView(eval: DictationEvaluation, liaisonHints: List<String>) {
    val study = LocalStudyColors.current
    val pct = (eval.accuracy * 100).toInt()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("准确率 $pct%", style = StudyType.counter.copy(fontWeight = FontWeight.SemiBold), color = if (pct >= 85) study.mastery else study.nearMiss)
            Spacer(Modifier.weight(1f))
            Text("红线 = 漏听弱读 · 琥珀 = 拼写偏差", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            eval.tokens.forEach { token ->
                val style = StudyType.passage.copy(fontSize = 22.sp)
                when (token) {
                    is DictationToken.Exact -> Text(token.expected, style = style)
                    is DictationToken.NearMiss -> Text(token.expected, style = style.copy(fontWeight = FontWeight.SemiBold), color = study.nearMiss)
                    is DictationToken.MissedWeakForm -> Text(
                        token.expected,
                        style = style.copy(fontWeight = FontWeight.SemiBold, textDecoration = TextDecoration.Underline),
                        color = study.missedWeakForm,
                    )
                    is DictationToken.MissedContent -> Text(
                        token.expected,
                        style = style.copy(textDecoration = TextDecoration.Underline),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (liaisonHints.isNotEmpty()) {
            Spacer(Modifier.height(2.dp))
            Text(liaisonHints.joinToString("   ·   "), style = MaterialTheme.typography.bodySmall, color = study.mastery)
        }
    }
}
