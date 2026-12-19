package com.example

import android.app.Application
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * LocalVault application class with a strictly offline local crash-log recorder.
 * Zero analytics, zero crash-reporting SDKs, zero network transmission.
 */
class LocalVaultApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                val report = buildString {
                    appendLine("LocalVault Offline Crash Report")
                    appendLine("Time: $timestamp")
                    appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (SDK ${Build.VERSION.SDK_INT})")
                    appendLine("ABIs: ${Build.SUPPORTED_ABIS.joinToString(", ")}")
                    appendLine("Thread: ${thread.name}")
                    appendLine()
                    appendLine("${throwable.javaClass.name}: ${throwable.message}")
                    appendLine(throwable.stackTraceToString())
                }
                File(filesDir, CRASH_LOG_FILE).writeText(report.take(12_000))
            }
            previousHandler?.uncaughtException(thread, throwable)
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        com.example.core.hardware.MemoryPolicyManager.onTrimMemory(level)
    }

    companion object {
        const val CRASH_LOG_FILE = "last_crash.txt"
    }
}
