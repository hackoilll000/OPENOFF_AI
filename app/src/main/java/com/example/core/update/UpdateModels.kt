package com.example.core.update

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class GitHubAssetDto(
    @Json(name = "name") val name: String = "",
    @Json(name = "browser_download_url") val browserDownloadUrl: String = "",
    @Json(name = "size") val size: Long = 0L,
    @Json(name = "content_type") val contentType: String = "",
    @Json(name = "digest") val digest: String? = null,
)

@JsonClass(generateAdapter = true)
data class GitHubReleaseDto(
    @Json(name = "tag_name") val tagName: String = "",
    @Json(name = "name") val name: String? = null,
    @Json(name = "body") val body: String? = null,
    @Json(name = "html_url") val htmlUrl: String = "",
    @Json(name = "published_at") val publishedAt: String? = null,
    @Json(name = "draft") val draft: Boolean = false,
    @Json(name = "prerelease") val prerelease: Boolean = false,
    @Json(name = "assets") val assets: List<GitHubAssetDto> = emptyList(),
)

data class AvailableAppUpdate(
    val tagName: String,
    val versionName: String,
    val remoteVersionCode: Int?,
    val title: String,
    val releaseNotes: String,
    val releaseHtmlUrl: String,
    val publishedAt: String,
    val apkName: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long,
    val expectedSha256: String? = null,
    val shaSumsAssetUrl: String? = null,
) {
    /** Canonical comparable version key for notification & dismissal deduplication. */
    val dedupKey: String
        get() = "${remoteVersionCode ?: 0}::$tagName"
}

enum class UpdateDownloadStage {
    IDLE,
    CHECKING,
    UP_TO_DATE,
    UPDATE_AVAILABLE,
    DOWNLOADING,
    VERIFYING,
    NEEDS_UNKNOWN_SOURCES_PERMISSION,
    READY_FOR_INSTALLER,
    INSTALLING,
    FAILED,
}

enum class UpdateHistoryOutcome(val label: String) {
    UP_TO_DATE("Up to date"),
    UPDATE_AVAILABLE("Update found"),
    DOWNLOADED_AND_VERIFIED("Verified APK"),
    INSTALL_HANDOFF("Installer opened"),
    INSTALL_COMPLETED("Updated"),
    VERIFICATION_FAILED("Verification failed"),
    DOWNLOAD_FAILED("Download failed"),
    CHECK_FAILED("Check failed"),
    BLOCKED_OFFLINE("Blocked (Offline Lock)"),
}

@JsonClass(generateAdapter = true)
data class UpdateHistoryEntry(
    val id: String,
    val timestampMs: Long,
    val outcomeName: String,
    val installedVersionName: String,
    val installedVersionCode: Long,
    val targetVersionName: String? = null,
    val targetVersionCode: Long? = null,
    val detail: String = "",
) {
    val outcome: UpdateHistoryOutcome
        get() = runCatching { UpdateHistoryOutcome.valueOf(outcomeName) }
            .getOrDefault(UpdateHistoryOutcome.CHECK_FAILED)
}

data class AppUpdateUiState(
    val stage: UpdateDownloadStage = UpdateDownloadStage.IDLE,
    val availableUpdate: AvailableAppUpdate? = null,
    val showUpdateDialog: Boolean = false,
    val showReleaseNotesDialog: Boolean = false,
    val showHistorySheet: Boolean = false,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val statusMessage: String = "Tap Check for Updates to query GitHub Releases.",
    val errorMessage: String? = null,
    val lastCheckedAtMs: Long = 0L,
    val autoUpdateEnabled: Boolean = true,
    val stagedApkPath: String? = null,
    val history: List<UpdateHistoryEntry> = emptyList(),
) {
    val downloadProgress: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f

    val isBusy: Boolean
        get() = stage == UpdateDownloadStage.CHECKING ||
            stage == UpdateDownloadStage.DOWNLOADING ||
            stage == UpdateDownloadStage.VERIFYING ||
            stage == UpdateDownloadStage.INSTALLING
}

enum class VerificationFailureKind {
    FILE_MISSING_OR_EMPTY,
    SIZE_MISMATCH,
    DIGEST_MISMATCH,
    CORRUPT_ARCHIVE,
    PACKAGE_MISMATCH,
    DOWNGRADE_OR_SAME_VERSION,
    UNSIGNED_APK,
    SIGNATURE_MISMATCH,
}

sealed class ApkVerificationResult {
    data class Valid(
        val packageName: String,
        val versionCode: Long,
        val versionName: String,
        val sha256: String,
        val signingCertSha256s: Set<String>,
    ) : ApkVerificationResult()

    data class Invalid(
        val reason: String,
        val failureKind: VerificationFailureKind,
    ) : ApkVerificationResult()
}
