package com.example.data.download

import android.content.Context
import android.os.StatFs
import com.example.data.hub.GgufHeaderParser
import com.example.data.hub.HubModelFile
import com.example.domain.model.GgufMetadata
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale

enum class DownloadStatus {
    QUEUED,
    CONNECTING,
    DOWNLOADING,
    PAUSED,
    VERIFYING,
    COMPLETED,
    FAILED,
    CANCELLED,
}

data class DownloadTaskState(
    val id: String,
    val repoId: String,
    val fileName: String,
    val quantLabel: String,
    val downloadUrl: String,
    val expectedSizeBytes: Long,
    val expectedSha256: String?,
    val downloadedBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long = -1L,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val errorMessage: String? = null,
    val localPath: String? = null,
    val file: HubModelFile? = null,
) {
    val progress: Float
        get() = if (expectedSizeBytes > 0L) {
            (downloadedBytes.toFloat() / expectedSizeBytes.toFloat()).coerceIn(0f, 1f)
        } else 0f

    val isActive: Boolean
        get() = status == DownloadStatus.QUEUED ||
            status == DownloadStatus.CONNECTING ||
            status == DownloadStatus.DOWNLOADING ||
            status == DownloadStatus.VERIFYING
}

/**
 * Bulletproof HTTP Range resumable downloader with:
 * - Immediate CONNECTING animation state before the first byte arrives
 * - Automatic Content-Range / Content-Length discovery when repo tree size is 0
 * - Auto-retry from byte 0 on HTTP 416 (stale .part file)
 * - 1.2x free-storage headroom check (safely wrapped)
 * - `.part` temp file resume across pauses / network drops
 * - SHA-256 verification against Hugging Face LFS OID
 * - Atomic rename into app-private `filesDir/models/`
 */
class ModelDownloadManager(
    private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val tokenProvider: () -> String? = { null },
    private val onCompleted: suspend (DownloadTaskState, File, GgufMetadata?) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val modelsDir: File = runCatching {
        File(context.filesDir, "models").apply { mkdirs() }
    }.getOrElse {
        File(context.cacheDir, "models").apply { mkdirs() }
    }

    private val _tasks = MutableStateFlow<Map<String, DownloadTaskState>>(emptyMap())
    val tasks: StateFlow<Map<String, DownloadTaskState>> = _tasks.asStateFlow()

    private val activeJobs = mutableMapOf<String, Job>()

    init {
        DownloadActionBridge.onPause = { taskId ->
            if (taskId != null) {
                pause(taskId)
            } else {
                activeJobs.keys.toList().forEach { pause(it) }
            }
        }
        DownloadActionBridge.onCancel = { taskId ->
            if (taskId != null) {
                cancel(taskId)
            } else {
                activeJobs.keys.toList().forEach { cancel(it) }
            }
        }
    }

    fun startOrResume(file: HubModelFile) {
        val id = "${file.repoId}::${file.fileName}"
        if (activeJobs[id]?.isActive == true) return

        val safeName = sanitizeFileName("${file.repoId.replace('/', '_')}__${file.fileName}")
        val partFile = File(modelsDir, "$safeName.part")
        val existingBytes = if (partFile.exists()) partFile.length() else 0L

        val initial = DownloadTaskState(
            id = id,
            repoId = file.repoId,
            fileName = file.fileName,
            quantLabel = file.quantLabel,
            downloadUrl = file.downloadUrl,
            expectedSizeBytes = file.sizeBytes,
            expectedSha256 = file.sha256Oid,
            downloadedBytes = existingBytes,
            status = DownloadStatus.CONNECTING,
            errorMessage = null,
            file = file,
        )
        _tasks.update { it + (id to initial) }

        val job = scope.launch {
            executeDownload(id, safeName, file, allowRangeRetry = true)
        }
        activeJobs[id] = job
    }

    fun retry(id: String) {
        val task = _tasks.value[id] ?: return
        val source = task.file ?: HubModelFile(
            repoId = task.repoId,
            path = task.fileName,
            fileName = task.fileName,
            sizeBytes = task.expectedSizeBytes,
            sha256Oid = task.expectedSha256,
            quantLabel = task.quantLabel,
            downloadUrl = task.downloadUrl,
        )
        startOrResume(source)
    }

    fun pause(id: String) {
        activeJobs[id]?.cancel()
        activeJobs.remove(id)
        _tasks.update { map ->
            val current = map[id] ?: return@update map
            map + (id to current.copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0L, etaSeconds = -1L))
        }
        maybeStopService()
    }

    fun dismiss(id: String) {
        if (activeJobs[id]?.isActive == true) return
        _tasks.update { it - id }
    }

    fun cancel(id: String) {
        activeJobs[id]?.cancel()
        activeJobs.remove(id)
        val task = _tasks.value[id]
        if (task != null) {
            val safeName = sanitizeFileName("${task.repoId.replace('/', '_')}__${task.fileName}")
            runCatching { File(modelsDir, "$safeName.part").delete() }
        }
        _tasks.update { it - id }
        maybeStopService()
    }

    private suspend fun executeDownload(
        id: String,
        safeName: String,
        file: HubModelFile,
        allowRangeRetry: Boolean,
    ) {
        val finalFile = File(modelsDir, safeName)
        val partFile = File(modelsDir, "$safeName.part")

        try {
            if (!modelsDir.exists()) modelsDir.mkdirs()

            // Check 1.2x storage headroom before downloading.
            val availableBytes = runCatching { StatFs(modelsDir.path).availableBytes }.getOrNull()
            val needed = ((file.sizeBytes - partFile.length()).coerceAtLeast(0L) * 1.2).toLong()
            if (availableBytes != null && file.sizeBytes > 0L && availableBytes < needed) {
                throw IllegalStateException(
                    "Not enough storage. Need ~${needed / (1024 * 1024)} MB free (${availableBytes / (1024 * 1024)} MB available).",
                )
            }

            val resumeFrom = if (partFile.exists() && partFile.length() > 0L) partFile.length() else 0L
            val reqBuilder = Request.Builder()
                .url(file.downloadUrl)
                .header("Accept-Encoding", "identity")
                .header("User-Agent", "LocalVault/1.0 (Android; Offline AI Runner)")
            if (resumeFrom > 0L) {
                reqBuilder.header("Range", "bytes=$resumeFrom-")
            }
            tokenProvider()?.trim()?.takeIf { it.isNotEmpty() }?.let {
                reqBuilder.header("Authorization", "Bearer $it")
            }

            ModelDownloadService.update(
                context = context,
                title = "Downloading ${file.fileName}",
                detail = "Connecting to Hugging Face…",
                progress = -1,
                taskId = id,
            )

            okHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.code == 416 && allowRangeRetry) {
                    runCatching { partFile.delete() }
                    executeDownload(id, safeName, file, allowRangeRetry = false)
                    return
                }
                if (resp.code == 401 || resp.code == 403) {
                    throw IllegalStateException(
                        "Gated or private model (HTTP ${resp.code}). Add your free Hugging Face token in Monitor → Hugging Face Token.",
                    )
                }
                if (resp.code == 404) {
                    throw IllegalStateException("File not found on Hugging Face (HTTP 404). Try refreshing the repo list.")
                }
                if (!resp.isSuccessful && resp.code != 206) {
                    throw IllegalStateException("Server error HTTP ${resp.code}: ${resp.message.ifBlank { "Unable to download" }}")
                }

                val isResumed = resp.code == 206 && resumeFrom > 0L
                val body = resp.body ?: throw IllegalStateException("Empty response body from server")
                val contentRangeTotal = resp.header("Content-Range")
                    ?.substringAfter('/', "")
                    ?.toLongOrNull()
                    ?.takeIf { it > 0L }
                val contentLen = body.contentLength()
                val totalExpected = when {
                    contentRangeTotal != null -> contentRangeTotal
                    file.sizeBytes > 0L -> file.sizeBytes
                    contentLen > 0L -> if (isResumed) resumeFrom + contentLen else contentLen
                    else -> 0L
                }

                var totalRead = if (isResumed) resumeFrom else 0L
                val startMs = System.currentTimeMillis()
                var lastUiTickMs = startMs
                var lastNotifTickMs = startMs
                var firstChunkEmitted = false
                var bytesSinceTick = 0L

                // Transition immediately to DOWNLOADING so UI shows live size & progress bar.
                _tasks.update { map ->
                    val cur = map[id] ?: return@update map
                    map + (id to cur.copy(
                        expectedSizeBytes = totalExpected,
                        downloadedBytes = totalRead,
                        status = DownloadStatus.DOWNLOADING,
                        errorMessage = null,
                    ))
                }

                FileOutputStream(partFile, isResumed).use { out ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            if (!currentCoroutineContext().isActive) {
                                throw CancellationException("Download paused or cancelled")
                            }
                            val read = input.read(buffer)
                            if (read == -1) break
                            out.write(buffer, 0, read)
                            totalRead += read
                            bytesSinceTick += read

                            val now = System.currentTimeMillis()
                            val uiElapsed = now - lastUiTickMs
                            if (!firstChunkEmitted || uiElapsed >= 180L) {
                                firstChunkEmitted = true
                                val speed = if (uiElapsed > 0L) (bytesSinceTick * 1000L) / uiElapsed else bytesSinceTick
                                val remaining = (totalExpected - totalRead).coerceAtLeast(0L)
                                val eta = if (speed > 0L && totalExpected > 0L) remaining / speed else -1L
                                _tasks.update { map ->
                                    val cur = map[id] ?: return@update map
                                    map + (id to cur.copy(
                                        expectedSizeBytes = totalExpected,
                                        downloadedBytes = totalRead,
                                        speedBytesPerSec = speed,
                                        etaSeconds = eta,
                                        status = DownloadStatus.DOWNLOADING,
                                    ))
                                }
                                lastUiTickMs = now
                                bytesSinceTick = 0L

                                if (now - lastNotifTickMs >= 600L) {
                                    lastNotifTickMs = now
                                    val pct = if (totalExpected > 0L) ((totalRead * 100) / totalExpected).toInt().coerceIn(0, 100) else -1
                                    ModelDownloadService.update(
                                        context = context,
                                        title = file.fileName,
                                        detail = if (pct >= 0) {
                                            String.format(Locale.US, "%.1f MB/s · %d%%", speed / (1024.0 * 1024.0), pct)
                                        } else {
                                            String.format(Locale.US, "%.1f MB downloaded", totalRead / (1024.0 * 1024.0))
                                        },
                                        progress = pct,
                                        taskId = id,
                                    )
                                }
                            }
                        }
                    }
                    runCatching { out.fd.sync() }
                }
            }

            if (!partFile.exists() || partFile.length() == 0L) {
                throw IllegalStateException("Downloaded file is empty. Please retry.")
            }

            // Validate downloaded byte count against Hugging Face Content-Length to catch truncated files.
            val expectedBytes = file.sizeBytes.takeIf { it > 0L } ?: 0L
            if (expectedBytes > 0L && partFile.length() < (expectedBytes * 0.99).toLong()) {
                val gotMb = partFile.length() / (1024L * 1024L)
                val wantMb = expectedBytes / (1024L * 1024L)
                throw IllegalStateException(
                    "Incomplete download ($gotMb MB of $wantMb MB). Tap Retry to resume safely from where it stopped.",
                )
            }

            // Verify SHA-256 checksum if Hugging Face LFS OID was provided.
            _tasks.update { map ->
                val cur = map[id] ?: return@update map
                map + (id to cur.copy(
                    downloadedBytes = partFile.length(),
                    status = DownloadStatus.VERIFYING,
                    speedBytesPerSec = 0L,
                    etaSeconds = 0L,
                ))
            }
            val expectedHash = file.sha256Oid?.lowercase(Locale.US)?.removePrefix("sha256:")
            if (!expectedHash.isNullOrBlank() && expectedHash.length == 64) {
                val actual = computeSha256(partFile)
                if (!actual.equals(expectedHash, ignoreCase = true)) {
                    runCatching { partFile.delete() }
                    throw IllegalStateException("SHA-256 integrity check failed. File removed for safety — please retry.")
                }
            }

            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }

            if (finalFile.name.endsWith(".gguf", ignoreCase = true) &&
                !com.example.core.nativebridge.LlamaEngine.verifyGgufMagic(finalFile)
            ) {
                runCatching { finalFile.delete() }
                throw IllegalStateException("Downloaded file is not a valid GGUF model (missing GGUF header). Please retry.")
            }

            if (finalFile.name.endsWith(".onnx", ignoreCase = true)) {
                runCatching {
                    val scReq = Request.Builder()
                        .url("${file.downloadUrl}.json")
                        .header("User-Agent", "LocalVault/1.3 (Android; Offline AI Runner)")
                        .build()
                    okHttpClient.newCall(scReq).execute().use { scResp ->
                        if (scResp.isSuccessful) {
                            scResp.body?.bytes()?.let { bytes ->
                                File("${finalFile.absolutePath}.json").writeBytes(bytes)
                            }
                        }
                    }
                }
            }

            val parsedMeta = runCatching {
                finalFile.inputStream().use { ins ->
                    val hdr = ByteArray(65536)
                    val len = ins.read(hdr)
                    if (len > 24) GgufHeaderParser.parse(hdr.copyOf(len)) else null
                }
            }.getOrNull()

            val doneState = _tasks.value[id]?.copy(
                downloadedBytes = finalFile.length(),
                expectedSizeBytes = finalFile.length(),
                status = DownloadStatus.COMPLETED,
                localPath = finalFile.absolutePath,
                errorMessage = null,
            )
            if (doneState != null) {
                _tasks.update { it + (id to doneState) }
                onCompleted(doneState, finalFile, parsedMeta)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val friendly = when {
                t.message?.contains("Unable to resolve host", ignoreCase = true) == true ->
                    "No internet connection or DNS blocked. Check Wi-Fi/mobile data and retry."
                t.message?.contains("timeout", ignoreCase = true) == true ->
                    "Connection timed out. Tap Retry to resume where it stopped."
                else -> t.message ?: "Download failed. Tap Retry."
            }
            _tasks.update { map ->
                val cur = map[id] ?: return@update map
                map + (id to cur.copy(
                    status = DownloadStatus.FAILED,
                    speedBytesPerSec = 0L,
                    etaSeconds = -1L,
                    errorMessage = friendly,
                ))
            }
        } finally {
            activeJobs.remove(id)
            maybeStopService()
        }
    }

    private fun maybeStopService() {
        val anyRunning = _tasks.value.values.any {
            it.status == DownloadStatus.CONNECTING ||
                it.status == DownloadStatus.DOWNLOADING ||
                it.status == DownloadStatus.VERIFYING
        }
        if (!anyRunning) ModelDownloadService.stop(context)
    }

    private fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { ins ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val read = ins.read(buf)
                if (read == -1) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sanitizeFileName(raw: String): String =
        raw.replace(Regex("[^a-zA-Z0-9._-]"), "_")
}
