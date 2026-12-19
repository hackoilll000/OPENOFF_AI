package com.example.core.watchdog

import android.content.Context
import com.example.domain.model.WatchdogQuarantine
import java.io.File

/**
 * Crash-Loop Canary: writes `loading_lock.flag` before invoking native model_load().
 * If Android LMKD kills the process mid-load, the stale flag is detected on next launch
 * and quarantined automatically so the user can recover with 1-tap Safe Mode Auto-Tune.
 */
class CrashLoopWatchdog(context: Context) {
    private val lockFile = File(context.filesDir, "loading_lock.flag")
    private val quarantineFile = File(context.filesDir, "quarantine_models.tsv")

    fun beginModelLoad(modelId: String, modelName: String) {
        val payload = "$modelId\t${modelName.replace("\t", " ")}\t${System.currentTimeMillis()}"
        runCatching { lockFile.writeText(payload) }
    }

    fun endModelLoadSuccess() {
        runCatching { if (lockFile.exists()) lockFile.delete() }
    }

    /**
     * Call on app launch. Returns newly quarantined model if a stale crash flag was found.
     */
    fun checkAndQuarantineOnLaunch(): WatchdogQuarantine? {
        if (!lockFile.exists()) return null
        val content = runCatching { lockFile.readText().trim() }.getOrDefault("")
        runCatching { lockFile.delete() }
        if (content.isBlank()) return null

        val parts = content.split("\t")
        val modelId = parts.getOrNull(0) ?: return null
        val modelName = parts.getOrNull(1) ?: modelId
        val ts = parts.getOrNull(2)?.toLongOrNull() ?: System.currentTimeMillis()
        val entry = WatchdogQuarantine(
            modelId = modelId,
            modelName = modelName,
            failedAtEpochMs = ts,
            reason = "Previous load terminated abruptly (likely Android LMKD OOM kill). Safe Mode recommended.",
        )
        runCatching {
            quarantineFile.appendText("${entry.modelId}\t${entry.modelName}\t${entry.failedAtEpochMs}\t${entry.reason}\n")
        }
        return entry
    }

    fun getQuarantinedModelIds(): Set<String> {
        if (!quarantineFile.exists()) return emptySet()
        return runCatching {
            quarantineFile.readLines()
                .mapNotNull { it.split("\t").firstOrNull()?.takeIf(String::isNotBlank) }
                .toSet()
        }.getOrDefault(emptySet())
    }

    fun clearQuarantine(modelId: String? = null) {
        if (modelId == null) {
            runCatching { if (quarantineFile.exists()) quarantineFile.delete() }
            return
        }
        if (!quarantineFile.exists()) return
        runCatching {
            val remaining = quarantineFile.readLines().filterNot { it.startsWith("$modelId\t") }
            if (remaining.isEmpty()) quarantineFile.delete() else quarantineFile.writeText(remaining.joinToString("\n") + "\n")
        }
    }
}
