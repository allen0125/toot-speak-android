package com.allen0125.tootspeak.audio

import android.content.ComponentName
import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.mp3.Mp3Extractor
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.allen0125.tootspeak.model.Lesson
import com.allen0125.tootspeak.model.LessonSentence
import com.google.common.util.concurrent.ListenableFuture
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
import kotlin.math.max
import kotlin.math.min

enum class SentencePlayMode(val title: String) {
    SINGLE("单句"),
    LOOP("循环"),
    CONTINUOUS("连播"),
}

data class PlaybackState(
    val lessonID: String? = null,
    val sourceError: String? = null,
    val isPlaying: Boolean = false,
    /** A sentence loop is waiting to repeat: the transport shows "pause" */
    val isLoopWaiting: Boolean = false,
    val duration: Double = 60.0,
    val playbackRate: Float = 1f,
    val sentenceScoped: Boolean = false,
    val sentenceMode: SentencePlayMode = SentencePlayMode.SINGLE,
    /** The learner's "current sentence", shared across stages */
    val focusedSentenceID: String? = null,
    val currentSentenceLoopCount: Int = 0,
) {
    val isPlayingOrLooping: Boolean get() = isPlaying || isLoopWaiting
}

/**
 * Lesson playback on one app-wide ExoPlayer (also published through [PlaybackService] for the
 * media notification, lock screen and Bluetooth controls).
 *
 * Sentence-scoped playback for Dictation / Analysis / Recitation: a shared focused sentence plus
 * [SentencePlayMode] — SINGLE stops at the sentence end, LOOP repeats after a pause (held while the
 * learner types), CONTINUOUS keeps playing and the focus follows the narration.
 */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
class AudioEngine(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val player: ExoPlayer = ExoPlayer.Builder(context)
        .setMediaSourceFactory(
            // Index seeking makes sentence seeks exact in VBR MP3 files
            DefaultMediaSourceFactory(context, DefaultExtractorsFactory().setMp3ExtractorFlags(Mp3Extractor.FLAG_ENABLE_INDEX_SEEKING)),
        )
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(),
            true,
        )
        .setHandleAudioBecomingNoisy(true)
        .setSeekParameters(SeekParameters.EXACT)
        .build()

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    /** Seconds, updated at 20 Hz while playing; kept separate so only time-driven views recompose. */
    private val _position = MutableStateFlow(0.0)
    val position: StateFlow<Double> = _position.asStateFlow()

    private var currentLesson: Lesson? = null
    private var focusedRange: ClosedFloatingPointRange<Double>? = null
    private var playOnceOverride = false
    private var pendingPlay = false
    private var ticker: Job? = null
    private var loopWait: Job? = null
    private var controller: ListenableFuture<MediaController>? = null

    var loopPauseSeconds: Double = 1.4
    var onTrackCompletedPass: (() -> Unit)? = null

    init {
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) handleEnded()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                // Paused from outside (notification, headset, audio focus loss)
                if (!isPlaying && !player.playWhenReady && _state.value.isPlaying) {
                    _state.update { it.copy(isPlaying = false) }
                    stopTicker()
                    _position.value = player.currentPosition / 1000.0
                } else if (isPlaying && !_state.value.isPlaying) {
                    _state.update { it.copy(isPlaying = true) }
                    startTicker()
                }
            }
        })
    }

    // MARK: - Load lesson audio

    /** Loads a lesson's audio from the library. `subtitle` shows in the media notification. */
    fun prepareLesson(lesson: Lesson, audio: File, subtitle: String = "", autoPlay: Boolean = false) {
        if (currentLesson?.id == lesson.id && _state.value.sourceError == null && player.mediaItemCount > 0) {
            currentLesson = lesson
            if (autoPlay && !_state.value.isPlaying) play()
            return
        }
        // A stage may already have focused (and asked to play) a sentence of this lesson
        val focusBelongs = _state.value.focusedSentenceID?.startsWith(lesson.id + "-") == true
        val resume = pendingPlay && (focusBelongs || !_state.value.sentenceScoped)
        pause()
        currentLesson = lesson
        _position.value = 0.0
        if (!focusBelongs) focusedRange = null
        _state.update {
            it.copy(
                lessonID = lesson.id,
                duration = max(10.0, lesson.duration),
                sourceError = null,
                focusedSentenceID = if (focusBelongs) it.focusedSentenceID else null,
                currentSentenceLoopCount = if (focusBelongs) it.currentSentenceLoopCount else 0,
            )
        }
        pendingPlay = resume
        if (!audio.exists()) {
            _state.update { it.copy(sourceError = "找不到这一课的音频文件，请重新导入。") }
            return
        }
        val item = MediaItem.Builder()
            .setMediaId(lesson.id)
            .setUri(android.net.Uri.fromFile(audio))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(lesson.title)
                    .setArtist(subtitle.ifEmpty { "Toot Speak" })
                    .setAlbumTitle(lesson.subtitle)
                    .build(),
            )
            .build()
        player.setMediaItem(item)
        player.prepare()
        connectSession()
        if (autoPlay || pendingPlay) {
            pendingPlay = false
            play()
        }
    }

    /** Picks up re-aligned timings or new notes for the lesson that is loaded. */
    fun refresh(lesson: Lesson) {
        if (currentLesson?.id == lesson.id) currentLesson = lesson
    }

    /** Binding a controller starts the media session service (notification, lock screen). */
    private fun connectSession() {
        if (controller != null) return
        controller = MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync()
    }

    // MARK: - Sentence-scoped playback

    /** Called whenever the stage changes. Stops whatever the previous stage was doing. */
    fun configure(sentenceScoped: Boolean, mode: SentencePlayMode) {
        pause()
        playOnceOverride = false
        _state.update { it.copy(sentenceScoped = sentenceScoped, sentenceMode = mode) }
    }

    fun setSentenceMode(mode: SentencePlayMode) {
        if (mode != _state.value.sentenceMode) cancelLoopWait()
        _state.update { it.copy(sentenceMode = mode) }
    }

    fun setPlaybackRate(rate: Float) {
        player.playbackParameters = PlaybackParameters(rate)
        _state.update { it.copy(playbackRate = rate) }
    }

    /**
     * Plays one sentence. SINGLE stops at its end, LOOP repeats after `loopPauseSeconds`,
     * CONTINUOUS carries on. `once` plays a single pass regardless of mode (e.g. after checking a dictation).
     */
    fun playSentence(sentence: LessonSentence, once: Boolean = false) {
        focus(sentence)
        seek(sentence.startTime)
        startPlayback(once)
    }

    fun stepSentence(delta: Int, sentences: List<LessonSentence>) {
        if (sentences.isEmpty()) return
        val focused = _state.value.focusedSentenceID
        val current = sentences.indexOfFirst { it.id == focused }.takeIf { it >= 0 }
            ?: activeSentence(sentences)?.let { s -> sentences.indexOfFirst { it.id == s.id } }
            ?: 0
        playSentence(sentences[(current + delta).coerceIn(0, sentences.size - 1)])
    }

    /** While the learner is typing, hold the next loop repeat until they pause for a moment. */
    fun deferLoopReplay(seconds: Double = 1.8) {
        val range = focusedRange ?: return
        if (loopWait == null) return
        cancelLoopWait()
        scheduleLoopReplay(range, seconds, countsAsPass = false)
    }

    private fun focus(sentence: LessonSentence) {
        val reset = _state.value.focusedSentenceID != sentence.id
        focusedRange = sentence.startTime..max(sentence.startTime + 0.8, sentence.endTime)
        _state.update {
            it.copy(focusedSentenceID = sentence.id, currentSentenceLoopCount = if (reset) 0 else it.currentSentenceLoopCount)
        }
    }

    private fun handleTick(time: Double) {
        val s = _state.value
        if (!s.isPlaying || !s.sentenceScoped) return
        if (s.sentenceMode == SentencePlayMode.CONTINUOUS) {
            val lesson = currentLesson ?: return
            val active = activeSentence(lesson.contentSentences, time) ?: return
            if (active.id != s.focusedSentenceID) focus(active)
            return
        }
        val range = focusedRange ?: return
        if (time >= range.endInclusive - 0.04) completeSentencePass(range)
    }

    private fun handleEnded() {
        val s = _state.value
        val range = focusedRange
        if (s.sentenceScoped && s.sentenceMode != SentencePlayMode.CONTINUOUS && range != null) {
            completeSentencePass(range)
        } else {
            _state.update { it.copy(isPlaying = false) }
            stopTicker()
            player.pause()
            player.seekTo(0)
            _position.value = 0.0
            onTrackCompletedPass?.invoke()
        }
    }

    private fun completeSentencePass(range: ClosedFloatingPointRange<Double>) {
        if (_state.value.sentenceMode == SentencePlayMode.LOOP && !playOnceOverride) {
            scheduleLoopReplay(range, loopPauseSeconds, countsAsPass = true)
        } else {
            player.pause()
            stopTicker()
            playOnceOverride = false
            _state.update { it.copy(isPlaying = false, currentSentenceLoopCount = it.currentSentenceLoopCount + 1) }
        }
    }

    private fun scheduleLoopReplay(range: ClosedFloatingPointRange<Double>, delaySeconds: Double, countsAsPass: Boolean) {
        if (loopWait != null) return
        player.pause()
        stopTicker()
        _state.update {
            it.copy(
                isPlaying = false,
                isLoopWaiting = true,
                currentSentenceLoopCount = if (countsAsPass) it.currentSentenceLoopCount + 1 else it.currentSentenceLoopCount,
            )
        }
        loopWait = scope.launch {
            delay((max(0.25, delaySeconds) * 1000).toLong())
            loopWait = null
            _state.update { it.copy(isLoopWaiting = false) }
            if (focusedRange != range || _state.value.sentenceMode != SentencePlayMode.LOOP) return@launch
            seek(range.start)
            player.play()
            _state.update { it.copy(isPlaying = true) }
            startTicker()
        }
    }

    private fun cancelLoopWait() {
        loopWait?.cancel()
        loopWait = null
        if (_state.value.isLoopWaiting) _state.update { it.copy(isLoopWaiting = false) }
    }

    // MARK: - Transport

    fun togglePlayPause() {
        if (_state.value.isPlayingOrLooping) pause() else play()
    }

    fun play() = startPlayback(once = false)

    private fun startPlayback(once: Boolean) {
        cancelLoopWait()
        playOnceOverride = once
        if (player.mediaItemCount == 0) {
            pendingPlay = true
            return
        }
        val s = _state.value
        if (s.sentenceScoped && s.sentenceMode != SentencePlayMode.CONTINUOUS) {
            if (focusedRange == null) currentLesson?.contentSentences?.firstOrNull()?.let(::focus)
            focusedRange?.let { range ->
                val now = _position.value
                if (now < range.start - 0.2 || now >= range.endInclusive - 0.05) seek(range.start)
            }
        }
        if (player.playbackState == Player.STATE_ENDED) player.seekTo((_position.value * 1000).toLong())
        player.play()
        _state.update { it.copy(isPlaying = true) }
        startTicker()
    }

    fun pause() {
        cancelLoopWait()
        pendingPlay = false
        player.pause()
        stopTicker()
        if (_state.value.isPlaying) _state.update { it.copy(isPlaying = false) }
    }

    fun seek(seconds: Double) {
        val clamped = seconds.coerceIn(0.0, _state.value.duration)
        _position.value = clamped
        player.seekTo((clamped * 1000).toLong())
    }

    fun activeSentence(sentences: List<LessonSentence>, time: Double = _position.value): LessonSentence? {
        if (sentences.isEmpty()) return null
        return sentences.lastOrNull { time >= it.startTime - 0.08 } ?: sentences.first()
    }

    /** Sweep progress (0…1) of a sentence at the current playback time. */
    fun sweep(sentence: LessonSentence, time: Double): Float {
        if (time <= sentence.startTime) return 0f
        if (time >= sentence.endTime) return 1f
        return min(1.0, (time - sentence.startTime) / max(0.3, sentence.endTime - sentence.startTime)).toFloat()
    }

    // MARK: - 20 Hz clock

    private fun startTicker() {
        if (ticker?.isActive == true) return
        ticker = scope.launch {
            while (isActive) {
                val t = player.currentPosition / 1000.0
                if (t >= 0) {
                    _position.value = t
                    handleTick(t)
                }
                delay(50)
            }
        }
    }

    private fun stopTicker() {
        ticker?.cancel()
        ticker = null
    }
}
