package com.example.ui.components

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.feedback.FeedbackController
import com.example.core.hardware.RamBudgetCalculator
import com.example.core.performance.LocalUiPerformanceProfile
import com.example.core.social.DeveloperChannelLauncher
import com.example.core.social.YouTubeLaunchResult
import com.example.data.hub.HubModelFile
import com.example.data.hub.RecommendedModels
import com.example.domain.model.AccentPreset
import com.example.domain.model.AppAppearanceConfig
import com.example.domain.model.HardwareProfile
import com.example.domain.model.ThemeMode
import com.example.ui.theme.VaultTheme

/**
 * First-launch & replayable onboarding flow:
 * - Stage 0 (Welcome Intro): Greets the user, explains what LocalVault (OPENOFF AI) is,
 *   its offline-first purpose, its core capabilities, and who created it (TRB Fire Ops / Ayush Mondal),
 *   then invites the user to start the guided tutorial.
 * - Stages 1..3 (Interactive Tutorial):
 *   Step 1: Offline Privacy Vault & Workspace Navigation
 *   Step 2: Live Hardware Scan + 1-Tap Starter Model Setup
 *   Step 3: Signature Look, Theme & Accent Picker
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
    val context = LocalContext.current
    val colors = VaultTheme.colors
    val perf = LocalUiPerformanceProfile.current
    // 0 = Welcome & App Intro, 1..3 = Tutorial Steps 1..3
    var stageIndex by rememberSaveable { mutableIntStateOf(0) }
    val (recommendedList, bestFileName) = androidx.compose.runtime.remember(profile.totalRamBytes, profile.availableRamBytes) {
        RecommendedModels.pickForDevice(profile)
    }
    val starter = androidx.compose.runtime.remember(recommendedList, bestFileName) {
        recommendedList.firstOrNull { it.file.fileName == bestFileName } ?: recommendedList.firstOrNull()
    }

    BackHandler(enabled = stageIndex > 0) {
        FeedbackController.onToggle(view)
        stageIndex--
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        colors.background,
                        colors.card.copy(alpha = 0.45f),
                        colors.background,
                    ),
                ),
            )
            .windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 540.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = colors.sandSurface,
                    border = BorderStroke(1.dp, colors.border),
                ) {
                    Text(
                        text = if (stageIndex == 0) {
                            stringResource(R.string.intro_badge)
                        } else {
                            "TUTORIAL · STEP $stageIndex OF 3"
                        },
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = colors.optimalFg,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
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

            Spacer(modifier = Modifier.height(10.dp))

            AnimatedContent(
                targetState = stageIndex,
                transitionSpec = {
                    val dur = perf.transitionMs
                    (fadeIn(tween(dur)) + slideInHorizontally(tween(dur)) { it / 8 }) togetherWith
                        (fadeOut(tween(dur / 2)) + slideOutHorizontally(tween(dur / 2)) { -it / 8 })
                },
                label = "onboarding_step",
            ) { idx ->
                when (idx) {
                    0 -> WelcomeAppIntroCard(
                        onOpenCreatorChannel = {
                            FeedbackController.onToggle(view)
                            when (DeveloperChannelLauncher.openYouTubeChannel(context)) {
                                YouTubeLaunchResult.OpenedYouTubeApp -> Unit
                                YouTubeLaunchResult.OpenedBrowser -> {
                                    Toast.makeText(
                                        context,
                                        "Opening TRB Fire Ops on YouTube…",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                                YouTubeLaunchResult.Failed -> {
                                    Toast.makeText(
                                        context,
                                        "No YouTube app or browser found to open channel.",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }
                        },
                    )

                    else -> Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = colors.card,
                        border = BorderStroke(1.dp, colors.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("tutorial_step_card"),
                    ) {
                        Column(
                            modifier = Modifier.padding(22.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            when (idx) {
                                1 -> {
                                    Box(
                                        modifier = Modifier
                                            .size(52.dp)
                                            .background(colors.actionBg, RoundedCornerShape(16.dp)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            Icons.Outlined.Shield,
                                            contentDescription = null,
                                            tint = colors.actionFg,
                                            modifier = Modifier.size(26.dp),
                                        )
                                    }
                                    Text(
                                        "100% Offline. Zero Cloud.",
                                        style = MaterialTheme.typography.headlineMedium,
                                        color = colors.inkPrimary,
                                    )
                                    Text(
                                        text = "Use Chat for local LLM talks, Studio for voice, vision & Document Q&A, Hub to fetch models, Vault to manage storage, and Monitor for hardware telemetry & updates.",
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
                                            Icon(
                                                Icons.Outlined.Lock,
                                                contentDescription = null,
                                                tint = colors.inkPrimary,
                                                modifier = Modifier.size(20.dp),
                                            )
                                            Column {
                                                Text(
                                                    "AES-256-GCM Vault & Offline Lock",
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = colors.inkPrimary,
                                                )
                                                Text(
                                                    "Toggle Offline Lock anytime in the top bar to hard-block every network call.",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = colors.mutedCaption,
                                                )
                                            }
                                        }
                                    }
                                }

                                2 -> {
                                    Box(
                                        modifier = Modifier
                                            .size(52.dp)
                                            .background(colors.actionBg, RoundedCornerShape(16.dp)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            Icons.Outlined.Memory,
                                            contentDescription = null,
                                            tint = colors.actionFg,
                                            modifier = Modifier.size(26.dp),
                                        )
                                    }
                                    Text(
                                        "Hardware Scan Complete",
                                        style = MaterialTheme.typography.headlineMedium,
                                        color = colors.inkPrimary,
                                    )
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
                                        Column(
                                            modifier = Modifier.padding(14.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Text(
                                                "${profile.tier.label} · ${profile.tier.ramRange}",
                                                style = MaterialTheme.typography.titleMedium,
                                                color = colors.inkPrimary,
                                            )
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
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("onboarding_starter_download_btn"),
                                        )
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Icon(
                                                Icons.Outlined.Download,
                                                contentDescription = null,
                                                tint = colors.mutedCaption,
                                                modifier = Modifier.size(14.dp),
                                            )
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
                                        Icon(
                                            Icons.Outlined.Palette,
                                            contentDescription = null,
                                            tint = colors.actionFg,
                                            modifier = Modifier.size(26.dp),
                                        )
                                    }
                                    Text(
                                        "Signature Look & Accent",
                                        style = MaterialTheme.typography.headlineMedium,
                                        color = colors.inkPrimary,
                                    )
                                    Text(
                                        text = "Locked to Gunmetal Cream by default. Pick your surface and optional accent anytime in Monitor.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.slateSecondary,
                                    )
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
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
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(48.dp),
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
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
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
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(48.dp),
                                            ) {
                                                Box(
                                                    contentAlignment = Alignment.Center,
                                                    modifier = Modifier.padding(horizontal = 6.dp),
                                                ) {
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
            }

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                (0..3).forEach { idx ->
                    val active = idx == stageIndex
                    Box(
                        modifier = Modifier
                            .height(7.dp)
                            .width(if (active) 24.dp else 7.dp)
                            .clip(CircleShape)
                            .background(if (active) colors.actionBg else colors.border),
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (stageIndex > 0) {
                    GunmetalOutlinedButton(
                        text = "Back",
                        onClick = {
                            FeedbackController.onToggle(view)
                            stageIndex--
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tutorial_back_btn"),
                    )
                }
                when (stageIndex) {
                    0 -> GunmetalButton(
                        text = stringResource(R.string.intro_start_tutorial),
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.PlayArrow,
                                contentDescription = null,
                                tint = colors.actionFg,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        onClick = {
                            FeedbackController.onSend(view)
                            stageIndex = 1
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("intro_start_tutorial_btn"),
                    )

                    3 -> GunmetalButton(
                        text = "Enter LocalVault",
                        onClick = {
                            FeedbackController.onComplete(view)
                            onFinish()
                        },
                        modifier = Modifier
                            .weight(1.6f)
                            .testTag("tutorial_finish_btn"),
                    )

                    else -> GunmetalButton(
                        text = "Next",
                        onClick = {
                            FeedbackController.onSend(view)
                            stageIndex++
                        },
                        modifier = Modifier
                            .weight(1.6f)
                            .testTag("tutorial_next_btn"),
                    )
                }
            }
        }
    }
}

@Composable
private fun WelcomeAppIntroCard(
    onOpenCreatorChannel: () -> Unit,
) {
    val colors = VaultTheme.colors
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = colors.card,
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("welcome_intro_card"),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Welcome Greeting & Identity Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Image(
                    painter = painterResource(id = R.drawable.localvault_icon_fg_1797664520842),
                    contentDescription = stringResource(R.string.cd_app_emblem),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .border(1.dp, colors.border, RoundedCornerShape(16.dp)),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.intro_welcome_title),
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                        color = colors.inkPrimary,
                    )
                    Text(
                        text = "OPENOFF AI · Offline AI Workspace",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.optimalFg,
                    )
                }
            }

            // What this app is
            IntroInfoBlock(
                title = stringResource(R.string.intro_what_is_title),
                body = stringResource(R.string.intro_what_is_body),
                icon = Icons.Outlined.AutoAwesome,
            )

            // Its purpose
            IntroInfoBlock(
                title = stringResource(R.string.intro_purpose_title),
                body = stringResource(R.string.intro_purpose_body),
                icon = Icons.Outlined.Security,
            )

            // Core functions
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.intro_functions_title),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = colors.inkPrimary,
                )
                IntroFunctionRow(
                    icon = Icons.Outlined.ChatBubbleOutline,
                    title = "Offline AI Chat & Multi-Tab Conversations",
                    detail = "Run GGUF models with streaming replies, code blocks, and prompts without internet.",
                )
                IntroFunctionRow(
                    icon = Icons.Outlined.AutoAwesome,
                    title = "Multimodal AI Studio & Live Camera Vision",
                    detail = "Voice speech tools, Document Q&A, CameraX live detection, and model routing.",
                )
                IntroFunctionRow(
                    icon = Icons.Outlined.CloudDownload,
                    title = "Smart Model Hub & Local File Vault",
                    detail = "One-tap Hugging Face downloads with SHA-256 verification or SAF local import.",
                )
                IntroFunctionRow(
                    icon = Icons.Outlined.VerifiedUser,
                    title = "RAM Guardrails & GitHub Self-Updater",
                    detail = "Hardware memory budgeting plus verified HTTPS update checks from GitHub Releases.",
                )
            }

            // Who created it
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = colors.sandSurface,
                border = BorderStroke(1.dp, colors.border),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("intro_creator_card"),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.developer_ayush_photo),
                            contentDescription = stringResource(R.string.cd_developer_photo),
                            contentScale = ContentScale.Crop,
                            alignment = BiasAlignment(0f, -0.35f),
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .border(1.dp, colors.border, CircleShape),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.intro_creator_title),
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = colors.inkPrimary,
                            )
                            Text(
                                text = stringResource(R.string.intro_creator_body),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.slateSecondary,
                            )
                        }
                    }
                    Button(
                        onClick = onOpenCreatorChannel,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFFF0000),
                            contentColor = Color.White,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("intro_youtube_btn"),
                    ) {
                        YouTubeLogoMark()
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Visit TRB Fire Ops on YouTube",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun IntroInfoBlock(
    title: String,
    body: String,
    icon: ImageVector,
) {
    val colors = VaultTheme.colors
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = colors.sandSurface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.optimalFg,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(20.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = colors.inkPrimary,
                )
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.slateSecondary,
                )
            }
        }
    }
}

@Composable
private fun IntroFunctionRow(
    icon: ImageVector,
    title: String,
    detail: String,
) {
    val colors = VaultTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .padding(top = 2.dp)
                .size(28.dp)
                .background(colors.sandSurface, RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.inkPrimary,
                modifier = Modifier.size(16.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = colors.inkPrimary,
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.labelSmall,
                color = colors.slateSecondary,
            )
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
                "Welcome Intro & Guided Tutorial" to "Starts with a clear overview of LocalVault, its purpose, capabilities, and creator before launching the 3-step setup tutorial.",
                "GitHub Releases Auto-Updater" to "Checks official GitHub Releases securely over HTTPS with SHA-256, package ID, and signing certificate verification.",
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
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("whats_new_dismiss_btn"),
            )
        }
    }
}
