package com.allen0125.tootspeak.ai

import com.allen0125.tootspeak.importing.LessonHeuristics
import com.allen0125.tootspeak.importing.LessonTextParser
import com.allen0125.tootspeak.model.AnalysisInfo
import com.allen0125.tootspeak.model.Collocation
import com.allen0125.tootspeak.model.Lesson
import com.allen0125.tootspeak.model.LessonSentence
import com.allen0125.tootspeak.model.SentenceNotes
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Runs the two-pass AI analysis of a lesson and folds the results into it:
 * 1. overview — Chinese title, level, preamble lines, guiding question, text fixes, collocations, retelling cues
 * 2. per-line notes in chunks (in parallel) — translation, structure, usage points, connected speech
 */
object LessonAnalyzer {
    const val CHUNK_SIZE = 10
    private val speechLabels = setOf("连读", "失爆", "弱读", "重音", "语调", "发音", "省音", "同化", "停顿")
    private val categories = setOf("短语动词", "固定表达", "动名搭配", "介词短语", "句型")

    private val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }

    @Serializable
    data class Overview(
        @SerialName("title_translation") val titleTranslation: String? = null,
        val level: Int? = null,
        @SerialName("preamble_ids") val preambleIDs: List<String>? = null,
        @SerialName("guiding_question") val guidingQuestion: String? = null,
        @SerialName("text_fixes") val textFixes: List<TextFix>? = null,
        val collocations: List<RawCollocation>? = null,
        @SerialName("retelling_anchors") val retellingAnchors: List<String>? = null,
    )

    @Serializable
    data class TextFix(val id: String, val text: String)

    @Serializable
    data class RawCollocation(
        val phrase: String,
        val ipa: String? = null,
        val category: String? = null,
        val meaning: String? = null,
        val usage: String? = null,
        @SerialName("sentence_id") val sentenceID: String? = null,
    )

    @Serializable
    data class NotesReply(val sentences: List<RawNote> = emptyList())

    @Serializable
    data class RawNote(
        val id: String,
        val translation: String? = null,
        val structure: String? = null,
        val points: List<String>? = null,
        val speech: List<String>? = null,
    )

    /** `progress(done, total)` counts finished requests (overview + chunks). */
    suspend fun analyze(
        input: Lesson,
        client: AIClient,
        levelOverride: Int?,
        concurrency: Int,
        progress: (Int, Int) -> Unit,
    ): Lesson {
        var lesson = input
        val estimatedChunks = max(1, ceil(lesson.sentences.size / CHUNK_SIZE.toDouble()).toInt())
        progress(0, estimatedChunks + 1)

        // Pass 1
        val overview = requestJSON(
            client, AnalysisPrompts.overviewSystem,
            AnalysisPrompts.overviewUser(lesson.title, lesson.sentences),
            AnalysisPrompts.overviewSchema, Overview.serializer(),
        )
        val (afterOverview, fixes) = applyOverview(overview, lesson)
        lesson = afterOverview
        val level = levelOverride?.takeIf { it in 1..4 } ?: min(4, max(1, overview.level ?: 2))

        // Pass 2
        val content = lesson.contentSentences
        val chunks = content.chunked(CHUNK_SIZE)
        val total = chunks.size + 1
        progress(1, total)
        val allLines = lesson.sentences
        val system = AnalysisPrompts.notesSystem(level)
        val finished = AtomicInteger(1)
        val semaphore = Semaphore(max(1, min(concurrency, max(1, chunks.size))))

        val notes = coroutineScope {
            chunks.map { chunk ->
                async {
                    semaphore.withPermit {
                        notesFor(chunk, allLines, system, client).also { progress(finished.incrementAndGet(), total) }
                    }
                }
            }.awaitAll()
        }.fold(mutableMapOf<String, SentenceNotes>()) { acc, map ->
            map.forEach { (k, v) -> acc.putIfAbsent(k, v) }
            acc
        }

        lesson = lesson.copy(sentences = lesson.sentences.map { s -> notes[s.id]?.let { s.copy(notes = it) } ?: s })
        return lesson.copy(
            wordCount = LessonHeuristics.wordCount(lesson),
            nativeWPM = LessonHeuristics.nativeWPM(lesson),
            analysis = AnalysisInfo(client.config.providerName, client.config.model, level, fixes),
        )
    }

    // MARK: - Pass 1 application

    /** Returns the updated lesson and the number of text fixes applied. */
    fun applyOverview(o: Overview, input: Lesson): Pair<Lesson, Int> {
        var lesson = input
        o.titleTranslation?.trim()?.takeIf { it.isNotEmpty() }?.let { lesson = lesson.copy(subtitle = it) }

        var fixes = 0
        val sentences = lesson.sentences.toMutableList()
        val byID = sentences.withIndex().associate { it.value.id to it.index }
        for (fix in o.textFixes.orEmpty()) {
            val i = byID[fix.id] ?: continue
            val fixed = LessonTextParser.clean(fix.text)
            val original = sentences[i].text
            // Only accept small corrections, never rewrites
            if (fixed.isEmpty() || fixed == original || similarity(original, fixed) < 0.85) continue
            sentences[i] = sentences[i].copy(
                text = fixed,
                liaisonHints = LessonHeuristics.liaisonHints(fixed),
                grammarNote = LessonHeuristics.grammarNote(fixed),
            )
            fixes++
        }
        o.preambleIDs?.toSet()?.let { set ->
            // Never hide the whole passage
            if (sentences.any { it.id !in set }) {
                for (i in sentences.indices) sentences[i] = sentences[i].copy(isPreamble = sentences[i].id in set)
            }
        }
        lesson = lesson.copy(sentences = sentences)
        o.guidingQuestion?.trim()?.takeIf { it.isNotEmpty() }?.let { lesson = lesson.copy(guidingQuestion = it) }

        val validIDs = sentences.map { it.id }.toSet()
        val seen = mutableSetOf<String>()
        val collocations = o.collocations.orEmpty().mapNotNull { c ->
            val phrase = c.phrase.trim()
            val sid = c.sentenceID
            if (phrase.isEmpty() || phrase.lowercase() in seen || sid == null || sid !in validIDs) return@mapNotNull null
            seen += phrase.lowercase()
            var ipa = c.ipa.orEmpty().trim()
            if (ipa.isNotEmpty() && !ipa.startsWith("/")) ipa = "/$ipa/"
            val category = c.category?.takeIf { it in categories } ?: "固定表达"
            Collocation(phrase, ipa, category, c.meaning.orEmpty(), c.usage.orEmpty(), sid)
        }.take(10)
        val anchors = o.retellingAnchors.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
        lesson = lesson.copy(collocations = collocations)
        lesson = lesson.copy(retellingAnchors = if (anchors.isEmpty()) LessonHeuristics.retellingAnchors(lesson) else anchors.take(3))
        return lesson to fixes
    }

    // MARK: - Pass 2

    private suspend fun notesFor(
        chunk: List<LessonSentence>,
        allLines: List<LessonSentence>,
        system: String,
        client: AIClient,
    ): Map<String, SentenceNotes> {
        val ids = chunk.map { it.id }
        val reply = try {
            requestJSON(client, system, AnalysisPrompts.notesUser(allLines, ids), AnalysisPrompts.notesSchema, NotesReply.serializer())
        } catch (e: AIException.Truncated) {
            if (chunk.size <= 1) throw e
            // Output limit hit: split the chunk and try again
            val half = chunk.size / 2
            val a = notesFor(chunk.subList(0, half), allLines, system, client)
            val b = notesFor(chunk.subList(half, chunk.size), allLines, system, client)
            return b + a
        }
        val out = mutableMapOf<String, SentenceNotes>()
        val wanted = ids.toSet()
        for (raw in reply.sentences) if (raw.id in wanted) out[raw.id] = sanitize(raw)
        // One retry for lines the model skipped
        val missing = chunk.filter { it.id !in out }
        if (missing.isNotEmpty() && missing.size < chunk.size) {
            runCatching {
                requestJSON(client, system, AnalysisPrompts.notesUser(allLines, missing.map { it.id }), AnalysisPrompts.notesSchema, NotesReply.serializer())
            }.getOrNull()?.sentences?.forEach { raw ->
                if (raw.id in wanted && raw.id !in out) out[raw.id] = sanitize(raw)
            }
        }
        return out
    }

    fun sanitize(raw: RawNote): SentenceNotes {
        val points = raw.points.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
        val speech = raw.speech.orEmpty().map { it.trim() }.filter { cue ->
            cue.contains("：") && cue.substringBefore("：") in speechLabels
        }
        return SentenceNotes(
            translation = raw.translation.orEmpty().trim(),
            structure = raw.structure.orEmpty().trim(),
            points = points.take(3),
            speech = speech.take(2),
        )
    }

    // MARK: - JSON round trip with one repair attempt

    private suspend fun <T> requestJSON(client: AIClient, system: String, user: String, schema: JsonObject, serializer: KSerializer<T>): T {
        val text = client.complete(system, user, schema)
        decode(text, serializer)?.let { return it }
        val repaired = client.complete(
            system,
            user + "\n\n上一次的输出不是合法的 JSON。请只输出一个符合要求的 JSON 对象，不要任何其他文字。",
            schema,
        )
        decode(repaired, serializer)?.let { return it }
        throw AIException.InvalidJSON(repaired.take(120))
    }

    private fun <T> decode(text: String, serializer: KSerializer<T>): T? {
        val candidate = JSONExtraction.obj(text) ?: return null
        return runCatching { json.decodeFromString(serializer, candidate) }.getOrNull()
    }

    /** Character-level similarity (0…1) used to reject rewrites disguised as typo fixes. */
    fun similarity(a: String, b: String): Double {
        val x = a.lowercase()
        val y = b.lowercase()
        if (x.isEmpty() && y.isEmpty()) return 1.0
        if (x.isEmpty() || y.isEmpty()) return 0.0
        var prev = IntArray(y.length + 1) { it }
        for (i in 1..x.length) {
            val cur = IntArray(y.length + 1)
            cur[0] = i
            for (j in 1..y.length) {
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (x[i - 1] == y[j - 1]) 0 else 1)
            }
            prev = cur
        }
        return 1 - prev[y.length].toDouble() / max(x.length, y.length)
    }
}
