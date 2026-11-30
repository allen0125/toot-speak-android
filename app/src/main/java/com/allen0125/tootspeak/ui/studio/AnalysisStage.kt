package com.allen0125.tootspeak.ui.studio

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.allen0125.tootspeak.importing.ImportCoordinator
import com.allen0125.tootspeak.model.Collocation
import com.allen0125.tootspeak.model.DictationDiffEngine
import com.allen0125.tootspeak.model.Lesson
import com.allen0125.tootspeak.model.LessonProgress
import com.allen0125.tootspeak.model.LessonSentence
import com.allen0125.tootspeak.model.SentenceNotes
import com.allen0125.tootspeak.ui.LocalAppContainer
import com.allen0125.tootspeak.ui.components.SharingPromptDialog
import com.allen0125.tootspeak.ui.components.TextActions
import com.allen0125.tootspeak.ui.components.rememberSharingPrompt
import com.allen0125.tootspeak.ui.theme.LocalStudyColors
import com.allen0125.tootspeak.ui.theme.StudyType

private data class Inspected(val word: String, val sentence: String)

/** Stage 3: a flowing passage, the current sentence opened up with notes and tap-to-look-up words. */
@Composable
fun AnalysisStage(lesson: Lesson, progress: LessonProgress, modifier: Modifier, onAISettings: () -> Unit, onProceed: () -> Unit) {
    val container = LocalAppContainer.current
    val audio = container.audio
    val context = LocalContext.current
    val playback by audio.state.collectAsStateWithLifecycle()
    val phases by container.importer.phases.collectAsStateWithLifecycle()
    val aiState by container.ai.state.collectAsStateWithLifecycle()
    val aiConfigured = remember(aiState) { container.ai.isConfigured }
    val activityState by container.activity.state.collectAsStateWithLifecycle()
    val library by container.library.state.collectAsStateWithLifecycle()
    val collectionName = library.collection(lesson.collectionID)?.name
    val study = LocalStudyColors.current
    val sharing = rememberSharingPrompt()

    val sentences = lesson.contentSentences
    val focusedID = playback.focusedSentenceID ?: sentences.firstOrNull()?.id
    val missed = progress.missedWords.toSet()
    var inspected by remember { mutableStateOf<Inspected?>(null) }
    var revealTranslation by remember(focusedID) { mutableStateOf(false) }
    val listState = rememberLazyListState()

    // Lyrics-style follow: keep the current sentence in view
    LaunchedEffect(focusedID) {
        val i = sentences.indexOfFirst { it.id == focusedID }
        // Keep the previous sentence above it for context
        if (i >= 0) listState.animateScrollToItem((i - 1).coerceAtLeast(0))
    }

    fun requestAnalysis() {
        if (!aiConfigured) onAISettings() else sharing.request(container.ai) { container.importer.analyze(lesson.id, it) }
    }

    LazyColumn(modifier, state = listState, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        itemsIndexed(sentences, key = { _, s -> s.id }) { _, sentence ->
            val isCurrent = sentence.id == focusedID
            Column {
                Row(verticalAlignment = Alignment.Top) {
                    IconButton(onClick = { audio.playSentence(sentence) }) {
                        Icon(
                            Icons.Outlined.PlayCircle,
                            contentDescription = "播放本句",
                            tint = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        )
                    }
                    if (isCurrent) {
                        FlowRow(Modifier.weight(1f).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            sentence.text.split(' ').filter { it.isNotEmpty() }.forEach { token ->
                                val norm = DictationDiffEngine.normalize(token)
                                val wasMissed = norm in missed
                                Text(
                                    token,
                                    style = StudyType.passageActive.copy(textDecoration = if (wasMissed) TextDecoration.Underline else null),
                                    color = if (wasMissed) study.missedWeakForm else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.clickable(enabled = norm.isNotEmpty()) {
                                        inspected = Inspected(norm, sentence.text)
                                        container.speaker.speak(norm)
                                    },
                                )
                            }
                        }
                    } else {
                        Text(
                            sentence.text,
                            style = StudyType.passageQuiet,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.42f),
                            modifier = Modifier.weight(1f).padding(top = 8.dp).clickable { audio.playSentence(sentence) },
                        )
                    }
                }
                AnimatedVisibility(visible = isCurrent) {
                    Column(Modifier.padding(start = 48.dp, top = 8.dp)) {
                        val notes = sentence.notes
                        if (notes != null) {
                            NotesView(notes, revealTranslation) { revealTranslation = !revealTranslation }
                        } else {
                            FallbackHints(sentence) { TextActions.processText(context, sentence.text, "翻译这句") }
                        }
                    }
                }
            }
        }

        if (lesson.collocations.isNotEmpty()) {
            item(key = "collocations") {
                CollocationCard(lesson.collocations, isSaved = { activityState.isWordSaved(it, lesson.id) }, onSpeak = container.speaker::speak) { col ->
                    container.activity.toggleSaveVocabulary(
                        col.phrase, col.category, col.ipa, col.meaning,
                        sentences.firstOrNull { it.id == col.sentenceID }?.text ?: lesson.title, lesson, collectionName,
                    )
                }
            }
        } else if (lesson.keyExpressions.isNotEmpty()) {
            item(key = "keywords") {
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("核心词汇", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                        lesson.keyExpressions.forEach { exp ->
                            val saved = activityState.isWordSaved(exp.term, lesson.id)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).clickable { container.speaker.speak(exp.term) }) {
                                    Row(verticalAlignment = Alignment.Bottom) {
                                        Text(exp.term, style = StudyType.title)
                                        Spacer(Modifier.width(8.dp))
                                        Text(exp.phonetic, style = StudyType.counter, color = MaterialTheme.colorScheme.outline)
                                    }
                                    Text(exp.meaning, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                }
                                IconToggleButton(checked = saved, onCheckedChange = {
                                    container.activity.toggleSaveVocabulary(
                                        exp.term, exp.pos, exp.phonetic, exp.meaning,
                                        sentences.firstOrNull { it.text.contains(exp.term, ignoreCase = true) }?.text ?: lesson.title,
                                        lesson, collectionName,
                                    )
                                }) {
                                    Icon(if (saved) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder, contentDescription = if (saved) "移出词本" else "收入词本")
                                }
                            }
                        }
                    }
                }
            }
        }

        if (!lesson.hasStudyNotes) {
            item(key = "ai") { AIPrompt(phases[lesson.id], aiConfigured, container.ai.summary, ::requestAnalysis) }
        }

        item(key = "footer") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("轻触句子播放 · 轻触高亮句的单词查词", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline, modifier = Modifier.weight(1f))
                Button(onClick = { container.activity.markAnalysisCompleted(lesson.id); onProceed() }) {
                    Text("进入背诵")
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
                }
            }
        }
    }

    inspected?.let { target ->
        WordInspector(
            target = target,
            lesson = lesson,
            collectionName = collectionName,
            onDismiss = { inspected = null },
        )
    }
    SharingPromptDialog(sharing, container.ai)
}

@Composable
private fun NotesView(notes: SentenceNotes, reveal: Boolean, onToggle: () -> Unit) {
    val study = LocalStudyColors.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Text(notes.structure, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            FilterChip(selected = reveal, onClick = onToggle, label = { Text("译") }, leadingIcon = { Icon(Icons.Outlined.Translate, null, Modifier.size(16.dp)) })
        }
        AnimatedVisibility(visible = reveal) {
            Text(notes.translation, style = MaterialTheme.typography.bodyLarge)
        }
        notes.points.forEach { point ->
            // "词或短语：说明" — the term half is emphasised, the explanation stays quiet
            val parts = point.split("：", limit = 2)
            Text(
                buildAnnotatedString {
                    if (parts.size == 2) {
                        withStyle(SpanStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold)) { append(parts[0]) }
                        withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant)) { append("  " + parts[1]) }
                    } else {
                        withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant)) { append(point) }
                    }
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (notes.speech.isNotEmpty()) {
            Text(notes.speech.joinToString("   ·   "), style = MaterialTheme.typography.bodySmall, color = study.mastery)
        }
    }
}

/** Lessons without generated notes keep the heuristic hints and hand translation to another app. */
@Composable
private fun FallbackHints(sentence: LessonSentence, onTranslate: () -> Unit) {
    val study = LocalStudyColors.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (sentence.liaisonHints.isNotEmpty()) {
            Text(sentence.liaisonHints.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = study.mastery)
        }
        sentence.grammarNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        AssistChip(onClick = onTranslate, label = { Text("用翻译 App 查看") }, leadingIcon = { Icon(Icons.Outlined.Translate, null, Modifier.size(16.dp)) })
    }
}

@Composable
private fun AIPrompt(phase: ImportCoordinator.Phase?, configured: Boolean, summary: String, onAnalyze: () -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            when {
                phase != null && phase.isActive -> {
                    Text(phase.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                }
                phase is ImportCoordinator.Phase.Failed -> {
                    Text(phase.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                    TextButton(onClick = onAnalyze, enabled = configured) { Text("重试") }
                }
                else -> {
                    Text(
                        if (configured) "用 $summary 生成译文、结构、用法与朗读提示" else "在「设置 › AI 解析服务」中配置 AI 后，可生成逐句精析",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onAnalyze) { Text(if (configured) "AI 解析本课" else "去配置") }
                }
            }
        }
    }
}

@Composable
private fun CollocationCard(
    collocations: List<Collocation>,
    isSaved: (String) -> Boolean,
    onSpeak: (String) -> Unit,
    onToggle: (Collocation) -> Unit,
) {
    OutlinedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(vertical = 12.dp)) {
            Text("核心词搭", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            collocations.forEachIndexed { i, col ->
                val saved = isSaved(col.phrase)
                Row(Modifier.fillMaxWidth().clickable { onSpeak(col.phrase) }.padding(start = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(col.phrase, style = StudyType.title.copy(fontSize = 17.sp))
                        if (col.ipa.isNotEmpty()) Text("${col.ipa}  ·  ${col.category}", style = StudyType.counter, color = MaterialTheme.colorScheme.outline)
                        Text(col.meaning, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (col.usage.isNotEmpty()) Text(col.usage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                    }
                    IconToggleButton(checked = saved, onCheckedChange = { onToggle(col) }) {
                        Icon(if (saved) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder, contentDescription = if (saved) "移出词本" else "收入词本")
                    }
                }
                if (i < collocations.size - 1) HorizontalDivider(Modifier.padding(start = 16.dp))
            }
        }
    }
}

/** Offline dictionary entry for a tapped word, without leaving the lesson. */
@Composable
private fun WordInspector(target: Inspected, lesson: Lesson, collectionName: String?, onDismiss: () -> Unit) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val activityState by container.activity.state.collectAsStateWithLifecycle()
    val found = remember(target.word) { container.library.lookup(target.word) }
    val headword = found?.headword ?: target.word
    val phonetic = found?.phonetic?.takeIf { it.isNotEmpty() }?.let { "/$it/" } ?: ""
    val saved = activityState.isWordSaved(headword, lesson.id)

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(headword, style = StudyType.title.copy(fontSize = 26.sp))
                Spacer(Modifier.width(10.dp))
                if (phonetic.isNotEmpty()) Text(phonetic, style = StudyType.counter.copy(fontSize = 14.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            found?.lemma?.let { Text("原形 $it", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline) }
            val senses = found?.senses.orEmpty()
            if (senses.isNotEmpty()) {
                senses.forEach { Text(it, style = MaterialTheme.typography.bodyLarge) }
            } else {
                Text("离线词库未收录，可以用其他词典 App 查询", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.outline)
            }
            found?.tags?.takeIf { it.isNotBlank() }?.let {
                Text(it.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
            }
            Text("“${target.sentence}”", style = StudyType.passageQuiet.copy(fontSize = 15.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                TextButton(onClick = { container.speaker.speak(headword) }) {
                    Icon(Icons.AutoMirrored.Outlined.VolumeUp, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("发音")
                }
                TextButton(onClick = { TextActions.processText(context, headword, "用词典查询") }) {
                    Icon(Icons.AutoMirrored.Outlined.MenuBook, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("其他词典")
                }
                Spacer(Modifier.weight(1f))
                FilledTonalButton(onClick = {
                    container.activity.toggleSaveVocabulary(
                        headword, "word", phonetic, senses.firstOrNull() ?: "摘自《${lesson.title}》",
                        target.sentence, lesson, collectionName,
                    )
                }) {
                    Icon(if (saved) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (saved) "已收入" else "收入词本")
                }
            }
        }
    }
}
