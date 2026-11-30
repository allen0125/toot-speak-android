package com.allen0125.tootspeak.model

import kotlinx.serialization.Serializable
import kotlin.math.ceil

@Serializable
data class LessonProgress(
    val lessonID: String,
    val blindListenPasses: Int = 0,
    /** 0: unset, 1: ~35 %, 2: ~65 %, 3: 85 %+ */
    val comprehensionLevel: Int = 0,
    val completedStages: Set<LearningStage> = emptySet(),
    val dictatedSentenceIDs: Set<String> = emptySet(),
    val missedWords: List<String> = emptyList(),
    val bestDictationAccuracy: Double = 0.0,
    val recitationPasses: Int = 0,
    val bestRecitationSpeedRatio: Double = 0.0,
    val retellingDraft: String = "",
    val bestRetellingScore: Int = 0,
    val lastStudiedAt: Double = AppleDate.now(),
) {
    val masteryPercentage: Double
        get() = completedStages.size.toDouble() / LearningStage.entries.size

    val isMasteredPiece: Boolean get() = completedStages.size == LearningStage.entries.size
}

@Serializable
data class VocabularyItem(
    val term: String,
    val pos: String,
    val phonetic: String,
    val meaning: String,
    val contextSentence: String,
    val lessonID: String,
    val lessonTitle: String,
    /** Name of the collection the lesson belonged to when saved */
    val collectionName: String? = null,
    val addedAt: Double = AppleDate.now(),
    val reviewCount: Int = 0,
    /** 0…3 */
    val masteryScore: Int = 0,
) {
    val id: String get() = "${term.lowercase()}-$lessonID"
}

@Serializable
data class DailyActivityLog(
    /** yyyy-MM-dd in the device's time zone */
    val dateKey: String,
    val totalSeconds: Int = 0,
    val stageSeconds: Map<String, Int> = emptyMap(),
    val sentencesDictated: Int = 0,
    val recitationCount: Int = 0,
    val retellingCount: Int = 0,
    val lessonsStudied: Set<String> = emptySet(),
) {
    val totalMinutes: Int get() = ceil(totalSeconds / 60.0).toInt()

    /** Activity intensity 0…4 for the 16-week heatmap */
    val intensityLevel: Int
        get() {
            if (totalSeconds <= 0 && sentencesDictated == 0) return 0
            val score = totalSeconds / 60.0 + sentencesDictated * 0.8 + (recitationCount * 3 + retellingCount * 5)
            return when {
                score < 8 -> 1
                score < 20 -> 2
                score < 40 -> 3
                else -> 4
            }
        }
}
