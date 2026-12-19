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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.example.core.hardware.RamBudgetCalculator
import com.example.core.security.KeystoreManager
import com.example.data.local.InstalledModelEntity
import com.example.domain.model.ModelArchEstimate
import com.example.domain.model.RamGuardrailDecision
import com.example.ui.components.CompatibilityPill
import com.example.ui.components.CreamCard
import com.example.ui.components.GunmetalButton
import com.example.ui.components.GunmetalOutlinedButton
import com.example.ui.components.VaultTopBar
import com.example.ui.theme.BlockedBg
import com.example.ui.theme.BlockedRed
import com.example.ui.theme.CardWhite
import com.example.ui.theme.CreamBackground
import com.example.ui.theme.GunmetalBlack
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.MutedCaption
import com.example.ui.theme.OptimalBg
import com.example.ui.theme.OptimalGreen
import com.example.ui.theme.SandSurface
import com.example.ui.theme.SlateSecondary
import java.util.Locale

@Composable
fun VaultScreen(
    installedModels: List<InstalledModelEntity>,
    loadedModelId: String?,
    quarantinedIds: Set<String>,
    isModelLoading: Boolean,
    isBenchmarking: Boolean,
    vaultLocked: Boolean,
    onToggleVault: () -> Unit,
    onLoadModel: (InstalledModelEntity) -> Unit,
    onUnloadModel: () -> Unit,
    onBenchmark: (InstalledModelEntity) -> Unit,
    onSaveSystemPrompt: (InstalledModelEntity, String) -> Unit,
    onDeleteModel: (InstalledModelEntity) -> Unit,
    onImportLocal: (Uri) -> Unit,
    onGoToHub: () -> Unit,
    evaluateFit: (Long, ModelArchEstimate?) -> RamGuardrailDecision,
) {
    var editingPromptModel by remember { mutableStateOf<InstalledModelEntity?>(null) }
    var promptDraft by remember { mutableStateOf("") }

    val safPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) onImportLocal(uri) }

    val totalDiskBytes = remember(installedModels) { installedModels.sumOf { it.sizeBytes } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CreamBackground),
    ) {
        VaultTopBar(
            title = "Vault",
            subtitle = "${installedModels.size} installed · ${RamBudgetCalculator.formatBytes(totalDiskBytes)} used",
            vaultLocked = vaultLocked,
            onToggleVault = onToggleVault,
            trailingAction = {
                IconButton(onClick = { safPicker.launch(arrayOf("*/*")) }) {
                    Icon(
                        imageVector = Icons.Outlined.FolderOpen,
                        contentDescription = stringResource(id = R.string.cd_import_local),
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
            if (installedModels.isEmpty()) {
                item {
                    CreamCard(padding = PaddingValues(24.dp)) {
                        Text(
                            text = "No Models in Vault Yet",
                            style = MaterialTheme.typography.titleLarge,
                            color = InkPrimary,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Download an open-source GGUF model from Hub or import an existing local model file directly from your Android storage.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = SlateSecondary,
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
                items(installedModels, key = { it.id }) { model ->
                    val isLoaded = model.id == loadedModelId
                    val isQuarantined = model.id in quarantinedIds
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
                                Text(
                                    text = model.displayName,
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = InkPrimary,
                                )
                                Text(
                                    text = "${model.quantLabel} · ${RamBudgetCalculator.formatBytes(model.sizeBytes)} · ${model.modality}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MutedCaption,
                                )
                            }
                            if (isLoaded) {
                                Surface(shape = RoundedCornerShape(999.dp), color = OptimalBg) {
                                    Text(
                                        text = "ACTIVE",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = OptimalGreen,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    )
                                }
                            } else {
                                CompatibilityPill(badge = decision.badge)
                            }
                        }

                        if (isQuarantined) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Surface(shape = RoundedCornerShape(8.dp), color = BlockedBg) {
                                Text(
                                    text = "Quarantined after previous OOM kill — use Safe Mode",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = BlockedRed,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = SandSurface,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(
                                    text = "Arch: ${model.architecture} · ctx ${model.contextLength} · Template: ${model.chatTemplate}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SlateSecondary,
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
                                        color = OptimalGreen,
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
                                GunmetalButton(
                                    text = if (isModelLoading) "Loading…" else "Load",
                                    enabled = !isModelLoading && !isBenchmarking,
                                    onClick = { onLoadModel(model) },
                                    modifier = Modifier.weight(1f).testTag("vault_load_btn"),
                                )
                            }
                            GunmetalOutlinedButton(
                                text = if (isBenchmarking) "Running…" else "Bench",
                                enabled = !isBenchmarking && !isModelLoading,
                                onClick = { onBenchmark(model) },
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = {
                                    promptDraft = if (model.systemPromptEncrypted.isBlank()) ""
                                    else KeystoreManager.decrypt(model.systemPromptEncrypted)
                                    editingPromptModel = model
                                },
                            ) {
                                Icon(Icons.Outlined.Edit, contentDescription = "Edit system prompt", tint = GunmetalBlack)
                            }
                            IconButton(onClick = { onDeleteModel(model) }) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete model", tint = BlockedRed)
                            }
                        }
                    }
                }
            }
            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }

    editingPromptModel?.let { target ->
        AlertDialog(
            onDismissRequest = { editingPromptModel = null },
            containerColor = CardWhite,
            title = { Text("Persona / System Prompt", style = MaterialTheme.typography.titleLarge, color = InkPrimary) },
            text = {
                Column {
                    Text(target.displayName, style = MaterialTheme.typography.labelLarge, color = SlateSecondary)
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = promptDraft,
                        onValueChange = { promptDraft = it },
                        placeholder = { Text("Enter encrypted custom instructions…") },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                GunmetalButton(
                    text = "Save",
                    onClick = {
                        onSaveSystemPrompt(target, promptDraft)
                        editingPromptModel = null
                    },
                )
            },
            dismissButton = {
                TextButton(onClick = { editingPromptModel = null }) {
                    Text("Cancel", color = GunmetalBlack)
                }
            },
        )
    }
}
