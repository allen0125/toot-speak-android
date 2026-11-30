package com.allen0125.tootspeak.speech

import com.allen0125.tootspeak.importing.LessonHeuristics
import com.allen0125.tootspeak.importing.ParsedLine
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/** A recognised word with its time range in the audio (seconds). */
data class TimedWord(val start: Double, val end: Double, val text: String)

/** Final timing for one transcript line. */
data class TimedLine(val start: Double, val end: Double, val text: String)

/** A silent stretch of audio (seconds). */
data class Silence(val start: Double, val end: Double)

/** Timing helpers shared by every alignment path. Pure logic, same algorithm as the iOS app. */
object Timings {
    const val LEAD_IN = 0.10
    const val TAIL_OUT = 0.25

    private fun round2(v: Double) = (v * 100).roundToLong() / 100.0

    /** Applies lead-in/tail, keeps lines ordered and fills unmatched lines from their neighbours. */
    fun finalize(lines: List<ParsedLine>, onsets: List<Double?>, offsets: List<Double?>, duration: Double): List<TimedLine> {
        val starts = interpolate(onsets, lines, duration).toMutableList()
        for (i in 1 until starts.size) starts[i] = max(starts[i], starts[i - 1] + 0.3)
        return lines.indices.map { i ->
            val start = max(0.0, starts[i] - LEAD_IN)
            val next = if (i + 1 < lines.size) max(0.0, starts[i + 1] - LEAD_IN) else duration
            var end = offsets[i]?.let { min(next, it + TAIL_OUT) } ?: next
            end = minOf(max(end, start + 0.6), next, duration)
            TimedLine(round2(start), round2(max(end, start + 0.1)), lines[i].text)
        }
    }

    fun interpolate(onsets: List<Double?>, lines: List<ParsedLine>, duration: Double): List<Double> {
        val known = onsets.withIndex().filter { it.value != null }.map { it.index to it.value!! }
        return onsets.mapIndexed { i, o ->
            if (o != null) return@mapIndexed o
            val before = known.lastOrNull { it.first < i }
            val after = known.firstOrNull { it.first > i }
            when {
                before != null && after != null -> {
                    val fraction = (i - before.first).toDouble() / (after.first - before.first)
                    before.second + (after.second - before.second) * fraction
                }
                before != null -> min(duration - 1, before.second + (i - before.first) * 2.5)
                after != null -> max(0.0, after.second - (after.first - i) * 2.5)
                else -> lines.getOrNull(i)?.time ?: (duration * i / max(1, onsets.size))
            }
        }
    }

    fun lrcTimings(lines: List<ParsedLine>, duration: Double): List<TimedLine> {
        val times = interpolate(lines.map { it.time }, lines, duration)
        return lines.indices.map { i ->
            val next = if (i + 1 < lines.size) times[i + 1] else duration
            TimedLine(times[i], max(times[i] + 0.6, next), lines[i].text)
        }
    }

    fun estimatedTimings(lines: List<ParsedLine>, duration: Double): List<TimedLine> {
        val weights = lines.map { max(1, LessonHeuristics.words(it.text).size).toDouble() }
        val total = weights.sum()
        var t = 0.0
        return lines.indices.map { i ->
            val span = duration * weights[i] / total
            val line = TimedLine(t, t + span, lines[i].text)
            t += span
            line
        }
    }

    /** Median |imported − aligned| start shift, for LRC imports. */
    fun medianShift(lines: List<ParsedLine>, timed: List<TimedLine>): Double? {
        val shifts = lines.zip(timed).mapNotNull { (line, t) -> line.time?.let { abs(it - (t.start + LEAD_IN)) } }.sorted()
        return if (shifts.isEmpty()) null else shifts[shifts.size / 2]
    }
}

// MARK: - Transcript ↔ speech alignment

object TextAligner {
    data class Result(val onsets: List<Double?>, val offsets: List<Double?>, val coverage: Double)

    private val numberWords = mapOf(
        "0" to "zero", "1" to "one", "2" to "two", "3" to "three", "4" to "four", "5" to "five",
        "6" to "six", "7" to "seven", "8" to "eight", "9" to "nine", "10" to "ten",
        "okay" to "ok", "whiskey" to "whisky",
    )
    private val tokenPattern = Regex("[a-z0-9]+(?:'[a-z]+)?")

    fun tokens(text: String): List<String> {
        val lower = text.lowercase().replace('’', '\'')
        return tokenPattern.findAll(lower).map { numberWords[it.value] ?: it.value }.toList()
    }

    /** Returns null when the problem is too large to align in memory. */
    fun align(lines: List<String>, words: List<TimedWord>, silences: List<Silence>): Result? {
        val lineTokens = lines.map(::tokens)
        val lrc = lineTokens.flatten()
        val asr = words.map { tokens(it.text).firstOrNull() ?: "" }
        val n = lrc.size
        val m = asr.size
        if (n == 0 || m == 0 || n.toLong() * m > 25_000_000L) return null

        // Longest common subsequence: direction matrix + two rolling rows of lengths
        val dir = ByteArray(n * m)
        var prev = IntArray(m + 1)
        var cur = IntArray(m + 1)
        for (i in 1..n) {
            cur[0] = 0
            for (j in 1..m) {
                if (lrc[i - 1] == asr[j - 1] && lrc[i - 1].isNotEmpty()) {
                    cur[j] = prev[j - 1] + 1
                    dir[(i - 1) * m + (j - 1)] = 0
                } else if (prev[j] >= cur[j - 1]) {
                    cur[j] = prev[j]
                    dir[(i - 1) * m + (j - 1)] = 1
                } else {
                    cur[j] = cur[j - 1]
                    dir[(i - 1) * m + (j - 1)] = 2
                }
            }
            val t = prev
            prev = cur
            cur = t
        }
        val matched = arrayOfNulls<Int>(n)
        var i = n
        var j = m
        while (i > 0 && j > 0) {
            when (dir[(i - 1) * m + (j - 1)].toInt()) {
                0 -> { matched[i - 1] = j - 1; i--; j-- }
                1 -> i--
                else -> j--
            }
        }
        val coverage = matched.count { it != null }.toDouble() / n

        // Pass 1: span of recognised words per line
        val spans = arrayOfNulls<IntRange>(lines.size)
        var flat = 0
        var prevLast = -1
        for ((li, toks) in lineTokens.withIndex()) {
            val pairs = toks.indices.mapNotNull { t -> matched[flat + t]?.let { t to it } }
            flat += toks.size
            val first = pairs.firstOrNull() ?: continue
            val last = pairs.last()
            // A line whose matches are scattered far apart was matched by chance (e.g. "the")
            if (last.second - first.second + 1 > 3 * toks.size + 8) continue
            var lo = max(prevLast + 1, first.second - first.first)
            var hi = min(m - 1, last.second + (toks.size - 1 - last.first))
            if (hi < lo) { val s = lo; lo = hi; hi = s }
            spans[li] = lo..hi
            prevLast = hi
        }
        // Keep spans ordered and non-overlapping
        for (li in spans.indices) {
            val span = spans[li] ?: continue
            val nextFirst = (li + 1 until spans.size).firstNotNullOfOrNull { spans[it]?.first } ?: m
            if (span.last >= nextFirst) spans[li] = span.first..max(span.first, nextFirst - 1)
        }
        // Pass 2: lines with no match take leftover words between their neighbours ("Eh?" heard as "Huh?")
        for (li in spans.indices) {
            if (spans[li] != null) continue
            val lo = ((0 until li).reversed().firstNotNullOfOrNull { spans[it]?.last } ?: -1) + 1
            val hi = ((li + 1 until spans.size).firstNotNullOfOrNull { spans[it]?.first } ?: m) - 1
            if (lo <= hi && hi - lo < 3 * max(1, lineTokens[li].size) + 8) spans[li] = lo..hi
        }

        val onsets = spans.map { span -> span?.let { refineOnset(words[it.first], silences) } }
        val offsets = spans.map { span -> span?.let { refineOffset(words[it.last], silences) } }
        return Result(onsets, offsets, coverage)
    }

    /** Recognisers stretch a phrase-initial word back over the preceding pause. */
    fun refineOnset(word: TimedWord, silences: List<Silence>): Double {
        var onset = word.start
        for (s in silences) {
            if (s.end > word.start - 0.05 && s.end < word.end - 0.03 && s.start < word.end) onset = max(onset, s.end)
        }
        return onset
    }

    fun refineOffset(word: TimedWord, silences: List<Silence>): Double =
        silences.firstOrNull { it.start >= word.end - 0.15 && it.start <= word.end + 0.8 }?.start ?: word.end
}

// MARK: - Audio-only imports: recognised speech -> study lines

object TranscriptSegmenter {
    const val MAX_WORDS = 28
    private val sentenceEnd = Regex("[.?!][\"'”’)]*$")

    /**
     * Groups recognised words into dictatable lines. Engines without punctuation (Vosk) are split at
     * pauses instead of sentence ends, and their lines get a capital letter and a full stop.
     */
    fun segment(words: List<TimedWord>, silences: List<Silence>, duration: Double, punctuated: Boolean): List<TimedLine> {
        val groups = mutableListOf<List<TimedWord>>()
        var current = mutableListOf<TimedWord>()
        for ((i, w) in words.withIndex()) {
            current += w
            val next = words.getOrNull(i + 1)
            val pause = next?.let { it.start - w.end } ?: Double.MAX_VALUE
            val endsSentence = punctuated && sentenceEnd.containsMatchIn(w.text)
            val longPause = pause > 1.2 || (!punctuated && pause > 0.55 && current.size >= 5)
            if (endsSentence || longPause || current.size >= MAX_WORDS + 10) {
                groups += splitLong(current)
                current = mutableListOf()
            }
        }
        if (current.isNotEmpty()) groups += splitLong(current)

        val lines = mutableListOf<TimedLine>()
        for ((i, g) in groups.withIndex()) {
            val first = g.firstOrNull() ?: continue
            val last = g.last()
            val onset = TextAligner.refineOnset(first, silences)
            val nextOnset = groups.getOrNull(i + 1)?.firstOrNull()?.let { TextAligner.refineOnset(it, silences) } ?: duration
            val start = max(0.0, onset - Timings.LEAD_IN)
            val end = minOf(nextOnset - Timings.LEAD_IN, TextAligner.refineOffset(last, silences) + Timings.TAIL_OUT, duration)
            val text = g.joinToString(" ") { it.text }
            lines += TimedLine(start, max(end, start + 0.6), if (punctuated) text else tidy(text))
        }
        return lines
    }

    /** Long run-on sentences split at the comma (or pause) nearest the middle so they stay dictatable. */
    private fun splitLong(group: List<TimedWord>): List<List<TimedWord>> {
        if (group.size <= MAX_WORDS) return listOf(group)
        val mid = group.size / 2
        val commas = group.indices.filter { group[it].text.endsWith(",") && it > 3 && it < group.size - 3 }
        val cut = (commas.minByOrNull { abs(it - mid) } ?: widestPause(group, mid)) + 1
        return splitLong(group.subList(0, cut)) + splitLong(group.subList(cut, group.size))
    }

    private fun widestPause(group: List<TimedWord>, mid: Int): Int {
        val window = (max(3, mid - 6)..min(group.size - 4, mid + 6))
        return window.maxByOrNull { group[it + 1].start - group[it].end } ?: mid
    }

    /** "so it was i think a good day" -> "So it was I think a good day." */
    fun tidy(text: String): String {
        var t = text.trim().replace(Regex("\\bi\\b"), "I").replace(Regex("\\bi'(m|ve|ll|d)\\b")) { "I'${it.groupValues[1]}" }
        if (t.isEmpty()) return t
        t = t.replaceFirstChar { it.uppercaseChar() }
        if (t.last() !in ".?!") t += "."
        return t
    }
}
