package com.allen0125.tootspeak.importing

import java.util.UUID

/**
 * A file found by a folder scan or picked directly. `path` holds the folder names from the picked
 * root down to the file, with the file name last; `ref` is an opaque handle (a content URI).
 */
data class SourceFile(val path: List<String>, val ref: String) {
    val name: String get() = path.last()
    val extension: String get() = name.substringAfterLast('.', "").lowercase()
    val stem: String get() = if (name.contains('.')) name.substringBeforeLast('.') else name
    val parent: List<String> get() = path.dropLast(1)
}

/** A user-picked audio file and (optionally) its LRC / text transcript. */
data class ImportItem(
    val audio: SourceFile,
    val transcript: SourceFile?,
    val title: String,
    val id: String = UUID.randomUUID().toString(),
)

/**
 * Turns picked files or folders into import groups (one per book / folder), pairs every audio
 * file with its transcript and derives tidy lesson titles from file names. Pure logic.
 */
object ImportPlanner {
    data class Group(
        /** Suggested collection name: the folder the lessons came from */
        val name: String,
        val items: List<ImportItem>,
        val orphanTranscripts: List<String>,
        val id: String = UUID.randomUUID().toString(),
    )

    val audioExtensions = setOf("mp3", "m4a", "m4b", "wav", "aac", "aif", "aiff", "caf", "flac", "mp4", "ogg", "opus", "amr", "3gp")
    val transcriptExtensions = setOf("lrc", "txt")

    /**
     * Folder names that only separate media types inside one book ("NCE2/mp3" + "NCE2/lrc"):
     * their files belong to the parent folder's group.
     */
    val containerFolderNames = setOf(
        "mp3", "mp3s", "audio", "audios", "sound", "sounds", "tracks", "音频", "录音", "听力",
        "lrc", "lrcs", "字幕", "歌词", "text", "texts", "txt", "transcript", "transcripts",
        "subtitle", "subtitles", "文本", "课文", "原文",
    )

    /** File names that say nothing about the lesson ("Unit 1/audio.mp3") */
    val genericFileNames = setOf("audio", "sound", "track", "recording", "listening", "mp3", "录音", "音频", "听力", "课文")

    fun isAudio(file: SourceFile) = file.extension in audioExtensions
    fun isTranscript(file: SourceFile) = file.extension in transcriptExtensions

    // MARK: - Entry points

    /**
     * Every folder below the picked root that holds audio becomes a group named after that folder.
     * `transcriptTitle` reads an LRC file's [ti:] tag when titles cannot come from file names.
     */
    fun scan(rootName: String, files: List<SourceFile>, transcriptTitle: (SourceFile) -> String? = { null }): List<Group> {
        data class Folder(val dir: List<String>, val audios: MutableList<SourceFile>, val texts: MutableList<SourceFile>)

        val byFolder = linkedMapOf<List<String>, Folder>()
        for (file in files) {
            if (!isAudio(file) && !isTranscript(file)) continue
            val dir = groupDirectory(file)
            val entry = byFolder.getOrPut(dir) { Folder(dir, mutableListOf(), mutableListOf()) }
            if (isAudio(file)) entry.audios += file else entry.texts += file
        }

        // Pair inside each folder first: folder-per-lesson layouts reuse names like "audio.mp3"
        data class Bucket(val dir: List<String>, val pairs: MutableList<Pair>, val orphans: MutableList<SourceFile>)

        val buckets = linkedMapOf<List<String>, Bucket>()
        for (entry in byFolder.values) {
            val (paired, orphans) = pair(entry.audios, entry.texts)
            val pairs = paired.toMutableList()
            var dir = entry.dir
            if (pairs.size == 1 && entry.dir.isNotEmpty()) {
                // A folder per lesson belongs to the book above it, and usually carries the lesson title
                val folderName = entry.dir.last()
                val fileTitle = cleanTitle(pairs[0].name)
                if (isMeaningful(cleanTitle(folderName)) || !isMeaningful(fileTitle) ||
                    fileTitle.lowercase() in genericFileNames
                ) {
                    pairs[0] = pairs[0].copy(name = folderName)
                }
                dir = entry.dir.dropLast(1)
            }
            val bucket = buckets.getOrPut(dir) { Bucket(dir, mutableListOf(), mutableListOf()) }
            bucket.pairs += pairs
            bucket.orphans += orphans
        }
        return buckets.values
            .filter { it.pairs.isNotEmpty() }
            .sortedWith { a, b -> NaturalOrder.compare(naturalKey(a.dir.joinToString("/")), naturalKey(b.dir.joinToString("/"))) }
            .map { bucket ->
                val pairs = bucket.pairs.sortedWith { a, b -> NaturalOrder.compare(naturalKey(a.name), naturalKey(b.name)) }
                makeGroup(groupName(bucket.dir, rootName), pairs, bucket.orphans, transcriptTitle)
            }
    }

    /** Files picked one by one: a single group named after their folder, when it is known. */
    fun plan(files: List<SourceFile>, transcriptTitle: (SourceFile) -> String? = { null }): Group {
        val audios = files.filter(::isAudio)
        val texts = files.filter(::isTranscript)
        val parent = (audios.firstOrNull() ?: files.firstOrNull())?.parent.orEmpty()
        var name = parent.lastOrNull() ?: ""
        if (name.lowercase() in containerFolderNames) {
            name = parent.dropLast(1).lastOrNull() ?: ""
        }
        val (pairs, orphans) = pair(audios, texts)
        return makeGroup(name, pairs, orphans, transcriptTitle)
    }

    // MARK: - Grouping

    private fun makeGroup(name: String, pairs: List<Pair>, orphans: List<SourceFile>, transcriptTitle: (SourceFile) -> String?): Group {
        val fromTranscripts = pairs.map { p -> p.transcript?.takeIf { it.extension == "lrc" }?.let(transcriptTitle) }
        val titles = lessonTitles(pairs.map { it.name }, fromTranscripts)
        val items = pairs.zip(titles).map { (p, title) -> ImportItem(p.audio, p.transcript, title) }
        return Group(name, items, orphans.map { it.name }.sorted())
    }

    private fun groupDirectory(file: SourceFile): List<String> {
        val parent = file.parent
        if (parent.isNotEmpty() && parent.last().lowercase() in containerFolderNames) {
            return parent.dropLast(1)
        }
        return parent
    }

    private fun groupName(dir: List<String>, rootName: String): String {
        val name = dir.lastOrNull() ?: rootName
        if (name.lowercase() in containerFolderNames) {
            return if (dir.size >= 2) dir[dir.size - 2] else rootName
        }
        return name
    }

    private val chineseDigits = mapOf('一' to '1', '二' to '2', '三' to '3', '四' to '4', '五' to '5', '六' to '6', '七' to '7', '八' to '8', '九' to '9')

    /** "第三册" must sort after "第二册": read Chinese numerals as digits for ordering. */
    fun naturalKey(s: String): String = String(s.map { chineseDigits[it] ?: it }.toCharArray())

    // MARK: - Pairing

    data class Pair(
        val audio: SourceFile,
        val transcript: SourceFile?,
        /** What the title is derived from: the audio's file name, or its lesson folder's name */
        val name: String,
    )

    /**
     * Pairs audio with transcripts: same name, then same name ignoring punctuation and case, then the
     * lesson number ("NCE2-01.mp3" ↔ "01.lrc"); a single audio picked with a single transcript always pairs.
     */
    fun pair(audios: List<SourceFile>, transcripts: List<SourceFile>): kotlin.Pair<List<Pair>, List<SourceFile>> {
        val sortedAudios = audios.sortedWith { a, b -> NaturalOrder.compare(naturalKey(a.name), naturalKey(b.name)) }
        val matched = linkedMapOf<SourceFile, SourceFile>()
        val remaining = transcripts.toMutableList()

        val keys: List<(SourceFile) -> String> = listOf({ it.stem.lowercase() }, ::looseStem)
        for (key in keys) {
            val byKey = mutableMapOf<String, MutableList<SourceFile>>()
            for (t in remaining) byKey.getOrPut(key(t)) { mutableListOf() } += t
            for (audio in sortedAudios) {
                if (matched.containsKey(audio)) continue
                val candidates = byKey[key(audio)] ?: continue
                val first = candidates.firstOrNull { it in remaining } ?: continue
                // Prefer .lrc over .txt when both exist
                val best = candidates.firstOrNull { it in remaining && it.extension == "lrc" } ?: first
                matched[audio] = best
                remaining.remove(best)
            }
        }

        val unmatchedAudios = sortedAudios.filter { !matched.containsKey(it) }
        if (unmatchedAudios.isNotEmpty() && remaining.isNotEmpty()) {
            // Number positions are read across the whole folder: a lone leftover "NCE2-03" would
            // otherwise be keyed by its book number (2) rather than its lesson number (3)
            val audioNumbers = distinguishingNumbers(sortedAudios).takeIf { n -> unmatchedAudios.all { it in n } }
                ?: distinguishingNumbers(unmatchedAudios)
            val textNumbers = distinguishingNumbers(remaining)
            val textByNumber = mutableMapOf<Int, SourceFile>()
            for ((file, n) in textNumbers) textByNumber.putIfAbsent(n, file)
            for (audio in unmatchedAudios) {
                val n = audioNumbers[audio] ?: continue
                val t = textByNumber[n] ?: continue
                if (t !in remaining) continue
                matched[audio] = t
                remaining.remove(t)
            }
        }

        // Exactly one audio and one transcript picked: they belong together whatever their names
        if (audios.size == 1 && transcripts.size == 1 && matched.isEmpty()) {
            matched[audios[0]] = remaining.removeAt(0)
        }
        return sortedAudios.map { Pair(it, matched[it], it.stem) } to remaining
    }

    /** Letters and digits only, lower-cased: "01 - A Private Conversation" == "01_a_private_conversation" */
    fun looseStem(file: SourceFile): String = file.stem.lowercase().filter { it.isLetterOrDigit() }

    private val digitsPattern = Regex("\\d+")

    fun numbers(s: String): List<Int> = digitsPattern.findAll(s).mapNotNull { it.value.toIntOrNull() }.toList()

    /** The first number position whose value differs for every numbered file ("NCE2-07" -> 7, not 2). */
    fun distinguishingNumbers(files: List<SourceFile>): Map<SourceFile, Int> {
        val lists = files.map { numbers(it.stem) }
        val longest = lists.maxOfOrNull { it.size } ?: 0
        for (i in 0 until longest) {
            val keyed = files.zip(lists).filter { it.second.size > i }.map { it.first to it.second[i] }
            if (keyed.map { it.second }.toSet().size == keyed.size) return keyed.toMap()
        }
        return emptyMap()
    }

    // MARK: - Titles

    /**
     * Titles from file names: drop a label shared by the whole folder ("Lesson 01 …", "NCE2-01 …")
     * and the numbering; fall back to the transcript's [ti:] title, then the bare file name.
     */
    fun lessonTitles(stems: List<String>, transcriptTitles: List<String?>): List<String> {
        var prefix = if (stems.size > 1) commonPrefix(stems) else ""
        while (prefix.isNotEmpty() && prefix.last().isDigit()) prefix = prefix.dropLast(1)
        // Only a label in front of the lesson number counts ("Lesson 0|1", never "A P|rivate")
        val labelPrefix = prefix.isNotEmpty() && stems.all { it.drop(prefix.length).firstOrNull()?.isDigit() == true }
        return stems.mapIndexed { i, stem ->
            val rest = if (labelPrefix) stem.drop(prefix.length) else stem
            val fromName = cleanTitle(rest)
            if (isMeaningful(fromName)) return@mapIndexed fromName
            val fromTranscript = transcriptTitles.getOrNull(i)?.let(::cleanTitle)
            if (fromTranscript != null && isMeaningful(fromTranscript)) fromTranscript else stem
        }
    }

    private val leadingLabel = Regex("^(?i:lesson|lessons|unit|track|chapter|part|episode|ep|text|第)\\s*\\d+\\s*(?:课|章|节|集|单元|课时)?")
    private val leadingNumbering = Regex("^[\\d\\s._\\-－—–&＆~～,，、:：()（）\\[\\]]+")

    /** "001&002－Excuse me" -> "Excuse me"; "Lesson 3 Please send me a card" -> "Please send me a card" */
    fun cleanTitle(raw: String): String {
        var s = raw.trim()
        s = leadingLabel.replace(s, "")
        s = leadingNumbering.replace(s, "")
        return s.trim()
    }

    /** A title needs at least one letter: "01", "—" or "" are not titles. */
    fun isMeaningful(s: String): Boolean = s.any { it.isLetter() }

    private fun commonPrefix(strings: List<String>): String {
        var prefix = strings.firstOrNull() ?: return ""
        for (s in strings.drop(1)) {
            while (!s.startsWith(prefix)) prefix = prefix.dropLast(1)
            if (prefix.isEmpty()) break
        }
        return prefix
    }
}

/** Finder-style ordering: digit runs compare by value ("Lesson 2" < "Lesson 10"), letters ignore case. */
object NaturalOrder : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                val si = i
                val sj = j
                while (i < a.length && a[i].isDigit()) i++
                while (j < b.length && b[j].isDigit()) j++
                val na = a.substring(si, i).trimStart('0')
                val nb = b.substring(sj, j).trimStart('0')
                if (na.length != nb.length) return na.length - nb.length
                val cmp = na.compareTo(nb)
                if (cmp != 0) return cmp
            } else {
                val cmp = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (cmp != 0) return cmp
                i++
                j++
            }
        }
        return (a.length - i) - (b.length - j)
    }
}
