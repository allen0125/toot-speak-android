package com.allen0125.tootspeak.importing

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.core.net.toUri
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import com.allen0125.tootspeak.BuildConfig
import com.allen0125.tootspeak.ai.AIClient
import com.allen0125.tootspeak.ai.AIException
import com.allen0125.tootspeak.ai.AISettingsStore
import com.allen0125.tootspeak.ai.LessonAnalyzer
import com.allen0125.tootspeak.data.AppSettings
import com.allen0125.tootspeak.data.LibraryStore
import com.allen0125.tootspeak.model.AlignmentInfo
import com.allen0125.tootspeak.model.AlignmentMethod
import com.allen0125.tootspeak.model.Lesson
import com.allen0125.tootspeak.model.LessonJson
import com.allen0125.tootspeak.model.LessonSentence
import com.allen0125.tootspeak.speech.AudioAligner
import com.allen0125.tootspeak.speech.SpeechEngineSelector
import com.allen0125.tootspeak.speech.TimedLine
import com.allen0125.tootspeak.speech.Timings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.time.Instant
import java.util.UUID

/**
 * Imports, on-device alignment and AI analysis, one job at a time, with per-lesson status for the UI.
 * The queue is saved to Library/pending-jobs.json and drained by a WorkManager worker running as a
 * foreground service, so a large batch carries on when the app is in the background and resumes
 * after the process is killed.
 */
class ImportCoordinator(
    private val context: Context,
    private val library: LibraryStore,
    private val ai: AISettingsStore,
    private val settings: AppSettings,
    private val speech: SpeechEngineSelector,
) {
    sealed interface Phase {
        val label: String
        val isActive: Boolean get() = this !is Failed

        data object Queued : Phase { override val label = "排队中" }
        data class Aligning(val status: String) : Phase { override val label get() = status }
        data class Analyzing(val done: Int, val total: Int) : Phase { override val label get() = "AI 解析 $done/$total" }
        data class Failed(val message: String) : Phase { override val label get() = message }
    }

    @Serializable
    data class Job(val kind: String, val lessonID: String, val grantID: String? = null) {
        companion object {
            fun align(id: String) = Job("align", id)
            fun analyze(id: String, grantID: String) = Job("analyze", id, grantID)
        }
    }

    private val _phases = MutableStateFlow<Map<String, Phase>>(emptyMap())
    val phases: StateFlow<Map<String, Phase>> = _phases.asStateFlow()

    /** Error to show once (snackbar) */
    val lastMessage = MutableStateFlow<String?>(null)
    /** Non-error outcome to show once (e.g. a course pack was imported) */
    val notice = MutableStateFlow<String?>(null)
    /** Set while a course pack is being read or written */
    val packActivity = MutableStateFlow<String?>(null)

    private val lock = Any()
    private val queue = mutableListOf<Job>()
    private var current: Job? = null
    private var workerScheduled = false
    private val queueFile get() = File(library.rootDir, "pending-jobs.json")
    private val jobsSerializer = ListSerializer(Job.serializer())

    init {
        restoreQueue()
    }

    val pendingCount: Int
        get() = synchronized(lock) { (queue.map { it.lessonID } + listOfNotNull(current?.lessonID)).toSet().size }

    private fun setPhase(id: String, phase: Phase?) = _phases.update { if (phase == null) it - id else it + (id to phase) }

    // MARK: - Public entry points

    /** Copies files into the library right away (picker grants are temporary), then queues processing. */
    suspend fun importItems(items: List<ImportItem>, collectionID: String, analysisGrantID: String?, progress: (Int) -> Unit = {}): List<String> {
        val created = mutableListOf<String>()
        for ((i, item) in items.withIndex()) {
            try {
                val lesson = createLesson(item, collectionID)
                created += lesson.id
                setPhase(lesson.id, Phase.Queued)
                synchronized(lock) {
                    queue += Job.align(lesson.id)
                    if (analysisGrantID != null && ai.current.sharingGrant?.id == analysisGrantID) {
                        queue += Job.analyze(lesson.id, analysisGrantID)
                    }
                }
                saveQueue()
                startWorker()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastMessage.value = "「${item.title}」导入失败：${e.message ?: e.javaClass.simpleName}"
            }
            progress(i + 1)
        }
        return created
    }

    // MARK: - Course packs

    /** Writes a collection with its lessons, notes and audio to a `.tootpack` in cache/exports. */
    suspend fun exportPack(collectionID: String): File = withContext(Dispatchers.IO) {
        val collection = library.collection(collectionID) ?: throw CoursePack.PackException.Damaged("合集不存在")
        val lessons = library.lessons(collectionID)
        if (lessons.isEmpty()) throw CoursePack.PackException.Damaged("合集里还没有课程")
        packActivity.value = "正在打包「${collection.name}」…"
        try {
            val sources = lessons.map {
                CoursePack.Source(it.id, LessonJson.encodeToString(Lesson.serializer(), it).toByteArray(), library.audioFile(it), it.audioFilename)
            }
            val manifest = CoursePack.Manifest(
                format = CoursePack.FORMAT_NAME,
                version = CoursePack.CURRENT_VERSION,
                generator = "Toot Speak Android ${BuildConfig.VERSION_NAME}",
                createdAt = Instant.now().toString(),
                collection = CoursePack.CollectionInfo(collection.id, collection.name),
                lessons = lessons.map { it.id },
            )
            val dir = File(context.cacheDir, "exports")
            dir.deleteRecursively()
            dir.mkdirs()
            val safeName = collection.name.replace(Regex("[/\\\\:?%*|\"<>]"), "-")
            val file = File(dir, "$safeName.${CoursePack.FILE_EXTENSION}")
            try {
                file.outputStream().buffered(1 shl 16).use { CoursePack.write(manifest, sources, it) }
            } catch (e: Exception) {
                file.delete()
                throw e
            }
            file
        } finally {
            packActivity.value = null
        }
    }

    /**
     * Imports a `.tootpack`. Lessons keep their IDs: ones already in the library are updated in place
     * (and keep their progress, collection and position), new ones join the pack's collection.
     */
    suspend fun importPack(uri: Uri): Boolean = importPack { context.contentResolver.openInputStream(uri) ?: throw CoursePack.PackException.NotAPack() }

    suspend fun importPack(open: () -> java.io.InputStream): Boolean = withContext(Dispatchers.IO) {
        val grantID = ai.automaticAnalysisGrantID
        packActivity.value = "正在导入课程包…"
        val work = File(context.cacheDir, "pack-${UUID.randomUUID()}")
        try {
            val contents = open().buffered(1 shl 16).use { CoursePack.read(it, work) }
            val packCollection = contents.manifest.collection
            val target = library.ensureCollection(packCollection.id, packCollection.name)
            var added = 0
            var updated = 0
            for (entry in contents.entries) {
                var lesson = entry.lesson
                val existing = library.lesson(lesson.id)
                if (existing != null) {
                    lesson = lesson.copy(collectionID = existing.collectionID, order = existing.order)
                    updated++
                } else {
                    if (target.id != packCollection.id) lesson = lesson.copy(order = library.nextOrder(target.id))
                    lesson = lesson.copy(collectionID = target.id)
                    added++
                }
                library.install(lesson, entry.audioFile)
                // Lessons that were never matched against their audio still get aligned here
                val method = lesson.alignment?.method
                if (method == null || method == AlignmentMethod.LRC || method == AlignmentMethod.ESTIMATED) realign(lesson.id)
                if (lesson.analysis == null && grantID != null && grantID == ai.automaticAnalysisGrantID) analyze(lesson.id, grantID)
            }
            notice.value = "已导入「${target.name}」：" +
                listOfNotNull(if (added > 0) "新增 $added 课" else null, if (updated > 0) "更新 $updated 课" else null).joinToString("，")
            lastMessage.value = null
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastMessage.value = "课程包导入失败：${e.message ?: e.javaClass.simpleName}"
            false
        } finally {
            work.deleteRecursively()
            packActivity.value = null
        }
    }

    fun realign(lessonID: String) = enqueue(Job.align(lessonID))

    fun analyze(lessonID: String, grantID: String) {
        if (ai.current.sharingGrant?.id != grantID) {
            setPhase(lessonID, Phase.Failed(AIException.PermissionRequired().message!!))
            return
        }
        enqueue(Job.analyze(lessonID, grantID))
    }

    private fun enqueue(job: Job) {
        synchronized(lock) {
            if (current == job || job in queue) return
            if (current?.lessonID != job.lessonID) setPhase(job.lessonID, Phase.Queued)
            queue += job
        }
        saveQueue()
        startWorker()
    }

    // MARK: - Persisted queue

    private fun saveQueue() {
        val jobs = synchronized(lock) { listOfNotNull(current) + queue }
        runCatching {
            if (jobs.isEmpty()) queueFile.delete() else queueFile.writeText(LessonJson.encodeToString(jobsSerializer, jobs))
        }
    }

    /** Picks up the jobs an earlier session did not finish, including the one that was running. */
    private fun restoreQueue() {
        val jobs = runCatching { LessonJson.decodeFromString(jobsSerializer, queueFile.readText()) }.getOrNull() ?: return
        synchronized(lock) {
            queue.clear()
            queue += jobs.filter { job ->
                if (library.lesson(job.lessonID) == null) return@filter false
                if (job.kind == "analyze") job.grantID != null && job.grantID == ai.current.sharingGrant?.id else true
            }
            queue.forEach { setPhase(it.lessonID, Phase.Queued) }
        }
        saveQueue()
        startWorker()
    }

    // MARK: - Lesson creation

    private suspend fun createLesson(item: ImportItem, collectionID: String): Lesson = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString().uppercase()
        val ext = item.audio.extension.ifEmpty { "m4a" }
        val audioFilename = "audio.$ext"
        val folder = library.folder(id)
        val audioDest = File(folder, audioFilename)
        val transcriptData: ByteArray?
        try {
            folder.mkdirs()
            val input = context.contentResolver.openInputStream(item.audio.ref.toUri()) ?: throw java.io.IOException("无法读取音频")
            input.use { inp -> audioDest.outputStream().use { inp.copyTo(it, 1 shl 16) } }
            transcriptData = item.transcript?.let { t ->
                SafFiles.readBytes(context, t.ref) ?: throw java.io.IOException("无法读取字幕 ${t.name}")
            }
        } catch (e: Exception) {
            folder.deleteRecursively()
            throw e
        }

        val parsed = if (transcriptData != null) {
            LessonTextParser.parse(LessonTextParser.decode(transcriptData), item.transcript?.extension ?: "txt")
        } else {
            ParsedTranscript(null, emptyList())
        }
        val duration = audioDuration(audioDest)
        val title = item.title.ifEmpty { parsed.title ?: "未命名" }

        val timed = if (parsed.hasTimestamps) Timings.lrcTimings(parsed.lines, duration) else Timings.estimatedTimings(parsed.lines, duration)
        val (sentences, question) = makeSentences(timed, id, title)
        var lesson = Lesson(
            id = id, collectionID = collectionID, order = library.nextOrder(collectionID), title = title,
            duration = duration, audioFilename = audioFilename, sentences = sentences, guidingQuestion = question,
            alignment = if (parsed.lines.isEmpty()) null else AlignmentInfo(if (parsed.hasTimestamps) AlignmentMethod.LRC else AlignmentMethod.ESTIMATED, 0.0),
        )
        lesson = refreshDerived(lesson)
        library.add(lesson)
        lesson
    }

    private fun audioDuration(file: File): Double = runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.path)
            (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000.0
        } finally {
            retriever.release()
        }
    }.getOrDefault(0.0)

    /** Sentences with the spoken opening marked, plus the guiding question found in it. */
    private fun makeSentences(lines: List<TimedLine>, lessonID: String, title: String): Pair<List<LessonSentence>, String?> {
        val opening = com.allen0125.tootspeak.importing.LessonHeuristics.opening(lines.map { it.text }, title)
        val sentences = lines.mapIndexed { i, line ->
            val isPreamble = i in opening.preamble
            LessonSentence(
                id = "$lessonID-s$i", index = i, startTime = line.start, endTime = line.end, text = line.text,
                isPreamble = isPreamble,
                liaisonHints = if (isPreamble) emptyList() else LessonHeuristics.liaisonHints(line.text),
                grammarNote = if (isPreamble) null else LessonHeuristics.grammarNote(line.text),
            )
        }
        return sentences to opening.question
    }

    /** Recomputes everything derived locally from text and timings. */
    private fun refreshDerived(input: Lesson): Lesson {
        var lesson = input.copy(wordCount = LessonHeuristics.wordCount(input), nativeWPM = LessonHeuristics.nativeWPM(input))
        if (lesson.keyExpressions.isEmpty()) lesson = lesson.copy(keyExpressions = LessonHeuristics.keyExpressions(lesson, library.lexiconEntries))
        if (lesson.retellingAnchors.isEmpty()) lesson = lesson.copy(retellingAnchors = LessonHeuristics.retellingAnchors(lesson))
        return lesson
    }

    // MARK: - Worker

    private fun startWorker() {
        synchronized(lock) {
            if (workerScheduled || queue.isEmpty()) return
            workerScheduled = true
        }
        val request = OneTimeWorkRequestBuilder<ProcessingWorker>()
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(ProcessingWorker.NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    /** Called by [ProcessingWorker]: runs jobs until the queue is empty. */
    suspend fun drain(onProgress: (pending: Int, label: String) -> Unit) {
        try {
            while (true) {
                val job = synchronized(lock) {
                    val next = queue.removeFirstOrNull()
                    current = next
                    if (next == null) workerScheduled = false
                    next
                } ?: break
                saveQueue()
                val title = library.lesson(job.lessonID)?.title ?: ""
                onProgress(pendingCount, if (job.kind == "align") "正在对齐「$title」" else "正在解析「$title」")
                try {
                    if (job.kind == "align") runAlignment(job.lessonID) else runAnalysis(job.lessonID, job.grantID)
                } catch (e: CancellationException) {
                    // Put the job back so the next run picks it up
                    synchronized(lock) { queue.add(0, job) }
                    throw e
                } catch (e: Exception) {
                    setPhase(job.lessonID, Phase.Failed(e.message ?: "处理失败"))
                }
                synchronized(lock) { current = null }
                saveQueue()
            }
        } finally {
            synchronized(lock) {
                current = null
                workerScheduled = false
            }
            saveQueue()
            // Jobs queued while the worker was stopping
            startWorker()
        }
    }

    private suspend fun runAlignment(id: String) {
        val lesson = library.lesson(id) ?: run { setPhase(id, null); return }
        setPhase(id, Phase.Aligning("对齐中…"))
        val lines = lesson.sentences.map { ParsedLine(it.startTime, it.text) }
        val plan = speech.plan(settings.current)
        val outcome = AudioAligner.align(
            audio = library.audioFile(lesson),
            lines = lines,
            duration = lesson.duration,
            plan = plan,
            workDir = context.cacheDir,
        ) { status -> if (_phases.value[id] is Phase.Aligning) setPhase(id, Phase.Aligning(status)) }

        var updated = library.lesson(id) ?: return
        if (updated.sentences.isEmpty() || updated.sentences.size != outcome.lines.size) {
            // Audio-only import (or a transcript that changed shape): lines come from recognition
            val (sentences, question) = makeSentences(outcome.lines, id, updated.title)
            updated = updated.copy(
                sentences = sentences,
                guidingQuestion = if (updated.analysis == null) question else updated.guidingQuestion,
                keyExpressions = emptyList(),
                retellingAnchors = emptyList(),
            )
        } else {
            updated = updated.copy(
                sentences = updated.sentences.mapIndexed { i, s -> s.copy(startTime = outcome.lines[i].start, endTime = outcome.lines[i].end) },
            )
        }
        if (updated.duration <= 0 && outcome.lines.isNotEmpty()) updated = updated.copy(duration = outcome.lines.last().end)
        updated = refreshDerived(updated.copy(alignment = outcome.info))
        library.update(updated)
        if (updated.sentences.isEmpty()) {
            setPhase(id, Phase.Failed(outcome.info.note ?: "没有识别到可学习的英语内容"))
        } else {
            setPhase(id, if (synchronized(lock) { queue.any { it.lessonID == id } }) Phase.Queued else null)
        }
    }

    private suspend fun runAnalysis(id: String, grantID: String?) {
        val lesson = library.lesson(id) ?: run { setPhase(id, null); return }
        val grant = ai.current.sharingGrant
        if (grantID == null || grant == null || grant.id != grantID) {
            setPhase(id, Phase.Failed(AIException.PermissionRequired().message!!))
            return
        }
        val config = ai.resolved ?: run {
            setPhase(id, Phase.Failed(AIException.NotConfigured().message!!))
            return
        }
        if (config.recipient != grant.recipient) {
            setPhase(id, Phase.Failed(AIException.PermissionRequired().message!!))
            return
        }
        if (lesson.sentences.isEmpty()) {
            setPhase(id, Phase.Failed("这一课还没有文本可以解析"))
            return
        }
        setPhase(id, Phase.Analyzing(0, 1))
        val level = ai.current.explanationLevel.takeIf { it != 0 }
        try {
            val client = AIClient(config, ai.lessonTransport(grantID))
            val analyzed = LessonAnalyzer.analyze(lesson, client, level, ai.current.maxConcurrency) { done, total ->
                if (_phases.value[id] is Phase.Analyzing) setPhase(id, Phase.Analyzing(done, total))
            }
            // Keep timings and placement that may have changed while the AI was working
            var merged = analyzed
            val latest = library.lesson(id)
            if (latest != null && latest.sentences.size == merged.sentences.size) {
                merged = merged.copy(
                    sentences = merged.sentences.mapIndexed { i, s ->
                        s.copy(startTime = latest.sentences[i].startTime, endTime = latest.sentences[i].endTime)
                    },
                    alignment = latest.alignment,
                    collectionID = latest.collectionID,
                    title = latest.title,
                )
            }
            library.update(merged)
            setPhase(id, null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            setPhase(id, Phase.Failed("解析失败：${e.message ?: e.javaClass.simpleName}"))
        }
    }
}
