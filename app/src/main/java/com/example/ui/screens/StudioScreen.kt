package com.example.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.CenterFocusWeak
import androidx.compose.material.icons.outlined.Movie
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
import com.example.core.hardware.RamBudgetCalculator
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
import com.example.ui.components.PipelineStudioSection
import com.example.ui.components.VaultTopBar
import com.example.ui.theme.VaultTheme
import com.example.ui.viewmodel.StudioUiState
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class StudioMode {
    IMAGE,
    VIDEO,
    LIVE_VISION,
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
    studioState: StudioUiState = StudioUiState(),
    onToggleVault: () -> Unit,
    onGenerate: (prompt: String, negative: String, aspect: String, steps: Int, seed: Long, isVideo: Boolean) -> Unit,
    onCancelGeneration: () -> Unit = {},
    onDismissError: () -> Unit = {},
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
    liveDetectorModelId: String? = null,
    liveDetectorStatus: String = "",
    liveDetectorLoading: Boolean = false,
    onSelectLiveDetectorModel: (InstalledModelEntity) -> Unit = {},
    onAnalyzeLiveFrame: (android.graphics.Bitmap, Float) -> Result<List<com.example.domain.model.DetectionBox>> = { _, _ ->
        Result.failure(IllegalStateException("No detector attached"))
    },
) {
    val colors = VaultTheme.colors
    var studioMode by remember { mutableStateOf(StudioMode.IMAGE) }
    val modeVideo = studioMode == StudioMode.VIDEO
    var prompt by remember { mutableStateOf("") }
    var negative by remember { mutableStateOf("blurry, distorted, low quality, artifact, deformed") }
    var aspect by remember { mutableStateOf(if (profile.tier.code <= 1) "384x384" else "512x512") }
    var steps by remember { mutableFloatStateOf(if (profile.tier.code <= 1) 4f else 8f) }

    val diffusionModels = remember(installedModels) {
        installedModels.filter { model ->
            val cat = runCatching { ToolkitCategory.valueOf(model.modelCategory) }.getOrNull()
            cat == ToolkitCategory.IMAGE_GENERATION ||
                model.modality.equals("IMAGE", ignoreCase = true) ||
                model.fileName.contains("sd", ignoreCase = true) ||
                model.fileName.contains("diffusion", ignoreCase = true) ||
                model.fileName.contains("flux", ignoreCase = true) ||
                model.fileName.contains("wan", ignoreCase = true) ||
                model.fileName.contains("ltx", ignoreCase = true)
        }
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
            title = "AI Studio Canvas",
            subtitle = "Offline diffusion & pipelines · ${profile.tier.label}",
            vaultLocked = vaultLocked,
            onToggleVault = onToggleVault,
        )

        if (studioMode == StudioMode.LIVE_VISION) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ModeTabPill(
                    label = "Image",
                    selected = false,
                    icon = { Icon(Icons.Outlined.AutoAwesome, "Image mode", modifier = Modifier.size(16.dp)) },
                    onClick = { studioMode = StudioMode.IMAGE },
                    modifier = Modifier.weight(1f).testTag("studio_image_tab"),
                )
                ModeTabPill(
                    label = "Video",
                    selected = false,
                    icon = { Icon(Icons.Outlined.Movie, "Video mode", modifier = Modifier.size(16.dp)) },
                    onClick = { studioMode = StudioMode.VIDEO },
                    modifier = Modifier.weight(1f).testTag("studio_video_tab"),
                )
                ModeTabPill(
                    label = "Live",
                    selected = true,
                    icon = { Icon(Icons.Outlined.CenterFocusWeak, "Live vision detection", modifier = Modifier.size(16.dp)) },
                    onClick = { studioMode = StudioMode.LIVE_VISION },
                    modifier = Modifier.weight(1f).testTag("studio_live_vision_tab"),
                )
                ModeTabPill(
                    label = "Pipeline",
                    selected = false,
                    icon = { Icon(Icons.Outlined.Hub, "Pipeline mode", modifier = Modifier.size(16.dp)) },
                    onClick = { studioMode = StudioMode.PIPELINE },
                    modifier = Modifier.weight(1f).testTag("studio_pipeline_tab"),
                )
            }
            val detectionModels = remember(installedModels) {
                installedModels.filter { model ->
                    val ext = File(model.localPath).extension.lowercase(Locale.US)
                    val nameLower = model.fileName.lowercase(Locale.US)
                    val repoLower = model.repoId.lowercase(Locale.US)
                    val isExcluded = nameLower.contains("yolos") ||
                        repoLower.contains("yolos") ||
                        nameLower.contains("depth") ||
                        nameLower.contains("swin2sr") ||
                        nameLower.contains("esrgan") ||
                        nameLower.contains("whisper") ||
                        nameLower.contains("piper") ||
                        nameLower.contains("kokoro") ||
                        nameLower.contains("minilm") ||
                        nameLower.contains("nllb") ||
                        nameLower.contains("opus-mt")
                    val cat = runCatching { ToolkitCategory.valueOf(model.modelCategory) }.getOrNull()
                    !isExcluded && (ext == "tflite" || ext == "litertlm" || ext == "onnx") && (
                        cat == ToolkitCategory.IMAGE_DETECTION ||
                            nameLower.contains("yolov") ||
                            nameLower.contains("ssd") ||
                            nameLower.contains("efficientdet") ||
                            nameLower.contains("mobilenet") ||
                            model.modality.contains("DETECT", ignoreCase = true)
                        )
                }
            }
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                LiveObjectDetectorScreen(
                    detectionModels = detectionModels,
                    activeDetectorModelId = liveDetectorModelId,
                    detectorStatus = liveDetectorStatus,
                    isLoadingModel = liveDetectorLoading,
                    onSelectModel = onSelectLiveDetectorModel,
                    onAnalyzeFrame = onAnalyzeLiveFrame,
                    onOpenHubForDetection = { onOpenHubForModel("VISION_TOOLS", "SpotLab/YOLOv8Detection") },
                    onOpenVault = onOpenVault,
                    onClose = { studioMode = StudioMode.IMAGE },
                )
            }
            return@Column
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ModeTabPill(
                        label = "Image",
                        selected = studioMode == StudioMode.IMAGE,
                        icon = { Icon(Icons.Outlined.AutoAwesome, "Image mode", modifier = Modifier.size(16.dp)) },
                        onClick = { studioMode = StudioMode.IMAGE },
                        modifier = Modifier.weight(1f).testTag("studio_image_tab"),
                    )
                    ModeTabPill(
                        label = "Video",
                        selected = studioMode == StudioMode.VIDEO,
                        icon = { Icon(Icons.Outlined.Movie, "Video mode", modifier = Modifier.size(16.dp)) },
                        onClick = { studioMode = StudioMode.VIDEO },
                        modifier = Modifier.weight(1f).testTag("studio_video_tab"),
                    )
                    ModeTabPill(
                        label = "Live",
                        selected = false,
                        icon = { Icon(Icons.Outlined.CenterFocusWeak, "Live vision detection", modifier = Modifier.size(16.dp)) },
                        onClick = { studioMode = StudioMode.LIVE_VISION },
                        modifier = Modifier.weight(1f).testTag("studio_live_vision_tab"),
                    )
                    ModeTabPill(
                        label = "Pipeline",
                        selected = studioMode == StudioMode.PIPELINE,
                        icon = { Icon(Icons.Outlined.Hub, "Pipeline mode", modifier = Modifier.size(16.dp)) },
                        onClick = { studioMode = StudioMode.PIPELINE },
                        modifier = Modifier.weight(1f).testTag("studio_pipeline_tab"),
                    )
                }
            }

            if (studioMode == StudioMode.PIPELINE) {
                item {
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
            } else {
                // Honest Runtime & Model Availability Status Card
                item {
                    val activeModel = diffusionModels.firstOrNull()
                    val statusTint = when {
                        !hasStableDiffusion -> colors.usableFg
                        activeModel == null -> colors.usableFg
                        else -> colors.accentTeal
                    }
                    val statusBg = when {
                        !hasStableDiffusion -> colors.usableBg
                        activeModel == null -> colors.usableBg
                        else -> colors.accentTealBg
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = statusBg,
                        border = BorderStroke(1.dp, statusTint.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth().testTag("studio_engine_status_card"),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = if (hasStableDiffusion && activeModel != null) Icons.Outlined.AutoAwesome else Icons.Outlined.Info,
                                    contentDescription = "Diffusion backend status",
                                    tint = statusTint,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = when {
                                        !hasStableDiffusion -> "Native diffusion engine not bundled in this APK"
                                        activeModel == null -> "No diffusion model downloaded yet"
                                        else -> "Ready: ${activeModel.displayName} (${RamBudgetCalculator.formatBytes(activeModel.sizeBytes)})"
                                    },
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.inkPrimary,
                                )
                            }
                            Text(
                                text = when {
                                    !hasStableDiffusion ->
                                        "Offline Stable Diffusion requires native stable-diffusion.cpp compiled with -PenableNativeBuild=true. LocalVault refuses to generate fake placeholder images."
                                    activeModel == null ->
                                        "Download a real Stable Diffusion .gguf or .safetensors model from Hub to run local inference."
                                    else ->
                                        "Model file verified locally at ${File(activeModel.localPath).name}. Active Chat LLM unloads automatically before generation."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.slateSecondary,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (!hasStableDiffusion || activeModel == null) {
                                    TextButton(
                                        onClick = { onOpenHubForModel("IMAGE_GENERATION", "stable diffusion gguf") },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("studio_browse_models_btn"),
                                    ) {
                                        Text("Browse Hub Models")
                                    }
                                    TextButton(
                                        onClick = onOpenVault,
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("studio_open_vault_btn"),
                                    ) {
                                        Text("Open Vault")
                                    }
                                }
                            }
                        }
                    }
                }

                // Dismissible error banner from real ViewModel state
                val errorText = studioState.lastError
                if (!errorText.isNullOrBlank()) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = colors.blockedBg,
                            border = BorderStroke(1.dp, colors.blockedFg.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth().testTag("studio_error_banner"),
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Outlined.ErrorOutline, contentDescription = "Generation error", tint = colors.blockedFg, modifier = Modifier.size(20.dp))
                                Text(
                                    text = errorText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.blockedFg,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(
                                    onClick = onDismissError,
                                    modifier = Modifier.testTag("studio_dismiss_error_btn"),
                                ) {
                                    Icon(Icons.Outlined.Close, contentDescription = "Dismiss error", tint = colors.blockedFg, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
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
                                color = if (hasStableDiffusion) colors.accentTealBg else colors.sandSurface,
                            ) {
                                Text(
                                    text = if (modeVideo) "TIER-GATED VIDEO" else if (hasStableDiffusion) "LOCAL DIFFUSION" else "BACKEND MISSING",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (hasStableDiffusion) colors.accentTeal else colors.slateSecondary,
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
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 14.dp),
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
                            modifier = Modifier.fillMaxWidth().testTag("studio_negative_input"),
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
                                    modifier = Modifier.heightIn(min = 48.dp),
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

                        if (studioState.isGenerating) {
                            val total = studioState.totalSteps.coerceAtLeast(1)
                            val prog = (studioState.currentStep.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = colors.accentTealBg,
                                modifier = Modifier.fillMaxWidth().testTag("studio_progress_card"),
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(18.dp),
                                                color = colors.accentTeal,
                                                strokeWidth = 2.5.dp,
                                            )
                                            Text(
                                                text = studioState.statusMessage.ifBlank {
                                                    if (modeVideo) "Rendering video frames…" else "Running diffusion inference…"
                                                },
                                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                                color = colors.accentTeal,
                                            )
                                        }
                                        TextButton(
                                            onClick = onCancelGeneration,
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("studio_cancel_btn"),
                                        ) {
                                            Text("Cancel", color = colors.blockedFg)
                                        }
                                    }
                                    if (studioState.currentStep > 0) {
                                        LinearProgressIndicator(
                                            progress = { prog },
                                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                                            color = colors.accentTeal,
                                            trackColor = colors.sandSurface,
                                        )
                                    }
                                }
                            }
                        } else {
                            val canGenerate = prompt.isNotBlank() && hasStableDiffusion && diffusionModels.isNotEmpty()
                            GunmetalButton(
                                text = when {
                                    !hasStableDiffusion -> "Native Diffusion Not Built"
                                    diffusionModels.isEmpty() -> "Install SD Model First"
                                    modeVideo -> "Generate Video Clip"
                                    else -> "Generate Image Now"
                                },
                                enabled = canGenerate,
                                onClick = {
                                    onGenerate(prompt.trim(), negative.trim(), aspect, steps.toInt(), -1L, modeVideo)
                                },
                                modifier = Modifier.fillMaxWidth().testTag("studio_generate_btn"),
                            )
                        }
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
                            Icon(Icons.Outlined.Image, contentDescription = "Empty gallery", tint = colors.mutedCaption, modifier = Modifier.size(40.dp))
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "No generated images yet",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.inkPrimary,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = if (hasStableDiffusion) {
                                    "Enter a prompt above and tap Generate Image Now."
                                } else {
                                    "Install a native build with stable-diffusion.cpp to generate real offline images."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.mutedCaption,
                            )
                        }
                    }
                }
            } else {
                items(artifacts, key = { it.id }) { art ->
                    val decryptedPrompt = runCatching { KeystoreManager.decrypt(art.promptEncrypted) }.getOrDefault(art.promptEncrypted)
                    val imgFile = art.filePath.takeIf { it.isNotBlank() }?.let { File(it) }
                    val bitmap = remember(art.filePath) {
                        if (imgFile != null && imgFile.exists() && imgFile.isFile && imgFile.length() > 0L) {
                            runCatching { BitmapFactory.decodeFile(art.filePath) }.getOrNull()
                        } else null
                    }

                    CreamCard {
                        if (bitmap != null) {
                            Image(
                                bitmap = bitmap.asImageBitmap(),
                                contentDescription = decryptedPrompt,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(260.dp)
                                    .clip(RoundedCornerShape(12.dp)),
                            )
                        } else {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = colors.sandSurface,
                                modifier = Modifier.fillMaxWidth().height(96.dp),
                            ) {
                                Row(
                                    modifier = Modifier.padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(Icons.Outlined.ErrorOutline, contentDescription = "Missing image file", tint = colors.mutedCaption)
                                    Text(
                                        text = if (art.filePath.isBlank()) {
                                            "No rendered output file saved for this entry."
                                        } else {
                                            "Rendered file missing or unreadable on disk."
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.mutedCaption,
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(12.dp))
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
                                    text = "${art.kind.uppercase(Locale.US)} · ${art.aspectRatio} · ${art.steps} steps",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.slateSecondary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                            Text(
                                text = SimpleDateFormat("MMM dd, HH:mm", Locale.US).format(Date(art.createdAtEpochMs)),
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
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Box(modifier = Modifier.size(15.dp)) { icon() }
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = if (selected) colors.actionFg else colors.inkPrimary,
                maxLines = 1,
            )
        }
    }
}
