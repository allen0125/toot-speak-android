package com.allen0125.tootspeak.ui.studio

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.allen0125.tootspeak.model.DictationDiffEngine
import com.allen0125.tootspeak.model.Lesson
import com.allen0125.tootspeak.model.LessonProgress
import com.allen0125.tootspeak.ui.LocalAppContainer
import com.allen0125.tootspeak.ui.theme.LocalStudyColors
import com.allen0125.tootspeak.ui.theme.StudyType
import kotlin.math.max
import kotlin.math.min

data class RetellingScore(val score: Int, val comment: String)

/** Scores a retelling: length, anchor keywords used, key expressions used, and how little was copied verbatim. */
object RetellingScorer {
    private val whitespace = Regex("\\s+")

    fun wordCount(text: String) = text.split(whitespace).count { it.isNotEmpty() }

    fun score(draft: String, lesson: Lesson): RetellingScore {
        val wc = wordCount(draft)
        if (wc < 5) return RetellingScore(25, "请至少用 2–3 句完整英文概括核心内容。")
        val lower = draft.lowercase()
        val anchorHits = lesson.retellingAnchors.count { anchor ->
            val cue = anchor.substringAfterLast("：")
            cue.split("/").map { DictationDiffEngine.normalize(it.trim()) }.filter { it.isNotEmpty() }.any { lower.contains(it) }
        }
        val expHits = lesson.keyExpressions.count { lower.contains(it.term.lowercase()) }
        val original = lesson.contentSentences.joinToString(" ") { it.text }.lowercase()
        val words = lower.split(whitespace).filter { it.isNotEmpty() }
        var copied = 0
        if (words.size >= 6) {
            for (i in 0..words.size - 6) if (original.contains(words.subList(i, i + 6).joinToString(" "))) copied++
        }
        val copyRatio = if (words.size >= 6) copied.toDouble() / max(1, words.size - 5) else 0.0
        val score = min(100, max(30, min(40, wc * 2) + anchorHits * 12 + expHits * 6 + ((1.0 - copyRatio) * 20).toInt()))
        val comment = if (copyRatio > 0.45) {
            "建议减少原句照搬，尝试转换人称或同义句型来真正激活主动输出。"
        } else {
            "表达流畅且具备独立句式重构感，已计入你的日常内化记录。"
        }
        return RetellingScore(score, comment)
    }
}

/** Stage 5: retell in your own words against the semantic anchors. */
@Composable
fun RetellingStage(lesson: Lesson, progress: LessonProgress, modifier: Modifier) {
    val container = LocalAppContainer.current
    val study = LocalStudyColors.current
    var draft by rememberSaveable(lesson.id) { mutableStateOf(progress.retellingDraft) }
    var result by remember { mutableStateOf<RetellingScore?>(null) }

    Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("复述线索", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        lesson.retellingAnchors.forEachIndexed { i, anchor ->
            Row(verticalAlignment = Alignment.Top) {
                Text("0${i + 1}", style = StudyType.counter, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(top = 2.dp))
                Spacer(Modifier.width(12.dp))
                Text(anchor, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (lesson.keyExpressions.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                lesson.keyExpressions.forEach { exp ->
                    val used = draft.contains(exp.term, ignoreCase = true)
                    FilterChip(selected = used, onClick = {}, label = { Text(exp.term, fontFamily = FontFamily.Serif) })
                }
            }
        }

        ElevatedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 180.dp),
                    placeholder = { Text("脱离原句，用你自己的英语词汇和句式复述本篇内容…", style = StudyType.passageQuiet) },
                    textStyle = StudyType.passageQuiet.copy(fontSize = 19.sp),
                    minLines = 6,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
                AnimatedVisibility(visible = result != null) {
                    result?.let { r ->
                        Column {
                            Text(
                                "内化度评分 ${r.score}/100" + if (progress.isMasteredPiece) " · 已达成五阶通关" else "",
                                style = MaterialTheme.typography.titleSmall,
                                color = study.mastery,
                            )
                            Text(r.comment, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${RetellingScorer.wordCount(draft)} words", style = StudyType.counter, color = MaterialTheme.colorScheme.outline)
                    Spacer(Modifier.weight(1f))
                    Button(onClick = {
                        val r = RetellingScorer.score(draft, lesson)
                        result = r
                        container.activity.recordRetellingSubmission(lesson.id, draft, r.score)
                    }) {
                        Icon(Icons.Filled.Check, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("完成转述")
                    }
                }
            }
        }
    }
}
