package com.example.core.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.IntentCompat
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.io.File

sealed class InstallHandoffResult {
    data class SubmittedToPackageInstaller(val sessionId: Int) : InstallHandoffResult()
    data class NeedsUnknownSourcesPermission(val settingsIntent: Intent) : InstallHandoffResult()
    data class Rejected(val reason: String) : InstallHandoffResult()
}

sealed class PackageInstallerEvent {
    data class PendingUserConfirmation(val sessionId: Int) : PackageInstallerEvent()
    data class Succeeded(val sessionId: Int) : PackageInstallerEvent()
    data class Cancelled(val sessionId: Int, val message: String) : PackageInstallerEvent()
    data class Failed(val sessionId: Int, val message: String) : PackageInstallerEvent()
}

object UpdateInstallEvents {
    private val _events = MutableSharedFlow<PackageInstallerEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<PackageInstallerEvent> = _events.asSharedFlow()

    internal fun emit(event: PackageInstallerEvent) {
        _events.tryEmit(event)
    }
}

object ApkUpdateInstaller {

    const val ACTION_INSTALL_COMMIT = "com.example.core.update.ACTION_INSTALL_COMMIT"
    const val EXTRA_STAGED_APK_PATH = "extra_staged_apk_path"

    fun canInstallPackages(context: Context): Boolean = runCatching {
        context.packageManager.canRequestPackageInstalls()
    }.getOrDefault(false)

    fun createManageUnknownSourcesIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    /**
     * Hands off a verified APK to Android's official PackageInstaller session API so the
     * system displays the standard update confirmation prompt to the user while preserving
     * all LocalVault models, encrypted Room chats, Keystore keys, and DataStore settings.
     */
    fun installVerifiedApk(
        context: Context,
        verifiedApkFile: File,
    ): InstallHandoffResult {
        if (!verifiedApkFile.exists() || !verifiedApkFile.isFile) {
            return InstallHandoffResult.Rejected("Verified APK file no longer exists on disk.")
        }

        if (!canInstallPackages(context)) {
            return InstallHandoffResult.NeedsUnknownSourcesPermission(
                createManageUnknownSourcesIntent(context),
            )
        }

        return runCatching {
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
                setSize(verifiedApkFile.length())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
                }
            }
            val sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                session.openWrite("localvault_update.apk", 0L, verifiedApkFile.length()).use { out ->
                    verifiedApkFile.inputStream().use { ins ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = ins.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                        }
                    }
                    session.fsync(out)
                }

                val callbackIntent = Intent(context, AppUpdateInstallReceiver::class.java).apply {
                    action = ACTION_INSTALL_COMMIT
                    putExtra(EXTRA_STAGED_APK_PATH, verifiedApkFile.absolutePath)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                val pendingIntent = PendingIntent.getBroadcast(context, sessionId, callbackIntent, flags)
                session.commit(pendingIntent.intentSender)
            }
            InstallHandoffResult.SubmittedToPackageInstaller(sessionId)
        }.getOrElse { err ->
            InstallHandoffResult.Rejected("Failed to launch Android Package Installer: ${err.message ?: err.javaClass.simpleName}")
        }
    }
}

class AppUpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ApkUpdateInstaller.ACTION_INSTALL_COMMIT) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val sessionId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        val statusMsg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        val stagedPath = intent.getStringExtra(ApkUpdateInstaller.EXTRA_STAGED_APK_PATH)

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent = IntentCompat.getParcelableExtra(
                    intent,
                    Intent.EXTRA_INTENT,
                    Intent::class.java,
                )
                if (confirmIntent != null) {
                    confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(confirmIntent) }
                        .onSuccess {
                            UpdateInstallEvents.emit(PackageInstallerEvent.PendingUserConfirmation(sessionId))
                        }
                        .onFailure { e ->
                            UpdateInstallEvents.emit(
                                PackageInstallerEvent.Failed(sessionId, "Unable to open installer prompt: ${e.message}"),
                            )
                        }
                } else {
                    UpdateInstallEvents.emit(
                        PackageInstallerEvent.Failed(sessionId, "System confirmation intent missing."),
                    )
                }
            }

            PackageInstaller.STATUS_SUCCESS -> {
                if (!stagedPath.isNullOrBlank()) {
                    runCatching { File(stagedPath).delete() }
                }
                UpdateInstallEvents.emit(PackageInstallerEvent.Succeeded(sessionId))
            }

            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                UpdateInstallEvents.emit(
                    PackageInstallerEvent.Cancelled(
                        sessionId,
                        statusMsg.ifBlank { "Installation cancelled by user." },
                    ),
                )
            }

            else -> {
                UpdateInstallEvents.emit(
                    PackageInstallerEvent.Failed(
                        sessionId,
                        statusMsg.ifBlank { "Android Package Installer rejected update (status $status)." },
                    ),
                )
            }
        }
    }
}
