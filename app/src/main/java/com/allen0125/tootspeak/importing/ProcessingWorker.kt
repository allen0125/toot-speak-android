package com.allen0125.tootspeak.importing

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.allen0125.tootspeak.R
import com.allen0125.tootspeak.TootSpeakApp

/**
 * Drains the import queue (alignment and AI analysis). Runs as a foreground service so the batch
 * survives leaving the app; vendor ROMs that kill background work still resume it on next launch.
 */
class ProcessingWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val coordinator = (applicationContext as TootSpeakApp).container.importer
        runCatching { setForeground(foregroundInfo(coordinator.pendingCount, "正在处理课程")) }
        coordinator.drain { pending, label ->
            runCatching { setForegroundAsync(foregroundInfo(pending, label)) }
        }
        return Result.success()
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo(0, "正在处理课程")

    private fun foregroundInfo(pending: Int, label: String): ForegroundInfo {
        val context = applicationContext
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.processing_channel), NotificationManager.IMPORTANCE_LOW).apply {
                    description = context.getString(R.string.processing_channel_description)
                },
            )
        }
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_processing)
            .setContentTitle(label)
            .setContentText(if (pending > 1) "还有 $pending 课待处理" else "Toot Speak")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(0, 0, true)
            .setSilent(true)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val NAME = "lesson-processing"
        private const val CHANNEL = "processing"
        private const val NOTIFICATION_ID = 4107
    }
}
