package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.hardware.MmapTelemetryStatus
import com.example.core.hardware.RamBudgetCalculator
import com.example.data.local.InstalledModelEntity
import com.example.domain.model.EngineResidencyState
import com.example.domain.model.ExecutionMemoryPolicy
import com.example.domain.model.ModelSlot
import com.example.domain.model.MultiModelSlotSnapshot
import com.example.ui.theme.VaultTheme

@Composable
fun MemoryPolicyAndGuardrailCard(
    disableRamGuardrail: Boolean,
    executionPolicy: ExecutionMemoryPolicy,
    mmapTelemetry: MmapTelemetryStatus,
    ttsAutoUnload: Boolean,
    lowRamFallback: Boolean,
    onToggleDisableGuardrail: (Boolean) -> Unit,
    onSelectExecutionPolicy: (ExecutionMemoryPolicy) -> Unit,
    onToggleTtsAutoUnload: (Boolean) -> Unit,
    onToggleLowRamFallback: (Boolean) -> Unit,
) {
    val colors = VaultTheme.colors
    CreamCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Memory,
                contentDescription = null,
                tint = colors.inkPrimary,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text("Memory Policy & Guardrail", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
                Text(
                    text = "mmap RSS: ${RamBudgetCalculator.formatBytes(mmapTelemetry.estimatedResidentBytes)} · zRAM +${RamBudgetCalculator.formatBytes(mmapTelemetry.zramCreditBytes)} · Effective Budget: ${RamBudgetCalculator.formatBytes(mmapTelemetry.effectiveBudgetBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.optimalFg,
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        Text("Execution Policy", style = MaterialTheme.typography.labelLarge, color = colors.slateSecondary)
        Spacer(modifier = Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ExecutionMemoryPolicy.entries.forEach { policy ->
                val selected = executionPolicy == policy
                Surface(
                    onClick = { onSelectExecutionPolicy(policy) },
                    shape = RoundedCornerShape(12.dp),
                    color = if (selected) colors.actionBg else colors.sandSurface,
                    border = BorderStroke(1.dp, if (selected) colors.actionBg else colors.border),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("memory_policy_${policy.name.lowercase()}"),
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp)) {
                        Text(
                            text = policy.label,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = if (selected) colors.actionFg else colors.inkPrimary,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = executionPolicy.description,
            style = MaterialTheme.typography.labelSmall,
            color = colors.mutedCaption,
        )

        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Disable RAM Guardrail", style = MaterialTheme.typography.labelLarge, color = colors.inkPrimary)
                Text(
                    text = if (disableRamGuardrail) {
                        "Override active — loads large models immediately via mmap without confirmation."
                    } else {
                        "Warns with Cancel / Load Anyway (Risk Crash) when tight on RAM."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (disableRamGuardrail) colors.riskFg else colors.mutedCaption,
                )
            }
            Switch(
                checked = disableRamGuardrail,
                onCheckedChange = onToggleDisableGuardrail,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = colors.actionFg,
                    checkedTrackColor = colors.actionBg,
                    uncheckedTrackColor = colors.sandSurface,
                ),
                modifier = Modifier.testTag("disable_ram_guardrail_switch"),
            )
        }

        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Auto-Unload TTS After Speech", style = MaterialTheme.typography.labelLarge, color = colors.inkPrimary)
                Text(
                    text = "Keeps main Chat LLM hot while releasing voice weights after speaking.",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.mutedCaption,
                )
            }
            Switch(
                checked = ttsAutoUnload,
                onCheckedChange = onToggleTtsAutoUnload,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = colors.actionFg,
                    checkedTrackColor = colors.actionBg,
                    uncheckedTrackColor = colors.sandSurface,
                ),
            )
        }

        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Low-RAM Engine Fallback", style = MaterialTheme.typography.labelLarge, color = colors.inkPrimary)
                Text(
                    text = "Protects 6 GB devices from OOM by falling back to system/lightweight engines.",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.mutedCaption,
                )
            }
            Switch(
                checked = lowRamFallback,
                onCheckedChange = onToggleLowRamFallback,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = colors.actionFg,
                    checkedTrackColor = colors.actionBg,
                    uncheckedTrackColor = colors.sandSurface,
                ),
            )
        }
    }
}

@Composable
fun MultiModelSlotsCard(
    snapshot: MultiModelSlotSnapshot,
    installedModels: List<InstalledModelEntity>,
    useSystemDefaultTts: Boolean = false,
    useSystemDefaultStt: Boolean = false,
    onAssignSlot: (ModelSlot, InstalledModelEntity) -> Unit,
    onUnloadSlot: (ModelSlot) -> Unit,
    onToggleUseSystemDefaultTts: (Boolean) -> Unit = {},
    onToggleUseSystemDefaultStt: (Boolean) -> Unit = {},
) {
    val colors = VaultTheme.colors
    var pickingForSlot by remember { mutableStateOf<ModelSlot?>(null) }

    CreamCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Unified Multi-Model Slots", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
                Text(
                    text = "AI Active RAM: ${RamBudgetCalculator.formatBytes(snapshot.totalActiveAiRamBytes)} · Safe Headroom: ${RamBudgetCalculator.formatBytes(snapshot.safeConcurrentHeadroomBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.slateSecondary,
                )
            }
        }

        if (!snapshot.lastRoutingNotice.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Surface(shape = RoundedCornerShape(10.dp), color = colors.sandSurface, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = snapshot.lastRoutingNotice,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkPrimary,
                    modifier = Modifier.padding(10.dp),
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            snapshot.allSlots.forEach { state ->
                val icon = when (state.slot) {
                    ModelSlot.CHAT_LLM -> Icons.Outlined.Psychology
                    ModelSlot.VOICE_TTS -> Icons.Outlined.GraphicEq
                    ModelSlot.SPEECH_STT -> Icons.Outlined.Mic
                    ModelSlot.VISION -> Icons.Outlined.Visibility
                }
                val (badgeFg, badgeBg) = when (state.residency) {
                    EngineResidencyState.ACTIVE_IN_RAM -> colors.optimalFg to colors.optimalBg
                    EngineResidencyState.UNLOADED_LOW_RAM -> colors.riskFg to colors.riskBg
                    EngineResidencyState.ERROR -> colors.blockedFg to colors.blockedBg
                    else -> colors.slateSecondary to colors.sandSurface
                }

                Surface(
                    onClick = { pickingForSlot = state.slot },
                    shape = RoundedCornerShape(12.dp),
                    color = colors.sandSurface,
                    border = BorderStroke(1.dp, colors.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("slot_card_${state.slot.name.lowercase()}"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = state.slot.label,
                            tint = colors.inkPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${state.slot.label} · ${state.engineLabel}",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.mutedCaption,
                            )
                            Text(
                                text = state.assignedModelName,
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.inkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (state.statusDetail.isNotBlank()) {
                                Text(
                                    text = state.statusDetail,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.slateSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Surface(shape = RoundedCornerShape(999.dp), color = badgeBg) {
                            Text(
                                text = state.residency.label,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = badgeFg,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                        if (state.residency == EngineResidencyState.ACTIVE_IN_RAM) {
                            IconButton(onClick = { onUnloadSlot(state.slot) }) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Unload ${state.slot.shortLabel}",
                                    tint = colors.slateSecondary,
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Use System Default TTS", style = MaterialTheme.typography.labelLarge, color = colors.inkPrimary)
                Text(
                    text = if (useSystemDefaultTts) {
                        "Opt-in ON — uses device TextToSpeech instead of offline ONNX voice."
                    } else {
                        "OFF — strictly runs your assigned offline Piper/Kokoro ONNX voice."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.mutedCaption,
                )
            }
            Switch(
                checked = useSystemDefaultTts,
                onCheckedChange = onToggleUseSystemDefaultTts,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = colors.actionFg,
                    checkedTrackColor = colors.actionBg,
                    uncheckedTrackColor = colors.sandSurface,
                ),
                modifier = Modifier.testTag("use_system_default_tts_switch"),
            )
        }

        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Use System Default STT", style = MaterialTheme.typography.labelLarge, color = colors.inkPrimary)
                Text(
                    text = if (useSystemDefaultStt) {
                        "Opt-in ON — uses Android SpeechRecognizer instead of offline AudioRecord."
                    } else {
                        "OFF — captures 16 kHz PCM via AudioRecord into local STT weights."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.mutedCaption,
                )
            }
            Switch(
                checked = useSystemDefaultStt,
                onCheckedChange = onToggleUseSystemDefaultStt,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = colors.actionFg,
                    checkedTrackColor = colors.actionBg,
                    uncheckedTrackColor = colors.sandSurface,
                ),
                modifier = Modifier.testTag("use_system_default_stt_switch"),
            )
        }
    }

    pickingForSlot?.let { targetSlot ->
        AlertDialog(
            onDismissRequest = { pickingForSlot = null },
            containerColor = colors.card,
            shape = RoundedCornerShape(20.dp),
            title = {
                Text("Assign ${targetSlot.label}", style = MaterialTheme.typography.titleLarge, color = colors.inkPrimary)
            },
            text = {
                if (installedModels.isEmpty()) {
                    Text(
                        text = "No offline models installed yet. Download models from Hub or import from Vault.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.slateSecondary,
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        installedModels.take(10).forEach { model ->
                            Surface(
                                onClick = {
                                    onAssignSlot(targetSlot, model)
                                    pickingForSlot = null
                                },
                                shape = RoundedCornerShape(10.dp),
                                color = colors.sandSurface,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(
                                        text = model.displayName,
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.inkPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${model.modelCategory} · ${model.modelFormat} · ${RamBudgetCalculator.formatBytes(model.sizeBytes)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.mutedCaption,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pickingForSlot = null }) {
                    Text("Close", color = colors.inkPrimary)
                }
            },
        )
    }
}
