package com.allen0125.tootspeak.speech

import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/** Mono 16-bit little-endian PCM in a file: the common input of every speech engine. */
data class PcmAudio(val file: File, val sampleRate: Int, val sampleCount: Long) {
    val duration: Double get() = sampleCount.toDouble() / sampleRate

    /** Bytes for [start, end) seconds, clamped to the file. */
    fun readRange(start: Double, end: Double): ByteArray {
        val from = (max(0.0, start) * sampleRate).toLong().coerceIn(0, sampleCount)
        val to = (end * sampleRate).toLong().coerceIn(from, sampleCount)
        val bytes = ByteArray(((to - from) * 2).toInt())
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(from * 2)
            raf.readFully(bytes)
        }
        return bytes
    }
}

/**
 * Streaming downmix + resample to the recogniser rate. Downsampling first runs a moving-average
 * low-pass over the ratio window, then interpolates linearly: plenty for speech recognition.
 */
class PcmResampler(inRate: Int, private val outRate: Int, private val out: OutputStream) {
    private val step = inRate.toDouble() / outRate
    private val window = max(1, ceil(step).toInt())
    private val ring = FloatArray(window)
    private var ringPos = 0
    private var ringSum = 0f
    private var inIndex = 0L
    private var nextOut = 0.0
    private var last = 0f
    private val buffer = ByteArray(8192)
    private var buffered = 0
    var written = 0L
        private set

    /** One mono sample in [-1, 1]. */
    fun push(sample: Float) {
        ringSum += sample - ring[ringPos]
        ring[ringPos] = sample
        ringPos = (ringPos + 1) % window
        val x = if (window > 1) ringSum / window else sample
        while (nextOut <= inIndex) {
            val y = if (inIndex == 0L) x else last + (x - last) * (nextOut - (inIndex - 1)).toFloat()
            emit(y)
            nextOut += step
        }
        last = x
        inIndex++
    }

    private fun emit(value: Float) {
        val s = (value.coerceIn(-1f, 1f) * 32767f).roundToInt()
        buffer[buffered++] = (s and 0xFF).toByte()
        buffer[buffered++] = ((s shr 8) and 0xFF).toByte()
        written++
        if (buffered == buffer.size) flush()
    }

    fun flush() {
        if (buffered > 0) out.write(buffer, 0, buffered)
        buffered = 0
    }
}

// MARK: - Silence detection

object SilenceDetector {
    /** Silent stretches below `thresholdDB` (dBFS, RMS over 10 ms windows) lasting at least `minDuration`. */
    fun detect(pcm: PcmAudio, thresholdDB: Double = -35.0, minDuration: Double = 0.12): List<Silence> {
        val window = max(1, pcm.sampleRate / 100)
        val threshold = 10.0.pow(thresholdDB / 20)
        val thresholdSquared = threshold * threshold
        val silences = mutableListOf<Silence>()
        var silentSince: Double? = null
        var windowIndex = 0L

        fun close(time: Double) {
            val s = silentSince
            if (s != null && time - s >= minDuration) silences += Silence(s, time)
            silentSince = null
        }

        BufferedInputStream(FileInputStream(pcm.file), 1 shl 16).use { input ->
            val bytes = ByteArray(window * 2)
            while (true) {
                var read = 0
                while (read < bytes.size) {
                    val n = input.read(bytes, read, bytes.size - read)
                    if (n < 0) break
                    read += n
                }
                if (read < bytes.size) break
                var sum = 0.0
                for (k in 0 until window) {
                    val v = ((bytes[2 * k + 1].toInt() shl 8) or (bytes[2 * k].toInt() and 0xFF)).toShort() / 32768.0
                    sum += v * v
                }
                val t = windowIndex.toDouble() * window / pcm.sampleRate
                if (sum / window < thresholdSquared) {
                    if (silentSince == null) silentSince = t
                } else {
                    close(t)
                }
                windowIndex++
            }
        }
        close(windowIndex.toDouble() * window / pcm.sampleRate)
        return silences
    }

    /**
     * Speech chunks between silences, merged to 2–14 s, for recognisers that work best (or only)
     * on short utterances. Each chunk is padded slightly so word edges are not clipped.
     */
    fun speechChunks(silences: List<Silence>, duration: Double, target: Double = 8.0, maxLength: Double = 14.0): List<ClosedFloatingPointRange<Double>> {
        val speech = mutableListOf<ClosedFloatingPointRange<Double>>()
        var cursor = 0.0
        for (s in silences.sortedBy { it.start }) {
            if (s.start > cursor + 0.05) speech += cursor..s.start
            cursor = max(cursor, s.end)
        }
        if (duration > cursor + 0.05) speech += cursor..duration

        val chunks = mutableListOf<ClosedFloatingPointRange<Double>>()
        var start = -1.0
        var end = 0.0
        for (segment in speech) {
            if (start < 0) {
                start = segment.start
                end = segment.endInclusive
            } else if (segment.endInclusive - start <= target || end - start < 2.0) {
                end = segment.endInclusive
            } else {
                chunks += start..end
                start = segment.start
                end = segment.endInclusive
            }
            // A single long stretch without pauses is cut hard
            while (end - start > maxLength) {
                chunks += start..(start + maxLength)
                start += maxLength
            }
        }
        if (start >= 0 && end > start) chunks += start..end
        return chunks.map { (it.start - 0.15).coerceAtLeast(0.0)..(it.endInclusive + 0.2).coerceAtMost(duration) }
    }
}
