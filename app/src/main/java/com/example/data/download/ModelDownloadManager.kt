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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicLongArray
import kotlin.random.Random

data class CompanionRepairResult(
    val repairedCount: Int,
    val failedNames: List<String>,
)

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
    val parallelStreams: Int = 1,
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

internal data class ChunkRange(
    val start: Long,
    val end: Long,
    var downloaded: Long = 0L,
) {
    val totalLength: Long get() = (end - start + 1L).coerceAtLeast(0L)
    val isComplete: Boolean get() = downloaded >= totalLength
}

internal data class ChunkManifest(
    val totalBytes: Long,
    val chunks: List<ChunkRange>,
) {
    fun toJsonString(): String {
        val arr = JSONArray()
        chunks.forEach { c ->
            arr.put(
                JSONObject().apply {
                    put("start", c.start)
                    put("end", c.end)
                    put("done", c.downloaded)
                },
            )
        }
        return JSONObject().apply {
            put("totalBytes", totalBytes)
            put("chunks", arr)
        }.toString()
    }

    companion object {
        fun fromJsonString(raw: String): ChunkManifest? = runCatching {
            val root = JSONObject(raw)
            val total = root.optLong("totalBytes", 0L)
            if (total <= 0L) return null
            val arr = root.optJSONArray("chunks") ?: return null
            val list = ArrayList<ChunkRange>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val s = obj.getLong("start")
                val e = obj.getLong("end")
                val d = obj.optLong("done", 0L).coerceIn(0L, (e - s + 1L).coerceAtLeast(0L))
                list.add(ChunkRange(s, e, d))
            }
            if (list.isEmpty()) null else ChunkManifest(total, list)
        }.getOrNull()
    }
}

/**
 * High-speed resumable HTTP Range downloader with:
 * - Parallel multi-stream HTTP Range downloading (up to 4 concurrent chunk streams via RandomAccessFile)
 * - Per-chunk checkpoint manifest (`$safeName.chunks`) for exact pause/resume & retry recovery
 * - Automatic single-stream fallback when origin ignores `Range`
 * - 256 KB buffered transfers + transient error retries with exponential backoff
 * - Correct `.onnx.json`, `tokens.txt`, and `config.json` sibling downloads (preserving URL queries)
 * - 1.2x storage headroom verification & SHA-256 integrity validation
 */
class ModelDownloadManager(
    private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val tokenProvider: () -> String? = { null },
    private val parallelThresholdBytes: Long = DEFAULT_PARALLEL_THRESHOLD_BYTES,
    private val maxParallelStreams: Int = DEFAULT_MAX_PARALLEL_STREAMS,
    private val companionTreeProvider: (suspend (repoId: String, primaryFile: HubModelFile, bundleDirName: String) -> List<HubModelFile>)? = null,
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

    fun bundleDirNameFor(file: HubModelFile): String {
        val explicit = file.targetBundleDirName?.trim()?.takeIf { it.isNotBlank() }
        if (explicit != null) return sanitizeFileName(explicit)

        val repoSafe = sanitizeFileName(file.repoId.replace('/', '_')).ifBlank { "model" }
        val normalizedPath = file.path.trim().trimStart('/').replace('\\', '/')
        val parentDir = if ('/' in normalizedPath) normalizedPath.substringBeforeLast('/') else ""
        if (parentDir.isBlank()) return repoSafe

        val firstSeg = parentDir.substringBefore('/').lowercase(Locale.US)
        return if (firstSeg in COMPONENT_SUBDIRS) {
            repoSafe
        } else {
            "${repoSafe}__${sanitizeFileName(parentDir.replace('/', '_'))}"
        }
    }

    fun bundleDirFor(file: HubModelFile): File =
        File(modelsDir, bundleDirNameFor(file)).apply { mkdirs() }

    fun targetFileFor(file: HubModelFile): File {
        val bundleDir = bundleDirFor(file)
        val rawRel = file.targetRelativePath?.takeIf { it.isNotBlank() } ?: file.fileName
        val safeSegments = rawRel.replace('\\', '/')
            .split('/')
            .map { sanitizeFileName(it) }
            .filter { it.isNotBlank() && it != "." && it != ".." }
        if (safeSegments.isEmpty()) return File(bundleDir, sanitizeFileName(file.fileName))
        var cur = bundleDir
        for (i in 0 until safeSegments.size - 1) {
            cur = File(cur, safeSegments[i])
        }
        return File(cur, safeSegments.last())
    }

    fun partFileFor(file: HubModelFile): File {
        val target = targetFileFor(file)
        return File(target.parentFile ?: modelsDir, "${target.name}.part")
    }

    fun chunksFileFor(file: HubModelFile): File {
        val target = targetFileFor(file)
        return File(target.parentFile ?: modelsDir, "${target.name}.chunks")
    }

    private fun taskIdFor(file: HubModelFile): String {
        return if (file.isCompanion) {
            val key = file.targetRelativePath?.takeIf { it.isNotBlank() }
                ?: file.path.takeIf { it.isNotBlank() }
                ?: file.fileName
            "${file.repoId}::companion::$key"
        } else {
            "${file.repoId}::${file.fileName}"
        }
    }

    fun startOrResume(file: HubModelFile) {
        val id = taskIdFor(file)
        if (activeJobs[id]?.isActive == true) return

        val finalFile = targetFileFor(file)
        val partFile = partFileFor(file)
        val chunksFile = chunksFileFor(file)
        finalFile.parentFile?.mkdirs()

        val existingManifest = if (chunksFile.exists()) {
            runCatching { ChunkManifest.fromJsonString(chunksFile.readText()) }.getOrNull()
        } else null
        val existingBytes = existingManifest?.chunks?.sumOf { it.downloaded }
            ?: if (partFile.exists()) partFile.length() else 0L

        val initial = DownloadTaskState(
            id = id,
            repoId = file.repoId,
            fileName = file.fileName,
            quantLabel = file.quantLabel,
            downloadUrl = file.downloadUrl,
            expectedSizeBytes = existingManifest?.totalBytes ?: file.sizeBytes,
            expectedSha256 = file.sha256Oid,
            downloadedBytes = existingBytes,
            status = DownloadStatus.CONNECTING,
            errorMessage = null,
            file = file,
            parallelStreams = existingManifest?.chunks?.size ?: 1,
        )
        _tasks.update { it + (id to initial) }

        val job = scope.launch {
            executeDownload(id, file, finalFile, partFile, chunksFile)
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
            val f = task.file
            if (f != null) {
                runCatching { partFileFor(f).delete() }
                runCatching { chunksFileFor(f).delete() }
            }
            val legacySafe = sanitizeFileName("${task.repoId.replace('/', '_')}__${task.fileName}")
            runCatching { File(modelsDir, "$legacySafe.part").delete() }
            runCatching { File(modelsDir, "$legacySafe.chunks").delete() }
        }
        _tasks.update { it - id }
        maybeStopService()
    }

    private suspend fun executeDownload(
        id: String,
        file: HubModelFile,
        finalFile: File,
        partFile: File,
        chunksFile: File,
    ) {
        val safeName = finalFile.name

        try {
            if (!modelsDir.exists()) modelsDir.mkdirs()
            finalFile.parentFile?.mkdirs()
            partFile.parentFile?.mkdirs()

            ModelDownloadService.update(
                context = context,
                title = "Downloading ${file.fileName}",
                detail = "Connecting to Hugging Face…",
                progress = -1,
                taskId = id,
            )

            val existingManifest = if (chunksFile.exists() && partFile.exists()) {
                runCatching { ChunkManifest.fromJsonString(chunksFile.readText()) }.getOrNull()
                    ?.takeIf { partFile.length() == it.totalBytes }
            } else null

            if (existingManifest != null) {
                downloadWithParallelRanges(id, file, partFile, chunksFile, existingManifest)
            } else {
                val hasSequentialPart = partFile.exists() && partFile.length() > 0L
                val probe = if (!hasSequentialPart) probeRangeSupport(file) else null
                val totalExpected = probe?.totalBytes?.takeIf { it > 0L } ?: file.sizeBytes

                // Check 1.2x storage headroom before pre-allocating or downloading
                checkStorageHeadroom(
                    alreadyAllocated = if (hasSequentialPart) partFile.length() else 0L,
                    expectedTotal = totalExpected,
                )

                if (!hasSequentialPart &&
                    probe != null &&
                    probe.supportsRanges &&
                    totalExpected >= parallelThresholdBytes &&
                    maxParallelStreams > 1
                ) {
                    val streamCount = computeOptimalStreams(totalExpected, maxParallelStreams)
                    val manifest = createManifest(totalExpected, streamCount)
                    _tasks.update { map ->
                        val cur = map[id] ?: return@update map
                        map + (id to cur.copy(parallelStreams = streamCount))
                    }
                    RandomAccessFile(partFile, "rw").use { raf ->
                        raf.setLength(totalExpected)
                    }
                    chunksFile.writeText(manifest.toJsonString())
                    downloadWithParallelRanges(id, file, partFile, chunksFile, manifest)
                } else {
                    downloadSingleStreamWithRetry(id, safeName, file, partFile, allowRangeRetry = true)
                }
            }

            if (!partFile.exists() || partFile.length() == 0L) {
                throw IllegalStateException("Downloaded file is empty. Please retry.")
            }

            val expectedBytes = file.sizeBytes.takeIf { it > 0L } ?: 0L
            if (expectedBytes > 0L && partFile.length() < (expectedBytes * 0.99).toLong()) {
                val gotMb = partFile.length() / (1024L * 1024L)
                val wantMb = expectedBytes / (1024L * 1024L)
                throw IllegalStateException(
                    "Incomplete download ($gotMb MB of $wantMb MB). Tap Retry to resume safely from where it stopped.",
                )
            }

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
                    runCatching { chunksFile.delete() }
                    throw IllegalStateException("SHA-256 integrity check failed. File removed for safety — please retry.")
                }
            }

            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }
            runCatching { chunksFile.delete() }

            if (finalFile.name.endsWith(".gguf", ignoreCase = true) &&
                !com.example.core.nativebridge.LlamaEngine.verifyGgufMagic(finalFile)
            ) {
                runCatching { finalFile.delete() }
                throw IllegalStateException("Downloaded file is not a valid GGUF model (missing GGUF header). Please retry.")
            }

            downloadUniversalCompanions(file, finalFile)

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

    private data class ProbeResult(
        val totalBytes: Long,
        val supportsRanges: Boolean,
    )

    private fun probeRangeSupport(file: HubModelFile): ProbeResult? {
        val req = buildRequest(file.downloadUrl)
            .header("Range", "bytes=0-0")
            .build()
        return runCatching {
            okHttpClient.newCall(req).execute().use { resp ->
                when (resp.code) {
                    401, 403 -> throw IllegalStateException(
                        "Gated or private model (HTTP ${resp.code}). Add your free Hugging Face token in Monitor → Hugging Face Token.",
                    )
                    404 -> throw IllegalStateException(
                        "File not found on Hugging Face (HTTP 404). Try refreshing the repo list.",
                    )
                }
                val acceptRanges = resp.header("Accept-Ranges")?.contains("bytes", ignoreCase = true) == true
                val contentRangeTotal = resp.header("Content-Range")
                    ?.substringAfter('/', "")
                    ?.toLongOrNull()
                    ?.takeIf { it > 0L }
                val len = contentRangeTotal ?: resp.body?.contentLength()?.takeIf { it > 0L } ?: file.sizeBytes
                ProbeResult(
                    totalBytes = len,
                    supportsRanges = resp.code == 206 || acceptRanges,
                )
            }
        }.getOrElse { err ->
            if (err is IllegalStateException) throw err
            null
        }
    }

    private suspend fun downloadWithParallelRanges(
        id: String,
        file: HubModelFile,
        partFile: File,
        chunksFile: File,
        manifest: ChunkManifest,
    ) = coroutineScope {
        val totalExpected = manifest.totalBytes
        val chunks = manifest.chunks
        val chunkDone = AtomicLongArray(chunks.size)
        var initialSum = 0L
        chunks.forEachIndexed { idx, c ->
            chunkDone.set(idx, c.downloaded)
            initialSum += c.downloaded
        }
        val totalAtomic = AtomicLong(initialSum)

        _tasks.update { map ->
            val cur = map[id] ?: return@update map
            map + (id to cur.copy(
                expectedSizeBytes = totalExpected,
                downloadedBytes = initialSum,
                status = DownloadStatus.DOWNLOADING,
                parallelStreams = chunks.size,
                errorMessage = null,
            ))
        }

        val manifestWriteLock = Any()
        fun persistManifest() {
            synchronized(manifestWriteLock) {
                chunks.forEachIndexed { idx, c -> c.downloaded = chunkDone.get(idx) }
                runCatching { chunksFile.writeText(manifest.toJsonString()) }
            }
        }

        val tickerJob = launch {
            var lastTickMs = System.currentTimeMillis()
            var lastBytes = totalAtomic.get()
            var lastNotifMs = lastTickMs
            var persistCounter = 0
            while (isActive) {
                delay(180L)
                val now = System.currentTimeMillis()
                val elapsed = (now - lastTickMs).coerceAtLeast(1L)
                val currentBytes = totalAtomic.get().coerceAtMost(totalExpected)
                val delta = (currentBytes - lastBytes).coerceAtLeast(0L)
                val speed = (delta * 1000L) / elapsed
                val remaining = (totalExpected - currentBytes).coerceAtLeast(0L)
                val eta = if (speed > 0L) remaining / speed else -1L
                lastTickMs = now
                lastBytes = currentBytes

                _tasks.update { map ->
                    val cur = map[id] ?: return@update map
                    map + (id to cur.copy(
                        expectedSizeBytes = totalExpected,
                        downloadedBytes = currentBytes,
                        speedBytesPerSec = speed,
                        etaSeconds = eta,
                        status = DownloadStatus.DOWNLOADING,
                        parallelStreams = chunks.size,
                    ))
                }

                persistCounter++
                if (persistCounter % 4 == 0) {
                    persistManifest()
                }
                if (now - lastNotifMs >= 600L) {
                    lastNotifMs = now
                    val pct = ((currentBytes * 100) / totalExpected.coerceAtLeast(1L)).toInt().coerceIn(0, 100)
                    ModelDownloadService.update(
                        context = context,
                        title = file.fileName,
                        detail = String.format(
                            Locale.US,
                            "%.1f MB/s (%dx) · %d%%",
                            speed / (1024.0 * 1024.0),
                            chunks.size,
                            pct,
                        ),
                        progress = pct,
                        taskId = id,
                    )
                }
            }
        }

        try {
            val deferreds = chunks.mapIndexed { idx, chunk ->
                async(Dispatchers.IO) {
                    if (chunkDone.get(idx) >= chunk.totalLength) return@async
                    var attempts = 0
                    var lastErr: Throwable? = null
                    while (attempts < MAX_RETRIES) {
                        if (!currentCoroutineContext().isActive) throw CancellationException("Paused or cancelled")
                        val alreadyDone = chunkDone.get(idx)
                        if (alreadyDone >= chunk.totalLength) break
                        val reqStart = chunk.start + alreadyDone
                        val reqEnd = chunk.end
                        val expectedSlice = reqEnd - reqStart + 1L
                        try {
                            val req = buildRequest(file.downloadUrl)
                                .header("Range", "bytes=$reqStart-$reqEnd")
                                .build()
                            okHttpClient.newCall(req).execute().use { resp ->
                                if (resp.code == 401 || resp.code == 403) {
                                    throw IllegalStateException(
                                        "Gated or private model (HTTP ${resp.code}). Add your free Hugging Face token in Monitor → Hugging Face Token.",
                                    )
                                }
                                if (resp.code == 404) {
                                    if (file.isCompanion) {
                                        partFile.writeText("{}")
                                        return@async
                                    }
                                    throw IllegalStateException("File not found on Hugging Face (HTTP 404).")
                                }
                                if (resp.code == 200 && chunks.size > 1) {
                                    throw RangeIgnoredException()
                                }
                                if (!resp.isSuccessful && resp.code != 206) {
                                    throw IOException("HTTP ${resp.code}: ${resp.message}")
                                }
                                val body = resp.body ?: throw IOException("Empty chunk body")
                                RandomAccessFile(partFile, "rw").use { raf ->
                                    raf.seek(reqStart)
                                    body.byteStream().use { ins ->
                                        val buf = ByteArray(STREAM_BUFFER_BYTES)
                                        var writtenThisAttempt = 0L
                                        while (writtenThisAttempt < expectedSlice) {
                                            if (!currentCoroutineContext().isActive) {
                                                throw CancellationException("Download paused or cancelled")
                                            }
                                            val toRead = minOf(buf.size.toLong(), expectedSlice - writtenThisAttempt).toInt()
                                            val read = ins.read(buf, 0, toRead)
                                            if (read == -1) break
                                            raf.write(buf, 0, read)
                                            writtenThisAttempt += read
                                            chunkDone.addAndGet(idx, read.toLong())
                                            totalAtomic.addAndGet(read.toLong())
                                        }
                                    }
                                    runCatching { raf.fd.sync() }
                                }
                            }
                            if (chunkDone.get(idx) >= chunk.totalLength) {
                                lastErr = null
                                break
                            }
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (rie: RangeIgnoredException) {
                            throw rie
                        } catch (ise: IllegalStateException) {
                            throw ise
                        } catch (t: Throwable) {
                            lastErr = t
                            attempts++
                            if (attempts < MAX_RETRIES) delay(computeBackoffMs(attempts))
                        }
                    }
                    val err = lastErr
                    if (chunkDone.get(idx) < chunk.totalLength && err != null) {
                        throw err
                    }
                }
            }
            deferreds.awaitAll()
        } catch (ce: CancellationException) {
            persistManifest()
            throw ce
        } catch (_: RangeIgnoredException) {
            tickerJob.cancel()
            runCatching { chunksFile.delete() }
            runCatching { partFile.delete() }
            downloadSingleStreamWithRetry(id, partFile.nameWithoutExtension, file, partFile, allowRangeRetry = false)
            return@coroutineScope
        } finally {
            tickerJob.cancel()
            persistManifest()
        }
    }

    private class RangeIgnoredException : IOException("Origin returned 200 OK instead of 206 Partial Content")

    private suspend fun downloadSingleStreamWithRetry(
        id: String,
        safeName: String,
        file: HubModelFile,
        partFile: File,
        allowRangeRetry: Boolean,
    ) {
        var attempt = 0
        var allow416Retry = allowRangeRetry
        while (true) {
            try {
                downloadSingleStreamOnce(id, file, partFile, allow416Retry)
                return
            } catch (ce: CancellationException) {
                throw ce
            } catch (retry416: Range416Exception) {
                allow416Retry = false
                runCatching { partFile.delete() }
            } catch (ise: IllegalStateException) {
                throw ise
            } catch (t: Throwable) {
                attempt++
                if (attempt >= MAX_RETRIES) throw t
                delay(computeBackoffMs(attempt))
            }
        }
    }

    private class Range416Exception : IOException("HTTP 416 Range Not Satisfiable")

    private suspend fun downloadSingleStreamOnce(
        id: String,
        file: HubModelFile,
        partFile: File,
        allowRangeRetry: Boolean,
    ) {
        val resumeFrom = if (partFile.exists() && partFile.length() > 0L) partFile.length() else 0L
        val reqBuilder = buildRequest(file.downloadUrl)
        if (resumeFrom > 0L) {
            reqBuilder.header("Range", "bytes=$resumeFrom-")
        }

        okHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (resp.code == 416 && allowRangeRetry) {
                throw Range416Exception()
            }
            if (resp.code == 401 || resp.code == 403) {
                throw IllegalStateException(
                    "Gated or private model (HTTP ${resp.code}). Add your free Hugging Face token in Monitor → Hugging Face Token.",
                )
            }
            if (resp.code == 404) {
                if (file.isCompanion) {
                    partFile.writeText("{}")
                    return
                }
                throw IllegalStateException("File not found on Hugging Face (HTTP 404). Try refreshing the repo list.")
            }
            if (!resp.isSuccessful && resp.code != 206) {
                throw IOException("Server error HTTP ${resp.code}: ${resp.message.ifBlank { "Unable to download" }}")
            }

            val isResumed = resp.code == 206 && resumeFrom > 0L
            val body = resp.body ?: throw IOException("Empty response body from server")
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

            _tasks.update { map ->
                val cur = map[id] ?: return@update map
                map + (id to cur.copy(
                    expectedSizeBytes = totalExpected,
                    downloadedBytes = totalRead,
                    status = DownloadStatus.DOWNLOADING,
                    parallelStreams = 1,
                    errorMessage = null,
                ))
            }

            FileOutputStream(partFile, isResumed).use { out ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(STREAM_BUFFER_BYTES)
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
    }

    private suspend fun downloadUniversalCompanions(file: HubModelFile, finalFile: File) {
        val bundleDir = finalFile.parentFile ?: return
        val bundleDirName = bundleDir.name
        val planned = runCatching {
            companionTreeProvider?.invoke(file.repoId, file, bundleDirName).orEmpty()
        }.getOrDefault(emptyList())

        if (planned.isNotEmpty()) {
            val lightweight = planned.filter { comp ->
                comp.sizeBytes <= 0L || comp.sizeBytes <= MAX_AUTO_COMPANION_BYTES
            }
            for (comp in lightweight) {
                val target = targetFileFor(comp)
                if (target.exists() && target.length() > 0L) {
                    if (!target.extension.equals("json", ignoreCase = true) || isValidJsonPayload(target)) {
                        continue
                    }
                }
                fetchCompanionWithRetry(comp.downloadUrl, target, comp.sha256Oid)
            }
            return
        }

        val baseDownloadUrl = file.downloadUrl
        val stem = finalFile.nameWithoutExtension
        val potentialCompanions = listOf(
            buildCompanionUrl(baseDownloadUrl, appendExtension = ".json") to File("${finalFile.absolutePath}.json"),
            buildCompanionUrl(baseDownloadUrl, siblingFile = "${finalFile.name}.json") to File(bundleDir, "${finalFile.name}.json"),
            buildCompanionUrl(baseDownloadUrl, siblingFile = "$stem.json") to File(bundleDir, "$stem.json"),
            buildCompanionUrl(baseDownloadUrl, siblingFile = "config.json") to File(bundleDir, "config.json"),
            buildCompanionUrl(baseDownloadUrl, siblingFile = "generation_config.json") to File(bundleDir, "generation_config.json"),
            buildCompanionUrl(baseDownloadUrl, siblingFile = "preprocessor_config.json") to File(bundleDir, "preprocessor_config.json"),
            buildCompanionUrl(baseDownloadUrl, siblingFile = "feature_extractor_config.json") to File(bundleDir, "feature_extractor_config.json"),
            buildCompanionUrl(baseDownloadUrl, siblingFile = "scheduler_config.json") to File(bundleDir, "scheduler_config.json"),
            buildCompanionUrl(baseDownloadUrl, siblingFile = "tokenizer.json") to File(bundleDir, "tokenizer.json"),
            buildCompanionUrl(baseDownloadUrl, siblingFile = "tokenizer_config.json") to File(bundleDir, "tokenizer_config.json"),
            buildCompanionUrl(baseDownloadUrl, siblingFile = "tokenizer.model") to File(bundleDir, "tokenizer.model"),
            buildCompanionUrl(baseDownloadUrl, siblingFile = "tokens.txt") to File(bundleDir, "tokens.txt"),
            buildCompanionUrl(baseDownloadUrl, siblingFile = "$stem.tokens.txt") to File(bundleDir, "$stem.tokens.txt"),
            buildCompanionUrl(baseDownloadUrl, siblingFile = "vocab.json") to File(bundleDir, "vocab.json"),
            buildCompanionUrl(baseDownloadUrl, siblingFile = "merges.txt") to File(bundleDir, "merges.txt"),
            buildCompanionUrl(baseDownloadUrl, siblingFile = "voices.bin") to File(bundleDir, "voices.bin"),
            buildCompanionUrl(baseDownloadUrl, siblingFile = "model_index.json") to File(bundleDir, "model_index.json"),
        )
        for ((url, target) in potentialCompanions) {
            if (url == baseDownloadUrl) continue
            if (target.exists() && target.length() > 0L) {
                if (!target.extension.equals("json", ignoreCase = true) || isValidJsonPayload(target)) {
                    continue
                }
            }
            fetchCompanionWithRetry(url, target, expectedSha256 = null)
        }
    }

    /**
     * Silently re-fetches missing or corrupt companion files into `bundleDir` with atomic writes
     * and exponential backoff before model initialization.
     */
    suspend fun repairMissingCompanions(
        missing: List<HubModelFile>,
        bundleDir: File,
    ): CompanionRepairResult {
        var repaired = 0
        val failed = mutableListOf<String>()
        for (comp in missing) {
            val rawRel = comp.targetRelativePath?.takeIf { it.isNotBlank() } ?: comp.fileName
            val safeSegments = rawRel.replace('\\', '/')
                .split('/')
                .map { sanitizeFileName(it) }
                .filter { it.isNotBlank() && it != "." && it != ".." }
            val target = if (safeSegments.isEmpty()) {
                File(bundleDir, sanitizeFileName(comp.fileName))
            } else {
                var cur = bundleDir
                for (i in 0 until safeSegments.size - 1) {
                    cur = File(cur, safeSegments[i])
                }
                File(cur, safeSegments.last())
            }
            if (fetchCompanionWithRetry(comp.downloadUrl, target, comp.sha256Oid)) {
                repaired++
            } else {
                failed += comp.fileName
            }
        }
        return CompanionRepairResult(repairedCount = repaired, failedNames = failed)
    }

    private suspend fun fetchCompanionWithRetry(
        url: String,
        target: File,
        expectedSha256: String?,
    ): Boolean {
        val normalizedHash = expectedSha256?.lowercase(Locale.US)?.removePrefix("sha256:")
            ?.takeIf { it.length == 64 }
        for (attempt in 1..MAX_RETRIES) {
            val tmp = File(target.parentFile ?: modelsDir, "${target.name}.repair.tmp")
            val ok = runCatching {
                target.parentFile?.mkdirs()
                okHttpClient.newCall(buildRequest(url).build()).execute().use { resp ->
                    if (resp.code == 404 || resp.code == 401 || resp.code == 403) return false
                    if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                    val body = resp.body ?: return false
                    FileOutputStream(tmp).use { out ->
                        body.byteStream().use { ins ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val read = ins.read(buf)
                                if (read == -1) break
                                out.write(buf, 0, read)
                            }
                        }
                        runCatching { out.fd.sync() }
                    }
                    if (!tmp.exists() || tmp.length() == 0L) {
                        tmp.delete()
                        return false
                    }
                    if (target.extension.equals("json", ignoreCase = true) && !isValidJsonPayload(tmp)) {
                        tmp.delete()
                        return false
                    }
                    if (normalizedHash != null && !computeSha256(tmp).equals(normalizedHash, ignoreCase = true)) {
                        tmp.delete()
                        throw IOException("SHA-256 mismatch for companion ${target.name}")
                    }
                    if (target.exists()) target.delete()
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                    true
                }
            }.getOrElse {
                runCatching { tmp.delete() }
                false
            }
            if (ok) return true
            if (attempt < MAX_RETRIES) delay(computeBackoffMs(attempt))
        }
        return false
    }

    private fun isValidJsonPayload(file: File): Boolean = runCatching {
        if (!file.exists() || !file.isFile || file.length() < 2L) return false
        val text = file.readText().trim()
        if (text.isEmpty()) return false
        val first = text.first()
        val last = text.last()
        (first == '{' && last == '}') || (first == '[' && last == ']')
    }.getOrDefault(false)

    private fun computeBackoffMs(attempt: Int): Long {
        val exp = 1L shl attempt.coerceIn(0, 4)
        val base = (400L * exp).coerceAtMost(8_000L)
        val jitter = Random.nextLong(50L, 350L)
        return (base + jitter).coerceAtMost(8_000L)
    }

    private fun buildRequest(url: String): Request.Builder {
        val b = Request.Builder()
            .url(url)
            .header("Accept-Encoding", "identity")
            .header("User-Agent", "LocalVault/1.3 (Android; Offline AI Runner)")
        tokenProvider()?.trim()?.takeIf { it.isNotEmpty() }?.let {
            b.header("Authorization", "Bearer $it")
        }
        return b
    }

    private fun checkStorageHeadroom(alreadyAllocated: Long, expectedTotal: Long) {
        if (expectedTotal <= 0L) return
        val stat = runCatching { StatFs(modelsDir.path) }.getOrNull() ?: return
        if (stat.totalBytes <= 0L) return
        val availableBytes = stat.availableBytes
        val needed = ((expectedTotal - alreadyAllocated).coerceAtLeast(0L) * 1.2).toLong()
        if (availableBytes < needed) {
            throw IllegalStateException(
                "Not enough storage. Need ~${needed / (1024 * 1024)} MB free (${availableBytes / (1024 * 1024)} MB available).",
            )
        }
    }

    private fun createManifest(totalBytes: Long, streamCount: Int): ChunkManifest {
        val chunkSize = totalBytes / streamCount
        val chunks = ArrayList<ChunkRange>(streamCount)
        var start = 0L
        for (i in 0 until streamCount) {
            val end = if (i == streamCount - 1) totalBytes - 1L else (start + chunkSize - 1L)
            chunks.add(ChunkRange(start = start, end = end, downloaded = 0L))
            start = end + 1L
        }
        return ChunkManifest(totalBytes, chunks)
    }

    private fun computeOptimalStreams(totalBytes: Long, maxStreams: Int): Int {
        val deviceCap = Runtime.getRuntime().availableProcessors().let { cores ->
            when {
                cores >= 8 -> 8
                cores >= 6 -> 6
                else -> 4
            }
        }
        val effectiveCap = maxOf(maxStreams, deviceCap).coerceIn(1, 8)
        return when {
            totalBytes < parallelThresholdBytes -> 1
            totalBytes < 512L * 1024L -> effectiveCap.coerceAtMost(2)
            totalBytes < 16L * 1024L * 1024L -> effectiveCap.coerceAtMost(4)
            totalBytes < 96L * 1024L * 1024L -> effectiveCap.coerceAtMost(6)
            else -> effectiveCap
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
            val buf = ByteArray(STREAM_BUFFER_BYTES)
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

    companion object {
        const val DEFAULT_PARALLEL_THRESHOLD_BYTES: Long = 4L * 1024L * 1024L
        const val DEFAULT_MAX_PARALLEL_STREAMS: Int = 8
        private const val STREAM_BUFFER_BYTES: Int = 512 * 1024
        private const val MAX_RETRIES: Int = 4
        private const val MAX_AUTO_COMPANION_BYTES: Long = 64L * 1024L * 1024L
        private val COMPONENT_SUBDIRS = setOf(
            "vae",
            "text_encoder",
            "text_encoder_2",
            "tokenizer",
            "tokenizer_2",
            "unet",
            "transformer",
            "scheduler",
            "espeak-ng-data",
        )

        /**
         * Safely builds companion URLs (`file.onnx.json`, sibling `tokens.txt`, `config.json`)
         * while preserving URL query parameters such as `?download=true`.
         */
        fun buildCompanionUrl(
            baseUrl: String,
            appendExtension: String? = null,
            siblingFile: String? = null,
        ): String {
            val base = baseUrl.substringBefore('?')
            val query = baseUrl.substringAfter('?', "")
            val updatedBase = when {
                appendExtension != null -> "$base$appendExtension"
                siblingFile != null -> "${base.substringBeforeLast('/')}/$siblingFile"
                else -> base
            }
            return if (query.isNotEmpty()) "$updatedBase?$query" else updatedBase
        }
    }
}
