package com.allen0125.tootspeak.data

import android.content.Context
import com.allen0125.tootspeak.model.AppleDate
import com.allen0125.tootspeak.model.DailyActivityLog
import com.allen0125.tootspeak.model.DictationEvaluation
import com.allen0125.tootspeak.model.LearningStage
import com.allen0125.tootspeak.model.Lesson
import com.allen0125.tootspeak.model.LessonJson
import com.allen0125.tootspeak.model.LessonProgress
import com.allen0125.tootspeak.model.VocabularyItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class ActivityState(
    val progressByLesson: Map<String, LessonProgress> = emptyMap(),
    val dailyLogs: Map<String, DailyActivityLog> = emptyMap(),
    val vocabulary: List<VocabularyItem> = emptyList(),
    /** Non-destructive sample data for the heatmap (debug / demo) */
    val previewDemoHeatmap: Boolean = false,
) {
    fun progress(lessonID: String): LessonProgress = progressByLesson[lessonID] ?: LessonProgress(lessonID)

    fun isWordSaved(term: String, lessonID: String): Boolean {
        val id = "${term.lowercase()}-$lessonID"
        return vocabulary.any { it.id == id }
    }

    fun log(date: LocalDate): DailyActivityLog {
        val key = dateKey(date)
        if (previewDemoHeatmap) demoLog(date)?.let { return it }
        return dailyLogs[key] ?: DailyActivityLog(key)
    }

    val todayLog: DailyActivityLog get() = log(LocalDate.now())

    fun todayProgressRatio(goalMinutes: Int): Double {
        if (goalMinutes <= 0) return 0.0
        return min(1.0, todayLog.totalSeconds / 60.0 / goalMinutes)
    }

    val currentStreakDays: Int
        get() {
            var check = LocalDate.now()
            // Before today's first session, an ongoing streak still counts from yesterday
            if (log(check).intensityLevel == 0) check = check.minusDays(1)
            var streak = 0
            repeat(365) {
                if (log(check).intensityLevel > 0) {
                    streak++
                    check = check.minusDays(1)
                } else {
                    return streak
                }
            }
            return streak
        }

    val longestStreakDays: Int
        get() {
            val today = LocalDate.now()
            var best = 0
            var running = 0
            for (offset in 140 downTo 0) {
                if (log(today.minusDays(offset.toLong())).intensityLevel > 0) {
                    running++
                    best = max(best, running)
                } else {
                    running = 0
                }
            }
            return best
        }

    private fun demoWindow(): List<DailyActivityLog> = (0 until 112).map { log(LocalDate.now().minusDays(it.toLong())) }

    val totalStudyMinutes: Int
        get() {
            val seconds = if (previewDemoHeatmap) demoWindow().sumOf { it.totalSeconds } else dailyLogs.values.sumOf { it.totalSeconds }
            return (seconds / 60.0).roundToInt()
        }

    val totalSentencesDictated: Int
        get() = if (previewDemoHeatmap) demoWindow().sumOf { it.sentencesDictated } else dailyLogs.values.sumOf { it.sentencesDictated }

    val masteredLessonsCount: Int get() = progressByLesson.values.count { it.isMasteredPiece }

    fun stageTotalMinutes(stage: LearningStage): Int {
        val logs = if (previewDemoHeatmap) demoWindow() else dailyLogs.values.toList()
        return (logs.sumOf { it.stageSeconds[stage.rawValue] ?: 0 } / 60.0).roundToInt()
    }

    /** Deterministic habit curve with a strong recent streak, for previews only. */
    private fun demoLog(date: LocalDate): DailyActivityLog? {
        val daysAgo = java.time.temporal.ChronoUnit.DAYS.between(date, LocalDate.now()).toInt()
        if (daysAgo < 0) return null
        val key = dateKey(date)
        val seed = (daysAgo * 37 + 13) % 100
        if (daysAgo > 18 && (seed < 24 || daysAgo % 9 == 4)) return DailyActivityLog(key)
        val mins = 14 + (seed % 38) + (if (daysAgo < 7) 10 else 0)
        val secs = mins * 60
        return DailyActivityLog(
            dateKey = key,
            totalSeconds = secs,
            stageSeconds = mapOf(
                LearningStage.IMMERSION.rawValue to (secs * 0.16).toInt(),
                LearningStage.DICTATION.rawValue to (secs * 0.34).toInt(),
                LearningStage.ANALYSIS.rawValue to (secs * 0.18).toInt(),
                LearningStage.RECITATION.rawValue to (secs * 0.20).toInt(),
                LearningStage.RETELLING.rawValue to (secs * 0.12).toInt(),
            ),
            sentencesDictated = 6 + (seed % 19),
            recitationCount = 1 + (seed % 3),
            retellingCount = seed % 2,
            lessonsStudied = setOf("demo-${(daysAgo % 24) + 1}"),
        )
    }

    companion object {
        private val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
        fun dateKey(date: LocalDate = LocalDate.now()): String = date.format(formatter)
    }
}

/** Per-lesson progress, daily study logs (streaks, heatmap) and the vocabulary vault, stored as JSON files. */
@OptIn(ExperimentalCoroutinesApi::class)
class StudyActivityStore(context: Context, private val settings: AppSettings) {
    private val dir = File(context.filesDir, "Activity").apply { mkdirs() }
    private val progressFile = File(dir, "progress.json")
    private val logsFile = File(dir, "daily.json")
    private val vocabFile = File(dir, "vocabulary.json")

    private val progressSerializer = MapSerializer(String.serializer(), LessonProgress.serializer())
    private val logsSerializer = MapSerializer(String.serializer(), DailyActivityLog.serializer())
    private val vocabSerializer = ListSerializer(VocabularyItem.serializer())

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writer = Dispatchers.IO.limitedParallelism(1)

    private val _state = MutableStateFlow(
        ActivityState(
            progressByLesson = readJson(progressFile, progressSerializer) ?: emptyMap(),
            dailyLogs = readJson(logsFile, logsSerializer) ?: emptyMap(),
            vocabulary = readJson(vocabFile, vocabSerializer) ?: emptyList(),
        ),
    )
    val state: StateFlow<ActivityState> = _state.asStateFlow()
    val current: ActivityState get() = _state.value

    fun setPreviewDemoHeatmap(enabled: Boolean) = _state.update { it.copy(previewDemoHeatmap = enabled) }

    fun progress(lessonID: String): LessonProgress = current.progress(lessonID)

    // MARK: - Mutations

    private fun mutateProgress(lessonID: String, transform: (LessonProgress) -> LessonProgress) {
        _state.update { s ->
            val updated = transform(s.progress(lessonID)).copy(lastStudiedAt = AppleDate.now())
            s.copy(progressByLesson = s.progressByLesson + (lessonID to updated))
        }
        saveProgress()
    }

    private fun mutateToday(transform: (DailyActivityLog) -> DailyActivityLog) {
        val key = ActivityState.dateKey()
        _state.update { s ->
            val entry = s.dailyLogs[key] ?: DailyActivityLog(key)
            s.copy(dailyLogs = s.dailyLogs + (key to transform(entry)))
        }
        saveLogs()
    }

    fun recordStudySeconds(seconds: Int, stage: LearningStage, lessonID: String) {
        if (seconds <= 0) return
        if (settings.current.lastActiveLessonID != lessonID) settings.update { it.copy(lastActiveLessonID = lessonID) }
        mutateToday { e ->
            e.copy(
                totalSeconds = e.totalSeconds + seconds,
                stageSeconds = e.stageSeconds + (stage.rawValue to (e.stageSeconds[stage.rawValue] ?: 0) + seconds),
                lessonsStudied = e.lessonsStudied + lessonID,
            )
        }
        mutateProgress(lessonID) { it }
    }

    fun recordBlindListenPass(lessonID: String, comprehension: Int?) {
        mutateProgress(lessonID) { lp ->
            val passes = lp.blindListenPasses + 1
            lp.copy(
                blindListenPasses = passes,
                comprehensionLevel = comprehension ?: lp.comprehensionLevel,
                completedStages = if (passes >= 2) lp.completedStages + LearningStage.IMMERSION else lp.completedStages,
            )
        }
        recordStudySeconds(20, LearningStage.IMMERSION, lessonID)
    }

    fun updateComprehension(lessonID: String, level: Int) = mutateProgress(lessonID) { lp ->
        lp.copy(
            comprehensionLevel = level,
            completedStages = if (lp.blindListenPasses >= 1) lp.completedStages + LearningStage.IMMERSION else lp.completedStages,
        )
    }

    fun recordSentenceDictated(lessonID: String, sentenceID: String, totalContentSentences: Int, evaluation: DictationEvaluation) {
        mutateToday { e -> e.copy(sentencesDictated = e.sentencesDictated + 1, lessonsStudied = e.lessonsStudied + lessonID) }
        mutateProgress(lessonID) { lp ->
            val dictated = lp.dictatedSentenceIDs + sentenceID
            val threshold = max(1, ceil(totalContentSentences * 0.6).toInt())
            lp.copy(
                dictatedSentenceIDs = dictated,
                bestDictationAccuracy = max(lp.bestDictationAccuracy, evaluation.accuracy),
                missedWords = (lp.missedWords + evaluation.missedWeakWords + evaluation.missedContentWords).toSortedSet().toList(),
                completedStages = if (dictated.size >= threshold) lp.completedStages + LearningStage.DICTATION else lp.completedStages,
            )
        }
    }

    fun markAnalysisCompleted(lessonID: String) {
        mutateProgress(lessonID) { it.copy(completedStages = it.completedStages + LearningStage.ANALYSIS) }
        recordStudySeconds(25, LearningStage.ANALYSIS, lessonID)
    }

    fun recordRecitationPass(lessonID: String, speedSyncRatio: Double) {
        mutateToday { e -> e.copy(recitationCount = e.recitationCount + 1, lessonsStudied = e.lessonsStudied + lessonID) }
        mutateProgress(lessonID) { lp ->
            lp.copy(
                recitationPasses = lp.recitationPasses + 1,
                bestRecitationSpeedRatio = max(lp.bestRecitationSpeedRatio, speedSyncRatio),
                completedStages = lp.completedStages + LearningStage.RECITATION,
            )
        }
        recordStudySeconds(30, LearningStage.RECITATION, lessonID)
    }

    fun recordRetellingSubmission(lessonID: String, draft: String, score: Int) {
        mutateToday { e -> e.copy(retellingCount = e.retellingCount + 1, lessonsStudied = e.lessonsStudied + lessonID) }
        mutateProgress(lessonID) { lp ->
            lp.copy(
                retellingDraft = draft,
                bestRetellingScore = max(lp.bestRetellingScore, score),
                completedStages = if (score >= 55) lp.completedStages + LearningStage.RETELLING else lp.completedStages,
            )
        }
        recordStudySeconds(45, LearningStage.RETELLING, lessonID)
    }

    // MARK: - Vocabulary vault

    fun toggleSaveVocabulary(
        term: String,
        pos: String,
        phonetic: String,
        meaning: String,
        contextSentence: String,
        lesson: Lesson,
        collectionName: String?,
    ) {
        val id = "${term.lowercase()}-${lesson.id}"
        _state.update { s ->
            if (s.vocabulary.any { it.id == id }) {
                s.copy(vocabulary = s.vocabulary.filter { it.id != id })
            } else {
                val item = VocabularyItem(term, pos, phonetic, meaning, contextSentence, lesson.id, lesson.title, collectionName)
                s.copy(vocabulary = listOf(item) + s.vocabulary)
            }
        }
        saveVocabulary()
    }

    fun removeVocabulary(item: VocabularyItem) {
        _state.update { s -> s.copy(vocabulary = s.vocabulary.filter { it.id != item.id }) }
        saveVocabulary()
    }

    fun bumpVocabularyMastery(item: VocabularyItem) {
        _state.update { s ->
            s.copy(
                vocabulary = s.vocabulary.map {
                    if (it.id == item.id) it.copy(reviewCount = it.reviewCount + 1, masteryScore = (it.masteryScore + 1) % 4) else it
                },
            )
        }
        saveVocabulary()
    }

    // MARK: - Persistence

    private fun saveProgress() = save(progressFile, progressSerializer) { it.progressByLesson }
    private fun saveLogs() = save(logsFile, logsSerializer) { it.dailyLogs }
    private fun saveVocabulary() = save(vocabFile, vocabSerializer) { it.vocabulary }

    private fun <T> save(file: File, serializer: KSerializer<T>, pick: (ActivityState) -> T) {
        val snapshot = pick(_state.value)
        scope.launch(writer) {
            runCatching {
                val tmp = File(file.parentFile, file.name + ".tmp")
                tmp.writeText(LessonJson.encodeToString(serializer, snapshot))
                if (!tmp.renameTo(file)) {
                    file.delete()
                    tmp.renameTo(file)
                }
            }
        }
    }

    private fun <T> readJson(file: File, serializer: KSerializer<T>): T? =
        runCatching { LessonJson.decodeFromString(serializer, file.readText()) }.getOrNull()
}
