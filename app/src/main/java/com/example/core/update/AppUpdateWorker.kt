package com.example.core.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.MainActivity
import com.example.R
import com.example.data.local.SettingsPreferences
import kotlinx.coroutines.flow.first
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Periodic WorkManager job subject to Android background execution limits
 * (connected network + battery not low) to check GitHub Releases for newer APKs
 * without duplicate notifications.
 */
class AppUpdateWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val prefs = SettingsPreferences(applicationContext)
        val settings = runCatching { prefs.settingsFlow.first() }.getOrNull()
        if (settings != null && (!settings.autoUpdateEnabled || settings.vaultLocked)) {
            return Result.success()
        }

        val manager = GitHubUpdateManager(applicationContext, prefs)
        return when (val outcome = manager.checkForUpdate(manual = false)) {
            is UpdateCheckOutcome.UpdateAvailable -> {
                if (manager.shouldNotifyUpdate(outcome.update)) {
                    postUpdateNotification(applicationContext, outcome.update)
                    manager.markUpdateNotified(outcome.update)
                }
                Result.success()
            }

            is UpdateCheckOutcome.UpToDate,
            is UpdateCheckOutcome.BlockedOffline -> Result.success()

            is UpdateCheckOutcome.Failed -> Result.retry()
        }
    }

    companion object {
        const val CHANNEL_ID = "openoff_app_updates"
        const val NOTIFICATION_ID = 4209
        const val ACTION_OPEN_APP_UPDATE = "com.example.ACTION_OPEN_APP_UPDATE"

        fun postUpdateNotification(context: Context, update: AvailableAppUpdate) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) return
            }

            ensureChannel(context)
            val launchIntent = Intent(context, MainActivity::class.java).apply {
                action = ACTION_OPEN_APP_UPDATE
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                NOTIFICATION_ID,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            val sizeMb = update.apkSizeBytes / (1024.0 * 1024.0)
            val body = "OPENOFF AI v${update.versionName} (${String.format(Locale.US, "%.1f MB", sizeMb)}) is available on GitHub."
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_update_notification)
                .setContentTitle("Update Available: v${update.versionName}")
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .build()

            runCatching {
                NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
            }
        }

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(NotificationManager::class.java) ?: return
                if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                    val ch = NotificationChannel(
                        CHANNEL_ID,
                        "App Updates",
                        NotificationManager.IMPORTANCE_DEFAULT,
                    ).apply {
                        description = "Notifies once when a newer verified OPENOFF_AI release is available on GitHub."
                    }
                    nm.createNotificationChannel(ch)
                }
            }
        }
    }
}

object AppUpdateScheduler {
    const val PERIODIC_WORK_NAME = "openoff_github_periodic_update_check"

    fun schedulePeriodicChecks(context: Context, enabled: Boolean = true) {
        runCatching {
            val wm = WorkManager.getInstance(context)
            if (!enabled) {
                wm.cancelUniqueWork(PERIODIC_WORK_NAME)
                return
            }
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .setRequiresBatteryNotLow(true)
                .build()

            val request = PeriodicWorkRequestBuilder<AppUpdateWorker>(24L, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()

            wm.enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }
}
