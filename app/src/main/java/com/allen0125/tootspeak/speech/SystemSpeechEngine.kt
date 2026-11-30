package com.allen0125.tootspeak.speech

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognitionPart
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max

/**
 * The framework `SpeechRecognizer`, fed from the decoded lesson audio through a pipe
 * (`EXTRA_AUDIO_SOURCE`, Android 13+). Two flavours:
 *
 * - [Target.OnDevice] binds the system's on-device recogniser (Android 12+ API, Google's on
 *   Pixel and most phones with Google services). Audio stays on the device.
 * - [Target.Service] binds one specific recognition service — a vendor's (Samsung, Xiaomi,
 *   Huawei, OPPO, vivo…) or a keyboard app's. Those may send audio to their cloud and some ignore
 *   the audio source and open the microphone instead, so this is opt-in and results are checked.
 *
 * Recognisers end a session after one utterance, so the audio goes in as short speech chunks cut
 * at silences. Android 14 returns word timestamps; before that, words are spread across their
 * chunk by length, which the silence-refined line onsets make accurate enough.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
class SystemSpeechEngine(
    private val context: Context,
    private val target: Target,
    private val language: String,
) : SpeechEngine {
    sealed interface Target {
        data object OnDevice : Target
        data class Service(val component: ComponentName, val name: String) : Target
    }

    override val id: String = when (target) {
        Target.OnDevice -> "system-on-device"
        is Target.Service -> "service:${target.component.packageName}"
    }
    override val label: String = when (target) {
        Target.OnDevice -> "系统端侧识别"
        is Target.Service -> "语音服务：${target.name}"
    }
    override val punctuated = true
    override val onDevice = target == Target.OnDevice

    override suspend fun transcribe(pcm: PcmAudio, silences: List<Silence>, status: (String) -> Unit): List<TimedWord> {
        val chunks = SilenceDetector.speechChunks(silences, pcm.duration)
        if (chunks.isEmpty()) return emptyList()
        val words = mutableListOf<TimedWord>()
        var languageTag = language
        var failures = 0
        var lastError: SpeechException? = null
        for ((i, chunk) in chunks.withIndex()) {
            status("$label ${i + 1}/${chunks.size}")
            val audio = pcm.readRange(chunk.start, chunk.endInclusive) + ByteArray(pcm.sampleRate / 2 * 2) // trailing 0.5 s of silence ends the utterance
            val result = try {
                recognize(audio, pcm.sampleRate, languageTag, chunk.endInclusive - chunk.start)
            } catch (e: SpeechException) {
                if (e.message == LANGUAGE_UNAVAILABLE && languageTag != FALLBACK_LANGUAGE) {
                    languageTag = FALLBACK_LANGUAGE
                    runCatching { recognize(audio, pcm.sampleRate, languageTag, chunk.endInclusive - chunk.start) }
                        .getOrElse { if (it is SpeechException) it.let { err -> lastError = err }; null }
                } else {
                    lastError = e
                    if (!e.recoverable) throw e
                    null
                }
            }
            if (result == null) {
                failures++
                // A service that fails on the first chunks will not do better on the rest
                if (failures >= 3 && words.isEmpty()) throw lastError ?: SpeechException("识别服务没有返回结果")
                continue
            }
            words += placeWords(result, chunk.start, chunk.endInclusive, silences)
        }
        if (words.isEmpty() && lastError != null) throw lastError!!
        return words.sortedBy { it.start }
    }

    // MARK: - One utterance

    private data class Recognised(val text: String, val parts: List<Pair<String, Long>>?)

    private suspend fun recognize(audio: ByteArray, sampleRate: Int, languageTag: String, seconds: Double): Recognised? {
        val timeoutMs = (seconds * 4_000).toLong() + 20_000
        return try {
            withTimeout(timeoutMs) { recognizeOnMain(audio, sampleRate, languageTag) }
        } catch (_: TimeoutCancellationException) {
            throw SpeechException("识别超时")
        }
    }

    private suspend fun recognizeOnMain(audio: ByteArray, sampleRate: Int, languageTag: String): Recognised? =
        withContext(Dispatchers.Main) {
            val pipe = ParcelFileDescriptor.createPipe()
            val readSide = pipe[0]
            val writeSide = pipe[1]
            val recognizer = createRecognizer()
            try {
                suspendCancellableCoroutine<Recognised?> { cont ->
                    recognizer.setRecognitionListener(object : RecognitionListener {
                        override fun onResults(results: Bundle?) {
                            if (cont.isActive) cont.resume(results?.let(::parse))
                        }

                        override fun onError(error: Int) {
                            if (!cont.isActive) return
                            when (error) {
                                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> cont.resume(null)
                                else -> cont.resumeWithException(errorFor(error))
                            }
                        }

                        override fun onReadyForSpeech(params: Bundle?) {}
                        override fun onBeginningOfSpeech() {}
                        override fun onRmsChanged(rmsdB: Float) {}
                        override fun onBufferReceived(buffer: ByteArray?) {}
                        override fun onEndOfSpeech() {}
                        override fun onPartialResults(partialResults: Bundle?) {}
                        override fun onEvent(eventType: Int, params: Bundle?) {}
                    })
                    recognizer.startListening(intent(readSide, sampleRate, languageTag))
                    // Closing the write side marks the end of the audio
                    writer.execute {
                        runCatching { ParcelFileDescriptor.AutoCloseOutputStream(writeSide).use { it.write(audio) } }
                    }
                    cont.invokeOnCancellation { runCatching { recognizer.cancel() } }
                }
            } finally {
                runCatching { recognizer.destroy() }
                runCatching { readSide.close() }
            }
        }

    private fun createRecognizer(): SpeechRecognizer = when (target) {
        Target.OnDevice -> SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        is Target.Service -> SpeechRecognizer.createSpeechRecognizer(context, target.component)
    }

    private fun intent(source: ParcelFileDescriptor, sampleRate: Int, languageTag: String) =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, source)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, sampleRate)
            putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING, RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                putExtra(RecognizerIntent.EXTRA_REQUEST_WORD_TIMING, true)
            }
        }

    private fun parse(bundle: Bundle): Recognised? {
        val text = bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
        val parts = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            bundle.getParcelableArrayList(SpeechRecognizer.RECOGNITION_PARTS, RecognitionPart::class.java)
                ?.map { (it.formattedText ?: it.rawText) to it.timestampMillis }
                ?.filter { it.first.isNotBlank() }
                ?.takeIf { list -> list.isNotEmpty() && list.any { it.second > 0 } }
        } else {
            null
        }
        if (text.isEmpty() && parts == null) return null
        return Recognised(text, parts)
    }

    /** Word timestamps when the recogniser gave them, else words spread over the chunk's speech by length. */
    private fun placeWords(result: Recognised, chunkStart: Double, chunkEnd: Double, silences: List<Silence>): List<TimedWord> {
        result.parts?.let { parts ->
            return parts.mapIndexed { i, (word, ms) ->
                val start = chunkStart + ms / 1000.0
                val end = parts.getOrNull(i + 1)?.let { chunkStart + it.second / 1000.0 } ?: chunkEnd
                TimedWord(start, max(start + 0.05, end), word)
            }
        }
        val tokens = result.text.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return emptyList()
        // Speech inside the chunk: skip leading / trailing silence
        val inner = silences.filter { it.end > chunkStart && it.start < chunkEnd }
        val speechStart = inner.firstOrNull { it.start <= chunkStart + 0.05 }?.end ?: chunkStart
        val speechEnd = inner.lastOrNull { it.end >= chunkEnd - 0.05 }?.start ?: chunkEnd
        val span = max(0.3, speechEnd - speechStart)
        val weights = tokens.map { it.length + 1.0 }
        val total = weights.sum()
        var t = speechStart
        return tokens.mapIndexed { i, token ->
            val length = span * weights[i] / total
            val word = TimedWord(t, t + length, token)
            t += length
            word
        }
    }

    private fun errorFor(code: Int): SpeechException {
        val (message, recoverable) = when (code) {
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "系统语音识别需要麦克风权限" to false
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "语音服务需要联网，当前网络不可用" to false
            SpeechRecognizer.ERROR_SERVER, SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> "语音服务出错或断开" to true
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "语音服务正忙" to true
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> LANGUAGE_UNAVAILABLE to true
            SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> "语音服务请求过于频繁" to true
            SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT -> "无法确认语音服务的能力" to false
            else -> "语音服务错误（代码 $code）" to true
        }
        return SpeechException(message, recoverable)
    }

    companion object {
        const val FALLBACK_LANGUAGE = "en-US"
        const val LANGUAGE_UNAVAILABLE = "语音服务没有英语离线语音包"
        private val writer = Executors.newCachedThreadPool()

        /** Which English packs the on-device recogniser has (installed, downloadable). */
        data class OnDeviceSupport(val installed: List<String>, val downloadable: List<String>, val pending: List<String>) {
            val hasEnglish: Boolean get() = installed.any { it.startsWith("en") }
        }

        suspend fun checkOnDeviceSupport(context: Context, language: String): OnDeviceSupport? = withContext(Dispatchers.Main) {
            if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) return@withContext null
            val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            try {
                withTimeoutOrNull(8_000) {
                    suspendCancellableCoroutine<OnDeviceSupport?> { cont ->
                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
                        recognizer.checkRecognitionSupport(intent, context.mainExecutor, object : RecognitionSupportCallback {
                            override fun onSupportResult(support: RecognitionSupport) {
                                if (cont.isActive) {
                                    cont.resume(
                                        OnDeviceSupport(
                                            support.installedOnDeviceLanguages,
                                            support.supportedOnDeviceLanguages,
                                            support.pendingOnDeviceLanguages,
                                        ),
                                    )
                                }
                            }

                            override fun onError(error: Int) {
                                if (cont.isActive) cont.resume(null)
                            }
                        })
                    }
                }
            } finally {
                recognizer.destroy()
            }
        }

        /** Asks the on-device recogniser to fetch its English pack (shows the system's own UI or notification). */
        fun downloadOnDeviceModel(context: Context, language: String): Boolean = runCatching {
            val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            recognizer.triggerModelDownload(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE, language),
            )
            recognizer.destroy()
            true
        }.getOrDefault(false)
    }
}
