package com.example.data.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.R

/**
 * Minimal Play-Policy compliant `dataSync` Foreground Service keeping resumable
 * Hugging Face model downloads alive when the user switches apps or locks screen.
 * Compliant with Android 15 (SDK 35) foreground service start timing requirements.
 */
class ModelDownloadService : Service() {

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        // Requirement 1: Immediately call startForeground in onCreate to prevent ForegroundServiceDidNotStartInTimeException
        val initialNotif = buildNotification(getString(R.string.download_channel_name), "Initializing download service…", -1, null)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, initialNotif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIFICATION_ID, initialNotif)
            }
        } catch (_: Throwable) {
            // Fallback
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()
        val title = intent?.getStringExtra(EXTRA_TITLE) ?: getString(R.string.download_channel_name)
        val detail = intent?.getStringExtra(EXTRA_DETAIL) ?: "Preparing download…"
        val progress = intent?.getIntExtra(EXTRA_PROGRESS, -1) ?: -1
        val taskId = intent?.getStringExtra(EXTRA_TASK_ID)

        val notif = buildNotification(title, detail, progress, taskId)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIFICATION_ID, notif)
            }
        } catch (_: Throwable) {
            stopSelf()
            return START_NOT_STICKY
        }

        val action = intent?.action ?: ACTION_UPDATE
        when (action) {
            ACTION_PAUSE -> {
                DownloadActionBridge.onPause?.invoke(taskId)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_CANCEL -> {
                DownloadActionBridge.onCancel?.invoke(taskId)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
        }

        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val mgr = getSystemService(NotificationManager::class.java)
        val existing = mgr.getNotificationChannel(CHANNEL_ID)
        if (existing == null) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.download_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.download_channel_description)
                setShowBadge(false)
            }
            mgr.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(
        title: String,
        detail: String,
        progress: Int,
        taskId: String?,
    ): Notification {
        val piFlags = android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        val pauseIntent = Intent(this, ModelDownloadService::class.java).apply {
            action = ACTION_PAUSE
            putExtra(EXTRA_TASK_ID, taskId)
        }
        val cancelIntent = Intent(this, ModelDownloadService::class.java).apply {
            action = ACTION_CANCEL
            putExtra(EXTRA_TASK_ID, taskId)
        }
        val pausePending = android.app.PendingIntent.getService(this, 101, pauseIntent, piFlags)
        val cancelPending = android.app.PendingIntent.getService(this, 102, cancelIntent, piFlags)

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(detail)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, getString(R.string.download_action_pause), pausePending)
            .addAction(0, getString(R.string.download_action_cancel), cancelPending)
        if (progress in 0..100) {
            builder.setProgress(100, progress, false)
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    companion object {
        const val CHANNEL_ID = "localvault_downloads"
        const val NOTIFICATION_ID = 4102
        const val ACTION_UPDATE = "com.example.download.UPDATE"
        const val ACTION_PAUSE = "com.example.download.PAUSE"
        const val ACTION_CANCEL = "com.example.download.CANCEL"
        const val ACTION_STOP = "com.example.download.STOP"
        const val EXTRA_TITLE = "title"
        const val EXTRA_DETAIL = "detail"
        const val EXTRA_PROGRESS = "progress"
        const val EXTRA_TASK_ID = "task_id"

        fun update(
            context: Context,
            title: String,
            detail: String,
            progress: Int,
            taskId: String? = null,
        ) {
            val intent = Intent(context, ModelDownloadService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_DETAIL, detail)
                putExtra(EXTRA_PROGRESS, progress)
                if (taskId != null) putExtra(EXTRA_TASK_ID, taskId)
            }
            runCatching {
                // Requirement 3: Use startService to prevent auto-starting service crashes on app launch when no active download is queued
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, ModelDownloadService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.stopService(intent) }
        }
    }
}

object DownloadActionBridge {
    @Volatile var onPause: ((String?) -> Unit)? = null
    @Volatile var onCancel: ((String?) -> Unit)? = null
}
