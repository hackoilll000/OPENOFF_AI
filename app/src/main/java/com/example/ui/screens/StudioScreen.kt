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
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import com.example.core.hardware.RamBudgetCalculator
import com.example.core.pipeline.PipelineExecutionMode
import com.example.core.pipeline.PipelinePreset
import com.example.core.pipeline.PipelineUiState
import com.example.core.security.KeystoreManager
import com.example.data.download.DownloadStatus
import com.example.data.download.DownloadTaskState
import com.example.data.hub.CategoryRecommendations
import com.example.data.hub.ModelCategory
import com.example.data.hub.RecommendedModelPreset
import com.example.data.hub.RecommendedModels
import com.example.data.local.InstalledModelEntity
import com.example.data.local.StudioArtifactEntity
import com.example.domain.model.ExecutionMemoryPolicy
import com.example.domain.model.HardwareProfile
import com.example.domain.model.ModelCategory as ToolkitCategory
import com.example.ui.components.CreamCard
import com.example.ui.components.GunmetalButton
import com.example.ui.components.GunmetalOutlinedButton
import com.example.ui.components.PipelineStudioSection
import com.example.ui.components.VaultTopBar
import com.example.ui.components.formatDownloadStatusLine
import com.example.ui.theme.VaultTheme

private enum class StudioMode {
    IMAGE,
    VIDEO,
    PIPELINE,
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
    onOpenHubForModel: (categoryHubKey: String, query: String) -> Unit = { _, _ -> },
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
    var advisorCategory by remember { mutableStateOf(ModelCategory.UNCENSORED) }
    var prompt by remember { mutableStateOf("") }
    var negative by remember { mutableStateOf("blurry, distorted, low quality") }
    var aspect by remember { mutableStateOf(if (profile.tier.code <= 1) "384x384" else "512x512") }
    var steps by remember { mutableFloatStateOf(if (profile.tier.code <= 1) 4f else 8f) }

    val imageRec = remember(profile.availableRamBytes, profile.totalRamBytes) {
        RecommendedModels.pickForCategory(ModelCategory.IMAGE, profile)
    }
    val videoRec = remember(profile.availableRamBytes, profile.totalRamBytes) {
        RecommendedModels.pickForCategory(ModelCategory.VIDEO, profile)
    }
    val advisorRec = remember(advisorCategory, profile.availableRamBytes, profile.totalRamBytes) {
        RecommendedModels.pickForCategory(advisorCategory, profile)
    }
    val advisorCategories = remember {
        listOf(
            ModelCategory.UNCENSORED,
            ModelCategory.CODE,
            ModelCategory.LLM,
            ModelCategory.VISION,
            ModelCategory.AUDIO,
            ModelCategory.TTS,
        )
    }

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
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ModeTabPill(
                        label = "Image",
                        selected = studioMode == StudioMode.IMAGE,
                        icon = { Icon(Icons.Outlined.AutoAwesome, null, modifier = Modifier.size(16.dp)) },
                        onClick = { studioMode = StudioMode.IMAGE },
                        modifier = Modifier.weight(1f).testTag("studio_image_tab"),
                    )
                    ModeTabPill(
                        label = "Video",
                        selected = studioMode == StudioMode.VIDEO,
                        icon = { Icon(Icons.Outlined.Movie, null, modifier = Modifier.size(16.dp)) },
                        onClick = { studioMode = StudioMode.VIDEO },
                        modifier = Modifier.weight(1f).testTag("studio_video_tab"),
                    )
                    ModeTabPill(
                        label = "Pipeline",
                        selected = studioMode == StudioMode.PIPELINE,
                        icon = { Icon(Icons.Outlined.Hub, null, modifier = Modifier.size(16.dp)) },
                        onClick = { studioMode = StudioMode.PIPELINE },
                        modifier = Modifier.weight(1f).testTag("studio_pipeline_tab"),
                    )
                }
            }

            if (studioMode == StudioMode.PIPELINE) {
                item(key = "pipeline_studio_section") {
                    PipelineStudioSection(
                        pipelineState = pipelineState,
                        lifecycleLog = pipelineLifecycleLog,
                        executionPolicy = executionPolicy,
                        installedModels = installedModels,
                        onApplyPreset = onApplyPipelinePreset,
                        onSetExecutionMode = onSetPipelineExecutionMode,
                        onToggleStep = onTogglePipelineStep,
                        onMoveStep = onMovePipelineStep,
                        onRemoveStep = onRemovePipelineStep,
                        onAddStep = onAddPipelineStep,
                        onAssignModelToStep = onAssignModelToPipelineStep,
                        onRunPipeline = onRunPipeline,
                    )
                }
            }

            if (studioMode == StudioMode.VIDEO && profile.tier.code < 2) {
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = colors.riskBg,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Icon(Icons.Outlined.WarningAmber, null, tint = colors.riskFg, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "Local video diffusion requires Tier 2 (8 GB+ RAM) or Tier 3 (12 GB+ RAM). Your device is ${profile.tier.label} (${profile.tier.ramRange}).",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.inkPrimary,
                            )
                        }
                    }
                }
            }

            if (studioMode != StudioMode.PIPELINE && !hasStableDiffusion) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = colors.sandSurface,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Note: stable-diffusion.cpp is compiled when building with -PenableNativeBuild=true via the included CI workflow.",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.slateSecondary,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
            }

            if (studioMode != StudioMode.PIPELINE) {
            item {
                CreamCard {
                    Text("Prompt", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it },
                        placeholder = { Text("Describe the scene to generate offline…", color = colors.mutedCaption) },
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
                                modifier = Modifier.height(48.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 14.dp),
                                ) {
                                    Text(
                                        text = p.take(26) + "…",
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
                    Text("Resolution", style = MaterialTheme.typography.labelLarge, color = colors.slateSecondary)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        aspects.forEach { res ->
                            val selected = aspect == res
                            Surface(
                                onClick = { aspect = res },
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) colors.actionBg else colors.sandSurface,
                                modifier = Modifier.height(48.dp),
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
            }

            item(key = "studio_image_models_card") {
                StudioCategoryModelListCard(
                    title = "Image Generating Models (Offline)",
                    subtitle = "Dedicated text-to-image list — direct in-app download · ${profile.tier.label}",
                    recommendation = imageRec,
                    profile = profile,
                    accentBadge = "IMAGE ONLY",
                    installedModels = installedModels,
                    downloadTasks = downloadTasks,
                    resolvingPresetKey = resolvingPresetKey,
                    onDownloadPreset = onDownloadPreset,
                    onPauseDownload = onPauseDownload,
                    onRetryDownload = onRetryDownload,
                    onCancelDownload = onCancelDownload,
                    onOpenVault = onOpenVault,
                )
            }

            item(key = "studio_video_models_card") {
                StudioCategoryModelListCard(
                    title = "Video Generating Models (Offline)",
                    subtitle = "Dedicated text-to-video list — heavier RAM (best on 8–12 GB+)",
                    recommendation = videoRec,
                    profile = profile,
                    accentBadge = "VIDEO ONLY",
                    installedModels = installedModels,
                    downloadTasks = downloadTasks,
                    resolvingPresetKey = resolvingPresetKey,
                    onDownloadPreset = onDownloadPreset,
                    onPauseDownload = onPauseDownload,
                    onRetryDownload = onRetryDownload,
                    onCancelDownload = onCancelDownload,
                    onOpenVault = onOpenVault,
                )
            }

            item(key = "studio_device_advisor_card") {
                CreamCard {
                    Text(
                        text = "Best Working AI for Your Phone",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.inkPrimary,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Auto-ranked for ${profile.tier.label} · ${RamBudgetCalculator.formatBytes(profile.availableRamBytes)} free RAM",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.slateSecondary,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        advisorCategories.forEach { cat ->
                            val selected = advisorCategory == cat
                            Surface(
                                onClick = { advisorCategory = cat },
                                shape = RoundedCornerShape(999.dp),
                                color = if (selected) colors.actionBg else colors.sandSurface,
                                border = BorderStroke(1.dp, if (selected) colors.actionBg else colors.border),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("studio_advisor_cat_${cat.name.lowercase()}"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = cat.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (selected) colors.actionFg else colors.inkPrimary,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = advisorCategory.description,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.mutedCaption,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        advisorRec.items.take(3).forEachIndexed { idx, preset ->
                            val file = preset.file
                            val taskId = "${file.repoId}::${file.fileName}"
                            val task = downloadTasks[taskId]
                                ?: if (!preset.isDirectDownload) {
                                    downloadTasks.values.firstOrNull {
                                        it.repoId.equals(file.repoId, ignoreCase = true) &&
                                            it.status != DownloadStatus.CANCELLED
                                    }
                                } else null
                            val activeTaskId = task?.id ?: taskId
                            val isInstalled = task?.status == DownloadStatus.COMPLETED ||
                                installedModels.any {
                                    it.id == taskId || (!preset.isDirectDownload &&
                                        it.repoId.equals(file.repoId, ignoreCase = true) &&
                                        !it.fileName.contains("mmproj", ignoreCase = true))
                                }
                            StudioPresetRow(
                                preset = preset,
                                badges = RecommendedModels.badgeForPreset(preset, advisorRec),
                                freeRamMb = (profile.availableRamBytes / (1024L * 1024L)).coerceAtLeast(0L),
                                task = task,
                                isInstalled = isInstalled,
                                isResolving = resolvingPresetKey == taskId,
                                testTag = "studio_advisor_dl_${advisorCategory.name.lowercase()}_$idx",
                                onDownload = { onDownloadPreset(preset) },
                                onPause = { onPauseDownload(activeTaskId) },
                                onRetry = { onRetryDownload(activeTaskId) },
                                onCancel = { onCancelDownload(activeTaskId) },
                                onOpenVault = onOpenVault,
                            )
                        }
                    }
                }
            }

            if (artifacts.isNotEmpty()) {
                item {
                    Text("Local Gallery", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
                }
                items(artifacts, key = { it.id }) { art ->
                    CreamCard {
                        Text(
                            text = KeystoreManager.decrypt(art.promptEncrypted),
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.inkPrimary,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "${art.kind.uppercase()} · ${art.aspectRatio} · ${art.steps} steps",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.mutedCaption,
                        )
                    }
                }
            }
            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun StudioCategoryModelListCard(
    title: String,
    subtitle: String,
    recommendation: CategoryRecommendations,
    profile: HardwareProfile,
    accentBadge: String,
    installedModels: List<InstalledModelEntity>,
    downloadTasks: Map<String, DownloadTaskState>,
    resolvingPresetKey: String?,
    onDownloadPreset: (RecommendedModelPreset) -> Unit,
    onPauseDownload: (String) -> Unit,
    onRetryDownload: (String) -> Unit,
    onCancelDownload: (String) -> Unit,
    onOpenVault: () -> Unit,
) {
    val colors = VaultTheme.colors
    val freeRamMb = (profile.availableRamBytes / (1024L * 1024L)).coerceAtLeast(0L)
    CreamCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.inkPrimary,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.slateSecondary,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = colors.actionBg,
            ) {
                Text(
                    text = accentBadge,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.actionFg,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            recommendation.items.take(3).forEachIndexed { idx, preset ->
                val file = preset.file
                val taskId = "${file.repoId}::${file.fileName}"
                val task = downloadTasks[taskId]
                    ?: if (!preset.isDirectDownload) {
                        downloadTasks.values.firstOrNull {
                            it.repoId.equals(file.repoId, ignoreCase = true) &&
                                it.status != DownloadStatus.CANCELLED
                        }
                    } else null
                val activeTaskId = task?.id ?: taskId
                val isInstalled = task?.status == DownloadStatus.COMPLETED ||
                    installedModels.any {
                        it.id == taskId || (!preset.isDirectDownload &&
                            it.repoId.equals(file.repoId, ignoreCase = true) &&
                            !it.fileName.contains("mmproj", ignoreCase = true))
                    }
                StudioPresetRow(
                    preset = preset,
                    badges = RecommendedModels.badgeForPreset(preset, recommendation),
                    freeRamMb = freeRamMb,
                    task = task,
                    isInstalled = isInstalled,
                    isResolving = resolvingPresetKey == taskId,
                    testTag = "studio_dl_${recommendation.category.name.lowercase()}_$idx",
                    onDownload = { onDownloadPreset(preset) },
                    onPause = { onPauseDownload(activeTaskId) },
                    onRetry = { onRetryDownload(activeTaskId) },
                    onCancel = { onCancelDownload(activeTaskId) },
                    onOpenVault = onOpenVault,
                )
            }
        }
    }
}

@Composable
private fun StudioPresetRow(
    preset: RecommendedModelPreset,
    badges: List<String>,
    freeRamMb: Long,
    task: DownloadTaskState?,
    isInstalled: Boolean,
    isResolving: Boolean,
    testTag: String,
    onDownload: () -> Unit,
    onPause: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onOpenVault: () -> Unit,
) {
    val colors = VaultTheme.colors
    val fitsNow = freeRamMb >= preset.minFreeRamMb
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = colors.sandSurface,
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = preset.title,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (isInstalled) {
                    Surface(shape = RoundedCornerShape(999.dp), color = colors.optimalBg) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(Icons.Outlined.CheckCircle, null, tint = colors.optimalFg, modifier = Modifier.size(12.dp))
                            Text(
                                text = "Installed",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.optimalFg,
                            )
                        }
                    }
                } else {
                    badges.take(2).forEach { badge ->
                        val badgeBg = when (badge) {
                            "Best Fit" -> colors.optimalBg
                            "Fastest" -> colors.actionBg
                            else -> colors.card
                        }
                        val badgeFg = when (badge) {
                            "Best Fit" -> colors.optimalFg
                            "Fastest" -> colors.actionFg
                            else -> colors.inkPrimary
                        }
                        Surface(shape = RoundedCornerShape(999.dp), color = badgeBg) {
                            Text(
                                text = badge,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = badgeFg,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
            Text(
                text = preset.tagline,
                style = MaterialTheme.typography.labelSmall,
                color = colors.slateSecondary,
            )
            Text(
                text = "${RamBudgetCalculator.formatBytes(preset.file.sizeBytes)} · ${
                    if (fitsNow) "Fits free RAM" else "Needs ~${preset.minFreeRamMb} MB free"
                }",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                color = if (fitsNow) colors.optimalFg else colors.riskFg,
            )
            if (task != null && task.status != DownloadStatus.COMPLETED && task.status != DownloadStatus.CANCELLED) {
                Text(
                    text = formatDownloadStatusLine(task),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = if (task.status == DownloadStatus.FAILED) colors.blockedFg else colors.inkPrimary,
                )
                if (task.status != DownloadStatus.FAILED) {
                    if (task.status == DownloadStatus.CONNECTING ||
                        task.status == DownloadStatus.VERIFYING ||
                        task.expectedSizeBytes <= 0L
                    ) {
                        LinearProgressIndicator(
                            color = colors.actionBg,
                            trackColor = colors.border,
                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                        )
                    } else {
                        LinearProgressIndicator(
                            progress = { task.progress },
                            color = colors.actionBg,
                            trackColor = colors.border,
                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    isInstalled -> {
                        GunmetalButton(
                            text = "Open in Vault",
                            onClick = onOpenVault,
                            modifier = Modifier.weight(1f).testTag(testTag),
                        )
                    }
                    isResolving -> {
                        GunmetalButton(
                            text = "Finding file…",
                            onClick = {},
                            enabled = false,
                            leadingIcon = {
                                CircularProgressIndicator(color = colors.inkPrimary, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                            },
                            modifier = Modifier.weight(1f).testTag(testTag),
                        )
                    }
                    task?.status == DownloadStatus.CONNECTING -> {
                        GunmetalButton(text = "Starting…", onClick = {}, enabled = false, modifier = Modifier.weight(1f))
                        GunmetalOutlinedButton(text = "Cancel", onClick = onCancel, modifier = Modifier.weight(0.75f))
                    }
                    task?.status == DownloadStatus.DOWNLOADING -> {
                        val pct = if (task.expectedSizeBytes > 0L) " (${(task.progress * 100).toInt()}%)" else ""
                        GunmetalButton(text = "Pause$pct", onClick = onPause, modifier = Modifier.weight(1f))
                        GunmetalOutlinedButton(text = "Cancel", onClick = onCancel, modifier = Modifier.weight(0.75f))
                    }
                    task?.status == DownloadStatus.PAUSED -> {
                        val pct = if (task.expectedSizeBytes > 0L) " (${(task.progress * 100).toInt()}%)" else ""
                        GunmetalButton(text = "Resume$pct", onClick = onRetry, modifier = Modifier.weight(1f))
                        GunmetalOutlinedButton(text = "Cancel", onClick = onCancel, modifier = Modifier.weight(0.75f))
                    }
                    task?.status == DownloadStatus.FAILED -> {
                        GunmetalButton(text = "Retry", onClick = onRetry, modifier = Modifier.weight(1f))
                        GunmetalOutlinedButton(text = "Cancel", onClick = onCancel, modifier = Modifier.weight(0.75f))
                    }
                    else -> {
                        GunmetalButton(
                            text = "Download",
                            onClick = onDownload,
                            leadingIcon = {
                                Icon(Icons.Outlined.Download, null, modifier = Modifier.size(16.dp))
                            },
                            modifier = Modifier.weight(1f).testTag(testTag),
                        )
                    }
                }
            }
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
        shape = RoundedCornerShape(14.dp),
        color = if (selected) colors.actionBg else colors.card,
        border = BorderStroke(1.dp, if (selected) colors.actionBg else colors.border),
        modifier = modifier.height(48.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.material3.LocalContentColor provides (if (selected) colors.actionFg else colors.inkPrimary),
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
