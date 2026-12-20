package com.example.data.download

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.hub.ModelMetadataParser
import com.example.data.local.InstalledModelEntity
import com.example.data.local.LocalVaultDatabase
import com.example.data.local.SettingsPreferences
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * WorkManager background downloader providing OS-managed retry, HTTP Range resume,
 * SHA-256 verification, and automatic ModelMetadataParser tagging even if the UI leaves foreground.
 */
class ModelDownloadWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val repoId = inputData.getString(KEY_REPO_ID) ?: return Result.failure()
        val fileName = inputData.getString(KEY_FILE_NAME) ?: return Result.failure()
        val downloadUrl = inputData.getString(KEY_DOWNLOAD_URL) ?: return Result.failure()
        val quantLabel = inputData.getString(KEY_QUANT) ?: "AUTO"
        val expectedSize = inputData.getLong(KEY_SIZE_BYTES, 0L)
        val expectedSha = inputData.getString(KEY_SHA256)

        val modelsDir = File(applicationContext.filesDir, "models").apply { mkdirs() }
        val repoSafe = repoId.replace('/', '_').replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "model" }
        val cleanFileName = fileName.substringAfterLast('/').replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val bundleDir = File(modelsDir, repoSafe).apply { mkdirs() }
        val partFile = File(bundleDir, "$cleanFileName.part")
        val finalFile = File(bundleDir, cleanFileName)

        val client = OkHttpClient.Builder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

        val token = runCatching { SettingsPreferences(applicationContext).settingsFlow.first().hfTokenPlain }
            .getOrDefault("")
        val resumeOffset = if (partFile.exists()) partFile.length() else 0L

        val reqBuilder = Request.Builder()
            .url(downloadUrl)
            .header("Accept-Encoding", "identity")
            .header("User-Agent", "LocalVault/1.3 (Android; WorkManager)")
        if (resumeOffset > 0L) reqBuilder.header("Range", "bytes=$resumeOffset-")
        if (token.isNotBlank()) reqBuilder.header("Authorization", "Bearer $token")

        return try {
            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.code == 416) {
                    runCatching { partFile.delete() }
                    return Result.retry()
                }
                if (!resp.isSuccessful && resp.code != 206) {
                    return if (resp.code in 500..599) Result.retry() else Result.failure()
                }
                val isResumed = resp.code == 206 && resumeOffset > 0L
                val body = resp.body ?: return Result.retry()
                FileOutputStream(partFile, isResumed).use { out ->
                    body.byteStream().use { ins ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            val n = ins.read(buf)
                            if (n == -1) break
                            out.write(buf, 0, n)
                        }
                    }
                    runCatching { out.fd.sync() }
                }
            }

            if (!expectedSha.isNullOrBlank() && expectedSha.length == 64) {
                val actual = sha256(partFile)
                if (!actual.equals(expectedSha, ignoreCase = true)) {
                    runCatching { partFile.delete() }
                    return Result.failure()
                }
            }

            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }

            // If .onnx, attempt sibling .onnx.json / tokens.txt / config.json downloads safely (preserving query strings)
            if (fileName.endsWith(".onnx", ignoreCase = true)) {
                val companions = listOf(
                    ModelDownloadManager.buildCompanionUrl(downloadUrl, appendExtension = ".json") to File("${finalFile.absolutePath}.json"),
                    ModelDownloadManager.buildCompanionUrl(downloadUrl, siblingFile = "tokens.txt") to File(finalFile.parentFile, "${finalFile.nameWithoutExtension}.tokens.txt"),
                    ModelDownloadManager.buildCompanionUrl(downloadUrl, siblingFile = "config.json") to File(finalFile.parentFile, "config.json"),
                )
                for ((url, target) in companions) {
                    runCatching {
                        val sidecarReq = Request.Builder()
                            .url(url)
                            .header("User-Agent", "LocalVault/1.3 (Android; WorkManager)")
                            .apply { if (token.isNotBlank()) header("Authorization", "Bearer $token") }
                            .build()
                        client.newCall(sidecarReq).execute().use { scResp ->
                            if (scResp.isSuccessful) {
                                scResp.body?.bytes()?.takeIf { it.isNotEmpty() }?.let { bytes ->
                                    target.writeBytes(bytes)
                                }
                            }
                        }
                    }
                }
            }

            val parsed = ModelMetadataParser.parse(finalFile, repoId, expectedSize)
            val entity = InstalledModelEntity(
                id = "$repoId::$fileName",
                repoId = repoId,
                displayName = repoId.substringAfterLast('/'),
                fileName = fileName,
                localPath = finalFile.absolutePath,
                sizeBytes = finalFile.length(),
                quantLabel = parsed.quantLabel.ifBlank { quantLabel },
                architecture = parsed.architecture,
                contextLength = parsed.contextLength,
                blockCount = parsed.blockCount,
                kvHeadCount = parsed.kvHeadCount,
                headCount = parsed.headCount,
                embeddingLength = parsed.embeddingLength,
                chatTemplate = parsed.chatTemplate,
                modality = parsed.category.badgeLabel,
                modelRole = parsed.role.key,
                expectedSizeBytes = expectedSize,
                isEmbeddingModel = parsed.isEmbedding,
                modelCategory = parsed.category.name,
                modelFormat = parsed.format.name,
                engineType = parsed.engineType.name,
            )
            LocalVaultDatabase.getInstance(applicationContext).installedModelDao().upsert(entity)
            Result.success()
        } catch (_: Throwable) {
            Result.retry()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { ins ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = ins.read(buf)
                if (n == -1) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(Locale.US, it) }
    }

    companion object {
        const val KEY_REPO_ID = "repo_id"
        const val KEY_FILE_NAME = "file_name"
        const val KEY_DOWNLOAD_URL = "download_url"
        const val KEY_QUANT = "quant_label"
        const val KEY_SIZE_BYTES = "size_bytes"
        const val KEY_SHA256 = "sha256"

        fun enqueue(
            context: Context,
            repoId: String,
            fileName: String,
            downloadUrl: String,
            quantLabel: String,
            sizeBytes: Long,
            sha256: String?,
        ) {
            val data = Data.Builder()
                .putString(KEY_REPO_ID, repoId)
                .putString(KEY_FILE_NAME, fileName)
                .putString(KEY_DOWNLOAD_URL, downloadUrl)
                .putString(KEY_QUANT, quantLabel)
                .putLong(KEY_SIZE_BYTES, sizeBytes)
                .apply { if (!sha256.isNullOrBlank()) putString(KEY_SHA256, sha256) }
                .build()

            val request = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
                .setInputData(data)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
                .build()

            val workName = "lv_dl_${repoId}_${fileName}".hashCode().toString()
            WorkManager.getInstance(context)
                .enqueueUniqueWork(workName, ExistingWorkPolicy.KEEP, request)
        }
    }
}
