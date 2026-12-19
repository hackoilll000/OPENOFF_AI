package com.example.core.diagnostics

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 100% offline, zero-telemetry local diagnostic logger stored strictly inside app-private storage
 * (`filesDir/localvault_diagnostics.log`). Never transmits anything off the device.
 */
object LocalDiagnosticLogger {
    private const val LOG_FILE_NAME = "localvault_diagnostics.log"
    private const val MAX_LOG_BYTES = 16 * 1024 // 16 KB rolling cap

    private val lock = Any()

    private fun logFile(context: Context): File = File(context.filesDir, LOG_FILE_NAME)

    private fun timestamp(): String =
        runCatching {
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
        }.getOrDefault("unknown-time")

    fun buildDeviceHeader(context: Context): String {
        val abis = runCatching {
            Build.SUPPORTED_ABIS?.joinToString(", ").orEmpty().ifBlank { "unknown" }
        }.getOrDefault("unknown")
        val model = runCatching { "${Build.MANUFACTURER} ${Build.MODEL}" }.getOrDefault("unknown")
        val sdk = runCatching { Build.VERSION.SDK_INT }.getOrDefault(-1)
        val memInfo = runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
        }.getOrNull()
        val totalMb = (memInfo?.totalMem ?: 0L) / (1024L * 1024L)
        val availMb = (memInfo?.availMem ?: 0L) / (1024L * 1024L)
        return "Device=$model | SDK=$sdk | ABIs=[$abis] | RAM=${availMb}MB free / ${totalMb}MB total"
    }

    fun logEvent(
        context: Context,
        tag: String,
        message: String,
        modelFile: String? = null,
        nCtx: Int? = null,
        threads: Int? = null,
        backend: String? = null,
        throwable: Throwable? = null,
    ) {
        val entry = buildString {
            append("[${timestamp()}] [$tag] ")
            if (!modelFile.isNullOrBlank()) append("model=$modelFile ")
            if (nCtx != null) append("n_ctx=$nCtx ")
            if (threads != null) append("threads=$threads ")
            if (!backend.isNullOrBlank()) append("backend=$backend ")
            append(message)
            appendLine()
            appendLine("  ${buildDeviceHeader(context)}")
            if (throwable != null) {
                appendLine("  Exception: ${throwable.javaClass.name}: ${throwable.message}")
                appendLine(throwable.stackTraceToString().prependIndent("    "))
            }
        }
        appendRaw(context, entry)
    }

    fun logRaw(context: Context, tag: String, body: String) {
        val entry = "[${timestamp()}] [$tag] ${buildDeviceHeader(context)}\n$body\n"
        appendRaw(context, entry)
    }

    private fun appendRaw(context: Context, text: String) {
        synchronized(lock) {
            runCatching {
                val file = logFile(context)
                val existing = if (file.exists()) file.readText() else ""
                val combined = existing + text
                val trimmed = if (combined.length > MAX_LOG_BYTES) {
                    "...(older entries truncated)...\n" + combined.takeLast(MAX_LOG_BYTES)
                } else {
                    combined
                }
                file.writeText(trimmed)
            }
        }
    }

    fun readLog(context: Context): String = synchronized(lock) {
        runCatching {
            val file = logFile(context)
            val header = buildDeviceHeader(context)
            if (!file.exists() || file.length() == 0L) {
                "$header\n\nNo diagnostic events recorded yet."
            } else {
                "$header\n\n${file.readText()}"
            }
        }.getOrDefault("Unable to read local diagnostic log.")
    }

    fun clearLog(context: Context) = synchronized(lock) {
        runCatching { logFile(context).delete() }
    }
}
