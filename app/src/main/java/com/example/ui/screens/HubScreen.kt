package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.core.hardware.RamBudgetCalculator
import com.example.data.download.DownloadStatus
import com.example.data.download.DownloadTaskState
import com.example.data.hub.HubModelFile
import com.example.data.hub.HuggingFaceRepository
import com.example.data.hub.ModelCategory
import com.example.data.hub.RecommendedModelPreset
import com.example.data.hub.RecommendedModels
import com.example.data.local.InstalledModelEntity
import com.example.domain.model.HardwareProfile
import com.example.domain.model.ModelArchEstimate
import com.example.domain.model.RamGuardrailDecision
import com.example.ui.components.CompatibilityPill
import com.example.ui.components.CreamCard
import com.example.ui.components.DownloadManagerDialog
import com.example.ui.components.GunmetalButton
import com.example.ui.components.GunmetalOutlinedButton
import com.example.ui.components.InlineErrorActionCard
import com.example.ui.components.PinnedDownloadBanner
import com.example.ui.components.ShimmerModelCard
import com.example.ui.components.VaultTopBar
import com.example.ui.components.formatDownloadStatusLine
import com.example.ui.theme.VaultTheme
import com.example.ui.viewmodel.HubUiState
import java.util.Locale

@Composable
fun HubScreen(
    hubState: HubUiState,
    profile: HardwareProfile,
    installedModels: List<InstalledModelEntity>,
    downloadTasks: Map<String, DownloadTaskState>,
    vaultLocked: Boolean,
    onToggleVault: () -> Unit,
    onQueryChange: (String) -> Unit,
    onCategorySelect: (String) -> Unit,
    onSearch: () -> Unit,
    onToggleRepo: (String) -> Unit,
    onInspectHeader: (HubModelFile) -> Unit,
    onDownload: (HubModelFile) -> Unit,
    onDownloadPreset: (RecommendedModelPreset) -> Unit = { onDownload(it.file) },
    onRetryDownload: (String) -> Unit,
    onPauseDownload: (String) -> Unit,
    onCancelDownload: (String) -> Unit,
    onDismissDownload: (String) -> Unit,
    onImportLocalUri: (Uri) -> Unit,
    onOpenVault: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onBrowsePreset: (categoryHubKey: String, query: String) -> Unit = { _, _ -> },
    evaluateFit: (Long, ModelArchEstimate?) -> RamGuardrailDecision,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val colors = VaultTheme.colors
    var showDownloadSheet by rememberSaveable { mutableStateOf(false) }

    val safPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) onImportLocalUri(uri)
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { /* Non-blocking: download runs with in-app live UI regardless. */ }

    fun triggerDownloadWithFeedback(file: HubModelFile) {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        onDownload(file)
    }

    fun triggerPresetDownloadWithFeedback(preset: RecommendedModelPreset) {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        onDownloadPreset(preset)
    }

    val categories = remember { ModelCategory.entries }
    val activeCategory = remember(hubState.selectedCategory) {
        ModelCategory.fromHubKey(hubState.selectedCategory)
    }
    val installedIds = remember(installedModels) { installedModels.map { it.id }.toSet() }
    val allTasks = remember(downloadTasks) {
        downloadTasks.values.filter { it.status != DownloadStatus.CANCELLED }
            .sortedByDescending { it.isActive }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        VaultTopBar(
            title = "Model Hub",
            subtitle = "${profile.tier.label} · ${RamBudgetCalculator.formatBytes(profile.usableBudgetBytes)} AI budget",
            vaultLocked = vaultLocked,
            onToggleVault = onToggleVault,
            trailingAction = {
                IconButton(
                    onClick = { safPicker.launch(arrayOf("*/*")) },
                    modifier = Modifier.testTag("hub_import_local_btn"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.FolderOpen,
                        contentDescription = stringResource(id = R.string.cd_import_local),
                        tint = colors.actionBg,
                    )
                }
            },
        )

        // Always-visible live download banner (never scrolls off-screen).
        PinnedDownloadBanner(
            tasks = allTasks,
            onOpenSheet = { showDownloadSheet = true },
            onPause = onPauseDownload,
            onRetry = onRetryDownload,
            onCancel = onCancelDownload,
            onDismiss = onDismissDownload,
            onOpenVault = onOpenVault,
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = hubState.query,
                        onValueChange = onQueryChange,
                        placeholder = { Text("Search model or paste HF repo URL…", color = colors.mutedCaption) },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Outlined.Search, null, tint = colors.slateSecondary) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colors.actionBg,
                            unfocusedBorderColor = colors.border,
                            focusedContainerColor = colors.card,
                            unfocusedContainerColor = colors.card,
                            focusedTextColor = colors.inkPrimary,
                            unfocusedTextColor = colors.inkPrimary,
                            cursorColor = colors.actionBg,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("hub_search_input"),
                    )
                    GunmetalButton(
                        text = "Go",
                        onClick = onSearch,
                        modifier = Modifier.testTag("hub_search_btn"),
                    )
                }
            }

            item {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    categories.forEach { cat ->
                        val selected = activeCategory == cat
                        Surface(
                            onClick = { onCategorySelect(cat.hubKey) },
                            shape = RoundedCornerShape(999.dp),
                            color = if (selected) colors.actionBg else colors.card,
                            border = BorderStroke(1.dp, if (selected) colors.actionBg else colors.border),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("hub_cat_${cat.name.lowercase()}"),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp),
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
            }

            item {
                val freeRamMb = (profile.availableRamBytes / (1024L * 1024L)).coerceAtLeast(0L)
                if (activeCategory == ModelCategory.DEFAULT) {
                    val showcase = remember(profile.availableRamBytes, profile.totalRamBytes) {
                        RecommendedModels.pickDefaultShowcase(profile)
                    }
                    CreamCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Default · Best of Every Category",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.inkPrimary,
                                )
                                Text(
                                    text = "1 optimized pick per AI type for ${profile.tier.label} (${RamBudgetCalculator.formatBytes(profile.availableRamBytes)} free)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.slateSecondary,
                                )
                            }
                            Surface(shape = RoundedCornerShape(999.dp), color = colors.actionBg) {
                                Text(
                                    text = "All ${showcase.size} Types",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.actionFg,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            showcase.forEach { pick ->
                                val preset = pick.preset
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
                                val isInstalled = taskId in installedIds ||
                                    task?.status == DownloadStatus.COMPLETED ||
                                    (!preset.isDirectDownload && installedModels.any {
                                        it.repoId.equals(file.repoId, ignoreCase = true) &&
                                            !it.fileName.contains("mmproj", ignoreCase = true)
                                    })
                                val isResolving = hubState.resolvingPresetKey == taskId
                                val decision = evaluateFit(file.sizeBytes, null)
                                val fitsNow = freeRamMb >= preset.minFreeRamMb

                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Surface(shape = RoundedCornerShape(999.dp), color = colors.actionBg) {
                                            Text(
                                                text = pick.category.label.uppercase(Locale.US),
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                                color = colors.actionFg,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                            )
                                        }
                                        Text(
                                            text = preset.title,
                                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                            color = colors.inkPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = if (fitsNow) colors.optimalBg else colors.riskBg,
                                        ) {
                                            Text(
                                                text = pick.badgeLabel,
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                                color = if (fitsNow) colors.optimalFg else colors.riskFg,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                    Text(
                                        text = preset.tagline,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.mutedCaption,
                                    )
                                    HubFileRow(
                                        file = file,
                                        task = task,
                                        isInstalled = isInstalled,
                                        inspected = hubState.inspectedHeaders[file.downloadUrl],
                                        inspecting = hubState.inspectingUrl == file.downloadUrl,
                                        isResolving = isResolving,
                                        decision = decision,
                                        downloadTestTag = "hub_default_dl_${pick.category.name.lowercase()}",
                                        onInspect = { onInspectHeader(file) },
                                        onDownload = { triggerPresetDownloadWithFeedback(preset) },
                                        onPause = { onPauseDownload(activeTaskId) },
                                        onRetry = { onRetryDownload(activeTaskId) },
                                        onCancel = { onCancelDownload(activeTaskId) },
                                        onOpenVault = onOpenVault,
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Tap any category chip above to see Best Fit, Fastest & Easy picks for that type.",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.mutedCaption,
                        )
                    }
                } else {
                    val catRec = remember(activeCategory, profile.availableRamBytes, profile.totalRamBytes) {
                        RecommendedModels.pickForCategory(activeCategory, profile)
                    }
                    CreamCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Best ${activeCategory.label} for Your Phone",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.inkPrimary,
                                )
                                Text(
                                    text = "${activeCategory.description} · ${profile.tier.label}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.slateSecondary,
                                )
                            }
                            Surface(shape = RoundedCornerShape(999.dp), color = colors.actionBg) {
                                Text(
                                    text = "Auto-Matched",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.actionFg,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            catRec.items.take(3).forEachIndexed { idx, preset ->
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
                                val isInstalled = taskId in installedIds ||
                                    task?.status == DownloadStatus.COMPLETED ||
                                    (!preset.isDirectDownload && installedModels.any {
                                        it.repoId.equals(file.repoId, ignoreCase = true) &&
                                            !it.fileName.contains("mmproj", ignoreCase = true)
                                    })
                                val isResolving = hubState.resolvingPresetKey == taskId
                                val decision = evaluateFit(file.sizeBytes, null)
                                val badges = RecommendedModels.badgeForPreset(preset, catRec)

                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(
                                            text = preset.title,
                                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                            color = colors.inkPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        badges.take(2).forEach { badge ->
                                            val bg = when (badge) {
                                                "Best Fit" -> colors.optimalBg
                                                "Fastest" -> colors.actionBg
                                                else -> colors.sandSurface
                                            }
                                            val fg = when (badge) {
                                                "Best Fit" -> colors.optimalFg
                                                "Fastest" -> colors.actionFg
                                                else -> colors.inkPrimary
                                            }
                                            Surface(shape = RoundedCornerShape(999.dp), color = bg) {
                                                Text(
                                                    text = badge,
                                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                                    color = fg,
                                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = preset.tagline,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.mutedCaption,
                                    )
                                    HubFileRow(
                                        file = file,
                                        task = task,
                                        isInstalled = isInstalled,
                                        inspected = hubState.inspectedHeaders[file.downloadUrl],
                                        inspecting = hubState.inspectingUrl == file.downloadUrl,
                                        isResolving = isResolving,
                                        decision = decision,
                                        downloadTestTag = "hub_cat_dl_${activeCategory.name.lowercase()}_$idx",
                                        onInspect = { onInspectHeader(file) },
                                        onDownload = { triggerPresetDownloadWithFeedback(preset) },
                                        onPause = { onPauseDownload(activeTaskId) },
                                        onRetry = { onRetryDownload(activeTaskId) },
                                        onCancel = { onCancelDownload(activeTaskId) },
                                        onOpenVault = onOpenVault,
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Tip: Scroll down to explore live ${activeCategory.label} repos from Hugging Face.",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.mutedCaption,
                        )
                    }
                }
            }

            // Explicit verified working list for Live Camera Object Vision inside Vision & Vision AI tabs
            if (activeCategory == ModelCategory.VISION || activeCategory == ModelCategory.VISION_TOOLS) {
                item(key = "working_live_camera_models_card") {
                    CreamCard(modifier = Modifier.testTag("hub_live_vision_working_list")) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Working Live Camera Models (Only)",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.inkPrimary,
                                )
                                Text(
                                    text = "Use ONLY these models in Studio → Live Object Vision",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.slateSecondary,
                                )
                            }
                            Surface(shape = RoundedCornerShape(999.dp), color = colors.optimalBg) {
                                Text(
                                    text = "Verified",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.optimalFg,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            RecommendedModels.workingLiveDetectionPresets.forEachIndexed { idx, preset ->
                                val file = preset.file
                                val taskId = "${file.repoId}::${file.fileName}"
                                val task = downloadTasks[taskId]
                                    ?: downloadTasks.values.firstOrNull {
                                        it.repoId.equals(file.repoId, ignoreCase = true) &&
                                            it.status != DownloadStatus.CANCELLED
                                    }
                                val activeTaskId = task?.id ?: taskId
                                val isInstalled = taskId in installedIds ||
                                    task?.status == DownloadStatus.COMPLETED ||
                                    installedModels.any {
                                        it.repoId.equals(file.repoId, ignoreCase = true) &&
                                            (it.fileName.endsWith(".tflite", true) || it.fileName.endsWith(".onnx", true))
                                    }
                                val decision = evaluateFit(file.sizeBytes, null)
                                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(
                                        text = preset.title,
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.inkPrimary,
                                    )
                                    Text(
                                        text = preset.tagline,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.mutedCaption,
                                    )
                                    HubFileRow(
                                        file = file,
                                        task = task,
                                        isInstalled = isInstalled,
                                        inspected = hubState.inspectedHeaders[file.downloadUrl],
                                        inspecting = hubState.inspectingUrl == file.downloadUrl,
                                        isResolving = hubState.resolvingPresetKey == taskId,
                                        decision = decision,
                                        downloadTestTag = "hub_live_working_dl_$idx",
                                        onInspect = { onInspectHeader(file) },
                                        onDownload = { triggerPresetDownloadWithFeedback(preset) },
                                        onPause = { onPauseDownload(activeTaskId) },
                                        onRetry = { onRetryDownload(activeTaskId) },
                                        onCancel = { onCancelDownload(activeTaskId) },
                                        onOpenVault = onOpenVault,
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Note: SmolVLM & Qwen2-VL (.gguf) are for photo Q&A in Chat — they do NOT run live camera bounding boxes. Also avoid Xenova/yolos-tiny (unsupported output layout).",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.mutedCaption,
                        )
                    }
                }
            }

            if (hubState.isSearching) {
                items(3, key = { "shimmer_$it" }, contentType = { "shimmer" }) {
                    ShimmerModelCard()
                }
            } else if (!hubState.error.isNullOrBlank()) {
                item(key = "hub_error_card", contentType = "error") {
                    InlineErrorActionCard(
                        title = if (vaultLocked) "Offline Lock Active" else "Hub Unavailable",
                        message = hubState.error,
                        primaryLabel = if (vaultLocked) "Disable Lock & Retry" else "Retry",
                        onPrimary = {
                            if (vaultLocked) onToggleVault()
                            onSearch()
                        },
                        secondaryLabel = "Manage Storage",
                        onSecondary = onOpenVault,
                        tertiaryLabel = "Add HF Token / Import File",
                        onTertiary = onOpenSettings,
                    )
                }
            }

            items(hubState.models, key = { it.id }) { repo ->
                val expanded = hubState.expandedRepoId == repo.id
                val files = hubState.repoFiles[repo.id].orEmpty()
                val loadingFiles = hubState.loadingRepoId == repo.id
                val sizeBadge = remember(repo.id, repo.tags, files) {
                    if (files.isNotEmpty()) {
                        val validSizes = files.map { it.sizeBytes }.filter { it > 0L }
                        if (validSizes.isNotEmpty()) {
                            val minSize = validSizes.min()
                            val maxSize = validSizes.max()
                            if (minSize == maxSize) {
                                RamBudgetCalculator.formatBytes(minSize)
                            } else {
                                "${RamBudgetCalculator.formatBytes(minSize)} – ${RamBudgetCalculator.formatBytes(maxSize)}"
                            }
                        } else {
                            HuggingFaceRepository.estimateRepoSizeLabel(repo.id, repo.tags)
                        }
                    } else {
                        HuggingFaceRepository.estimateRepoSizeLabel(repo.id, repo.tags)
                    }
                }

                CreamCard {
                    Surface(
                        onClick = { onToggleRepo(repo.id) },
                        color = colors.card,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = repo.id.substringAfterLast('/'),
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.inkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${repo.id.substringBefore('/')} · ${formatCount(repo.downloads)} downloads · ${repo.likes} likes",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.mutedCaption,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = colors.sandSurface,
                                    border = BorderStroke(1.dp, colors.border),
                                ) {
                                    Text(
                                        text = if (files.isNotEmpty()) "Size: $sizeBadge" else "Est. $sizeBadge",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.inkPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = if (expanded) "Collapse files" else "Expand files",
                                tint = colors.actionBg,
                            )
                        }
                    }

                    AnimatedVisibility(
                        visible = expanded,
                        enter = fadeIn(tween(200)) + expandVertically(),
                        exit = fadeOut(tween(150)) + shrinkVertically(),
                    ) {
                        Column(modifier = Modifier.padding(top = 10.dp)) {
                            if (loadingFiles) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(color = colors.actionBg, modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Loading downloadable files from Hugging Face…", style = MaterialTheme.typography.labelSmall, color = colors.slateSecondary)
                                }
                            } else if (files.isEmpty()) {
                                Text(
                                    "No mobile-compatible (.gguf / .onnx / .safetensors / .bin / .tflite / .task) files found in this repo.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.slateSecondary,
                                )
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    files.take(15).forEach { file ->
                                        val taskId = "${file.repoId}::${file.fileName}"
                                        val task = downloadTasks[taskId]
                                        val isInstalled = taskId in installedIds || task?.status == DownloadStatus.COMPLETED
                                        val inspected = hubState.inspectedHeaders[file.downloadUrl]
                                        val arch = inspected?.let {
                                            ModelArchEstimate(
                                                nLayers = it.blockCount.coerceAtLeast(1),
                                                nKvHeads = it.kvHeadCount.coerceAtLeast(1),
                                                headDim = if (it.headCount > 0 && it.embeddingLength > 0) {
                                                    (it.embeddingLength / it.headCount).coerceAtLeast(64)
                                                } else 128,
                                                defaultCtx = it.contextLength.coerceAtLeast(1024),
                                            )
                                        }
                                        val decision = evaluateFit(file.sizeBytes, arch)

                                        HubFileRow(
                                            file = file,
                                            task = task,
                                            isInstalled = isInstalled,
                                            inspected = inspected,
                                            inspecting = hubState.inspectingUrl == file.downloadUrl,
                                            decision = decision,
                                            onInspect = { onInspectHeader(file) },
                                            onDownload = { triggerDownloadWithFeedback(file) },
                                            onPause = { onPauseDownload(taskId) },
                                            onRetry = { onRetryDownload(taskId) },
                                            onCancel = { onCancelDownload(taskId) },
                                            onOpenVault = onOpenVault,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            item { Spacer(modifier = Modifier.height(18.dp)) }
        }
    }

    if (showDownloadSheet) {
        DownloadManagerDialog(
            tasks = allTasks,
            freeStorageBytes = profile.freeStorageBytes,
            onDismissDialog = { showDownloadSheet = false },
            onPause = onPauseDownload,
            onRetry = onRetryDownload,
            onCancel = onCancelDownload,
            onDismissTask = onDismissDownload,
            onOpenVault = onOpenVault,
        )
    }
}

@Composable
private fun HubFileRow(
    file: HubModelFile,
    task: DownloadTaskState?,
    isInstalled: Boolean,
    inspected: com.example.domain.model.GgufMetadata?,
    inspecting: Boolean,
    isResolving: Boolean = false,
    decision: RamGuardrailDecision,
    downloadTestTag: String = "hub_download_btn",
    onInspect: () -> Unit,
    onDownload: () -> Unit,
    onPause: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onOpenVault: () -> Unit,
) {
    val colors = VaultTheme.colors
    val smoothProgress by animateFloatAsState(
        targetValue = task?.progress ?: 0f,
        animationSpec = tween(220),
        label = "file_row_progress",
    )

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = colors.sandSurface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = file.fileName,
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(8.dp))
                if (isInstalled) {
                    Surface(shape = RoundedCornerShape(999.dp), color = colors.optimalBg) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Outlined.CheckCircle, null, tint = colors.optimalFg, modifier = Modifier.size(13.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                "Installed",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.optimalFg,
                            )
                        }
                    }
                } else {
                    CompatibilityPill(badge = decision.badge)
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            val fileSizeText = if (file.sizeBytes > 0L) RamBudgetCalculator.formatBytes(file.sizeBytes) else "Unknown size"
            Text(
                text = "${file.quantLabel} · $fileSizeText · Est RAM ${RamBudgetCalculator.formatBytes(decision.requiredRamBytes)}",
                style = MaterialTheme.typography.labelSmall,
                color = colors.slateSecondary,
            )
            val quantUpper = file.quantLabel.uppercase(Locale.US)
            if (quantUpper.contains("Q2_K")) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Tip: Q2_K can repeat or lose coherence on 1B–3B models. Prefer Q4_K_M.",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                    color = colors.blockedFg,
                )
            } else if (quantUpper.contains("Q4_K_M")) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Recommended balance of speed, coherence & low RAM.",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                    color = colors.optimalFg,
                )
            }
            if (inspected != null) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Header: ${inspected.architecture} · ctx ${inspected.contextLength} · ${inspected.blockCount}L · ${inspected.chatTemplate}",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkPrimary,
                )
            }

            // Live inline progress bar & status text directly inside this file card.
            if (task != null && task.status != DownloadStatus.COMPLETED && task.status != DownloadStatus.CANCELLED) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = formatDownloadStatusLine(task),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = if (task.status == DownloadStatus.FAILED) colors.blockedFg else colors.inkPrimary,
                )
                if (task.status != DownloadStatus.FAILED) {
                    Spacer(modifier = Modifier.height(6.dp))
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
                            progress = { smoothProgress },
                            color = colors.actionBg,
                            trackColor = colors.border,
                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    isInstalled -> {
                        GunmetalButton(
                            text = "Open in Vault",
                            onClick = onOpenVault,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    task?.status == DownloadStatus.CONNECTING -> {
                        GunmetalButton(
                            text = "Starting…",
                            onClick = {},
                            enabled = false,
                            leadingIcon = {
                                CircularProgressIndicator(color = colors.inkPrimary, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                            },
                            modifier = Modifier.weight(1f),
                        )
                        GunmetalOutlinedButton(text = "Cancel", onClick = onCancel, modifier = Modifier.weight(0.75f))
                    }
                    task?.status == DownloadStatus.DOWNLOADING -> {
                        val pct = if (task.expectedSizeBytes > 0L) " (${(task.progress * 100).toInt()}%)" else ""
                        GunmetalButton(
                            text = "Pause$pct",
                            onClick = onPause,
                            modifier = Modifier.weight(1f),
                        )
                        GunmetalOutlinedButton(text = "Cancel", onClick = onCancel, modifier = Modifier.weight(0.75f))
                    }
                    task?.status == DownloadStatus.VERIFYING -> {
                        GunmetalButton(
                            text = "Verifying…",
                            onClick = {},
                            enabled = false,
                            leadingIcon = {
                                CircularProgressIndicator(color = colors.inkPrimary, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    task?.status == DownloadStatus.PAUSED -> {
                        val pct = if (task.expectedSizeBytes > 0L) " (${(task.progress * 100).toInt()}%)" else ""
                        GunmetalButton(
                            text = "Resume$pct",
                            onClick = onRetry,
                            modifier = Modifier.weight(1f),
                        )
                        GunmetalOutlinedButton(text = "Cancel", onClick = onCancel, modifier = Modifier.weight(0.75f))
                    }
                    task?.status == DownloadStatus.FAILED -> {
                        GunmetalButton(text = "Retry", onClick = onRetry, modifier = Modifier.weight(1f))
                        GunmetalOutlinedButton(text = "Cancel", onClick = onCancel, modifier = Modifier.weight(0.75f))
                    }
                    isResolving -> {
                        GunmetalButton(
                            text = "Finding file…",
                            onClick = {},
                            enabled = false,
                            leadingIcon = {
                                CircularProgressIndicator(color = colors.inkPrimary, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                            },
                            modifier = Modifier.weight(1f).testTag(downloadTestTag),
                        )
                    }
                    else -> {
                        if (file.fileName.lowercase(Locale.US).endsWith(".gguf")) {
                            GunmetalOutlinedButton(
                                text = if (inspecting) "Checking…" else "Inspect",
                                enabled = !inspecting,
                                onClick = onInspect,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        GunmetalButton(
                            text = "Download",
                            onClick = onDownload,
                            leadingIcon = {
                                Icon(Icons.Outlined.Download, null, modifier = Modifier.size(16.dp))
                            },
                            modifier = Modifier.weight(1f).testTag(downloadTestTag),
                        )
                    }
                }
            }
        }
    }
}

private fun formatCount(n: Long): String = when {
    n >= 1_000_000 -> String.format(Locale.US, "%.1fM", n / 1_000_000.0)
    n >= 1_000 -> String.format(Locale.US, "%.1fK", n / 1_000.0)
    else -> n.toString()
}
