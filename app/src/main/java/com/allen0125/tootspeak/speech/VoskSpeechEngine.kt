package com.allen0125.tootspeak.speech

import android.content.Context
import android.net.Uri
import com.allen0125.tootspeak.model.LessonJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/**
 * Kaldi-based offline recognition (Vosk, Apache 2.0). It needs no Google services and no vendor
 * speech stack, so it is the one engine that behaves the same on every Android phone. Words come
 * back with start / end times; there is no punctuation.
 */
class VoskSpeechEngine(private val modelDir: File) : SpeechEngine {
    override val id = "vosk"
    override val label = "内置离线模型 (Vosk)"
    override val punctuated = false
    override val onDevice = true

    override suspend fun transcribe(pcm: PcmAudio, silences: List<Silence>, status: (String) -> Unit): List<TimedWord> =
        withContext(Dispatchers.Default) {
            status("正在加载离线语音模型…")
            LibVosk.setLogLevel(LogLevel.WARNINGS)
            val model = try {
                Model(modelDir.absolutePath)
            } catch (e: Throwable) {
                throw SpeechException("离线语音模型无法加载：${e.message ?: e.javaClass.simpleName}")
            }
            val words = mutableListOf<TimedWord>()
            try {
                val recognizer = Recognizer(model, pcm.sampleRate.toFloat())
                try {
                    recognizer.setWords(true)
                    val buffer = ByteArray(16_000)
                    var processed = 0L
                    var lastPct = -1
                    pcm.file.inputStream().buffered(1 shl 16).use { input ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buffer)
                            if (n <= 0) break
                            if (recognizer.acceptWaveForm(buffer, n)) words += parse(recognizer.result)
                            processed += n / 2
                            val pct = (processed * 100 / pcm.sampleCount.coerceAtLeast(1)).toInt()
                            if (pct / 5 != lastPct / 5) {
                                lastPct = pct
                                status("离线识别中 $pct%")
                            }
                        }
                    }
                    words += parse(recognizer.finalResult)
                } finally {
                    recognizer.close()
                }
            } finally {
                model.close()
            }
            words.sortedBy { it.start }
        }

    private fun parse(json: String): List<TimedWord> = runCatching {
        val result = LessonJson.parseToJsonElement(json).jsonObject["result"]?.jsonArray ?: return emptyList()
        result.mapNotNull { element ->
            val o = element.jsonObject
            val word = o["word"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val start = o["start"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
            val end = o["end"]?.jsonPrimitive?.doubleOrNull ?: start
            if (word.isBlank() || word == "[unk]") null else TimedWord(start, end, word)
        }
    }.getOrDefault(emptyList())
}

/** Downloads, imports and removes the Vosk English model (≈ 40 MB, kept under files/speech). */
class VoskModelManager(private val context: Context, private val http: OkHttpClient) {
    sealed interface State {
        data object NotInstalled : State
        data class Downloading(val fraction: Double?, val receivedMB: Double) : State
        data object Installing : State
        data class Installed(val sizeMB: Double) : State
        data class Failed(val message: String) : State
    }

    val modelDir = File(context.filesDir, "speech/vosk-en")
    /** Downloads outlive the settings screen that started them */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private val _state = MutableStateFlow(currentState())
    val state: StateFlow<State> = _state.asStateFlow()

    val isInstalled: Boolean get() = isValidModel(modelDir)

    private fun currentState(): State =
        if (isValidModel(modelDir)) State.Installed(sizeMB(modelDir)) else State.NotInstalled

    fun refresh() {
        if (_state.value !is State.Downloading && _state.value !is State.Installing) _state.value = currentState()
    }

    fun startDownload(url: String) {
        if (job?.isActive == true) return
        job = scope.launch { download(url) }
    }

    fun startImport(uri: Uri) {
        if (job?.isActive == true) return
        job = scope.launch { importZip(uri) }
    }

    suspend fun download(url: String) = withContext(Dispatchers.IO) {
        val tmp = File(context.cacheDir, "vosk-download.zip")
        try {
            _state.value = State.Downloading(null, 0.0)
            val client = http.newBuilder().readTimeout(60, TimeUnit.SECONDS).callTimeout(30, TimeUnit.MINUTES).build()
            client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) throw IOException("下载失败（HTTP ${response.code}）")
                val body = response.body
                val total = body.contentLength()
                body.byteStream().use { input ->
                    tmp.outputStream().use { out ->
                        val buffer = ByteArray(1 shl 16)
                        var received = 0L
                        var lastUpdate = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            received += n
                            if (received - lastUpdate > 512 * 1024) {
                                lastUpdate = received
                                _state.value = State.Downloading(if (total > 0) received.toDouble() / total else null, received / 1_048_576.0)
                            }
                        }
                    }
                }
            }
            tmp.inputStream().use { install(it) }
        } catch (e: Exception) {
            _state.value = State.Failed(e.message ?: "下载失败")
            if (e is kotlinx.coroutines.CancellationException) {
                _state.value = currentState()
                throw e
            }
        } finally {
            tmp.delete()
        }
    }

    /** A model zip the learner downloaded themselves (e.g. from a mirror). */
    suspend fun importZip(uri: Uri) = withContext(Dispatchers.IO) {
        try {
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("无法读取文件")
            input.use { install(it) }
        } catch (e: Exception) {
            _state.value = State.Failed(e.message ?: "导入失败")
        }
    }

    fun delete() {
        modelDir.deleteRecursively()
        _state.value = State.NotInstalled
    }

    /** Unzips into a staging folder, drops the archive's top-level folder and swaps it in. */
    private fun install(zip: InputStream) {
        _state.value = State.Installing
        val staging = File(context.filesDir, "speech/.staging")
        staging.deleteRecursively()
        staging.mkdirs()
        val root = staging.canonicalFile
        ZipInputStream(zip.buffered()).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                val dest = File(root, entry.name).canonicalFile
                if (!dest.path.startsWith(root.path + File.separator)) continue // zip slip
                if (entry.isDirectory) {
                    dest.mkdirs()
                } else {
                    dest.parentFile?.mkdirs()
                    dest.outputStream().use { zis.copyTo(it) }
                }
            }
        }
        val modelRoot = findModelRoot(staging) ?: run {
            staging.deleteRecursively()
            throw IOException("压缩包里没有找到 Vosk 模型（需要 am/、conf/ 等文件夹）")
        }
        modelDir.deleteRecursively()
        modelDir.parentFile?.mkdirs()
        if (!modelRoot.renameTo(modelDir)) {
            modelRoot.copyRecursively(modelDir, overwrite = true)
        }
        staging.deleteRecursively()
        _state.value = currentState()
    }

    private fun findModelRoot(dir: File): File? {
        if (isValidModel(dir)) return dir
        return dir.listFiles()?.filter { it.isDirectory }?.firstNotNullOfOrNull { findModelRoot(it) }
    }

    companion object {
        fun isValidModel(dir: File): Boolean =
            File(dir, "am/final.mdl").exists() && File(dir, "conf").isDirectory

        private fun sizeMB(dir: File) = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } / 1_048_576.0
    }
}
