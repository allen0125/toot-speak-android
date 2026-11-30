package com.allen0125.tootspeak.speech

import com.allen0125.tootspeak.importing.ParsedLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class AlignmentTest {
    @get:Rule val tmp = TemporaryFolder()

    /** Words spoken one every 0.4 s from `start`, as a recogniser would return them. */
    private fun speak(text: String, start: Double): List<TimedWord> =
        text.split(' ').mapIndexed { i, w -> TimedWord(start + i * 0.4, start + i * 0.4 + 0.3, w) }

    @Test
    fun alignsLinesToRecognisedWordsDespiteDriftedLrc() {
        val lines = listOf(
            ParsedLine(1.0, "Last week I went to the theatre."),
            ParsedLine(4.0, "I had a very good seat."),
            ParsedLine(7.0, "The play was very interesting."),
        )
        // The real audio is 12 s later than the LRC claims, and one word was misheard
        val words = speak("last week i went to the theater", 13.0) +
            speak("i had a very good seat", 17.0) +
            speak("the play was very interesting", 21.0)
        val result = TextAligner.align(lines.map { it.text }, words, emptyList())
        assertNotNull(result)
        assertTrue(result!!.coverage > 0.9)
        assertEquals(13.0, result.onsets[0]!!, 1e-9)
        assertEquals(17.0, result.onsets[1]!!, 1e-9)

        val timed = Timings.finalize(lines, result.onsets, result.offsets, 30.0)
        assertEquals(12.9, timed[0].start, 1e-9)
        assertTrue(timed[0].end <= timed[1].start)
        val shift = Timings.medianShift(lines, timed)!!
        assertEquals(13.0, shift, 0.5)
    }

    @Test
    fun silencesRefineOnsetsAndOffsets() {
        val word = TimedWord(2.0, 2.6, "hello")
        // The recogniser started "hello" at 2.0 but the speech begins after a pause ending at 2.25
        assertEquals(2.25, TextAligner.refineOnset(word, listOf(Silence(1.0, 2.25))), 1e-9)
        assertEquals(2.7, TextAligner.refineOffset(word, listOf(Silence(2.7, 3.5))), 1e-9)
    }

    @Test
    fun interpolatesLinesWithoutMatches() {
        val lines = (0 until 4).map { ParsedLine(null, "line $it") }
        val starts = Timings.interpolate(listOf(0.0, null, null, 6.0), lines, 10.0)
        assertEquals(listOf(0.0, 2.0, 4.0, 6.0), starts)
    }

    @Test
    fun estimatedTimingsFollowWordCounts() {
        val timed = Timings.estimatedTimings(listOf(ParsedLine(null, "One two three"), ParsedLine(null, "Four")), 8.0)
        assertEquals(6.0, timed[0].end, 1e-9)
        assertEquals(8.0, timed[1].end, 1e-9)
    }

    @Test
    fun segmentsUnpunctuatedSpeechAtPauses() {
        val words = speak("so we waited for the bus in the rain", 0.0) + speak("then a boy pointed at the boat", 5.0)
        val lines = TranscriptSegmenter.segment(words, emptyList(), 9.0, punctuated = false)
        assertEquals(2, lines.size)
        assertEquals("So we waited for the bus in the rain.", lines[0].text)
        assertTrue(lines[1].start > 4.5)
    }

    @Test
    fun segmentsPunctuatedSpeechAtSentenceEnds() {
        val words = speak("It rained. We waited.", 0.0)
        val lines = TranscriptSegmenter.segment(words, emptyList(), 3.0, punctuated = true)
        assertEquals(listOf("It rained.", "We waited."), lines.map { it.text })
    }

    @Test
    fun detectsSilenceAndBuildsSpeechChunks() {
        // 2.5 s tone, 1 s silence, 2.5 s tone at 16 kHz
        val rate = 16_000
        val bytes = ByteArrayOutputStream()
        for (i in 0 until rate * 6) {
            val silent = i in (rate * 5 / 2) until (rate * 7 / 2)
            val v = if (silent) 0 else (sin(2 * PI * 220 * i / rate) * 12_000).toInt()
            bytes.write(v and 0xFF)
            bytes.write((v shr 8) and 0xFF)
        }
        val file = tmp.newFile("tone.pcm").apply { writeBytes(bytes.toByteArray()) }
        val pcm = PcmAudio(file, rate, (rate * 6).toLong())
        val silences = SilenceDetector.detect(pcm)
        assertEquals(1, silences.size)
        assertTrue(abs(silences[0].start - 2.5) < 0.02)
        assertTrue(abs(silences[0].end - 3.5) < 0.02)

        val chunks = SilenceDetector.speechChunks(silences, pcm.duration, target = 3.0)
        assertEquals(2, chunks.size)
        assertEquals(2 * 16_000 * 2, pcm.readRange(0.5, 2.5).size)
    }

    @Test
    fun resamplerHalvesTheRate() {
        val out = ByteArrayOutputStream()
        val r = PcmResampler(32_000, 16_000, out)
        repeat(32_000) { r.push(0.5f) }
        r.flush()
        assertEquals(16_000L, r.written)
        assertEquals(32_000, out.size())
    }
}
