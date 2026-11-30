package com.allen0125.tootspeak.audio

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Speaks single words and phrases in British English where possible.
 *
 * Text-to-speech is another place where vendors differ: many phones sold in China ship a default
 * engine (from the phone maker or iFlytek) that only speaks Chinese well. When the default engine
 * has no English voice, the other installed engines are tried — Google's first — before settling
 * for whatever the default can do.
 */
class WordSpeaker(private val context: Context) {
    data class Status(val ready: Boolean, val engineLabel: String, val locale: Locale?, val note: String?)

    private val _status = MutableStateFlow(Status(false, "正在初始化", null, null))
    val status: StateFlow<Status> = _status.asStateFlow()

    private var tts: TextToSpeech? = null
    private var currentEngine: String? = null
    private var candidates: List<String>? = null
    private var attempt = 0
    private val main = Handler(Looper.getMainLooper())

    init {
        connect(null)
    }

    private fun connect(engine: String?) {
        tts?.shutdown()
        currentEngine = engine
        var created: TextToSpeech? = null
        created = TextToSpeech(context, { status ->
            // Errors can arrive synchronously from the constructor: continue on the next loop pass
            main.post {
                val t = created
                if (status == TextToSpeech.SUCCESS && t != null) onReady(t) else tryNextEngine("语音引擎初始化失败")
            }
        }, engine)
        tts = created
    }

    private fun onReady(t: TextToSpeech) {
        val default = t.defaultEngine
        if (candidates == null) {
            // Other engines to try when the default has no English: Google's first
            candidates = t.engines.map { it.name }.filter { it != default }.sortedBy { it != GOOGLE_TTS }
        }
        val name = currentEngine ?: default
        val label = t.engines.firstOrNull { it.name == name }?.label ?: name ?: "系统默认"
        val locale = listOf(Locale.UK, Locale.US, Locale.ENGLISH).firstOrNull {
            runCatching { t.isLanguageAvailable(it) >= TextToSpeech.LANG_AVAILABLE }.getOrDefault(false)
        }
        if (locale != null) {
            t.language = locale
            t.setSpeechRate(0.88f)
            _status.value = Status(
                true, label, locale,
                if (locale == Locale.UK) null else "当前引擎没有英式发音，使用 ${locale.displayName}",
            )
        } else {
            tryNextEngine("「$label」不支持英语")
        }
    }

    /** The default engine lacks English: walk the other installed engines once. */
    private fun tryNextEngine(reason: String) {
        val list = candidates.orEmpty()
        if (attempt < list.size) {
            val next = list[attempt]
            attempt++
            connect(next)
        } else {
            _status.value = Status(false, "不可用", null, "$reason。请在系统设置中安装支持英语的文字转语音引擎（如 Google 文字转语音）。")
        }
    }

    fun speak(text: String) {
        val t = tts ?: return
        if (!_status.value.ready) return
        t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "word-${text.hashCode()}")
    }

    fun shutdown() {
        tts?.shutdown()
        tts = null
    }

    companion object {
        const val GOOGLE_TTS = "com.google.android.tts"
    }
}
