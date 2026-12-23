package com.example.core.update

import android.content.Context
import android.os.Build
import com.example.BuildConfig
import com.example.core.security.ReleaseNetworkWhitelistInterceptor
import com.example.core.security.VaultNetworkLock
import com.example.data.local.SettingsPreferences
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

sealed class UpdateCheckOutcome {
    data class UpdateAvailable(val update: AvailableAppUpdate) : UpdateCheckOutcome()
    data class UpToDate(val reason: String) : UpdateCheckOutcome()
    data class BlockedOffline(val reason: String) : UpdateCheckOutcome()
    data class Failed(val error: String) : UpdateCheckOutcome()
}

sealed class UpdateDownloadOutcome {
    data class VerifiedAndReady(
        val apkFile: File,
        val verification: ApkVerificationResult.Valid,
    ) : UpdateDownloadOutcome()

    data class Failed(
        val error: String,
        val verificationFailure: VerificationFailureKind? = null,
    ) : UpdateDownloadOutcome()
}

class GitHubUpdateManager(
    private val context: Context,
    private val prefs: SettingsPreferences = SettingsPreferences(context),
    clientOverride: OkHttpClient? = null,
    private val inspector: ApkArchiveInspector = AndroidPackageManagerInspector,
) {
    private val moshi: Moshi = Moshi.Builder().build()
    private val releaseAdapter = moshi.adapter(GitHubReleaseDto::class.java)
    private val releaseListAdapter = moshi.adapter<List<GitHubReleaseDto>>(
        Types.newParameterizedType(List::class.java, GitHubReleaseDto::class.java),
    )
    private val historyAdapter = moshi.adapter<List<UpdateHistoryEntry>>(
        Types.newParameterizedType(List::class.java, UpdateHistoryEntry::class.java),
    )

    private val whitelistInterceptor = ReleaseNetworkWhitelistInterceptor()

    val client: OkHttpClient = clientOverride ?: OkHttpClient.Builder()
        .addInterceptor(whitelistInterceptor)
        .addNetworkInterceptor(whitelistInterceptor)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    fun installedVersionCode(): Long = runCatching {
        inspector.inspectInstalled(context)?.versionCode
    }.getOrNull() ?: BuildConfig.VERSION_CODE.toLong()

    fun installedVersionName(): String = runCatching {
        inspector.inspectInstalled(context)?.versionName?.takeIf { it.isNotBlank() }
    }.getOrNull() ?: BuildConfig.VERSION_NAME

    suspend fun loadHistory(): List<UpdateHistoryEntry> = withContext(Dispatchers.IO) {
        val raw = runCatching { prefs.settingsFlow.first().updateHistoryJson }.getOrDefault("[]")
        parseHistory(raw)
    }

    fun parseHistory(json: String): List<UpdateHistoryEntry> = runCatching {
        historyAdapter.fromJson(json).orEmpty()
    }.getOrDefault(emptyList())

    suspend fun recordHistory(
        outcome: UpdateHistoryOutcome,
        targetVersionName: String? = null,
        targetVersionCode: Long? = null,
        detail: String,
    ): List<UpdateHistoryEntry> = withContext(Dispatchers.IO) {
        val current = loadHistory()
        val entry = UpdateHistoryEntry(
            id = UUID.randomUUID().toString(),
            timestampMs = System.currentTimeMillis(),
            outcomeName = outcome.name,
            installedVersionName = installedVersionName(),
            installedVersionCode = installedVersionCode(),
            targetVersionName = targetVersionName,
            targetVersionCode = targetVersionCode,
            detail = detail,
        )
        val updated = (listOf(entry) + current).take(MAX_HISTORY_ENTRIES)
        runCatching { prefs.saveUpdateHistoryJson(historyAdapter.toJson(updated)) }
        updated
    }

    suspend fun clearHistory(): List<UpdateHistoryEntry> = withContext(Dispatchers.IO) {
        runCatching { prefs.saveUpdateHistoryJson("[]") }
        emptyList()
    }

    suspend fun checkForUpdate(
        manual: Boolean,
        supportedAbis: Array<String> = Build.SUPPORTED_ABIS,
    ): UpdateCheckOutcome = withContext(Dispatchers.IO) {
        if (VaultNetworkLock.isLocked.value) {
            val msg = "Offline Lock (Vault Mode) is ON — update checks stay paused until you re-enable network."
            if (manual) {
                recordHistory(UpdateHistoryOutcome.BLOCKED_OFFLINE, detail = msg)
            }
            return@withContext UpdateCheckOutcome.BlockedOffline(msg)
        }

        val currentCode = installedVersionCode()
        val currentName = installedVersionName()
        runCatching { prefs.setLastUpdateCheckAtMs(System.currentTimeMillis()) }

        try {
            val latestRelease = fetchLatestOrRecentRelease()
            if (latestRelease == null) {
                val msg = "No published GitHub releases with APK assets found yet."
                if (manual) recordHistory(UpdateHistoryOutcome.UP_TO_DATE, detail = msg)
                return@withContext UpdateCheckOutcome.UpToDate(msg)
            }

            // First quick evaluation to locate any SHA256SUMS.txt asset
            val initialEval = ReleaseVersionComparator.evaluateRelease(
                release = latestRelease,
                installedVersionCode = currentCode,
                installedVersionName = currentName,
                supportedAbis = supportedAbis,
                shaSumsText = null,
            )

            val shaSumsUrl = (initialEval as? ReleaseEvaluation.UpdateFound)?.update?.shaSumsAssetUrl
            val shaSumsText = if (!shaSumsUrl.isNullOrBlank()) fetchTextSafe(shaSumsUrl) else null

            val finalEval = if (shaSumsText != null) {
                ReleaseVersionComparator.evaluateRelease(
                    release = latestRelease,
                    installedVersionCode = currentCode,
                    installedVersionName = currentName,
                    supportedAbis = supportedAbis,
                    shaSumsText = shaSumsText,
                )
            } else {
                initialEval
            }

            when (finalEval) {
                is ReleaseEvaluation.UpdateFound -> {
                    val u = finalEval.update
                    recordHistory(
                        outcome = UpdateHistoryOutcome.UPDATE_AVAILABLE,
                        targetVersionName = u.versionName,
                        targetVersionCode = u.remoteVersionCode?.toLong(),
                        detail = "Found ${u.tagName} (${u.apkName})",
                    )
                    UpdateCheckOutcome.UpdateAvailable(u)
                }

                is ReleaseEvaluation.Ignored -> {
                    if (manual) {
                        recordHistory(
                            outcome = UpdateHistoryOutcome.UP_TO_DATE,
                            detail = finalEval.reason,
                        )
                    }
                    UpdateCheckOutcome.UpToDate(finalEval.reason)
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (ioe: IOException) {
            val msg = ioe.message?.takeIf { it.isNotBlank() } ?: "Unable to reach GitHub Releases over HTTPS."
            recordHistory(UpdateHistoryOutcome.CHECK_FAILED, detail = msg)
            UpdateCheckOutcome.Failed(msg)
        } catch (t: Throwable) {
            val msg = t.message?.takeIf { it.isNotBlank() } ?: "Unexpected update check error."
            recordHistory(UpdateHistoryOutcome.CHECK_FAILED, detail = msg)
            UpdateCheckOutcome.Failed(msg)
        }
    }

    private fun fetchLatestOrRecentRelease(): GitHubReleaseDto? {
        val latestReq = Request.Builder()
            .url(GITHUB_RELEASES_LATEST_URL)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .build()

        client.newCall(latestReq).execute().use { resp ->
            if (resp.isSuccessful) {
                val json = resp.body?.string().orEmpty()
                val dto = runCatching { releaseAdapter.fromJson(json) }.getOrNull()
                if (dto != null && !dto.draft && !dto.prerelease) return dto
            } else if (resp.code != 404) {
                throw IOException("GitHub API returned HTTP ${resp.code}.")
            }
        }

        // Fallback to recent releases list if /releases/latest returned 404 (e.g. only tagged pre-releases/latest lacks APK)
        val listReq = Request.Builder()
            .url(GITHUB_RELEASES_LIST_URL)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .build()
        client.newCall(listReq).execute().use { resp ->
            if (!resp.isSuccessful) {
                if (resp.code == 404) return null
                throw IOException("GitHub API returned HTTP ${resp.code}.")
            }
            val json = resp.body?.string().orEmpty()
            val list = runCatching { releaseListAdapter.fromJson(json) }.getOrDefault(emptyList()).orEmpty()
            return list.firstOrNull { !it.draft && !it.prerelease }
        }
    }

    private fun fetchTextSafe(url: String): String? = runCatching {
        val req = Request.Builder().url(url).build()
        client.newCall(req).execute().use { resp ->
            if (resp.isSuccessful) resp.body?.string()?.take(64 * 1024) else null
        }
    }.getOrNull()

    suspend fun downloadAndVerifyUpdate(
        update: AvailableAppUpdate,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): UpdateDownloadOutcome = withContext(Dispatchers.IO) {
        if (VaultNetworkLock.isLocked.value) {
            val msg = "Offline Lock (Vault Mode) is ON — disable Offline Lock to download update APK."
            recordHistory(UpdateHistoryOutcome.BLOCKED_OFFLINE, update.versionName, update.remoteVersionCode?.toLong(), msg)
            return@withContext UpdateDownloadOutcome.Failed(msg)
        }

        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val safeApkName = update.apkName.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "update.apk" }
        val partFile = File(updatesDir, "$safeApkName.part")
        val finalFile = File(updatesDir, safeApkName)

        // Reuse already verified staged APK if exact file exists and passes verification
        if (finalFile.exists()) {
            val cachedVerify = ApkVerifier.verifyDownloadedApk(
                context = context,
                apkFile = finalFile,
                expectedSizeBytes = update.apkSizeBytes,
                expectedSha256 = update.expectedSha256,
                inspector = inspector,
            )
            if (cachedVerify is ApkVerificationResult.Valid) {
                onProgress(finalFile.length(), finalFile.length())
                return@withContext UpdateDownloadOutcome.VerifiedAndReady(finalFile, cachedVerify)
            } else {
                runCatching { finalFile.delete() }
            }
        }

        runCatching { partFile.delete() }
        try {
            val req = Request.Builder()
                .url(update.apkDownloadUrl)
                .header("Accept", "application/octet-stream")
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val msg = "Failed to download APK (HTTP ${resp.code})."
                    recordHistory(UpdateHistoryOutcome.DOWNLOAD_FAILED, update.versionName, update.remoteVersionCode?.toLong(), msg)
                    return@withContext UpdateDownloadOutcome.Failed(msg)
                }
                val body = resp.body ?: throw IOException("Empty download response body.")
                val total = body.contentLength().takeIf { it > 0L } ?: update.apkSizeBytes
                var downloaded = 0L
                var lastEmitAt = 0L

                FileOutputStream(partFile, false).use { out ->
                    body.byteStream().use { ins ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = ins.read(buf)
                            if (n == -1) break
                            out.write(buf, 0, n)
                            downloaded += n
                            val now = System.currentTimeMillis()
                            if (now - lastEmitAt >= 90L || (total > 0L && downloaded >= total)) {
                                lastEmitAt = now
                                onProgress(downloaded, total)
                            }
                        }
                    }
                    runCatching { out.fd.sync() }
                }
            }

            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }

            when (
                val verification = ApkVerifier.verifyDownloadedApk(
                    context = context,
                    apkFile = finalFile,
                    expectedSizeBytes = update.apkSizeBytes,
                    expectedSha256 = update.expectedSha256,
                    inspector = inspector,
                )
            ) {
                is ApkVerificationResult.Valid -> {
                    recordHistory(
                        outcome = UpdateHistoryOutcome.DOWNLOADED_AND_VERIFIED,
                        targetVersionName = verification.versionName.ifBlank { update.versionName },
                        targetVersionCode = verification.versionCode,
                        detail = "Verified signature & integrity (SHA-256 ${verification.sha256.take(12)}…)",
                    )
                    UpdateDownloadOutcome.VerifiedAndReady(finalFile, verification)
                }

                is ApkVerificationResult.Invalid -> {
                    runCatching { finalFile.delete() }
                    recordHistory(
                        outcome = UpdateHistoryOutcome.VERIFICATION_FAILED,
                        targetVersionName = update.versionName,
                        targetVersionCode = update.remoteVersionCode?.toLong(),
                        detail = verification.reason,
                    )
                    UpdateDownloadOutcome.Failed(verification.reason, verification.failureKind)
                }
            }
        } catch (ce: CancellationException) {
            runCatching { partFile.delete() }
            throw ce
        } catch (t: Throwable) {
            runCatching { partFile.delete() }
            val msg = t.message?.takeIf { it.isNotBlank() } ?: "Interrupted APK download."
            recordHistory(UpdateHistoryOutcome.DOWNLOAD_FAILED, update.versionName, update.remoteVersionCode?.toLong(), msg)
            UpdateDownloadOutcome.Failed(msg)
        }
    }

    /**
     * Prevents duplicate notifications for the exact same versionCode/tag.
     */
    suspend fun shouldNotifyUpdate(update: AvailableAppUpdate): Boolean {
        val s = runCatching { prefs.settingsFlow.first() }.getOrNull() ?: return true
        val remoteCode = update.remoteVersionCode ?: 0
        if (remoteCode > 0 && s.notifiedUpdateVersionCode == remoteCode) return false
        if (s.notifiedUpdateTag == update.tagName && update.tagName.isNotBlank()) return false
        return true
    }

    suspend fun markUpdateNotified(update: AvailableAppUpdate) {
        prefs.markUpdateNotified(update.remoteVersionCode ?: 0, update.tagName)
    }

    companion object {
        const val GITHUB_OWNER = "hackoilll000"
        const val GITHUB_REPO = "OPENOFF_AI"
        const val GITHUB_RELEASES_LATEST_URL =
            "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"
        const val GITHUB_RELEASES_LIST_URL =
            "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases?per_page=10"
        const val GITHUB_RELEASES_WEB_URL =
            "https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases"
        private const val MAX_HISTORY_ENTRIES = 25
    }
}
