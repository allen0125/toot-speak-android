package com.allen0125.tootspeak.speech

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteOrder

/**
 * Decodes any audio the platform can play (MP3, AAC/M4A, WAV, FLAC, OGG…) into 16 kHz mono PCM
 * with MediaExtractor + MediaCodec, the same path on every vendor's ROM.
 */
object PcmDecoder {
    const val TARGET_RATE = 16_000

    suspend fun decode(source: File, output: File, progress: (Double) -> Unit = {}): PcmAudio {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(source.path)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IOException("文件里没有音轨")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            var channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 1
            var rate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44_100
            var encoding = AudioFormat.ENCODING_PCM_16BIT
            var resampler: PcmResampler? = null
            var writtenBefore = 0L

            BufferedOutputStream(FileOutputStream(output), 1 shl 16).use { out ->
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var outputDone = false
                var lastReported = -1
                while (!outputDone) {
                    currentCoroutineContext().ensureActive()
                    if (!inputDone) {
                        val inIndex = codec.dequeueInputBuffer(10_000)
                        if (inIndex >= 0) {
                            val buffer = codec.getInputBuffer(inIndex)!!
                            val size = extractor.readSampleData(buffer, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    val outIndex = codec.dequeueOutputBuffer(info, 10_000)
                    when {
                        outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val f = codec.outputFormat
                            if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) encoding = f.getInteger(MediaFormat.KEY_PCM_ENCODING)
                            resampler?.let { it.flush(); writtenBefore += it.written }
                            resampler = PcmResampler(rate, TARGET_RATE, out)
                        }
                        outIndex >= 0 -> {
                            val buffer = codec.getOutputBuffer(outIndex)
                            if (buffer != null && info.size > 0) {
                                val r = resampler ?: PcmResampler(rate, TARGET_RATE, out).also { resampler = it }
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                val ordered = buffer.slice().order(ByteOrder.nativeOrder())
                                if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
                                    val floats = ordered.asFloatBuffer()
                                    val frames = floats.remaining() / channels
                                    for (frame in 0 until frames) {
                                        var sum = 0f
                                        for (c in 0 until channels) sum += floats.get(frame * channels + c)
                                        r.push(sum / channels)
                                    }
                                } else {
                                    val shorts = ordered.asShortBuffer()
                                    val frames = shorts.remaining() / channels
                                    for (frame in 0 until frames) {
                                        var sum = 0
                                        for (c in 0 until channels) sum += shorts.get(frame * channels + c)
                                        r.push(sum / (channels * 32768f))
                                    }
                                }
                                if (durationUs > 0) {
                                    val pct = (info.presentationTimeUs * 100 / durationUs).toInt()
                                    if (pct != lastReported && pct % 5 == 0) {
                                        lastReported = pct
                                        progress(pct / 100.0)
                                    }
                                }
                            }
                            codec.releaseOutputBuffer(outIndex, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        }
                    }
                }
                resampler?.flush()
                return PcmAudio(output, TARGET_RATE, writtenBefore + (resampler?.written ?: 0L))
            }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
        }
    }
}
