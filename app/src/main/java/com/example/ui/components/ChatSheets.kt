package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.security.KeystoreManager
import com.example.data.local.InstalledModelEntity
import com.example.data.repository.ChatSession
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import com.example.core.nativebridge.LlamaEngine
import com.example.domain.model.ChatTemplateFormat
import com.example.domain.model.EnginePreference
import com.example.domain.model.GgufMetadata
import com.example.domain.model.InferenceConfig
import com.example.ui.theme.VaultTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Local Chat History Bottom Sheet: New Chat, switch saved encrypted conversations,
 * rename, delete, and export as Markdown.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatHistorySheet(
    sessions: List<ChatSession>,
    pinnedSessionIds: Set<String>,
    activeSessionId: String,
    onDismiss: () -> Unit,
    onNewChat: () -> Unit,
    onSelectSession: (String) -> Unit,
    onRenameSession: (String, String) -> Unit,
    onTogglePin: (String) -> Unit,
    onDeleteSession: (String) -> Unit,
    onExportSession: (String) -> Unit,
) {
    val colors = VaultTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var renamingSession by remember { mutableStateOf<ChatSession?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    val dateFmt = remember { SimpleDateFormat("MMM d · HH:mm", Locale.US) }
    val sortedSessions = remember(sessions, pinnedSessionIds) {
        sessions.sortedWith(
            compareByDescending<ChatSession> { it.id in pinnedSessionIds }
                .thenByDescending { it.updatedAtEpochMs },
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.card,
        contentColor = colors.inkPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Local Chat History", style = MaterialTheme.typography.titleLarge, color = colors.inkPrimary)
                    Text(
                        "Swipe right to pin · Swipe left to delete",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.mutedCaption,
                    )
                }
                GunmetalButton(
                    text = "New Chat",
                    onClick = {
                        onNewChat()
                        onDismiss()
                    },
                    leadingIcon = {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                    modifier = Modifier.testTag("history_new_chat_btn"),
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
            HorizontalDivider(color = colors.border)
            Spacer(modifier = Modifier.height(10.dp))

            if (sortedSessions.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = colors.sandSurface,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "No saved conversations yet. Send a message to start your first private chat.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.slateSecondary,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(sortedSessions, key = { it.id }) { session ->
                        val isActive = session.id == activeSessionId
                        val isPinned = session.id in pinnedSessionIds
                        val dismissState = rememberSwipeToDismissBoxState()
                        LaunchedEffect(dismissState.currentValue) {
                            when (dismissState.currentValue) {
                                SwipeToDismissBoxValue.StartToEnd -> {
                                    onTogglePin(session.id)
                                    dismissState.snapTo(SwipeToDismissBoxValue.Settled)
                                }
                                SwipeToDismissBoxValue.EndToStart -> {
                                    onDeleteSession(session.id)
                                }
                                SwipeToDismissBoxValue.Settled -> Unit
                            }
                        }

                        SwipeToDismissBox(
                            state = dismissState,
                            backgroundContent = {
                                val bg = when (dismissState.targetValue) {
                                    SwipeToDismissBoxValue.StartToEnd -> colors.optimalBg
                                    SwipeToDismissBoxValue.EndToStart -> colors.blockedBg
                                    SwipeToDismissBoxValue.Settled -> colors.sandSurface
                                }
                                val align = when (dismissState.targetValue) {
                                    SwipeToDismissBoxValue.StartToEnd -> Alignment.CenterStart
                                    else -> Alignment.CenterEnd
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(bg, RoundedCornerShape(14.dp))
                                        .padding(horizontal = 18.dp),
                                    contentAlignment = align,
                                ) {
                                    if (dismissState.targetValue == SwipeToDismissBoxValue.StartToEnd) {
                                        Icon(
                                            imageVector = if (isPinned) Icons.Outlined.PushPin else Icons.Rounded.PushPin,
                                            contentDescription = if (isPinned) "Unpin" else "Pin",
                                            tint = colors.optimalFg,
                                        )
                                    } else if (dismissState.targetValue == SwipeToDismissBoxValue.EndToStart) {
                                        Icon(
                                            imageVector = Icons.Outlined.DeleteOutline,
                                            contentDescription = "Delete",
                                            tint = colors.blockedFg,
                                        )
                                    }
                                }
                            },
                        ) {
                            Surface(
                                onClick = {
                                    onSelectSession(session.id)
                                    onDismiss()
                                },
                                shape = RoundedCornerShape(14.dp),
                                color = if (isActive) colors.sandSurface else colors.card,
                                border = BorderStroke(1.dp, if (isActive) colors.actionBg else colors.border),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = if (isPinned) Icons.Rounded.PushPin else Icons.Outlined.ChatBubbleOutline,
                                        contentDescription = null,
                                        tint = if (isPinned) colors.optimalFg else if (isActive) colors.actionBg else colors.slateSecondary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = session.title,
                                            style = MaterialTheme.typography.titleSmall.copy(
                                                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                                            ),
                                            color = colors.inkPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = (if (isPinned) "Pinned · " else "") + dateFmt.format(Date(session.updatedAtEpochMs)),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.mutedCaption,
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            renameDraft = session.title
                                            renamingSession = session
                                        },
                                    ) {
                                        Icon(
                                            Icons.Outlined.Edit,
                                            contentDescription = "Rename chat",
                                            tint = colors.slateSecondary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                    IconButton(onClick = { onExportSession(session.id) }) {
                                        Icon(
                                            Icons.Outlined.Share,
                                            contentDescription = "Export chat",
                                            tint = colors.slateSecondary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                    IconButton(onClick = { onDeleteSession(session.id) }) {
                                        Icon(
                                            Icons.Outlined.DeleteOutline,
                                            contentDescription = "Delete chat",
                                            tint = colors.blockedFg,
                                            modifier = Modifier.size(18.dp),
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

    renamingSession?.let { target ->
        AlertDialog(
            onDismissRequest = { renamingSession = null },
            containerColor = colors.card,
            titleContentColor = colors.inkPrimary,
            textContentColor = colors.slateSecondary,
            title = { Text("Rename Chat", style = MaterialTheme.typography.titleLarge, color = colors.inkPrimary) },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it },
                    singleLine = true,
                    placeholder = { Text("Conversation title", color = colors.mutedCaption) },
                    colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                        focusedTextColor = colors.inkPrimary,
                        unfocusedTextColor = colors.inkPrimary,
                        focusedContainerColor = colors.sandSurface,
                        unfocusedContainerColor = colors.sandSurface,
                        focusedBorderColor = colors.actionBg,
                        unfocusedBorderColor = colors.border,
                        cursorColor = colors.actionBg,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                GunmetalButton(
                    text = "Save",
                    onClick = {
                        onRenameSession(target.id, renameDraft)
                        renamingSession = null
                    },
                )
            },
            dismissButton = {
                TextButton(onClick = { renamingSession = null }) {
                    Text("Cancel", color = colors.inkPrimary)
                }
            },
        )
    }
}

/**
 * Per-Model Settings Drawer (ModalBottomSheet): shows live GGUF metadata extracted
 * on load and lets users override system prompt, chat template, temperature, top_p,
 * repeat penalty, context length, and Flash Attention opt-in.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelSettingsSheet(
    model: InstalledModelEntity?,
    config: InferenceConfig,
    liveMetadata: GgufMetadata?,
    activeStopSequences: List<String>,
    recommendedMaxCtx: Int,
    onDismiss: () -> Unit,
    onSaveConfig: (InferenceConfig) -> Unit,
    onSaveModelSystemPrompt: ((InstalledModelEntity, String) -> Unit)? = null,
    onSaveModelEnginePreference: ((InstalledModelEntity, EnginePreference) -> Unit)? = null,
) {
    val colors = VaultTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val initialPrompt = remember(model, config.systemPrompt) {
        val modelDec = model?.systemPromptEncrypted
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { KeystoreManager.decrypt(it) }.getOrNull() }
            ?.takeIf { it.isNotBlank() }
        modelDec ?: config.systemPrompt
    }

    var systemPrompt by remember { mutableStateOf(initialPrompt) }
    var temperature by remember { mutableFloatStateOf(config.temperature) }
    var topP by remember { mutableFloatStateOf(config.topP) }
    var repeatPenalty by remember { mutableFloatStateOf(config.repeatPenalty) }
    var nCtx by remember { mutableIntStateOf(config.nCtx) }
    var templateOverride by remember { mutableStateOf(config.chatTemplateOverride) }
    var flashAttn by remember { mutableStateOf(config.flashAttention) }
    var enginePref by remember(model?.id, model?.enginePreference) {
        mutableStateOf(EnginePreference.fromKey(model?.enginePreference))
    }
    var engineDropdownExpanded by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.card,
        contentColor = colors.inkPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column {
                Text(
                    text = "Model Settings",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.inkPrimary,
                )
                Text(
                    text = model?.let { "${it.displayName} · ${it.quantLabel}" } ?: "Global inference defaults",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.mutedCaption,
                )
            }

            // Auto-detected GGUF Metadata summary
            if (liveMetadata != null || model != null) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = colors.sandSurface,
                    border = BorderStroke(1.dp, colors.border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = "Auto-Detected GGUF Metadata",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.inkPrimary,
                        )
                        val arch = liveMetadata?.architecture ?: model?.architecture ?: "unknown"
                        val quant = liveMetadata?.fileTypeLabel ?: model?.quantLabel ?: "GGUF"
                        val ctxMax = liveMetadata?.contextLength?.takeIf { it > 0 } ?: model?.contextLength ?: 4096
                        val tmpl = liveMetadata?.chatTemplate ?: model?.chatTemplate ?: "Auto"
                        Text(
                            text = "Arch: $arch · Quant: $quant · Train Ctx: $ctxMax",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.slateSecondary,
                        )
                        Text(
                            text = "Template: $tmpl · EOS ID: ${liveMetadata?.eosTokenId?.takeIf { it >= 0 } ?: "auto"} ${liveMetadata?.eosTokenString?.takeIf { it.isNotBlank() }?.let { "($it)" }.orEmpty()}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.slateSecondary,
                        )
                        if (activeStopSequences.isNotEmpty()) {
                            Text(
                                text = "Stops: ${activeStopSequences.take(5).joinToString("  ")}",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.mutedCaption,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            // Dual-Engine Backend Selector (Auto / Latest / Legacy)
            if (model != null) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Engine",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.inkPrimary,
                    )
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Surface(
                            onClick = { engineDropdownExpanded = true },
                            shape = RoundedCornerShape(12.dp),
                            color = colors.sandSurface,
                            border = BorderStroke(1.dp, colors.border),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("engine_dropdown"),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = enginePref.label,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = colors.inkPrimary,
                                )
                                Icon(
                                    imageVector = Icons.Outlined.KeyboardArrowDown,
                                    contentDescription = "Select inference engine",
                                    tint = colors.slateSecondary,
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = engineDropdownExpanded,
                            onDismissRequest = { engineDropdownExpanded = false },
                            modifier = Modifier.background(colors.card),
                        ) {
                            EnginePreference.entries.forEach { option ->
                                val statusNote = when (option) {
                                    EnginePreference.AUTO -> "Routes GGUF v3+/modern → Latest, v1/v2 → Legacy"
                                    EnginePreference.LATEST -> if (LlamaEngine.hasLatestEngine) {
                                        "libllama_latest.so ready"
                                    } else {
                                        "Not compiled in this APK (falls back to Bundled)"
                                    }
                                    EnginePreference.LEGACY -> when {
                                        LlamaEngine.hasLegacyEngine -> "libllama_legacy.so ready"
                                        LlamaEngine.hasBundledEngine -> "Uses bundled llama.cpp 0.5.3"
                                        else -> "Unavailable"
                                    }
                                }
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(
                                                text = option.label,
                                                style = MaterialTheme.typography.bodyMedium.copy(
                                                    fontWeight = if (enginePref == option) FontWeight.Bold else FontWeight.Normal,
                                                ),
                                                color = colors.inkPrimary,
                                            )
                                            Text(
                                                text = statusNote,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.mutedCaption,
                                            )
                                        }
                                    },
                                    onClick = {
                                        enginePref = option
                                        engineDropdownExpanded = false
                                    },
                                    modifier = Modifier.testTag("engine_option_${option.key}"),
                                )
                            }
                        }
                    }
                    Text(
                        text = "Auto-retries alternate engine and use_mmap=false (n_ctx 2048) if loading fails.",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.mutedCaption,
                    )
                }
            }

            // Chat Template Manual Fallback Selector
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Chat Template Engine",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.inkPrimary,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ChatTemplateFormat.entries.forEach { fmt ->
                        val selected = templateOverride == fmt
                        Surface(
                            onClick = { templateOverride = fmt },
                            shape = RoundedCornerShape(999.dp),
                            color = if (selected) colors.actionBg else colors.sandSurface,
                            border = BorderStroke(1.dp, if (selected) colors.actionBg else colors.border),
                            modifier = Modifier.height(48.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = fmt.label,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (selected) colors.actionFg else colors.inkPrimary,
                                )
                            }
                        }
                    }
                }
            }

            // System Prompt Override (encrypted per model if a model is selected)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = if (model != null) "System Prompt (Encrypted for this model)" else "System Prompt",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.inkPrimary,
                )
                OutlinedTextField(
                    value = systemPrompt,
                    onValueChange = { systemPrompt = it },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // Context Length (n_ctx)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Context Length (n_ctx)", style = MaterialTheme.typography.labelLarge, color = colors.inkPrimary)
                    Text("Safe cap: $recommendedMaxCtx", style = MaterialTheme.typography.labelSmall, color = colors.optimalFg)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1024, 2048, 4096).forEach { ctx ->
                        val selected = nCtx == ctx
                        Surface(
                            onClick = { nCtx = ctx },
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) colors.actionBg else colors.sandSurface,
                            border = BorderStroke(1.dp, if (selected) colors.actionBg else colors.border),
                            modifier = Modifier.weight(1f).height(48.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Text(
                                    text = if (ctx > recommendedMaxCtx) "$ctx (!)" else "$ctx",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (selected) colors.actionFg else colors.inkPrimary,
                                )
                            }
                        }
                    }
                }
            }

            // Sampler Sliders
            SheetSlider(
                label = "Temperature",
                valueText = String.format(Locale.US, "%.2f", temperature),
                value = temperature,
                range = 0.05f..1.5f,
                onValueChange = { temperature = it },
            )
            SheetSlider(
                label = "Top-P",
                valueText = String.format(Locale.US, "%.2f", topP),
                value = topP,
                range = 0.1f..1.0f,
                onValueChange = { topP = it },
            )
            SheetSlider(
                label = "Repeat Penalty",
                valueText = String.format(Locale.US, "%.2f", repeatPenalty),
                value = repeatPenalty,
                range = 1.0f..1.5f,
                onValueChange = { repeatPenalty = it },
            )

            // Flash Attention Toggle (disabled by default for older ARM GPU stability)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Flash Attention (Opt-in)", style = MaterialTheme.typography.labelLarge, color = colors.inkPrimary)
                    Text(
                        "Off by default to prevent instability on older ARM GPUs. Applies on next model reload.",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.mutedCaption,
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Switch(
                    checked = flashAttn,
                    onCheckedChange = { flashAttn = it },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = colors.actionFg,
                        checkedTrackColor = colors.actionBg,
                        uncheckedTrackColor = colors.sandSurface,
                    ),
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                GunmetalOutlinedButton(
                    text = "Cancel",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                )
                GunmetalButton(
                    text = "Apply",
                    onClick = {
                        onSaveConfig(
                            config.copy(
                                systemPrompt = if (model == null) systemPrompt else config.systemPrompt,
                                temperature = temperature,
                                topP = topP,
                                repeatPenalty = repeatPenalty,
                                nCtx = nCtx,
                                chatTemplateOverride = templateOverride,
                                flashAttention = flashAttn,
                            ),
                        )
                        if (model != null && onSaveModelSystemPrompt != null) {
                            onSaveModelSystemPrompt(model, systemPrompt)
                        }
                        if (model != null && onSaveModelEnginePreference != null && enginePref.key != model.enginePreference) {
                            onSaveModelEnginePreference(model, enginePref)
                        }
                        onDismiss()
                    },
                    modifier = Modifier.weight(1.2f).testTag("apply_model_settings_btn"),
                )
            }
        }
    }
}

@Composable
private fun SheetSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    val colors = VaultTheme.colors
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = colors.slateSecondary)
            Text(valueText, style = MaterialTheme.typography.labelLarge, color = colors.inkPrimary)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = colors.actionBg,
                activeTrackColor = colors.actionBg,
                inactiveTrackColor = colors.sandSurface,
            ),
        )
    }
}
