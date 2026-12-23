package com.example.core.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipFile

data class ApkInspection(
    val packageName: String,
    val versionCode: Long,
    val versionName: String,
    val signingCertSha256s: Set<String>,
)

interface ApkArchiveInspector {
    fun inspectInstalled(context: Context): ApkInspection?
    fun inspectArchive(context: Context, apkFile: File): ApkInspection?
}

object AndroidPackageManagerInspector : ApkArchiveInspector {

    override fun inspectInstalled(context: Context): ApkInspection? {
        val pm = context.packageManager
        val pkgName = context.packageName
        val info = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    pkgName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkgName, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkgName, PackageManager.GET_SIGNATURES)
            }
        }.getOrNull() ?: return null
        return toInspection(info)
    }

    override fun inspectArchive(context: Context, apkFile: File): ApkInspection? {
        if (!apkFile.exists() || !apkFile.isFile) return null
        val pm = context.packageManager
        val info = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(
                    apkFile.absolutePath,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.GET_SIGNATURES)
            }
        }.getOrNull() ?: return null
        return toInspection(info)
    }

    private fun toInspection(info: PackageInfo): ApkInspection {
        val certs = extractSigningCertSha256s(info)
        return ApkInspection(
            packageName = info.packageName.orEmpty(),
            versionCode = PackageInfoCompat.getLongVersionCode(info),
            versionName = info.versionName.orEmpty(),
            signingCertSha256s = certs,
        )
    }

    private fun extractSigningCertSha256s(info: PackageInfo): Set<String> {
        val rawSigs: Array<Signature>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo
            if (signingInfo != null) {
                if (signingInfo.hasMultipleSigners()) signingInfo.apkContentsSigners
                else signingInfo.signingCertificateHistory
            } else {
                null
            }
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        }

        if (rawSigs.isNullOrEmpty()) return emptySet()
        return rawSigs.map { sig -> sha256Hex(sig.toByteArray()) }.toSet()
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(Locale.US, it) }
    }
}

object ApkVerifier {

    fun computeFileSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(Locale.US, it) }
    }

    fun hasValidApkZipStructure(apkFile: File): Boolean = runCatching {
        ZipFile(apkFile).use { zip ->
            zip.getEntry("AndroidManifest.xml") != null
        }
    }.getOrDefault(false)

    /**
     * Validates:
     * 1. File existence & non-empty size (and exact expected release size if known)
     * 2. Expected SHA-256 checksum (when supplied by release digest / SHA256SUMS.txt)
     * 3. Valid APK ZIP structure (contains AndroidManifest.xml)
     * 4. Exact application package name match
     * 5. Strict anti-downgrade check (archive versionCode > installed versionCode)
     * 6. Signing certificate presence & continuity with the installed application
     */
    fun verifyDownloadedApk(
        context: Context,
        apkFile: File,
        expectedSizeBytes: Long = 0L,
        expectedSha256: String? = null,
        inspector: ApkArchiveInspector = AndroidPackageManagerInspector,
        verifyZipStructure: Boolean = true,
    ): ApkVerificationResult {
        if (!apkFile.exists() || !apkFile.isFile || apkFile.length() <= 1024L) {
            return ApkVerificationResult.Invalid(
                reason = "Downloaded APK file is missing or incomplete.",
                failureKind = VerificationFailureKind.FILE_MISSING_OR_EMPTY,
            )
        }

        val actualLength = apkFile.length()
        if (expectedSizeBytes > 0L && actualLength != expectedSizeBytes) {
            return ApkVerificationResult.Invalid(
                reason = "APK size mismatch (got $actualLength bytes, expected $expectedSizeBytes bytes).",
                failureKind = VerificationFailureKind.SIZE_MISMATCH,
            )
        }

        val actualSha256 = computeFileSha256(apkFile)
        if (!expectedSha256.isNullOrBlank() && !actualSha256.equals(expectedSha256.trim(), ignoreCase = true)) {
            return ApkVerificationResult.Invalid(
                reason = "Release SHA-256 integrity check failed. File removed for safety.",
                failureKind = VerificationFailureKind.DIGEST_MISMATCH,
            )
        }

        if (verifyZipStructure && !hasValidApkZipStructure(apkFile)) {
            return ApkVerificationResult.Invalid(
                reason = "Downloaded file is not a valid Android APK package.",
                failureKind = VerificationFailureKind.CORRUPT_ARCHIVE,
            )
        }

        val archive = inspector.inspectArchive(context, apkFile)
            ?: return ApkVerificationResult.Invalid(
                reason = "Unable to parse APK manifest or signing certificate.",
                failureKind = VerificationFailureKind.CORRUPT_ARCHIVE,
            )

        if (archive.packageName != context.packageName) {
            return ApkVerificationResult.Invalid(
                reason = "Package ID mismatch (${archive.packageName} != ${context.packageName}). Blocked.",
                failureKind = VerificationFailureKind.PACKAGE_MISMATCH,
            )
        }

        val installed = inspector.inspectInstalled(context)
        val installedCode = installed?.versionCode ?: PackageInfoCompat.getLongVersionCode(
            context.packageManager.getPackageInfo(context.packageName, 0),
        )
        if (archive.versionCode <= installedCode) {
            return ApkVerificationResult.Invalid(
                reason = "Downgrade protection blocked install (APK versionCode ${archive.versionCode} <= installed $installedCode).",
                failureKind = VerificationFailureKind.DOWNGRADE_OR_SAME_VERSION,
            )
        }

        if (archive.signingCertSha256s.isEmpty()) {
            return ApkVerificationResult.Invalid(
                reason = "APK has no valid signing certificate. Refusing untrusted package.",
                failureKind = VerificationFailureKind.UNSIGNED_APK,
            )
        }

        val installedCerts = installed?.signingCertSha256s.orEmpty()
        if (installedCerts.isNotEmpty() && archive.signingCertSha256s.none { it in installedCerts }) {
            return ApkVerificationResult.Invalid(
                reason = "Signing certificate mismatch — APK is not signed by the official OPENOFF_AI release key.",
                failureKind = VerificationFailureKind.SIGNATURE_MISMATCH,
            )
        }

        return ApkVerificationResult.Valid(
            packageName = archive.packageName,
            versionCode = archive.versionCode,
            versionName = archive.versionName,
            sha256 = actualSha256,
            signingCertSha256s = archive.signingCertSha256s,
        )
    }
}
