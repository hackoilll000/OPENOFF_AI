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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.audio.UiSoundEffects
import com.example.core.hardware.RamBudgetCalculator
import com.example.domain.model.HardwareProfile
import com.example.ui.theme.CardWhite
import com.example.ui.theme.CreamBackground
import com.example.ui.theme.GunmetalBlack
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.OptimalGreen
import com.example.ui.theme.SandSurface
import com.example.ui.theme.SlateSecondary

private data class TutorialStep(
    val icon: ImageVector,
    val badge: String,
    val title: String,
    val summary: String,
    val controls: List<Pair<String, String>>,
)

@Composable
fun InteractiveTutorialOverlay(
    profile: HardwareProfile,
    onFinish: () -> Unit,
) {
    val context = LocalContext.current
    var stepIndex by remember { mutableIntStateOf(0) }

    val steps = remember(profile) {
        listOf(
            TutorialStep(
                icon = Icons.Outlined.Lock,
                badge = "STEP 1 OF 6 · WELCOME",
                title = "Your Private Offline AI Vault",
                summary = "LocalVault scanned your phone as ${profile.tier.label} (${profile.tier.ramRange}) with ${RamBudgetCalculator.formatBytes(profile.usableBudgetBytes)} safe AI RAM budget.",
                controls = listOf(
                    "Hub On / Offline Pill" to "Top-right button. Tap anytime to lock 100% of internet access inside the app.",
                    "No Account Needed" to "Zero signup, zero tracking, zero ads. Everything stays encrypted on your phone.",
                ),
            ),
            TutorialStep(
                icon = Icons.Outlined.Explore,
                badge = "STEP 2 OF 6 · HUB TAB",
                title = "Find & Download AI Models",
                summary = "Every model card shows its estimated file size (like ~400 MB, ~1 GB, ~4.4 GB) before you tap.",
                controls = listOf(
                    "Search & Category Pills" to "Filter LLM, Code, Vision, Uncensored, Audio, TTS, or Image models.",
                    "Inspect Button" to "Reads the remote GGUF header (first 64 KB) to verify exact RAM fit before downloading.",
                    "Download / Pause / Cancel" to "Resumes safely if Wi-Fi drops and checks SHA-256 integrity.",
                    "Folder Icon (Top Bar)" to "Import your own pre-downloaded .gguf or .onnx file from phone storage.",
                ),
            ),
            TutorialStep(
                icon = Icons.Outlined.Inventory2,
                badge = "STEP 3 OF 6 · VAULT TAB",
                title = "Manage & Run Installed Models",
                summary = "Only one heavy model stays in RAM at a time so budget Android phones don't crash.",
                controls = listOf(
                    "Load / Unload" to "Checks RAM safety first and auto-tunes context length if needed.",
                    "Bench Button" to "Measures tokens/sec decode speed, prefill speed, and response latency.",
                    "Pencil Icon" to "Set a custom encrypted persona / system prompt per model.",
                    "Trash Icon" to "Safely removes the model file to free internal storage.",
                ),
            ),
            TutorialStep(
                icon = Icons.Outlined.ChatBubbleOutline,
                badge = "STEP 4 OF 6 · CHAT TAB",
                title = "Chat, Vision, Code & Voice",
                summary = "A clean workspace modeled for effortless one-handed offline chatting.",
                controls = listOf(
                    "Model Switcher" to "Quickly jump between installed models from the bar above chat.",
                    "Think Button" to "Turns on step-by-step reasoning prompts for harder questions.",
                    "Image Icon" to "Attaches a photo using Android's zero-permission Photo Picker.",
                    "Mic Icon" to "Speaks your prompt into the input box using voice recognition.",
                    "Send / Stop Button" to "Gunmetal circle button. Sends your prompt or halts generation mid-stream.",
                    "Speaker / Copy Icons" to "Reads answers aloud with TTS or copies formatted code blocks.",
                ),
            ),
            TutorialStep(
                icon = Icons.Outlined.AutoAwesome,
                badge = "STEP 5 OF 6 · STUDIO TAB",
                title = "Offline Image & Video Studio",
                summary = "Auto-clamps resolution to your device tier to prevent out-of-memory crashes.",
                controls = listOf(
                    "Image / Video Toggle" to "Video generation is safely gated for 8 GB+ RAM devices.",
                    "Prompt Presets" to "Tap any preset pill to fill an example prompt instantly.",
                    "Resolution & Steps" to "Choose safe sizes (384×384 or 512×512 on Tier 0/1) and sampling steps.",
                ),
            ),
            TutorialStep(
                icon = Icons.Outlined.Tune,
                badge = "STEP 6 OF 6 · MONITOR TAB",
                title = "Hardware HUD, Pro Mode & Wipe",
                summary = "Keep your phone cool, fast, and completely under your control.",
                controls = listOf(
                    "Live Telemetry & Refresh" to "Shows available RAM, safe reserve, P/E CPU cores, SIMD flags, and heat.",
                    "Power Mode" to "Switch between Battery Saver, Balanced, and Turbo threading.",
                    "Pro Controls Toggle" to "Unlocks Temperature, Top-P, Top-K, Context Length, and KV Cache quant.",
                    "Panic Wipe" to "Clear chats only, or wipe everything including downloaded models.",
                ),
            ),
        )
    }

    val current = steps[stepIndex]

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CreamBackground.copy(alpha = 0.98f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = current.badge,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = OptimalGreen,
                )
                TextButton(
                    onClick = {
                        UiSoundEffects.playSoftTick(context)
                        onFinish()
                    },
                ) {
                    Text("Skip", color = SlateSecondary)
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            AnimatedContent(
                targetState = current,
                transitionSpec = {
                    (fadeIn(tween(220)) + slideInHorizontally(tween(240)) { it / 6 }) togetherWith
                        (fadeOut(tween(180)) + slideOutHorizontally(tween(200)) { -it / 6 })
                },
                label = "tutorial_step",
            ) { step ->
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = CardWhite,
                    border = BorderStroke(1.dp, HairlineBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(22.dp)) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .background(GunmetalBlack, RoundedCornerShape(14.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = step.icon,
                                contentDescription = null,
                                tint = CreamBackground,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = step.title,
                            style = MaterialTheme.typography.headlineMedium,
                            color = InkPrimary,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = step.summary,
                            style = MaterialTheme.typography.bodyMedium,
                            color = SlateSecondary,
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            step.controls.forEach { (btnName, desc) ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = SandSurface,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Text(
                                            text = btnName,
                                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                            color = InkPrimary,
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = desc,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = SlateSecondary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Animated dot indicator
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                steps.indices.forEach { idx ->
                    val active = idx == stepIndex
                    Box(
                        modifier = Modifier
                            .height(7.dp)
                            .width(if (active) 22.dp else 7.dp)
                            .clip(CircleShape)
                            .background(if (active) GunmetalBlack else HairlineBorder),
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (stepIndex > 0) {
                    GunmetalOutlinedButton(
                        text = "Back",
                        onClick = {
                            UiSoundEffects.playSoftTick(context)
                            stepIndex--
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
                val isLast = stepIndex == steps.lastIndex
                GunmetalButton(
                    text = if (isLast) "Start Using LocalVault" else "Next",
                    onClick = {
                        if (isLast) {
                            UiSoundEffects.playCompleteChime(context)
                            onFinish()
                        } else {
                            UiSoundEffects.playStepChime(context)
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
