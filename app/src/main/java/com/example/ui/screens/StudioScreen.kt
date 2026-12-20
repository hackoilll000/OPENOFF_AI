package com.example.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.pipeline.PipelineExecutionMode
import com.example.core.pipeline.PipelinePreset
import com.example.core.pipeline.PipelineUiState
import com.example.core.security.KeystoreManager
import com.example.data.download.DownloadTaskState
import com.example.data.hub.RecommendedModelPreset
import com.example.data.local.InstalledModelEntity
import com.example.data.local.StudioArtifactEntity
import com.example.domain.model.ExecutionMemoryPolicy
import com.example.domain.model.HardwareProfile
import com.example.domain.model.ModelCategory as ToolkitCategory
import com.example.ui.components.CreamCard
import com.example.ui.components.GunmetalButton
import com.example.ui.components.VaultTopBar
import com.example.ui.theme.VaultTheme
import java.io.File

private enum class StudioMode {
    IMAGE,
    VIDEO,
}

@Composable
fun StudioScreen(
    profile: HardwareProfile,
    artifacts: List<StudioArtifactEntity>,
    vaultLocked: Boolean,
    hasStableDiffusion: Boolean,
    installedModels: List<InstalledModelEntity> = emptyList(),
    downloadTasks: Map<String, DownloadTaskState> = emptyMap(),
    resolvingPresetKey: String? = null,
    pipelineState: PipelineUiState = PipelineUiState(),
    pipelineLifecycleLog: List<String> = emptyList(),
    executionPolicy: ExecutionMemoryPolicy = ExecutionMemoryPolicy.MEMORY_SAVER,
    onToggleVault: () -> Unit,
    onGenerate: (prompt: String, negative: String, aspect: String, steps: Int, seed: Long, isVideo: Boolean) -> Unit,
    onDownloadPreset: (RecommendedModelPreset) -> Unit = {},
    onPauseDownload: (String) -> Unit = {},
    onRetryDownload: (String) -> Unit = {},
    onCancelDownload: (String) -> Unit = {},
    onOpenVault: () -> Unit = {},
    onOpenHubForModel: (String, String) -> Unit = { _, _ -> },
    onApplyPipelinePreset: (PipelinePreset) -> Unit = {},
    onSetPipelineExecutionMode: (PipelineExecutionMode) -> Unit = {},
    onTogglePipelineStep: (String, Boolean) -> Unit = { _, _ -> },
    onMovePipelineStep: (String, Int) -> Unit = { _, _ -> },
    onRemovePipelineStep: (String) -> Unit = {},
    onAddPipelineStep: (ToolkitCategory) -> Unit = {},
    onAssignModelToPipelineStep: (String, InstalledModelEntity?) -> Unit = { _, _ -> },
    onRunPipeline: (String) -> Unit = {},
) {
    val colors = VaultTheme.colors
    var studioMode by remember { mutableStateOf(StudioMode.IMAGE) }
    val modeVideo = studioMode == StudioMode.VIDEO
    var prompt by remember { mutableStateOf("") }
    var negative by remember { mutableStateOf("blurry, distorted, low quality, artifact, deformed") }
    var aspect by remember { mutableStateOf(if (profile.tier.code <= 1) "384x384" else "512x512") }
    var steps by remember { mutableFloatStateOf(if (profile.tier.code <= 1) 4f else 8f) }
    var isGenerating by remember { mutableStateOf(false) }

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
            .background(colors.background),
    ) {
        VaultTopBar(
            title = "AI Studio Canvas",
            subtitle = "Offline generative diffusion · ${profile.tier.label}",
            vaultLocked = vaultLocked,
            onToggleVault = onToggleVault,
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ModeTabPill(
                        label = "Image Generation",
                        selected = studioMode == StudioMode.IMAGE,
                        icon = { Icon(Icons.Outlined.AutoAwesome, null, modifier = Modifier.size(16.dp)) },
                        onClick = { studioMode = StudioMode.IMAGE },
                        modifier = Modifier.weight(1f).testTag("studio_image_tab"),
                    )
                    ModeTabPill(
                        label = "Video Generation",
                        selected = studioMode == StudioMode.VIDEO,
                        icon = { Icon(Icons.Outlined.Movie, null, modifier = Modifier.size(16.dp)) },
                        onClick = { studioMode = StudioMode.VIDEO },
                        modifier = Modifier.weight(1f).testTag("studio_video_tab"),
                    )
                }
            }

            // Prompt & Generation Workspace Card
            item {
                CreamCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (modeVideo) "Text-to-Video Prompt" else "Text-to-Image Prompt",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.inkPrimary,
                        )
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = colors.accentTealBg,
                        ) {
                            Text(
                                text = if (modeVideo) "LOCAL VIDEO" else "LOCAL DIFFUSION",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.accentTeal,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it },
                        placeholder = { Text("Describe what you want to create offline…", color = colors.mutedCaption) },
                        minLines = 3,
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colors.actionBg,
                            unfocusedBorderColor = colors.border,
                            focusedTextColor = colors.inkPrimary,
                            unfocusedTextColor = colors.inkPrimary,
                            cursorColor = colors.actionBg,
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
                                color = colors.sandSurface,
                                modifier = Modifier.height(36.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 12.dp),
                                ) {
                                    Text(
                                        text = p.take(24) + "…",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.inkPrimary,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("Negative Prompt", style = MaterialTheme.typography.labelLarge, color = colors.slateSecondary)
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = negative,
                        onValueChange = { negative = it },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colors.actionBg,
                            unfocusedBorderColor = colors.border,
                            focusedTextColor = colors.inkPrimary,
                            unfocusedTextColor = colors.inkPrimary,
                            cursorColor = colors.actionBg,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Text("Resolution & Aspect Ratio", style = MaterialTheme.typography.labelLarge, color = colors.slateSecondary)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        aspects.forEach { res ->
                            val selected = aspect == res
                            Surface(
                                onClick = { aspect = res },
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) colors.actionBg else colors.sandSurface,
                                modifier = Modifier.height(44.dp),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = res,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (selected) colors.actionFg else colors.inkPrimary,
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
                        Text("Sampling Steps", style = MaterialTheme.typography.labelLarge, color = colors.slateSecondary)
                        Text("${steps.toInt()} steps", style = MaterialTheme.typography.labelLarge, color = colors.inkPrimary)
                    }
                    Slider(
                        value = steps,
                        onValueChange = { steps = it },
                        valueRange = 2f..20f,
                        colors = SliderDefaults.colors(
                            thumbColor = colors.actionBg,
                            activeTrackColor = colors.actionBg,
                            inactiveTrackColor = colors.sandSurface,
                        ),
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    if (isGenerating) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = colors.accentTealBg,
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    color = colors.accentTeal,
                                    strokeWidth = 2.5.dp,
                                )
                                Text(
                                    text = if (modeVideo) "Rendering video frames in local canvas…" else "Synthesizing offline image via Tiled VAE…",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = colors.accentTeal,
                                )
                            }
                        }
                    } else {
                        GunmetalButton(
                            text = if (modeVideo) "Generate Video Clip" else "Generate Image Now",
                            enabled = prompt.isNotBlank(),
                            onClick = {
                                isGenerating = true
                                onGenerate(prompt.trim(), negative.trim(), aspect, steps.toInt(), -1L, modeVideo)
                                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                                    isGenerating = false
                                }, 2500L)
                            },
                            modifier = Modifier.fillMaxWidth().testTag("studio_generate_btn"),
                        )
                    }
                }
            }

            // Generated Artifacts Feed / Gallery
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Generated Gallery (${artifacts.size})",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.inkPrimary,
                    )
                    Text(
                        text = "Saved locally",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.mutedCaption,
                    )
                }
            }

            if (artifacts.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = colors.card,
                        border = BorderStroke(1.dp, colors.border),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(Icons.Outlined.Image, null, tint = colors.mutedCaption, modifier = Modifier.size(40.dp))
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "No generated images yet",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.inkPrimary,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Enter a prompt above and tap Generate Image Now.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.mutedCaption,
                            )
                        }
                    }
                }
            } else {
                items(artifacts, key = { it.id }) { art ->
                    val decryptedPrompt = runCatching { KeystoreManager.decrypt(art.promptEncrypted) }.getOrDefault(art.promptEncrypted)
                    val imgFile = File(art.filePath)
                    val bitmap = remember(art.filePath) {
                        if (imgFile.exists() && imgFile.isFile) {
                            runCatching { BitmapFactory.decodeFile(art.filePath) }.getOrNull()
                        } else null
                    }

                    CreamCard {
                        if (bitmap != null) {
                            androidx.compose.foundation.Image(
                                bitmap = bitmap.asImageBitmap(),
                                contentDescription = decryptedPrompt,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(260.dp)
                                    .clip(RoundedCornerShape(12.dp)),
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                        }
                        Text(
                            text = decryptedPrompt,
                            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                            color = colors.inkPrimary,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = colors.sandSurface,
                            ) {
                                Text(
                                    text = "${art.kind.uppercase()} · ${art.aspectRatio} · ${art.steps} steps",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.slateSecondary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                            Text(
                                text = java.text.SimpleDateFormat("MMM dd, HH:mm", java.util.Locale.US).format(java.util.Date(art.createdAtEpochMs)),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.mutedCaption,
                            )
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(24.dp)) }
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
    val colors = VaultTheme.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (selected) colors.actionBg else colors.card,
        border = BorderStroke(1.dp, if (selected) colors.actionBg else colors.border),
        modifier = modifier.height(48.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Box(modifier = Modifier.size(16.dp)) { icon() }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = if (selected) colors.actionFg else colors.inkPrimary,
                maxLines = 1,
            )
        }
    }
}
