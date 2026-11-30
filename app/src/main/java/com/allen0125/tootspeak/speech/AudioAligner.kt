package com.allen0125.tootspeak.speech

import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.speech.SpeechRecognizer
import com.allen0125.tootspeak.data.AppSettingsState
import com.allen0125.tootspeak.data.SpeechEnginePreference
import com.allen0125.tootspeak.importing.ParsedLine
import com.allen0125.tootspeak.model.AlignmentInfo
import com.allen0125.tootspeak.model.AlignmentMethod
import kotlinx.coroutines.CancellationException
import java.io.File

/** Picks the speech engines this device can actually use, in the order they should be tried. */
class SpeechEngineSelector(private val context: Context, private val vosk: VoskModelManager) {

    data class Plan(val engines: List<SpeechEngine>, val unavailableReason: String?)

    fun plan(settings: AppSettingsState): Plan {
        val engines = mutableListOf<SpeechEngine>()
        val voskEngine = if (vosk.isInstalled) VoskSpeechEngine(vosk.modelDir) else null
        val onDevice = onDeviceEngine(settings.speechLanguage)
        when (settings.speechEngine) {
            SpeechEnginePreference.AUTO -> {
                voskEngine?.let(engines::add)
                onDevice?.let(engines::add)
            }
            SpeechEnginePreference.VOSK -> voskEngine?.let(engines::add)
            SpeechEnginePreference.SYSTEM_ON_DEVICE -> {
                onDevice?.let(engines::add)
                voskEngine?.let(engines::add)
            }
            SpeechEnginePreference.VENDOR_SERVICE -> {
                serviceEngine(settings.speechService, settings.speechLanguage)?.let(engines::add)
                voskEngine?.let(engines::add)
            }
            SpeechEnginePreference.OFF -> Unit
        }
        val reason = when {
            engines.isNotEmpty() -> null
            settings.speechEngine == SpeechEnginePreference.OFF -> "已在设置中关闭语音识别"
            settings.speechEngine == SpeechEnginePreference.VENDOR_SERVICE && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ->
                "Android 13 以下的系统语音服务不能识别音频文件；请在设置中下载内置离线模型"
            else -> "这台设备没有可用的离线英语识别：请在「设置 › 语音识别与对齐」下载内置离线模型"
        }
        return Plan(engines, reason)
    }

    private fun onDeviceEngine(language: String): SpeechEngine? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        val available = runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)
        return if (available) SystemSpeechEngine(context, SystemSpeechEngine.Target.OnDevice, language) else null
    }

    private fun serviceEngine(flattened: String?, language: String): SpeechEngine? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        val component = flattened?.let(ComponentName::unflattenFromString) ?: return null
        val info = RecognitionServiceCatalog.services(context).firstOrNull { it.component == component } ?: return null
        return SystemSpeechEngine(context, SystemSpeechEngine.Target.Service(component, info.label), language)
    }
}

data class AlignmentOutcome(val lines: List<TimedLine>, val info: AlignmentInfo)

/**
 * Re-times transcript lines against the real audio, entirely on device.
 *
 * 1. The audio is decoded to 16 kHz mono PCM (MediaCodec).
 * 2. An energy-based silence detector finds where speech really starts and stops
 *    (recognisers fold leading pauses into a phrase's first word).
 * 3. Speech engines are tried in order until one recognises the audio well; the transcript is
 *    aligned to the recognised words (longest common subsequence) and every line gets an
 *    onset/offset; unmatched lines are interpolated.
 * 4. Without a usable engine the LRC timings are kept (or lines are spread evenly), and
 *    `AlignmentInfo.note` says why.
 */
object AudioAligner {
    const val MIN_COVERAGE = 0.5

    suspend fun align(
        audio: File,
        lines: List<ParsedLine>,
        duration: Double,
        plan: SpeechEngineSelector.Plan,
        workDir: File,
        status: (String) -> Unit = {},
    ): AlignmentOutcome {
        val notes = mutableListOf<String>()
        plan.unavailableReason?.let(notes::add)
        var pcm: PcmAudio? = null
        val pcmFile = File(workDir, "align-${System.nanoTime()}.pcm")
        try {
            if (plan.engines.isNotEmpty()) {
                status("正在解码音频…")
                pcm = try {
                    PcmDecoder.decode(audio, pcmFile) { status("正在解码音频 ${(it * 100).toInt()}%") }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    notes += "无法解码音频：${e.message}"
                    null
                }
            }
            val audioDuration = if (duration > 0) duration else pcm?.duration ?: 0.0
            val silences = pcm?.let { runCatching { SilenceDetector.detect(it) }.getOrDefault(emptyList()) } ?: emptyList()

            if (pcm != null) {
                for (engine in plan.engines) {
                    status(if (lines.isEmpty()) "正在识别音频文字…" else "正在识别语音并对齐字幕…")
                    val words = try {
                        engine.transcribe(pcm, silences, status)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        notes += "${engine.label}：${e.message ?: "识别失败"}"
                        continue
                    }
                    if (words.isEmpty()) {
                        notes += "${engine.label}：音频里没有识别到英语语音"
                        continue
                    }

                    // Audio only: the recognised speech becomes the transcript
                    if (lines.isEmpty()) {
                        val segmented = TranscriptSegmenter.segment(words, silences, audioDuration, engine.punctuated)
                        return AlignmentOutcome(segmented, AlignmentInfo(AlignmentMethod.TRANSCRIPT, 1.0, engine = engine.id))
                    }

                    val result = TextAligner.align(lines.map { it.text }, words, silences)
                    if (result != null && result.coverage >= MIN_COVERAGE) {
                        val timed = Timings.finalize(lines, result.onsets, result.offsets, audioDuration)
                        return AlignmentOutcome(
                            timed,
                            AlignmentInfo(
                                method = AlignmentMethod.SPEECH,
                                coverage = result.coverage,
                                medianShift = Timings.medianShift(lines, timed),
                                engine = engine.id,
                            ),
                        )
                    }
                    notes += "${engine.label}：识别结果与字幕差异太大（匹配 ${((result?.coverage ?: 0.0) * 100).toInt()}%）"
                }
            }

            // Recognition unavailable or unreliable: keep what the import provides
            val note = notes.distinct().joinToString("；").ifEmpty { "识别结果与字幕差异太大，保留原时间轴" }
            if (lines.isEmpty()) {
                return AlignmentOutcome(emptyList(), AlignmentInfo(AlignmentMethod.TRANSCRIPT, 0.0, note = note))
            }
            if (lines.any { it.time != null }) {
                return AlignmentOutcome(Timings.lrcTimings(lines, audioDuration), AlignmentInfo(AlignmentMethod.LRC, 0.0, note = note))
            }
            return AlignmentOutcome(Timings.estimatedTimings(lines, audioDuration), AlignmentInfo(AlignmentMethod.ESTIMATED, 0.0, note = note))
        } finally {
            pcmFile.delete()
        }
    }
}
