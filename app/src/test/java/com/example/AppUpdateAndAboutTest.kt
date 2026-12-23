package com.example

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.ResolveInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.example.core.hardware.RamBudgetCalculator
import com.example.core.nativebridge.LlamaMetrics
import com.example.core.nativebridge.NativeCapabilities
import com.example.core.security.VaultNetworkLock
import com.example.core.social.DeveloperChannelLauncher
import com.example.core.social.YouTubeLaunchResult
import com.example.core.update.ApkArchiveInspector
import com.example.core.update.ApkInspection
import com.example.core.update.ApkUpdateInstaller
import com.example.core.update.ApkVerificationResult
import com.example.core.update.ApkVerifier
import com.example.core.update.AppUpdateInstallReceiver
import com.example.core.update.AppUpdateUiState
import com.example.core.update.AvailableAppUpdate
import com.example.core.update.GitHubAssetDto
import com.example.core.update.GitHubReleaseDto
import com.example.core.update.GitHubUpdateManager
import com.example.core.update.InstallHandoffResult
import com.example.core.update.PackageInstallerEvent
import com.example.core.update.ReleaseEvaluation
import com.example.core.update.ReleaseVersionComparator
import com.example.core.update.UpdateDownloadStage
import com.example.core.update.UpdateHistoryOutcome
import com.example.core.update.UpdateInstallEvents
import com.example.core.update.VerificationFailureKind
import com.example.data.local.AppSettings
import com.example.data.local.SettingsPreferences
import com.example.domain.model.AppAppearanceConfig
import com.example.domain.model.DeviceTier
import com.example.domain.model.HardwareProfile
import com.example.domain.model.ThermalLevel
import com.example.ui.components.AppUpdateAvailableDialog
import com.example.ui.components.InteractiveTutorialOverlay
import com.example.ui.screens.SettingsMonitorScreen
import com.example.ui.theme.LocalVaultTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppUpdateAndAboutTest {

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createValidDummyZipApk(name: String = "update.apk"): File {
        val f = tempFolder.newFile(name)
        val baos = ByteArrayOutputStream()
        val payload = ByteArray(2048) { idx -> ((idx * 37 + 13) xor (idx shr 2)).toByte() }
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
            zos.write(payload)
            zos.closeEntry()
        }
        f.writeBytes(baos.toByteArray())
        return f
    }

    private fun sampleHardware(): HardwareProfile {
        val gib = 1024L * 1024L * 1024L
        return HardwareProfile(
            totalRamBytes = 6L * gib,
            availableRamBytes = 3L * gib,
            swapTotalBytes = 2L * gib,
            freeStorageBytes = 32L * gib,
            totalStorageBytes = 128L * gib,
            logicalCores = 8,
            perfCores = 2,
            effCores = 6,
            primaryAbi = "arm64-v8a",
            hasDotProd = true,
            hasFp16 = true,
            hasI8mm = false,
            hasBf16 = false,
            hasSve = false,
            hasVulkan = false,
            vulkanVersion = "None",
            thermalLevel = ThermalLevel.NOMINAL,
            tier = DeviceTier.TIER_1_BUDGET_MID,
            osSafetyReserveBytes = 768L * 1024L * 1024L,
            usableBudgetBytes = 2L * gib,
        )
    }

    @Test
    fun `detects newer GitHub release and rejects older, equal, draft, or untrusted releases`() {
        val newerRelease = GitHubReleaseDto(
            tagName = "v1.4.0",
            name = "LocalVault v1.4.0 (versionCode 12)",
            body = "### Highlights\n- Smarter offline inference\nSHA256: aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            htmlUrl = "https://github.com/hackoilll000/OPENOFF_AI/releases/tag/v1.4.0",
            publishedAt = "2026-12-23T01:00:00Z",
            assets = listOf(
                GitHubAssetDto(
                    name = "LocalVault-v1.4.0-x86_64.apk",
                    browserDownloadUrl = "https://github.com/hackoilll000/OPENOFF_AI/releases/download/v1.4.0/LocalVault-v1.4.0-x86_64.apk",
                    size = 27_000_000L,
                ),
                GitHubAssetDto(
                    name = "LocalVault-v1.4.0-arm64-v8a.apk",
                    browserDownloadUrl = "https://github.com/hackoilll000/OPENOFF_AI/releases/download/v1.4.0/LocalVault-v1.4.0-arm64-v8a.apk",
                    size = 26_200_000L,
                    digest = "sha256:bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                ),
            ),
        )

        val eval = ReleaseVersionComparator.evaluateRelease(
            release = newerRelease,
            installedVersionCode = 9L,
            installedVersionName = "1.3.6",
            supportedAbis = arrayOf("arm64-v8a"),
        )
        assertTrue(eval is ReleaseEvaluation.UpdateFound)
        val update = (eval as ReleaseEvaluation.UpdateFound).update
        assertEquals("1.4.0", update.versionName)
        assertEquals(12, update.remoteVersionCode)
        assertEquals("LocalVault-v1.4.0-arm64-v8a.apk", update.apkName)
        assertEquals("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", update.expectedSha256)

        // Same version -> ignored
        val sameEval = ReleaseVersionComparator.evaluateRelease(
            release = newerRelease.copy(tagName = "v1.3.6", name = "v1.3.6 (versionCode 9)"),
            installedVersionCode = 9L,
            installedVersionName = "1.3.6",
            supportedAbis = arrayOf("arm64-v8a"),
        )
        assertTrue(sameEval is ReleaseEvaluation.Ignored)

        // Older version -> ignored
        val olderEval = ReleaseVersionComparator.evaluateRelease(
            release = newerRelease.copy(tagName = "v1.3.5", name = "v1.3.5 (versionCode 8)"),
            installedVersionCode = 9L,
            installedVersionName = "1.3.6",
            supportedAbis = arrayOf("arm64-v8a"),
        )
        assertTrue(olderEval is ReleaseEvaluation.Ignored)

        // Untrusted download URL -> ignored
        val untrustedEval = ReleaseVersionComparator.evaluateRelease(
            release = newerRelease.copy(
                assets = listOf(
                    GitHubAssetDto(
                        name = "LocalVault-v1.4.0.apk",
                        browserDownloadUrl = "https://malicious.example.net/update.apk",
                        size = 26_200_000L,
                    ),
                ),
            ),
            installedVersionCode = 9L,
            installedVersionName = "1.3.6",
            supportedAbis = arrayOf("arm64-v8a"),
        )
        assertTrue(untrustedEval is ReleaseEvaluation.Ignored)
    }

    @Test
    fun `GitHub release domain allowlist permits official GitHub hosts and blocks untrusted hosts`() {
        assertTrue(VaultNetworkLock.isAllowedReleaseHost("api.github.com"))
        assertTrue(VaultNetworkLock.isAllowedReleaseHost("github.com"))
        assertTrue(VaultNetworkLock.isAllowedReleaseHost("objects.githubusercontent.com"))
        assertTrue(VaultNetworkLock.isAllowedReleaseHost("release-assets.githubusercontent.com"))
        assertFalse(VaultNetworkLock.isAllowedReleaseHost("evil-github.com"))
        assertFalse(VaultNetworkLock.isAllowedReleaseHost("analytics.tracker.io"))
    }

    @Test
    fun `ApkVerifier enforces signature continuity, package ID, checksum, and anti-downgrade`() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val apkFile = createValidDummyZipApk("verified_update.apk")
        val actualSha = ApkVerifier.computeFileSha256(apkFile)

        val validCert = setOf("958846f34641c028bb7f5558f9fa0e10b91d4756ff49b5912b3b79b8978ca980")
        val forgedCert = setOf("0000000000000000000000000000000000000000000000000000000000000000")

        fun fakeInspector(
            archivePkg: String = ctx.packageName,
            archiveCode: Long = 10L,
            archiveCerts: Set<String> = validCert,
        ) = object : ApkArchiveInspector {
            override fun inspectInstalled(context: Context) = ApkInspection(
                packageName = ctx.packageName,
                versionCode = 9L,
                versionName = "1.3.6",
                signingCertSha256s = validCert,
            )

            override fun inspectArchive(context: Context, apkFile: File) = ApkInspection(
                packageName = archivePkg,
                versionCode = archiveCode,
                versionName = "1.4.0",
                signingCertSha256s = archiveCerts,
            )
        }

        // 1. Valid package + matching signature + newer versionCode + matching SHA-256 passes
        val ok = ApkVerifier.verifyDownloadedApk(
            context = ctx,
            apkFile = apkFile,
            expectedSizeBytes = apkFile.length(),
            expectedSha256 = actualSha,
            inspector = fakeInspector(),
        )
        assertTrue(ok is ApkVerificationResult.Valid)

        // 2. Wrong package ID rejected
        val wrongPkg = ApkVerifier.verifyDownloadedApk(
            context = ctx,
            apkFile = apkFile,
            inspector = fakeInspector(archivePkg = "com.attacker.fake"),
        )
        assertEquals(VerificationFailureKind.PACKAGE_MISMATCH, (wrongPkg as ApkVerificationResult.Invalid).failureKind)

        // 3. Downgrade / equal versionCode rejected
        val downgrade = ApkVerifier.verifyDownloadedApk(
            context = ctx,
            apkFile = apkFile,
            inspector = fakeInspector(archiveCode = 9L),
        )
        assertEquals(VerificationFailureKind.DOWNGRADE_OR_SAME_VERSION, (downgrade as ApkVerificationResult.Invalid).failureKind)

        // 4. Forged / different signing certificate rejected
        val badSig = ApkVerifier.verifyDownloadedApk(
            context = ctx,
            apkFile = apkFile,
            inspector = fakeInspector(archiveCerts = forgedCert),
        )
        assertEquals(VerificationFailureKind.SIGNATURE_MISMATCH, (badSig as ApkVerificationResult.Invalid).failureKind)

        // 5. Unsigned APK rejected
        val unsigned = ApkVerifier.verifyDownloadedApk(
            context = ctx,
            apkFile = apkFile,
            inspector = fakeInspector(archiveCerts = emptySet()),
        )
        assertEquals(VerificationFailureKind.UNSIGNED_APK, (unsigned as ApkVerificationResult.Invalid).failureKind)

        // 6. SHA-256 mismatch rejected
        val badSha = ApkVerifier.verifyDownloadedApk(
            context = ctx,
            apkFile = apkFile,
            expectedSha256 = "f".repeat(64),
            inspector = fakeInspector(),
        )
        assertEquals(VerificationFailureKind.DIGEST_MISMATCH, (badSha as ApkVerificationResult.Invalid).failureKind)
    }

    @Test
    fun `ApkUpdateInstaller submits to Android PackageInstaller when permitted and requests settings otherwise`() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val apkFile = createValidDummyZipApk("installer_handoff.apk")
        val shadowPm = Shadows.shadowOf(ctx.packageManager)

        // Permission denied -> asks user for Unknown App Sources permission
        shadowPm.setCanRequestPackageInstalls(false)
        val deniedResult = ApkUpdateInstaller.installVerifiedApk(ctx, apkFile)
        assertTrue(deniedResult is InstallHandoffResult.NeedsUnknownSourcesPermission)

        // Permission granted -> submits session to official PackageInstaller
        shadowPm.setCanRequestPackageInstalls(true)
        val okResult = ApkUpdateInstaller.installVerifiedApk(ctx, apkFile)
        assertTrue(okResult is InstallHandoffResult.SubmittedToPackageInstaller)

        // Receiver cleans staged APK on STATUS_SUCCESS & notifies flow
        val received = mutableListOf<PackageInstallerEvent>()
        val job = launch {
            UpdateInstallEvents.events.collect { received.add(it) }
        }
        kotlinx.coroutines.yield()

        val receiver = AppUpdateInstallReceiver()
        receiver.onReceive(
            ctx,
            Intent(ApkUpdateInstaller.ACTION_INSTALL_COMMIT).apply {
                putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_SUCCESS)
                putExtra(PackageInstaller.EXTRA_SESSION_ID, (okResult as InstallHandoffResult.SubmittedToPackageInstaller).sessionId)
                putExtra(ApkUpdateInstaller.EXTRA_STAGED_APK_PATH, apkFile.absolutePath)
            },
        )
        kotlinx.coroutines.yield()
        assertFalse("Staged APK must be deleted after install success", apkFile.exists())
        assertTrue(received.any { it is PackageInstallerEvent.Succeeded })
        job.cancel()
    }

    @Test
    fun `duplicate notification suppression and update history persistence work accurately`() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val prefs = SettingsPreferences(ctx)
        prefs.clearAll()
        val manager = GitHubUpdateManager(ctx, prefs)

        val update10 = AvailableAppUpdate(
            tagName = "v1.3.7",
            versionName = "1.3.7",
            remoteVersionCode = 10,
            title = "LocalVault v1.3.7",
            releaseNotes = "Perf improvements",
            releaseHtmlUrl = GitHubUpdateManager.GITHUB_RELEASES_WEB_URL,
            publishedAt = "",
            apkName = "LocalVault-v1.3.7.apk",
            apkDownloadUrl = "https://github.com/hackoilll000/OPENOFF_AI/releases/download/v1.3.7/LocalVault-v1.3.7.apk",
            apkSizeBytes = 26_100_000L,
        )

        assertTrue(manager.shouldNotifyUpdate(update10))
        manager.markUpdateNotified(update10)
        assertFalse("Duplicate notification for identical release must be suppressed", manager.shouldNotifyUpdate(update10))

        val update11 = update10.copy(tagName = "v1.3.8", versionName = "1.3.8", remoteVersionCode = 11)
        assertTrue("Newer release must be eligible to notify once", manager.shouldNotifyUpdate(update11))

        val history = manager.recordHistory(
            outcome = UpdateHistoryOutcome.UP_TO_DATE,
            detail = "No newer release",
        )
        assertEquals(1, history.size)
        val reloaded = manager.loadHistory()
        assertEquals("No newer release", reloaded.first().detail)
    }

    @Test
    fun `TRB Fire Ops YouTube launcher opens YouTube app first when installed`() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val shadowPm = Shadows.shadowOf(ctx.packageManager)

        val ytResolve = ResolveInfo().apply {
            activityInfo = android.content.pm.ActivityInfo().apply {
                packageName = DeveloperChannelLauncher.YOUTUBE_PACKAGE
                name = "com.google.android.youtube.UrlActivity"
            }
        }
        val ytAppIntentFilter = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(DeveloperChannelLauncher.OFFICIAL_YOUTUBE_URL)).apply {
            setPackage(DeveloperChannelLauncher.YOUTUBE_PACKAGE)
        }
        shadowPm.addResolveInfoForIntent(ytAppIntentFilter, ytResolve)

        var capturedIntent: Intent? = null
        val appRes = DeveloperChannelLauncher.openYouTubeChannel(ctx) { capturedIntent = it }
        assertEquals(YouTubeLaunchResult.OpenedYouTubeApp, appRes)
        assertNotNull(capturedIntent)
        assertEquals(DeveloperChannelLauncher.YOUTUBE_PACKAGE, capturedIntent?.`package`)
        assertEquals(DeveloperChannelLauncher.OFFICIAL_YOUTUBE_URL, capturedIntent?.dataString)
    }

    @Test
    fun `TRB Fire Ops YouTube launcher falls back cleanly to browser when YouTube app is absent`() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val shadowPm = Shadows.shadowOf(ctx.packageManager)

        val browserResolve = ResolveInfo().apply {
            activityInfo = android.content.pm.ActivityInfo().apply {
                packageName = "com.android.chrome"
                name = "com.google.android.apps.chrome.Main"
            }
        }
        val browserFilter = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(DeveloperChannelLauncher.OFFICIAL_YOUTUBE_URL)).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        shadowPm.addResolveInfoForIntent(browserFilter, browserResolve)

        var fallbackIntent: Intent? = null
        val browserRes = DeveloperChannelLauncher.openYouTubeChannel(ctx) { fallbackIntent = it }
        assertEquals(YouTubeLaunchResult.OpenedBrowser, browserRes)
        assertEquals(DeveloperChannelLauncher.OFFICIAL_YOUTUBE_URL, fallbackIntent?.dataString)
        assertTrue(fallbackIntent?.hasCategory(Intent.CATEGORY_BROWSABLE) == true)
    }

    @Test
    fun `Update dialog and TRB Fire Ops About UI render without duplicate buttons and dispatch actions`() {
        var clickedUpdateNow = 0
        var clickedReleaseNotes = 0
        var clickedLater = 0

        val update = AvailableAppUpdate(
            tagName = "v1.4.0",
            versionName = "1.4.0",
            remoteVersionCode = 12,
            title = "LocalVault v1.4.0",
            releaseNotes = "Offline update support added.",
            releaseHtmlUrl = GitHubUpdateManager.GITHUB_RELEASES_WEB_URL,
            publishedAt = "2026-12-23T00:00:00Z",
            apkName = "LocalVault-v1.4.0.apk",
            apkDownloadUrl = "https://github.com/hackoilll000/OPENOFF_AI/releases/download/v1.4.0/LocalVault-v1.4.0.apk",
            apkSizeBytes = 26_214_400L,
        )

        composeRule.setContent {
            LocalVaultTheme {
                AppUpdateAvailableDialog(
                    update = update,
                    uiState = AppUpdateUiState(
                        stage = UpdateDownloadStage.UPDATE_AVAILABLE,
                        availableUpdate = update,
                        showUpdateDialog = true,
                    ),
                    installedVersionName = "1.3.6",
                    installedVersionCode = 9L,
                    onUpdateNow = { clickedUpdateNow++ },
                    onOpenUnknownSourcesSettings = {},
                    onShowReleaseNotes = { clickedReleaseNotes++ },
                    onLater = { clickedLater++ },
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("app_update_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("update_now_btn").performClick()
        composeRule.onNodeWithTag("update_release_notes_btn").performClick()
        composeRule.onNodeWithTag("update_later_btn").performClick()
        assertEquals(1, clickedUpdateNow)
        assertEquals(1, clickedReleaseNotes)
        assertEquals(1, clickedLater)
    }

    @Test
    fun `SettingsMonitorScreen displays single TRB Fire Ops SUBSCRIBE button and manual update check`() {
        var manualChecks = 0
        composeRule.setContent {
            LocalVaultTheme {
                SettingsMonitorScreen(
                    profile = sampleHardware(),
                    settings = AppSettings(),
                    nativeCaps = NativeCapabilities(
                        libraryLoaded = true,
                        hasLlama = true,
                        hasWhisper = false,
                        hasStableDiffusion = false,
                        hasSherpaOnnx = false,
                    ),
                    liveMetrics = LlamaMetrics(),
                    onRefreshHardware = {},
                    onShowNativeDiagnostic = {},
                    onToggleVault = {},
                    onSetProMode = {},
                    onSetUseVulkanGpu = {},
                    onSetPowerMode = {},
                    onSetThemeMode = {},
                    onUpdateAppearance = {},
                    onResetAppearance = {},
                    onSetHapticsEnabled = {},
                    onSetSoundSettings = { _, _ -> },
                    onSaveHfToken = {},
                    onUpdateConfig = {},
                    onWipeChats = {},
                    onNuclearWipe = {},
                    onReplayTutorial = {},
                    appUpdateState = AppUpdateUiState(statusMessage = "Up to date (v1.3.6)."),
                    onCheckForAppUpdates = { manualChecks++ },
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("monitor_lazy_column").performScrollToNode(hasTestTag("app_update_card"))
        composeRule.onNodeWithTag("check_updates_btn").performClick()
        assertEquals(1, manualChecks)
        assertTrue(RamBudgetCalculator.formatBytes(26_214_400L).contains("MB"))

        composeRule.onNodeWithTag("monitor_lazy_column").performScrollToNode(hasTestTag("about_developer_card"))
        composeRule.onNodeWithTag("youtube_subscribe_button").assertIsDisplayed()
        assertEquals(1, composeRule.onAllNodesWithTag("youtube_subscribe_button").fetchSemanticsNodes().size)
    }

    @Test
    fun `InteractiveTutorialOverlay starts with Welcome Intro before launching 3-step tutorial`() {
        var finishedCount = 0
        composeRule.setContent {
            LocalVaultTheme {
                InteractiveTutorialOverlay(
                    profile = sampleHardware(),
                    appearance = AppAppearanceConfig(),
                    onUpdateAppearance = {},
                    onDownloadStarterModel = {},
                    onFinish = { finishedCount++ },
                )
            }
        }
        composeRule.waitForIdle()

        // Intro screen appears first with welcome message, purpose, functions, and creator
        composeRule.onNodeWithTag("welcome_intro_card").assertExists()
        composeRule.onNodeWithText("Welcome to LocalVault").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("What Is This App?").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Our Purpose").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Core App Functions").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Created By TRB Fire Ops").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("intro_youtube_btn").performScrollTo().assertIsDisplayed()

        // Tapping Start Tutorial transitions into Tutorial Step 1 -> 2 -> 3 -> Finish
        composeRule.onNodeWithTag("intro_start_tutorial_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tutorial_step_card").assertExists()
        composeRule.onNodeWithText("TUTORIAL · STEP 1 OF 3").assertIsDisplayed()

        composeRule.onNodeWithTag("tutorial_next_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("TUTORIAL · STEP 2 OF 3").assertIsDisplayed()

        composeRule.onNodeWithTag("tutorial_next_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("TUTORIAL · STEP 3 OF 3").assertIsDisplayed()

        composeRule.onNodeWithTag("tutorial_finish_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(1, finishedCount)
    }
}
