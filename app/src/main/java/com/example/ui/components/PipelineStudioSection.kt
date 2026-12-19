package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import com.example.core.pipeline.PipelineExecutionMode
import com.example.core.pipeline.PipelinePreset
import com.example.core.pipeline.PipelineUiState
import com.example.core.pipeline.StepExecutionStatus
import com.example.data.local.InstalledModelEntity
import com.example.domain.model.ExecutionMemoryPolicy
import com.example.domain.model.ModelCategory
import com.example.ui.theme.VaultTheme

@Composable
fun PipelineStudioSection(
    pipelineState: PipelineUiState,
    lifecycleLog: List<String>,
    executionPolicy: ExecutionMemoryPolicy,
    installedModels: List<InstalledModelEntity>,
    onApplyPreset: (PipelinePreset) -> Unit,
    onSetExecutionMode: (PipelineExecutionMode) -> Unit,
    onToggleStep: (String, Boolean) -> Unit,
    onMoveStep: (String, Int) -> Unit,
    onRemoveStep: (String) -> Unit,
    onAddStep: (ModelCategory) -> Unit,
    onAssignModelToStep: (String, InstalledModelEntity?) -> Unit,
    onRunPipeline: (inputText: String) -> Unit,
) {
    val colors = VaultTheme.colors
    var inputText by remember {
        mutableStateOf("Summarize this offline audio note about mobile AI optimization on 6 GB phones.")
    }
    var showAddStepDialog by remember { mutableStateOf(false) }
    var pickingModelForStepId by remember { mutableStateOf<String?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        CreamCard {
            Text("Multi-AI Pipeline Studio", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Chain or parallelize all 12 offline AI categories · Policy: ${executionPolicy.label}",
                style = MaterialTheme.typography.labelSmall,
                color = colors.optimalFg,
            )
            Spacer(modifier = Modifier.height(10.dp))

            // Presets carousel
            Text("Quick Workflow Presets", style = MaterialTheme.typography.labelLarge, color = colors.slateSecondary)
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PipelinePreset.entries.forEach { preset ->
                    Surface(
                        onClick = { onApplyPreset(preset) },
                        shape = RoundedCornerShape(999.dp),
                        color = colors.sandSurface,
                        border = BorderStroke(1.dp, colors.border),
                        modifier = Modifier.height(48.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 14.dp)) {
                            Text(
                                text = preset.title,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.inkPrimary,
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text("Execution Graph Mode", style = MaterialTheme.typography.labelLarge, color = colors.slateSecondary)
            Spacer(modifier = Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PipelineExecutionMode.entries.forEach { mode ->
                    val selected = pipelineState.executionMode == mode
                    Surface(
                        onClick = { onSetExecutionMode(mode) },
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) colors.actionBg else colors.sandSurface,
                        border = BorderStroke(1.dp, if (selected) colors.actionBg else colors.border),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("pipeline_mode_${mode.name.lowercase()}"),
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp)) {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = if (selected) colors.actionFg else colors.inkPrimary,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = pipelineState.executionMode.description,
                style = MaterialTheme.typography.labelSmall,
                color = colors.mutedCaption,
            )
        }

        // Input + Run CTA
        CreamCard {
            Text("Pipeline Input", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary)
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = inputText,
                onValueChange = { inputText = it },
                minLines = 2,
                placeholder = { Text("Enter prompt, transcript, or scene description…", color = colors.mutedCaption) },
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = colors.actionBg,
                    unfocusedBorderColor = colors.border,
                    focusedTextColor = colors.inkPrimary,
                    unfocusedTextColor = colors.inkPrimary,
                    cursorColor = colors.actionBg,
                ),
                modifier = Modifier.fillMaxWidth().testTag("pipeline_input_field"),
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GunmetalOutlinedButton(
                    text = "+ Add Step",
                    onClick = { showAddStepDialog = true },
                    modifier = Modifier.weight(0.42f).testTag("pipeline_add_step_btn"),
                )
                GunmetalButton(
                    text = if (pipelineState.isRunning) "Running…" else "Run Pipeline",
                    enabled = !pipelineState.isRunning && pipelineState.steps.any { it.enabled },
                    leadingIcon = { Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    onClick = { onRunPipeline(inputText) },
                    modifier = Modifier.weight(0.58f).testTag("pipeline_run_btn"),
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = pipelineState.statusSummary,
                style = MaterialTheme.typography.labelSmall,
                color = colors.slateSecondary,
            )
        }

        // Interactive Steps Builder
        CreamCard {
            Text(
                text = "Active Workflow Steps (${pipelineState.steps.count { it.enabled }}/${pipelineState.steps.size})",
                style = MaterialTheme.typography.titleMedium,
                color = colors.inkPrimary,
            )
            Spacer(modifier = Modifier.height(8.dp))
            if (pipelineState.steps.isEmpty()) {
                Text(
                    text = "No steps yet. Tap '+ Add Step' or pick a preset above.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.slateSecondary,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    pipelineState.steps.forEachIndexed { idx, step ->
                        val outcome = pipelineState.stepOutcomes[step.id]
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = colors.sandSurface,
                            border = BorderStroke(
                                1.dp,
                                if (step.enabled) colors.border else colors.border.copy(alpha = 0.4f),
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Surface(shape = RoundedCornerShape(999.dp), color = colors.actionBg) {
                                            Text(
                                                text = "${idx + 1}. ${step.category.badgeLabel}",
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                                color = colors.actionFg,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = step.category.displayName,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = colors.inkPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Switch(
                                        checked = step.enabled,
                                        onCheckedChange = { onToggleStep(step.id, it) },
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = colors.actionFg,
                                            checkedTrackColor = colors.actionBg,
                                            uncheckedTrackColor = colors.card,
                                        ),
                                    )
                                }

                                Spacer(modifier = Modifier.height(4.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Surface(
                                        onClick = { pickingModelForStepId = step.id },
                                        shape = RoundedCornerShape(8.dp),
                                        color = colors.card,
                                        border = BorderStroke(1.dp, colors.border),
                                        modifier = Modifier.weight(1f).height(48.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = "${step.modelDisplayName} · ${step.engineType.shortLabel}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.inkPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    IconButton(
                                        enabled = idx > 0,
                                        onClick = { onMoveStep(step.id, -1) },
                                    ) {
                                        Icon(Icons.Outlined.ArrowUpward, contentDescription = "Move up", tint = colors.inkPrimary)
                                    }
                                    IconButton(
                                        enabled = idx < pipelineState.steps.lastIndex,
                                        onClick = { onMoveStep(step.id, +1) },
                                    ) {
                                        Icon(Icons.Outlined.ArrowDownward, contentDescription = "Move down", tint = colors.inkPrimary)
                                    }
                                    IconButton(onClick = { onRemoveStep(step.id) }) {
                                        Icon(Icons.Outlined.DeleteOutline, contentDescription = "Remove step", tint = colors.blockedFg)
                                    }
                                }

                                if (outcome != null) {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    val statusColor = when (outcome.status) {
                                        StepExecutionStatus.COMPLETED -> colors.optimalFg
                                        StepExecutionStatus.ERROR -> colors.blockedFg
                                        else -> colors.slateSecondary
                                    }
                                    Text(
                                        text = buildString {
                                            append("${outcome.status.name} · ${outcome.engineUsed.shortLabel}")
                                            if (outcome.durationMs > 0) append(" (${outcome.durationMs} ms)")
                                            if (outcome.unloadedAfterStep) append(" · Unloaded (Memory-Saver)")
                                        },
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = statusColor,
                                    )
                                    if (outcome.outputPreview.isNotBlank()) {
                                        Text(
                                            text = outcome.outputPreview.take(280),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.inkPrimary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (lifecycleLog.isNotEmpty()) {
            CreamCard {
                Text("Lifecycle Memory Trace", style = MaterialTheme.typography.titleSmall, color = colors.inkPrimary)
                Spacer(modifier = Modifier.height(4.dp))
                lifecycleLog.takeLast(8).forEach { line ->
                    Text(
                        text = "• $line",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.slateSecondary,
                    )
                }
            }
        }
    }

    if (showAddStepDialog) {
        AlertDialog(
            onDismissRequest = { showAddStepDialog = false },
            containerColor = colors.card,
            shape = RoundedCornerShape(20.dp),
            title = { Text("Add AI Category Step (12 Supported)", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ModelCategory.entries.forEach { cat ->
                        Surface(
                            onClick = {
                                onAddStep(cat)
                                showAddStepDialog = false
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = colors.sandSurface,
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "${cat.badgeLabel} · ${cat.displayName}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.inkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Icon(Icons.Outlined.Add, contentDescription = null, tint = colors.inkPrimary, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAddStepDialog = false }) {
                    Text("Close", color = colors.inkPrimary)
                }
            },
        )
    }

    pickingModelForStepId?.let { targetStepId ->
        AlertDialog(
            onDismissRequest = { pickingModelForStepId = null },
            containerColor = colors.card,
            shape = RoundedCornerShape(20.dp),
            title = { Text("Select Model for Step", style = MaterialTheme.typography.titleMedium, color = colors.inkPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(
                        onClick = {
                            onAssignModelToStep(targetStepId, null)
                            pickingModelForStepId = null
                        },
                        shape = RoundedCornerShape(10.dp),
                        color = colors.sandSurface,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) {
                        Box(contentAlignment = Alignment.CenterStart, modifier = Modifier.padding(horizontal = 12.dp)) {
                            Text("Auto-Assign / Built-in Engine", style = MaterialTheme.typography.labelLarge, color = colors.inkPrimary)
                        }
                    }
                    installedModels.take(8).forEach { model ->
                        Surface(
                            onClick = {
                                onAssignModelToStep(targetStepId, model)
                                pickingModelForStepId = null
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = colors.sandSurface,
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                        ) {
                            Box(contentAlignment = Alignment.CenterStart, modifier = Modifier.padding(horizontal = 12.dp)) {
                                Text(
                                    text = "${model.displayName} (${model.modelCategory})",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.inkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pickingModelForStepId = null }) {
                    Text("Cancel", color = colors.inkPrimary)
                }
            },
        )
    }
}
