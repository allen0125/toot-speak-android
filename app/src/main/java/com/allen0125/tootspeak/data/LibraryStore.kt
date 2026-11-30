package com.allen0125.tootspeak.data

import android.content.Context
import android.util.Log
import com.allen0125.tootspeak.model.Lesson
import com.allen0125.tootspeak.model.LessonCollection
import com.allen0125.tootspeak.model.LessonJson
import com.allen0125.tootspeak.model.Lexicon
import com.allen0125.tootspeak.model.LexiconEntry
import com.allen0125.tootspeak.model.WordLookup
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.util.UUID

data class LibraryState(
    val collections: List<LessonCollection> = emptyList(),
    val lessons: List<Lesson> = emptyList(),
    val isLexiconReady: Boolean = false,
) {
    fun lesson(id: String): Lesson? = lessons.firstOrNull { it.id == id }
    fun collection(id: String): LessonCollection? = collections.firstOrNull { it.id == id }
    fun lessons(collectionID: String?): List<Lesson> =
        if (collectionID == null) lessons else lessons.filter { it.collectionID == collectionID }

    fun search(query: String, collectionID: String?): List<Lesson> {
        val pool = lessons(collectionID)
        val q = query.trim().lowercase()
        if (q.isEmpty()) return pool
        return pool.filter { lesson ->
            lesson.title.lowercase().contains(q) ||
                lesson.subtitle.lowercase().contains(q) ||
                lesson.sentences.any { it.text.lowercase().contains(q) }
        }
    }
}

/**
 * The learner's own library: collections of imported lessons, persisted under files/Library:
 *
 *     collections.json
 *     Lessons/<lessonID>/lesson.json
 *     Lessons/<lessonID>/<audio file>
 *
 * The layout and JSON match the iOS app.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LibraryStore(private val context: Context, val rootDir: File = File(context.filesDir, "Library")) {
    private val _state = MutableStateFlow(LibraryState())
    val state: StateFlow<LibraryState> = _state.asStateFlow()

    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** Writes happen in order on one thread */
    private val writer = Dispatchers.IO.limitedParallelism(1)

    @Volatile private var lexicon: Lexicon? = null

    private val lessonsDir get() = File(rootDir, "Lessons")
    private val collectionsFile get() = File(rootDir, "collections.json")

    init {
        lessonsDir.mkdirs()
        load()
        preloadLexicon()
    }

    // MARK: - Paths

    fun folder(lessonID: String): File = File(lessonsDir, lessonID)

    fun audioFile(lesson: Lesson): File = File(folder(lesson.id), lesson.audioFilename)

    // MARK: - Queries

    val current: LibraryState get() = _state.value
    fun lesson(id: String): Lesson? = current.lesson(id)
    fun collection(id: String): LessonCollection? = current.collection(id)
    fun lessons(collectionID: String?): List<Lesson> = current.lessons(collectionID)

    // MARK: - Collections

    fun createCollection(name: String): LessonCollection {
        synchronized(lock) {
            val trimmed = name.trim()
            current.collections.firstOrNull { it.name == trimmed }?.let { return it }
            val collection = LessonCollection(UUID.randomUUID().toString().uppercase(), trimmed.ifEmpty { DEFAULT_COLLECTION_NAME })
            _state.update { it.copy(collections = it.collections + collection) }
            saveCollections()
            return collection
        }
    }

    /** The collection a course pack belongs to: same ID, else same name, else a new one with the pack's ID. */
    fun ensureCollection(id: String, name: String): LessonCollection {
        synchronized(lock) {
            collection(id)?.let { return it }
            val trimmed = name.trim()
            current.collections.firstOrNull { it.name == trimmed }?.let { return it }
            val collection = LessonCollection(id, trimmed.ifEmpty { DEFAULT_COLLECTION_NAME })
            _state.update { it.copy(collections = it.collections + collection) }
            saveCollections()
            return collection
        }
    }

    fun defaultCollection(): LessonCollection =
        current.collections.firstOrNull() ?: createCollection(DEFAULT_COLLECTION_NAME)

    fun renameCollection(id: String, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        synchronized(lock) {
            _state.update { s -> s.copy(collections = s.collections.map { if (it.id == id) it.copy(name = trimmed) else it }) }
            saveCollections()
        }
    }

    /** Deletes the collection together with its lessons and their audio. */
    fun deleteCollection(id: String) {
        lessons(id).forEach { deleteLesson(it.id) }
        synchronized(lock) {
            _state.update { s -> s.copy(collections = s.collections.filter { it.id != id }) }
            saveCollections()
        }
    }

    fun nextOrder(collectionID: String): Int = (lessons(collectionID).maxOfOrNull { it.order } ?: 0) + 1

    // MARK: - Lessons

    /** Persists a new lesson whose audio has already been copied to `audioFile(lesson)`. Call off the main thread. */
    fun add(lesson: Lesson) {
        folder(lesson.id).mkdirs()
        writeNow(lesson)
        synchronized(lock) { _state.update { it.copy(lessons = sorted(it.lessons + lesson, it.collections)) } }
    }

    /** Adds a lesson from a course pack, or replaces the lesson with the same ID: the audio is moved in. */
    fun install(lesson: Lesson, audioSource: File) {
        val dir = folder(lesson.id)
        dir.mkdirs()
        val old = lesson(lesson.id)
        if (old != null && old.audioFilename != lesson.audioFilename) File(dir, old.audioFilename).delete()
        val dest = File(dir, lesson.audioFilename)
        if (dest.exists()) dest.delete()
        if (!audioSource.renameTo(dest)) {
            audioSource.copyTo(dest, overwrite = true)
            audioSource.delete()
        }
        writeNow(lesson)
        synchronized(lock) {
            _state.update { s ->
                val others = s.lessons.filter { it.id != lesson.id }
                s.copy(lessons = sorted(others + lesson, s.collections))
            }
        }
    }

    fun update(lesson: Lesson) {
        synchronized(lock) {
            if (lesson(lesson.id) == null) return
            _state.update { s -> s.copy(lessons = sorted(s.lessons.map { if (it.id == lesson.id) lesson else it }, s.collections)) }
        }
        scope.launch(writer) { runCatching { writeNow(lesson) } }
    }

    fun renameLesson(id: String, title: String) {
        val lesson = lesson(id) ?: return
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return
        update(lesson.copy(title = trimmed))
    }

    fun moveLesson(id: String, collectionID: String) {
        val lesson = lesson(id) ?: return
        if (lesson.collectionID == collectionID) return
        update(lesson.copy(collectionID = collectionID, order = nextOrder(collectionID)))
    }

    fun deleteLesson(id: String) {
        synchronized(lock) { _state.update { s -> s.copy(lessons = s.lessons.filter { it.id != id }) } }
        scope.launch(writer) { folder(id).deleteRecursively() }
    }

    /** Total size of the library on disk, in MB. */
    fun diskUsageMB(): Double = rootDir.walkTopDown().filter { it.isFile }.sumOf { it.length() } / 1_048_576.0

    // MARK: - Persistence

    private fun load() {
        val collections = runCatching {
            LessonJson.decodeFromString(ListSerializer(LessonCollection.serializer()), collectionsFile.readText())
        }.getOrElse { emptyList() }
        val loaded = mutableListOf<Lesson>()
        lessonsDir.listFiles()?.forEach { dir ->
            val file = File(dir, "lesson.json")
            if (!file.exists()) return@forEach
            try {
                loaded += LessonJson.decodeFromString(Lesson.serializer(), file.readText())
            } catch (e: Exception) {
                Log.w(TAG, "Skipping unreadable lesson at ${file.path}", e)
            }
        }
        _state.value = LibraryState(collections, sorted(loaded, collections))
        // Lessons whose collection vanished go to the default collection
        val known = collections.map { it.id }.toSet()
        val orphans = loaded.filter { it.collectionID !in known }
        if (orphans.isNotEmpty()) {
            val fallback = defaultCollection()
            orphans.forEach { update(it.copy(collectionID = fallback.id)) }
        }
    }

    private fun writeNow(lesson: Lesson) {
        val dir = folder(lesson.id)
        if (!dir.exists()) return // deleted meanwhile
        val tmp = File(dir, "lesson.json.tmp")
        tmp.writeText(LessonJson.encodeToString(Lesson.serializer(), lesson))
        if (!tmp.renameTo(File(dir, "lesson.json"))) {
            File(dir, "lesson.json").delete()
            tmp.renameTo(File(dir, "lesson.json"))
        }
    }

    private fun saveCollections() {
        val snapshot = current.collections
        scope.launch(writer) {
            rootDir.mkdirs()
            val tmp = File(rootDir, "collections.json.tmp")
            tmp.writeText(LessonJson.encodeToString(ListSerializer(LessonCollection.serializer()), snapshot))
            tmp.renameTo(collectionsFile)
        }
    }

    private fun sorted(lessons: List<Lesson>, collections: List<LessonCollection>): List<Lesson> {
        val rank = collections.withIndex().associate { it.value.id to it.index }
        return lessons.sortedWith(compareBy<Lesson>({ rank[it.collectionID] ?: Int.MAX_VALUE }, { it.order }))
    }

    // MARK: - Offline lexicon

    private fun preloadLexicon() {
        scope.launch {
            val loaded = runCatching {
                context.assets.open("lexicon.json").bufferedReader().use { reader ->
                    LessonJson.decodeFromString(Lexicon.serializer(), reader.readText())
                }
            }.onFailure { Log.w(TAG, "Lexicon unavailable", it) }.getOrNull()
            lexicon = loaded
            _state.update { it.copy(isLexiconReady = loaded != null) }
        }
    }

    val lexiconEntries: Map<String, LexiconEntry> get() = lexicon?.entries ?: emptyMap()

    private val contractionSuffix = Regex("'(s|t|re|ve|d|ll|m)$")
    private val formOnlyMarkers = listOf("的过去", "的复数", "的现在分词", "的第三人称", "的比较级", "的最高级")

    fun lookup(rawWord: String): WordLookup? {
        val lex = lexicon ?: return null
        val word = rawWord.lowercase().replace('’', '\'').trim { !it.isLetter() }
        if (word.isEmpty()) return null

        val candidates = mutableListOf(word)
        contractionSuffix.find(word)?.let { candidates += word.substring(0, it.range.first) }
        if (word.contains('-')) candidates += word.split('-').filter { it.isNotEmpty() }

        for (key in candidates) {
            val entry = lex.entries[key]
            if (entry != null) {
                val lemmaKey = entry.l
                val lemma = lemmaKey?.let { lex.entries[it] }
                if (lemmaKey != null && lemma != null) {
                    // "realised": the form's own line is often just "realise的过去分词"
                    val formOnly = entry.t.all { sense -> formOnlyMarkers.any { sense.contains(it) } }
                    return WordLookup(
                        headword = key,
                        phonetic = entry.p.ifEmpty { lemma.p },
                        senses = if (formOnly) lemma.t else entry.t,
                        lemma = lemmaKey,
                        isOxford3000 = (lemma.o ?: entry.o) == 1,
                        tags = lemma.x ?: entry.x,
                    )
                }
                return WordLookup(key, entry.p, entry.t, null, entry.o == 1, entry.x)
            }
            val lemmaKey = lex.forms[key]
            val lemma = lemmaKey?.let { lex.entries[it] }
            if (lemmaKey != null && lemma != null) {
                return WordLookup(key, lemma.p, lemma.t, lemmaKey, lemma.o == 1, lemma.x)
            }
        }
        return null
    }

    companion object {
        const val DEFAULT_COLLECTION_NAME = "我的课程"
        private const val TAG = "LibraryStore"
    }
}
