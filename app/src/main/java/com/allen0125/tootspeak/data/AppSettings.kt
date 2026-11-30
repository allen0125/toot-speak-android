package com.allen0125.tootspeak.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class ThemeMode(val title: String) { SYSTEM("跟随系统"), LIGHT("浅色"), DARK("深色") }

/** Which speech engine re-times lessons. AUTO tries the ones that keep audio on the device. */
enum class SpeechEnginePreference(val title: String, val detail: String) {
    AUTO("自动（推荐）", "优先使用内置离线模型，其次系统端侧识别"),
    VOSK("内置离线模型", "Vosk 英语模型，任何品牌的手机都能用，音频不离开设备"),
    SYSTEM_ON_DEVICE("系统端侧识别", "Android 13+ 的系统语音服务，需要已安装英语离线语音包"),
    VENDOR_SERVICE("指定的语音服务", "手机厂商或第三方的识别服务，可能联网，部分服务不支持音频文件"),
    OFF("不使用语音识别", "保留 LRC 时间轴，或按句子长度估算"),
}

data class AppSettingsState(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val dailyGoalMinutes: Int = 25,
    val loopPauseSeconds: Double = 1.4,
    val speechEngine: SpeechEnginePreference = SpeechEnginePreference.AUTO,
    /** Flattened ComponentName of the recognition service chosen for VENDOR_SERVICE */
    val speechService: String? = null,
    /** BCP-47 tag handed to recognisers */
    val speechLanguage: String = "en-GB",
    val voskModelURL: String = DEFAULT_VOSK_MODEL_URL,
    val lastActiveLessonID: String = "",
) {
    companion object {
        const val DEFAULT_VOSK_MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"
    }
}

/** Small preferences kept in SharedPreferences. */
class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<AppSettingsState> = _state.asStateFlow()
    val current: AppSettingsState get() = _state.value

    private fun read() = AppSettingsState(
        themeMode = enumValue(prefs.getString("themeMode", null), ThemeMode.SYSTEM),
        dynamicColor = prefs.getBoolean("dynamicColor", true),
        dailyGoalMinutes = prefs.getInt("dailyGoalMinutes", 25),
        loopPauseSeconds = prefs.getFloat("loopPauseSeconds", 1.4f).toDouble(),
        speechEngine = enumValue(prefs.getString("speechEngine", null), SpeechEnginePreference.AUTO),
        speechService = prefs.getString("speechService", null),
        speechLanguage = prefs.getString("speechLanguage", null) ?: "en-GB",
        voskModelURL = prefs.getString("voskModelURL", null) ?: AppSettingsState.DEFAULT_VOSK_MODEL_URL,
        lastActiveLessonID = prefs.getString("lastActiveLessonID", null) ?: "",
    )

    fun update(transform: (AppSettingsState) -> AppSettingsState) {
        _state.update(transform)
        val s = _state.value
        prefs.edit {
            putString("themeMode", s.themeMode.name)
            putBoolean("dynamicColor", s.dynamicColor)
            putInt("dailyGoalMinutes", s.dailyGoalMinutes)
            putFloat("loopPauseSeconds", s.loopPauseSeconds.toFloat())
            putString("speechEngine", s.speechEngine.name)
            putString("speechService", s.speechService)
            putString("speechLanguage", s.speechLanguage)
            putString("voskModelURL", s.voskModelURL)
            putString("lastActiveLessonID", s.lastActiveLessonID)
        }
    }

    private inline fun <reified T : Enum<T>> enumValue(raw: String?, fallback: T): T =
        enumValues<T>().firstOrNull { it.name == raw } ?: fallback
}
