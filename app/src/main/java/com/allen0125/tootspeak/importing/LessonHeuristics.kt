package com.allen0125.tootspeak.importing

import com.allen0125.tootspeak.model.KeyExpression
import com.allen0125.tootspeak.model.Lesson
import com.allen0125.tootspeak.model.LexiconEntry
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Lightweight, offline fallbacks so every stage works before (or without) AI analysis. */
object LessonHeuristics {

    val stopwords = setOf(
        "the", "a", "an", "and", "or", "but", "in", "on", "at", "to", "for", "of", "with", "by", "from", "up", "out",
        "is", "am", "are", "was", "were", "be", "been", "being", "have", "has", "had", "do", "does", "did", "will",
        "would", "shall", "should", "can", "could", "may", "might", "must", "i", "you", "he", "she", "it", "we",
        "they", "me", "him", "her", "us", "them", "my", "your", "his", "its", "our", "their", "this", "that",
        "these", "those", "there", "here", "very", "not", "no", "yes", "so", "too", "as", "if", "when", "where",
        "why", "how", "who", "what", "which", "whose", "then", "than", "into", "over", "after", "before", "about",
        "some", "any", "all", "one", "two", "three", "mr", "mrs", "miss", "sir",
    )

    private val weakForms = mapOf(
        "to" to "/tə/", "of" to "/əv/", "for" to "/fə/", "was" to "/wəz/", "were" to "/wə/", "had" to "/həd/",
        "have" to "/əv/", "can" to "/kən/", "at" to "/ət/", "from" to "/frəm/", "and" to "/ənd/", "them" to "/ðəm/",
    )

    private val wordPattern = Regex("[A-Za-z']+")

    fun words(text: String): List<String> = wordPattern.findAll(text).map { it.value }.toList()

    // MARK: - Per-sentence cues

    fun liaisonHints(sentence: String): List<String> {
        val ws = words(sentence)
        val hints = mutableListOf<String>()
        val vowels = "aeiou"
        val plosives = "tdpbkg"
        val consonants = "bcdfghjklmnpqrstvwxyz"
        for (i in 0 until max(0, ws.size - 1)) {
            val w1 = ws[i].lowercase()
            val w2 = ws[i + 1].lowercase()
            if (w1.length < 2) continue
            val first2 = w2.firstOrNull() ?: continue
            var end = w1.last()
            if (end == 'e' && w1.length >= 3 && w1[w1.length - 2] in "tdknmlvzrs") {
                end = w1[w1.length - 2]
            }
            val last = w1.last()
            if (end in "tdknmlszfvr" && first2 in vowels && hints.size < 2) {
                hints += "连读：${ws[i]} ‿ ${ws[i + 1]}"
            } else if (last in plosives && first2 in consonants && hints.size < 2) {
                hints += "失爆：${ws[i]}($last) ${ws[i + 1]}"
            }
        }
        val weak = ws.firstOrNull { weakForms.containsKey(it.lowercase()) }
        if (weak != null && hints.size < 3) {
            hints += "弱读：$weak ${weakForms.getValue(weak.lowercase())}"
        }
        return hints
    }

    private val pastPerfect = Regex("\\bhad\\s+(not\\s+)?([a-z]+ed|been|gone|seen|done|come|taken|given|found|made)\\b")
    private val passive = Regex("\\b(was|were|is|are|been)\\s+(not\\s+)?([a-z]+ed|taken|given|found|seen|made|told|sent|built|written|known)\\b")
    private val relative = Regex("\\b(who|which|that|where|whose)\\b")
    private val pastProgressive = Regex("\\b(was|were)\\s+[a-z]+ing\\b")
    private val participle = Regex(",\\s*[a-z]+ing\\b")

    fun grammarNote(sentence: String): String? {
        val s = sentence.lowercase()
        return when {
            pastPerfect.containsMatchIn(s) -> "过去完成时：表示“过去的过去”先发生的动作"
            passive.containsMatchIn(s) -> "被动语态：突出受事主体与客观叙述感"
            relative.containsMatchIn(s) && words(sentence).size >= 10 -> "定语/名词性从句：长句意群切分点在引导词前"
            pastProgressive.containsMatchIn(s) -> "过去进行时：铺陈故事背景画面"
            participle.containsMatchIn(s) -> "现在分词伴随状语：紧凑衔接伴随动作或结果"
            else -> null
        }
    }

    // MARK: - Lesson-level

    data class Opening(val preamble: Set<Int>, val question: String?)

    private val lessonLabel = Regex("^lesson\\s*\\d+")
    private val lineEndPunctuation = Regex("[.?!'\"]$")

    /**
     * The spoken opening before the passage: "Lesson 1", the title, "Listen to the tape then answer
     * this question." and the guiding question, which becomes the Immersion prompt. Calibrated on
     * New Concept English-style recordings; AI analysis replaces the result when it runs.
     */
    fun opening(lines: List<String>, title: String): Opening {
        fun normalized(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
        val normTitle = normalized(title)
        val preamble = mutableSetOf<Int>()
        var question: String? = null

        for ((i, text) in lines.withIndex()) {
            if (i > 4 || question != null) continue
            val lower = text.lowercase().trim()
            val norm = normalized(text)
            if (lessonLabel.containsMatchIn(lower)) {
                preamble += i
            } else if (i <= 2 && norm.isNotEmpty() && normTitle.isNotEmpty() &&
                (norm == normTitle || (normTitle.contains(norm) && words(text).size <= 8))
            ) {
                preamble += i // the title, read out
            } else if (lower.contains("listen to the tape") || lower.contains("answer this question") ||
                lower.contains("first listen and then answer")
            ) {
                preamble += i
            } else if (text.endsWith("?") && lines.size >= 4) {
                val next = lines.getOrNull(i + 1) ?: ""
                if (similarity(norm, normTitle) >= 0.75 && next.endsWith("?")) {
                    preamble += i // a title phrased as a question, the real question follows
                } else {
                    question = text
                    preamble += i
                    // A question split over two lines ("When was the last time this country" / "hosted …?")
                    if (i > 0 && (i - 1) !in preamble && (0 until i - 1).all { it in preamble } &&
                        !lineEndPunctuation.containsMatchIn(lines[i - 1])
                    ) {
                        question = "${lines[i - 1]} $text"
                        preamble += i - 1
                    }
                }
            }
        }
        // Never hide the whole passage (very short dialogues)
        if (preamble.size >= lines.size) preamble.clear()
        return Opening(preamble, question)
    }

    /** Character-level similarity in 0…1 (2 × LCS / total length, like difflib's ratio). */
    fun similarity(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        var prev = IntArray(b.length + 1)
        for (i in 1..a.length) {
            val row = IntArray(b.length + 1)
            for (j in 1..b.length) {
                row[j] = if (a[i - 1] == b[j - 1]) prev[j - 1] + 1 else max(prev[j], row[j - 1])
            }
            prev = row
        }
        return 2.0 * prev[b.length] / (a.length + b.length)
    }

    fun nativeWPM(lesson: Lesson): Int {
        val content = lesson.contentSentences
        val first = content.firstOrNull() ?: return 0
        val last = content.last()
        val count = content.sumOf { words(it.text).size }
        val span = max(12.0, last.endTime - first.startTime)
        return (count / span * 60).roundToInt().coerceIn(60, 240)
    }

    fun wordCount(lesson: Lesson): Int = lesson.contentSentences.sumOf { words(it.text).size }

    /** Three skeleton cues for retelling: beginning, middle, end. */
    fun retellingAnchors(lesson: Lesson): List<String> {
        val content = lesson.contentSentences
        if (content.isEmpty()) return emptyList()
        val picks = setOf(0, content.size / 2, content.size - 1).sorted()
        val labels = listOf("开篇背景 (Setting)", "核心推进 (Development)", "结局/观点 (Resolution)")
        return picks.mapIndexed { i, idx ->
            val cues = words(content[idx].text).filter { it.length >= 3 && it.lowercase() !in stopwords }.take(4)
            val cue = if (cues.isEmpty()) content[idx].text.take(28) else cues.joinToString(" / ")
            "${labels[min(i, 2)]}：$cue"
        }
    }

    /** Longer, less frequent words with dictionary data, used until AI collocations exist. */
    fun keyExpressions(lesson: Lesson, lexicon: Map<String, LexiconEntry>): List<KeyExpression> {
        val seen = mutableSetOf<String>()
        val picked = mutableListOf<KeyExpression>()
        val candidates = lesson.contentSentences.flatMap { words(it.text) }
            .map { it.lowercase().trim('\'') }
            .filter { it.length >= 6 && it !in stopwords }
            .sortedByDescending { it.length }
        for (word in candidates) {
            if (!seen.add(word)) continue
            val entry = lexicon[word] ?: continue
            val sense = entry.t.firstOrNull() ?: continue
            picked += KeyExpression(word, "word", if (entry.p.isEmpty()) "" else "/${entry.p}/", sense)
            if (picked.size >= 6) break
        }
        return picked
    }
}
