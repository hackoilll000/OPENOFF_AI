package com.example.core.update

import com.example.core.security.VaultNetworkLock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Locale

data class SemVer(
    val major: Int,
    val minor: Int,
    val patch: Int,
) : Comparable<SemVer> {
    override fun compareTo(other: SemVer): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        return patch.compareTo(other.patch)
    }

    override fun toString(): String = "$major.$minor.$patch"
}

sealed class ReleaseEvaluation {
    data class UpdateFound(val update: AvailableAppUpdate) : ReleaseEvaluation()
    data class Ignored(val reason: String) : ReleaseEvaluation()
}

object ReleaseVersionComparator {

    private val semverRegex = Regex("""(?:^|[^0-9])v?(\d+)\.(\d+)(?:\.(\d+))?(?:[^0-9]|$)""")
    private val versionCodePatterns = listOf(
        Regex("""versionCode\s*[:=]\s*(\d+)""", RegexOption.IGNORE_CASE),
        Regex("""version_code\s*[:=]\s*(\d+)""", RegexOption.IGNORE_CASE),
        Regex("""version\s*code\s*\(?(\d+)\)?""", RegexOption.IGNORE_CASE),
        Regex("""(?:^|[-_.\s])vc(\d+)(?:$|[-_.\s])""", RegexOption.IGNORE_CASE),
        Regex("""build\s*[:=#-]?\s*(\d+)""", RegexOption.IGNORE_CASE),
    )
    private val sha256HexRegex = Regex("""\b([a-fA-F0-9]{64})\b""")

    fun parseSemver(raw: String): SemVer? {
        val m = semverRegex.find(raw.trim()) ?: return null
        val major = m.groupValues[1].toIntOrNull() ?: return null
        val minor = m.groupValues[2].toIntOrNull() ?: return null
        val patch = m.groupValues[3].toIntOrNull() ?: 0
        return SemVer(major, minor, patch)
    }

    fun extractExplicitVersionCode(
        tagName: String,
        releaseTitle: String,
        releaseBody: String,
        assetName: String,
    ): Int? {
        val sources = listOf(tagName, assetName, releaseTitle, releaseBody)
        for (src in sources) {
            if (src.isBlank()) continue
            for (regex in versionCodePatterns) {
                val found = regex.find(src)?.groupValues?.getOrNull(1)?.toIntOrNull()
                if (found != null && found > 0) return found
            }
        }
        return null
    }

    fun extractExpectedSha256(
        asset: GitHubAssetDto,
        releaseBody: String,
        shaSumsText: String? = null,
    ): String? {
        // 1. Native GitHub release asset digest ("sha256:<hex>")
        val assetDigest = asset.digest?.trim().orEmpty()
        if (assetDigest.startsWith("sha256:", ignoreCase = true)) {
            val hex = assetDigest.substringAfter(':').trim()
            if (sha256HexRegex.matches(hex)) return hex.lowercase(Locale.US)
        }

        // 2. Attached SHA256SUMS.txt asset ("<hex>  LocalVault-v1.3.7.apk")
        if (!shaSumsText.isNullOrBlank()) {
            shaSumsText.lineSequence().forEach { line ->
                val trimmed = line.trim()
                if (trimmed.contains(asset.name, ignoreCase = true)) {
                    val hex = sha256HexRegex.find(trimmed)?.groupValues?.getOrNull(1)
                    if (!hex.isNullOrBlank()) return hex.lowercase(Locale.US)
                }
            }
        }

        // 3. Explicit SHA-256 line in release notes near APK name or standalone SHA-256 label
        releaseBody.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.contains(asset.name, ignoreCase = true) ||
                trimmed.contains("sha-256", ignoreCase = true) ||
                trimmed.contains("sha256", ignoreCase = true)
            ) {
                val hex = sha256HexRegex.find(trimmed)?.groupValues?.getOrNull(1)
                if (!hex.isNullOrBlank()) return hex.lowercase(Locale.US)
            }
        }
        return null
    }

    fun selectCompatibleApkAsset(
        assets: List<GitHubAssetDto>,
        supportedAbis: Array<String>,
    ): GitHubAssetDto? {
        val knownAbis = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
        val normalizedSupported = supportedAbis.map { it.lowercase(Locale.US) }

        val validApkAssets = assets.filter { asset ->
            if (!asset.name.endsWith(".apk", ignoreCase = true) || asset.size <= 0L) {
                return@filter false
            }
            val parsedUrl = asset.browserDownloadUrl.toHttpUrlOrNull() ?: return@filter false
            parsedUrl.isHttps && VaultNetworkLock.isAllowedReleaseHost(parsedUrl.host)
        }.filter { asset ->
            val lower = asset.name.lowercase(Locale.US)
            val mentionedAbis = knownAbis.filter { abi -> lower.contains(abi) }
            // Accept universal APKs (no explicit ABI token) or APKs mentioning at least one supported device ABI
            mentionedAbis.isEmpty() || mentionedAbis.any { it in normalizedSupported }
        }

        if (validApkAssets.isEmpty()) return null

        // Prioritize primary device ABI first, then any supported ABI, then universal/release APK
        for (abi in normalizedSupported) {
            val match = validApkAssets.firstOrNull { it.name.contains(abi, ignoreCase = true) }
            if (match != null) return match
        }
        return validApkAssets.firstOrNull { asset ->
            knownAbis.none { abi -> asset.name.contains(abi, ignoreCase = true) }
        } ?: validApkAssets.first()
    }

    fun findShaSumsAssetUrl(assets: List<GitHubAssetDto>): String? {
        val candidate = assets.firstOrNull { asset ->
            val n = asset.name.lowercase(Locale.US)
            n == "sha256sums.txt" || n == "checksums.txt" || n.endsWith(".sha256")
        } ?: return null
        val url = candidate.browserDownloadUrl.toHttpUrlOrNull() ?: return null
        return if (url.isHttps && VaultNetworkLock.isAllowedReleaseHost(url.host)) candidate.browserDownloadUrl else null
    }

    fun evaluateRelease(
        release: GitHubReleaseDto,
        installedVersionCode: Long,
        installedVersionName: String,
        supportedAbis: Array<String>,
        shaSumsText: String? = null,
    ): ReleaseEvaluation {
        if (release.draft) return ReleaseEvaluation.Ignored("Release ${release.tagName} is a draft.")
        if (release.prerelease) return ReleaseEvaluation.Ignored("Release ${release.tagName} is marked as pre-release.")

        val compatibleApk = selectCompatibleApkAsset(release.assets, supportedAbis)
            ?: return ReleaseEvaluation.Ignored("No compatible HTTPS APK asset found in ${release.tagName}.")

        val title = release.name?.takeIf { it.isNotBlank() } ?: release.tagName
        val body = release.body.orEmpty()
        val remoteSemver = parseSemver(release.tagName)
            ?: parseSemver(title)
            ?: parseSemver(compatibleApk.name)
        val installedSemver = parseSemver(installedVersionName)
        val remoteVersionCode = extractExplicitVersionCode(
            tagName = release.tagName,
            releaseTitle = title,
            releaseBody = body,
            assetName = compatibleApk.name,
        )

        // Strict anti-downgrade check using both explicit versionCode and semantic version
        if (remoteVersionCode != null) {
            if (remoteVersionCode.toLong() <= installedVersionCode) {
                return ReleaseEvaluation.Ignored(
                    "Release ${release.tagName} (versionCode $remoteVersionCode) is not newer than installed ($installedVersionCode).",
                )
            }
            if (remoteSemver != null && installedSemver != null && remoteSemver < installedSemver) {
                return ReleaseEvaluation.Ignored(
                    "Release $remoteSemver is older than installed $installedSemver.",
                )
            }
        } else {
            if (remoteSemver == null || installedSemver == null) {
                return ReleaseEvaluation.Ignored(
                    "Release ${release.tagName} lacks comparable version metadata.",
                )
            }
            if (remoteSemver <= installedSemver) {
                return ReleaseEvaluation.Ignored(
                    "Installed version $installedSemver is up to date (latest: $remoteSemver).",
                )
            }
        }

        val resolvedHtmlUrl = release.htmlUrl.takeIf { url ->
            val parsed = url.toHttpUrlOrNull()
            parsed != null && parsed.isHttps && VaultNetworkLock.isAllowedReleaseHost(parsed.host)
        } ?: GitHubUpdateManager.GITHUB_RELEASES_WEB_URL

        val shaSumsUrl = findShaSumsAssetUrl(release.assets)
        val expectedSha = extractExpectedSha256(compatibleApk, body, shaSumsText)

        return ReleaseEvaluation.UpdateFound(
            AvailableAppUpdate(
                tagName = release.tagName,
                versionName = remoteSemver?.toString() ?: release.tagName.removePrefix("v"),
                remoteVersionCode = remoteVersionCode,
                title = title,
                releaseNotes = body.ifBlank { "No detailed release notes provided for ${release.tagName}." },
                releaseHtmlUrl = resolvedHtmlUrl,
                publishedAt = release.publishedAt.orEmpty(),
                apkName = compatibleApk.name,
                apkDownloadUrl = compatibleApk.browserDownloadUrl,
                apkSizeBytes = compatibleApk.size,
                expectedSha256 = expectedSha,
                shaSumsAssetUrl = shaSumsUrl,
            ),
        )
    }
}
