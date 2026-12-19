package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.security.KeystoreManager
import com.example.data.local.StudioArtifactEntity
import com.example.domain.model.HardwareProfile
import com.example.ui.components.CreamCard
import com.example.ui.components.GunmetalButton
import com.example.ui.components.VaultTopBar
import com.example.ui.theme.CardWhite
import com.example.ui.theme.CreamBackground
import com.example.ui.theme.GunmetalBlack
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.MutedCaption
import com.example.ui.theme.RiskBg
import com.example.ui.theme.RiskOrange
import com.example.ui.theme.SandSurface
import com.example.ui.theme.SlateSecondary

@Composable
fun StudioScreen(
    profile: HardwareProfile,
    artifacts: List<StudioArtifactEntity>,
    vaultLocked: Boolean,
    hasStableDiffusion: Boolean,
    onToggleVault: () -> Unit,
    onGenerate: (prompt: String, negative: String, aspect: String, steps: Int, seed: Long, isVideo: Boolean) -> Unit,
) {
    var modeVideo by remember { mutableStateOf(false) }
    var prompt by remember { mutableStateOf("") }
    var negative by remember { mutableStateOf("blurry, distorted, low quality") }
    var aspect by remember { mutableStateOf(if (profile.tier.code <= 1) "384x384" else "512x512") }
    var steps by remember { mutableFloatStateOf(if (profile.tier.code <= 1) 4f else 8f) }

    val presets = remember {
        listOf(
            "Minimal ceramic studio lamp, warm cream backdrop",
            "Isometric cozy library diorama, soft daylight",
            "Monochrome architectural concrete staircase",
            "Editorial product shot, matte gunmetal watch",
        )
    }

    val aspects = remember(profile.tier) {
        if (profile.tier.code <= 1) listOf("384x384", "512x512") else listOf("512x512", "512x768", "768x512")
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CreamBackground),
    ) {
        VaultTopBar(
            title = "Studio",
            subtitle = "Tiled VAE · ${profile.tier.label} safe clamping",
            vaultLocked = vaultLocked,
            onToggleVault = onToggleVault,
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ModeTabPill(
                        label = "Image",
                        selected = !modeVideo,
                        icon = { Icon(Icons.Outlined.AutoAwesome, null, modifier = Modifier.size(16.dp)) },
                        onClick = { modeVideo = false },
                        modifier = Modifier.weight(1f).testTag("studio_image_tab"),
                    )
                    ModeTabPill(
                        label = "Video",
                        selected = modeVideo,
                        icon = { Icon(Icons.Outlined.Movie, null, modifier = Modifier.size(16.dp)) },
                        onClick = { modeVideo = true },
                        modifier = Modifier.weight(1f).testTag("studio_video_tab"),
                    )
                }
            }

            if (modeVideo && profile.tier.code < 2) {
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = RiskBg,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Icon(Icons.Outlined.WarningAmber, null, tint = RiskOrange, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "Local video diffusion requires Tier 2 (8 GB+ RAM) or Tier 3 (12 GB+ RAM). Your device is ${profile.tier.label} (${profile.tier.ramRange}).",
                                style = MaterialTheme.typography.bodyMedium,
                                color = InkPrimary,
                            )
                        }
                    }
                }
            }

            if (!hasStableDiffusion) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = SandSurface,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Note: stable-diffusion.cpp is compiled when building with -PenableNativeBuild=true via the included CI workflow.",
                            style = MaterialTheme.typography.labelSmall,
                            color = SlateSecondary,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
            }

            item {
                CreamCard {
                    Text("Prompt", style = MaterialTheme.typography.titleMedium, color = InkPrimary)
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it },
                        placeholder = { Text("Describe the scene to generate offline…", color = MutedCaption) },
                        minLines = 3,
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = GunmetalBlack,
                            unfocusedBorderColor = HairlineBorder,
                            focusedTextColor = InkPrimary,
                            unfocusedTextColor = InkPrimary,
                            cursorColor = GunmetalBlack,
                        ),
                        modifier = Modifier.fillMaxWidth().testTag("studio_prompt_input"),
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        presets.forEach { p ->
                            Surface(
                                onClick = { prompt = p },
                                shape = RoundedCornerShape(999.dp),
                                color = SandSurface,
                                modifier = Modifier.height(48.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 14.dp),
                                ) {
                                    Text(
                                        text = p.take(26) + "…",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = InkPrimary,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("Negative Prompt", style = MaterialTheme.typography.labelLarge, color = SlateSecondary)
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = negative,
                        onValueChange = { negative = it },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = GunmetalBlack,
                            unfocusedBorderColor = HairlineBorder,
                            focusedTextColor = InkPrimary,
                            unfocusedTextColor = InkPrimary,
                            cursorColor = GunmetalBlack,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Text("Resolution", style = MaterialTheme.typography.labelLarge, color = SlateSecondary)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        aspects.forEach { res ->
                            val selected = aspect == res
                            Surface(
                                onClick = { aspect = res },
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) GunmetalBlack else SandSurface,
                                modifier = Modifier.height(48.dp),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = res,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (selected) CreamBackground else InkPrimary,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Sampling Steps", style = MaterialTheme.typography.labelLarge, color = SlateSecondary)
                        Text("${steps.toInt()} steps", style = MaterialTheme.typography.labelLarge, color = InkPrimary)
                    }
                    Slider(
                        value = steps,
                        onValueChange = { steps = it },
                        valueRange = 2f..20f,
                        colors = SliderDefaults.colors(
                            thumbColor = GunmetalBlack,
                            activeTrackColor = GunmetalBlack,
                            inactiveTrackColor = SandSurface,
                        ),
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    GunmetalButton(
                        text = if (modeVideo) "Generate Local Clip" else "Generate Offline Image",
                        enabled = prompt.isNotBlank() && (!modeVideo || profile.tier.code >= 2),
                        onClick = {
                            onGenerate(prompt.trim(), negative.trim(), aspect, steps.toInt(), -1L, modeVideo)
                        },
                        modifier = Modifier.fillMaxWidth().testTag("studio_generate_btn"),
                    )
                }
            }

            if (artifacts.isNotEmpty()) {
                item {
                    Text("Local Gallery", style = MaterialTheme.typography.titleMedium, color = InkPrimary)
                }
                items(artifacts, key = { it.id }) { art ->
                    CreamCard {
                        Text(
                            text = KeystoreManager.decrypt(art.promptEncrypted),
                            style = MaterialTheme.typography.bodyLarge,
                            color = InkPrimary,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "${art.kind.uppercase()} · ${art.aspectRatio} · ${art.steps} steps",
                            style = MaterialTheme.typography.labelSmall,
                            color = MutedCaption,
                        )
                    }
                }
            }
            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun ModeTabPill(
    label: String,
    selected: Boolean,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (selected) GunmetalBlack else CardWhite,
        border = BorderStroke(1.dp, if (selected) GunmetalBlack else HairlineBorder),
        modifier = modifier.height(48.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.material3.LocalContentColor provides (if (selected) CreamBackground else InkPrimary),
            ) {
                icon()
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                )
            }
        }
    }
}
