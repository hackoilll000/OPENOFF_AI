package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.feedback.FeedbackController
import com.example.core.hardware.RamBudgetCalculator
import com.example.core.performance.LocalUiPerformanceProfile
import com.example.data.hub.HubModelFile
import com.example.data.hub.RecommendedModels
import com.example.domain.model.AccentPreset
import com.example.domain.model.AppAppearanceConfig
import com.example.domain.model.HardwareProfile
import com.example.domain.model.ThemeMode
import com.example.ui.theme.VaultTheme

/**
 * Concise 3-step skippable onboarding (Step 1: Offline Privacy Promise,
 * Step 2: Live RAM Scan + 1-Tap Starter Model Download,
 * Step 3: Gunmetal / AMOLED / Light Theme & Accent Picker).
 */
@Composable
fun InteractiveTutorialOverlay(
    profile: HardwareProfile,
    appearance: AppAppearanceConfig,
    onUpdateAppearance: (AppAppearanceConfig) -> Unit,
    onDownloadStarterModel: (HubModelFile) -> Unit,
    onFinish: () -> Unit,
) {
    val view = LocalView.current
    val colors = VaultTheme.colors
    val perf = LocalUiPerformanceProfile.current
    var stepIndex by remember { mutableIntStateOf(0) }
    val (recommendedList, bestFileName) = remember(profile.totalRamBytes, profile.availableRamBytes) {
        RecommendedModels.pickForDevice(profile)
    }
    val starter = remember(recommendedList, bestFileName) {
        recommendedList.firstOrNull { it.file.fileName == bestFileName } ?: recommendedList.firstOrNull()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "STEP ${stepIndex + 1} OF 3",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.optimalFg,
                )
                TextButton(
                    onClick = {
                        FeedbackController.onToggle(view)
                        onFinish()
                    },
                    modifier = Modifier.testTag("onboarding_skip_btn"),
                ) {
                    Text("Skip", color = colors.slateSecondary)
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            AnimatedContent(
                targetState = stepIndex,
                transitionSpec = {
                    val dur = perf.transitionMs
                    (fadeIn(tween(dur)) + slideInHorizontally(tween(dur)) { it / 8 }) togetherWith
                        (fadeOut(tween(dur / 2)) + slideOutHorizontally(tween(dur / 2)) { -it / 8 })
                },
                label = "onboarding_step",
            ) { idx ->
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = colors.card,
                    border = BorderStroke(1.dp, colors.border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(22.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        when (idx) {
                            0 -> {
                                Box(
                                    modifier = Modifier
                                        .size(52.dp)
                                        .background(colors.actionBg, RoundedCornerShape(16.dp)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Outlined.Shield, contentDescription = null, tint = colors.actionFg, modifier = Modifier.size(26.dp))
                                }
                                Text("100% Offline. Zero Cloud.", style = MaterialTheme.typography.headlineMedium, color = colors.inkPrimary)
                                Text(
                                    text = "OPENOFF AI (LocalVault) runs open-weight GGUF models directly on your phone's CPU. No account, no servers, no telemetry.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.slateSecondary,
                                )
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = colors.sandSurface,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Icon(Icons.Outlined.Lock, contentDescription = null, tint = colors.inkPrimary, modifier = Modifier.size(20.dp))
                                        Column {
                                            Text("AES-256-GCM Encrypted Vault", style = MaterialTheme.typography.labelLarge, color = colors.inkPrimary)
                                            Text("Chats & drafts stay locked inside Android Keystore.", style = MaterialTheme.typography.labelSmall, color = colors.mutedCaption)
                                        }
                                    }
                                }
                            }

                            1 -> {
                                Box(
                                    modifier = Modifier
                                        .size(52.dp)
                                        .background(colors.actionBg, RoundedCornerShape(16.dp)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Outlined.Memory, contentDescription = null, tint = colors.actionFg, modifier = Modifier.size(26.dp))
                                }
                                Text("Hardware Scan Complete", style = MaterialTheme.typography.headlineMedium, color = colors.inkPrimary)
                                Text(
                                    text = "Tuned automatically to keep your phone cool and crash-free.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.slateSecondary,
                                )
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = colors.sandSurface,
                                    border = BorderStroke(1.dp, colors.border),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text("${profile.tier.label} · ${profile.tier.ramRange}", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
                                        Text(
                                            text = "Safe AI Budget: ${RamBudgetCalculator.formatBytes(profile.usableBudgetBytes)} · ${profile.perfCores}P + ${profile.effCores}E cores",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.optimalFg,
                                        )
                                        Text(
                                            text = "Graphics Engine: ${perf.tier.label}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.mutedCaption,
                                        )
                                    }
                                }
                                starter?.let { preset ->
                                    GunmetalOutlinedButton(
                                        text = "Get ${preset.title.take(20)}",
                                        onClick = {
                                            FeedbackController.onSend(view)
                                            onDownloadStarterModel(preset.file)
                                        },
                                        modifier = Modifier.fillMaxWidth().testTag("onboarding_starter_download_btn"),
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Icon(Icons.Outlined.Download, contentDescription = null, tint = colors.mutedCaption, modifier = Modifier.size(14.dp))
                                        Text(
                                            text = "${preset.file.quantLabel} · ${RamBudgetCalculator.formatBytes(preset.file.sizeBytes)} · optional",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.mutedCaption,
                                        )
                                    }
                                }
                            }

                            else -> {
                                Box(
                                    modifier = Modifier
                                        .size(52.dp)
                                        .background(colors.actionBg, RoundedCornerShape(16.dp)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Outlined.Palette, contentDescription = null, tint = colors.actionFg, modifier = Modifier.size(26.dp))
                                }
                                Text("Signature Look & Accent", style = MaterialTheme.typography.headlineMedium, color = colors.inkPrimary)
                                Text(
                                    text = "Locked to Gunmetal Cream by default. Pick your surface and optional accent anytime in Monitor.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.slateSecondary,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                    listOf(ThemeMode.DARK, ThemeMode.AMOLED, ThemeMode.LIGHT).forEach { mode ->
                                        val selected = appearance.themeMode == mode
                                        Surface(
                                            onClick = {
                                                FeedbackController.onToggle(view)
                                                onUpdateAppearance(appearance.copy(themeMode = mode))
                                            },
                                            shape = RoundedCornerShape(12.dp),
                                            color = if (selected) colors.actionBg else colors.sandSurface,
                                            border = BorderStroke(1.dp, if (selected) colors.actionBg else colors.border),
                                            modifier = Modifier.weight(1f).height(48.dp),
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Text(
                                                    text = mode.label,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = if (selected) colors.actionFg else colors.inkPrimary,
                                                )
                                            }
                                        }
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                    listOf(
                                        AccentPreset.SIGNATURE,
                                        AccentPreset.OBSIDIAN_GOLD,
                                        AccentPreset.DEEP_EMERALD,
                                    ).forEach { preset ->
                                        val selected = appearance.accentPreset == preset
                                        Surface(
                                            onClick = {
                                                FeedbackController.onToggle(view)
                                                onUpdateAppearance(appearance.copy(accentPreset = preset))
                                            },
                                            shape = RoundedCornerShape(999.dp),
                                            color = if (selected) colors.actionBg else colors.sandSurface,
                                            border = BorderStroke(1.dp, if (selected) colors.actionBg else colors.border),
                                            modifier = Modifier.weight(1f).height(48.dp),
                                        ) {
                                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp)) {
                                                Text(
                                                    text = preset.label.substringBefore(' '),
                                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                                    color = if (selected) colors.actionFg else colors.inkPrimary,
                                                    maxLines = 1,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                (0..2).forEach { idx ->
                    val active = idx == stepIndex
                    Box(
                        modifier = Modifier
                            .height(7.dp)
                            .width(if (active) 24.dp else 7.dp)
                            .clip(CircleShape)
                            .background(if (active) colors.actionBg else colors.border),
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (stepIndex > 0) {
                    GunmetalOutlinedButton(
                        text = "Back",
                        onClick = {
                            FeedbackController.onToggle(view)
                            stepIndex--
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
                val isLast = stepIndex == 2
                GunmetalButton(
                    text = if (isLast) "Enter LocalVault" else "Next",
                    onClick = {
                        if (isLast) {
                            FeedbackController.onComplete(view)
                            onFinish()
                        } else {
                            FeedbackController.onSend(view)
                            stepIndex++
                        }
                    },
                    modifier = Modifier
                        .weight(if (stepIndex > 0) 1.6f else 1f)
                        .testTag(if (isLast) "tutorial_finish_btn" else "tutorial_next_btn"),
                )
            }
        }
    }
}

/**
 * One-time compact "What's New" bottom sheet shown after app version upgrades.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WhatsNewSheet(
    versionName: String,
    onDismiss: () -> Unit,
) {
    val colors = VaultTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.card,
        contentColor = colors.inkPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "What's New in v$versionName",
                style = MaterialTheme.typography.titleLarge,
                color = colors.inkPrimary,
            )
            listOf(
                "Direct In-App Model Downloads" to "Download recommended Hub & Studio models directly inside LocalVault with smart repo file matching.",
                "Universal GGUF Smart Router" to "Pre-flight classification auto-pairs VLM mmproj projectors and safely routes LLMs, MoE, and Embedding models.",
                "Multi-Tab Chat & Studio Split" to "Switch or delete independent AI chat tabs with +, plus separate Image & Video model advisors.",
                "Gunmetal Cream & Anti-Lag Engine" to "Hardware-aware RAM guardrails, off-main Markdown caching, and AES-256-GCM local encryption.",
            ).forEach { (title, desc) ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.sandSurface,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(title, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold), color = colors.inkPrimary)
                        Text(desc, style = MaterialTheme.typography.labelSmall, color = colors.slateSecondary)
                    }
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            GunmetalButton(
                text = "Got It",
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth().testTag("whats_new_dismiss_btn"),
            )
        }
    }
}
