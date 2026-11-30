package com.allen0125.tootspeak.ui.studio

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Forward5
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay5
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.BottomAppBarDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.allen0125.tootspeak.audio.SentencePlayMode
import com.allen0125.tootspeak.model.LearningStage
import com.allen0125.tootspeak.model.Lesson
import com.allen0125.tootspeak.ui.LocalAppContainer
import com.allen0125.tootspeak.ui.components.BackButton
import com.allen0125.tootspeak.ui.theme.LocalStudyColors
import com.allen0125.tootspeak.ui.theme.StudyType
import kotlinx.coroutines.delay
import java.util.Locale

/** Sentence play modes each stage offers. Dictation never plays ahead of the sentence being written. */
fun allowedModes(stage: LearningStage): List<SentencePlayMode> = when (stage) {
    LearningStage.DICTATION -> listOf(SentencePlayMode.LOOP, SentencePlayMode.SINGLE)
    LearningStage.ANALYSIS, LearningStage.RECITATION -> listOf(SentencePlayMode.SINGLE, SentencePlayMode.LOOP, SentencePlayMode.CONTINUOUS)
    LearningStage.IMMERSION, LearningStage.RETELLING -> emptyList()
}

private fun defaultMode(stage: LearningStage) = if (stage == LearningStage.DICTATION) SentencePlayMode.LOOP else SentencePlayMode.SINGLE

@Composable
fun StudioScreen(lessonID: String, initialStage: String?, onBack: () -> Unit, onAISettings: () -> Unit) {
    val container = LocalAppContainer.current
    val audio = container.audio
    val library by container.library.state.collectAsStateWithLifecycle()
    val lesson = library.lesson(lessonID)
    if (lesson == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val activityState by container.activity.state.collectAsStateWithLifecycle()
    val progress = activityState.progress(lesson.id)

    var stage by rememberSaveable { mutableStateOf(LearningStage.fromRaw(initialStage) ?: LearningStage.IMMERSION) }
    // Not saveable: a recreated studio must configure the (fresh) audio engine again
    var configured by remember { mutableStateOf(false) }
    val stageModes = remember { mutableStateMapOf<LearningStage, SentencePlayMode>() }
    var elapsed by rememberSaveable { mutableIntStateOf(0) }
    var showGuide by remember { mutableStateOf(false) }
    val currentStage by rememberUpdatedState(stage)

    fun configureAudio(target: LearningStage) {
        val modes = allowedModes(target)
        val mode = stageModes[target] ?: defaultMode(target)
        audio.configure(sentenceScoped = modes.isNotEmpty(), mode = if (mode in modes) mode else SentencePlayMode.SINGLE)
    }

    /** Each stage starts silent; the previous stage's loop or playback never leaks into the next. */
    fun go(target: LearningStage) {
        if (target == stage) return
        configureAudio(target)
        stage = target
    }

    LaunchedEffect(lesson.id) {
        container.settings.update { it.copy(lastActiveLessonID = lesson.id) }
        audio.prepareLesson(lesson, container.library.audioFile(lesson), library.collection(lesson.collectionID)?.name ?: "")
        audio.onTrackCompletedPass = {
            if (currentStage == LearningStage.IMMERSION) container.activity.recordBlindListenPass(lesson.id, null)
        }
        if (!configured) {
            configureAudio(stage)
            configured = true
        }
        container.speaker // start the TTS engine early so the first tapped word is spoken
    }
    // Re-aligned timings and fresh AI notes show up while the lesson is open
    LaunchedEffect(lesson) { audio.refresh(lesson) }
    DisposableEffect(Unit) {
        onDispose {
            audio.onTrackCompletedPass = null
            audio.configure(sentenceScoped = false, mode = SentencePlayMode.SINGLE)
        }
    }
    // Study time counts while the studio is on screen
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, lesson.id) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var tick = 0
            while (true) {
                delay(1000)
                elapsed++
                if (++tick >= 5) {
                    container.activity.recordStudySeconds(5, currentStage, lesson.id)
                    tick = 0
                }
            }
        }
    }

    val study = LocalStudyColors.current
    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    navigationIcon = { BackButton(onBack) },
                    title = {
                        Column {
                            Text(lesson.title, style = StudyType.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${lesson.lessonNumberLabel} · ${String.format(Locale.US, "%02d:%02d", elapsed / 60, elapsed % 60)}",
                                style = StudyType.counter,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = { showGuide = true }) { Icon(Icons.AutoMirrored.Outlined.HelpOutline, contentDescription = "五阶精修心法") }
                    },
                )
                PrimaryTabRow(selectedTabIndex = stage.ordinal) {
                    LearningStage.entries.forEach { s ->
                        Tab(
                            selected = stage == s,
                            onClick = { go(s) },
                            text = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (s in progress.completedStages) {
                                        Icon(Icons.Filled.CheckCircle, contentDescription = "已完成", tint = study.mastery, modifier = Modifier.size(14.dp))
                                        Spacer(Modifier.width(4.dp))
                                    }
                                    Text(s.tabLabel)
                                }
                            },
                        )
                    }
                }
            }
        },
        bottomBar = {
            TransportBar(lesson = lesson, stage = stage, onModeChosen = { stageModes[stage] = it })
        },
    ) { padding ->
        val modifier = Modifier.fillMaxSize().padding(padding)
        // Stages start playing on their first frame, which must come after the audio is configured
        if (!configured) return@Scaffold
        when (stage) {
            LearningStage.IMMERSION -> ImmersionStage(lesson, progress, modifier) { go(LearningStage.DICTATION) }
            LearningStage.DICTATION -> DictationStage(lesson, progress, modifier) { go(LearningStage.ANALYSIS) }
            LearningStage.ANALYSIS -> AnalysisStage(lesson, progress, modifier, onAISettings) { go(LearningStage.RECITATION) }
            LearningStage.RECITATION -> RecitationStage(lesson, progress, modifier) { go(LearningStage.RETELLING) }
            LearningStage.RETELLING -> RetellingStage(lesson, progress, modifier)
        }
    }

    if (showGuide) {
        ModalBottomSheet(onDismissRequest = { showGuide = false }) { MethodGuide() }
    }
}

// MARK: - Transport (Material bottom app bar with the play FAB)

private val rates = listOf(0.75f, 0.9f, 1f, 1.15f, 1.25f)

@Composable
private fun TransportBar(lesson: Lesson, stage: LearningStage, onModeChosen: (SentencePlayMode) -> Unit) {
    val audio = LocalAppContainer.current.audio
    val playback by audio.state.collectAsStateWithLifecycle()
    val position by audio.position.collectAsStateWithLifecycle()
    val modes = allowedModes(stage)
    val sentenceTransport = modes.isNotEmpty()
    var rateMenu by remember { mutableStateOf(false) }

    Column {
        playback.sourceError?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 16.dp))
        }
        LinearProgressIndicator(
            progress = { (position / playback.duration).toFloat().coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(2.dp),
            color = LocalStudyColors.current.mastery,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            drawStopIndicator = {},
        )
        BottomAppBar(
            actions = {
                Box {
                    TextButton(onClick = { rateMenu = true }) { Text(formatRate(playback.playbackRate), style = StudyType.counter) }
                    DropdownMenu(expanded = rateMenu, onDismissRequest = { rateMenu = false }) {
                        rates.forEach { r ->
                            DropdownMenuItem(text = { Text(formatRate(r)) }, onClick = { audio.setPlaybackRate(r); rateMenu = false })
                        }
                    }
                }
                IconButton(onClick = {
                    if (sentenceTransport) audio.stepSentence(-1, lesson.contentSentences) else audio.seek(position - 5)
                }) {
                    Icon(if (sentenceTransport) Icons.Filled.SkipPrevious else Icons.Filled.Replay5, contentDescription = if (sentenceTransport) "上一句" else "后退 5 秒")
                }
                IconButton(onClick = {
                    if (sentenceTransport) audio.stepSentence(1, lesson.contentSentences) else audio.seek(position + 5)
                }) {
                    Icon(if (sentenceTransport) Icons.Filled.SkipNext else Icons.Filled.Forward5, contentDescription = if (sentenceTransport) "下一句" else "前进 5 秒")
                }
                if (sentenceTransport) {
                    TextButton(onClick = {
                        val idx = modes.indexOf(playback.sentenceMode)
                        val next = modes[(idx + 1) % modes.size]
                        audio.setSentenceMode(next)
                        onModeChosen(next)
                    }) {
                        val label = if (playback.sentenceMode == SentencePlayMode.LOOP && playback.currentSentenceLoopCount > 0) {
                            "循环 ${playback.currentSentenceLoopCount}"
                        } else {
                            playback.sentenceMode.title
                        }
                        Text(label)
                    }
                } else {
                    Text(formatSeconds(position), style = StudyType.counter, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 12.dp))
                }
            },
            floatingActionButton = {
                FloatingActionButton(
                    onClick = { audio.togglePlayPause() },
                    containerColor = BottomAppBarDefaults.bottomAppBarFabColor,
                    elevation = FloatingActionButtonDefaults.bottomAppBarFabElevation(),
                ) {
                    Icon(
                        if (playback.isPlayingOrLooping) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (playback.isPlayingOrLooping) "暂停" else if (sentenceTransport) "播放本句" else "播放",
                    )
                }
            },
        )
    }
}

private fun formatRate(rate: Float): String = if (rate == 1f) "1.0×" else "${rate.toString().trimEnd('0')}×"

fun formatSeconds(seconds: Double): String {
    val total = seconds.coerceAtLeast(0.0).toInt()
    return String.format(Locale.US, "%02d:%02d", total / 60, total % 60)
}

// MARK: - Method guide

@Composable
private fun MethodGuide() {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("五阶精修心法", style = MaterialTheme.typography.headlineSmall)
        Text(
            "不靠泛泛刷题，通过「盲听预热 → 逐词魔鬼听写 → 连读语法消盲 → 同速脱稿背诵 → 同义主动转述」逐课啃透你导入的英语材料，建立零翻译肌肉记忆。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LearningStage.entries.forEach { s ->
            HorizontalDivider()
            Text(s.fullTitle, style = MaterialTheme.typography.titleMedium)
            Text(s.methodPrinciple, style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.height(24.dp))
    }
}
