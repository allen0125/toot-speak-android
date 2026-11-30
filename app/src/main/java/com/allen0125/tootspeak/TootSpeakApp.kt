package com.allen0125.tootspeak

import android.app.Application
import android.content.Context
import com.allen0125.tootspeak.ai.AISettingsStore
import com.allen0125.tootspeak.ai.OkHttpTransport
import com.allen0125.tootspeak.audio.AudioEngine
import com.allen0125.tootspeak.audio.WordSpeaker
import com.allen0125.tootspeak.data.AppSettings
import com.allen0125.tootspeak.data.LibraryStore
import com.allen0125.tootspeak.data.StudyActivityStore
import com.allen0125.tootspeak.importing.ImportCoordinator
import com.allen0125.tootspeak.speech.SpeechEngineSelector
import com.allen0125.tootspeak.speech.VoskModelManager
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.MainScope

/** App-wide singletons, created once in [TootSpeakApp]. */
class AppContainer(context: Context) {
    val http = OkHttpTransport.defaultClient()
    val settings = AppSettings(context)
    val library = LibraryStore(context)
    val activity = StudyActivityStore(context, settings)
    val ai = AISettingsStore(context, http)
    val vosk = VoskModelManager(context, http)
    val speech = SpeechEngineSelector(context, vosk)
    val importer = ImportCoordinator(context, library, ai, settings, speech)
    val audio = AudioEngine(context)
    val speaker by lazy { WordSpeaker(context) }
}

class TootSpeakApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        // The loop pause is a study preference; the audio engine reads it on every repeat
        container.settings.state
            .map { it.loopPauseSeconds }
            .distinctUntilChanged()
            .onEach { container.audio.loopPauseSeconds = it }
            .launchIn(MainScope())
    }
}
