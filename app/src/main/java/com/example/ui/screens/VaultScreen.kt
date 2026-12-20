package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.engines.CompanionPreflightReport
import com.example.core.hardware.RamBudgetCalculator
import com.example.data.hub.GgufHeaderParser
import com.example.data.hub.ModelMetadataParser
import com.example.data.hub.ModelRegistryPairing
import com.example.data.local.InstalledModelEntity
import com.example.domain.model.CompatibilityBadge
import com.example.domain.model.EnginePreference
import com.example.domain.model.GgufModelRole
import com.example.domain.model.InferenceConfig
import com.example.domain.model.ModelArchEstimate
import com.example.domain.model.ModelCategory
import com.example.domain.model.ModelFormat
import com.example.domain.model.RamGuardrailDecision
import com.example.ui.components.CompatibilityPill
import com.example.ui.components.CreamCard
import com.example.ui.components.GunmetalButton
import com.example.ui.components.GunmetalOutlinedButton
import com.example.ui.components.ModelSettingsSheet
import com.example.ui.components.VaultTopBar
import com.example.ui.theme.VaultTheme
import java.util.Locale

@Composable
fun VaultScreen(
    installedModels: List<InstalledModelEntity>,
    loadedModelId: String?,
    quarantinedIds: Set<String>,
    isModelLoading: Boolean,
    isBenchmarking: Boolean,
    vaultLocked: Boolean,
    inferenceConfig: InferenceConfig,
    recommendedMaxCtx: Int,
    preflightReports: Map<String, CompanionPreflightReport> = emptyMap(),
    onRepairCompanions: (InstalledModelEntity) -> Unit = {},
    onToggleVault: () -> Unit,
    onLoadModel: (InstalledModelEntity) -> Unit,
    onUnloadModel: () -> Unit,
    onBenchmark: (InstalledModelEntity) -> Unit,
    onSaveSystemPrompt: (InstalledModelEntity, String) -> Unit,
    onSaveEnginePreference: (InstalledModelEntity, EnginePreference) -> Unit = { _, _ -> },
    onSaveInferenceConfig: (InferenceConfig) -> Unit,
    onDeleteModel: (InstalledModelEntity) -> Unit,
    onImportLocal: (Uri) -> Unit,
    onGoToHub: () -> Unit,
    evaluateFit: (Long, ModelArchEstimate?) -> RamGuardrailDecision,
) {
    val colors = VaultTheme.colors
    var settingsModel by remember { mutableStateOf<InstalledModelEntity?>(null) }

    val safPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) onImportLocal(uri) }

    val (runnableModels, unpairedProjectors) = remember(installedModels) {
        ModelRegistryPairing.partitionForRegistry(installedModels)
    }
    val totalDiskBytes = remember(installedModels) { installedModels.sumOf { it.sizeBytes } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        VaultTopBar(
            title = "Vault",
            subtitle = "${runnableModels.size} runnable · ${RamBudgetCalculator.formatBytes(totalDiskBytes)} used",
            vaultLocked = vaultLocked,
            onToggleVault = onToggleVault,
            trailingAction = {
                IconButton(onClick = { safPicker.launch(arrayOf("*/*")) }) {
                    Icon(
                        imageVector = Icons.Outlined.FolderOpen,
                        contentDescription = stringResource(id = R.string.cd_import_local),
                        tint = colors.inkPrimary,
                    )
                }
            },
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (runnableModels.isEmpty() && unpairedProjectors.isEmpty()) {
                item {
                    CreamCard(padding = PaddingValues(24.dp)) {
                        Text(
                            text = "No Models in Vault Yet",
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.inkPrimary,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Download an open-source GGUF model from Hub or import an existing local model file directly from your Android storage.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.slateSecondary,
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            GunmetalButton(
                                text = "Open Hub",
                                onClick = onGoToHub,
                                modifier = Modifier.weight(1f),
                            )
                            GunmetalOutlinedButton(
                                text = "Import File",
                                onClick = { safPicker.launch(arrayOf("*/*")) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            } else {
                items(runnableModels, key = { it.id }) { model ->
                    val isLoaded = model.id == loadedModelId
                    val isQuarantined = model.id in quarantinedIds
                    val role = GgufModelRole.fromKey(model.modelRole)
                    val category = runCatching { ModelCategory.valueOf(model.modelCategory) }
                        .getOrElse { ModelMetadataParser.classifyByHint(model.fileName, "${model.repoId} ${model.fileName}").category }
                    val format = ModelFormat.fromKey(model.modelFormat)
                    val isSplit = GgufHeaderParser.isSplitGgufFileName(model.fileName) || role == GgufModelRole.SPLIT_SHARD
                    val hasPairedMmproj = !model.pairedMmprojPath.isNullOrBlank()
                    val decision = evaluateFit(
                        model.sizeBytes,
                        ModelArchEstimate(
                            nLayers = model.blockCount.coerceAtLeast(1),
                            nKvHeads = model.kvHeadCount.coerceAtLeast(1),
                            headDim = if (model.headCount > 0 && model.embeddingLength > 0) {
                                (model.embeddingLength / model.headCount).coerceAtLeast(64)
                            } else 128,
                            defaultCtx = model.contextLength.coerceAtLeast(1024),
                        ),
                    )

                    CreamCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Surface(shape = RoundedCornerShape(999.dp), color = colors.actionBg) {
                                        Text(
                                            text = category.badgeLabel,
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                            color = colors.actionFg,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                        )
                                    }
                                    Surface(shape = RoundedCornerShape(999.dp), color = colors.sandSurface) {
                                        Text(
                                            text = format.label,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.inkPrimary,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = model.displayName,
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.inkPrimary,
                                )
                                Text(
                                    text = buildString {
                                        append("${model.quantLabel} · ${RamBudgetCalculator.formatBytes(model.sizeBytes)}")
                                        append(" · mmap ~${RamBudgetCalculator.formatBytes(decision.mmapResidentBytes)}")
                                        if (hasPairedMmproj) append(" + mmproj")
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.mutedCaption,
                                )
                            }
                            if (isLoaded) {
                                Surface(shape = RoundedCornerShape(999.dp), color = colors.optimalBg) {
                                    Text(
                                        text = if (model.isEmbeddingModel) "EMBED" else "ACTIVE",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = colors.optimalFg,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    )
                                }
                            } else {
                                CompatibilityPill(badge = decision.badge)
                            }
                        }

                        val preflight = preflightReports[model.id]
                        if (preflight != null && preflight.missingRequired.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Surface(
                                onClick = { onRepairCompanions(model) },
                                shape = RoundedCornerShape(10.dp),
                                color = colors.riskBg,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("vault_fix_companions_${model.id}"),
                            ) {
                                Text(
                                    text = "Missing Config (${preflight.missingRequired.joinToString(", ") { it.expectedFileName }}) — Tap to Download Missing Config",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.riskFg,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                                )
                            }
                        } else if (hasPairedMmproj) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Surface(shape = RoundedCornerShape(8.dp), color = colors.optimalBg) {
                                Text(
                                    text = "Vision + Projector auto-paired (mmproj attached automatically on load)",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                    color = colors.optimalFg,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        } else if (preflight != null && preflight.requirements.any { it.required && it.isPresent }) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Surface(shape = RoundedCornerShape(8.dp), color = colors.optimalBg) {
                                Text(
                                    text = "Bundle Verified (${preflight.requirements.filter { it.isPresent }.joinToString(" + ") { it.expectedFileName }})",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                    color = colors.optimalFg,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }

                        if (model.isEmbeddingModel || role == GgufModelRole.EMBEDDING) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Surface(shape = RoundedCornerShape(8.dp), color = colors.sandSurface) {
                                Text(
                                    text = "Embedding / Reranker · Routed with embeddings=true (chat disabled)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.slateSecondary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }

                        if (isSplit) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Surface(shape = RoundedCornerShape(8.dp), color = colors.riskBg) {
                                Text(
                                    text = "Split GGUF shard — download a single merged GGUF file instead",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.riskFg,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }

                        if (isQuarantined) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Surface(shape = RoundedCornerShape(8.dp), color = colors.blockedBg) {
                                Text(
                                    text = "Quarantined after previous OOM kill — use Safe Mode",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.blockedFg,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = colors.sandSurface,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                val engineTag = EnginePreference.fromKey(model.enginePreference).shortLabel
                                Text(
                                    text = "Arch: ${model.architecture} · ctx ${model.contextLength} · Engine: $engineTag · Template: ${model.chatTemplate}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.slateSecondary,
                                )
                                if (model.lastBenchmarkDecodeTps > 0.0) {
                                    Text(
                                        text = String.format(
                                            Locale.US,
                                            "Benchmark: %.1f tok/s decode · %.1f tok/s prefill · %.0f ms TTFT",
                                            model.lastBenchmarkDecodeTps,
                                            model.lastBenchmarkPrefillTps,
                                            model.lastBenchmarkTtftMs,
                                        ),
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.optimalFg,
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (isLoaded) {
                                GunmetalOutlinedButton(
                                    text = "Unload",
                                    enabled = !isModelLoading && !isBenchmarking,
                                    onClick = onUnloadModel,
                                    modifier = Modifier.weight(1f).testTag("vault_unload_btn"),
                                )
                            } else {
                                val loadLabel = when {
                                    isModelLoading -> "Loading…"
                                    isSplit -> "Split Shard"
                                    category != ModelCategory.TEXT_GENERATION &&
                                        category != ModelCategory.SUMMARIZATION &&
                                        category != ModelCategory.TEXT_EMBEDDINGS &&
                                        category != ModelCategory.VISION_VLM ->
                                        "Route ${category.badgeLabel}"
                                    !decision.canLoad || decision.badge == CompatibilityBadge.HIGH_RAM_RISK ->
                                        "Load Anyway"
                                    model.isEmbeddingModel -> "Load Embed"
                                    else -> "Load"
                                }
                                GunmetalButton(
                                    text = loadLabel,
                                    enabled = !isModelLoading && !isBenchmarking && !isSplit,
                                    onClick = { onLoadModel(model) },
                                    modifier = Modifier.weight(1f).testTag("vault_load_btn"),
                                )
                            }
                            GunmetalOutlinedButton(
                                text = if (isBenchmarking) "Running…" else "Bench",
                                enabled = !isBenchmarking && !isModelLoading && !isSplit && !model.isEmbeddingModel &&
                                    (category == ModelCategory.TEXT_GENERATION || category == ModelCategory.SUMMARIZATION || category == ModelCategory.VISION_VLM),
                                onClick = { onBenchmark(model) },
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = { settingsModel = model },
                                modifier = Modifier.testTag("vault_model_settings_btn"),
                            ) {
                                Icon(Icons.Outlined.Tune, contentDescription = "Model settings", tint = colors.inkPrimary)
                            }
                            IconButton(onClick = { onDeleteModel(model) }) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete model", tint = colors.blockedFg)
                            }
                        }
                    }
                }

                // Standalone unpaired vision projectors — hidden from runnable Load list so they never crash llama_model_load_from_file.
                if (unpairedProjectors.isNotEmpty()) {
                    item(key = "unpaired_mmproj_header") {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Vision Projectors (Auto-Pair Pending)",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.slateSecondary,
                        )
                    }
                    items(unpairedProjectors, key = { "mmproj_${it.id}" }) { proj ->
                        CreamCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = proj.fileName,
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.inkPrimary,
                                    )
                                    Text(
                                        text = "mmproj (${RamBudgetCalculator.formatBytes(proj.sizeBytes)}) — download its base VLM model to auto-pair & run.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.mutedCaption,
                                    )
                                }
                                IconButton(
                                    onClick = { onDeleteModel(proj) },
                                    modifier = Modifier.testTag("vault_delete_mmproj_${proj.id}"),
                                ) {
                                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete vision projector", tint = colors.blockedFg)
                                }
                            }
                        }
                    }
                }
            }
            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }

    settingsModel?.let { target ->
        ModelSettingsSheet(
            model = target,
            config = inferenceConfig,
            liveMetadata = null,
            activeStopSequences = emptyList(),
            recommendedMaxCtx = recommendedMaxCtx,
            onDismiss = { settingsModel = null },
            onSaveConfig = onSaveInferenceConfig,
            onSaveModelSystemPrompt = onSaveSystemPrompt,
            onSaveModelEnginePreference = onSaveEnginePreference,
        )
    }
}
