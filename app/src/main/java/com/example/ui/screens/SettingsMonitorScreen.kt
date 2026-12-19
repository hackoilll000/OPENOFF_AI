package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.hardware.RamBudgetCalculator
import com.example.core.nativebridge.NativeCapabilities
import com.example.data.local.AppSettings
import com.example.domain.model.HardwareProfile
import com.example.domain.model.InferenceConfig
import com.example.core.nativebridge.LlamaMetrics
import com.example.domain.model.KvCacheType
import com.example.domain.model.PowerMode
import com.example.domain.model.ThermalLevel
import com.example.ui.components.CreamCard
import com.example.ui.components.GunmetalButton
import com.example.ui.components.GunmetalOutlinedButton
import com.example.ui.components.VaultTopBar
import com.example.ui.theme.BlockedRed
import com.example.ui.theme.CardWhite
import com.example.ui.theme.CreamBackground
import com.example.ui.theme.GunmetalBlack
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.MutedCaption
import com.example.ui.theme.OptimalBg
import com.example.ui.theme.OptimalGreen
import com.example.ui.theme.RiskBg
import com.example.ui.theme.RiskOrange
import com.example.ui.theme.SandSurface
import com.example.ui.theme.SlateSecondary
import java.util.Locale

@Composable
fun SettingsMonitorScreen(
    profile: HardwareProfile,
    settings: AppSettings,
    nativeCaps: NativeCapabilities,
    liveMetrics: LlamaMetrics,
    onRefreshHardware: () -> Unit,
    onShowNativeDiagnostic: () -> Unit,
    onToggleVault: () -> Unit,
    onSetProMode: (Boolean) -> Unit,
    onSetUseVulkanGpu: (Boolean) -> Unit,
    onSetPowerMode: (PowerMode) -> Unit,
    onSaveHfToken: (String) -> Unit,
    onUpdateConfig: (InferenceConfig) -> Unit,
    onWipeChats: () -> Unit,
    onNuclearWipe: () -> Unit,
    onReplayTutorial: () -> Unit,
) {
    var soundEnabled by remember { mutableStateOf(com.example.core.audio.UiSoundEffects.enabled) }
    var hfTokenDraft by remember(settings.encryptedHfToken) { mutableStateOf(settings.hfTokenPlain) }
    var showNuclearDialog by remember { mutableStateOf(false) }

    val (decodeThreads, prefillThreads) = remember(profile, settings.powerMode) {
        RamBudgetCalculator.computeThreadPolicy(profile, settings.powerMode)
    }
    val cfg = settings.inferenceConfig

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CreamBackground),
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
                        tint = GunmetalBlack,
                    )
                }
            },
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Live Hardware HUD
            item {
                CreamCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Live Hardware Telemetry", style = MaterialTheme.typography.titleMedium, color = InkPrimary)
                        val (tFg, tBg) = when (profile.thermalLevel) {
                            ThermalLevel.NOMINAL -> OptimalGreen to OptimalBg
                            ThermalLevel.MODERATE -> InkPrimary to SandSurface
                            ThermalLevel.SEVERE, ThermalLevel.CRITICAL -> RiskOrange to RiskBg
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
                        color = GunmetalBlack,
                        trackColor = SandSurface,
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
                            color = InkPrimary,
                        )
                        Text(
                            text = "Safe Reserve ${RamBudgetCalculator.formatBytes(profile.osSafetyReserveBytes)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MutedCaption,
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(shape = RoundedCornerShape(10.dp), color = SandSurface, modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                text = "Usable AI Budget: ${RamBudgetCalculator.formatBytes(profile.usableBudgetBytes)}",
                                style = MaterialTheme.typography.labelLarge,
                                color = OptimalGreen,
                            )
                            Text(
                                text = "CPU: ${profile.perfCores}P + ${profile.effCores}E (${profile.logicalCores} logical) · Policy ${decodeThreads}T decode / ${prefillThreads}T prefill",
                                style = MaterialTheme.typography.labelSmall,
                                color = SlateSecondary,
                            )
                            Text(
                                text = "Storage Free: ${RamBudgetCalculator.formatBytes(profile.freeStorageBytes)} · ${profile.vulkanVersion}",
                                style = MaterialTheme.typography.labelSmall,
                                color = SlateSecondary,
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
                                color = MutedCaption,
                            )
                            Text(
                                text = "Native Core (.so): ${if (nativeCaps.libraryLoaded) "Loaded (${com.example.core.nativebridge.LlamaEngine.engineLabel})" else "Missing — tap Diagnostic"}",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = if (nativeCaps.libraryLoaded) OptimalGreen else BlockedRed,
                            )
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
                                color = InkPrimary,
                            )
                            Text(
                                text = com.example.core.nativebridge.LlamaEngine.ramRecommendationLabel(profile.totalRamBytes),
                                style = MaterialTheme.typography.labelSmall,
                                color = MutedCaption,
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

            // Power Mode selector
            item {
                CreamCard {
                    Text("Power Mode", style = MaterialTheme.typography.titleMedium, color = InkPrimary)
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
                                color = if (selected) GunmetalBlack else SandSurface,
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
                                        color = if (selected) CreamBackground else InkPrimary,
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
                            Text("Vulkan GPU Offload", style = MaterialTheme.typography.titleSmall, color = InkPrimary)
                            Text(
                                text = if (settings.useVulkanGpu) {
                                    "Opt-in enabled — auto-falls back to CPU if unsupported."
                                } else {
                                    "Off (CPU default) — safest across Qualcomm, MediaTek, Exynos & Tensor."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = SlateSecondary,
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Switch(
                            checked = settings.useVulkanGpu,
                            onCheckedChange = onSetUseVulkanGpu,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = CreamBackground,
                                checkedTrackColor = GunmetalBlack,
                                uncheckedTrackColor = SandSurface,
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
                            Text("Pro Inference Controls", style = MaterialTheme.typography.titleMedium, color = InkPrimary)
                            Text(
                                text = if (settings.proMode) "Showing sampler, KV cache, and context controls." else "Simplified Beginner Mode active.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = SlateSecondary,
                            )
                        }
                        Switch(
                            checked = settings.proMode,
                            onCheckedChange = onSetProMode,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = CreamBackground,
                                checkedTrackColor = GunmetalBlack,
                                uncheckedTrackColor = SandSurface,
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
                        Text("Context Length (n_ctx)", style = MaterialTheme.typography.labelLarge, color = SlateSecondary)
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(1024, 2048, 4096, 8192).forEach { ctx ->
                                val selected = cfg.nCtx == ctx
                                Surface(
                                    onClick = { onUpdateConfig(cfg.copy(nCtx = ctx)) },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (selected) GunmetalBlack else SandSurface,
                                    modifier = Modifier.weight(1f).height(48.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                    ) {
                                        Text(
                                            text = "${ctx / 1024}K",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = if (selected) CreamBackground else InkPrimary,
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Text("KV Cache Quantization", style = MaterialTheme.typography.labelLarge, color = SlateSecondary)
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            KvCacheType.entries.forEach { kv ->
                                val selected = cfg.kvCacheType == kv
                                Surface(
                                    onClick = { onUpdateConfig(cfg.copy(kvCacheType = kv)) },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (selected) GunmetalBlack else SandSurface,
                                    modifier = Modifier.weight(1f).height(48.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                    ) {
                                        Text(
                                            text = kv.label,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = if (selected) CreamBackground else InkPrimary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Optional gated Hugging Face token (Android Keystore AES-256-GCM)
            item {
                CreamCard {
                    Text("Optional Hugging Face Token", style = MaterialTheme.typography.titleMedium, color = InkPrimary)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Only needed for gated repos. Encrypted exclusively inside Android Keystore.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SlateSecondary,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = hfTokenDraft,
                        onValueChange = { hfTokenDraft = it },
                        placeholder = { Text("hf_...", color = MutedCaption) },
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

            // Experience & Tutorial
            item {
                CreamCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("UI Sound Effects", style = MaterialTheme.typography.titleMedium, color = InkPrimary)
                            Text(
                                text = "Subtle offline chime on startup, tabs, and tutorial steps.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = SlateSecondary,
                            )
                        }
                        Switch(
                            checked = soundEnabled,
                            onCheckedChange = {
                                soundEnabled = it
                                com.example.core.audio.UiSoundEffects.enabled = it
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = CreamBackground,
                                checkedTrackColor = GunmetalBlack,
                                uncheckedTrackColor = SandSurface,
                            ),
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    GunmetalOutlinedButton(
                        text = "Replay Basic Tutorial",
                        onClick = onReplayTutorial,
                        modifier = Modifier.fillMaxWidth().testTag("replay_tutorial_btn"),
                    )
                }
            }

            // Privacy Panic Wipe
            item {
                CreamCard {
                    Text("Zero-Footprint Panic Wipe", style = MaterialTheme.typography.titleMedium, color = InkPrimary)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Instantly clear encrypted conversations without deleting downloaded weights, or perform a full device wipe.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SlateSecondary,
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
                            color = CardWhite,
                            border = BorderStroke(1.dp, BlockedRed),
                            modifier = Modifier.weight(1f).height(48.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Text(
                                    text = "Full Wipe",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = BlockedRed,
                                )
                            }
                        }
                    }
                }
            }
            // About & Developer Credit
            item {
                CreamCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(id = R.string.developer_credit_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = InkPrimary,
                        )
                        Surface(shape = RoundedCornerShape(999.dp), color = SandSurface) {
                            Text(
                                text = "100% Offline",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = GunmetalBlack,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = SandSurface,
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
                                    .border(2.dp, GunmetalBlack, CircleShape),
                            )
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Text(
                                    text = stringResource(id = R.string.developer_name),
                                    style = MaterialTheme.typography.titleLarge,
                                    color = InkPrimary,
                                )
                                Text(
                                    text = "Developer & YouTuber · ${stringResource(id = R.string.developer_age)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = SlateSecondary,
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = GunmetalBlack,
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.PlayCircleOutline,
                                            contentDescription = null,
                                            tint = CreamBackground,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Text(
                                            text = "YouTube: ${stringResource(id = R.string.developer_youtube)}",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = CreamBackground,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = stringResource(id = R.string.developer_credit_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = SlateSecondary,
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
                                tint = MutedCaption,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = "Photo & App Built: ${stringResource(id = R.string.developer_date)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MutedCaption,
                            )
                        }
                        Text(
                            text = "/about",
                            style = MaterialTheme.typography.labelLarge,
                            color = SlateSecondary,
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
            containerColor = CardWhite,
            title = { Text("Full Nuclear Wipe?", style = MaterialTheme.typography.titleLarge, color = InkPrimary) },
            text = {
                Text(
                    "This deletes all encrypted chats, settings, Keystore master key, and downloaded model files.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = SlateSecondary,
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
                    Text("Cancel", color = GunmetalBlack)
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
    Column(modifier = Modifier.padding(top = 6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = SlateSecondary)
            Text(valueText, style = MaterialTheme.typography.labelLarge, color = InkPrimary)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = GunmetalBlack,
                activeTrackColor = GunmetalBlack,
                inactiveTrackColor = SandSurface,
            ),
        )
    }
}
