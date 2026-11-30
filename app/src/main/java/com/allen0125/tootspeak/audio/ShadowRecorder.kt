package com.allen0125.tootspeak.audio

import android.content.Context
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.log10
import kotlin.math.max

data class RecorderState(
    val isRecording: Boolean = false,
    val isPlayingRecording: Boolean = false,
    val recordedDuration: Double = 0.0,
    val hasRecording: Boolean = false,
    val liveLevels: List<Float> = List(24) { 0.15f },
    val error: String? = null,
)

/** Recitation self-check: records one take (AAC, cache folder) and plays it back. */
class ShadowRecorder(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var recorder: MediaRecorder? = null
    private var playerForTake: MediaPlayer? = null
    private var meter: Job? = null
    private var startedAt = 0L

    private val _state = MutableStateFlow(RecorderState())
    val state: StateFlow<RecorderState> = _state.asStateFlow()

    private val takeFile get() = File(context.cacheDir, "shadow_take.m4a")

    /** Caller must hold RECORD_AUDIO. */
    fun start() {
        stopPlayback()
        takeFile.delete()
        val rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
        try {
            rec.setAudioSource(MediaRecorder.AudioSource.MIC)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            rec.setAudioSamplingRate(44_100)
            rec.setAudioEncodingBitRate(96_000)
            rec.setAudioChannels(1)
            rec.setOutputFile(takeFile.path)
            rec.prepare()
            rec.start()
        } catch (e: Exception) {
            rec.release()
            _state.update { it.copy(isRecording = false, error = "无法开始录音：${e.message ?: e.javaClass.simpleName}") }
            return
        }
        recorder = rec
        startedAt = System.currentTimeMillis()
        _state.update { it.copy(isRecording = true, recordedDuration = 0.0, error = null) }
        meter = scope.launch {
            while (isActive) {
                val amp = runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0)
                val db = if (amp > 0) 20 * log10(amp / 32767.0) else -60.0
                val level = ((db + 52) / 52).toFloat().coerceIn(0.12f, 1f)
                _state.update {
                    it.copy(liveLevels = it.liveLevels.drop(1) + level, recordedDuration = (System.currentTimeMillis() - startedAt) / 1000.0)
                }
                delay(70)
            }
        }
    }

    fun stop() {
        val rec = recorder ?: return
        meter?.cancel()
        meter = null
        runCatching { rec.stop() }
        rec.release()
        recorder = null
        val seconds = max(0.5, (System.currentTimeMillis() - startedAt) / 1000.0)
        _state.update { it.copy(isRecording = false, recordedDuration = seconds, hasRecording = takeFile.exists() && takeFile.length() > 0) }
    }

    fun togglePlayback() {
        if (_state.value.isPlayingRecording) {
            stopPlayback()
            return
        }
        if (!_state.value.hasRecording) return
        runCatching {
            val p = MediaPlayer()
            p.setDataSource(takeFile.path)
            p.setOnCompletionListener { stopPlayback() }
            p.prepare()
            p.start()
            playerForTake = p
            _state.update { it.copy(isPlayingRecording = true) }
        }.onFailure { stopPlayback() }
    }

    private fun stopPlayback() {
        playerForTake?.let { runCatching { it.stop() }; it.release() }
        playerForTake = null
        if (_state.value.isPlayingRecording) _state.update { it.copy(isPlayingRecording = false) }
    }

    fun release() {
        stop()
        stopPlayback()
    }
}
