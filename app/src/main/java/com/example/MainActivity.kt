package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.audio.UiSoundEffects
import com.example.ui.components.GuardrailBlockedDialog
import com.example.ui.components.GunmetalButton
import com.example.ui.components.GunmetalOutlinedButton
import com.example.ui.components.InteractiveTutorialOverlay
import com.example.ui.components.StartupLoadingOverlay
import com.example.ui.components.WatchdogRecoveryDialog
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.HubScreen
import com.example.ui.screens.SettingsMonitorScreen
import com.example.ui.screens.StudioScreen
import com.example.ui.screens.VaultScreen
import com.example.ui.theme.CardWhite
import com.example.ui.theme.CreamBackground
import com.example.ui.theme.GunmetalBlack
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.LocalVaultTheme
import com.example.ui.theme.SandSurface
import com.example.ui.theme.SlateSecondary
import com.example.ui.viewmodel.MainViewModel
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
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching {
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.light(
                    android.graphics.Color.TRANSPARENT,
                    android.graphics.Color.TRANSPARENT,
                ),
                navigationBarStyle = SystemBarStyle.light(
                    android.graphics.Color.TRANSPARENT,
                    android.graphics.Color.TRANSPARENT,
                ),
            )
        }

        val initResult = runCatching {
            ViewModelProvider(this)[MainViewModel::class.java]
        }

        val previousCrashFile = runCatching { File(filesDir, LocalVaultApplication.CRASH_LOG_FILE) }.getOrNull()
        val previousCrash = previousCrashFile?.takeIf { it.exists() }?.runCatching { readText() }?.getOrNull()

        setContent {
            LocalVaultTheme {
                var dismissedCrash by remember { mutableStateOf(false) }
                val vm = initResult.getOrNull()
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
                            runCatching { previousCrashFile?.delete() }
                            dismissedCrash = true
                        },
                        continueLabel = "Clear & Open App",
                    )
                } else {
                    LocalVaultApp(viewModel = vm)
                }
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing) {
            com.example.core.nativebridge.LlamaEngine.stopGeneration()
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
    val clipboard = LocalClipboardManager.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CreamBackground)
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = CardWhite,
            border = BorderStroke(1.dp, HairlineBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(title, style = MaterialTheme.typography.headlineMedium, color = InkPrimary)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "Stored locally only (zero telemetry). Share or clear below.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = SlateSecondary,
                )
                Spacer(modifier = Modifier.height(12.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = SandSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp),
                ) {
                    Text(
                        text = trace.take(4000),
                        style = MaterialTheme.typography.labelSmall,
                        color = InkPrimary,
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp),
                    )
                }
                Spacer(modifier = Modifier.height(14.dp))
                Row(modifier = Modifier.fillMaxWidth()) {
                    GunmetalOutlinedButton(
                        text = "Copy Log",
                        onClick = { clipboard.setText(AnnotatedString(trace)) },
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
private fun LocalVaultApp(viewModel: MainViewModel) {
    val context = LocalContext.current
    val profile by viewModel.hardwareProfile.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val installedModels by viewModel.installedModels.collectAsStateWithLifecycle()
    val studioArtifacts by viewModel.studioArtifacts.collectAsStateWithLifecycle()
    val downloadTasks by viewModel.downloadTasks.collectAsStateWithLifecycle()
    val hubState by viewModel.hubState.collectAsStateWithLifecycle()
    val chatState by viewModel.chatState.collectAsStateWithLifecycle()
    val messages by viewModel.chatMessages.collectAsStateWithLifecycle()
    val quarantinedAlert by viewModel.quarantinedAlert.collectAsStateWithLifecycle()
    val quarantinedIds by viewModel.quarantinedIds.collectAsStateWithLifecycle()
    val guardrailDecision by viewModel.lastGuardrailDecision.collectAsStateWithLifecycle()
    val isBenchmarking by viewModel.isBenchmarking.collectAsStateWithLifecycle()
    val toast by viewModel.toastMessage.collectAsStateWithLifecycle()
    val liveNativeMetrics by viewModel.liveNativeMetrics.collectAsStateWithLifecycle()
    val nativeCaps by viewModel.nativeCapabilities.collectAsStateWithLifecycle()
    val nativeDiagnosticError by viewModel.nativeDiagnosticError.collectAsStateWithLifecycle()

    var currentTab by rememberSaveable { mutableStateOf(LocalVaultTab.CHAT) }
    var showSplashLoader by rememberSaveable { mutableStateOf(true) }
    var forceReplayTutorial by rememberSaveable { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(toast) {
        val msg = toast ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeToast()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize().background(CreamBackground)) {
            val useRail = maxWidth >= 680.dp

            Scaffold(
                containerColor = CreamBackground,
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                bottomBar = {
                    if (!useRail) {
                        Column {
                            HorizontalDivider(thickness = 1.dp, color = HairlineBorder)
                            NavigationBar(
                                containerColor = CardWhite,
                                tonalElevation = 0.dp,
                                windowInsets = WindowInsets.navigationBars,
                            ) {
                                LocalVaultTab.entries.forEach { tab ->
                                    val selected = tab == currentTab
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = {
                                            if (currentTab != tab) {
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
                                        label = { Text(stringResource(id = tab.labelRes), maxLines = 1) },
                                        colors = NavigationBarItemDefaults.colors(
                                            selectedIconColor = CreamBackground,
                                            selectedTextColor = InkPrimary,
                                            indicatorColor = GunmetalBlack,
                                            unselectedIconColor = SlateSecondary,
                                            unselectedTextColor = SlateSecondary,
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
                            containerColor = CardWhite,
                            modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars),
                        ) {
                            LocalVaultTab.entries.forEach { tab ->
                                val selected = tab == currentTab
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = {
                                        if (currentTab != tab) {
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
                                        selectedIconColor = CreamBackground,
                                        selectedTextColor = InkPrimary,
                                        indicatorColor = GunmetalBlack,
                                        unselectedIconColor = SlateSecondary,
                                        unselectedTextColor = SlateSecondary,
                                    ),
                                    modifier = Modifier.testTag(tab.tag),
                                )
                            }
                        }
                    }

                    AnimatedContent(
                        targetState = currentTab,
                        transitionSpec = {
                            val dir = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                            (fadeIn(tween(200)) + slideInHorizontally(tween(240)) { dir * (it / 10) }) togetherWith
                                (fadeOut(tween(150)) + slideOutHorizontally(tween(200)) { -dir * (it / 10) })
                        },
                        modifier = Modifier.weight(1f).fillMaxSize(),
                        label = "tab_transition",
                    ) { tab ->
                        when (tab) {
                            LocalVaultTab.CHAT -> ChatScreen(
                                messages = messages,
                                chatState = chatState,
                                installedModels = installedModels,
                                activeModelId = chatState.loadedModelId ?: settings.activeModelId,
                                vaultLocked = settings.vaultLocked,
                                thinkingMode = settings.inferenceConfig.thinkingMode,
                                hasNativeEngine = nativeCaps.hasLlama,
                                liveMetrics = liveNativeMetrics,
                                onToggleVault = { viewModel.setVaultLocked(!settings.vaultLocked) },
                                onToggleThinking = {
                                    viewModel.updateInferenceConfig(
                                        settings.inferenceConfig.copy(thinkingMode = !settings.inferenceConfig.thinkingMode),
                                    )
                                },
                                onSelectModel = viewModel::loadModel,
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
                                onToggleVault = { viewModel.setVaultLocked(!settings.vaultLocked) },
                                onGenerate = viewModel::requestStudioGeneration,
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
                                onRetryDownload = viewModel::retryDownload,
                                onPauseDownload = viewModel::pauseDownload,
                                onCancelDownload = viewModel::cancelDownload,
                                onDismissDownload = viewModel::dismissDownload,
                                onImportLocalUri = viewModel::importLocalModel,
                                onOpenVault = { currentTab = LocalVaultTab.VAULT },
                                evaluateFit = viewModel::evaluateModelFit,
                            )

                            LocalVaultTab.VAULT -> VaultScreen(
                                installedModels = installedModels,
                                loadedModelId = chatState.loadedModelId ?: settings.activeModelId,
                                quarantinedIds = quarantinedIds,
                                isModelLoading = chatState.isModelLoading,
                                isBenchmarking = isBenchmarking,
                                vaultLocked = settings.vaultLocked,
                                onToggleVault = { viewModel.setVaultLocked(!settings.vaultLocked) },
                                onLoadModel = viewModel::loadModel,
                                onUnloadModel = viewModel::unloadModel,
                                onBenchmark = viewModel::runBenchmark,
                                onSaveSystemPrompt = viewModel::updateModelSystemPrompt,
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
                                onRefreshHardware = viewModel::refreshHardwareProfile,
                                onShowNativeDiagnostic = viewModel::showNativeDiagnostic,
                                onToggleVault = { viewModel.setVaultLocked(!settings.vaultLocked) },
                                onSetProMode = viewModel::setProMode,
                                onSetUseVulkanGpu = viewModel::setUseVulkanGpu,
                                onSetPowerMode = viewModel::setPowerMode,
                                onSaveHfToken = viewModel::saveHfToken,
                                onUpdateConfig = viewModel::updateInferenceConfig,
                                onWipeChats = viewModel::wipeChatsOnly,
                                onNuclearWipe = viewModel::fullNuclearWipe,
                                onReplayTutorial = {
                                    UiSoundEffects.playStepChime(context)
                                    forceReplayTutorial = true
                                },
                            )
                        }
                    }
                }
            }
        }

        // Premium animated startup loader + soft chime
        AnimatedVisibility(
            visible = showSplashLoader,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(380)),
        ) {
            StartupLoadingOverlay(
                onFinished = { showSplashLoader = false },
            )
        }

        // Step-by-step tutorial explaining every button (first launch or Replay from Monitor)
        AnimatedVisibility(
            visible = !showSplashLoader && (!settings.onboardingDone || forceReplayTutorial),
            enter = fadeIn(tween(260)),
            exit = fadeOut(tween(260)),
        ) {
            InteractiveTutorialOverlay(
                profile = profile,
                onFinish = {
                    forceReplayTutorial = false
                    viewModel.completeOnboarding()
                },
            )
        }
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
}
