package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.example.R
import com.example.core.nativebridge.LlamaMetrics
import com.example.data.local.InstalledModelEntity
import com.example.data.repository.ChatMessage
import com.example.ui.components.CodeAwareMessageText
import com.example.ui.components.CreamCard
import com.example.ui.components.GunmetalButton
import com.example.ui.components.VaultTopBar
import com.example.ui.theme.CardWhite
import com.example.ui.theme.CreamBackground
import com.example.ui.theme.GunmetalBlack
import com.example.ui.theme.HairlineBorder
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.MutedCaption
import com.example.ui.theme.OptimalGreen
import com.example.ui.theme.SandSurface
import com.example.ui.theme.SlateSecondary
import com.example.ui.viewmodel.ChatUiState
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun ChatScreen(
    messages: List<ChatMessage>,
    chatState: ChatUiState,
    installedModels: List<InstalledModelEntity>,
    activeModelId: String?,
    vaultLocked: Boolean,
    thinkingMode: Boolean,
    hasNativeEngine: Boolean,
    liveMetrics: LlamaMetrics,
    onToggleVault: () -> Unit,
    onToggleThinking: () -> Unit,
    onSelectModel: (InstalledModelEntity) -> Unit,
    onAttachImage: (String?) -> Unit,
    onSend: (String) -> Unit,
    onStop: () -> Unit,
    onSpeak: (String) -> Unit,
    onGoToHub: () -> Unit,
) {
    val context = LocalContext.current
    var draft by remember { mutableStateOf("") }
    var modelMenuExpanded by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    val activeModel = remember(installedModels, activeModelId) {
        installedModels.firstOrNull { it.id == activeModelId }
    }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) onAttachImage(uri.toString())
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

    fun launchVoiceCapture() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak offline prompt")
        }
        runCatching { speechLauncher.launch(intent) }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) launchVoiceCapture()
    }

    // Smart auto-scroll: smooth animate only when a brand-new message arrives; instant zero-jank
    // scrollToItem during token streaming, and never fight the user if they scrolled up.
    val isNearBottom by remember {
        derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val total = listState.layoutInfo.totalItemsCount
            total == 0 || lastVisible >= total - 2
        }
    }
    LaunchedEffect(messages.size) {
        val total = messages.size + if (chatState.isGenerating) 1 else 0
        if (total > 0) listState.animateScrollToItem(total - 1)
    }
    LaunchedEffect(chatState.liveTokenCount) {
        if (chatState.isGenerating && isNearBottom) {
            val total = messages.size + 1
            if (total > 0) listState.scrollToItem(total - 1, scrollOffset = 100_000)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CreamBackground),
    ) {
        VaultTopBar(
            title = stringResource(id = R.string.app_name),
            subtitle = if (hasNativeEngine) "Native llama.cpp ready" else "Local vault ready",
            vaultLocked = vaultLocked,
            onToggleVault = onToggleVault,
        )

        // Compact Model Switcher + Thinking Toggle row (PocketPal + Edge Gallery pattern)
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
                    color = CardWhite,
                    border = BorderStroke(1.dp, HairlineBorder),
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
                            tint = GunmetalBlack,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = activeModel?.let { "${it.displayName} · ${it.quantLabel}" }
                                ?: "Select local model",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                            color = InkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                DropdownMenu(
                    expanded = modelMenuExpanded,
                    onDismissRequest = { modelMenuExpanded = false },
                    containerColor = CardWhite,
                ) {
                    if (installedModels.isEmpty()) {
                        DropdownMenuItem(
                            text = { Text("No models installed — open Hub") },
                            onClick = {
                                modelMenuExpanded = false
                                onGoToHub()
                            },
                        )
                    } else {
                        installedModels.forEach { m ->
                            DropdownMenuItem(
                                text = { Text("${m.displayName} (${m.quantLabel})") },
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
                onClick = onToggleThinking,
                shape = RoundedCornerShape(12.dp),
                color = if (thinkingMode) GunmetalBlack else CardWhite,
                border = BorderStroke(1.dp, if (thinkingMode) GunmetalBlack else HairlineBorder),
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
                        tint = if (thinkingMode) CreamBackground else InkPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Think",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = if (thinkingMode) CreamBackground else InkPrimary,
                    )
                }
            }
        }

        // Sleek high-contrast Model Status Pill (replaces legacy developer warning banner)
        if (activeModel != null) {
            val statusState = when {
                chatState.isModelLoading -> "Loading…"
                chatState.isGenerating -> String.format(Locale.US, "%.1f tok/s", chatState.liveTokensPerSec)
                hasNativeEngine -> "Ready"
                else -> "Engine Unavailable"
            }
            val rssSuffix = if (liveMetrics.rssMb > 0) " · ${liveMetrics.rssMb} MB" else ""
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = GunmetalBlack,
                modifier = Modifier
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .testTag("chat_model_status_pill"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(if (hasNativeEngine && !chatState.isModelLoading) OptimalGreen else CreamBackground.copy(alpha = 0.65f)),
                    )
                    Text(
                        text = "${activeModel.displayName} · ${activeModel.quantLabel} · $statusState$rssSuffix",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = CreamBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Message stream
        if (messages.isEmpty() && !chatState.isGenerating) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                contentAlignment = Alignment.Center,
            ) {
                CreamCard(
                    modifier = Modifier.widthIn(max = 460.dp),
                    padding = PaddingValues(24.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .background(GunmetalBlack, RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Memory,
                            contentDescription = null,
                            tint = CreamBackground,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "Private Offline Workspace",
                        style = MaterialTheme.typography.titleLarge,
                        color = InkPrimary,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Download a hardware-matched GGUF model from Hub or import your own file from storage. All chats stay AES-256-GCM encrypted on this phone.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SlateSecondary,
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    GunmetalButton(
                        text = "Browse Models in Hub",
                        onClick = onGoToHub,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("empty_chat_hub_cta"),
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Built by Ayush Mondal (Age 14) · Type /about",
                        style = MaterialTheme.typography.labelSmall,
                        color = MutedCaption,
                    )
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(
                    items = messages,
                    key = { it.id },
                    contentType = { it.role },
                ) { msg ->
                    ChatBubble(msg = msg, onSpeak = onSpeak)
                }
                if (chatState.isGenerating) {
                    item(key = "streaming_bubble", contentType = "streaming") {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = CardWhite,
                            border = BorderStroke(1.dp, HairlineBorder),
                            modifier = Modifier.fillMaxWidth(0.94f),
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                CodeAwareMessageText(
                                    text = chatState.streamingText.ifBlank { "Thinking locally…" },
                                    textColor = InkPrimary,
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
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(OptimalGreen),
                                    )
                                    Text(
                                        text = String.format(
                                            Locale.US,
                                            "%.1f tok/s · %d tokens · Streaming",
                                            chatState.liveTokensPerSec,
                                            chatState.liveTokenCount,
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MutedCaption,
                                    )
                                }
                            }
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
                    color = SlateSecondary,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { onAttachImage(null) }) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Remove image",
                        tint = InkPrimary,
                    )
                }
            }
        }

        // Minimal Editorial Composer
        Surface(
            color = CardWhite,
            border = BorderStroke(1.dp, HairlineBorder),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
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
                        tint = SlateSecondary,
                    )
                }

                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = { Text("Ask anything offline…", color = MutedCaption) },
                    maxLines = 4,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = CardWhite,
                        unfocusedBorderColor = CardWhite,
                        focusedTextColor = InkPrimary,
                        unfocusedTextColor = InkPrimary,
                        cursorColor = GunmetalBlack,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("chat_prompt_input"),
                )

                IconButton(
                    onClick = {
                        val hasPerm = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.RECORD_AUDIO,
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasPerm) launchVoiceCapture() else micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    modifier = Modifier.testTag("chat_voice_btn"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Mic,
                        contentDescription = stringResource(id = R.string.cd_voice_input),
                        tint = SlateSecondary,
                    )
                }

                Spacer(modifier = Modifier.width(2.dp))
                Surface(
                    onClick = {
                        if (chatState.isGenerating) {
                            onStop()
                        } else {
                            val txt = draft
                            draft = ""
                            onSend(txt)
                        }
                    },
                    shape = CircleShape,
                    color = GunmetalBlack,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("chat_send_btn"),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (chatState.isGenerating) Icons.Rounded.Stop else Icons.AutoMirrored.Rounded.Send,
                            contentDescription = stringResource(
                                id = if (chatState.isGenerating) R.string.cd_stop_generation else R.string.cd_send_message,
                            ),
                            tint = CreamBackground,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatBubble(
    msg: ChatMessage,
    onSpeak: (String) -> Unit,
) {
    val isUser = msg.role == "user"
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1600L)
            copied = false
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 18.dp,
                topEnd = 18.dp,
                bottomStart = if (isUser) 18.dp else 6.dp,
                bottomEnd = if (isUser) 6.dp else 18.dp,
            ),
            color = if (isUser) GunmetalBlack else CardWhite,
            border = if (isUser) null else BorderStroke(1.dp, HairlineBorder),
            modifier = if (isUser) Modifier.widthIn(max = 310.dp) else Modifier.fillMaxWidth(0.94f),
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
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
                                .border(1.5.dp, GunmetalBlack, CircleShape),
                        )
                        Column {
                            Text(
                                text = stringResource(id = R.string.developer_name),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = InkPrimary,
                            )
                            Text(
                                text = "YouTube: ${stringResource(id = R.string.developer_youtube)} · ${stringResource(id = R.string.developer_date)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = SlateSecondary,
                            )
                        }
                    }
                }
                CodeAwareMessageText(
                    text = msg.content,
                    textColor = if (isUser) CreamBackground else InkPrimary,
                    isUserBubble = isUser,
                    isStreaming = false,
                )
                if (!isUser) {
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
                            color = MutedCaption,
                            modifier = Modifier.weight(1f),
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(msg.content))
                                    copied = true
                                },
                                modifier = Modifier.testTag("copy_message_btn"),
                            ) {
                                Icon(
                                    imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                    contentDescription = stringResource(id = if (copied) R.string.cd_copied else R.string.cd_copy_message),
                                    tint = if (copied) OptimalGreen else SlateSecondary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            IconButton(onClick = { onSpeak(msg.content) }) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                                    contentDescription = stringResource(id = R.string.cd_speak_message),
                                    tint = SlateSecondary,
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
