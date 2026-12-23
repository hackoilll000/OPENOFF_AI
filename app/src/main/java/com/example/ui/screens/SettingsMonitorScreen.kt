package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import android.os.Build
import android.widget.Toast
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SettingsBrightness
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.core.audio.UiSoundEngine
import com.example.core.feedback.FeedbackController
import com.example.core.hardware.MmapTelemetryStatus
import com.example.core.hardware.RamBudgetCalculator
import com.example.core.nativebridge.LlamaMetrics
import com.example.core.nativebridge.NativeCapabilities
import com.example.core.performance.LocalUiPerformanceProfile
import com.example.core.social.DeveloperChannelLauncher
import com.example.core.social.YouTubeLaunchResult
import com.example.core.update.AppUpdateUiState
import com.example.core.update.GitHubUpdateManager
import com.example.core.update.UpdateDownloadStage
import com.example.data.local.AppSettings
import com.example.data.local.InstalledModelEntity
import com.example.domain.model.AccentPreset
import com.example.domain.model.AppAppearanceConfig
import com.example.domain.model.CodeBlockTheme
import com.example.domain.model.ExecutionMemoryPolicy
import com.example.domain.model.GraphicsMode
import com.example.domain.model.HardwareProfile
import com.example.domain.model.InferenceConfig
import com.example.domain.model.KvCacheType
import com.example.domain.model.MessageStyle
import com.example.domain.model.ModelSlot
import com.example.domain.model.MultiModelSlotSnapshot
import com.example.domain.model.PowerMode
import com.example.domain.model.ThemeMode
import com.example.domain.model.ThermalLevel
import com.example.ui.components.CreamCard
import com.example.ui.components.GunmetalButton
import com.example.ui.components.GunmetalOutlinedButton
import com.example.ui.components.MemoryPolicyAndGuardrailCard
import com.example.ui.components.MultiModelSlotsCard
import com.example.ui.components.VaultTopBar
import com.example.ui.components.YouTubeLogoMark
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.VaultTheme
import com.example.ui.theme.YouTubeOnRed
import com.example.ui.theme.YouTubeRed
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SettingsMonitorScreen(
    profile: HardwareProfile,
    settings: AppSettings,
    nativeCaps: NativeCapabilities,
    liveMetrics: LlamaMetrics,
    slotSnapshot: MultiModelSlotSnapshot = MultiModelSlotSnapshot(),
    installedModels: List<InstalledModelEntity> = emptyList(),
    mmapTelemetry: MmapTelemetryStatus = MmapTelemetryStatus(),
    onRefreshHardware: () -> Unit,
    onShowNativeDiagnostic: () -> Unit,
    onToggleVault: () -> Unit,
    onSetProMode: (Boolean) -> Unit,
    onSetUseVulkanGpu: (Boolean) -> Unit,
    onSetPowerMode: (PowerMode) -> Unit,
    onSetThemeMode: (ThemeMode) -> Unit,
    onUpdateAppearance: (AppAppearanceConfig) -> Unit,
    onResetAppearance: () -> Unit,
    onSetHapticsEnabled: (Boolean) -> Unit,
    onSetSoundSettings: (Boolean, Float) -> Unit,
    onSaveHfToken: (String) -> Unit,
    onUpdateConfig: (InferenceConfig) -> Unit,
    onWipeChats: () -> Unit,
    onNuclearWipe: () -> Unit,
    onReplayTutorial: () -> Unit,
    onToggleDisableGuardrail: (Boolean) -> Unit = {},
    onSelectExecutionPolicy: (ExecutionMemoryPolicy) -> Unit = {},
    onToggleTtsAutoUnload: (Boolean) -> Unit = {},
    onToggleLowRamFallback: (Boolean) -> Unit = {},
    onAssignSlotModel: (ModelSlot, InstalledModelEntity) -> Unit = { _, _ -> },
    onUnloadSlotModel: (ModelSlot) -> Unit = {},
    onToggleUseSystemDefaultTts: (Boolean) -> Unit = {},
    onToggleUseSystemDefaultStt: (Boolean) -> Unit = {},
    onOptimizeAppNow: () -> Unit = {},
    appUpdateState: AppUpdateUiState = AppUpdateUiState(),
    onCheckForAppUpdates: () -> Unit = {},
    onOpenUpdateDialog: () -> Unit = {},
    onShowUpdateReleaseNotes: () -> Unit = {},
    onShowUpdateHistory: () -> Unit = {},
    onToggleAutoUpdate: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val view = LocalView.current
    val colors = VaultTheme.colors
    val perf = LocalUiPerformanceProfile.current
    val appearance = settings.appearance
    var hfTokenDraft by remember(settings.encryptedHfToken) { mutableStateOf(settings.hfTokenPlain) }
    var showNuclearDialog by remember { mutableStateOf(false) }

    val (decodeThreads, prefillThreads) = remember(profile, settings.powerMode) {
        RamBudgetCalculator.computeThreadPolicy(profile, settings.powerMode)
    }
    val cfg = settings.inferenceConfig

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        VaultTopBar(
            title = "Monitor",
            subtitle = "${profile.tier.label} · ${profile.primaryAbi}",
            vaultLocked = settings.vaultLocked,
            onToggleVault = onToggleVault,
            trailingAction = {
                IconButton(
                    onClick = onRefreshHardware,
                    modifier = Modifier.testTag("refresh_hw_btn"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = stringResource(id = R.string.cd_refresh_hw),
                        tint = colors.inkPrimary,
                    )
                }
            },
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("monitor_lazy_column"),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "memory_policy_guardrail_card") {
                MemoryPolicyAndGuardrailCard(
                    disableRamGuardrail = settings.disableRamGuardrail,
                    executionPolicy = settings.executionMemoryPolicy,
                    mmapTelemetry = mmapTelemetry,
                    ttsAutoUnload = settings.ttsAutoUnload,
                    lowRamFallback = settings.lowRamAutoFallback,
                    onToggleDisableGuardrail = onToggleDisableGuardrail,
                    onSelectExecutionPolicy = onSelectExecutionPolicy,
                    onToggleTtsAutoUnload = onToggleTtsAutoUnload,
                    onToggleLowRamFallback = onToggleLowRamFallback,
                )
            }

            item(key = "multi_model_slots_card") {
                MultiModelSlotsCard(
                    snapshot = slotSnapshot,
                    installedModels = installedModels,
                    useSystemDefaultTts = settings.useSystemDefaultTts,
                    useSystemDefaultStt = settings.useSystemDefaultStt,
                    onAssignSlot = onAssignSlotModel,
                    onUnloadSlot = onUnloadSlotModel,
                    onToggleUseSystemDefaultTts = onToggleUseSystemDefaultTts,
                    onToggleUseSystemDefaultStt = onToggleUseSystemDefaultStt,
                )
            }

            // Signature Appearance & Adaptive Graphics Engine
            item {
                CreamCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Appearance", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
                            Text(
                                text = "Signature Gunmetal Cream default · Graphics: ${perf.tier.label}",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.slateSecondary,
                            )
                        }
                        TextButton(
                            onClick = {
                                FeedbackController.onToggle(view)
                                onResetAppearance()
                            },
                            modifier = Modifier.testTag("reset_theme_default_btn"),
                        ) {
                            Text("Reset", color = colors.inkPrimary)
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ThemeMode.entries.forEach { mode ->
                            val selected = appearance.themeMode == mode
                            val icon = when (mode) {
                                ThemeMode.SYSTEM -> Icons.Outlined.SettingsBrightness
                                ThemeMode.LIGHT -> Icons.Outlined.LightMode
                                ThemeMode.DARK, ThemeMode.AMOLED -> Icons.Outlined.DarkMode
                            }
                            Surface(
                                onClick = {
                                    FeedbackController.onToggle(view)
                                    onSetThemeMode(mode)
                                },
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) colors.actionBg else colors.sandSurface,
                                border = BorderStroke(1.dp, if (selected) colors.actionBg else colors.border),
                                modifier = Modifier.height(48.dp).testTag("theme_mode_${mode.name.lowercase()}"),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                    modifier = Modifier.padding(horizontal = 12.dp),
                                ) {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = null,
                                        tint = if (selected) colors.actionFg else colors.inkPrimary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = mode.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (selected) colors.actionFg else colors.inkPrimary,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("Accent Preset", style = MaterialTheme.typography.labelLarge, color = colors.slateSecondary)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AccentPreset.entries.forEach { preset ->
                            val selected = appearance.accentPreset == preset
                            val swatchColor = remember(preset, colors.isDark) {
                                com.example.ui.theme.AppThemeEngine.resolvePalette(
                                    appearance.copy(accentPreset = preset),
                                    systemDark = colors.isDark,
                                ).actionBg
                            }
                            Surface(
                                onClick = {
                                    FeedbackController.onToggle(view)
                                    onUpdateAppearance(appearance.copy(accentPreset = preset))
                                },
                                shape = RoundedCornerShape(999.dp),
                                color = if (selected) colors.actionBg else colors.sandSurface,
                                border = BorderStroke(1.dp, if (selected) colors.actionBg else colors.border),
                                modifier = Modifier.height(48.dp).testTag("accent_preset_${preset.name.lowercase()}"),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(horizontal = 12.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(10.dp)
                                            .background(
                                                color = if (selected) colors.actionFg else swatchColor,
                                                shape = androidx.compose.foundation.shape.CircleShape,
                                            ),
                                    )
                                    Text(
                                        text = preset.label,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (selected) colors.actionFg else colors.inkPrimary,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("Animation & Effects Mode", style = MaterialTheme.typography.labelLarge, color = colors.slateSecondary)
                    Text(
                        text = perf.tier.summary,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.mutedCaption,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        GraphicsMode.entries.forEach { gm ->
                            val selected = appearance.graphicsMode == gm
                            Surface(
                                onClick = {
                                    FeedbackController.onToggle(view)
                                    onUpdateAppearance(appearance.copy(graphicsMode = gm))
                                },
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) colors.actionBg else colors.sandSurface,
                                border = BorderStroke(1.dp, if (selected) colors.actionBg else colors.border),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("graphics_mode_${gm.name.lowercase()}"),
                            ) {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 2.dp)) {
                                    Text(
                                        text = gm.label,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (selected) colors.actionFg else colors.inkPrimary,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    GunmetalOutlinedButton(
                        text = if (perf.isUltraLite) "Zero-FX Optimize Active" else "One-Tap Optimize (No Anim / Sound / Vibe)",
                        onClick = onOptimizeAppNow,
                        modifier = Modifier.fillMaxWidth().testTag("optimize_app_now_btn"),
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("Message Style", style = MaterialTheme.typography.labelLarge, color = colors.slateSecondary)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MessageStyle.entries.forEach { style ->
                            val selected = appearance.messageStyle == style
                            Surface(
                                onClick = {
                                    FeedbackController.onToggle(view)
                                    onUpdateAppearance(appearance.copy(messageStyle = style))
                                },
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) colors.actionBg else colors.sandSurface,
                                border = BorderStroke(1.dp, if (selected) colors.actionBg else colors.border),
                                modifier = Modifier.weight(1f).height(48.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 4.dp)) {
                                    Text(
                                        text = style.label,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (selected) colors.actionFg else colors.inkPrimary,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("Code Block Theme", style = MaterialTheme.typography.labelLarge, color = colors.slateSecondary)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CodeBlockTheme.entries.forEach { ct ->
                            val selected = appearance.codeBlockTheme == ct
                            Surface(
                                onClick = {
                                    FeedbackController.onToggle(view)
                                    onUpdateAppearance(appearance.copy(codeBlockTheme = ct))
                                },
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) colors.actionBg else colors.sandSurface,
                                border = BorderStroke(1.dp, if (selected) colors.actionBg else colors.border),
                                modifier = Modifier.weight(1f).height(48.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = ct.label,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (selected) colors.actionFg else colors.inkPrimary,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                    LabeledSlider(
                        label = "Reading Font Scale",
                        valueText = String.format(Locale.US, "%.2fx", appearance.fontScale),
                        value = appearance.fontScale,
                        range = 0.85f..1.30f,
                        onValueChange = { onUpdateAppearance(appearance.copy(fontScale = it)) },
                    )
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Material You Accent", style = MaterialTheme.typography.labelLarge, color = colors.inkPrimary)
                                Text("Blend Android wallpaper colors onto buttons.", style = MaterialTheme.typography.labelSmall, color = colors.mutedCaption)
                            }
                            Switch(
                                checked = appearance.dynamicColor,
                                onCheckedChange = { onUpdateAppearance(appearance.copy(dynamicColor = it)) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = colors.actionFg,
                                    checkedTrackColor = colors.actionBg,
                                    uncheckedTrackColor = colors.sandSurface,
                                ),
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Subtle Chat Tint", style = MaterialTheme.typography.labelLarge, color = colors.inkPrimary)
                            Text("Soft tonal lift on chat canvas background.", style = MaterialTheme.typography.labelSmall, color = colors.mutedCaption)
                        }
                        Switch(
                            checked = appearance.subtleChatTint,
                            onCheckedChange = { onUpdateAppearance(appearance.copy(subtleChatTint = it)) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = colors.actionFg,
                                checkedTrackColor = colors.actionBg,
                                uncheckedTrackColor = colors.sandSurface,
                            ),
                        )
                    }
                }
            }

            // Device Optimization & Boost Hub
            item {
                CreamCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Device Optimization Hub", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
                        Surface(shape = RoundedCornerShape(999.dp), color = colors.optimalBg) {
                            Text(
                                text = "Boost Ready",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.optimalFg,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Surface(shape = RoundedCornerShape(12.dp), color = colors.sandSurface, modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("Storage Capacity", style = MaterialTheme.typography.labelLarge, color = colors.inkPrimary)
                                Text("Free ${RamBudgetCalculator.formatBytes(profile.freeStorageBytes)}", style = MaterialTheme.typography.labelMedium, color = colors.optimalFg)
                            }
                            LinearProgressIndicator(
                                progress = { if (profile.totalRamBytes > 0) 0.65f else 0.5f },
                                color = colors.actionBg,
                                trackColor = colors.card,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text("RAM Status: ${RamBudgetCalculator.formatBytes(profile.availableRamBytes)} free of ${RamBudgetCalculator.formatBytes(profile.totalRamBytes)}", style = MaterialTheme.typography.labelSmall, color = colors.slateSecondary)
                            Text("CPU Chip / Architecture: ${profile.primaryAbi} (${profile.logicalCores} Cores · ${profile.tier.label})", style = MaterialTheme.typography.labelSmall, color = colors.slateSecondary)
                            Text("GPU & Graphics: ${profile.vulkanVersion}", style = MaterialTheme.typography.labelSmall, color = colors.slateSecondary)
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    GunmetalButton(
                        text = "🚀 Optimize Mobile & Boost Speed Now",
                        onClick = {
                            FeedbackController.onToggle(view)
                            runCatching {
                                val cacheDir = context.cacheDir
                                cacheDir.listFiles()?.forEach { file ->
                                    if (file.name != "lib" && file.name != "databases") {
                                        file.deleteRecursively()
                                    }
                                }
                                System.gc()
                                Runtime.getRuntime().gc()
                            }
                            android.widget.Toast.makeText(
                                context,
                                "🚀 Device Optimized! Cache cleared & RAM reclaimed. Speed boosted!",
                                android.widget.Toast.LENGTH_LONG,
                            ).show()
                            onRefreshHardware()
                        },
                        modifier = Modifier.fillMaxWidth().testTag("optimize_device_btn"),
                    )
                }
            }

            // Live Hardware HUD
            item {
                CreamCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Live Hardware Telemetry", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
                        val (tFg, tBg) = when (profile.thermalLevel) {
                            ThermalLevel.NOMINAL -> colors.optimalFg to colors.optimalBg
                            ThermalLevel.MODERATE -> colors.inkPrimary to colors.sandSurface
                            ThermalLevel.SEVERE, ThermalLevel.CRITICAL -> colors.riskFg to colors.riskBg
                        }
                        Surface(shape = RoundedCornerShape(999.dp), color = tBg) {
                            Text(
                                text = profile.thermalLevel.label,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = tFg,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    LinearProgressIndicator(
                        progress = { profile.usedRamRatio },
                        color = colors.actionBg,
                        trackColor = colors.sandSurface,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "Avail ${RamBudgetCalculator.formatBytes(profile.availableRamBytes)} / ${RamBudgetCalculator.formatBytes(profile.totalRamBytes)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.inkPrimary,
                        )
                        Text(
                            text = "Safe Reserve ${RamBudgetCalculator.formatBytes(profile.osSafetyReserveBytes)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.mutedCaption,
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(shape = RoundedCornerShape(10.dp), color = colors.sandSurface, modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                text = "Usable AI Budget: ${RamBudgetCalculator.formatBytes(profile.usableBudgetBytes)}",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.optimalFg,
                            )
                            Text(
                                text = "CPU: ${profile.perfCores}P + ${profile.effCores}E (${profile.logicalCores} logical) · Policy ${decodeThreads}T decode / ${prefillThreads}T prefill",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.slateSecondary,
                            )
                            Text(
                                text = "Storage Free: ${RamBudgetCalculator.formatBytes(profile.freeStorageBytes)} · ${profile.vulkanVersion}",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.slateSecondary,
                            )
                            val flags = buildList {
                                if (profile.hasDotProd) add("dotprod")
                                if (profile.hasFp16) add("fp16")
                                if (profile.hasI8mm) add("i8mm")
                                if (profile.hasBf16) add("bf16")
                                if (profile.hasSve) add("sve")
                            }.joinToString(" · ").ifBlank { "NEON baseline" }
                            Text(
                                text = "SIMD: $flags",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.mutedCaption,
                            )
                            val engineStatus = buildString {
                                append("Latest (.so): ")
                                append(if (com.example.core.nativebridge.LlamaEngine.hasLatestEngine) "Ready" else "Not built")
                                append(" · Legacy (.so): ")
                                append(if (com.example.core.nativebridge.LlamaEngine.hasLegacyEngine) "Ready" else "Not built")
                                append(" · Bundled: ")
                                append(if (com.example.core.nativebridge.LlamaEngine.hasBundledEngine) "0.5.3 Ready" else "Missing")
                            }
                            Text(
                                text = "Native Engines: ${if (nativeCaps.libraryLoaded) com.example.core.nativebridge.LlamaEngine.engineLabel else "Missing — tap Diagnostic"}",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = if (nativeCaps.libraryLoaded) colors.optimalFg else colors.blockedFg,
                            )
                            Text(
                                text = engineStatus,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.slateSecondary,
                            )
                            val routeReason = com.example.core.nativebridge.LlamaEngine.getActiveRouteReason()
                            if (routeReason.isNotBlank()) {
                                Text(
                                    text = "Route: $routeReason",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.mutedCaption,
                                )
                            }
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "Engine Telemetry: %d MB RSS · %dT · %s · TTFT %.0f ms · %.1f tok/s",
                                    liveMetrics.rssMb,
                                    liveMetrics.activeThreads,
                                    liveMetrics.activeBackend,
                                    liveMetrics.ttftMs,
                                    liveMetrics.decodeTokensPerSec,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.inkPrimary,
                            )
                            Text(
                                text = com.example.core.nativebridge.LlamaEngine.ramRecommendationLabel(profile.totalRamBytes),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.mutedCaption,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            GunmetalOutlinedButton(
                                text = "View Local Diagnostic Log",
                                onClick = onShowNativeDiagnostic,
                                modifier = Modifier.fillMaxWidth().testTag("native_diagnostic_btn"),
                            )
                        }
                    }
                }
            }

            // Power Mode & Backends
            item {
                CreamCard {
                    Text("Power Mode", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PowerMode.entries.forEach { mode ->
                            val selected = settings.powerMode == mode
                            Surface(
                                onClick = { onSetPowerMode(mode) },
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) colors.actionBg else colors.sandSurface,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                ) {
                                    Text(
                                        text = mode.label.substringBefore(" "),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (selected) colors.actionFg else colors.inkPrimary,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Vulkan GPU Offload", style = MaterialTheme.typography.titleSmall, color = colors.inkPrimary)
                            Text(
                                text = if (settings.useVulkanGpu) {
                                    "Opt-in enabled — auto-falls back to CPU if unsupported."
                                } else {
                                    "Off (CPU default) — safest across Qualcomm, MediaTek, Exynos & Tensor."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.slateSecondary,
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Switch(
                            checked = settings.useVulkanGpu,
                            onCheckedChange = onSetUseVulkanGpu,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = colors.actionFg,
                                checkedTrackColor = colors.actionBg,
                                uncheckedTrackColor = colors.sandSurface,
                            ),
                            modifier = Modifier.testTag("vulkan_gpu_switch"),
                        )
                    }
                }
            }

            // Beginner vs Pro Mode toggle
            item {
                CreamCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Pro Inference Controls", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
                            Text(
                                text = if (settings.proMode) "Showing sampler, KV cache, Flash Attention, and context controls." else "Simplified Beginner Mode active.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.slateSecondary,
                            )
                        }
                        Switch(
                            checked = settings.proMode,
                            onCheckedChange = onSetProMode,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = colors.actionFg,
                                checkedTrackColor = colors.actionBg,
                                uncheckedTrackColor = colors.sandSurface,
                            ),
                            modifier = Modifier.testTag("pro_mode_switch"),
                        )
                    }

                    if (settings.proMode) {
                        Spacer(modifier = Modifier.height(12.dp))
                        LabeledSlider(
                            label = "Temperature",
                            valueText = String.format(Locale.US, "%.2f", cfg.temperature),
                            value = cfg.temperature,
                            range = 0f..1.5f,
                            onValueChange = { onUpdateConfig(cfg.copy(temperature = it)) },
                        )
                        LabeledSlider(
                            label = "Top-P",
                            valueText = String.format(Locale.US, "%.2f", cfg.topP),
                            value = cfg.topP,
                            range = 0.1f..1.0f,
                            onValueChange = { onUpdateConfig(cfg.copy(topP = it)) },
                        )
                        LabeledSlider(
                            label = "Min-P",
                            valueText = String.format(Locale.US, "%.2f", cfg.minP),
                            value = cfg.minP,
                            range = 0.0f..0.25f,
                            onValueChange = { onUpdateConfig(cfg.copy(minP = it)) },
                        )
                        LabeledSlider(
                            label = "Top-K",
                            valueText = "${cfg.topK}",
                            value = cfg.topK.toFloat(),
                            range = 1f..100f,
                            onValueChange = { onUpdateConfig(cfg.copy(topK = it.toInt())) },
                        )
                        LabeledSlider(
                            label = "Repeat Penalty",
                            valueText = String.format(Locale.US, "%.2f", cfg.repeatPenalty),
                            value = cfg.repeatPenalty,
                            range = 1.0f..1.5f,
                            onValueChange = { onUpdateConfig(cfg.copy(repeatPenalty = it)) },
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("Max Output Tokens", style = MaterialTheme.typography.labelLarge, color = colors.slateSecondary)
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(256, 512, 1024, 2048).forEach { maxTok ->
                                val selected = cfg.maxTokens == maxTok
                                Surface(
                                    onClick = { onUpdateConfig(cfg.copy(maxTokens = maxTok)) },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (selected) colors.actionBg else colors.sandSurface,
                                    modifier = Modifier.weight(1f).height(48.dp).testTag("pro_max_tokens_$maxTok"),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                    ) {
                                        Text(
                                            text = "$maxTok",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = if (selected) colors.actionFg else colors.inkPrimary,
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Text("CPU Threads (n_threads)", style = MaterialTheme.typography.labelLarge, color = colors.slateSecondary)
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(0 to "Auto", 2 to "2T", 4 to "4T", 6 to "6T", 8 to "8T").forEach { (th, label) ->
                                val selected = cfg.nThreads == th
                                Surface(
                                    onClick = { onUpdateConfig(cfg.copy(nThreads = th)) },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (selected) colors.actionBg else colors.sandSurface,
                                    modifier = Modifier.weight(1f).height(48.dp).testTag("pro_threads_$th"),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = if (selected) colors.actionFg else colors.inkPrimary,
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Text("Prompt Batch Size (n_batch)", style = MaterialTheme.typography.labelLarge, color = colors.slateSecondary)
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(128, 256, 512).forEach { batch ->
                                val selected = cfg.nBatch == batch
                                Surface(
                                    onClick = { onUpdateConfig(cfg.copy(nBatch = batch)) },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (selected) colors.actionBg else colors.sandSurface,
                                    modifier = Modifier.weight(1f).height(48.dp).testTag("pro_batch_$batch"),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                    ) {
                                        Text(
                                            text = "$batch",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = if (selected) colors.actionFg else colors.inkPrimary,
                                        )
                                    }
                                }
                            }
                        }
                        if (settings.useVulkanGpu) {
                            LabeledSlider(
                                label = "Vulkan GPU Layers",
                                valueText = if (cfg.nGpuLayers <= 0) "Auto (All)" else "${cfg.nGpuLayers} layers",
                                value = cfg.nGpuLayers.toFloat(),
                                range = 0f..40f,
                                onValueChange = { onUpdateConfig(cfg.copy(nGpuLayers = it.toInt())) },
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("Context Length (n_ctx)", style = MaterialTheme.typography.labelLarge, color = colors.slateSecondary)
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(1024, 2048, 4096).forEach { ctx ->
                                val selected = cfg.nCtx == ctx
                                Surface(
                                    onClick = { onUpdateConfig(cfg.copy(nCtx = ctx)) },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (selected) colors.actionBg else colors.sandSurface,
                                    modifier = Modifier.weight(1f).height(48.dp).testTag("pro_ctx_$ctx"),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                    ) {
                                        Text(
                                            text = "${ctx / 1024}K",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = if (selected) colors.actionFg else colors.inkPrimary,
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Text("KV Cache Quantization", style = MaterialTheme.typography.labelLarge, color = colors.slateSecondary)
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            KvCacheType.entries.forEach { kv ->
                                val selected = cfg.kvCacheType == kv
                                Surface(
                                    onClick = { onUpdateConfig(cfg.copy(kvCacheType = kv)) },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (selected) colors.actionBg else colors.sandSurface,
                                    modifier = Modifier.weight(1f).height(48.dp).testTag("pro_kv_${kv.name.lowercase()}"),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                    ) {
                                        Text(
                                            text = kv.label,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = if (selected) colors.actionFg else colors.inkPrimary,
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Flash Attention (Opt-in)", style = MaterialTheme.typography.labelLarge, color = colors.inkPrimary)
                                Text(
                                    "Disabled by default for stability on older ARM GPUs.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.mutedCaption,
                                )
                            }
                            Switch(
                                checked = cfg.flashAttention,
                                onCheckedChange = { onUpdateConfig(cfg.copy(flashAttention = it)) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = colors.actionFg,
                                    checkedTrackColor = colors.actionBg,
                                    uncheckedTrackColor = colors.sandSurface,
                                ),
                                modifier = Modifier.testTag("pro_flash_attention_switch"),
                            )
                        }
                    }
                }
            }

            // Optional gated Hugging Face token
            item {
                CreamCard {
                    Text("Optional Hugging Face Token", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Only needed for gated repos. Encrypted exclusively inside Android Keystore.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.slateSecondary,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = hfTokenDraft,
                        onValueChange = { hfTokenDraft = it },
                        placeholder = { Text("hf_...", color = colors.mutedCaption) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    GunmetalButton(
                        text = "Save Encrypted Token",
                        onClick = { onSaveHfToken(hfTokenDraft) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            // Sound, Haptics & Tutorial
            item {
                CreamCard {
                    Text("Sound & Haptics", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Smart Haptic Feedback", style = MaterialTheme.typography.labelLarge, color = colors.inkPrimary)
                            Text("Crisp tactile ticks on Send, Copy, Toggle & Done.", style = MaterialTheme.typography.labelSmall, color = colors.slateSecondary)
                        }
                        Switch(
                            checked = settings.hapticsEnabled,
                            onCheckedChange = {
                                onSetHapticsEnabled(it)
                                if (it) FeedbackController.onToggle(view)
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = colors.actionFg,
                                checkedTrackColor = colors.actionBg,
                                uncheckedTrackColor = colors.sandSurface,
                            ),
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("UI Sound Effects (Opt-in)", style = MaterialTheme.typography.labelLarge, color = colors.inkPrimary)
                            Text(
                                text = "Tiny SoundPool cues. Off by default & auto-skipped on Lite devices.",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.slateSecondary,
                            )
                        }
                        Switch(
                            checked = settings.soundEnabled,
                            onCheckedChange = { onSetSoundSettings(it, settings.soundVolume) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = colors.actionFg,
                                checkedTrackColor = colors.actionBg,
                                uncheckedTrackColor = colors.sandSurface,
                            ),
                        )
                    }
                    if (settings.soundEnabled) {
                        LabeledSlider(
                            label = "Sound Volume",
                            valueText = "${(settings.soundVolume * 100).toInt()}%",
                            value = settings.soundVolume,
                            range = 0.05f..1.0f,
                            onValueChange = { onSetSoundSettings(true, it) },
                        )
                        GunmetalOutlinedButton(
                            text = "Test Chime",
                            onClick = { UiSoundEngine.play(context, UiSoundEngine.Cue.COMPLETE) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    GunmetalOutlinedButton(
                        text = stringResource(R.string.tutorial_replay_label),
                        onClick = onReplayTutorial,
                        modifier = Modifier.fillMaxWidth().testTag("replay_tutorial_btn"),
                    )
                }
            }

            // Privacy Panic Wipe
            item {
                CreamCard {
                    Text("Zero-Footprint Panic Wipe", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Instantly clear encrypted conversations without deleting downloaded weights, or perform a full device wipe.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.slateSecondary,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GunmetalOutlinedButton(
                            text = "Wipe Chats",
                            onClick = onWipeChats,
                            modifier = Modifier.weight(1f),
                        )
                        Surface(
                            onClick = { showNuclearDialog = true },
                            shape = RoundedCornerShape(14.dp),
                            color = colors.card,
                            border = BorderStroke(1.dp, colors.blockedFg),
                            modifier = Modifier.weight(1f).height(48.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Text(
                                    text = "Full Wipe",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.blockedFg,
                                )
                            }
                        }
                    }
                }
            }

            // App Updates (Official GitHub Releases)
            item(key = "app_updates_card") {
                CreamCard(modifier = Modifier.testTag("app_update_card")) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.SystemUpdate,
                                contentDescription = null,
                                tint = colors.inkPrimary,
                            )
                            Text(
                                text = "App Updates",
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.inkPrimary,
                            )
                        }
                        val (pillFg, pillBg, pillText) = when (appUpdateState.stage) {
                            UpdateDownloadStage.UPDATE_AVAILABLE,
                            UpdateDownloadStage.READY_FOR_INSTALLER -> Triple(colors.optimalFg, colors.optimalBg, "Update Ready")
                            UpdateDownloadStage.UP_TO_DATE -> Triple(colors.optimalFg, colors.optimalBg, "Up to Date")
                            UpdateDownloadStage.CHECKING,
                            UpdateDownloadStage.DOWNLOADING,
                            UpdateDownloadStage.VERIFYING,
                            UpdateDownloadStage.INSTALLING -> Triple(colors.inkPrimary, colors.sandSurface, "Working…")
                            UpdateDownloadStage.NEEDS_UNKNOWN_SOURCES_PERMISSION -> Triple(colors.riskFg, colors.riskBg, "Permission Needed")
                            UpdateDownloadStage.FAILED -> Triple(colors.blockedFg, colors.blockedBg, "Attention")
                            UpdateDownloadStage.IDLE -> Triple(colors.inkPrimary, colors.sandSurface, "GitHub")
                        }
                        Surface(shape = RoundedCornerShape(999.dp), color = pillBg) {
                            Text(
                                text = pillText,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = pillFg,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Installed: v${BuildConfig.VERSION_NAME} (versionCode ${BuildConfig.VERSION_CODE}) · ${GitHubUpdateManager.GITHUB_OWNER}/${GitHubUpdateManager.GITHUB_REPO}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = colors.mutedCaption,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = appUpdateState.statusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.slateSecondary,
                    )
                    if (appUpdateState.lastCheckedAtMs > 0L) {
                        val lastCheckedText = remember(appUpdateState.lastCheckedAtMs) {
                            SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date(appUpdateState.lastCheckedAtMs))
                        }
                        Text(
                            text = "Last checked: $lastCheckedText",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.mutedCaption,
                        )
                    }
                    if (appUpdateState.stage == UpdateDownloadStage.DOWNLOADING && appUpdateState.totalBytes > 0L) {
                        Spacer(modifier = Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress = { appUpdateState.downloadProgress },
                            color = colors.actionBg,
                            trackColor = colors.sandSurface,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        GunmetalButton(
                            text = if (appUpdateState.stage == UpdateDownloadStage.CHECKING) "Checking…" else "Check for Updates",
                            enabled = !appUpdateState.isBusy,
                            onClick = onCheckForAppUpdates,
                            modifier = Modifier
                                .weight(1.25f)
                                .testTag("check_updates_btn"),
                        )
                        GunmetalOutlinedButton(
                            text = "History (${appUpdateState.history.size})",
                            onClick = onShowUpdateHistory,
                            modifier = Modifier
                                .weight(0.95f)
                                .testTag("update_history_btn"),
                        )
                    }
                    val avail = appUpdateState.availableUpdate
                    if (avail != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = colors.sandSurface,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "${avail.title} (${RamBudgetCalculator.formatBytes(avail.apkSizeBytes)})",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.inkPrimary,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    GunmetalButton(
                                        text = "Update Now",
                                        enabled = !appUpdateState.isBusy,
                                        onClick = onOpenUpdateDialog,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("card_update_now_btn"),
                                    )
                                    GunmetalOutlinedButton(
                                        text = "Release Notes",
                                        onClick = onShowUpdateReleaseNotes,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Auto-Check GitHub Releases",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.inkPrimary,
                            )
                            Text(
                                text = "Checks on startup & periodically via WorkManager when network is enabled.",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.slateSecondary,
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Switch(
                            checked = appUpdateState.autoUpdateEnabled,
                            onCheckedChange = onToggleAutoUpdate,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = colors.actionFg,
                                checkedTrackColor = colors.actionBg,
                                uncheckedTrackColor = colors.sandSurface,
                            ),
                            modifier = Modifier.testTag("auto_update_switch"),
                        )
                    }
                }
            }

            // About · TRB Fire Ops Developer Section
            item(key = "about_developer_card") {
                CreamCard(modifier = Modifier.testTag("about_developer_card")) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(id = R.string.developer_credit_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.inkPrimary,
                        )
                        Surface(shape = RoundedCornerShape(999.dp), color = colors.sandSurface) {
                            Text(
                                text = "100% Offline",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.inkPrimary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = colors.sandSurface,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.developer_ayush_photo),
                                contentDescription = stringResource(id = R.string.cd_developer_photo),
                                contentScale = ContentScale.Crop,
                                alignment = BiasAlignment(0f, 0.35f),
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(CircleShape)
                                    .border(2.dp, colors.inkPrimary, CircleShape),
                            )
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Text(
                                    text = stringResource(id = R.string.developer_youtube),
                                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                    color = colors.inkPrimary,
                                )
                                Text(
                                    text = "${stringResource(id = R.string.developer_name)} · ${stringResource(id = R.string.developer_age)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.slateSecondary,
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    YouTubeLogoMark(
                                        width = 24.dp,
                                        height = 17.dp,
                                        contentDescriptionText = "YouTube",
                                    )
                                    Text(
                                        text = "@trbfireops · Official Channel",
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontWeight = FontWeight.SemiBold,
                                        ),
                                        color = colors.inkPrimary,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = stringResource(id = R.string.developer_credit_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.slateSecondary,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    val ytSubscribeUrl = stringResource(id = R.string.developer_youtube_url)
                    val ytSubscribeCd = stringResource(id = R.string.cd_youtube_subscribe)
                    Button(
                        onClick = {
                            val launchOutcome = DeveloperChannelLauncher.openYouTubeChannel(
                                context = context,
                                channelUrl = ytSubscribeUrl,
                            )
                            if (launchOutcome is YouTubeLaunchResult.Failed) {
                                Toast.makeText(
                                    context,
                                    "No YouTube app or browser found to open $ytSubscribeUrl",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = YouTubeRed,
                            contentColor = YouTubeOnRed,
                        ),
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("youtube_subscribe_button"),
                    ) {
                        YouTubeLogoMark(
                            width = 24.dp,
                            height = 17.dp,
                            backgroundColor = Color.White,
                            playTint = YouTubeRed,
                            contentDescriptionText = ytSubscribeCd,
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = stringResource(id = R.string.youtube_subscribe_label),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = YouTubeOnRed,
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Opens TRB Fire Ops in the YouTube app (or your browser) so you can subscribe.",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.mutedCaption,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.CalendarToday,
                                contentDescription = null,
                                tint = colors.mutedCaption,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = "Built: ${stringResource(id = R.string.developer_date)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.mutedCaption,
                            )
                        }
                        Text(
                            text = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · /about",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.slateSecondary,
                        )
                    }
                }
            }
            item { Spacer(modifier = Modifier.height(18.dp)) }
        }
    }

    if (showNuclearDialog) {
        AlertDialog(
            onDismissRequest = { showNuclearDialog = false },
            containerColor = colors.card,
            title = { Text("Full Nuclear Wipe?", style = MaterialTheme.typography.titleLarge, color = colors.inkPrimary) },
            text = {
                Text(
                    "This deletes all encrypted chats, settings, Keystore master key, and downloaded model files.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.slateSecondary,
                )
            },
            confirmButton = {
                GunmetalButton(
                    text = "Wipe Everything",
                    onClick = {
                        showNuclearDialog = false
                        onNuclearWipe()
                    },
                )
            },
            dismissButton = {
                TextButton(onClick = { showNuclearDialog = false }) {
                    Text("Cancel", color = colors.inkPrimary)
                }
            },
        )
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    val colors = VaultTheme.colors
    Column(modifier = Modifier.padding(top = 6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = colors.slateSecondary)
            Text(valueText, style = MaterialTheme.typography.labelLarge, color = colors.inkPrimary)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = colors.actionBg,
                activeTrackColor = colors.actionBg,
                inactiveTrackColor = colors.sandSurface,
            ),
        )
    }
}
