package com.allen0125.tootspeak.speech

import java.io.IOException

/**
 * One way of turning lesson audio into timed words. Android has no single speech-to-text API that
 * behaves the same on every phone: the framework `SpeechRecognizer` only forwards to whatever
 * recognition service the vendor ships (Google, Samsung, Xiaomi, Huawei, OPPO, vivo…), and those
 * differ in languages, offline support and whether they accept audio files at all. Each engine
 * here wraps one of those paths; `SpeechEngineSelector` decides which ones a device can use.
 */
interface SpeechEngine {
    /** Stable identifier stored with the alignment ("vosk", "system-on-device", "service:<pkg>") */
    val id: String

    /** Shown to the learner ("内置离线模型 (Vosk)") */
    val label: String

    /** True when the recogniser returns casing and punctuation */
    val punctuated: Boolean

    /** True when audio is guaranteed to stay on the device */
    val onDevice: Boolean

    suspend fun transcribe(pcm: PcmAudio, silences: List<Silence>, status: (String) -> Unit): List<TimedWord>
}

class SpeechException(message: String, val recoverable: Boolean = true) : IOException(message)
