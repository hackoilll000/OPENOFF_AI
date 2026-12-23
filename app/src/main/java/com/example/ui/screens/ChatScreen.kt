package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import androidx.compose.foundation.layout.imePadding
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.platform.LocalView
import com.example.core.audio.SpeechCaptureState
import com.example.core.engines.ModelSlotRouter
import com.example.core.feedback.FeedbackController
import com.example.core.performance.LocalUiPerformanceProfile
import com.example.core.social.DeveloperChannelLauncher
import com.example.ui.components.YouTubeLogoMark
import com.example.domain.model.EngineResidencyState
import com.example.domain.model.MessageStyle
import com.example.domain.model.ModelSlot
import com.example.domain.model.MultiModelSlotSnapshot
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlinx.coroutines.launch
import com.example.R
import com.example.core.nativebridge.LlamaMetrics
import com.example.data.local.InstalledModelEntity
import com.example.data.repository.ChatMessage
import com.example.data.repository.ChatSession
import com.example.domain.model.GgufMetadata
import com.example.domain.model.InferenceConfig
import com.example.ui.components.ChatHistorySheet
import com.example.ui.components.CodeAwareMessageText
import com.example.ui.components.CreamCard
import com.example.ui.components.GunmetalButton
import com.example.domain.model.EnginePreference
import com.example.ui.components.ModelSettingsSheet
import com.example.ui.components.PulsingStatusDot
import com.example.ui.components.VaultTopBar
import com.example.ui.theme.VaultTheme
import com.example.ui.viewmodel.ChatUiState
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun ChatScreen(
    messages: List<ChatMessage>,
    sessions: List<ChatSession>,
    pinnedSessionIds: Set<String> = emptySet(),
    savedDraft: String = "",
    sharedIncomingText: String? = null,
    quickVoiceTrigger: Boolean = false,
    chatState: ChatUiState,
    installedModels: List<InstalledModelEntity>,
    activeModelId: String?,
    multiModelSlots: MultiModelSlotSnapshot = MultiModelSlotSnapshot(),
    speechCaptureState: SpeechCaptureState = SpeechCaptureState(),
    voiceErrorBanner: String? = null,
    useSystemDefaultTts: Boolean = false,
    useSystemDefaultStt: Boolean = false,
    vaultLocked: Boolean,
    thinkingMode: Boolean,
    inferenceConfig: InferenceConfig,
    liveGgufMetadata: GgufMetadata?,
    activeStopSequences: List<String>,
    recommendedMaxCtx: Int,
    hasNativeEngine: Boolean,
    liveMetrics: LlamaMetrics,
    onToggleVault: () -> Unit,
    onToggleThinking: () -> Unit,
    onSelectModel: (InstalledModelEntity) -> Unit,
    onSaveInferenceConfig: (InferenceConfig) -> Unit,
    onSaveModelSystemPrompt: (InstalledModelEntity, String) -> Unit,
    onSaveModelEnginePreference: (InstalledModelEntity, EnginePreference) -> Unit = { _, _ -> },
    onNewChat: () -> Unit,
    onSelectSession: (String) -> Unit,
    onRenameSession: (String, String) -> Unit,
    onTogglePinSession: (String) -> Unit = {},
    onDeleteSession: (String) -> Unit,
    onExportSession: (String, (String) -> Unit) -> Unit,
    onSaveDraft: (String, String) -> Unit = { _, _ -> },
    onConsumeSharedText: () -> Unit = {},
    onConsumeQuickVoice: () -> Unit = {},
    onPrepareVoiceCapture: () -> Unit = {},
    onToggleOfflineVoice: (() -> Unit) -> Unit = { fallback -> fallback() },
    onStopOfflineVoice: () -> Unit = {},
    onClearVoiceTranscript: () -> Unit = {},
    onDismissVoiceError: () -> Unit = {},
    onRegenerateLast: () -> Unit,
    onEditMessage: (ChatMessage, String) -> Unit,
    onAttachImage: (String?) -> Unit,
    onSend: (String) -> Unit,
    onStop: () -> Unit,
    onSpeak: (String) -> Unit,
    onGoToHub: () -> Unit,
) {
    val colors = VaultTheme.colors
    val messageStyle = VaultTheme.messageStyle
    val perf = LocalUiPerformanceProfile.current
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    var draft by remember(chatState.sessionId) { mutableStateOf(savedDraft) }
    var modelMenuExpanded by remember { mutableStateOf(false) }
    var showHistorySheet by remember { mutableStateOf(false) }
    var showModelSettingsSheet by remember { mutableStateOf(false) }
    var editingMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var editDraft by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    val activeModel = remember(installedModels, activeModelId) {
        installedModels.firstOrNull { it.id == activeModelId }
    }

    // Hydrate saved draft once prefs finish loading if user hasn't typed yet
    LaunchedEffect(savedDraft, chatState.sessionId) {
        if (draft.isEmpty() && savedDraft.isNotEmpty()) {
            draft = savedDraft
        }
    }

    // Prefill incoming ACTION_SEND text from other Android apps
    LaunchedEffect(sharedIncomingText) {
        if (!sharedIncomingText.isNullOrBlank()) {
            draft = if (draft.isBlank()) sharedIncomingText else "$draft\n$sharedIncomingText"
            onConsumeSharedText()
        }
    }

    // Debounced per-session draft auto-save (encrypted in DataStore)
    LaunchedEffect(draft, chatState.sessionId) {
        delay(280L)
        onSaveDraft(chatState.sessionId, draft)
    }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) onAttachImage(uri.toString())
    }

    // Inject completed offline STT transcript into draft
    LaunchedEffect(speechCaptureState.transcriptEvent) {
        val spoken = speechCaptureState.transcriptEvent
        if (!spoken.isNullOrBlank()) {
            draft = if (draft.isBlank()) spoken else "$draft $spoken"
            onClearVoiceTranscript()
        }
    }

    val speechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val spoken = result.data
            ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()
        if (!spoken.isNullOrBlank()) {
            draft = if (draft.isBlank()) spoken else "$draft $spoken"
        }
    }

    fun launchSystemRecognizerFallback() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak prompt")
        }
        runCatching { speechLauncher.launch(intent) }
    }

    fun launchVoiceCapture() {
        onPrepareVoiceCapture()
        if (useSystemDefaultStt) {
            launchSystemRecognizerFallback()
        } else {
            onToggleOfflineVoice {
                launchSystemRecognizerFallback()
            }
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) launchVoiceCapture()
    }

    LaunchedEffect(quickVoiceTrigger) {
        if (quickVoiceTrigger) {
            onConsumeQuickVoice()
            val hasPerm = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED
            if (hasPerm) launchVoiceCapture() else micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val isNearBottom by remember {
        derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val total = listState.layoutInfo.totalItemsCount
            total == 0 || lastVisible >= total - 2
        }
    }
    LaunchedEffect(messages.size, chatState.isGenerating) {
        val total = messages.size + if (chatState.isGenerating) 1 else 0
        if (total > 0 && isNearBottom) listState.animateScrollToItem(total - 1)
    }
    val scrollTick = chatState.liveTokenCount / 3
    LaunchedEffect(scrollTick) {
        if (chatState.isGenerating && isNearBottom && scrollTick > 0) {
            val total = messages.size + 1
            if (total > 0) listState.scrollToItem(total - 1, scrollOffset = 100_000)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        VaultTopBar(
            title = stringResource(id = R.string.app_name),
            subtitle = if (hasNativeEngine) "Native llama.cpp ready" else "Local vault ready",
            vaultLocked = vaultLocked,
            onToggleVault = onToggleVault,
            trailingAction = {
                IconButton(
                    onClick = { showHistorySheet = true },
                    modifier = Modifier.testTag("chat_history_btn"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.History,
                        contentDescription = "Chat history",
                        tint = colors.inkPrimary,
                    )
                }
            },
        )

        // Compact Model Switcher + Model Settings + Thinking Toggle row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(modifier = Modifier.weight(1f)) {
                Surface(
                    onClick = { modelMenuExpanded = true },
                    shape = RoundedCornerShape(12.dp),
                    color = colors.card,
                    border = BorderStroke(1.dp, colors.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("chat_model_switcher"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Memory,
                            contentDescription = null,
                            tint = colors.inkPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = activeModel?.let { "${it.displayName} · ${it.quantLabel}" }
                                ?: "Select local model",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                            color = colors.inkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                DropdownMenu(
                    expanded = modelMenuExpanded,
                    onDismissRequest = { modelMenuExpanded = false },
                    containerColor = colors.card,
                ) {
                    if (installedModels.isEmpty()) {
                        DropdownMenuItem(
                            text = { Text("No models installed — open Hub", color = colors.inkPrimary) },
                            onClick = {
                                modelMenuExpanded = false
                                onGoToHub()
                            },
                        )
                    } else {
                        installedModels.forEach { m ->
                            val route = remember(m) { ModelSlotRouter.classify(m) }
                            val tag = when (route.targetSlot) {
                                ModelSlot.CHAT_LLM -> m.quantLabel
                                ModelSlot.VOICE_TTS -> "Voice · TTS"
                                ModelSlot.SPEECH_STT -> "Speech · STT"
                                ModelSlot.VISION -> "Vision Slot"
                            }
                            DropdownMenuItem(
                                text = { Text("${m.displayName} ($tag)", color = colors.inkPrimary) },
                                onClick = {
                                    modelMenuExpanded = false
                                    onSelectModel(m)
                                },
                            )
                        }
                    }
                }
            }

            Surface(
                onClick = { showModelSettingsSheet = true },
                shape = RoundedCornerShape(12.dp),
                color = colors.card,
                border = BorderStroke(1.dp, colors.border),
                modifier = Modifier
                    .size(48.dp)
                    .testTag("chat_model_settings_btn"),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Outlined.Tune,
                        contentDescription = "Per-model settings",
                        tint = colors.inkPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            val thinkBg by animateColorAsState(
                targetValue = if (thinkingMode) colors.actionBg else colors.card,
                animationSpec = tween(220, easing = FastOutSlowInEasing),
                label = "think_bg",
            )
            val thinkBorder by animateColorAsState(
                targetValue = if (thinkingMode) colors.actionBg else colors.border,
                animationSpec = tween(220, easing = FastOutSlowInEasing),
                label = "think_border",
            )
            val thinkFg by animateColorAsState(
                targetValue = if (thinkingMode) colors.actionFg else colors.inkPrimary,
                animationSpec = tween(200, easing = FastOutSlowInEasing),
                label = "think_fg",
            )
            Surface(
                onClick = onToggleThinking,
                shape = RoundedCornerShape(12.dp),
                color = thinkBg,
                border = BorderStroke(1.dp, thinkBorder),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("thinking_mode_toggle"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AutoAwesome,
                        contentDescription = null,
                        tint = thinkFg,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Think",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = thinkFg,
                    )
                }
            }
        }

        // Persistent Multi-Tab Bar with '+' button and per-tab delete ('×')
        ChatTabStrip(
            sessions = sessions,
            pinnedSessionIds = pinnedSessionIds,
            activeSessionId = chatState.sessionId,
            activeModelShortName = activeModel?.displayName?.substringBefore(' ')?.take(10),
            installedModels = installedModels,
            onNewTab = onNewChat,
            onSelectTab = onSelectSession,
            onDeleteTab = onDeleteSession,
        )

        // Compact Token Speed / RAM Usage Status Pill
        if (activeModel != null) {
            val statusState = when {
                chatState.isModelLoading -> "Loading…"
                chatState.isGenerating -> String.format(Locale.US, "%.1f tok/s", chatState.liveTokensPerSec)
                hasNativeEngine -> "Ready"
                else -> "Engine Unavailable"
            }
            val rssSuffix = if (liveMetrics.rssMb > 0) " · ${liveMetrics.rssMb} MB" else ""
            val ttsBadge = when {
                useSystemDefaultTts -> " · TTS: System"
                multiModelSlots.ttsSlot.assignedModelId != null -> " · TTS: Offline"
                else -> ""
            }
            val sttBadge = when {
                useSystemDefaultStt -> " · STT: System"
                multiModelSlots.sttSlot.assignedModelId != null -> " · STT: Offline"
                else -> ""
            }
            val isActive = chatState.isGenerating || chatState.isModelLoading
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = colors.actionBg,
                shadowElevation = if (colors.isDark) 0.dp else 1.dp,
                modifier = Modifier
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .testTag("chat_model_status_pill"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PulsingStatusDot(
                        color = if (hasNativeEngine && !chatState.isModelLoading) colors.optimalFg else colors.actionFg.copy(alpha = 0.72f),
                        active = isActive,
                        dotSize = 7.dp,
                    )
                    AnimatedContent(
                        targetState = "${activeModel.displayName} · ${activeModel.quantLabel} · $statusState$rssSuffix$ttsBadge$sttBadge",
                        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
                        label = "status_pill_text",
                    ) { labelText ->
                        Text(
                            text = labelText,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = colors.actionFg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // Message stream
        if (messages.isEmpty() && !chatState.isGenerating) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp),
                contentAlignment = Alignment.Center,
            ) {
                CreamCard(
                    modifier = Modifier.widthIn(max = 460.dp),
                    padding = PaddingValues(22.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .background(colors.actionBg, RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Memory,
                                contentDescription = null,
                                tint = colors.actionFg,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        Surface(shape = RoundedCornerShape(999.dp), color = colors.sandSurface) {
                            Text(
                                text = perf.tier.label,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.slateSecondary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = if (activeModel != null) "Ready to Chat Offline" else "Private Offline Workspace",
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.inkPrimary,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = if (activeModel != null) {
                            "${activeModel.displayName} (${activeModel.quantLabel}) · AES-256-GCM encrypted on-device."
                        } else {
                            "Download a hardware-matched GGUF model from Hub or import your own file. All chats stay encrypted on this phone."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.slateSecondary,
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    // 4 compact starter prompt chips
                    val starters = remember {
                        listOf(
                            "Explain black holes simply",
                            "Write a Kotlin flow helper",
                            "Plan a 3-day study routine",
                            "/about",
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        starters.chunked(2).forEach { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                pair.forEach { prompt ->
                                    Surface(
                                        onClick = {
                                            FeedbackController.onToggle(view)
                                            if (prompt == "/about" || activeModel != null) {
                                                onSend(prompt)
                                            } else {
                                                draft = prompt
                                            }
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        color = colors.sandSurface,
                                        border = BorderStroke(1.dp, colors.border),
                                        modifier = Modifier.weight(1f).height(48.dp),
                                    ) {
                                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 10.dp)) {
                                            Text(
                                                text = prompt,
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                                color = colors.inkPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (activeModel == null) {
                        Spacer(modifier = Modifier.height(14.dp))
                        GunmetalButton(
                            text = "Browse Models in Hub",
                            onClick = onGoToHub,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("empty_chat_hub_cta"),
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Built by Ayush Mondal (Age 14) · TRB FireOps · Type /about",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.mutedCaption,
                    )
                }
            }
        } else {
            val lastAssistantIdx = remember(messages) { messages.indexOfLast { it.role == "assistant" } }
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(if (messageStyle == MessageStyle.COMPACT_TERMINAL) 6.dp else 12.dp),
                ) {
                    itemsIndexed(
                        items = messages,
                        key = { _, msg -> msg.id },
                        contentType = { _, msg -> msg.role },
                    ) { idx, msg ->
                        ChatBubble(
                            msg = msg,
                            messageStyle = messageStyle,
                            showRegenerate = !chatState.isGenerating && idx == lastAssistantIdx,
                            canEdit = !chatState.isGenerating && msg.role == "user",
                            onSpeak = onSpeak,
                            onRegenerate = onRegenerateLast,
                            onEdit = {
                                editDraft = msg.content
                                editingMessage = msg
                            },
                        )
                    }
                    if (chatState.isGenerating) {
                        item(key = "streaming_bubble", contentType = "streaming") {
                            val cursorAlpha = if (perf.allowShimmer) {
                                val inf = rememberInfiniteTransition(label = "stream_cursor")
                                inf.animateFloat(
                                    initialValue = 0.25f,
                                    targetValue = 1f,
                                    animationSpec = infiniteRepeatable(tween(460), RepeatMode.Reverse),
                                    label = "cursor_alpha",
                                ).value
                            } else 1f
                            Surface(
                                shape = RoundedCornerShape(if (messageStyle == MessageStyle.COMPACT_TERMINAL) 8.dp else 18.dp),
                                color = if (messageStyle == MessageStyle.MINIMAL_FLAT) colors.background else colors.card,
                                border = if (messageStyle == MessageStyle.MINIMAL_FLAT) null else BorderStroke(1.dp, colors.border),
                                shadowElevation = 0.dp,
                                modifier = Modifier.fillMaxWidth(0.94f),
                            ) {
                                Column(modifier = Modifier.padding(14.dp)) {
                                    CodeAwareMessageText(
                                        text = chatState.streamingText.ifBlank { "Thinking locally…" },
                                        textColor = colors.inkPrimary,
                                        isUserBubble = false,
                                        isStreaming = true,
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .width(6.dp)
                                                .height(13.dp)
                                                .graphicsLayer { alpha = cursorAlpha }
                                                .background(colors.actionBg, RoundedCornerShape(2.dp)),
                                        )
                                        Text(
                                            text = String.format(
                                                Locale.US,
                                                "%.1f tok/s · %d tokens · Streaming",
                                                chatState.liveTokensPerSec,
                                                chatState.liveTokenCount,
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.mutedCaption,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Floating Jump-to-bottom pill when user scrolls up during long chats or streaming
                androidx.compose.animation.AnimatedVisibility(
                    visible = !isNearBottom,
                    enter = fadeIn(tween(150)),
                    exit = fadeOut(tween(120)),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 10.dp),
                ) {
                    Surface(
                        onClick = {
                            FeedbackController.onToggle(view)
                            scope.launch {
                                val total = messages.size + if (chatState.isGenerating) 1 else 0
                                if (total > 0) listState.animateScrollToItem(total - 1)
                            }
                        },
                        shape = RoundedCornerShape(999.dp),
                        color = colors.actionBg,
                        shadowElevation = 2.dp,
                        modifier = Modifier.height(48.dp).testTag("jump_to_bottom_pill"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Rounded.ArrowDownward, contentDescription = "Jump to latest", tint = colors.actionFg, modifier = Modifier.size(16.dp))
                            Text("Jump to bottom", style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold), color = colors.actionFg)
                        }
                    }
                }
            }
        }

        // Attached Vision image preview strip
        if (!chatState.attachedImageUri.isNullOrBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AsyncImage(
                    model = chatState.attachedImageUri,
                    contentDescription = "Attached image",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(10.dp)),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "Image attached for vision prompt",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.slateSecondary,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { onAttachImage(null) }) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Remove image",
                        tint = colors.inkPrimary,
                    )
                }
            }
        }

        // Visible Offline TTS / STT Diagnostic Error Banner (never silent fallback)
        val activeVoiceError = voiceErrorBanner ?: speechCaptureState.error
        if (!activeVoiceError.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colors.blockedBg,
                border = BorderStroke(1.dp, colors.blockedFg.copy(alpha = 0.4f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp)
                    .testTag("voice_error_banner"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = activeVoiceError,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.blockedFg,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismissVoiceError) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Dismiss voice error",
                            tint = colors.blockedFg,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }

        // Live 16kHz Offline AudioRecord Waveform & Stop Strip
        if (speechCaptureState.isRecording || speechCaptureState.isTranscribing) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colors.card,
                border = BorderStroke(1.dp, colors.actionBg.copy(alpha = 0.5f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp)
                    .testTag("offline_voice_recording_bar"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (speechCaptureState.isTranscribing) {
                                "Transcribing via ${speechCaptureState.activeEngineLabel}…"
                            } else {
                                "Listening 16kHz PCM (${speechCaptureState.durationMs / 1000L}s) · ${speechCaptureState.activeEngineLabel}"
                            },
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.inkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        if (speechCaptureState.isTranscribing) {
                            LinearProgressIndicator(
                                color = colors.actionBg,
                                trackColor = colors.sandSurface,
                                modifier = Modifier.fillMaxWidth().height(4.dp),
                            )
                        } else {
                            LinearProgressIndicator(
                                progress = { (speechCaptureState.rmsLevel * 4f).coerceIn(0.05f, 1f) },
                                color = colors.optimalFg,
                                trackColor = colors.sandSurface,
                                modifier = Modifier.fillMaxWidth().height(4.dp),
                            )
                        }
                    }
                    if (speechCaptureState.isRecording) {
                        IconButton(
                            onClick = onStopOfflineVoice,
                            modifier = Modifier.testTag("stop_offline_voice_btn"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Stop,
                                contentDescription = "Stop recording and transcribe",
                                tint = colors.riskFg,
                            )
                        }
                    }
                }
            }
        }

        // Minimal Editorial Composer
        Surface(
            color = colors.card,
            border = BorderStroke(1.dp, colors.border),
            shape = RoundedCornerShape(20.dp),
            shadowElevation = if (colors.isDark) 0.dp else 2.dp,
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                IconButton(
                    onClick = {
                        photoPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    },
                    modifier = Modifier.testTag("chat_attach_image_btn"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Image,
                        contentDescription = stringResource(id = R.string.cd_attach_image),
                        tint = colors.slateSecondary,
                    )
                }

                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = { Text("Ask anything offline…", color = colors.mutedCaption) },
                    maxLines = 4,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.card,
                        unfocusedBorderColor = colors.card,
                        focusedTextColor = colors.inkPrimary,
                        unfocusedTextColor = colors.inkPrimary,
                        cursorColor = colors.actionBg,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("chat_prompt_input"),
                )

                IconButton(
                    onClick = {
                        if (speechCaptureState.isRecording) {
                            onStopOfflineVoice()
                        } else {
                            val hasPerm = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO,
                            ) == PackageManager.PERMISSION_GRANTED
                            if (hasPerm) launchVoiceCapture() else micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    modifier = Modifier.testTag("chat_voice_btn"),
                ) {
                    Icon(
                        imageVector = if (speechCaptureState.isRecording) Icons.Rounded.Stop else Icons.Outlined.Mic,
                        contentDescription = stringResource(id = R.string.cd_voice_input),
                        tint = if (speechCaptureState.isRecording) colors.riskFg else colors.slateSecondary,
                    )
                }

                Spacer(modifier = Modifier.width(2.dp))
                val sendInteraction = remember { MutableInteractionSource() }
                val sendPressed by sendInteraction.collectIsPressedAsState()
                val sendScale by animateFloatAsState(
                    targetValue = if (sendPressed && perf.allowSprings) 0.90f else 1f,
                    animationSpec = perf.floatPressSpec(),
                    label = "send_btn_scale",
                )
                Surface(
                    onClick = {
                        if (chatState.isGenerating) {
                            FeedbackController.onStop(view)
                            onStop()
                        } else {
                            FeedbackController.onSend(view)
                            val txt = draft
                            draft = ""
                            onSaveDraft(chatState.sessionId, "")
                            onSend(txt)
                        }
                    },
                    interactionSource = sendInteraction,
                    shape = CircleShape,
                    color = colors.actionBg,
                    shadowElevation = if (colors.isDark) 0.dp else 1.dp,
                    modifier = Modifier
                        .size(48.dp)
                        .graphicsLayer {
                            scaleX = sendScale
                            scaleY = sendScale
                        }
                        .testTag("chat_send_btn"),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        AnimatedContent(
                            targetState = chatState.isGenerating,
                            transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(100)) },
                            label = "send_icon_morph",
                        ) { generating ->
                            Icon(
                                imageVector = if (generating) Icons.Rounded.Stop else Icons.AutoMirrored.Rounded.Send,
                                contentDescription = stringResource(
                                    id = if (generating) R.string.cd_stop_generation else R.string.cd_send_message,
                                ),
                                tint = colors.actionFg,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    if (showHistorySheet) {
        ChatHistorySheet(
            sessions = sessions,
            pinnedSessionIds = pinnedSessionIds,
            activeSessionId = chatState.sessionId,
            onDismiss = { showHistorySheet = false },
            onNewChat = onNewChat,
            onSelectSession = onSelectSession,
            onRenameSession = onRenameSession,
            onTogglePin = onTogglePinSession,
            onDeleteSession = onDeleteSession,
            onExportSession = { sid ->
                onExportSession(sid) { markdown ->
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "LocalVault Chat Export")
                        putExtra(Intent.EXTRA_TEXT, markdown)
                    }
                    runCatching {
                        context.startActivity(Intent.createChooser(shareIntent, "Export Chat"))
                    }
                }
            },
        )
    }

    if (showModelSettingsSheet) {
        ModelSettingsSheet(
            model = activeModel,
            config = inferenceConfig,
            liveMetadata = liveGgufMetadata,
            activeStopSequences = activeStopSequences,
            recommendedMaxCtx = recommendedMaxCtx,
            onDismiss = { showModelSettingsSheet = false },
            onSaveConfig = onSaveInferenceConfig,
            onSaveModelSystemPrompt = onSaveModelSystemPrompt,
            onSaveModelEnginePreference = onSaveModelEnginePreference,
        )
    }

    editingMessage?.let { target ->
        AlertDialog(
            onDismissRequest = { editingMessage = null },
            containerColor = colors.card,
            titleContentColor = colors.inkPrimary,
            textContentColor = colors.slateSecondary,
            title = { Text("Edit Message", style = MaterialTheme.typography.titleLarge, color = colors.inkPrimary) },
            text = {
                OutlinedTextField(
                    value = editDraft,
                    onValueChange = { editDraft = it },
                    minLines = 2,
                    maxLines = 6,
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
                    text = "Resend",
                    onClick = {
                        val updated = editDraft
                        editingMessage = null
                        onEditMessage(target, updated)
                    },
                )
            },
            dismissButton = {
                TextButton(onClick = { editingMessage = null }) {
                    Text("Cancel", color = colors.inkPrimary)
                }
            },
        )
    }
}

@Composable
private fun ChatBubble(
    msg: ChatMessage,
    messageStyle: MessageStyle = MessageStyle.MODERN_BUBBLES,
    showRegenerate: Boolean,
    canEdit: Boolean,
    onSpeak: (String) -> Unit,
    onRegenerate: () -> Unit,
    onEdit: () -> Unit,
) {
    val colors = VaultTheme.colors
    val view = LocalView.current
    val bubbleContext = LocalContext.current
    val isUser = msg.role == "user"
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1600L)
            copied = false
        }
    }

    val shape = when (messageStyle) {
        MessageStyle.MODERN_BUBBLES -> RoundedCornerShape(
            topStart = 18.dp,
            topEnd = 18.dp,
            bottomStart = if (isUser) 18.dp else 6.dp,
            bottomEnd = if (isUser) 6.dp else 18.dp,
        )
        MessageStyle.MINIMAL_FLAT -> RoundedCornerShape(10.dp)
        MessageStyle.COMPACT_TERMINAL -> RoundedCornerShape(6.dp)
    }
    val bubbleColor = when {
        isUser && messageStyle == MessageStyle.COMPACT_TERMINAL -> colors.sandSurface
        isUser -> colors.actionBg
        messageStyle == MessageStyle.MINIMAL_FLAT -> colors.background
        else -> colors.card
    }
    val textColor = when {
        isUser && messageStyle == MessageStyle.COMPACT_TERMINAL -> colors.inkPrimary
        isUser -> colors.actionFg
        else -> colors.inkPrimary
    }
    val bubbleBorder = when {
        messageStyle == MessageStyle.COMPACT_TERMINAL -> BorderStroke(1.dp, colors.border)
        isUser || messageStyle == MessageStyle.MINIMAL_FLAT -> null
        else -> BorderStroke(1.dp, colors.border)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser && messageStyle == MessageStyle.MODERN_BUBBLES) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            shape = shape,
            color = bubbleColor,
            border = bubbleBorder,
            shadowElevation = if (colors.isDark || messageStyle != MessageStyle.MODERN_BUBBLES) 0.dp else if (isUser) 1.dp else 0.5.dp,
            modifier = if (isUser && messageStyle == MessageStyle.MODERN_BUBBLES) Modifier.widthIn(max = 310.dp) else Modifier.fillMaxWidth(0.96f),
        ) {
            Column(modifier = Modifier.padding(if (messageStyle == MessageStyle.COMPACT_TERMINAL) 10.dp else 14.dp)) {
                if (messageStyle == MessageStyle.COMPACT_TERMINAL) {
                    Text(
                        text = if (isUser) "> USER" else "< LOCAL_AI",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = if (isUser) colors.optimalFg else colors.mutedCaption,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                }
                if (!msg.imageUri.isNullOrBlank()) {
                    AsyncImage(
                        model = msg.imageUri,
                        contentDescription = "Prompt image",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp)
                            .clip(RoundedCornerShape(10.dp)),
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
                if (!isUser && msg.content.contains("TRB FireOps") && msg.content.contains("Ayush Mondal")) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(bottom = 10.dp),
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.developer_ayush_photo),
                            contentDescription = stringResource(id = R.string.cd_developer_photo),
                            contentScale = ContentScale.Crop,
                            alignment = BiasAlignment(0f, 0.35f),
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .border(1.5.dp, colors.inkPrimary, CircleShape),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(id = R.string.developer_name),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = colors.inkPrimary,
                            )
                            Text(
                                text = "YouTube: ${stringResource(id = R.string.developer_youtube)} · ${stringResource(id = R.string.developer_date)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.slateSecondary,
                            )
                        }
                        val ytSubscribeUrl = stringResource(id = R.string.developer_youtube_url)
                        val ytSubscribeCd = stringResource(id = R.string.cd_youtube_subscribe)
                        Surface(
                            onClick = {
                                DeveloperChannelLauncher.openYouTubeChannel(
                                    context = bubbleContext,
                                    channelUrl = ytSubscribeUrl,
                                )
                            },
                            shape = RoundedCornerShape(999.dp),
                            color = com.example.ui.theme.YouTubeRed,
                            modifier = Modifier
                                .testTag("chat_youtube_subscribe_button"),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                YouTubeLogoMark(
                                    width = 18.dp,
                                    height = 13.dp,
                                    backgroundColor = androidx.compose.ui.graphics.Color.White,
                                    playTint = com.example.ui.theme.YouTubeRed,
                                    contentDescriptionText = ytSubscribeCd,
                                )
                                Text(
                                    text = stringResource(id = R.string.youtube_subscribe_label),
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                    color = com.example.ui.theme.YouTubeOnRed,
                                )
                            }
                        }
                    }
                }
                CodeAwareMessageText(
                    text = msg.content,
                    textColor = textColor,
                    isUserBubble = isUser && messageStyle != MessageStyle.COMPACT_TERMINAL,
                    isStreaming = false,
                    cacheKey = "msg_${msg.id}",
                )
                if (isUser) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        IconButton(
                            onClick = {
                                FeedbackController.onCopy(view)
                                bubbleContext.getSystemService(ClipboardManager::class.java)
                                    ?.setPrimaryClip(ClipData.newPlainText("Message", msg.content))
                                copied = true
                            },
                            modifier = Modifier.testTag("copy_user_message_btn"),
                        ) {
                            Icon(
                                imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                contentDescription = stringResource(id = if (copied) R.string.cd_copied else R.string.cd_copy_message),
                                tint = if (copied) colors.optimalFg else textColor.copy(alpha = 0.78f),
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        if (canEdit) {
                            IconButton(
                                onClick = onEdit,
                                modifier = Modifier.testTag("edit_user_message_btn"),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Edit,
                                    contentDescription = "Edit message",
                                    tint = textColor.copy(alpha = 0.78f),
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                } else {
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val metrics = if (msg.tokensPerSec > 0.0) {
                            val estTokens = (msg.tokensPerSec * (msg.latencyMs / 1000.0)).roundToInt().coerceAtLeast(1)
                            String.format(Locale.US, "%.1f tok/s · %d tokens · Offline", msg.tokensPerSec, estTokens)
                        } else {
                            "Offline"
                        }
                        Text(
                            text = metrics,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.mutedCaption,
                            modifier = Modifier.weight(1f),
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = {
                                    FeedbackController.onCopy(view)
                                    bubbleContext.getSystemService(ClipboardManager::class.java)
                                        ?.setPrimaryClip(ClipData.newPlainText("Message", msg.content))
                                    copied = true
                                },
                                modifier = Modifier.testTag("copy_message_btn"),
                            ) {
                                Icon(
                                    imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                    contentDescription = stringResource(id = if (copied) R.string.cd_copied else R.string.cd_copy_message),
                                    tint = if (copied) colors.optimalFg else colors.slateSecondary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            if (showRegenerate) {
                                IconButton(
                                    onClick = onRegenerate,
                                    modifier = Modifier.testTag("regenerate_message_btn"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Refresh,
                                        contentDescription = "Regenerate response",
                                        tint = colors.slateSecondary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                            IconButton(onClick = { onSpeak(msg.content) }) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                                    contentDescription = stringResource(id = R.string.cd_speak_message),
                                    tint = colors.slateSecondary,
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

@Composable
private fun ChatTabStrip(
    sessions: List<ChatSession>,
    pinnedSessionIds: Set<String>,
    activeSessionId: String,
    activeModelShortName: String?,
    installedModels: List<InstalledModelEntity>,
    onNewTab: () -> Unit,
    onSelectTab: (String) -> Unit,
    onDeleteTab: (String) -> Unit,
) {
    val colors = VaultTheme.colors
    val sortedSessions = remember(sessions, pinnedSessionIds) {
        sessions.sortedWith(
            compareByDescending<ChatSession> { it.id in pinnedSessionIds }
                .thenByDescending { it.updatedAtEpochMs },
        )
    }
    val hasActivePersisted = remember(sortedSessions, activeSessionId) {
        sortedSessions.any { it.id == activeSessionId }
    }
    val modelShortById = remember(installedModels) {
        installedModels.associate { it.id to it.displayName.substringBefore(' ').take(10) }
    }

    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 2.dp)
            .testTag("chat_tab_strip"),
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Prominent '+' button to open a fresh chat tab
        item(key = "chat_new_tab_plus") {
            Surface(
                onClick = onNewTab,
                shape = RoundedCornerShape(12.dp),
                color = colors.actionBg,
                border = BorderStroke(1.dp, colors.actionBg),
                modifier = Modifier
                    .size(48.dp)
                    .testTag("chat_new_tab_btn"),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "New chat tab",
                        tint = colors.actionFg,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }

        // Virtual pill for a fresh unsaved active chat tab
        if (!hasActivePersisted) {
            item(key = "virtual_active_tab_$activeSessionId") {
                ChatTabPill(
                    title = "New Chat",
                    modelTag = activeModelShortName ?: "Fresh",
                    isActive = true,
                    isPinned = false,
                    showClose = false,
                    onClick = {},
                    onClose = {},
                    modifier = Modifier.testTag("chat_tab_new_active"),
                )
            }
        }

        items(sortedSessions, key = { it.id }) { session ->
            val isActive = session.id == activeSessionId
            val isPinned = session.id in pinnedSessionIds
            val modelTag = session.modelId?.let { modelShortById[it] } ?: "Chat"
            ChatTabPill(
                title = session.title.ifBlank { "Untitled Chat" },
                modelTag = modelTag,
                isActive = isActive,
                isPinned = isPinned,
                showClose = true,
                onClick = { onSelectTab(session.id) },
                onClose = { onDeleteTab(session.id) },
                modifier = Modifier.testTag("chat_tab_${session.id}"),
                closeTag = "chat_close_tab_${session.id}",
            )
        }
    }
}

@Composable
private fun ChatTabPill(
    title: String,
    modelTag: String,
    isActive: Boolean,
    isPinned: Boolean,
    showClose: Boolean,
    onClick: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    closeTag: String? = null,
) {
    val colors = VaultTheme.colors
    val bg by animateColorAsState(
        targetValue = if (isActive) colors.actionBg else colors.card,
        animationSpec = tween(180, easing = FastOutSlowInEasing),
        label = "tab_bg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (isActive) colors.actionBg else colors.border,
        animationSpec = tween(180, easing = FastOutSlowInEasing),
        label = "tab_border",
    )
    val fg by animateColorAsState(
        targetValue = if (isActive) colors.actionFg else colors.inkPrimary,
        animationSpec = tween(180, easing = FastOutSlowInEasing),
        label = "tab_fg",
    )
    val subFg = if (isActive) colors.actionFg.copy(alpha = 0.72f) else colors.mutedCaption

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = bg,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier.height(48.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .height(48.dp)
                    .clickable(onClick = onClick)
                    .padding(start = 12.dp, end = if (showClose) 2.dp else 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Column(modifier = Modifier.widthIn(max = 128.dp)) {
                    Text(
                        text = (if (isPinned) "★ " else "") + title,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        color = fg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = modelTag,
                        style = MaterialTheme.typography.labelSmall,
                        color = subFg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (showClose) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(48.dp)
                        .clickable(onClick = onClose)
                        .then(if (closeTag != null) Modifier.testTag(closeTag) else Modifier),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Delete chat tab",
                        tint = if (isActive) colors.actionFg.copy(alpha = 0.85f) else colors.slateSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

