package com.allen0125.tootspeak.speech

import android.content.Context
import com.allen0125.tootspeak.importing.CoursePack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Runs each usable engine on the bundled sample lesson and reports how well it recognised the
 * known transcript, so learners can check their phone's speech stack before a large import.
 */
object SpeechDiagnostics {
    data class Report(
        val engine: String,
        val words: Int,
        val coverage: Double?,
        val seconds: Double,
        val sample: String,
        val error: String?,
    )

    suspend fun run(context: Context, plan: SpeechEngineSelector.Plan, status: (String) -> Unit): List<Report> = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "speech-diagnostics").apply { deleteRecursively(); mkdirs() }
        try {
            status("正在准备示例音频…")
            val contents = context.assets.open("sample/TootSpeak-Sample.${CoursePack.FILE_EXTENSION}").use { CoursePack.read(it.buffered(), dir) }
            val entry = contents.entries.first()
            val pcm = PcmDecoder.decode(entry.audioFile, File(dir, "sample.pcm"))
            val silences = SilenceDetector.detect(pcm)
            val lines = entry.lesson.sentences.map { it.text }
            plan.engines.map { engine ->
                val started = System.nanoTime()
                fun elapsed() = (System.nanoTime() - started) / 1e9
                try {
                    val words = engine.transcribe(pcm, silences, status)
                    val coverage = TextAligner.align(lines, words, silences)?.coverage
                    Report(engine.label, words.size, coverage, elapsed(), words.take(14).joinToString(" ") { it.text }, null)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Report(engine.label, 0, null, elapsed(), "", e.message ?: e.javaClass.simpleName)
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
