package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.audio.UiSoundEffects
import com.example.core.engines.CompanionPreflightReport
import com.example.core.engines.CompanionRequirement
import com.example.core.feedback.FeedbackController
import com.example.core.nativebridge.LlamaEngine
import com.example.core.performance.LocalUiPerformanceProfile
import com.example.core.performance.UiPerformanceProfile
import com.example.core.update.AppUpdateWorker
import com.example.domain.model.AppAppearanceConfig
import com.example.ui.components.AppUpdateAvailableDialog
import com.example.ui.components.CompanionPreflightDialog
import com.example.ui.components.GuardrailBlockedDialog
import com.example.ui.components.GunmetalButton
import com.example.ui.components.GunmetalOutlinedButton
import com.example.ui.components.InteractiveTutorialOverlay
import com.example.ui.components.ReleaseNotesDialog
import com.example.ui.components.UpdateHistoryDialog
import com.example.ui.components.WatchdogRecoveryDialog
import com.example.ui.components.WhatsNewSheet
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.HubScreen
import com.example.ui.screens.SettingsMonitorScreen
import com.example.ui.screens.StudioScreen
import com.example.ui.screens.VaultScreen
import com.example.ui.theme.AppThemeEngine
import com.example.ui.theme.LocalVaultTheme
import com.example.ui.theme.VaultTheme
import com.example.ui.viewmodel.MainViewModel
import com.example.widget.LocalVaultWidgetProvider
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

private enum class LocalVaultTab(
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String,
) {
    CHAT(R.string.tab_chat, Icons.Rounded.ChatBubble, Icons.Outlined.ChatBubbleOutline, "nav_chat"),
    STUDIO(R.string.tab_studio, Icons.Rounded.AutoAwesome, Icons.Outlined.AutoAwesome, "nav_studio"),
    HUB(R.string.tab_hub, Icons.Rounded.Explore, Icons.Outlined.Explore, "nav_hub"),
    VAULT(R.string.tab_vault, Icons.Rounded.Inventory2, Icons.Outlined.Inventory2, "nav_vault"),
    MONITOR(R.string.tab_settings, Icons.Rounded.Tune, Icons.Outlined.Tune, "nav_monitor"),
}

class MainActivity : ComponentActivity() {

    private val pendingNavTab = MutableStateFlow<LocalVaultTab?>(null)
    private var activeVm: MainViewModel? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        // Android 12+ SplashScreen API with crisp <= 220ms fade-out (matte Gunmetal Cream, zero white flash)
        val splash = installSplashScreen()
        splash.setOnExitAnimationListener { splashViewProvider ->
            runCatching {
                splashViewProvider.view.animate()
                    .alpha(0f)
                    .setDuration(200L)
                    .withEndAction { splashViewProvider.remove() }
                    .start()
            }.onFailure { splashViewProvider.remove() }
        }

        super.onCreate(savedInstanceState)

        runCatching {
            val darkStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            enableEdgeToEdge(statusBarStyle = darkStyle, navigationBarStyle = darkStyle)
        }

        val initResult = runCatching {
            ViewModelProvider(this)[MainViewModel::class.java]
        }
        activeVm = initResult.getOrNull()
        handleIncomingIntent(intent, activeVm)

        val previousCrashFile = runCatching { File(filesDir, LocalVaultApplication.CRASH_LOG_FILE) }.getOrNull()
        val previousCrash = previousCrashFile?.takeIf { it.exists() }?.runCatching { readText() }?.getOrNull()

        setContent {
            val vm = initResult.getOrNull()
            val appSettingsState = vm?.settings?.collectAsStateWithLifecycle()
            val appearance = appSettingsState?.value?.appearance ?: AppAppearanceConfig()
            val perfSnapshot by UiPerformanceProfile.state.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val isDarkNow = AppThemeEngine.isDarkForMode(appearance.themeMode, systemDark)

            LaunchedEffect(isDarkNow) {
                runCatching {
                    val style = if (isDarkNow) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                        )
                    }
                    enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                }
            }

            CompositionLocalProvider(LocalUiPerformanceProfile provides perfSnapshot) {
                LocalVaultTheme(appearance = appearance) {
                    var dismissedCrash by remember { mutableStateOf(false) }
                    if (vm == null) {
                        val err = initResult.exceptionOrNull()
                        CrashDiagnosticScreen(
                            title = "Startup Diagnostic",
                            trace = "${err?.javaClass?.name}: ${err?.message}\n\n${err?.stackTraceToString().orEmpty()}",
                            onContinue = { recreate() },
                            continueLabel = "Retry Launch",
                        )
                    } else if (!previousCrash.isNullOrBlank() && !dismissedCrash) {
                        CrashDiagnosticScreen(
                            title = "Previous Crash Log",
                            trace = previousCrash,
                            onContinue = {
                                runCatching { previousCrashFile.delete() }
                                dismissedCrash = true
                            },
                            continueLabel = "Clear & Open App",
                        )
                    } else {
                        LocalVaultApp(
                            viewModel = vm,
                            pendingNavTab = pendingNavTab,
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent, activeVm)
    }

    private fun handleIncomingIntent(intent: Intent?, vm: MainViewModel?) {
        if (intent == null || vm == null) return
        when (intent.action) {
            LocalVaultWidgetProvider.ACTION_NEW_CHAT -> {
                vm.createNewChat()
                pendingNavTab.value = LocalVaultTab.CHAT
            }
            LocalVaultWidgetProvider.ACTION_OPEN_MODELS -> {
                pendingNavTab.value = LocalVaultTab.HUB
            }
            LocalVaultWidgetProvider.ACTION_QUICK_VOICE -> {
                pendingNavTab.value = LocalVaultTab.CHAT
                vm.triggerQuickVoice()
            }
            Intent.ACTION_SEND -> {
                if (intent.type?.startsWith("text/") == true) {
                    val shared = intent.getStringExtra(Intent.EXTRA_TEXT)
                    if (!shared.isNullOrBlank()) {
                        vm.setSharedIncomingText(shared)
                        pendingNavTab.value = LocalVaultTab.CHAT
                    }
                }
            }
            AppUpdateWorker.ACTION_OPEN_APP_UPDATE -> {
                pendingNavTab.value = LocalVaultTab.MONITOR
                vm.openUpdateDialogIfAvailable()
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing) {
            LlamaEngine.stopGeneration()
            com.example.core.nativebridge.NativeEngineBridge.cancelActive()
        }
        super.onDestroy()
    }
}

@Composable
private fun CrashDiagnosticScreen(
    title: String,
    trace: String,
    onContinue: () -> Unit,
    continueLabel: String,
) {
    val colors = VaultTheme.colors
    val context = LocalContext.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = colors.card,
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(title, style = MaterialTheme.typography.headlineMedium, color = colors.inkPrimary)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "Stored locally only (zero telemetry). Share or clear below.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.slateSecondary,
                )
                Spacer(modifier = Modifier.height(12.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.sandSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp),
                ) {
                    Text(
                        text = trace.take(4000),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.inkPrimary,
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp),
                    )
                }
                Spacer(modifier = Modifier.height(14.dp))
                Row(modifier = Modifier.fillMaxWidth()) {
                    GunmetalOutlinedButton(
                        text = "Copy Log",
                        onClick = {
                            context.getSystemService(ClipboardManager::class.java)
                                ?.setPrimaryClip(ClipData.newPlainText("LocalVault Crash Log", trace))
                        },
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(modifier = Modifier.padding(4.dp))
                    GunmetalButton(
                        text = continueLabel,
                        onClick = onContinue,
                        modifier = Modifier.weight(1.2f),
                    )
                }
            }
        }
    }
}

@Composable
private fun LocalVaultApp(
    viewModel: MainViewModel,
    pendingNavTab: MutableStateFlow<LocalVaultTab?>,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val perf = LocalUiPerformanceProfile.current
    val profile by viewModel.hardwareProfile.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val installedModels by viewModel.installedModels.collectAsStateWithLifecycle()
    val studioArtifacts by viewModel.studioArtifacts.collectAsStateWithLifecycle()
    val downloadTasks by viewModel.downloadTasks.collectAsStateWithLifecycle()
    val hubState by viewModel.hubState.collectAsStateWithLifecycle()
    val colors = VaultTheme.colors
    val chatState by viewModel.chatState.collectAsStateWithLifecycle()
    val messages by viewModel.chatMessages.collectAsStateWithLifecycle()
    val sessions by viewModel.chatSessions.collectAsStateWithLifecycle()
    val liveGgufMeta by viewModel.activeGgufMetadata.collectAsStateWithLifecycle()
    val activeStopSeqs by viewModel.activeStopSequences.collectAsStateWithLifecycle()
    val quarantinedAlert by viewModel.quarantinedAlert.collectAsStateWithLifecycle()
    val quarantinedIds by viewModel.quarantinedIds.collectAsStateWithLifecycle()
    val guardrailDecision by viewModel.lastGuardrailDecision.collectAsStateWithLifecycle()
    val isBenchmarking by viewModel.isBenchmarking.collectAsStateWithLifecycle()
    val toast by viewModel.toastMessage.collectAsStateWithLifecycle()
    val undoDeletedChat by viewModel.undoDeletedChat.collectAsStateWithLifecycle()
    val sharedIncomingText by viewModel.sharedIncomingText.collectAsStateWithLifecycle()
    val quickVoiceTrigger by viewModel.quickVoiceTrigger.collectAsStateWithLifecycle()
    val liveNativeMetrics by viewModel.liveNativeMetrics.collectAsStateWithLifecycle()
    val nativeCaps by viewModel.nativeCapabilities.collectAsStateWithLifecycle()
    val nativeDiagnosticError by viewModel.nativeDiagnosticError.collectAsStateWithLifecycle()
    val slotSnapshot by viewModel.slotSnapshot.collectAsStateWithLifecycle()
    val speechCaptureState by viewModel.speechCaptureState.collectAsStateWithLifecycle()
    val voiceErrorBanner by viewModel.voiceErrorBanner.collectAsStateWithLifecycle()
    val studioState by viewModel.studioState.collectAsStateWithLifecycle()
    val pipelineState by viewModel.pipelineState.collectAsStateWithLifecycle()
    val pipelineLifecycleLog by viewModel.pipelineLifecycleLog.collectAsStateWithLifecycle()
    val mmapTelemetry by viewModel.mmapTelemetry.collectAsStateWithLifecycle()
    val preflightReports by viewModel.preflightReports.collectAsStateWithLifecycle()
    val preflightMissingCompanions by viewModel.preflightMissingCompanions.collectAsStateWithLifecycle()
    val liveDetectorModelId by viewModel.liveDetectorModelId.collectAsStateWithLifecycle()
    val liveDetectorStatus by viewModel.liveDetectorStatus.collectAsStateWithLifecycle()
    val liveDetectorLoading by viewModel.liveDetectorLoading.collectAsStateWithLifecycle()
    val appUpdateState by viewModel.appUpdateState.collectAsStateWithLifecycle()
    val requestedTab by pendingNavTab.collectAsStateWithLifecycle()

    val unknownSourcesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) {
        viewModel.retryInstallerAfterPermissionGranted()
    }

    var pendingAttachTarget by remember { mutableStateOf<Pair<CompanionPreflightReport, CompanionRequirement>?>(null) }
    val companionAttachLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        val pair = pendingAttachTarget
        pendingAttachTarget = null
        if (uri != null && pair != null) {
            viewModel.attachLocalCompanionFile(
                report = pair.first,
                targetRelativePath = pair.second.targetRelativePath,
                uri = uri,
            )
        }
    }

    var currentTab by rememberSaveable { mutableStateOf(LocalVaultTab.CHAT) }
    var forceReplayTutorial by rememberSaveable { mutableStateOf(false) }
    var showWhatsNew by rememberSaveable { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    // Automatically check GitHub Releases when opening Settings (Monitor) tab
    LaunchedEffect(currentTab) {
        if (currentTab == LocalVaultTab.MONITOR) {
            viewModel.onMonitorSettingsOpened()
        }
    }

    // Switch tab from launcher shortcuts, widget taps, or ACTION_SEND share intents
    LaunchedEffect(requestedTab) {
        requestedTab?.let { target ->
            currentTab = target
            pendingNavTab.value = null
        }
    }

    // One-time "What's New" sheet after app upgrade (only for returning users)
    LaunchedEffect(settings.onboardingDone, settings.lastSeenVersionCode) {
        if (settings.onboardingDone && settings.lastSeenVersionCode in 1 until BuildConfig.VERSION_CODE) {
            showWhatsNew = true
        } else if (settings.onboardingDone && settings.lastSeenVersionCode == 0) {
            viewModel.markWhatsNewSeen(BuildConfig.VERSION_CODE)
        }
    }

    LaunchedEffect(toast) {
        val msg = toast ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeToast()
    }

    // 5-second Undo Snackbar after deleting a conversation
    LaunchedEffect(undoDeletedChat) {
        val pending = undoDeletedChat ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = "Deleted \"${pending.title.take(24)}\"",
            actionLabel = "Undo",
            duration = SnackbarDuration.Short,
        )
        if (result == SnackbarResult.ActionPerformed) {
            viewModel.restoreDeletedChat()
        } else {
            viewModel.dismissUndoDeletedChat()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize().background(colors.background)) {
            val useRail = maxWidth >= 680.dp

            Scaffold(
                containerColor = colors.background,
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = {
                    SnackbarHost(hostState = snackbarHostState) { data ->
                        val msg = data.visuals.message
                        val isError = remember(msg) {
                            msg.contains("error", ignoreCase = true) ||
                                msg.contains("failed", ignoreCase = true) ||
                                msg.contains("cannot", ignoreCase = true) ||
                                msg.contains("missing", ignoreCase = true) ||
                                msg.contains("blocked", ignoreCase = true) ||
                                msg.contains("not compiled", ignoreCase = true) ||
                                msg.contains("corrupt", ignoreCase = true)
                        }
                        val bg = if (isError) colors.blockedBg else colors.card
                        val borderCol = if (isError) colors.blockedFg.copy(alpha = 0.55f) else colors.border
                        val fg = if (isError) (if (colors.isDark) colors.inkPrimary else colors.blockedFg) else colors.inkPrimary
                        val iconTint = if (isError) colors.blockedFg else colors.accentTeal
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = bg,
                            border = BorderStroke(1.dp, borderCol),
                            shadowElevation = if (perf.isUltraLite) 0.dp else 6.dp,
                            modifier = Modifier
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                                .fillMaxWidth()
                                .testTag("app_snackbar"),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            ) {
                                Icon(
                                    imageVector = if (isError) Icons.Rounded.WarningAmber else Icons.Rounded.Info,
                                    contentDescription = if (isError) "Error" else "Notice",
                                    tint = iconTint,
                                )
                                Spacer(modifier = Modifier.padding(horizontal = 5.dp))
                                Text(
                                    text = msg,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = fg,
                                    modifier = Modifier.weight(1f),
                                )
                                data.visuals.actionLabel?.let { actionLabel ->
                                    TextButton(onClick = { data.performAction() }) {
                                        Text(
                                            text = actionLabel,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = if (isError) colors.blockedFg else colors.actionBg,
                                        )
                                    }
                                }
                            }
                        }
                    }
                },
                bottomBar = {
                    if (!useRail) {
                        Column {
                            HorizontalDivider(thickness = 1.dp, color = colors.border)
                            NavigationBar(
                                containerColor = colors.card,
                                tonalElevation = 0.dp,
                                windowInsets = WindowInsets.navigationBars,
                            ) {
                                LocalVaultTab.entries.forEach { tab ->
                                    val selected = tab == currentTab
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = {
                                            if (currentTab != tab) {
                                                FeedbackController.onToggle(view)
                                                UiSoundEffects.playSoftTick(context)
                                                currentTab = tab
                                            }
                                        },
                                        icon = {
                                            if (perf.allowSprings) {
                                                val iconScale by animateFloatAsState(
                                                    targetValue = if (selected) 1.08f else 1f,
                                                    animationSpec = perf.floatPressSpec(),
                                                    label = "nav_icon_scale_${tab.name}",
                                                )
                                                Icon(
                                                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                    contentDescription = stringResource(id = tab.labelRes),
                                                    modifier = Modifier.graphicsLayer {
                                                        scaleX = iconScale
                                                        scaleY = iconScale
                                                    },
                                                )
                                            } else {
                                                Icon(
                                                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                    contentDescription = stringResource(id = tab.labelRes),
                                                )
                                            }
                                        },
                                        label = { Text(stringResource(id = tab.labelRes), maxLines = 1) },
                                        colors = NavigationBarItemDefaults.colors(
                                            selectedIconColor = colors.actionFg,
                                            selectedTextColor = colors.inkPrimary,
                                            indicatorColor = colors.actionBg,
                                            unselectedIconColor = colors.slateSecondary,
                                            unselectedTextColor = colors.slateSecondary,
                                        ),
                                        modifier = Modifier.testTag(tab.tag),
                                    )
                                }
                            }
                        }
                    }
                },
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    if (useRail) {
                        NavigationRail(
                            containerColor = colors.card,
                            modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars),
                        ) {
                            LocalVaultTab.entries.forEach { tab ->
                                val selected = tab == currentTab
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = {
                                        if (currentTab != tab) {
                                            FeedbackController.onToggle(view)
                                            UiSoundEffects.playSoftTick(context)
                                            currentTab = tab
                                        }
                                    },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = stringResource(id = tab.labelRes),
                                        )
                                    },
                                    label = { Text(stringResource(id = tab.labelRes)) },
                                    colors = NavigationRailItemDefaults.colors(
                                        selectedIconColor = colors.actionFg,
                                        selectedTextColor = colors.inkPrimary,
                                        indicatorColor = colors.actionBg,
                                        unselectedIconColor = colors.slateSecondary,
                                        unselectedTextColor = colors.slateSecondary,
                                    ),
                                    modifier = Modifier.testTag(tab.tag),
                                )
                            }
                        }
                    }

                    val tabStateHolder = rememberSaveableStateHolder()
                    val renderTab: @Composable (LocalVaultTab) -> Unit = { tab ->
                        tabStateHolder.SaveableStateProvider(key = tab.name) {
                            when (tab) {
                            LocalVaultTab.CHAT -> ChatScreen(
                                messages = messages,
                                sessions = sessions,
                                pinnedSessionIds = settings.pinnedSessionIds,
                                savedDraft = settings.sessionDrafts[chatState.sessionId].orEmpty(),
                                sharedIncomingText = sharedIncomingText,
                                quickVoiceTrigger = quickVoiceTrigger,
                                chatState = chatState,
                                installedModels = installedModels,
                                activeModelId = chatState.loadedModelId ?: settings.activeModelId,
                                multiModelSlots = slotSnapshot,
                                speechCaptureState = speechCaptureState,
                                voiceErrorBanner = voiceErrorBanner,
                                useSystemDefaultTts = settings.useSystemDefaultTts,
                                useSystemDefaultStt = settings.useSystemDefaultStt,
                                vaultLocked = settings.vaultLocked,
                                thinkingMode = settings.inferenceConfig.thinkingMode,
                                inferenceConfig = settings.inferenceConfig,
                                liveGgufMetadata = liveGgufMeta,
                                activeStopSequences = activeStopSeqs,
                                recommendedMaxCtx = LlamaEngine.recommendedMaxCtx(profile.totalRamBytes, profile.availableRamBytes),
                                hasNativeEngine = nativeCaps.hasLlama,
                                liveMetrics = liveNativeMetrics,
                                onToggleVault = { viewModel.setVaultLocked(!settings.vaultLocked) },
                                onToggleThinking = {
                                    viewModel.updateInferenceConfig(
                                        settings.inferenceConfig.copy(thinkingMode = !settings.inferenceConfig.thinkingMode),
                                    )
                                },
                                onSelectModel = viewModel::loadModel,
                                onSaveInferenceConfig = viewModel::updateInferenceConfig,
                                onSaveModelSystemPrompt = viewModel::updateModelSystemPrompt,
                                onSaveModelEnginePreference = viewModel::updateModelEnginePreference,
                                onNewChat = viewModel::createNewChat,
                                onSelectSession = viewModel::selectChatSession,
                                onRenameSession = viewModel::renameChatSession,
                                onTogglePinSession = viewModel::togglePinSession,
                                onDeleteSession = viewModel::deleteChatSession,
                                onExportSession = viewModel::exportChatSession,
                                onSaveDraft = viewModel::saveDraft,
                                onConsumeSharedText = viewModel::consumeSharedIncomingText,
                                onConsumeQuickVoice = viewModel::consumeQuickVoiceTrigger,
                                onToggleOfflineVoice = { fallback -> viewModel.startOrToggleOfflineVoiceInput(fallback) },
                                onStopOfflineVoice = viewModel::stopOfflineVoiceInput,
                                onClearVoiceTranscript = viewModel::consumeVoiceTranscript,
                                onDismissVoiceError = viewModel::dismissVoiceError,
                                onRegenerateLast = viewModel::regenerateLastResponse,
                                onEditMessage = viewModel::editAndResendMessage,
                                onAttachImage = viewModel::attachImage,
                                onSend = viewModel::sendMessage,
                                onStop = viewModel::stopGeneration,
                                onSpeak = viewModel::speakText,
                                onGoToHub = { currentTab = LocalVaultTab.HUB },
                            )

                            LocalVaultTab.STUDIO -> StudioScreen(
                                profile = profile,
                                artifacts = studioArtifacts,
                                vaultLocked = settings.vaultLocked,
                                hasStableDiffusion = nativeCaps.hasStableDiffusion,
                                installedModels = installedModels,
                                downloadTasks = downloadTasks,
                                resolvingPresetKey = hubState.resolvingPresetKey,
                                pipelineState = pipelineState,
                                pipelineLifecycleLog = pipelineLifecycleLog,
                                executionPolicy = settings.executionMemoryPolicy,
                                studioState = studioState,
                                onToggleVault = { viewModel.setVaultLocked(!settings.vaultLocked) },
                                onGenerate = viewModel::requestStudioGeneration,
                                onCancelGeneration = viewModel::cancelStudioGeneration,
                                onDismissError = viewModel::dismissStudioError,
                                onDownloadPreset = viewModel::downloadRecommendedPreset,
                                onPauseDownload = viewModel::pauseDownload,
                                onRetryDownload = viewModel::retryDownload,
                                onCancelDownload = viewModel::cancelDownload,
                                onOpenVault = { currentTab = LocalVaultTab.VAULT },
                                onOpenHubForModel = { categoryKey, query ->
                                    viewModel.openHubForRecommendation(categoryKey, query)
                                    currentTab = LocalVaultTab.HUB
                                },
                                onApplyPipelinePreset = viewModel::applyPipelinePreset,
                                onSetPipelineExecutionMode = viewModel::setPipelineExecutionMode,
                                onTogglePipelineStep = viewModel::togglePipelineStep,
                                onMovePipelineStep = viewModel::movePipelineStep,
                                onRemovePipelineStep = viewModel::removePipelineStep,
                                onAddPipelineStep = viewModel::addPipelineStep,
                                onAssignModelToPipelineStep = viewModel::assignModelToPipelineStep,
                                onRunPipeline = viewModel::runPipeline,
                                liveDetectorModelId = liveDetectorModelId,
                                liveDetectorStatus = liveDetectorStatus,
                                liveDetectorLoading = liveDetectorLoading,
                                onSelectLiveDetectorModel = viewModel::loadLiveDetectorModel,
                                onAnalyzeLiveFrame = viewModel::analyzeLiveCameraFrame,
                            )

                            LocalVaultTab.HUB -> HubScreen(
                                hubState = hubState,
                                profile = profile,
                                installedModels = installedModels,
                                downloadTasks = downloadTasks,
                                vaultLocked = settings.vaultLocked,
                                onToggleVault = { viewModel.setVaultLocked(!settings.vaultLocked) },
                                onQueryChange = viewModel::updateHubQuery,
                                onCategorySelect = viewModel::selectHubCategory,
                                onSearch = viewModel::searchHub,
                                onToggleRepo = viewModel::toggleRepoExpansion,
                                onInspectHeader = viewModel::inspectRemoteGguf,
                                onDownload = viewModel::startDownload,
                                onDownloadPreset = viewModel::downloadRecommendedPreset,
                                onRetryDownload = viewModel::retryDownload,
                                onPauseDownload = viewModel::pauseDownload,
                                onCancelDownload = viewModel::cancelDownload,
                                onDismissDownload = viewModel::dismissDownload,
                                onImportLocalUri = viewModel::importLocalModel,
                                onOpenVault = { currentTab = LocalVaultTab.VAULT },
                                onOpenSettings = { currentTab = LocalVaultTab.MONITOR },
                                onBrowsePreset = viewModel::openHubForRecommendation,
                                evaluateFit = viewModel::evaluateModelFit,
                            )

                            LocalVaultTab.VAULT -> VaultScreen(
                                installedModels = installedModels,
                                loadedModelId = chatState.loadedModelId ?: settings.activeModelId,
                                quarantinedIds = quarantinedIds,
                                isModelLoading = chatState.isModelLoading,
                                isBenchmarking = isBenchmarking,
                                vaultLocked = settings.vaultLocked,
                                inferenceConfig = settings.inferenceConfig,
                                recommendedMaxCtx = LlamaEngine.recommendedMaxCtx(profile.totalRamBytes, profile.availableRamBytes),
                                preflightReports = preflightReports,
                                onRepairCompanions = viewModel::inspectModelCompanions,
                                onToggleVault = { viewModel.setVaultLocked(!settings.vaultLocked) },
                                onLoadModel = viewModel::loadModel,
                                onUnloadModel = viewModel::unloadModel,
                                onBenchmark = viewModel::runBenchmark,
                                onSaveSystemPrompt = viewModel::updateModelSystemPrompt,
                                onSaveEnginePreference = viewModel::updateModelEnginePreference,
                                onSaveInferenceConfig = viewModel::updateInferenceConfig,
                                onDeleteModel = viewModel::deleteModel,
                                onImportLocal = viewModel::importLocalModel,
                                onGoToHub = { currentTab = LocalVaultTab.HUB },
                                evaluateFit = viewModel::evaluateModelFit,
                            )

                            LocalVaultTab.MONITOR -> SettingsMonitorScreen(
                                profile = profile,
                                settings = settings,
                                nativeCaps = nativeCaps,
                                liveMetrics = liveNativeMetrics,
                                slotSnapshot = slotSnapshot,
                                installedModels = installedModels,
                                mmapTelemetry = mmapTelemetry,
                                onRefreshHardware = viewModel::refreshHardwareProfile,
                                onShowNativeDiagnostic = viewModel::showNativeDiagnostic,
                                onToggleVault = { viewModel.setVaultLocked(!settings.vaultLocked) },
                                onSetProMode = viewModel::setProMode,
                                onSetUseVulkanGpu = viewModel::setUseVulkanGpu,
                                onSetPowerMode = viewModel::setPowerMode,
                                onSetThemeMode = viewModel::setThemeMode,
                                onUpdateAppearance = viewModel::updateAppearance,
                                onResetAppearance = viewModel::resetAppearanceToDefault,
                                onSetHapticsEnabled = viewModel::setHapticsEnabled,
                                onSetSoundSettings = viewModel::setSoundSettings,
                                onSaveHfToken = viewModel::saveHfToken,
                                onUpdateConfig = viewModel::updateInferenceConfig,
                                onWipeChats = viewModel::wipeChatsOnly,
                                onNuclearWipe = viewModel::fullNuclearWipe,
                                onReplayTutorial = {
                                    UiSoundEffects.playStepChime(context)
                                    forceReplayTutorial = true
                                },
                                onToggleDisableGuardrail = viewModel::setDisableRamGuardrail,
                                onSelectExecutionPolicy = viewModel::setExecutionMemoryPolicy,
                                onToggleTtsAutoUnload = viewModel::setTtsAutoUnload,
                                onToggleLowRamFallback = viewModel::setLowRamAutoFallback,
                                onAssignSlotModel = viewModel::assignModelToSlot,
                                onUnloadSlotModel = viewModel::unloadSlot,
                                onToggleUseSystemDefaultTts = viewModel::setUseSystemDefaultTts,
                                onToggleUseSystemDefaultStt = viewModel::setUseSystemDefaultStt,
                                onOptimizeAppNow = viewModel::optimizeAppNow,
                                appUpdateState = appUpdateState,
                                onCheckForAppUpdates = {
                                    viewModel.checkForAppUpdates(manual = true, openDialogIfAvailable = true)
                                },
                                onOpenUpdateDialog = viewModel::openUpdateDialogIfAvailable,
                                onShowUpdateReleaseNotes = { viewModel.setShowReleaseNotesDialog(true) },
                                onShowUpdateHistory = { viewModel.setShowUpdateHistorySheet(true) },
                                onToggleAutoUpdate = viewModel::setAutoUpdateEnabled,
                            )
                            }
                        }
                    }
                    if (!perf.allowAnimations || perf.transitionMs == 0) {
                        Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                            renderTab(currentTab)
                        }
                    } else {
                        AnimatedContent(
                            targetState = currentTab,
                            transitionSpec = {
                                val dur = perf.transitionMs
                                if (perf.allowSprings) {
                                    fadeIn(tween(dur, easing = FastOutSlowInEasing)) togetherWith
                                        fadeOut(tween((dur * 0.65f).toInt().coerceAtLeast(60), easing = FastOutSlowInEasing))
                                } else {
                                    fadeIn(tween(dur)) togetherWith fadeOut(tween(dur))
                                }
                            },
                            modifier = Modifier.weight(1f).fillMaxSize(),
                            label = "tab_transition",
                        ) { tab ->
                            renderTab(tab)
                        }
                    }
                }
            }
        }

        // Welcome Intro followed by 3-step skippable tutorial (first launch or Replay from Monitor)
        if (forceReplayTutorial) {
            androidx.activity.compose.BackHandler(enabled = true) {
                forceReplayTutorial = false
            }
        }
        AnimatedVisibility(
            visible = !settings.onboardingDone || forceReplayTutorial,
            enter = if (perf.allowAnimations) fadeIn(tween(perf.transitionMs)) else androidx.compose.animation.EnterTransition.None,
            exit = if (perf.allowAnimations) fadeOut(tween(perf.transitionMs)) else androidx.compose.animation.ExitTransition.None,
        ) {
            InteractiveTutorialOverlay(
                profile = profile,
                appearance = settings.appearance,
                onUpdateAppearance = viewModel::updateAppearance,
                onDownloadStarterModel = { starterFile ->
                    if (settings.vaultLocked) viewModel.setVaultLocked(false)
                    viewModel.startDownload(starterFile)
                    forceReplayTutorial = false
                    viewModel.completeOnboarding()
                    viewModel.markWhatsNewSeen(BuildConfig.VERSION_CODE)
                    currentTab = LocalVaultTab.HUB
                },
                onFinish = {
                    forceReplayTutorial = false
                    viewModel.completeOnboarding()
                    viewModel.markWhatsNewSeen(BuildConfig.VERSION_CODE)
                },
            )
        }
    }

    if (showWhatsNew) {
        WhatsNewSheet(
            versionName = BuildConfig.VERSION_NAME,
            onDismiss = {
                showWhatsNew = false
                viewModel.markWhatsNewSeen(BuildConfig.VERSION_CODE)
            },
        )
    }

    quarantinedAlert?.let { alert ->
        WatchdogRecoveryDialog(
            quarantine = alert,
            onSafeMode = { viewModel.clearWatchdogAlert(clearQuarantine = false) },
            onClearAndRetry = { viewModel.clearWatchdogAlert(clearQuarantine = true) },
        )
    }

    guardrailDecision?.let { (modelName, decision) ->
        GuardrailBlockedDialog(
            modelName = modelName,
            decision = decision,
            onDismiss = viewModel::dismissGuardrailDialog,
            onLoadAnyway = viewModel::confirmLoadAnyway,
        )
    }

    nativeDiagnosticError?.let { trace ->
        CrashDiagnosticScreen(
            title = "Native Engine Diagnostic",
            trace = trace,
            onContinue = viewModel::dismissNativeDiagnostic,
            continueLabel = "Close",
        )
    }

    preflightMissingCompanions?.let { report ->
        CompanionPreflightDialog(
            report = report,
            onDownloadMissing = { viewModel.downloadMissingCompanions(report) },
            onAttachLocal = { req ->
                pendingAttachTarget = report to req
                companionAttachLauncher.launch(arrayOf("*/*"))
            },
            onDismiss = viewModel::dismissPreflightDialog,
        )
    }

    val pendingUpdate = appUpdateState.availableUpdate
    if (appUpdateState.showUpdateDialog && pendingUpdate != null) {
        val (instName, instCode) = remember(pendingUpdate.tagName) {
            viewModel.installedAppVersionInfo()
        }
        AppUpdateAvailableDialog(
            update = pendingUpdate,
            uiState = appUpdateState,
            installedVersionName = instName,
            installedVersionCode = instCode,
            onUpdateNow = viewModel::startAppUpdateDownloadAndInstall,
            onOpenUnknownSourcesSettings = {
                runCatching {
                    unknownSourcesLauncher.launch(viewModel.buildUnknownSourcesSettingsIntent())
                }
            },
            onShowReleaseNotes = { viewModel.setShowReleaseNotesDialog(true) },
            onLater = viewModel::dismissUpdateDialogForLater,
        )
    }

    if (appUpdateState.showReleaseNotesDialog && pendingUpdate != null) {
        ReleaseNotesDialog(
            update = pendingUpdate,
            onDismiss = { viewModel.setShowReleaseNotesDialog(false) },
        )
    }

    if (appUpdateState.showHistorySheet) {
        UpdateHistoryDialog(
            history = appUpdateState.history,
            onClearHistory = viewModel::clearAppUpdateHistory,
            onDismiss = { viewModel.setShowUpdateHistorySheet(false) },
        )
    }
}
