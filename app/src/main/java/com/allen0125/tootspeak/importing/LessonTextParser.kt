package com.allen0125.tootspeak.importing

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** One line of an imported transcript. `time` is the LRC timestamp when there is one. */
data class ParsedLine(val time: Double?, val text: String)

data class ParsedTranscript(val title: String?, val lines: List<ParsedLine>) {
    val hasTimestamps: Boolean get() = lines.any { it.time != null }
}

/** Parses LRC or plain-text transcripts into lines and cleans common text glitches. */
object LessonTextParser {

    // MARK: - Decoding

    /** LRC files in the wild are UTF-8, UTF-16 or GB18030 (Chinese Windows). */
    fun decode(data: ByteArray): String {
        if (data.size >= 3 && data[0] == 0xEF.toByte() && data[1] == 0xBB.toByte() && data[2] == 0xBF.toByte()) {
            return String(data, 3, data.size - 3, Charsets.UTF_8)
        }
        if (data.size >= 2 && (
                (data[0] == 0xFF.toByte() && data[1] == 0xFE.toByte()) ||
                    (data[0] == 0xFE.toByte() && data[1] == 0xFF.toByte())
                )
        ) {
            return String(data, Charsets.UTF_16)
        }
        strictDecode(data, Charsets.UTF_8)?.let { return it }
        runCatching { Charset.forName("GB18030") }.getOrNull()?.let { gb ->
            strictDecode(data, gb)?.let { return it }
        }
        return String(data, Charsets.UTF_8)
    }

    private fun strictDecode(data: ByteArray, charset: Charset): String? = try {
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(data))
            .toString()
    } catch (_: CharacterCodingException) {
        null
    }

    // MARK: - Parsing

    private val lrcStart = Regex("^\\s*\\[\\d{1,3}:\\d{1,2}(?:[.:]\\d{1,3})?]")
    private val lrcLine = Regex("\\n\\s*\\[\\d{1,3}:\\d{1,2}(?:[.:]\\d{1,3})?]")
    private val lrcTag = Regex("\\[(\\d{1,3}):(\\d{1,2}(?:[.:]\\d{1,3})?)]")
    private val lrcMeta = Regex("^\\[(ti|ar|al|by|offset|re|ve|length):(.*)]$", RegexOption.IGNORE_CASE)
    private val newlines = Regex("\\r\\n|\\r|\\n|\\u2028|\\u2029|\\u0085")

    fun parse(raw: String, fileExtension: String): ParsedTranscript {
        val looksLikeLRC = fileExtension.equals("lrc", ignoreCase = true) ||
            lrcStart.containsMatchIn(raw) || lrcLine.containsMatchIn(raw)
        return if (looksLikeLRC) parseLRC(raw) else parsePlainText(raw)
    }

    fun parseLRC(raw: String): ParsedTranscript {
        var title: String? = null
        val lines = mutableListOf<ParsedLine>()
        for (rawLine in raw.split(newlines)) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val meta = lrcMeta.find(line)
            if (meta != null) {
                if (meta.groupValues[1].equals("ti", ignoreCase = true)) {
                    val t = meta.groupValues[2].trim()
                    if (t.isNotEmpty()) title = t
                }
                continue
            }
            val matches = lrcTag.findAll(line).toList()
            val last = matches.lastOrNull() ?: continue
            val body = clean(line.substring(last.range.last + 1))
            if (!isStudyText(body)) continue
            // One text can carry several timestamps ("[00:12.00][01:30.00]Chorus")
            for (m in matches) {
                val mins = m.groupValues[1].toDoubleOrNull() ?: 0.0
                val secs = m.groupValues[2].replace(':', '.').toDoubleOrNull() ?: 0.0
                lines += ParsedLine(mins * 60 + secs, body)
            }
        }
        return ParsedTranscript(title, lines.sortedBy { it.time ?: 0.0 })
    }

    fun parsePlainText(raw: String): ParsedTranscript {
        val lines = raw.split(newlines)
            .map(::clean)
            .filter(::isStudyText)
            // Long paragraphs become one line per sentence so they can be dictated
            .flatMap { paragraph -> splitSentences(paragraph).map { ParsedLine(null, it) } }
        return ParsedTranscript(null, lines)
    }

    private val sentenceEnd = Regex("[.?!]['\"”’)]*$")
    private val abbreviations = setOf("mr.", "mrs.", "ms.", "dr.", "st.", "no.", "e.g.", "i.e.", "etc.", "vs.")

    fun splitSentences(text: String): List<String> {
        val words = text.split(' ').filter { it.isNotEmpty() }
        if (words.size <= 25) return listOf(text)
        val out = mutableListOf<String>()
        val current = mutableListOf<String>()
        for ((i, w) in words.withIndex()) {
            current += w
            val next = words.getOrNull(i + 1) ?: ""
            val endsSentence = sentenceEnd.containsMatchIn(w) &&
                w.lowercase() !in abbreviations &&
                (next.firstOrNull()?.isUpperCase() ?: true || next.startsWith("'") || next.startsWith("\""))
            if (endsSentence) {
                out += current.joinToString(" ")
                current.clear()
            }
        }
        if (current.isNotEmpty()) out += current.joinToString(" ")
        return out
    }

    // MARK: - Cleaning

    private val latinLetter = Regex("[A-Za-z]")
    private val cjk = Regex("[\\u4E00-\\u9FFF\\u3000-\\u303F\\uFF00-\\uFFEF]")
    private val englishWord = Regex("[A-Za-z]{2,}")

    /** Keeps lines that contain English; drops site adverts and Chinese-only translation lines. */
    fun isStudyText(text: String): Boolean {
        if (!latinLetter.containsMatchIn(text)) return false
        val lower = text.lowercase()
        return !(lower.contains("http://") || lower.contains("https://") || lower.contains("www."))
    }

    private val replacements = listOf(
        Regex("(\\d),\\s+(\\d{3})") to "$1,$2",                 // "5, 000" -> "5,000"
        Regex("\\b(Mr|Mrs|Ms|Dr|St)\\.(?=[A-Z])") to "$1. ",     // "Mr.Scott" -> "Mr. Scott"
        Regex("(?<=[A-Za-z]):(?=['A-Za-z])") to ": ",            // "said:'Come" -> "said: 'Come"
        Regex("(?<=\\S)\\s+([?!,;])") to "$1",                  // "p.m. ?" -> "p.m.?"
        Regex("\\s*--\\s*") to " — ",                            // typewriter dash
        Regex("\\uFFE1") to "£",                                 // full-width pound sign
        Regex("[\\u2018\\u2019]") to "'",
        Regex("\\s+") to " ",
    )

    /** Fixes the glitches we keep meeting in downloaded LRC text. */
    fun clean(text: String): String {
        var t = text.trim()
        // Bilingual LRC: "English sentence 中文译文" -> keep the English part
        cjk.find(t)?.let { first ->
            val head = t.substring(0, first.range.first)
            if (englishWord.containsMatchIn(head)) t = head
        }
        for ((pattern, template) in replacements) {
            t = pattern.replace(t, template)
        }
        return t.trim()
    }
}
