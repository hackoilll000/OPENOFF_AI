package com.example.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.hardware.RamBudgetCalculator
import com.example.core.update.AppUpdateUiState
import com.example.core.update.AvailableAppUpdate
import com.example.core.update.UpdateDownloadStage
import com.example.core.update.UpdateHistoryEntry
import com.example.core.update.UpdateHistoryOutcome
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.VaultTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AppUpdateAvailableDialog(
    update: AvailableAppUpdate,
    uiState: AppUpdateUiState,
    installedVersionName: String,
    installedVersionCode: Long,
    onUpdateNow: () -> Unit,
    onOpenUnknownSourcesSettings: () -> Unit,
    onShowReleaseNotes: () -> Unit,
    onLater: () -> Unit,
) {
    val colors = VaultTheme.colors
    val sizeLabel = if (update.apkSizeBytes > 0L) {
        RamBudgetCalculator.formatBytes(update.apkSizeBytes)
    } else {
        "Verified APK"
    }

    AlertDialog(
        onDismissRequest = {
            if (!uiState.isBusy) onLater()
        },
        containerColor = colors.card,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.actionBg,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.SystemUpdate,
                        contentDescription = null,
                        tint = colors.actionFg,
                        modifier = Modifier
                            .padding(8.dp)
                            .size(20.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Update Available",
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.inkPrimary,
                    )
                    Text(
                        text = update.title,
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = colors.slateSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("app_update_dialog"),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Version & APK Size Metadata Card
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.sandSurface,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "Installed: v$installedVersionName ($installedVersionCode)",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = colors.mutedCaption,
                            )
                            Text(
                                text = "Size: $sizeLabel",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = colors.inkPrimary,
                            )
                        }
                        val targetCodeLabel = update.remoteVersionCode?.let { " · versionCode $it" }.orEmpty()
                        Text(
                            text = "Latest Release: v${update.versionName}$targetCodeLabel",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.optimalFg,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.VerifiedUser,
                                contentDescription = null,
                                tint = colors.optimalFg,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = "HTTPS GitHub Release · Signature & Downgrade Verified",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.slateSecondary,
                            )
                        }
                    }
                }

                // Release Notes Excerpt
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.background,
                    border = BorderStroke(1.dp, colors.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 80.dp, max = 180.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp),
                    ) {
                        Text(
                            text = "What's New",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.inkPrimary,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = update.releaseNotes,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.slateSecondary,
                        )
                    }
                }

                // Live Download & Verification Progress
                when (uiState.stage) {
                    UpdateDownloadStage.DOWNLOADING,
                    UpdateDownloadStage.VERIFYING,
                    UpdateDownloadStage.INSTALLING -> {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (uiState.stage == UpdateDownloadStage.DOWNLOADING && uiState.totalBytes > 0L) {
                                LinearProgressIndicator(
                                    progress = { uiState.downloadProgress },
                                    color = colors.actionBg,
                                    trackColor = colors.sandSurface,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                val doneStr = RamBudgetCalculator.formatBytes(uiState.downloadedBytes)
                                val totStr = RamBudgetCalculator.formatBytes(uiState.totalBytes)
                                val pct = (uiState.downloadProgress * 100f).toInt()
                                Text(
                                    text = "Downloading APK ($pct%) · $doneStr / $totStr",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                    color = colors.inkPrimary,
                                )
                            } else {
                                LinearProgressIndicator(
                                    color = colors.actionBg,
                                    trackColor = colors.sandSurface,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Text(
                                    text = uiState.statusMessage,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.inkPrimary,
                                )
                            }
                        }
                    }

                    UpdateDownloadStage.NEEDS_UNKNOWN_SOURCES_PERMISSION -> {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = colors.riskBg,
                            border = BorderStroke(1.dp, colors.riskFg.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "Android requires \"Install unknown apps\" permission for LocalVault before the system Package Installer can update this app.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.riskFg,
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                    }

                    UpdateDownloadStage.FAILED -> {
                        val err = uiState.errorMessage ?: uiState.statusMessage
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = colors.blockedBg,
                            border = BorderStroke(1.dp, colors.blockedFg.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.WarningAmber,
                                    contentDescription = null,
                                    tint = colors.blockedFg,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.blockedFg,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }

                    else -> Unit
                }
            }
        },
        confirmButton = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (uiState.stage) {
                    UpdateDownloadStage.NEEDS_UNKNOWN_SOURCES_PERMISSION -> {
                        GunmetalButton(
                            text = "Allow App Installs",
                            onClick = onOpenUnknownSourcesSettings,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("update_allow_installs_btn"),
                        )
                    }

                    UpdateDownloadStage.FAILED -> {
                        GunmetalButton(
                            text = "Retry Update",
                            onClick = onUpdateNow,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("update_now_btn"),
                        )
                    }

                    else -> {
                        GunmetalButton(
                            text = when (uiState.stage) {
                                UpdateDownloadStage.DOWNLOADING -> "Downloading…"
                                UpdateDownloadStage.VERIFYING -> "Verifying APK…"
                                UpdateDownloadStage.INSTALLING -> "Opening Installer…"
                                else -> "Update Now"
                            },
                            enabled = !uiState.isBusy,
                            onClick = onUpdateNow,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("update_now_btn"),
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    GunmetalOutlinedButton(
                        text = "Release Notes",
                        onClick = onShowReleaseNotes,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("update_release_notes_btn"),
                    )
                    GunmetalOutlinedButton(
                        text = "Later",
                        enabled = !uiState.isBusy,
                        onClick = onLater,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("update_later_btn"),
                    )
                }
            }
        },
    )
}

@Composable
fun ReleaseNotesDialog(
    update: AvailableAppUpdate,
    onDismiss: () -> Unit,
) {
    val colors = VaultTheme.colors
    val context = LocalContext.current

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.card,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Description,
                    contentDescription = null,
                    tint = colors.inkPrimary,
                )
                Column {
                    Text(
                        text = "Release Notes · v${update.versionName}",
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.inkPrimary,
                    )
                    Text(
                        text = update.tagName,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = colors.mutedCaption,
                    )
                }
            }
        },
        text = {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colors.sandSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 340.dp)
                    .testTag("release_notes_dialog"),
            ) {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = update.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.inkPrimary,
                    )
                    Text(
                        text = "APK: ${update.apkName}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = colors.slateSecondary,
                    )
                    if (!update.expectedSha256.isNullOrBlank()) {
                        Text(
                            text = "SHA-256: ${update.expectedSha256}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = colors.mutedCaption,
                        )
                    }
                    HorizontalDivider(color = colors.border, modifier = Modifier.padding(vertical = 4.dp))
                    Text(
                        text = update.releaseNotes,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.inkPrimary,
                    )
                }
            }
        },
        confirmButton = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GunmetalOutlinedButton(
                    text = "Open GitHub",
                    onClick = {
                        runCatching {
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(update.releaseHtmlUrl)).apply {
                                addCategory(Intent.CATEGORY_BROWSABLE)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            context.startActivity(intent)
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
                GunmetalButton(
                    text = "Close",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                )
            }
        },
    )
}

@Composable
fun UpdateHistoryDialog(
    history: List<UpdateHistoryEntry>,
    onClearHistory: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = VaultTheme.colors
    val formatter = SimpleDateFormat("MMM d, HH:mm", Locale.US)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.card,
        title = {
            Text(
                text = "Update Check History",
                style = MaterialTheme.typography.titleLarge,
                color = colors.inkPrimary,
            )
        },
        text = {
            if (history.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp)
                        .testTag("update_history_empty"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "No update checks recorded yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.slateSecondary,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .testTag("update_history_list"),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(history, key = { it.id }) { item ->
                        val (fg, bg) = when (item.outcome) {
                            UpdateHistoryOutcome.UP_TO_DATE,
                            UpdateHistoryOutcome.DOWNLOADED_AND_VERIFIED,
                            UpdateHistoryOutcome.INSTALL_HANDOFF,
                            UpdateHistoryOutcome.INSTALL_COMPLETED,
                            UpdateHistoryOutcome.UPDATE_AVAILABLE -> colors.optimalFg to colors.optimalBg

                            UpdateHistoryOutcome.BLOCKED_OFFLINE -> colors.inkPrimary to colors.sandSurface

                            UpdateHistoryOutcome.VERIFICATION_FAILED,
                            UpdateHistoryOutcome.DOWNLOAD_FAILED,
                            UpdateHistoryOutcome.CHECK_FAILED -> colors.blockedFg to colors.blockedBg
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = colors.sandSurface,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Surface(shape = RoundedCornerShape(999.dp), color = bg) {
                                        Text(
                                            text = item.outcome.label,
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = fg,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                        )
                                    }
                                    Text(
                                        text = formatter.format(Date(item.timestampMs)),
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                        color = colors.mutedCaption,
                                    )
                                }
                                Text(
                                    text = buildString {
                                        append("v${item.installedVersionName} (${item.installedVersionCode})")
                                        if (!item.targetVersionName.isNullOrBlank()) {
                                            append(" → v${item.targetVersionName}")
                                            if (item.targetVersionCode != null && item.targetVersionCode > 0) {
                                                append(" (${item.targetVersionCode})")
                                            }
                                        }
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.inkPrimary,
                                )
                                if (item.detail.isNotBlank()) {
                                    Text(
                                        text = item.detail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.slateSecondary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (history.isNotEmpty()) {
                    TextButton(onClick = onClearHistory) {
                        Text("Clear", color = colors.blockedFg)
                    }
                } else {
                    Spacer(modifier = Modifier.width(8.dp))
                }
                GunmetalButton(
                    text = "Close",
                    onClick = onDismiss,
                )
            }
        },
    )
}
