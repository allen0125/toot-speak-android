package com.allen0125.tootspeak

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.allen0125.tootspeak.importing.CoursePack
import com.allen0125.tootspeak.ui.LocalAppContainer
import com.allen0125.tootspeak.ui.TootSpeakRoot
import com.allen0125.tootspeak.ui.LaunchRequest
import com.allen0125.tootspeak.ui.theme.TootSpeakTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val container get() = (application as TootSpeakApp).container

    /** Where the UI should go on launch (debug extras, used for screenshots and manual checks) */
    private val launchRequest = MutableStateFlow<LaunchRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            val settings by container.settings.state.collectAsStateWithLifecycle()
            TootSpeakTheme(themeMode = settings.themeMode, dynamicColor = settings.dynamicColor) {
                CompositionLocalProvider(LocalAppContainer provides container) {
                    TootSpeakRoot(launchRequest)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        // A .tootpack opened from a file manager, a download or shared from a chat app
        val packUri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            else -> null
        }
        if (packUri != null) {
            lifecycleScope.launch { container.importer.importPack(packUri) }
            return
        }
        if (BuildConfig.DEBUG) handleDebugExtras(intent)
    }

    /**
     * Debug builds only, for screenshots and manual checks over adb:
     *   adb shell am start -n com.allen0125.tootspeak.debug/com.allen0125.tootspeak.MainActivity \
     *     --ez import_sample true --es open_lesson first --es stage analysis
     * Extras: tab (studio|activity|vault), open (settings|ai|speech|import|privacy), open_lesson (<id>|first),
     * stage (immersion|dictation|analysis|recitation|retelling), import_sample, demo_heatmap.
     */
    private fun handleDebugExtras(intent: Intent) {
        if (intent.getBooleanExtra("demo_heatmap", false)) container.activity.setPreviewDemoHeatmap(true)
        val request = LaunchRequest(
            tab = intent.getStringExtra("tab"),
            open = intent.getStringExtra("open"),
            lessonID = intent.getStringExtra("open_lesson"),
            stage = intent.getStringExtra("stage"),
        )
        lifecycleScope.launch {
            if (intent.getBooleanExtra("import_sample", false)) {
                container.importer.importPack { assets.open("sample/TootSpeak-Sample.${CoursePack.FILE_EXTENSION}") }
            }
            launchRequest.value = request
        }
    }
}
